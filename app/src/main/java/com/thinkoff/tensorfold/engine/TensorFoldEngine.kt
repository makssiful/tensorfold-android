package com.thinkoff.tensorfold.engine

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Locale

enum class ModelFamily(
    val id: String,
    val displayName: String,
    val shortName: String,
    val specSubtitle: String,
    val defaultCacheMB: Int,
    val cacheChoicesMB: List<Int>,
    val engineNeedMB: Int,
    val greedyPromptTokens: IntArray,
    val greedyReferenceIds: IntArray,
) {
    QWEN4(
        id = "qwen4",
        displayName = "Qwen4-35B-A3B",
        shortName = "Qwen4",
        specSubtitle = "35B MoE · Q8 + NVFP4",
        defaultCacheMB = 1536,
        cacheChoicesMB = listOf(256, 512, 1024, 1536, 2048, 2560, 3072),
        engineNeedMB = 2900,
        greedyPromptTokens = intArrayOf(9419),
        greedyReferenceIds = intArrayOf(
            11, 353, 2688, 4313, 310, 1236, 264, 4145, 1746, 1332, 488, 599, 310, 4066, 383, 264,
            3037, 310, 1236, 264, 3542, 7538, 13, 353, 599, 279, 1970, 364, 279, 3542, 28055, 11,
        ),
    );

    val missingModelHint: String
        get() = "No Qwen4 model found. Download inside the app or copy Qwen4-35B-A3B-NVFP4 (with config.json) via USB/ADB into the app's models folder."

    companion object {
        val offered: List<ModelFamily> = entries
        fun fromId(id: String?): ModelFamily? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

data class EngineConfig(
    val modelDir: File,
    val contextTokens: Int = 4096,
    val cacheMB: Int = 1536,
    val forecastExperts: Int = 2,
    val cpuThreads: Int = 0, // 0 = auto
)

data class TurnStats(
    val rc: Int = 0,
    val loadSeconds: Double = 0.0,
    val prefillSeconds: Double = 0.0,
    val decodeSeconds: Double = 0.0,
    val prefillTokPerSec: Double = 0.0,
    val decodeTokPerSec: Double = 0.0,
    val promptTokens: Int = 0,
    val generatedTokens: Int = 0,
    val contextTokens: Int = 0,
    val peakFootprintBytes: Long = 0,
    val currentFootprintBytes: Long = 0,
    val errorName: String = "",
)

data class GreedyCheckResult(
    val lines: List<String>,
    val matched: Boolean,
)

data class DeviceCapabilities(
    val totalRamBytes: Long = 0,
    val availableRamBytes: Long = 0,
    val rssBytes: Long = 0,
    val peakRssBytes: Long = 0,
    val cpuCores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
    val budgetTierGb: Int = 8,
    val recommendedCacheMb: Int = 1536,
    val vulkanAvailable: Boolean = false,
    val vulkanApiVersion: String = "n/a",
    val vulkanDeviceName: String = "none",
    val vulkanDeviceLocalBytes: Long = 0,
    val vulkanSubgroupSize: Int = 0,
    val vulkanFp16: Boolean = false,
    val vulkanStorage16Bit: Boolean = false,
    val activeBackend: String = "cpu-fsr",
)

interface TensorFoldEngine {
    val family: ModelFamily
    val isLoaded: Boolean
    fun load(config: EngineConfig): TurnStats
    fun generate(prompt: String, maxTokens: Int, temperature: Float, onToken: (String) -> Boolean): TurnStats
    fun prime(): TurnStats
    fun reset()
    fun close()
    fun greedyCheck(config: EngineConfig): GreedyCheckResult
}

object EngineMemory {
    data class Footprint(val nowBytes: Long, val peakBytes: Long, val availableBytes: Long)

    fun probeDevice(): DeviceCapabilities {
        if (!NativeBridge.isLoaded) {
            return DeviceCapabilities(activeBackend = "native-unavailable (${NativeBridge.loadError ?: "unknown"})")
        }
        val longs = LongArray(16)
        val strings = arrayOfNulls<String>(2)
        NativeBridge.nativeProbeDevice(longs, strings)
        val vkAvail = longs[7] != 0L
        return DeviceCapabilities(
            totalRamBytes = longs[0],
            availableRamBytes = longs[1],
            rssBytes = longs[2],
            peakRssBytes = longs[3],
            cpuCores = longs[4].toInt().coerceAtLeast(1),
            budgetTierGb = longs[5].toInt().coerceAtLeast(6),
            recommendedCacheMb = longs[6].toInt().coerceAtLeast(256),
            vulkanAvailable = vkAvail,
            vulkanApiVersion = if (vkAvail) "${longs[8]}.${longs[9]}" else "n/a",
            vulkanDeviceName = strings[0]?.takeIf { it.isNotBlank() } ?: "none",
            vulkanDeviceLocalBytes = longs[12],
            vulkanSubgroupSize = longs[13].toInt(),
            vulkanFp16 = longs[14] != 0L,
            vulkanStorage16Bit = longs[15] != 0L,
            activeBackend = strings[1]?.takeIf { it.isNotBlank() } ?: "cpu-fsr",
        )
    }

    fun footprint(): Footprint {
        if (!NativeBridge.isLoaded) return Footprint(0, 0, 0)
        val out = LongArray(3)
        NativeBridge.nativeMemoryRss(out)
        return Footprint(nowBytes = out[0], peakBytes = out[1], availableBytes = out[2])
    }

    fun formatGiB(bytes: Long): String =
        String.format(Locale.US, "%.2f GiB", bytes.coerceAtLeast(0).toDouble() / 1073741824.0)

    fun formatMB(mb: Int): String =
        if (mb >= 1024) String.format(Locale.US, "%.1f GB", mb.toDouble() / 1024.0) else "$mb MB"

    fun clampCacheMB(family: ModelFamily, requestedMB: Int, availableBytes: Long): Int {
        val availableMB = (availableBytes / 1048576L).toInt()
        if (availableMB <= 0) return requestedMB
        val fits = ((availableMB - family.engineNeedMB) / 64 * 64).coerceAtLeast(128)
        return requestedMB.coerceAtMost(fits)
    }
}

object ModelDiscovery {
    private val json = Json { ignoreUnknownKeys = true }

    fun modelsRoot(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, "models").apply { mkdirs() }
    }

    fun directory(root: File, family: ModelFamily): File? {
        if (!root.isDirectory) return null
        val candidates = mutableListOf<File>()
        if (File(root, "config.json").isFile) candidates += root
        root.listFiles()?.forEach { child ->
            if (child.isDirectory && !child.name.endsWith(".partial") && File(child, "config.json").isFile) {
                candidates += child
            }
        }
        return candidates.firstOrNull { matches(it, family) }
    }

    fun availableFamilies(root: File): List<ModelFamily> =
        ModelFamily.offered.filter { directory(root, it) != null }

    internal fun matches(dir: File, family: ModelFamily): Boolean {
        val name = dir.name.lowercase(Locale.US)
        val configFile = File(dir, "config.json")
        var modelType = ""
        if (configFile.isFile) {
            runCatching {
                val obj = json.parseToJsonElement(configFile.readText()) as? JsonObject
                if (obj != null) {
                    modelType = obj["model_type"]?.jsonPrimitive?.content?.lowercase(Locale.US).orEmpty()
                    val archs = (obj["architectures"] as? JsonArray)
                        ?.mapNotNull { runCatching { it.jsonPrimitive.content.lowercase(Locale.US) }.getOrNull() }
                        .orEmpty()
                    if (archs.isNotEmpty()) modelType += " " + archs.joinToString(" ")
                }
            }
        }
        return when (family) {
            ModelFamily.QWEN4 -> modelType.contains("qwen") || name.contains("qwen")
        }
    }
}

class Qwen4Engine : TensorFoldEngine {
    override val family: ModelFamily = ModelFamily.QWEN4

    @Volatile
    private var handle: Long = 0L

    override val isLoaded: Boolean
        get() = handle != 0L

    private fun applyProfile(config: EngineConfig) {
        if (!NativeBridge.isLoaded) return
        NativeBridge.nativeSetEnv("TF_QWEN4_ROUTED", "1", false)
        NativeBridge.nativeSetEnv("TF_QWEN4_RESIDENT_Q8", "1", false)
        NativeBridge.nativeSetEnv("TF_QWEN4_EXPERT_FORECAST", config.forecastExperts.toString(), false)
        NativeBridge.nativeSetEnv("TF_QWEN4_EXPERT_CACHE_MB", config.cacheMB.toString(), true)
        if (config.cpuThreads > 0) {
            NativeBridge.nativeSetEnv("TF_QWEN4_CPU_THREADS", config.cpuThreads.toString(), true)
        }
        NativeBridge.nativeSetEnv(
            "TF_QWEN4_SYSTEM",
            "You are running entirely on this Android phone through the TensorFold engine. " +
                "You work offline and need no internet connection. The app reads your answers aloud when the user asks by voice.",
            false,
        )
    }

    override fun load(config: EngineConfig): TurnStats {
        close()
        if (!NativeBridge.isLoaded) {
            error("Native TensorFold library not loaded: ${NativeBridge.loadError ?: "unknown"}")
        }
        applyProfile(config)
        val metrics = DoubleArray(5)
        val counts = LongArray(4)
        val err = arrayOfNulls<String>(1)
        val h = NativeBridge.nativeOpen(config.modelDir.absolutePath, config.contextTokens, metrics, counts, err)
        val fp = EngineMemory.footprint()
        if (h == 0L) {
            error("load failed: ${err[0] ?: "unknown"}")
        }
        handle = h
        return TurnStats(
            rc = 0,
            loadSeconds = metrics[0],
            peakFootprintBytes = fp.peakBytes,
            currentFootprintBytes = fp.nowBytes,
        )
    }

    override fun generate(
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        onToken: (String) -> Boolean,
    ): TurnStats {
        val h = handle
        if (h == 0L) return TurnStats(rc = -1, errorName = "NotLoaded")
        val metrics = DoubleArray(5)
        val counts = LongArray(4)
        val err = arrayOfNulls<String>(1)
        val cb = object : NativeBridge.TokenCallback {
            override fun onTokenBytes(utf8: ByteArray): Boolean = onToken(String(utf8, Charsets.UTF_8))
        }
        val rc = NativeBridge.nativeChat(
            h,
            prompt.toByteArray(Charsets.UTF_8),
            maxTokens,
            temperature,
            cb,
            metrics,
            counts,
            err,
        )
        val fp = EngineMemory.footprint()
        return TurnStats(
            rc = rc,
            loadSeconds = metrics[0],
            prefillSeconds = metrics[1],
            decodeSeconds = metrics[2],
            prefillTokPerSec = metrics[3],
            decodeTokPerSec = metrics[4],
            promptTokens = counts[1].toInt(),
            generatedTokens = counts[2].toInt(),
            contextTokens = counts[3].toInt(),
            peakFootprintBytes = fp.peakBytes,
            currentFootprintBytes = fp.nowBytes,
            errorName = err[0].orEmpty(),
        )
    }

    override fun prime(): TurnStats {
        val h = handle
        if (h == 0L) return TurnStats(rc = -1, errorName = "NotLoaded")
        val metrics = DoubleArray(5)
        val counts = LongArray(4)
        val err = arrayOfNulls<String>(1)
        val rc = NativeBridge.nativePrime(h, metrics, counts, err)
        return TurnStats(
            rc = rc,
            prefillSeconds = metrics[1],
            prefillTokPerSec = metrics[3],
            promptTokens = counts[1].toInt(),
            contextTokens = counts[3].toInt(),
            errorName = err[0].orEmpty(),
        )
    }

    override fun reset() {
        val h = handle
        if (h == 0L) error("engine not loaded")
        if (NativeBridge.nativeReset(h) != 0) error("tf_qwen4_reset failed")
    }

    override fun close() {
        val h = handle
        if (h != 0L) {
            handle = 0L
            NativeBridge.nativeClose(h)
        }
    }

    override fun greedyCheck(config: EngineConfig): GreedyCheckResult {
        close()
        if (!NativeBridge.isLoaded) {
            return GreedyCheckResult(
                lines = listOf("error: native library unavailable (${NativeBridge.loadError ?: "unknown"})"),
                matched = false,
            )
        }
        applyProfile(config)
        val prompt = family.greedyPromptTokens
        val out = IntArray(family.greedyReferenceIds.size)
        val metrics = DoubleArray(5)
        val counts = LongArray(4)
        val err = arrayOfNulls<String>(1)
        val rc = NativeBridge.nativeGreedy(
            config.modelDir.absolutePath,
            prompt,
            out,
            config.contextTokens,
            metrics,
            counts,
            err,
        )
        val fp = EngineMemory.footprint()
        val lines = mutableListOf(
            "model: ${config.modelDir.name}",
            "cache: ${EngineMemory.formatMB(config.cacheMB)}",
            "available: ${EngineMemory.formatGiB(fp.availableBytes)}",
        )
        if (rc != 0) lines += "error: ${err[0] ?: "unknown"}"
        lines += String.format(Locale.US, "load %.1f s, prefill %.2f s", metrics[0], metrics[1])
        lines += String.format(Locale.US, "decode %.2f tok/s (%d tokens)", metrics[4], counts[2].toInt())
        lines += "peak RSS ${EngineMemory.formatGiB(fp.peakBytes)}, now ${EngineMemory.formatGiB(fp.nowBytes)}"
        val generated = counts[2].toInt().coerceIn(0, out.size)
        val ids = out.copyOfRange(0, generated)
        val matched = rc == 0 && ids.contentEquals(family.greedyReferenceIds)
        lines += if (matched) "ids MATCH the server reference" else "ids DIFFER from the server reference"
        lines += "ids: ${ids.joinToString(" ")}"
        return GreedyCheckResult(lines = lines, matched = matched)
    }
}
