package com.thinkoff.tensorfold.voice

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/**
 * Selects the best on-device (offline) Android TTS voice for a locale, avoiding network-required
 * voices so voice chat stays 100% offline in airplane mode.
 */
object SpokenLanguage {
    fun offlineVoicesFor(tts: TextToSpeech, locale: Locale = Locale.getDefault()): List<Voice> {
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
        val lang = locale.language.lowercase(Locale.US)
        return voices
            .filter { !it.isNetworkConnectionRequired }
            .filter { it.locale?.language?.lowercase(Locale.US) == lang }
            .sortedWith(
                compareByDescending<Voice> { it.quality }
                    .thenBy { it.latency }
                    .thenByDescending { it.locale == locale }
                    .thenBy { it.name },
            )
    }

    fun bestOfflineVoice(tts: TextToSpeech, locale: Locale = Locale.getDefault()): Voice? =
        offlineVoicesFor(tts, locale).firstOrNull()
}
