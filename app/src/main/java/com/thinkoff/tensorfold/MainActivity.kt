package com.thinkoff.tensorfold

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.thinkoff.tensorfold.app.ChatSession
import com.thinkoff.tensorfold.models.ModelDownloadCenter
import com.thinkoff.tensorfold.ui.ChatScreen
import com.thinkoff.tensorfold.ui.ModelDownloadSheet
import com.thinkoff.tensorfold.ui.SettingsSheet
import com.thinkoff.tensorfold.ui.TensorFoldTheme
import com.thinkoff.tensorfold.voice.VoiceChat

class MainActivity : ComponentActivity() {
    private val session: ChatSession by viewModels()
    private lateinit var downloadCenter: ModelDownloadCenter
    private lateinit var voiceChat: VoiceChat

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        downloadCenter = ModelDownloadCenter(this)
        voiceChat = VoiceChat(this) { spoken ->
            session.send(spoken)
        }
        session.onTurnStarted = { voiceChat.onAssistantTurnStarted() }
        session.onAssistantPiece = { piece -> voiceChat.onAssistantPiece(piece) }
        session.onTurnFinished = { voiceChat.onAssistantTurnFinished() }

        setContent {
            TensorFoldTheme {
                val state by session.uiState.collectAsState()
                val voice by voiceChat.state.collectAsState()
                var showModels by remember { mutableStateOf(false) }
                var showSettings by remember { mutableStateOf(false) }

                val micPermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    if (granted) voiceChat.startListening(handsFree = true)
                }

                LaunchedEffect(Unit) {
                    session.refreshModels(autoLoad = true)
                }

                ChatScreen(
                    state = state,
                    voice = voice,
                    onSend = { text ->
                        voiceChat.stopAll()
                        session.send(text)
                    },
                    onStop = {
                        session.stop()
                        voiceChat.stopAll()
                    },
                    onReset = {
                        voiceChat.stopAll()
                        session.resetChat()
                    },
                    onToggleMic = {
                        if (voice.listening || voice.handsFree) {
                            voiceChat.stopAll()
                        } else {
                            val granted = ContextCompat.checkSelfPermission(
                                this,
                                Manifest.permission.RECORD_AUDIO,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                voiceChat.startListening(handsFree = true)
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                    onOpenModels = { showModels = true },
                    onOpenSettings = { showSettings = true },
                )

                if (showModels) {
                    ModelDownloadSheet(
                        downloadCenter = downloadCenter,
                        onDismiss = { showModels = false },
                        onModelReady = { session.refreshModels(autoLoad = true) },
                    )
                }

                if (showSettings) {
                    SettingsSheet(
                        state = state,
                        onSelectCacheMB = { session.setCacheMB(it) },
                        onSelectCpuThreads = { session.setCpuThreads(it) },
                        onToggleSampling = { session.setSampling(it) },
                        onRunGreedyCheck = { session.runGreedyCheck() },
                        onDismiss = { showSettings = false },
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        voiceChat.shutdown()
    }
}
