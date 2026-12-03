package com.jarvis.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class MainActivity : ComponentActivity() {
    internal val model by viewModels<JarrvenModel>()
    private var recognizer: SpeechRecognizer? = null
    private lateinit var speech: Speech
    private var hasResumed = false

    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) listen()
        else model.voice = "Microphone permission is off. You can still type in Chat."
    }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.refreshDevice()
    }
    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) transfer(uri, true)
    }
    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) transfer(uri, false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra("screen")?.let { model.screen = it }
        val usage = if (Build.VERSION.SDK_INT >= 26) AudioAttributes.USAGE_ASSISTANT else AudioAttributes.USAGE_MEDIA
        speech = Speech(this, usage) { model.voice = it }
        setContent { JarrvenApp(this, model) }
        lifecycleScope.launch {
            model.spokenReplies.collect { text ->
                if (hasResumed && model.setting("voice", "true") == "true") speech.speak(text)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("screen")?.let { model.screen = it }
    }

    override fun onResume() {
        super.onResume()
        hasResumed = true
        Store.restore(this)
        model.refreshDevice()
    }

    override fun onPause() {
        hasResumed = false
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        model.listening = false
        if (isFinishing) speech.stop()
        super.onPause()
    }

    internal fun enableNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            model.setting("asked_notifications") != "true") {
            model.update("asked_notifications", "true")
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val settings = if (Build.VERSION.SDK_INT >= 26) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName))
        }
        startActivity(settings)
    }

    internal fun exactSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + packageName))
            runCatching { startActivity(intent) }.onFailure { model.notice = "Open Alarms & reminders in Android settings." }
        }
    }

    internal fun testReminder() {
        if (!Alerts.allowed(this)) {
            model.notice = "Allow Jarrven notifications first."
            enableNotifications()
            return
        }
        val title = Store.localized(this, "Jarrven test reminder", "జార్వెన్ పరీక్ష రిమైండర్")
        val message = Store.localized(this, "This is your Jarrven voice reminder.", "ఇది మీ జార్వెన్ వాయిస్ రిమైండర్.")
        Alerts.post(this, Reminder(id = UUID.randomUUID().toString(), title = title, msg = message, at = System.currentTimeMillis()))
        model.refreshDevice()
    }

    internal fun backup() = saveBackup.launch("Jarrven-backup.json")
    internal fun restore() = openBackup.launch(arrayOf("application/json", "text/plain"))
    private fun transfer(uri: Uri, exporting: Boolean) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (exporting) {
                        val output = requireNotNull(contentResolver.openOutputStream(uri))
                        output.bufferedWriter().use { it.write(model.backupData()) }
                    } else {
                        val input = requireNotNull(contentResolver.openInputStream(uri))
                        val data = input.bufferedReader().use { reader ->
                            val result = StringBuilder()
                            val buffer = CharArray(8192)
                            while (true) {
                                val count = reader.read(buffer)
                                if (count < 0) break
                                require(result.length + count <= 5_000_000)
                                result.append(buffer, 0, count)
                            }
                            result.toString()
                        }
                        model.importData(data)
                    }
                }
            }
            model.refreshDevice()
            model.notice = if (result.isSuccess) {
                if (exporting) "Backup saved." else "Backup restored."
            } else "Could not " + (if (exporting) "save" else "read") + " the Jarrven backup."
        }
    }

    internal fun speak(text: String) = speech.speak(text)
    internal fun pauseSpeech() = speech.pause()
    internal fun resumeSpeech() = speech.resume()
    internal fun stopSpeech() = speech.stop()
    internal fun voices(language: String) = speech.availableVoices(language)

    internal fun listen() {
        if (model.listening) {
            recognizer?.stopListening()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            microphone.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            model.voice = "Android speech recognition is unavailable."
            return
        }
        speech.stop()
        val language = model.setting("language", "te")
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { model.voice = "Listening" }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) { model.micLevel = rmsdB }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { model.voice = "Recognizing…" }
                override fun onError(error: Int) {
                    model.listening = false
                    model.voice = when (error) {
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs a connection."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is off."
                        else -> "No speech recognized. Try again or type your message."
                    }
                }
                override fun onResults(results: Bundle?) {
                    model.listening = false
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (text.isNullOrBlank()) {
                        model.voice = "No speech recognized."
                        return
                    }
                    model.voice = "Ready"
                    model.draft = text
                    model.screen = "Chat"
                    model.send(text)
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        model.listening = true
        model.voice = "Opening microphone…"
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (language == "te") "te-IN" else "en-IN")
        runCatching { recognizer?.startListening(intent) }.onFailure {
            model.listening = false
            model.voice = "Could not start Android speech recognition."
        }
    }

    override fun onDestroy() {
        recognizer?.destroy()
        speech.close()
        super.onDestroy()
    }
}
