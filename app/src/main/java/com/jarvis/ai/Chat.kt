package com.jarvis.ai

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import java.util.UUID

internal data class Turn(
    val id: String, val message: String, val language: String, val host: String,
    val status: String, val answer: String, val agent: String
)

internal fun greetingReply(message: String, language: String): String? {
    val greeting = message.trim().trimEnd('!', '.', '…').trimEnd().lowercase(Locale.ROOT)
    if (greeting !in setOf("hi", "hello", "hey", "హలో", "హాయ్", "నమస్కారం")) return null
    return if (language == "te") "నమస్కారం! నేను జార్వెన్. మీకు ఎలా సహాయం చేయగలను?"
    else "Hello! I’m Jarrven. How can I help?"
}

internal class ChatDatabase private constructor(context: Context) : SQLiteOpenHelper(context, "jarrven.db", null, 1) {
    val changes = MutableStateFlow(0L)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE chat (
            id TEXT PRIMARY KEY, message TEXT NOT NULL, language TEXT NOT NULL, host TEXT NOT NULL,
            status TEXT NOT NULL, answer TEXT NOT NULL DEFAULT '', agent TEXT NOT NULL DEFAULT ''
        )""")
        db.execSQL("CREATE TABLE memory (id TEXT PRIMARY KEY, note TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun add(message: String, language: String, host: String) {
        val greeting = greetingReply(message, language)
        val input = ContentValues().apply {
            put("id", UUID.randomUUID().toString())
            put("message", message); put("language", language); put("host", host)
            put("status", if (greeting == null) "queued" else "local")
            put("answer", greeting.orEmpty())
        }
        writableDatabase.insertOrThrow("chat", null, input)
        changed()
    }

    fun turns(): List<Turn> = readableDatabase.rawQuery(
        "SELECT id,message,language,host,status,answer,agent FROM chat ORDER BY rowid", null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(Turn(cursor.getString(0), cursor.getString(1), cursor.getString(2),
                cursor.getString(3), cursor.getString(4), cursor.getString(5), cursor.getString(6)))
        }
    }

    fun change(id: String, before: String, status: String, answer: String = "", agent: String = "", host: String? = null): Boolean {
        val values = ContentValues().apply {
            put("status", status); put("answer", answer); put("agent", agent)
            if (host != null) put("host", host)
        }
        val didUpdate = writableDatabase.update("chat", values, "id=? AND status=?", arrayOf(id, before)) == 1
        if (didUpdate) changed()
        return didUpdate
    }

    fun memory(): List<Pair<String, String>> = readableDatabase.rawQuery(
        "SELECT id,note FROM memory ORDER BY rowid DESC", null
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1)) } }

    fun saveNote(id: String?, note: String) {
        val values = ContentValues().apply { put("id", id ?: UUID.randomUUID().toString()); put("note", note) }
        writableDatabase.insertWithOnConflict("memory", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        changed()
    }

    fun deleteNote(id: String) {
        writableDatabase.delete("memory", "id=?", arrayOf(id))
        changed()
    }

    fun clearChat() {
        writableDatabase.delete("chat", null, null)
        changed()
    }

    @Synchronized private fun changed() { changes.value++ }

    companion object {
        private var instance: ChatDatabase? = null
        @Synchronized fun open(context: Context): ChatDatabase =
            instance ?: ChatDatabase(context.applicationContext).also { instance = it }
    }
}

internal class BackendUnavailable(cause: IOException) : IOException("Could not connect to the Jarrven backend.", cause)

internal object Backend {
    const val defaultHost = "http://192.168.31.184:3000"
    const val waitingMessage = "Saved on this phone. Jarrven will retry when it can reach the backend."

    fun validatedHost(value: String): String? {
        val parsed = runCatching { URI(value.trim().trimEnd('/')) }.getOrNull() ?: return null
        val host = parsed.host ?: return null
        if (parsed.rawUserInfo != null || parsed.rawQuery != null || parsed.rawFragment != null ||
            !parsed.rawPath.isNullOrEmpty() || parsed.port !in -1..65535) return null
        if (parsed.scheme == "https" || (parsed.scheme == "http" && privateIpv4(host))) return parsed.toString()
        return null
    }

    private fun privateIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 || (it.length > 1 && it.startsWith('0')) }) return false
        val first = parts[0].toInt()
        val second = parts[1].toInt()
        return first == 10 || first == 127 || (first == 172 && second in 16..31) || (first == 192 && second == 168)
    }

    fun call(host: String, path: String, body: JSONObject? = null): JSONObject {
        val base = validatedHost(host) ?: throw IllegalArgumentException("Enter an HTTPS URL or private Wi-Fi IP.")
        val connection = URI(base + path).toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5000
            connection.readTimeout = 20000
            connection.setRequestProperty("Accept", "application/json")
            val bytes = body?.toString()?.toByteArray(Charsets.UTF_8)
            if (bytes != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setFixedLengthStreamingMode(bytes.size)
            }
            try {
                connection.connect()
            } catch (error: IOException) {
                throw BackendUnavailable(error)
            }
            if (bytes != null) {
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("Jarrven returned HTTP " + status + ".")
            val json = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val result = StringBuilder()
                val buffer = CharArray(4096)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (result.length + count > 1_000_000) throw IOException("Jarrven response is too large.")
                    result.append(buffer, 0, count)
                }
                result.toString()
            }
            return JSONObject(json)
        } finally {
            connection.disconnect()
        }
    }

    fun enqueue(context: Context) {
        val request = OneTimeWorkRequestBuilder<ChatSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("jarrven-chat", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}

class ChatSyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val database = ChatDatabase.open(applicationContext)
        val unavailableHosts = mutableSetOf<String>()
        for (turn in database.turns()) {
            if (isStopped) return Result.retry()
            if (turn.status == "sending") {
                database.change(turn.id, "sending", "review", "Delivery was interrupted. Check before sending again.")
                continue
            }
            if (turn.status != "queued") continue
            val greeting = greetingReply(turn.message, turn.language)
            if (greeting != null) {
                database.change(turn.id, "queued", "local", greeting)
                continue
            }
            if (turn.host in unavailableHosts || !database.change(turn.id, "queued", "sending")) continue
            try {
                val data = Backend.call(turn.host, "/api/chat",
                    JSONObject().put("query", turn.message).put("lang", turn.language))
                val key = if (turn.language == "te") "replyTelugu" else "replyEnglish"
                val answer = data.optString(key).ifBlank { data.optString("response") }
                if (answer.isBlank()) throw IOException("Jarrven returned an empty reply.")
                database.change(turn.id, "sending", "answered", answer, data.optString("agentName"))
            } catch (_: BackendUnavailable) {
                unavailableHosts.add(turn.host)
                database.change(turn.id, "sending", "queued", Backend.waitingMessage)
            } catch (error: Exception) {
                database.change(turn.id, "sending", "review",
                    error.message?.takeIf { it.startsWith("Jarrven returned") } ?: "Jarrven could not confirm delivery. Check before sending again.")
            }
        }
        return if (unavailableHosts.isEmpty()) Result.success() else Result.retry()
    }
}
