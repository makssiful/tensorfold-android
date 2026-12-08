package com.thinkoff.tensorfold.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thinkoff.tensorfold.models.ModelDownloadCenter
import com.thinkoff.tensorfold.models.core.DownloadProgress
import com.thinkoff.tensorfold.models.core.PlainFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelDownloadSheet(
    downloadCenter: ModelDownloadCenter,
    onDismiss: () -> Unit,
    onModelReady: () -> Unit,
) {
    val progress by downloadCenter.progress.collectAsState()
    val manifest = downloadCenter.manifest
    var allowCellular by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = TFTheme.Surface,
        contentColor = TFTheme.TextSoft,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Text("Model Manager", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(12.dp))

            if (manifest == null) {
                Text("Bundled qwen4.manifest.json could not be loaded.", color = TFTheme.HotPink)
            } else {
                Text(manifest.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Text(
                    "${manifest.repo} · ${PlainFormat.bytes(manifest.totalBytes)} · ${manifest.license.name}",
                    fontSize = 13.sp,
                    color = TFTheme.TextMuted,
                )
                Spacer(Modifier.height(8.dp))

                val free = downloadCenter.freeBytes()
                if (free != null) {
                    Text(
                        "Free storage: ${PlainFormat.bytes(free)}",
                        fontSize = 13.sp,
                        color = TFTheme.Lavender,
                    )
                }

                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(TFTheme.SurfaceRaised)
                        .padding(12.dp),
                ) {
                    Text("Attribution & Licence", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    Spacer(Modifier.height(4.dp))
                    manifest.attribution.forEach { line ->
                        Text(line, fontSize = 12.sp, color = TFTheme.TextMuted)
                        Spacer(Modifier.height(2.dp))
                    }
                    Text(
                        "Pinned commit: ${manifest.revision.take(12)}… (SHA-256 verified per file)",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TFTheme.TextDim,
                    )
                }

                Spacer(Modifier.height(14.dp))
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = TFTheme.HotPink,
                    trackColor = TFTheme.SurfaceRaised,
                )
                Spacer(Modifier.height(6.dp))
                val statusText = when (progress.phase) {
                    DownloadProgress.Phase.IDLE -> "Not downloaded yet (${PlainFormat.bytes(manifest.totalBytes)})"
                    DownloadProgress.Phase.DOWNLOADING -> {
                        val eta = progress.bytesPerSecond?.let { bps ->
                            val rem = (progress.totalBytes - progress.bytesDone).coerceAtLeast(0)
                            PlainFormat.timeLeft(if (bps > 1.0) rem / bps else null)
                        } ?: "Starting…"
                        "${PlainFormat.bytes(progress.bytesDone)} / ${PlainFormat.bytes(progress.totalBytes)} · $eta"
                    }
                    DownloadProgress.Phase.VERIFYING -> "Verifying SHA-256 (${progress.currentFile})…"
                    DownloadProgress.Phase.PAUSED -> "Paused (${PlainFormat.bytes(progress.bytesDone)} / ${PlainFormat.bytes(progress.totalBytes)})"
                    DownloadProgress.Phase.COMPLETE -> "Installed and verified"
                    DownloadProgress.Phase.FAILED -> "Failed: ${progress.message ?: "unknown error"}"
                }
                Text(statusText, fontSize = 13.sp, color = TFTheme.TextSoft)

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = allowCellular, onCheckedChange = { allowCellular = it })
                    Text("Allow cellular data (recommended: Wi-Fi only)", fontSize = 13.sp, color = TFTheme.TextMuted)
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (progress.phase) {
                        DownloadProgress.Phase.DOWNLOADING, DownloadProgress.Phase.VERIFYING -> {
                            OutlinedButton(
                                onClick = { downloadCenter.pause() },
                                modifier = Modifier.weight(1f),
                            ) { Text("Pause") }
                            OutlinedButton(
                                onClick = { downloadCenter.cancelAndDelete() },
                                modifier = Modifier.weight(1f),
                            ) { Text("Cancel") }
                        }
                        DownloadProgress.Phase.COMPLETE -> {
                            Button(
                                onClick = {
                                    onModelReady()
                                    onDismiss()
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = TFTheme.DeepMagenta),
                            ) { Text("Use Model") }
                        }
                        else -> {
                            Button(
                                onClick = { downloadCenter.start(allowCellular = allowCellular, onComplete = onModelReady) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = TFTheme.DeepMagenta),
                            ) {
                                Text(if (progress.phase == DownloadProgress.Phase.PAUSED) "Resume" else "Download")
                            }
                            if (progress.phase == DownloadProgress.Phase.PAUSED || progress.phase == DownloadProgress.Phase.FAILED) {
                                OutlinedButton(
                                    onClick = { downloadCenter.cancelAndDelete() },
                                    modifier = Modifier.weight(1f),
                                ) { Text("Delete Partial") }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(TFTheme.SurfaceRaised)
                        .padding(12.dp),
                ) {
                    Text("Or copy over USB (ADB)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "adb push Qwen4-35B-A3B-NVFP4 /sdcard/Android/data/com.thinkoff.tensorfold/files/models/",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TFTheme.Lavender,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
