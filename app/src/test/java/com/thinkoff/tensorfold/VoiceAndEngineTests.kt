package com.thinkoff.tensorfold

import com.thinkoff.tensorfold.engine.EngineMemory
import com.thinkoff.tensorfold.engine.ModelDiscovery
import com.thinkoff.tensorfold.engine.ModelFamily
import com.thinkoff.tensorfold.voice.SentenceChunker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VoiceAndEngineTests {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun sentenceChunkerSplitsEarlyClausePreservesDecimalsAndStripsMarkdown() {
        val chunker = SentenceChunker()
        // First piece breaks early at comma after >= 4 words.
        val early = chunker.push("Hello from TensorFold on Android, ")
        assertEquals(listOf("Hello from TensorFold on Android,"), early)

        // Decimals like 3.5 should not split mid-sentence.
        val mid = chunker.push("running **Qwen4** v3.5 locally. Next ")
        assertEquals(listOf("running Qwen4 v3.5 locally."), mid)

        val tail = chunker.flush()
        assertEquals("Next", tail)
        assertNull(chunker.flush())
    }

    @Test
    fun engineMemoryClampsCacheBelowAvailableHeadroom() {
        assertEquals(1536, EngineMemory.clampCacheMB(ModelFamily.QWEN4, 1536, 8L shl 30))
        // With 3.5 GiB available (3584 MB), headroom = 2900 MB -> 684 MB -> 640 MB aligned to 64.
        assertEquals(640, EngineMemory.clampCacheMB(ModelFamily.QWEN4, 1536, 3584L shl 20))
        assertEquals("1.5 GB", EngineMemory.formatMB(1536))
        assertEquals("512 MB", EngineMemory.formatMB(512))
    }

    @Test
    fun modelDiscoveryIgnoresPartialAndFindsQwen4ByConfig() {
        val root = tmp.newFolder("models")
        val partial = File(root, "Qwen4-35B-A3B-NVFP4.partial").apply { mkdirs() }
        File(partial, "config.json").writeText("""{"model_type":"qwen4_moe"}""")
        assertNull(ModelDiscovery.directory(root, ModelFamily.QWEN4))

        val ready = File(root, "Qwen4-35B-A3B-NVFP4").apply { mkdirs() }
        File(ready, "config.json").writeText("""{"model_type":"qwen4_moe"}""")
        val found = ModelDiscovery.directory(root, ModelFamily.QWEN4)
        assertNotNull(found)
        assertEquals(ready.absolutePath, found!!.absolutePath)
    }
}
