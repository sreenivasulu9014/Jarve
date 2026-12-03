package com.jarvis.ai

import android.app.Application
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

class JarrvenModel(private val app: Application) : AndroidViewModel(app) {
    private val db = ChatDatabase.open(app)
    var screen by mutableStateOf("Home")
    var draft by mutableStateOf("")
    var voice by mutableStateOf("Ready")
    var micLevel by mutableStateOf(0f)
    var listening by mutableStateOf(false)
    var notice by mutableStateOf("")
    var online by mutableStateOf("Checking connection…")
    var notificationsAllowed by mutableStateOf(false)
    var exactAllowed by mutableStateOf(false)
    var revision by mutableIntStateOf(0)
        private set
    internal var turns by mutableStateOf(emptyList<Turn>())
        private set
    internal var notes by mutableStateOf(emptyList<Pair<String, String>>())
        private set
    internal var reminders by mutableStateOf(emptyList<Reminder>())
        private set
    internal val spokenReplies = MutableSharedFlow<String>()
    private var refreshConnection: kotlinx.coroutines.Job? = null
    private var newReplyIds = mutableSetOf<String>()
    private val alertUpdates = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "alarms" || key == "notification_history" || key == "alert_voice_error") {
            refreshDevice()
        }
    }

    init {
        Store.prefs(app).registerOnSharedPreferenceChangeListener(alertUpdates)
        refreshDevice()
        checkBackend()
        viewModelScope.launch {
            var initialized = false
            db.changes.collect {
                val (chat, memory) = withContext(Dispatchers.IO) {
                    if (!initialized) {
                        db.turns().filter { it.status == "review" || it.status == "queued" }.forEach { turn ->
                            greetingReply(turn.message, turn.language)?.let { reply ->
                                db.change(turn.id, turn.status, "local", reply)
                            }
                        }
                    }
                    db.turns() to db.memory()
                }
                turns = chat
                notes = memory
                if (!initialized) {
                    newReplyIds.addAll(chat.filter { row -> row.status == "answered" || row.status == "local" }.map { row -> row.id })
                    if (chat.any { row -> row.status == "queued" || row.status == "sending" }) Backend.enqueue(app)
                    initialized = true
                } else {
                    chat.filter { row -> (row.status == "answered" || row.status == "local") && newReplyIds.add(row.id) }.forEach { row ->
                        if (row.status == "answered") online = "Connected"
                        spokenReplies.emit(row.answer)
                    }
                }
            }
        }
    }

    override fun onCleared() {
        Store.prefs(app).unregisterOnSharedPreferenceChangeListener(alertUpdates)
        super.onCleared()
    }

    fun refreshDevice() {
        notificationsAllowed = Alerts.allowed(app)
        exactAllowed = Store.exact(app)
        reminders = Store.reminders(app)
        revision++
    }

    fun setting(key: String, default: String = ""): String {
        @Suppress("UNUSED_VARIABLE") val observed = revision
        return Store.get(app, key, default)
    }

    fun update(key: String, value: String) {
        Store.set(app, key, value)
        refreshDevice()
    }

    fun language(english: String, telugu: String) = if (setting("language", "te") == "te") telugu else english

    fun checkBackend() {
        val host = setting("backend", Backend.defaultHost)
        refreshConnection?.cancel()
        online = "Checking connection…"
        refreshConnection = viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { Backend.call(host, "/api/status").optString("status") == "online" }.getOrDefault(false)
            }
            online = if (ok) "Connected" else "Offline · check backend URL or Wi-Fi"
        }
    }

    fun send(text: String) {
        val message = text.trim()
        if (message.isBlank()) return
        if (message.length > 4000) {
            notice = "Messages can contain up to 4,000 characters."
            return
        }
        val language = if (message.any { it in '\u0C00'..'\u0C7F' }) "te" else setting("language", "te")
        val local = greetingReply(message, language) != null
        val url = Backend.validatedHost(setting("backend", Backend.defaultHost))
        if (url == null && !local) {
            notice = "Set a valid backend URL in Settings."
            return
        }
        draft = ""
        viewModelScope.launch {
            withContext(Dispatchers.IO) { db.add(message, language, url.orEmpty()) }
            if (!local) Backend.enqueue(app)
        }
    }

    internal fun retry(turn: Turn) {
        val host = Backend.validatedHost(setting("backend", Backend.defaultHost)) ?: run {
            notice = "Set a valid backend URL in Settings."
            return
        }
        viewModelScope.launch {
            val queued = withContext(Dispatchers.IO) { db.change(turn.id, turn.status, "queued", host = host) }
            if (queued) Backend.enqueue(app)
        }
    }

    fun clearChat() {
        viewModelScope.launch { withContext(Dispatchers.IO) { db.clearChat() } }
    }

    fun saveNote(note: String, id: String? = null) {
        val text = note.trim()
        if (text.isBlank()) return
        viewModelScope.launch { withContext(Dispatchers.IO) { db.saveNote(id, text.take(8000)) } }
    }

    fun deleteNote(id: String) {
        viewModelScope.launch { withContext(Dispatchers.IO) { db.deleteNote(id) } }
    }

    fun reminder(title: String, message: String, time: String, daily: Boolean) {
        val at = runCatching { Store.next(time.trim()) }.getOrNull()
        if (title.isBlank() || at == null) {
            notice = "Enter a reminder name and a 24-hour time such as 19:00."
            return
        }
        Store.save(app, Reminder(title = title.trim().take(100), msg = message.trim().ifBlank { title.trim() }.take(600),
            at = at, daily = if (daily) time.trim() else ""))
        refreshDevice()
        notice = if (!notificationsAllowed) "Reminder saved. Enable notifications to receive it." else "Reminder scheduled."
    }

    fun routine() {
        val routine = listOf(
            Triple("06:30", "Wake up", "మేల్కొనే సమయం"), Triple("06:45", "Drink water", "నీళ్లు తాగే సమయం"),
            Triple("07:00", "Morning walk", "ఉదయపు నడక"), Triple("08:00", "Breakfast", "అల్పాహార సమయం"),
            Triple("13:00", "Lunch", "మధ్యాహ్న భోజన సమయం"), Triple("14:00", "Rest", "విశ్రాంతి సమయం"),
            Triple("17:00", "Snack and water", "సాయంత్రపు చిరుతిండి, నీళ్లు"),
            Triple("20:00", "Dinner", "రాత్రి భోజన సమయం"), Triple("22:00", "Bedtime", "నిద్ర సమయం")
        )
        routine.forEach { (time, english, telugu) ->
            val message = language(english, telugu)
            Store.save(app, Reminder(id = "routine-" + time, title = message, msg = message, at = Store.next(time), daily = time))
        }
        refreshDevice()
        notice = "Daily routine added."
    }

    fun removeReminder(id: String) {
        Store.remove(app, id)
        refreshDevice()
    }

    fun tasks(): List<Triple<String, String, Boolean>> {
        @Suppress("UNUSED_VARIABLE") val observed = revision
        val data = Store.array(app, "tasks")
        return (0 until data.length()).mapNotNull { index ->
            data.optJSONObject(index)?.let { Triple(it.optString("id"), it.optString("name"), it.optBoolean("done")) }
        }
    }

    fun changeTask(id: String?, title: String, done: Boolean) {
        if (title.isBlank()) return
        val new = Triple(id ?: UUID.randomUUID().toString(), title.trim().take(260), done)
        val items = tasks().map { if (it.first == id) new else it }
        saveTasks(if (id == null) items + new else items)
    }

    fun removeTask(id: String) = saveTasks(tasks().filter { it.first != id })

    private fun saveTasks(items: List<Triple<String, String, Boolean>>) {
        val result = JSONArray()
        items.forEach { (id, title, done) -> result.put(JSONObject().put("id", id).put("name", title).put("done", done)) }
        update("tasks", result.toString())
    }

    fun history(): List<Pair<Long, String>> {
        @Suppress("UNUSED_VARIABLE") val observed = revision
        val data = Store.array(app, "notification_history")
        return (0 until data.length()).mapNotNull { i ->
            data.optJSONObject(i)?.let { it.optLong("at") to it.optString("title") }
        }
    }

    fun date(): LocalDate = LocalDate.now(india)
    fun water(day: LocalDate = date()): Int = setting("water-" + day, "0").toIntOrNull() ?: 0
    fun waterBy(amount: Int) = update("water-" + date(), (water() + amount).coerceIn(0, 99).toString())

    internal fun backupData(): String {
        val memory = JSONArray()
        db.memory().forEach { (id, note) -> memory.put(JSONObject().put("id", id).put("note", note)) }
        val hydration = JSONObject()
        repeat(31) { index ->
            val day = date().minusDays(index.toLong())
            hydration.put(day.toString(), water(day))
        }
        return JSONObject().put("version", 1).put("notes", memory).put("tasks", Store.array(app, "tasks"))
            .put("alarms", Store.array(app, "alarms")).put("hydration", hydration).toString(2)
    }

    internal fun importData(raw: String) {
        val source = JSONObject(raw)
        require(source.getInt("version") == 1)
        val notes = source.getJSONArray("notes")
        val tasks = source.getJSONArray("tasks")
        val alarms = source.getJSONArray("alarms")
        val water = source.getJSONObject("hydration")
        require(notes.length() <= 2000 && tasks.length() <= 2000 && alarms.length() <= 250)
        val restoredNotes = (0 until notes.length()).map { index ->
            notes.getJSONObject(index).let { it.getString("id").take(100) to it.getString("note").take(8000) }
        }
        val restoredTasks = (0 until tasks.length()).map { index ->
            tasks.getJSONObject(index).let { Triple(it.getString("id").take(100), it.getString("name").take(260), it.getBoolean("done")) }
        }
        val restoredAlarms = (0 until alarms.length()).map { index ->
            val item = alarms.getJSONObject(index)
            val daily = item.optString("daily")
            val at = if (daily.isNotBlank()) Store.next(daily) else item.getLong("at")
            Reminder(item.getString("id").take(100), item.getString("title").take(100),
                item.getString("msg").take(600), at, daily)
        }
        val restoredWater = water.keys().asSequence().map {
            LocalDate.parse(it) to water.getInt(it).coerceIn(0, 99)
        }.toList()
        restoredNotes.forEach { (id, text) -> if (id.isNotBlank() && text.isNotBlank()) db.saveNote(id, text) }
        val mergedTasks = JSONArray()
        (Store.array(app, "tasks").let { previous ->
            (0 until previous.length()).mapNotNull { previous.optJSONObject(it) }
        } + restoredTasks.map { (id, title, done) -> JSONObject().put("id", id).put("name", title).put("done", done) })
            .associateBy { it.optString("id") }.values.forEach { mergedTasks.put(it) }
        Store.set(app, "tasks", mergedTasks.toString())
        restoredAlarms.filter { it.at > System.currentTimeMillis() && it.title.isNotBlank() && it.id.isNotBlank() }
            .forEach { Store.save(app, it) }
        restoredWater.forEach { (day, count) -> Store.set(app, "water-" + day, count.toString()) }
    }
}
