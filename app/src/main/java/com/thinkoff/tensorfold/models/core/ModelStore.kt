package com.thinkoff.tensorfold.models.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

/** Streaming SHA-256 over 4 MiB chunks so multi-GB safetensors shards never sit in RAM. */
object FileHasher {
    fun sha256Hex(file: File, chunkBytes: Int = 4 shl 20, shouldStop: () -> Boolean = { false }): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(chunkBytes)
        FileInputStream(file).use { input ->
            while (true) {
                if (shouldStop()) return null
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

@Serializable
data class DownloadState(
    val revision: String,
    val allowCellular: Boolean = false,
    val paused: Boolean = false,
    val message: String? = null,
)

/**
 * On-disk layout for one model download, mirroring tensorfold-iphone's ModelStore:
 *   <root>/<folder>.partial/                in-progress directory until every file passes SHA-256
 *     <path>.part                           partially downloaded file
 *     <path>                                verified file
 *     .tf-download.json                     persisted DownloadState
 *   <root>/<folder>/                        completed model after atomic rename
 */
class ModelStore(
    val manifest: ModelManifest,
    val modelsRoot: File,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val finalDir: File get() = File(modelsRoot, manifest.folder)
    val partialDir: File get() = File(modelsRoot, manifest.folder + PARTIAL_SUFFIX)
    val stateFile: File get() = File(partialDir, "${PRIVATE_PREFIX}download.json")

    val finalExists: Boolean get() = finalDir.isDirectory
    val partialExists: Boolean get() = partialDir.isDirectory

    fun verifiedFile(index: Int): File = File(partialDir, manifest.files[index].path)
    fun partFile(index: Int): File = File(partialDir, manifest.files[index].path + PART_SUFFIX)

    fun readState(): DownloadState? =
        runCatching { json.decodeFromString(DownloadState.serializer(), stateFile.readText()) }.getOrNull()

    fun writeState(state: DownloadState) {
        partialDir.mkdirs()
        val tmp = File(partialDir, "${PRIVATE_PREFIX}download.tmp")
        tmp.writeText(json.encodeToString(DownloadState.serializer(), state))
        if (!tmp.renameTo(stateFile)) {
            stateFile.writeText(tmp.readText())
            tmp.delete()
        }
    }

    fun bytesPresent(): Long {
        if (finalExists) return manifest.totalBytes
        if (!partialExists) return 0L
        var total = 0L
        for (i in manifest.files.indices) {
            val v = verifiedFile(i)
            val p = partFile(i)
            total += when {
                v.isFile -> v.length()
                p.isFile -> p.length().coerceAtMost(manifest.files[i].size)
                else -> 0L
            }
        }
        return total
    }

    fun preparePartial(allowCellular: Boolean) {
        val existing = readState()
        if (existing != null && existing.revision != manifest.revision) {
            deletePartial()
        }
        partialDir.mkdirs()
        writeState(DownloadState(revision = manifest.revision, allowCellular = allowCellular, paused = false))
    }

    fun appendPart(index: Int, offset: Long, data: ByteArray, length: Int) {
        val part = partFile(index)
        part.parentFile?.mkdirs()
        RandomAccessFile(part, "rw").use { raf ->
            raf.seek(offset)
            raf.write(data, 0, length)
        }
    }

    fun promoteVerifiedFile(index: Int, shouldStop: () -> Boolean = { false }): Boolean {
        val spec = manifest.files[index]
        val part = partFile(index)
        val dst = verifiedFile(index)
        if (dst.isFile && dst.length() == spec.size) return true
        if (!part.isFile || part.length() != spec.size) return false
        val actual = FileHasher.sha256Hex(part, shouldStop = shouldStop) ?: return false
        if (!actual.equals(spec.sha256, ignoreCase = true)) {
            part.delete()
            return false
        }
        dst.parentFile?.mkdirs()
        if (dst.exists()) dst.delete()
        if (!part.renameTo(dst)) {
            part.copyTo(dst, overwrite = true)
            part.delete()
        }
        return true
    }

    fun finalizeModel(): File {
        for (copy in manifest.copyList) {
            val src = File(partialDir, copy.from)
            val dst = File(partialDir, copy.path)
            dst.parentFile?.mkdirs()
            src.copyTo(dst, overwrite = true)
        }
        stateFile.delete()
        if (finalDir.exists()) finalDir.deleteRecursively()
        if (!partialDir.renameTo(finalDir)) {
            partialDir.copyRecursively(finalDir, overwrite = true)
            partialDir.deleteRecursively()
        }
        return finalDir
    }

    fun deletePartial() {
        if (partialDir.exists()) partialDir.deleteRecursively()
    }

    fun deleteFinal() {
        if (finalDir.exists()) finalDir.deleteRecursively()
    }

    companion object {
        const val PARTIAL_SUFFIX = ".partial"
        const val PART_SUFFIX = ".part"
        const val PRIVATE_PREFIX = ".tf-"

        fun freeBytesAt(dir: File): Long? {
            var probe: File? = dir
            while (probe != null && !probe.exists()) probe = probe.parentFile
            val usable = probe?.usableSpace ?: return null
            return if (usable > 0L) usable else null
        }
    }
}
