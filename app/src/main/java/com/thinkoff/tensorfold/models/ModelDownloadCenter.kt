package com.thinkoff.tensorfold.models

import android.content.Context
import com.thinkoff.tensorfold.engine.ModelDiscovery
import com.thinkoff.tensorfold.models.core.DownloadProgress
import com.thinkoff.tensorfold.models.core.ModelDownloader
import com.thinkoff.tensorfold.models.core.ModelManifest
import com.thinkoff.tensorfold.models.core.ModelStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ModelDownloadCenter(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val manifest: ModelManifest? = runCatching {
        val text = appContext.assets.open("models/qwen4.manifest.json").bufferedReader().use { it.readText() }
        ModelManifest.parse(text)
    }.getOrNull()

    val store: ModelStore? = manifest?.let { ModelStore(it, ModelDiscovery.modelsRoot(appContext)) }

    private val _progress = MutableStateFlow(initialProgress())
    val progress: StateFlow<DownloadProgress> = _progress.asStateFlow()

    private var activeDownloader: ModelDownloader? = null
    private var activeJob: Job? = null

    private fun initialProgress(): DownloadProgress {
        val s = store ?: return DownloadProgress(DownloadProgress.Phase.IDLE, 0, 0)
        val total = s.manifest.totalBytes
        return when {
            s.finalExists -> DownloadProgress(DownloadProgress.Phase.COMPLETE, total, total, fileIndex = s.manifest.files.size, fileCount = s.manifest.files.size)
            s.partialExists -> DownloadProgress(DownloadProgress.Phase.PAUSED, s.bytesPresent(), total, fileCount = s.manifest.files.size)
            else -> DownloadProgress(DownloadProgress.Phase.IDLE, 0, total, fileCount = s.manifest.files.size)
        }
    }

    fun freeBytes(): Long? = store?.let { ModelStore.freeBytesAt(it.modelsRoot) }

    fun start(allowCellular: Boolean = false, onComplete: () -> Unit = {}) {
        val s = store ?: return
        if (activeJob?.isActive == true) return
        val dl = ModelDownloader(s)
        activeDownloader = dl
        activeJob = scope.launch {
            val result = dl.run(allowCellular = allowCellular) { prog ->
                _progress.value = prog
            }
            if (result.isSuccess) onComplete()
        }
    }

    fun pause() {
        activeDownloader?.requestStop()
    }

    fun cancelAndDelete() {
        activeDownloader?.requestStop()
        activeJob?.cancel()
        store?.deletePartial()
        _progress.value = initialProgress()
    }
}
