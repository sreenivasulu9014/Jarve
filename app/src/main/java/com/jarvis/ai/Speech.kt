package com.jarvis.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

internal class Speech(context: Context, private val usage: Int, private val state: (String) -> Unit) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val audio = app.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(usage)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val onFocusChanged = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            main.post { pause() }
        }
    }
    private val focus = if (Build.VERSION.SDK_INT >= 26) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes).setOnAudioFocusChangeListener(onFocusChanged, main).build()
    } else null
    private var hasFocus = false
    private var ready = false
    private var failed = false
    private var closed = false
    private var phrase = ""
    private var offset = 0
    private var segmentStart = 0
    private var segmentEnd = 0
    private var utterance: String? = null
    private val engine = TextToSpeech(app) { result ->
        main.post {
            if (closed) return@post
            ready = result == TextToSpeech.SUCCESS
            failed = !ready
            if (ready) configure()
            if (phrase.isNotEmpty()) play()
        }
    }

    private fun configure() {
        engine.setAudioAttributes(attributes)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {
                main.post { if (utterance == id) state("Speaking") }
            }
            override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) {
                main.post { if (utterance == id) offset = segmentStart + start }
            }
            override fun onDone(id: String) {
                main.post {
                    if (utterance != id) return@post
                    offset = segmentEnd
                    if (offset < phrase.length) play() else stop()
                }
            }
            @Deprecated("Overridden platform callback")
            override fun onError(id: String) {
                main.post { if (utterance == id) error("Android could not play this voice.") }
            }
        })
    }

    fun speak(text: String) {
        stop(false)
        phrase = text.trim()
        offset = 0
        if (phrase.isNotBlank()) play()
    }

    private fun play() {
        if (failed) return error("Android text-to-speech is unavailable.")
        if (!ready) {
            state("Starting voice…")
            return
        }
        val telugu = phrase.any { it in '\u0C00'..'\u0C7F' }
        val locale = Locale.forLanguageTag(if (telugu) "te-IN" else "en-IN")
        if (engine.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE &&
            (telugu || engine.setLanguage(Locale.ENGLISH) < TextToSpeech.LANG_AVAILABLE)) {
            val language = if (telugu) "Telugu" else "English"
            return error("Install the " + language + " voice in Android Text-to-speech settings.")
        }
        val selected = Store.get(app, if (telugu) "voice_te" else "voice_en")
        engine.voices?.firstOrNull { it.name == selected && it.locale.language == locale.language }?.let { engine.voice = it }
        engine.setSpeechRate(Store.get(app, "speed", "1.0").toFloatOrNull()?.coerceIn(.6f, 1.6f) ?: 1f)
        engine.setPitch(Store.get(app, "pitch", "1.0").toFloatOrNull()?.coerceIn(.7f, 1.4f) ?: 1f)
        if (!hasFocus) {
            if (!requestFocus()) {
                return error("Audio is in use. Try playing the reply again.")
            }
            hasFocus = true
        }
        segmentStart = offset
        val max = minOf(phrase.length, offset + TextToSpeech.getMaxSpeechInputLength() - 1)
        val split = phrase.lastIndexOf(' ', max - 1)
        segmentEnd = if (max < phrase.length && split > offset) split + 1 else max
        val id = UUID.randomUUID().toString()
        utterance = id
        state("Starting voice…")
        if (engine.speak(phrase.substring(segmentStart, segmentEnd), TextToSpeech.QUEUE_FLUSH, Bundle(), id) == TextToSpeech.ERROR) {
            error("Android could not start speech.")
        }
    }

    fun pause() {
        if (utterance == null) return
        utterance = null
        engine.stop()
        releaseFocus()
        state("Paused")
    }

    fun resume() {
        if (phrase.isNotBlank() && utterance == null) play()
    }

    fun availableVoices(language: String): List<String> =
        if (ready) engine.voices.orEmpty().filter { it.locale.language == language }.map { it.name }.sorted()
        else emptyList()

    private fun error(message: String) {
        stop(false)
        state(message)
    }

    fun stop(update: Boolean = true) {
        phrase = ""
        utterance = null
        engine.stop()
        releaseFocus()
        if (update) state("Ready")
    }

    @Suppress("DEPRECATION")
    private fun requestFocus(): Boolean {
        val stream = if (usage == AudioAttributes.USAGE_ALARM) AudioManager.STREAM_ALARM else AudioManager.STREAM_MUSIC
        val result = if (Build.VERSION.SDK_INT >= 26 && focus != null) audio.requestAudioFocus(focus)
        else audio.requestAudioFocus(onFocusChanged, stream, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    @Suppress("DEPRECATION")
    private fun releaseFocus() {
        if (!hasFocus) return
        if (Build.VERSION.SDK_INT >= 26 && focus != null) audio.abandonAudioFocusRequest(focus)
        else audio.abandonAudioFocus(onFocusChanged)
        hasFocus = false
    }

    fun close() {
        closed = true
        stop(false)
        engine.shutdown()
    }
}
