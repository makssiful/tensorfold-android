package com.thinkoff.tensorfold.models.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URLEncoder

@Serializable
data class ModelManifest(
    val schema: Int,
    val family: String,
    val name: String,
    val folder: String,
    val repo: String,
    val revision: String,
    val revisionSource: String? = null,
    val license: License,
    val attribution: List<String>,
    val totalBytes: Long,
    val hashCheck: Map<String, Int>? = null,
    val files: List<ManifestFile>,
    val copies: List<CopySpec>? = null,
    val notes: List<String>? = null,
) {
    @Serializable
    data class License(val id: String, val name: String, val url: String)

    @Serializable
    data class ManifestFile(val path: String, val size: Long, val sha256: String)

    @Serializable
    data class CopySpec(val path: String, val from: String)

    class InvalidManifestException(val why: String) : IllegalArgumentException("Invalid model manifest: $why")

    val isPinned: Boolean get() = isHex(revision, 40)
    val copyList: List<CopySpec> get() = copies.orEmpty()

    val bytesOnDisk: Long
        get() {
            val sizes = files.associate { it.path to it.size }
            return totalBytes + copyList.sumOf { sizes[it.from] ?: 0L }
        }

    fun validate() {
        if (schema != SUPPORTED_SCHEMA) throw InvalidManifestException("unknown format $schema")
        if (!isSafeComponent(folder) || folder.endsWith(ModelStore.PARTIAL_SUFFIX)) {
            throw InvalidManifestException("bad folder name")
        }
        val repoParts = repo.split("/")
        if (repoParts.size != 2 || repoParts.any { !isSafeComponent(it) }) {
            throw InvalidManifestException("bad repo id")
        }
        if (revision.isEmpty() || !isSafeComponent(revision)) {
            throw InvalidManifestException("bad revision")
        }
        if (files.isEmpty()) throw InvalidManifestException("no files")
        val seen = HashSet<String>()
        var sum = 0L
        for (file in files) {
            if (!isSafePath(file.path)) throw InvalidManifestException("bad path ${file.path}")
            if (!seen.add(file.path)) throw InvalidManifestException("${file.path} is listed twice")
            if (file.size < 0) throw InvalidManifestException("bad size for ${file.path}")
            if (!isHex(file.sha256, 64)) throw InvalidManifestException("bad sha256 for ${file.path}")
            sum += file.size
        }
        if (sum != totalBytes) throw InvalidManifestException("file sizes do not sum to totalBytes")
        for (copy in copyList) {
            if (!isSafePath(copy.path)) throw InvalidManifestException("bad path ${copy.path}")
            if (files.none { it.path == copy.from }) {
                throw InvalidManifestException("${copy.path} copies missing file ${copy.from}")
            }
            if (!seen.add(copy.path)) throw InvalidManifestException("${copy.path} is listed twice")
        }
    }

    fun urlFor(file: ManifestFile, baseUrl: String = DEFAULT_HF_BASE): String {
        val cleanBase = baseUrl.trimEnd('/')
        val encodedRepo = repo.split("/").joinToString("/") { encodeSegment(it) }
        val encodedPath = file.path.split("/").joinToString("/") { encodeSegment(it) }
        return "$cleanBase/$encodedRepo/resolve/${encodeSegment(revision)}/$encodedPath"
    }

    companion object {
        const val SUPPORTED_SCHEMA = 1
        const val DEFAULT_HF_BASE = "https://huggingface.co"

        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): ModelManifest {
            val manifest = try {
                json.decodeFromString(serializer(), text)
            } catch (e: Exception) {
                throw InvalidManifestException("manifest could not be parsed: ${e.message}")
            }
            manifest.validate()
            return manifest
        }

        private fun encodeSegment(segment: String): String =
            URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

        internal fun isHex(s: String, count: Int): Boolean =
            s.length == count && s.all { it in '0'..'9' || it in 'a'..'f' }

        internal fun isSafeComponent(s: String): Boolean =
            s.isNotEmpty() &&
                s != "." &&
                s != ".." &&
                !s.contains('/') &&
                !s.contains('\\') &&
                !s.startsWith(ModelStore.PRIVATE_PREFIX) &&
                !s.endsWith(ModelStore.PART_SUFFIX)

        internal fun isSafePath(path: String): Boolean {
            if (path.isEmpty() || path.startsWith("/") || path.endsWith("/")) return false
            return path.split("/").all { isSafeComponent(it) }
        }
    }
}
