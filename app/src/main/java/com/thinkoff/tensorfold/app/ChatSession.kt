package com.thinkoff.tensorfold.app

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.thinkoff.tensorfold.engine.DeviceCapabilities
import com.thinkoff.tensorfold.engine.EngineConfig
import com.thinkoff.tensorfold.engine.EngineMemory
import com.thinkoff.tensorfold.engine.GreedyCheckResult
import com.thinkoff.tensorfold.engine.ModelDiscovery
import com.thinkoff.tensorfold.engine.ModelFamily
import com.thinkoff.tensorfold.engine.Qwen4Engine
import com.thinkoff.tensorfold.engine.TensorFoldEngine
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: Role,
    val text: String,
) {
    enum class Role { USER, ASSISTANT, NOTE }
}

sealed class SessionPhase {
    data object Idle : SessionPhase()
    data object Loading : SessionPhase()
    data object Ready : SessionPhase()
    data object Generating : SessionPhase()
    data class Failed(val message: String) : SessionPhase()
}

data class ChatUiState(
    val selectedModel: ModelFamily = ModelFamily.QWEN4,
    val availableModels: List<ModelFamily> = emptyList(),
    val cacheMB: Int = 1536,
    val cpuThreads: Int = 0,
    val sampling: Boolean = false,
    val phase: SessionPhase = SessionPhase.Idle,
    val statusLine: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val device: DeviceCapabilities = DeviceCapabilities(),
    val checking: Boolean = false,
    val checkResult: GreedyCheckResult? = null,
)

class ChatSession(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("tensorfold_prefs", Context.MODE_PRIVATE)
    private val modelsRoot = ModelDiscovery.modelsRoot(application)
    private val engineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tensorfold-engine").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    private val engine: TensorFoldEngine = Qwen4Engine()
    private val stopRequested = AtomicBoolean(false)

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    var onTurnStarted: (() -> Unit)? = null
    var onAssistantPiece: ((String) -> Unit)? = null
    var onTurnFinished: (() -> Unit)? = null

    init {
        val device = EngineMemory.probeDevice()
        val storedCache = prefs.getInt(KEY_CACHE_MB, 0)
        val initialCache = if (storedCache > 0) storedCache else device.recommendedCacheMb
        val storedThreads = prefs.getInt(KEY_CPU_THREADS, 0)
        val detected = ModelDiscovery.availableFamilies(modelsRoot)

        _uiState.value = ChatUiState(
            selectedModel = detected.firstOrNull() ?: ModelFamily.QWEN4,
            availableModels = detected,
            cacheMB = initialCache,
            cpuThreads = storedThreads,
            device = device,
            statusLine = if (detected.isEmpty()) {
                "No model installed · ${device.budgetTierGb} GB tier · ${device.activeBackend}"
            } else {
                "Tap Load or send a prompt · ${EngineMemory.formatMB(initialCache)} cache"
            },
        )
    }

    fun refreshModels(autoLoad: Boolean = false) {
        val detected = ModelDiscovery.availableFamilies(modelsRoot)
        _uiState.update { it.copy(availableModels = detected) }
        if (autoLoad && detected.contains(_uiState.value.selectedModel) && _uiState.value.phase is SessionPhase.Idle) {
            loadActiveModel()
        }
    }

    fun setCacheMB(mb: Int) {
        prefs.edit().putInt(KEY_CACHE_MB, mb).apply()
        _uiState.update { it.copy(cacheMB = mb) }
        if (engine.isLoaded) loadActiveModel()
    }

    fun setCpuThreads(threads: Int) {
        prefs.edit().putInt(KEY_CPU_THREADS, threads).apply()
        _uiState.update { it.copy(cpuThreads = threads) }
        if (engine.isLoaded) loadActiveModel()
    }

    fun setSampling(enabled: Boolean) {
        _uiState.update { it.copy(sampling = enabled) }
    }

    fun loadActiveModel() {
        val state = _uiState.value
        val dir = ModelDiscovery.directory(modelsRoot, state.selectedModel)
        if (dir == null) {
            _uiState.update {
                it.copy(
                    phase = SessionPhase.Failed(state.selectedModel.missingModelHint),
                    statusLine = "Model missing",
                )
            }
            return
        }
        val config = EngineConfig(
            modelDir = dir,
            contextTokens = CONTEXT_TOKENS,
            cacheMB = state.cacheMB,
            cpuThreads = state.cpuThreads,
        )
        _uiState.update { it.copy(phase = SessionPhase.Loading, statusLine = "Loading ${state.selectedModel.displayName}...") }
        viewModelScope.launch(engineDispatcher) {
            runCatching {
                val stats = engine.load(config)
                engine.prime()
                stats
            }.onSuccess { stats ->
                val line = String.format(
                    Locale.US,
                    "Ready · loaded in %.1fs · RSS %s",
                    stats.loadSeconds,
                    EngineMemory.formatGiB(stats.peakFootprintBytes),
                )
                _uiState.update { it.copy(phase = SessionPhase.Ready, statusLine = line) }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        phase = SessionPhase.Failed(err.message ?: "Load failed"),
                        statusLine = "Load failed",
                    )
                }
            }
        }
    }

    fun send(prompt: String) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return
        val phase = _uiState.value.phase
        if (phase is SessionPhase.Loading || phase is SessionPhase.Generating) return

        val assistantId = UUID.randomUUID().toString()
        _uiState.update {
            it.copy(
                messages = it.messages + ChatMessage(role = ChatMessage.Role.USER, text = trimmed) +
                    ChatMessage(id = assistantId, role = ChatMessage.Role.ASSISTANT, text = ""),
                phase = SessionPhase.Generating,
                statusLine = "Thinking...",
            )
        }
        stopRequested.set(false)
        onTurnStarted?.invoke()

        val state = _uiState.value
        val temp = if (state.sampling) 0.7f else 0.0f

        viewModelScope.launch(engineDispatcher) {
            if (!engine.isLoaded) {
                val dir = ModelDiscovery.directory(modelsRoot, state.selectedModel)
                if (dir == null) {
                    _uiState.update {
                        it.copy(
                            phase = SessionPhase.Failed(state.selectedModel.missingModelHint),
                            statusLine = "Model missing",
                        )
                    }
                    onTurnFinished?.invoke()
                    return@launch
                }
                val config = EngineConfig(
                    modelDir = dir,
                    contextTokens = CONTEXT_TOKENS,
                    cacheMB = state.cacheMB,
                    cpuThreads = state.cpuThreads,
                )
                runCatching { engine.load(config) }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            phase = SessionPhase.Failed(err.message ?: "Load failed"),
                            statusLine = "Load failed",
                        )
                    }
                    onTurnFinished?.invoke()
                    return@launch
                }
            }

            val acc = StringBuilder()
            val stats = engine.generate(trimmed, REPLY_TOKENS, temp) { piece ->
                acc.append(piece)
                val snapshot = acc.toString()
                _uiState.update { cur ->
                    cur.copy(messages = cur.messages.map { m -> if (m.id == assistantId) m.copy(text = snapshot) else m })
                }
                onAssistantPiece?.invoke(piece)
                stopRequested.get()
            }

            if (stats.rc != 0) {
                _uiState.update {
                    it.copy(
                        phase = SessionPhase.Ready,
                        statusLine = "Error: ${stats.errorName.ifEmpty { "rc=${stats.rc}" }}",
                    )
                }
            } else {
                val line = String.format(
                    Locale.US,
                    "prefill %.1f · decode %.1f tok/s · peak %s · ctx %d/%d",
                    stats.prefillTokPerSec,
                    stats.decodeTokPerSec,
                    EngineMemory.formatGiB(stats.peakFootprintBytes),
                    stats.contextTokens,
                    CONTEXT_TOKENS,
                )
                _uiState.update { it.copy(phase = SessionPhase.Ready, statusLine = line) }
            }
            onTurnFinished?.invoke()
        }
    }

    fun stop() {
        stopRequested.set(true)
    }

    fun resetChat() {
        if (_uiState.value.phase is SessionPhase.Generating) return
        _uiState.update { it.copy(messages = emptyList()) }
        viewModelScope.launch(engineDispatcher) {
            if (engine.isLoaded) {
                runCatching {
                    engine.reset()
                    engine.prime()
                }
            }
        }
    }

    fun runGreedyCheck() {
        val state = _uiState.value
        if (state.checking || state.phase is SessionPhase.Generating) return
        val dir = ModelDiscovery.directory(modelsRoot, state.selectedModel)
        if (dir == null) {
            _uiState.update {
                it.copy(checkResult = GreedyCheckResult(listOf(state.selectedModel.missingModelHint), matched = false))
            }
            return
        }
        val config = EngineConfig(
            modelDir = dir,
            contextTokens = CONTEXT_TOKENS,
            cacheMB = state.cacheMB,
            cpuThreads = state.cpuThreads,
        )
        _uiState.update { it.copy(checking = true, checkResult = null) }
        viewModelScope.launch(engineDispatcher) {
            val result = engine.greedyCheck(config)
            _uiState.update { it.copy(checking = false, checkResult = result, phase = SessionPhase.Idle) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopRequested.set(true)
        viewModelScope.launch(engineDispatcher) {
            engine.close()
        }
    }

    companion object {
        const val CONTEXT_TOKENS = 4096
        const val REPLY_TOKENS = 512
        private const val KEY_CACHE_MB = "tf.qwen4.expertCacheMB.v1"
        private const val KEY_CPU_THREADS = "tf.qwen4.cpuThreads.v1"
    }
}
