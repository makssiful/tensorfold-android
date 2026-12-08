package com.thinkoff.tensorfold.models.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class DownloadProgress(
    val phase: Phase,
    val bytesDone: Long,
    val totalBytes: Long,
    val currentFile: String = "",
    val fileIndex: Int = 0,
    val fileCount: Int = 0,
    val bytesPerSecond: Double? = null,
    val message: String? = null,
) {
    enum class Phase { IDLE, DOWNLOADING, VERIFYING, PAUSED, COMPLETE, FAILED }

    val fraction: Float
        get() = if (totalBytes > 0) (bytesDone.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
}

/**
 * Resumable HTTP Range downloader for pinned Hugging Face manifests.
 * Downloads each file in bounded segments into `<folder>.partial/<file>.part`, verifies SHA-256
 * before renaming, and only promotes `<folder>.partial` -> `<folder>` once every file passes.
 */
class ModelDownloader(
    private val store: ModelStore,
    private val baseUrl: String = ModelManifest.DEFAULT_HF_BASE,
    private val segmentBytes: Long = 16L shl 20, // 16 MiB segments
    private val maxRetries: Int = 4,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
) {
    private val manifest = store.manifest

    @Volatile
    private var stopRequested = false

    fun requestStop() {
        stopRequested = true
    }

    fun run(
        allowCellular: Boolean = false,
        onProgress: (DownloadProgress) -> Unit = {},
    ): Result<java.io.File> {
        stopRequested = false
        if (!manifest.isPinned) {
            return Result.failure(IllegalStateException("Refusing unpinned manifest revision: ${manifest.revision}"))
        }
        if (store.finalExists) {
            onProgress(
                DownloadProgress(
                    phase = DownloadProgress.Phase.COMPLETE,
                    bytesDone = manifest.totalBytes,
                    totalBytes = manifest.totalBytes,
                    fileIndex = manifest.files.size,
                    fileCount = manifest.files.size,
                ),
            )
            return Result.success(store.finalDir)
        }

        val space = SpaceDecision.decide(
            bytesOnDisk = manifest.bytesOnDisk,
            alreadyThere = store.bytesPresent(),
            free = ModelStore.freeBytesAt(store.modelsRoot),
        )
        if (!space.allowsStart && space is SpaceDecision.TooSmall) {
            val msg = "Need ${PlainFormat.bytes(space.needed)} free, only ${PlainFormat.bytes(space.free)} available"
            onProgress(DownloadProgress(DownloadProgress.Phase.FAILED, store.bytesPresent(), manifest.totalBytes, message = msg))
            return Result.failure(IOException(msg))
        }

        store.preparePartial(allowCellular)
        val rate = RateEstimator()
        var bytesDone = store.bytesPresent()
        val startNanos = System.nanoTime()
        rate.add(bytesDone, 0.0)

        try {
            for (i in manifest.files.indices) {
                if (stopRequested) {
                    store.writeState(DownloadState(manifest.revision, allowCellular, paused = true))
                    onProgress(DownloadProgress(DownloadProgress.Phase.PAUSED, bytesDone, manifest.totalBytes, manifest.files[i].path, i, manifest.files.size))
                    return Result.failure(InterruptedException("Paused"))
                }
                val spec = manifest.files[i]
                if (store.verifiedFile(i).isFile && store.verifiedFile(i).length() == spec.size) {
                    continue
                }
                val part = store.partFile(i)
                var partSize = if (part.isFile) part.length() else 0L
                if (partSize > spec.size) {
                    part.delete()
                    partSize = 0L
                }

                val missing = SegmentPlanner.missing(spec.size, partSize, emptyList(), segmentBytes)
                for (range in missing) {
                    if (stopRequested) {
                        store.writeState(DownloadState(manifest.revision, allowCellular, paused = true))
                        onProgress(DownloadProgress(DownloadProgress.Phase.PAUSED, bytesDone, manifest.totalBytes, spec.path, i, manifest.files.size))
                        return Result.failure(InterruptedException("Paused"))
                    }
                    val url = manifest.urlFor(spec, baseUrl)
                    val fetchedWhole = fetchRangeWithRetry(url, spec, i, range) { chunkDelta ->
                        bytesDone += chunkDelta
                        val elapsed = (System.nanoTime() - startNanos) / 1e9
                        rate.add(bytesDone, elapsed)
                        onProgress(
                            DownloadProgress(
                                phase = DownloadProgress.Phase.DOWNLOADING,
                                bytesDone = bytesDone.coerceAtMost(manifest.totalBytes),
                                totalBytes = manifest.totalBytes,
                                currentFile = spec.path,
                                fileIndex = i,
                                fileCount = manifest.files.size,
                                bytesPerSecond = rate.bytesPerSecond,
                            ),
                        )
                    }
                    if (fetchedWhole) break
                }

                onProgress(
                    DownloadProgress(
                        phase = DownloadProgress.Phase.VERIFYING,
                        bytesDone = bytesDone.coerceAtMost(manifest.totalBytes),
                        totalBytes = manifest.totalBytes,
                        currentFile = spec.path,
                        fileIndex = i,
                        fileCount = manifest.files.size,
                    ),
                )
                if (!store.promoteVerifiedFile(i, shouldStop = { stopRequested })) {
                    if (stopRequested) {
                        store.writeState(DownloadState(manifest.revision, allowCellular, paused = true))
                        return Result.failure(InterruptedException("Paused"))
                    }
                    throw IOException("SHA-256 verification failed for ${spec.path}")
                }
            }

            val finalDir = store.finalizeModel()
            onProgress(
                DownloadProgress(
                    phase = DownloadProgress.Phase.COMPLETE,
                    bytesDone = manifest.totalBytes,
                    totalBytes = manifest.totalBytes,
                    fileIndex = manifest.files.size,
                    fileCount = manifest.files.size,
                ),
            )
            return Result.success(finalDir)
        } catch (e: Exception) {
            if (!stopRequested) {
                store.writeState(DownloadState(manifest.revision, allowCellular, paused = false, message = e.message))
                onProgress(DownloadProgress(DownloadProgress.Phase.FAILED, store.bytesPresent(), manifest.totalBytes, message = e.message))
            }
            return Result.failure(e)
        }
    }

    private fun fetchRangeWithRetry(
        urlStr: String,
        spec: ModelManifest.ManifestFile,
        fileIndex: Int,
        range: ByteRange,
        onBytes: (Long) -> Unit,
    ): Boolean {
        var attempt = 0
        var lastReason = "download failed"
        while (attempt < maxRetries) {
            attempt++
            if (stopRequested) throw InterruptedException("Paused")
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("Range", range.httpRange)
                setRequestProperty("User-Agent", "TensorFold-Android/0.1")
            }
            try {
                val status = conn.responseCode
                val contentRange = conn.getHeaderField("Content-Range")
                if (status == 200 || status == 206) {
                    val tmp = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(256 * 1024)
                    var got = 0L
                    val writeOffset = if (status == 200) 0L else range.offset
                    conn.inputStream.use { input ->
                        var pos = writeOffset
                        while (true) {
                            if (stopRequested) throw InterruptedException("Paused")
                            val n = input.read(buf)
                            if (n <= 0) break
                            store.appendPart(fileIndex, pos, buf, n)
                            pos += n
                            got += n
                            onBytes(n.toLong())
                        }
                    }
                    tmp.close()
                    when (val outcome = SegmentOutcome.decide(status, contentRange, got, range, spec.size)) {
                        is SegmentOutcome.Segment -> return false
                        is SegmentOutcome.WholeFile -> return true
                        is SegmentOutcome.Retry -> lastReason = outcome.reason
                        is SegmentOutcome.Fatal -> throw IOException(outcome.reason)
                    }
                } else {
                    when (val outcome = SegmentOutcome.decide(status, contentRange, 0L, range, spec.size)) {
                        is SegmentOutcome.Retry -> lastReason = outcome.reason
                        is SegmentOutcome.Fatal -> throw IOException(outcome.reason)
                        else -> lastReason = "unexpected HTTP $status"
                    }
                }
            } catch (e: IOException) {
                if (attempt >= maxRetries) throw e
                lastReason = e.message ?: "network error"
            } finally {
                conn.disconnect()
            }
            Thread.sleep((attempt * 500L).coerceAtMost(2_000L))
        }
        throw IOException(lastReason)
    }
}
