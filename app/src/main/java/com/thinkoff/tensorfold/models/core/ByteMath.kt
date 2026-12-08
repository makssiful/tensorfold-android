package com.thinkoff.tensorfold.models.core

import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A run of bytes of one file. */
data class ByteRange(val offset: Long, val length: Long) : Comparable<ByteRange> {
    val end: Long get() = offset + length
    val httpRange: String get() = "bytes=$offset-${end - 1}"

    override fun compareTo(other: ByteRange): Int =
        if (offset != other.offset) offset.compareTo(other.offset) else length.compareTo(other.length)
}

/** Resume arithmetic: what is on disk decides what byte ranges are still requested. */
object SegmentPlanner {
    fun missing(fileSize: Long, partSize: Long, held: List<ByteRange>, segmentBytes: Long): List<ByteRange> {
        if (fileSize <= 0 || partSize >= fileSize) return emptyList()
        val step = max(1L, segmentBytes)
        val out = mutableListOf<ByteRange>()
        var at = max(0L, partSize)

        fun fill(upTo: Long) {
            while (at < upTo) {
                val n = min(step, upTo - at)
                out += ByteRange(at, n)
                at += n
            }
        }

        for (piece in held.sorted()) {
            if (piece.length > 0 && piece.end > at) {
                fill(min(piece.offset, fileSize))
                at = max(at, min(piece.end, fileSize))
            }
        }
        fill(fileSize)
        return out
    }
}

/** Parsed `Content-Range: bytes 100-199/1234` header. */
data class ContentRange(val first: Long, val last: Long, val total: Long?) {
    companion object {
        fun parse(header: String?): ContentRange? {
            if (header == null) return null
            val text = header.trim()
            if (!text.lowercase(Locale.US).startsWith("bytes")) return null
            val rest = text.drop(5).trim()
            val halves = rest.split("/")
            if (halves.size != 2) return null
            val ends = halves[0].split("-")
            if (ends.size != 2) return null
            val first = ends[0].toLongOrNull() ?: return null
            val last = ends[1].toLongOrNull() ?: return null
            if (first < 0 || last < first) return null
            val totalText = halves[1].trim()
            if (totalText == "*") return ContentRange(first, last, null)
            val total = totalText.toLongOrNull() ?: return null
            if (total <= last) return null
            return ContentRange(first, last, total)
        }
    }
}

sealed class SegmentOutcome {
    data class Segment(val range: ByteRange) : SegmentOutcome()
    data object WholeFile : SegmentOutcome()
    data class Retry(val reason: String) : SegmentOutcome()
    data class Fatal(val reason: String) : SegmentOutcome()

    companion object {
        fun decide(
            status: Int,
            contentRange: String?,
            bodyBytes: Long,
            requested: ByteRange,
            fileSize: Long,
        ): SegmentOutcome = when (status) {
            206 -> {
                val range = ContentRange.parse(contentRange)
                    ?: return Retry("the server sent an unclear answer")
                if (range.total != null && range.total != fileSize) {
                    Fatal("the file on the server has a different size than expected")
                } else if (range.first != requested.offset || range.last >= fileSize) {
                    Retry("the server sent a different part than asked for")
                } else {
                    val length = range.last - range.first + 1
                    if (bodyBytes != length || length > requested.length) {
                        Retry("a part arrived incomplete")
                    } else {
                        Segment(ByteRange(range.first, length))
                    }
                }
            }
            200 -> if (bodyBytes == fileSize) WholeFile else Retry("a file arrived incomplete")
            401, 403 -> Fatal("the server refused the download")
            404, 410 -> Fatal("the file was not found on the server")
            408, 416, 425, 429, in 500..599 -> Retry("the server answered with error $status")
            else -> Fatal("the server answered with error $status")
        }
    }
}

sealed class SpaceDecision {
    data class Fits(val needed: Long, val free: Long) : SpaceDecision()
    data class TooSmall(val needed: Long, val free: Long) : SpaceDecision()
    data class Unknown(val needed: Long) : SpaceDecision()

    val allowsStart: Boolean get() = this !is TooSmall

    companion object {
        const val DEFAULT_MARGIN: Long = 2L shl 30

        fun decide(bytesOnDisk: Long, alreadyThere: Long, margin: Long = DEFAULT_MARGIN, free: Long?): SpaceDecision {
            val needed = max(0L, bytesOnDisk - max(0L, alreadyThere)) + max(0L, margin)
            if (free == null) return Unknown(needed)
            return if (free >= needed) Fits(needed, free) else TooSmall(needed, free)
        }
    }
}

class RateEstimator(
    var windowSeconds: Double = 30.0,
    var minimumSpanSeconds: Double = 3.0,
) {
    private val samples = ArrayDeque<Pair<Double, Long>>()

    fun reset() = samples.clear()

    fun add(bytes: Long, atSeconds: Double) {
        if (samples.isNotEmpty() && bytes < samples.last().second) samples.clear()
        samples.addLast(atSeconds to bytes)
        while (samples.size > 2 && atSeconds - samples.first().first > windowSeconds) {
            samples.removeFirst()
        }
    }

    val bytesPerSecond: Double?
        get() {
            if (samples.size < 2) return null
            val dt = samples.last().first - samples.first().first
            if (dt < minimumSpanSeconds) return null
            return (samples.last().second - samples.first().second).toDouble() / dt
        }

    fun secondsLeft(remaining: Long): Double? {
        val rate = bytesPerSecond ?: return null
        if (rate <= 1.0) return null
        return max(0L, remaining).toDouble() / rate
    }
}

object PlainFormat {
    fun bytes(n: Long): String {
        val value = max(0L, n).toDouble()
        return when {
            value >= 999_500_000.0 -> String.format(Locale.US, "%.1f GB", value / 1e9)
            value >= 999_500.0 -> String.format(Locale.US, "%.0f MB", value / 1e6)
            value >= 1000.0 -> String.format(Locale.US, "%.0f KB", value / 1e3)
            else -> "${max(0L, n)} bytes"
        }
    }

    fun timeLeft(seconds: Double?): String {
        if (seconds == null || !seconds.isFinite()) return "Working out the time left"
        if (seconds < 60.0) return "Less than a minute left"
        val minutes = (seconds / 60.0).roundToInt()
        if (minutes < 60) return "About $minutes min left"
        val hours = minutes / 60
        val rest = (minutes % 60) / 5 * 5
        if (hours >= 24) return "More than a day left"
        return if (rest == 0) "About $hours h left" else "About $hours h $rest min left"
    }
}
