package com.thinkoff.tensorfold.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thinkoff.tensorfold.R
import com.thinkoff.tensorfold.app.ChatMessage
import com.thinkoff.tensorfold.app.ChatUiState
import com.thinkoff.tensorfold.app.SessionPhase
import com.thinkoff.tensorfold.voice.VoiceUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: ChatUiState,
    voice: VoiceUiState,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onReset: () -> Unit,
    onToggleMic: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text?.length) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Scaffold(
        containerColor = TFTheme.Bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = TFTheme.Bg,
                    titleContentColor = Color.White,
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(R.drawable.tensorfold_logo),
                            contentDescription = "TensorFold",
                            modifier = Modifier.size(28.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(state.selectedModel.displayName, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text(state.selectedModel.specSubtitle, fontSize = 11.sp, color = TFTheme.TextMuted)
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onOpenModels) {
                        Icon(Icons.Default.CloudDownload, contentDescription = "Models", tint = TFTheme.Lavender)
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Tune, contentDescription = "Engine Settings", tint = TFTheme.TextSoft)
                    }
                    IconButton(onClick = onReset, enabled = state.phase !is SessionPhase.Generating) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "New Chat", tint = TFTheme.TextMuted)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            // Live telemetry bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TFTheme.Surface)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = state.statusLine.ifBlank { "Offline · TensorFold Android" },
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = TFTheme.TextMuted,
                    maxLines = 1,
                )
            }

            if (state.phase is SessionPhase.Failed) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(TFTheme.SurfaceRaised)
                        .border(1.dp, TFTheme.HotPink.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                ) {
                    Column {
                        Text(state.phase.message, fontSize = 13.sp, color = TFTheme.TextSoft)
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = onOpenModels,
                            colors = ButtonDefaults.buttonColors(containerColor = TFTheme.DeepMagenta),
                        ) { Text("Open Model Manager") }
                    }
                }
            }

            // Messages list
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.messages.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Image(
                                painter = painterResource(R.drawable.tensorfold_logo),
                                contentDescription = null,
                                modifier = Modifier.size(64.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "TensorFold for Android",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Offline Qwen4-35B-A3B · Flash-streamed MoE",
                                fontSize = 13.sp,
                                color = TFTheme.TextMuted,
                            )
                        }
                    }
                }
                items(state.messages, key = { it.id }) { msg ->
                    MessageBubble(msg)
                }
            }

            if (voice.listening || voice.partialTranscript.isNotBlank()) {
                Text(
                    text = if (voice.partialTranscript.isNotBlank()) "Listening: ${voice.partialTranscript}" else "Listening (offline)…",
                    fontSize = 12.sp,
                    color = TFTheme.HotPink,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            // Composer bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TFTheme.Surface)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onToggleMic,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(if (voice.listening || voice.handsFree) TFTheme.DeepMagenta else TFTheme.SurfaceRaised),
                ) {
                    Icon(
                        if (voice.listening) Icons.Default.MicOff else Icons.Default.Mic,
                        contentDescription = "Voice",
                        tint = Color.White,
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Ask offline…", color = TFTheme.TextDim) },
                    maxLines = 4,
                    shape = RoundedCornerShape(20.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = TFTheme.HotPink,
                        unfocusedBorderColor = TFTheme.Border,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = TFTheme.TextSoft,
                    ),
                )
                Spacer(Modifier.width(8.dp))
                if (state.phase is SessionPhase.Generating) {
                    IconButton(
                        onClick = onStop,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(TFTheme.HotPink),
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = "Stop", tint = Color.White)
                    }
                } else {
                    IconButton(
                        onClick = {
                            val text = input.trim()
                            if (text.isNotEmpty()) {
                                input = ""
                                onSend(text)
                            }
                        },
                        enabled = input.isNotBlank() && state.phase !is SessionPhase.Loading,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(TFTheme.DeepMagenta),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMessage) {
    val isUser = msg.role == ChatMessage.Role.USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .then(
                    if (isUser) {
                        Modifier.background(TFTheme.UserBubbleGradient)
                    } else {
                        Modifier
                            .background(TFTheme.SurfaceRaised)
                            .border(1.dp, TFTheme.Border, RoundedCornerShape(16.dp))
                    },
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                text = msg.text.ifEmpty { "…" },
                fontSize = 14.sp,
                color = if (isUser) Color.White else TFTheme.TextSoft,
                lineHeight = 20.sp,
            )
        }
    }
}
