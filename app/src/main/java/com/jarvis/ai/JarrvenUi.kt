package com.jarvis.ai

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val night = darkColorScheme(
    primary = Color(0xffc7b5ff), onPrimary = Color(0xff24174d), primaryContainer = Color(0xff352567),
    secondary = Color(0xff9dd8ff), background = Color(0xff0e1019), surface = Color(0xff151827),
    surfaceVariant = Color(0xff24283b), onSurfaceVariant = Color(0xffc2c7dc), outlineVariant = Color(0xff3c4055)
)
private val day = lightColorScheme(
    primary = Color(0xff5739a3), primaryContainer = Color(0xffe8ddff), secondary = Color(0xff225d89),
    background = Color(0xfff7f6fc), surface = Color.White, surfaceVariant = Color(0xffeeeafa)
)

@Composable
internal fun JarrvenApp(activity: MainActivity, m: JarrvenModel) {
    BackHandler(enabled = m.screen != "Home") { m.screen = "Home" }
    val dark = m.setting("theme", "dark") == "dark"
    val colors = if (dark) night else day
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(m.notice) {
        if (m.notice.isNotBlank()) {
            snack.showSnackbar(m.notice, duration = SnackbarDuration.Short)
            m.notice = ""
        }
    }
    SideEffect {
        activity.window.statusBarColor = colors.background.toArgb()
        activity.window.navigationBarColor = colors.surface.toArgb()
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = colors) {
        Scaffold(
            containerColor = colors.background,
            snackbarHost = { SnackbarHost(snack) },
            bottomBar = {
                NavigationBar(containerColor = colors.surface) {
                    listOf("Home", "Chat", "Assistant", "Planner", "Settings").forEach { target ->
                        val icon = when (target) {
                            "Home" -> Icons.Default.Home
                            "Chat" -> Icons.Default.Email
                            "Planner" -> Icons.Default.DateRange
                            "Settings" -> Icons.Default.Settings
                            else -> null
                        }
                        NavigationBarItem(
                            selected = m.screen == target, onClick = { m.screen = target },
                            icon = {
                                if (icon == null) Surface(shape = CircleShape, color = colors.primaryContainer) {
                                    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { MicGlyph(colors.primary) }
                                } else Icon(icon, contentDescription = null)
                            },
                            label = { Text(target) }, alwaysShowLabel = true
                        )
                    }
                }
            }
        ) { insets ->
            Box(Modifier.fillMaxSize().padding(insets)) {
                when (m.screen) {
                    "Chat" -> ChatScreen(activity, m)
                    "Assistant" -> AssistantScreen(activity, m)
                    "Planner" -> PlannerScreen(activity, m)
                    "Settings" -> SettingsScreen(activity, m)
                    else -> HomeScreen(activity, m)
                }
            }
        }
    }
}

@Composable
private fun Page(title: String, detail: String, panels: LazyListScopeContent) {
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Heading(title, detail) }
        panels()
    }
}

private typealias LazyListScopeContent = androidx.compose.foundation.lazy.LazyListScope.() -> Unit

@Composable
private fun Heading(title: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Panel(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun MicGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(21.dp)) {
        val thin = size.width * .09f
        drawRoundRect(color, Offset(size.width * .35f, size.height * .06f),
            Size(size.width * .3f, size.height * .55f), androidx.compose.ui.geometry.CornerRadius(size.width * .2f))
        drawArc(color, 0f, 180f, false, Offset(size.width * .18f, size.height * .22f),
            Size(size.width * .64f, size.height * .55f), style = Stroke(thin, cap = StrokeCap.Round))
        drawLine(color, Offset(size.width * .5f, size.height * .78f), Offset(size.width * .5f, size.height * .95f),
            thin, StrokeCap.Round)
    }
}

@Composable
private fun VoiceOrb(activity: MainActivity, m: JarrvenModel, modifier: Modifier = Modifier) {
    val active = m.listening || m.voice == "Speaking"
    val loop = rememberInfiniteTransition(label = "Voice")
    val level by loop.animateFloat(.7f, 1f, infiniteRepeatable(tween(580), RepeatMode.Reverse), label = "Pulse")
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    Box(modifier.size(156.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2
            val reactive = if (m.listening) (m.micLevel.coerceIn(0f, 10f) / 10f) else 0f
            drawCircle(Brush.radialGradient(listOf(primary.copy(alpha = .34f), Color.Transparent), radius = radius), radius)
            drawCircle(secondary.copy(alpha = .27f), radius * (if (active) .6f + .25f * level + .12f * reactive else .77f),
                style = Stroke(1.dp.toPx()))
            drawCircle(primary.copy(alpha = .38f), radius * .62f, style = Stroke(1.dp.toPx()))
        }
        FilledIconButton(
            onClick = { activity.listen() },
            modifier = Modifier.size(70.dp).semantics { contentDescription = if (m.listening) "Finish listening" else "Start voice input" }
        ) { MicGlyph(MaterialTheme.colorScheme.onPrimary, Modifier.size(26.dp)) }
    }
}

private fun clock(ms: Long) = Instant.ofEpochMilli(ms).atZone(india)
    .format(DateTimeFormatter.ofPattern("EEE, h:mm a", Locale.ENGLISH)) + " IST"

@Composable
private fun HomeScreen(activity: MainActivity, m: JarrvenModel) {
    var now by remember { mutableStateOf(ZonedDateTime.now(india)) }
    LaunchedEffect(Unit) {
        while (true) {
            now = ZonedDateTime.now(india)
            m.refreshDevice()
            delay(15_000)
        }
    }
    val greeting = when (now.hour) {
        in 0..11 -> m.language("Good morning", "శుభోదయం")
        in 12..16 -> m.language("Good afternoon", "శుభ మధ్యాహ్నం")
        else -> m.language("Good evening", "శుభ సాయంత్రం")
    }
    Page("Jarrven", now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM · h:mm a", Locale.ENGLISH)) + " IST") {
        item {
            val colors = MaterialTheme.colorScheme
            Column(Modifier.fillMaxWidth().background(
                Brush.linearGradient(listOf(colors.primaryContainer, colors.surface)), RoundedCornerShape(28.dp)
            ).padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(greeting, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { VoiceOrb(activity, m) }
                Text(m.voice, modifier = Modifier.align(Alignment.CenterHorizontally), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { m.screen = "Chat" }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(m.language("Open chat", "చాట్ తెరవండి"))
                }
            }
        }
        item {
            Panel(m.language("Next reminder", "తదుపరి రిమైండర్")) {
                val next = m.reminders.firstOrNull()
                Text(next?.title ?: m.language("No reminders scheduled", "రిమైండర్లు లేవు"))
                if (next != null) Text(clock(next.at), color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { m.screen = "Planner" }) { Text("Open planner") }
            }
        }
        item {
            Panel(m.language("Today", "ఈరోజు")) {
                Text("Water · " + m.water() + " glasses")
                LinearProgressIndicator(progress = { (m.water() / 10f).coerceAtMost(1f) }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { m.waterBy(1) }) { Text("+ 1 glass") }
                    OutlinedButton(onClick = { m.waterBy(-1) }, enabled = m.water() > 0) { Text("Undo glass") }
                }
                val tasks = m.tasks()
                Text(tasks.count { it.third }.toString() + " of " + tasks.size + " tasks complete")
            }
        }
        item {
            Panel("System status") {
                Text(m.online)
                Text("Memory · " + m.notes.size + " saved on this phone")
                Text(if (m.notificationsAllowed) "Notifications enabled" else "Notifications need permission")
                Text(if (m.exactAllowed) "Exact alarm access enabled" else "Alarms may arrive late")
                TextButton(onClick = { m.screen = "Settings" }) { Text("Settings") }
            }
        }
    }
}

@Composable
private fun ChatScreen(activity: MainActivity, m: JarrvenModel) {
    val list = rememberLazyListState()
    LaunchedEffect(m.turns.size) {
        if (m.turns.isNotEmpty()) list.scrollToItem(m.turns.lastIndex)
    }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Spacer(Modifier.height(8.dp))
        Heading(m.language("AI Chat", "AI చాట్"), m.online)
        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(m.turns, key = { it.id }) { turn ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        Modifier.align(Alignment.End).widthIn(max = 620.dp),
                        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.primaryContainer
                    ) { Text(turn.message, Modifier.padding(13.dp)) }
                    when (turn.status) {
                        "answered", "local" -> Panel(
                            if (turn.status == "local") "Jarrven · offline reply" else turn.agent.ifBlank { "Jarrven" }
                        ) {
                            Text(turn.answer)
                            TextButton(onClick = { activity.speak(turn.answer) }) { Text("Play reply") }
                        }
                        "review" -> Panel("Delivery needs review") {
                            Text(turn.answer)
                            TextButton(onClick = { m.retry(turn) }) { Text("Send again") }
                        }
                        "queued" -> {
                            Text(turn.answer.ifBlank { "Saved · waiting for backend" },
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (turn.host != m.setting("backend", Backend.defaultHost)) {
                                TextButton(onClick = { m.retry(turn) }) { Text("Use current backend") }
                            } else if (m.online.startsWith("Offline") || turn.answer.isNotBlank()) {
                                TextButton(onClick = { m.screen = "Settings" }) { Text("Connection settings") }
                            }
                        }
                        else -> Text("Waiting for Jarrven…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (m.voice != "Ready") Text(m.voice, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(m.draft, { m.draft = it }, placeholder = { Text(m.language("Message Jarrven", "జార్వెన్‌ను అడగండి")) },
                modifier = Modifier.weight(1f), maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { m.send(m.draft) }))
            IconButton(onClick = { activity.listen() }, modifier = Modifier.semantics { contentDescription = "Speak message" }) {
                MicGlyph(MaterialTheme.colorScheme.primary)
            }
            Button(onClick = { m.send(m.draft) }, enabled = m.draft.isNotBlank(), contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text("Send")
            }
        }
        if (m.voice == "Speaking" || m.voice == "Paused" || m.voice == "Starting voice…") VoiceButtons(activity, m)
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun VoiceButtons(activity: MainActivity, m: JarrvenModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { activity.pauseSpeech() }, enabled = m.voice == "Speaking") { Text("Pause") }
        OutlinedButton(onClick = { activity.resumeSpeech() }, enabled = m.voice == "Paused") { Text("Resume") }
        TextButton(onClick = { activity.stopSpeech() }) { Text("Stop") }
    }
}

@Composable
private fun AssistantScreen(activity: MainActivity, m: JarrvenModel) {
    Page("Assistant", m.language("Speak to Jarrven in Telugu or English.", "తెలుగు లేదా ఆంగ్లంలో జార్వెన్‌తో మాట్లాడండి.")) {
        item {
            Panel("Voice assistant") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { VoiceOrb(activity, m) }
                Text(m.voice, Modifier.align(Alignment.CenterHorizontally))
                VoiceButtons(activity, m)
                TextButton(onClick = {
                    activity.speak(m.language("Hello, this is Jarrven.", "నమస్కారం, నేను జార్వెన్."))
                }) { Text("Test voice") }
            }
        }
        item { MemoryPanel(m) }
    }
}

@Composable
private fun MemoryPanel(m: JarrvenModel) {
    var text by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    Panel("Personal memory") {
        Text("Notes you save here stay on this phone. Your AI conversations are in Chat.")
        OutlinedTextField(text, { text = it }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { m.saveNote(text, editing); text = ""; editing = null }, enabled = text.isNotBlank()) {
            Text(if (editing == null) "Save note" else "Save changes")
        }
        m.notes.forEach { (id, note) ->
            HorizontalDivider()
            Text(note)
            Row {
                TextButton(onClick = { editing = id; text = note }) { Text("Edit") }
                TextButton(onClick = { m.deleteNote(id); if (editing == id) { editing = null; text = "" } }) { Text("Delete") }
            }
        }
    }
}

@Composable
private fun PlannerScreen(activity: MainActivity, m: JarrvenModel) {
    var section by rememberSaveable { mutableStateOf(0) }
    Page(m.language("Planner", "దినచర్య"), "Reminders and routines in India time") {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Reminders", "Tasks", "History").forEachIndexed { index, label ->
                    FilterChip(selected = section == index, onClick = { section = index }, label = { Text(label) })
                }
            }
        }
        when (section) {
            0 -> {
                item { ReminderForm(m) }
                items(m.reminders, key = { it.id }) { reminder ->
                    Panel(reminder.title) {
                        Text(clock(reminder.at) + if (reminder.daily.isNotBlank()) " · Daily" else "")
                        if (reminder.msg != reminder.title) Text(reminder.msg)
                        TextButton(onClick = { m.removeReminder(reminder.id) }) { Text("Cancel reminder") }
                    }
                }
                item {
                    Panel("Daily routine") {
                        Text("Add daily wake-up, hydration, meal and rest reminders.")
                        TextButton(onClick = { m.routine() }) { Text("Add daily routine") }
                        TextButton(onClick = { activity.testReminder() }) { Text("Test notification and voice now") }
                    }
                }
            }
            1 -> item { TaskPanel(m) }
            else -> {
                item {
                    Panel("Summary") {
                        Text("Today · " + m.water() + " glasses of water")
                        Text("Last 7 days · " + (0..6).sumOf { m.water(m.date().minusDays(it.toLong())) } + " glasses")
                        val recent = m.setting("last_completed_reminder")
                        if (recent.isNotBlank()) Text("Last completed reminder · " + recent)
                        val error = m.setting("alert_voice_error")
                        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                    }
                }
                items(m.history()) { (time, title) -> Panel(title) { Text(clock(time)) } }
            }
        }
    }
}

@Composable
private fun ReminderForm(m: JarrvenModel) {
    var title by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf("") }
    var time by rememberSaveable { mutableStateOf("") }
    var daily by rememberSaveable { mutableStateOf(false) }
    Panel("New reminder") {
        if (!m.exactAllowed) Text("Allow exact alarms in Settings for precise timing.")
        if (!m.notificationsAllowed) Text("Enable notifications in Settings to receive alerts.")
        OutlinedTextField(title, { title = it }, label = { Text("Reminder name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(message, { message = it }, label = { Text("Spoken message (optional)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(time, { time = it }, label = { Text("Time in IST (HH:mm)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Toggle("Repeat daily", daily) { daily = it }
        Button(onClick = {
            m.reminder(title, message, time, daily)
            if (title.isNotBlank() && runCatching { Store.next(time.trim()) }.isSuccess) {
                title = ""; message = ""; time = ""
            }
        }, enabled = title.isNotBlank() && time.isNotBlank()) { Text("Schedule") }
    }
}

@Composable
private fun TaskPanel(m: JarrvenModel) {
    var name by rememberSaveable { mutableStateOf("") }
    Panel("To-do list") {
        OutlinedTextField(name, { name = it }, label = { Text("New task") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = { m.changeTask(null, name, false); name = "" }, enabled = name.isNotBlank()) { Text("Add task") }
        m.tasks().forEach { (id, task, done) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(done, { m.changeTask(id, task, it) }, modifier = Modifier.semantics { contentDescription = task })
                Text(task, Modifier.weight(1f))
                TextButton(onClick = { m.removeTask(id) }) { Text("Remove") }
            }
        }
    }
}

@Composable
private fun Toggle(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked, change, modifier = Modifier.semantics { contentDescription = title })
    }
}

@Composable
private fun SettingsScreen(activity: MainActivity, m: JarrvenModel) {
    var address by rememberSaveable { mutableStateOf(m.setting("backend", Backend.defaultHost)) }
    var clear by rememberSaveable { mutableStateOf(false) }
    var engineVoices by remember { mutableStateOf(emptyList<String>()) }
    val language = m.setting("language", "te")
    Page("Settings", "Voice, alarms, connection and privacy") {
        item {
            Panel("Appearance and language") {
                Toggle("Dark mode", m.setting("theme", "dark") == "dark") { m.update("theme", if (it) "dark" else "light") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(language == "te", { m.update("language", "te"); engineVoices = emptyList() }, { Text("తెలుగు") })
                    FilterChip(language == "en", { m.update("language", "en"); engineVoices = emptyList() }, { Text("English") })
                }
            }
        }
        item {
            Panel("Voice") {
                Toggle("Read AI replies aloud", m.setting("voice", "true") == "true") {
                    m.update("voice", it.toString())
                    if (!it) activity.stopSpeech()
                }
                val speed = m.setting("speed", "1.0").toFloat()
                Text("Speech speed · " + String.format(Locale.US, "%.2f", speed))
                Slider(value = speed, onValueChange = { m.update("speed", it.toString()) }, valueRange = .6f..1.6f)
                val pitch = m.setting("pitch", "1.0").toFloat()
                Text("Speech pitch · " + String.format(Locale.US, "%.2f", pitch))
                Slider(value = pitch, onValueChange = { m.update("pitch", it.toString()) }, valueRange = .7f..1.4f)
                OutlinedButton(onClick = {
                    engineVoices = activity.voices(language)
                    if (engineVoices.isEmpty()) m.notice = "No installed voices found for the selected language."
                }) { Text("Choose Android voice") }
                engineVoices.forEach { name ->
                    FilterChip(m.setting("voice_" + language) == name, { m.update("voice_" + language, name) }, { Text(name) })
                }
                if (engineVoices.isNotEmpty()) TextButton(onClick = { m.update("voice_" + language, ""); engineVoices = emptyList() }) {
                    Text("Use system voice")
                }
            }
        }
        item {
            Panel("Notifications and alarms") {
                Toggle("Read reminders aloud", m.setting("spoken_alerts", "true") == "true") { m.update("spoken_alerts", it.toString()) }
                Toggle("Notification sound", m.setting("alert_sound", "true") == "true") { m.update("alert_sound", it.toString()) }
                Toggle("Vibration", m.setting("vibration", "true") == "true") { m.update("vibration", it.toString()) }
                if (!m.notificationsAllowed) Button(onClick = { activity.enableNotifications() }) { Text("Enable notifications") }
                else TextButton(onClick = { activity.enableNotifications() }) { Text("Android notification settings") }
                if (!m.exactAllowed) Button(onClick = { activity.exactSettings() }) { Text("Allow exact alarms") }
                TextButton(onClick = { activity.testReminder() }) { Text("Test alert now") }
            }
        }
        item {
            Panel("AI backend") {
                Text(m.online)
                OutlinedTextField(address, { address = it }, label = { Text("Backend URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Use HTTPS away from home. Your PC’s private Wi-Fi address can use HTTP.")
                Button(onClick = {
                    val url = Backend.validatedHost(address)
                    if (url == null) m.notice = "Enter an HTTPS URL or a private Wi-Fi IP with its port."
                    else { m.update("backend", url); m.checkBackend() }
                }) { Text("Save and check connection") }
            }
        }
        item {
            Panel("Privacy and backup") {
                Text("Backups include local notes, tasks, future reminders and recent hydration. Choose a location you control.")
                OutlinedButton(onClick = { activity.backup() }) { Text("Export backup") }
                OutlinedButton(onClick = { activity.restore() }) { Text("Restore backup") }
                TextButton(onClick = { clear = true }) { Text("Clear local chat") }
            }
        }
        item { Panel("About Jarrven") { Text("Android assistant · 1.1") } }
    }
    if (clear) {
        AlertDialog(onDismissRequest = { clear = false }, title = { Text("Clear local chat?") },
            text = { Text("Chat history and queued messages are removed from this phone.") },
            confirmButton = { TextButton(onClick = { m.clearChat(); clear = false }) { Text("Clear chat") } },
            dismissButton = { TextButton(onClick = { clear = false }) { Text("Cancel") } })
    }
}
