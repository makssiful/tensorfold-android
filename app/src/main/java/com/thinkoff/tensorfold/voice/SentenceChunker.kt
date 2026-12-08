package com.thinkoff.tensorfold.voice

/**
 * Buffers streamed model text and emits speakable sentences as soon as they complete.
 * Mirrors tensorfold-iphone's SentenceChunker.swift:
 * - Breaks at newlines or `.` / `!` / `?` followed by whitespace (preserving "3.5" and "v1.2").
 * - First piece may break early at `,` / `;` / `:` once it has [EARLY_CLAUSE_WORDS] words.
 * - Strips markdown syntax so Android TTS never reads raw symbols aloud.
 */
class SentenceChunker {
    private val buffer = StringBuilder()
    private var first = true

    fun push(text: String): List<String> {
        buffer.append(text)
        val out = mutableListOf<String>()
        var scan = 0
        while (scan < buffer.length) {
            val ch = buffer[scan]
            val next = scan + 1
            var cut = false
            if (ch == '\n' || ch == '\r') {
                cut = true
            } else if ((ch == '.' || ch == '!' || ch == '?') && next < buffer.length && buffer[next].isWhitespace()) {
                cut = buffer.substring(0, next).any { it.isLetter() }
            } else if (first && (ch == ',' || ch == ';' || ch == ':') && next < buffer.length && buffer[next].isWhitespace()) {
                val words = buffer.substring(0, scan)
                    .split(WHITESPACE_REGEX)
                    .count { w -> w.any { it.isLetter() } }
                cut = words >= EARLY_CLAUSE_WORDS
            }
            if (cut) {
                val sentence = speakable(buffer.substring(0, next))
                if (sentence.isNotEmpty()) {
                    out += sentence
                    first = false
                }
                buffer.delete(0, next)
                scan = 0
            } else {
                scan = next
            }
        }
        return out
    }

    fun flush(): String? {
        val rest = speakable(buffer.toString())
        buffer.clear()
        first = true
        return rest.ifEmpty { null }
    }

    fun reset() {
        buffer.clear()
        first = true
    }

    companion object {
        const val EARLY_CLAUSE_WORDS = 4
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val REPLACEMENTS: List<Pair<Regex, String>> = listOf(
            Regex("```[A-Za-z0-9_+-]*") to " ",
            Regex("!?\\[([^\\]]*)\\]\\([^)]*\\)") to "$1",
            Regex("(?m)^\\s{0,3}(#{1,6}|>+|[-*+])\\s+") to "",
            Regex("[*`~#|]") to "",
            Regex("_") to " ",
            Regex("\\s+") to " ",
        )

        fun speakable(raw: String): String {
            var s = raw
            for ((regex, replacement) in REPLACEMENTS) {
                s = regex.replace(s, replacement)
            }
            s = s.trim()
            return if (s.any { it.isLetterOrDigit() }) s else ""
        }
    }
}
