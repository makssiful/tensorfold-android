package com.thinkoff.tensorfold.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thinkoff.tensorfold.app.ChatUiState
import com.thinkoff.tensorfold.engine.EngineMemory

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsSheet(
    state: ChatUiState,
    onSelectCacheMB: (Int) -> Unit,
    onSelectCpuThreads: (Int) -> Unit,
    onToggleSampling: (Boolean) -> Unit,
    onRunGreedyCheck: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var showLicences by remember { mutableStateOf(false) }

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
            Text("Engine & Device", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(12.dp))

            // Device & Vulkan capability probe card
            val dev = state.device
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(TFTheme.SurfaceRaised)
                    .padding(12.dp),
            ) {
                Text("Android Hardware Probe", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Spacer(Modifier.height(6.dp))
                Text(
                    "RAM: ${EngineMemory.formatGiB(dev.totalRamBytes)} total · ${EngineMemory.formatGiB(dev.availableRamBytes)} available (Tier: ${dev.budgetTierGb} GB)",
                    fontSize = 12.sp,
                    color = TFTheme.TextSoft,
                )
                Text(
                    "CPU: ${dev.cpuCores} cores · Backend: ${dev.activeBackend}",
                    fontSize = 12.sp,
                    color = TFTheme.TextMuted,
                )
                val vkLine = if (dev.vulkanAvailable) {
                    "Vulkan ${dev.vulkanApiVersion}: ${dev.vulkanDeviceName} (subgroups=${dev.vulkanSubgroupSize}, fp16=${dev.vulkanFp16}, 16bit=${dev.vulkanStorage16Bit})"
                } else {
                    "Vulkan: not detected"
                }
                Text(vkLine, fontSize = 12.sp, color = TFTheme.Lavender)
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "Expert Cache Size (Recommended: ${EngineMemory.formatMB(dev.recommendedCacheMb)})",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                state.selectedModel.cacheChoicesMB.forEach { mb ->
                    FilterChip(
                        selected = state.cacheMB == mb,
                        onClick = { onSelectCacheMB(mb) },
                        label = { Text(EngineMemory.formatMB(mb)) },
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("CPU Worker Threads", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 2, 4, 6, 8).forEach { count ->
                    FilterChip(
                        selected = state.cpuThreads == count,
                        onClick = { onSelectCpuThreads(count) },
                        label = { Text(if (count == 0) "Auto" else "$count") },
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Sampling (temp 0.7, top-k 20, top-p 0.95)", fontSize = 14.sp, color = Color.White)
                    Text("Off = deterministic greedy decoding", fontSize = 12.sp, color = TFTheme.TextMuted)
                }
                Switch(checked = state.sampling, onCheckedChange = onToggleSampling)
            }

            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onRunGreedyCheck,
                enabled = !state.checking,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = TFTheme.DeepMagenta),
            ) {
                Text(if (state.checking) "Running Greedy Reference Check…" else "Run Greedy Reference Check")
            }

            state.checkResult?.let { result ->
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(TFTheme.SurfaceRaised)
                        .padding(12.dp),
                ) {
                    Text(
                        if (result.matched) "REFERENCE MATCH" else "REFERENCE CHECK RESULT",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (result.matched) Color(0xFF4ADE80) else TFTheme.HotPink,
                    )
                    Spacer(Modifier.height(4.dp))
                    result.lines.forEach { line ->
                        Text(line, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = TFTheme.TextSoft)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            OutlinedButton(
                onClick = { showLicences = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Acknowledgements & Licences")
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showLicences) {
        val noticeText = remember {
            buildString {
                appendLine("App: AGPL-3.0-only (based on ThinkOffApp/tensorfold-iphone).")
                appendLine("TensorFold Engine: Apache License 2.0.")
                appendLine()
                listOf("TensorFold-NOTICE.txt", "TensorFold-LICENSE.txt").forEach { name ->
                    runCatching {
                        val content = context.assets.open("acknowledgements/$name").bufferedReader().use { it.readText() }
                        appendLine("=== $name ===")
                        appendLine(content.take(2500))
                        appendLine()
                    }
                }
            }
        }
        AlertDialog(
            onDismissRequest = { showLicences = false },
            containerColor = TFTheme.Surface,
            titleContentColor = Color.White,
            textContentColor = TFTheme.TextSoft,
            title = { Text("Acknowledgements") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(noticeText, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = {
                TextButton(onClick = { showLicences = false }) { Text("Close") }
            },
        )
    }
}
