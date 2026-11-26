// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Thin wrapper around Android's built-in [TextToSpeech] (offline, uses the voices installed
 * on the device). Reading is exposed as a single suspend function, so callers can simply
 * read page after page in a coroutine and cancel it to pause / stop.
 */
class TtsController(context: Context) {

    private val appContext = context.applicationContext
    private var engine: TextToSpeech? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Longest single utterance we hand to the engine (it rejects very long input, usually 4000 chars). */
    val maxChunkLength: Int
        get() = minOf(TextToSpeech.getMaxSpeechInputLength(), 3500)

    /** True once the system TTS engine finished initialising. */
    var isReady by mutableStateOf(false)
        private set

    /** 1.0 = normal speed. Applied to the next [speak] call. */
    var speechRate by mutableFloatStateOf(1f)

    init {
        engine = TextToSpeech(appContext) { status ->
            isReady = status == TextToSpeech.SUCCESS
        }
    }

    private var currentTag: String? = null

    /**
     * Selects the voice for [locale] (the reading language chosen by the user for the document).
     * @return false if no voice data is installed for that language.
     */
    fun prepareLanguage(locale: Locale = Locale.getDefault()): Boolean {
        val e = engine ?: return false
        if (currentTag == locale.toLanguageTag()) return true
        if (e.isLanguageAvailable(locale) < TextToSpeech.LANG_AVAILABLE) return false
        val ok = e.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE
        if (ok) currentTag = locale.toLanguageTag()
        return ok
    }

    /** Languages the installed engine can actually speak right now, sorted by display name. */
    fun availableLocales(): List<Locale> {
        val e = engine ?: return emptyList()
        val all = try { e.availableLanguages } catch (_: Exception) { null } ?: return emptyList()
        return all
            .filter { it.language.isNotEmpty() && e.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
            .distinctBy { it.toLanguageTag() }
            .sortedBy { it.displayName }
    }

    /** Opens the system screen for downloading missing voice data (if the engine offers it). */
    fun requestVoiceInstall(context: Context) {
        try {
            context.startActivity(
                Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            // No engine / activity to handle it - nothing else we can do.
        }
    }

    /**
     * Speaks [sentences] one after another, starting at [startIndex], and suspends until the
     * last one has been read. [onSentenceStart] is called on the main thread with the index of
     * each sentence right when the engine starts reading it. [onWordRange] (sentence index, start, end)
     * is called for every word the engine is about to speak (needs engine support, API 26+).
     * Cancelling the calling coroutine stops the speech immediately.
     *
     * @return true when everything was read to the end, false on an engine error.
     */
    suspend fun speak(
        sentences: List<String>,
        startIndex: Int = 0,
        onSentenceStart: (Int) -> Unit = {},
        onWordRange: (Int, Int, Int) -> Unit = { _, _, _ -> }
    ): Boolean = suspendCancellableCoroutine { cont ->
        val e = engine
        if (e == null || !isReady) {
            cont.resume(false)
            return@suspendCancellableCoroutine
        }
        val indices = sentences.indices.filter { it >= startIndex && sentences[it].isNotBlank() }
        if (indices.isEmpty()) {
            cont.resume(true)
            return@suspendCancellableCoroutine
        }

        val batch = System.nanoTime().toString()
        val lastId = "$batch-${indices.last()}"

        e.setSpeechRate(speechRate)
        e.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId == null || !utteranceId.startsWith("$batch-")) return
                val index = utteranceId.substringAfter('-').toIntOrNull() ?: return
                mainHandler.post { if (cont.isActive) onSentenceStart(index) }
            }

            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                if (utteranceId == null || !utteranceId.startsWith("$batch-")) return
                val index = utteranceId.substringAfter('-').toIntOrNull() ?: return
                mainHandler.post { if (cont.isActive) onWordRange(index, start, end) }
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId == lastId && cont.isActive) cont.resume(true)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId?.startsWith(batch) == true && cont.isActive) cont.resume(false)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId?.startsWith(batch) == true && cont.isActive) cont.resume(false)
            }
        })

        indices.forEachIndexed { n, index ->
            e.speak(
                sentences[index],
                if (n == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                null,
                "$batch-$index"
            )
        }

        cont.invokeOnCancellation { e.stop() }
    }

    fun stop() {
        engine?.stop()
    }

    fun shutdown() {
        engine?.stop()
        engine?.shutdown()
        engine = null
        isReady = false
    }
}
