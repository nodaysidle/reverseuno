package com.nodaysidle.reverseuno.ui

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Circle
import com.composables.icons.lucide.Clock3
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.Gauge
import com.composables.icons.lucide.LoaderCircle
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Mic
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.RotateCcw
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Star
import com.composables.icons.lucide.Trash2
import com.composables.icons.lucide.Type
import com.composables.icons.lucide.Wand
import com.composables.icons.lucide.X
import com.nodaysidle.reverseuno.core.DictationEntry
import com.nodaysidle.reverseuno.core.EntryStatus
import com.nodaysidle.reverseuno.core.HistoryFilter
import com.nodaysidle.reverseuno.core.Stats
import com.nodaysidle.reverseuno.core.Store
import com.nodaysidle.reverseuno.core.StoreData
import com.nodaysidle.reverseuno.core.Suggestion
import com.nodaysidle.reverseuno.core.currentStreak
import com.nodaysidle.reverseuno.core.dayOf
import com.nodaysidle.reverseuno.core.filterHistory
import com.nodaysidle.reverseuno.core.lastNDays
import com.nodaysidle.reverseuno.core.statsFromHistory
import com.nodaysidle.reverseuno.core.timeSavedMinutes
import com.nodaysidle.reverseuno.core.truncate
import com.nodaysidle.reverseuno.core.wordsPerMinute
import com.nodaysidle.reverseuno.dictation.HistoryRetry
import com.nodaysidle.reverseuno.dictation.HubDictation
import com.nodaysidle.reverseuno.dictation.HubPhase
import com.nodaysidle.reverseuno.security.KeyVault
import com.nodaysidle.reverseuno.security.Secret
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private val TimeFmt: DateTimeFormatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
private val DateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d")
private val DayFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, MMMM d")

private fun number(value: Int): String = NumberFormat.getInstance().format(value)
private fun timeOf(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    TimeFmt.format(Instant.ofEpochMilli(millis).atZone(zone))
private fun dateOf(millis: Long): String = DateFmt.format(dayOf(millis))

private fun dayLabel(day: LocalDate, today: LocalDate = LocalDate.now()): String = when (day) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> DayFmt.format(day)
}

private fun duration(ms: Long): String {
    if (ms <= 0) return "0s"
    val seconds = Math.round(ms / 1000.0)
    if (seconds < 60) return "${seconds}s"
    val rest = seconds % 60
    return if (rest == 0L) "${seconds / 60}m" else "${seconds / 60}m ${rest}s"
}

/** The user-facing name of the app the text went into, resolved now for entries saved without one; hub dictations have none. */
private fun appLabel(context: android.content.Context, entry: DictationEntry) =
    truncate(entry.appTitle.ifEmpty { AppNames.of(context, entry.appClass) }.ifEmpty { "reverseuno" }, 22)

private fun toast(context: android.content.Context, message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

/** One value per day for the last [n] days, so each stat card draws its own trend. */
private class WeeklySeries(val words: List<Float>, val active: List<Float>, val saved: List<Float>, val pace: List<Float>)

private fun weeklySeries(history: List<DictationEntry>, days: List<LocalDate>): WeeklySeries {
    val words = HashMap<LocalDate, Int>()
    val speaking = HashMap<LocalDate, Long>()
    for (entry in history) {
        if (entry.error != null || entry.status != EntryStatus.DONE) continue
        val day = dayOf(entry.createdAt)
        words.merge(day, entry.wordCount, Int::plus)
        speaking.merge(day, entry.durationMs, Long::plus)
    }
    fun w(d: LocalDate) = (words[d] ?: 0).toFloat()
    fun ms(d: LocalDate) = (speaking[d] ?: 0L).toFloat()
    return WeeklySeries(
        words = days.map(::w),
        active = days.map { if (w(it) > 0) 1f else 0f },
        saved = days.map { maxOf(0f, w(it) / 40f - ms(it) / 60_000f) },
        pace = days.map { if (ms(it) > 0) w(it) / ms(it) * 60_000f else 0f },
    )
}

@Composable
fun HomeScreen(data: StoreData, navigate: (Page) -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now() }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(HistoryFilter.ALL) }
    var openId by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose {}
    }
    val keyVersion by KeyVault.version.collectAsState()
    val activeSecret = if (data.settings.stt.provider == "mistral") Secret.MISTRAL else Secret.DEEPGRAM
    val micOn = remember(tick) { SystemSetup.hasMic(context) }
    val a11yOn = remember(tick) { SystemSetup.isAccessibilityOn(context) }
    val keyOn = remember(tick, keyVersion, activeSecret) {
        KeyVault.getCached(context, activeSecret).isNotBlank()
    }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val askMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }

    val dictation by HubDictation.state.collectAsState()
    val retrying by HistoryRetry.running.collectAsState()
    val needle = query.trim().lowercase()
    val notTranscribed = remember(data.history) { filterHistory(data.history, HistoryFilter.NOT_TRANSCRIBED).size }
    // The filter disappears with the last failed dictation; fall back to everything.
    val activeFilter = if (notTranscribed == 0) HistoryFilter.ALL else filter
    val filtered = remember(data.history, needle, activeFilter) {
        val shown = filterHistory(data.history, activeFilter)
        if (needle.isEmpty()) shown
        else shown.filter {
            "${it.text} ${it.appClass} ${it.appTitle} ${AppNames.of(context, it.appClass)}".lowercase().contains(needle)
        }
    }
    val groups = remember(filtered) { filtered.groupBy { dayOf(it.createdAt) }.entries.toList() }

    // Bare by design: the bubble is the product, so Home is the status line and the dictations it produced.
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = Gutter, end = Gutter, top = 16.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The bubble is an accessibility overlay now, so "display over other apps" is optional.
            if (!micOn || !a11yOn || !keyOn) {
                item(key = "setup", contentType = "setup") {
                    SetupCard(
                        micOn, a11yOn, keyOn, activeSecret,
                        askMic,
                        { SystemSetup.openAccessibility(context) },
                        { navigate(Page.SETTINGS) },
                    )
                }
            }
            item(key = "status", contentType = "status") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BubbleStatus(live = a11yOn && data.settings.bubble.enabled, a11yOn = a11yOn)
                    if (dictation.phase != HubPhase.IDLE && dictation.message.isNotBlank()) {
                        Text(dictation.message, style = Type.small, color = if (dictation.phase == HubPhase.ERROR) Tokens.red else Tokens.inkSoft)
                    }
                }
            }
            item(key = "search", contentType = "search") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Input(query, { query = it }, "Search", Modifier.weight(1f), shape = Pill, leading = Lucide.Search)
                    if (query.isNotEmpty()) IconBtn(Lucide.X, "Clear search", { query = "" })
                }
            }
            if (notTranscribed > 0) {
                item(key = "filter", contentType = "filter") {
                    Segmented(
                        activeFilter,
                        listOf(HistoryFilter.ALL to "All", HistoryFilter.NOT_TRANSCRIBED to "Not transcribed · $notTranscribed"),
                        { filter = it },
                    )
                }
            }
            items(data.suggestions.take(3), key = { "s" + it.id }, contentType = { "suggestion" }) { SuggestionCard(it, context) }
            if (groups.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    EmptyState(
                        Lucide.Mic,
                        if (needle.isNotEmpty()) "Nothing matches that search" else "No dictations yet",
                        if (needle.isNotEmpty()) "Try another word or an app name."
                        else "Tap the bubble in any text field, or the button below, and speak.",
                    ) {
                        if (needle.isNotEmpty()) Btn("Clear search", { query = "" }, size = BtnSize.SM)
                    }
                }
            }
            for ((day, entries) in groups) {
                item(key = "g$day", contentType = "day_header") {
                    Text(dayLabel(day, today), style = Type.label, color = Tokens.muted, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
                }
                items(entries, key = { it.id }, contentType = { "history_row" }) { entry ->
                    HistoryRow(
                        entry = entry,
                        inFlight = entry.id in retrying,
                        zone = zone,
                        context = context,
                        clipboard = clipboard,
                        onOpen = { openId = entry.id },
                    )
                }
            }
        }
        RecordButton(micOn, askMic, Modifier.align(Alignment.BottomEnd).padding(end = Gutter - 10.dp, bottom = 6.dp))
    }

    val open = remember(data.history, openId) { data.history.find { it.id == openId } }
    if (open != null) EntrySheet(open, data.suggestions) { openId = null }
}

@Composable
private fun SetupCard(
    micOn: Boolean,
    a11yOn: Boolean,
    keyOn: Boolean,
    activeSecret: Secret,
    askMic: () -> Unit,
    openA11y: () -> Unit,
    openSettings: () -> Unit,
) {
    val steps = listOf(micOn, a11yOn, keyOn)
    val done = steps.count { it }
    val keyTitle = if (activeSecret == Secret.MISTRAL) "Add a Mistral key" else "Add a Deepgram key"
    val keyDetail = if (activeSecret == Secret.MISTRAL) {
        "Live speech-to-text with Mistral Voxtral 3."
    } else {
        "Live speech-to-text with Deepgram Nova-3."
    }
    Card(Modifier.fillMaxWidth()) {
        Eyebrow("Get set up")
        Spacer(Modifier.height(6.dp))
        Text("$done of ${steps.size} done", style = Type.sectionTitle, color = Tokens.ink)
        Spacer(Modifier.height(6.dp))
        SetupItem(micOn, "Allow the microphone", "Reverseuno listens only while you dictate.", "Allow", askMic)
        SetupItem(a11yOn, "Turn on the accessibility service", "It sees the text field and types what you say.", "Turn on", openA11y)
        SetupItem(keyOn, keyTitle, keyDetail, "Add key", openSettings)
    }
}

@Composable
private fun SetupItem(done: Boolean, title: String, detail: String, action: String, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(if (done) Lucide.Check else Lucide.Circle, null, Modifier.size(16.dp), tint = if (done) Tokens.green else Tokens.muted)
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.label, color = if (done) Tokens.muted else Tokens.ink)
            if (!done) Text(detail, style = Type.hint, color = Tokens.muted)
        }
        if (!done) Btn(action, onAction, variant = BtnVariant.PRIMARY, size = BtnSize.SM)
    }
}

/** The bubble's state in one line; the dot is green only while the bubble is really live. */
@Composable
private fun BubbleStatus(live: Boolean, a11yOn: Boolean) {
    Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(7.dp).background(if (live) Tokens.green else Tokens.muted, CircleShape))
        Text(
            when {
                live -> "Ready"
                !a11yOn -> "Bubble off. Turn on the accessibility service."
                else -> "Bubble hidden. Show it in Settings."
            },
            style = Type.small, color = Tokens.inkSoft,
        )
    }
}

/** In-app dictation, drawn as the same mark as the floating bubble so the two read as one control. */
@Composable
private fun RecordButton(micOn: Boolean, askMic: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val state by HubDictation.state.collectAsState()
    val bubble = when (state.phase) {
        HubPhase.LISTENING -> BubbleState.RECORDING
        HubPhase.WORKING -> BubbleState.PROCESSING
        else -> BubbleState.IDLE
    }
    DictationBubble(
        bubble,
        levelsProvider = { HubDictation.currentLevels() },
        message = "",
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .clickable(
                enabled = state.phase != HubPhase.WORKING,
                role = Role.Button,
                onClickLabel = if (state.phase == HubPhase.LISTENING) "Stop and save" else "New dictation",
            ) { if (micOn) HubDictation.toggle(context) else askMic() },
    )
}

/** The usage numbers, shown in Settings so Home stays a list. */
@Composable
fun UsageStats(history: List<DictationEntry>) {
    val stats = remember(history) { statsFromHistory(history) }
    val week = remember(stats) { lastNDays(stats.days, 7) }
    val series = remember(history, week) { weeklySeries(history, week.map { it.first }) }
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StatGrid(stats, series)
        WeekCard(week, stats.totalWords)
    }
}

@Composable
private fun StatGrid(stats: Stats, series: WeeklySeries) {
    val streak = currentStreak(stats.days)
    val wpm = wordsPerMinute(stats)
    val saved = timeSavedMinutes(stats)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // One hero metric; the supporting numbers sit below it at half weight.
        Card(Modifier.fillMaxWidth(), background = Tokens.accent.copy(alpha = 0.08f), padding = PaddingValues(18.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Eyebrow("Words dictated")
                    Spacer(Modifier.height(8.dp))
                    Text(number(stats.totalWords), style = Type.statNumber.copy(fontSize = 48.sp), color = Tokens.ink, maxLines = 1)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${number(stats.totalDictations)} ${if (stats.totalDictations == 1) "dictation" else "dictations"} · ${if (streak == 1) "1-day streak" else "$streak-day streak"}",
                        style = Type.hint,
                        color = Tokens.muted,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Sparkline(series.words, height = 48.dp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Time saved", if (saved < 1) "<1m" else "${number(saved)}m", "vs. typing at 40 wpm", Lucide.Clock3, series.saved, Modifier.weight(1f))
            StatCard("Speaking pace", if (wpm > 0) number(wpm) else "0", if (wpm > 0) "words per minute" else "dictate to measure", Lucide.Gauge, series.pace, Modifier.weight(1f), Tokens.lavender.copy(alpha = 0.12f))
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, hint: String, icon: ImageVector, values: List<Float>, modifier: Modifier, tint: Color? = null) {
    Card(modifier, background = tint, padding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(24.dp).clip(RoundedCornerShape(8.dp)).background(Tokens.ink.copy(alpha = 0.07f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(13.dp), tint = Tokens.inkSoft)
            }
            Text(label.uppercase(), style = Type.eyebrow.copy(fontSize = 9.5.sp), color = Tokens.muted, maxLines = 2)
        }
        Spacer(Modifier.height(10.dp))
        Text(value, style = Type.statNumber.copy(fontSize = 36.sp), color = Tokens.ink, maxLines = 1)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(hint, style = Type.hint, color = Tokens.muted, modifier = Modifier.weight(1f).padding(end = 6.dp), maxLines = 2)
            Sparkline(values)
        }
    }
}

@Composable
private fun Sparkline(values: List<Float>, height: Dp = 26.dp) {
    val max = maxOf(1f, values.maxOrNull() ?: 0f)
    Row(Modifier.height(height), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        values.forEachIndexed { i, v ->
            Box(
                Modifier.width(4.dp).fillMaxHeight(maxOf(0.08f, v / max)).clip(RoundedCornerShape(2.dp))
                    .background(if (i == values.lastIndex) Tokens.accent else Tokens.ink.copy(alpha = 0.16f)),
            )
        }
    }
}

@Composable
private fun WeekCard(week: List<Pair<LocalDate, Int>>, totalWords: Int) {
    val max = maxOf(1, week.maxOf { it.second })
    Card(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Eyebrow("This week")
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(number(week.sumOf { it.second }), style = Type.statNumber.copy(fontSize = 30.sp), color = Tokens.ink)
                    Text("WORDS", style = Type.eyebrow.copy(fontSize = 9.5.sp), color = Tokens.muted, modifier = Modifier.padding(bottom = 5.dp))
                }
            }
            Chip("${number(totalWords)} all time", bg = Tokens.lavender.copy(alpha = 0.18f), fg = Tokens.ink)
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            week.forEachIndexed { i, (day, words) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(10.dp)).background(Tokens.ink.copy(alpha = 0.05f)), contentAlignment = Alignment.BottomCenter) {
                        Box(
                            Modifier.fillMaxWidth().fillMaxHeight(maxOf(0.04f, words / max.toFloat())).clip(RoundedCornerShape(10.dp))
                                .background(
                                    when {
                                        i == week.lastIndex -> Tokens.accent
                                        words > 0 -> Tokens.inkSoft.copy(alpha = 0.55f)
                                        else -> Tokens.ink.copy(alpha = 0.10f)
                                    },
                                ),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(day.dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW, Locale.getDefault()), style = Type.eyebrow.copy(fontSize = 10.sp), color = Tokens.muted)
                }
            }
        }
    }
}

@Composable
private fun SuggestionCard(s: Suggestion, context: android.content.Context) {
    Card(Modifier.fillMaxWidth(), background = Tokens.lavender.copy(alpha = 0.12f), padding = PaddingValues(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Lucide.Wand, null, Modifier.size(18.dp).padding(top = 2.dp), tint = Tokens.violet)
            Column(Modifier.weight(1f)) {
                Text("Learn from your edit", style = Type.label, color = Tokens.ink)
                Spacer(Modifier.height(2.dp))
                Text("You changed \"${s.from}\" to \"${s.to}\". Add it to your dictionary?", style = Type.sub, color = Tokens.inkSoft)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("Add", { Store.acceptSuggestion(s.id); toast(context, "Added to dictionary") }, variant = BtnVariant.PRIMARY, size = BtnSize.SM, icon = Lucide.Check)
            Btn("Not now", { Store.dismissSuggestion(s.id) }, size = BtnSize.SM)
        }
    }
}

@Composable
private fun HistoryRow(
    entry: DictationEntry,
    inFlight: Boolean,
    zone: ZoneId,
    context: android.content.Context,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    onOpen: () -> Unit,
) {
    val waiting = entry.status != EntryStatus.DONE
    // Keyed by entry: a recycled row must not inherit another entry's open confirmation.
    var confirmDelete by remember(entry.id) { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth(),
        flat = true,
        background = if (entry.error != null || entry.status == EntryStatus.FAILED) Tokens.redSoft.copy(alpha = 0.25f) else null,
        padding = PaddingValues(start = 16.dp, top = 13.dp, end = 6.dp, bottom = 4.dp),
        // A pending or failed entry has no text to edit yet.
        onClick = if (waiting) ({}) else onOpen,
    ) {
        val body = when {
            inFlight || entry.status == EntryStatus.PENDING -> "Transcribing…"
            entry.status == EntryStatus.FAILED -> "Not transcribed · ${entry.error ?: "unknown error"}"
            else -> entry.text
        }
        Text(body, style = Type.body, color = if (waiting) Tokens.inkSoft else Tokens.ink, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 10.dp))
        Spacer(Modifier.height(6.dp))
        Text("${timeOf(entry.createdAt, zone)} · ${appLabel(context, entry)} · ${duration(entry.durationMs)}", style = Type.hint, color = Tokens.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (entry.status) {
                    EntryStatus.PENDING -> Chip("pending")
                    EntryStatus.FAILED -> Chip(if (entry.attempts > 1) "failed ×${entry.attempts}" else "failed", bg = Tokens.redSoft, fg = Tokens.red)
                    EntryStatus.DONE -> {
                        if (entry.asrMs > 0) Chip("${entry.asrMs} ms", mono = true)
                        if (entry.editedText != null) Chip("edited", bg = Tokens.lavender.copy(alpha = 0.18f), fg = Tokens.ink)
                        if (entry.error != null) Chip("failed", bg = Tokens.redSoft, fg = Tokens.red)
                        else if (!entry.inserted) Chip("saved only")
                    }
                }
            }
            AnimatedContent(targetState = confirmDelete, label = "delete_confirm") { confirming ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (confirming) {
                        // Deleting also removes the recording, which for a failed dictation is the only copy.
                        Btn("Cancel", { confirmDelete = false }, size = BtnSize.SM)
                        Spacer(Modifier.width(8.dp))
                        Btn("Delete", { Store.deleteHistory(entry.id); toast(context, "Dictation deleted") }, variant = BtnVariant.DANGER, size = BtnSize.SM)
                        Spacer(Modifier.width(10.dp))
                    } else {
                        if (waiting) {
                            if (inFlight) IconBtn(Lucide.LoaderCircle, "Retrying", {})
                            else if (entry.audioPath != null) IconBtn(Lucide.RotateCcw, "Retry", { HistoryRetry.retry(context, entry.id) { toast(context, it) } }, tint = BrandAccent)
                        } else {
                            IconBtn(Lucide.Copy, "Copy", { clipboard.setText(AnnotatedString(entry.text)); toast(context, "Copied to clipboard") })
                            IconBtn(Lucide.Star, if (entry.flagged) "Unflag" else "Flag", { Store.updateHistory(entry.id) { it.copy(flagged = !it.flagged) } }, tint = if (entry.flagged) BrandAccent else Tokens.inkSoft)
                            IconBtn(Lucide.Pencil, "Edit", onOpen)
                        }
                        IconBtn(Lucide.Trash2, "Delete", { confirmDelete = true }, tint = Tokens.red)
                    }
                }
            }
        }
    }
}

/** Port of EntryDrawer: raw vs final text, edit-to-learn, metadata. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntrySheet(entry: DictationEntry, suggestions: List<Suggestion>, onClose: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val openedAt = remember { System.currentTimeMillis() }
    var editing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(entry.text) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Tokens.paper2) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = Gutter).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Eyebrow("${dateOf(entry.createdAt)} · ${timeOf(entry.createdAt)}")
                    Spacer(Modifier.height(4.dp))
                    Text("Dictation", style = Type.sectionTitle, color = Tokens.ink)
                }
                IconBtn(Lucide.X, "Close", onClose)
            }
            if (editing) Input(text, { text = it }, "Edit the text", singleLine = false, minLines = 5)
            else Text(entry.text, style = Type.body.copy(fontSize = 15.sp, lineHeight = 23.sp), color = Tokens.ink)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (editing) {
                    Btn("Save edit", {
                        if (text.isNotBlank() && text != entry.text) {
                            Store.recordEdit(entry.id, text)
                            toast(context, "Dictation updated")
                        }
                        editing = false
                    }, variant = BtnVariant.PRIMARY, size = BtnSize.SM, icon = Lucide.Check)
                    Btn("Cancel", { editing = false; text = entry.text }, size = BtnSize.SM)
                } else {
                    Btn("Copy", { clipboard.setText(AnnotatedString(entry.text)); toast(context, "Copied to clipboard") }, variant = BtnVariant.SOFT, size = BtnSize.SM, icon = Lucide.Copy)
                    Btn("Edit", { text = entry.text; editing = true }, variant = BtnVariant.SOFT, size = BtnSize.SM, icon = Lucide.Pencil)
                    if (confirmDelete) {
                        Btn("Cancel", { confirmDelete = false }, size = BtnSize.SM)
                        Btn("Delete", { Store.deleteHistory(entry.id); toast(context, "Dictation deleted"); onClose() }, variant = BtnVariant.DANGER, size = BtnSize.SM, icon = Lucide.Trash2)
                    } else {
                        Btn("Delete", { confirmDelete = true }, variant = BtnVariant.SOFT, size = BtnSize.SM, icon = Lucide.Trash2)
                    }
                }
            }

            val fresh = suggestions.filter { it.createdAt >= openedAt }
            if (fresh.isNotEmpty()) {
                Card(Modifier.fillMaxWidth(), background = Tokens.lavender.copy(alpha = 0.12f), padding = PaddingValues(14.dp)) {
                    Eyebrow("Teach the dictionary", icon = Lucide.Wand)
                    fresh.forEach { s ->
                        Spacer(Modifier.height(10.dp))
                        Text("${s.from} → ${s.to}", style = Type.label, color = Tokens.ink)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Btn("Add", { Store.acceptSuggestion(s.id); toast(context, "Added to dictionary") }, variant = BtnVariant.PRIMARY, size = BtnSize.SM)
                            Btn("Dismiss", { Store.dismissSuggestion(s.id) }, size = BtnSize.SM)
                        }
                    }
                }
            }

            Column {
                listOf(
                    "App" to appLabel(context, entry),
                    "Spoken" to duration(entry.durationMs),
                    "Words" to "${entry.wordCount}",
                    "Language" to entry.language.ifEmpty { "auto" },
                    "ASR" to if (entry.asrMs > 0) "${entry.asrMs} ms" else "—",
                    "Model" to entry.model.ifEmpty { entry.provider },
                    "Total" to duration(entry.totalMs),
                ).forEach { (k, v) ->
                    HorizontalDivider(color = Tokens.line)
                    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(k.uppercase(), style = Type.eyebrow.copy(fontSize = 10.sp), color = Tokens.muted)
                        Text(v, style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = Tokens.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 16.dp))
                    }
                }
            }

            if (entry.error != null) {
                Card(Modifier.fillMaxWidth(), background = Tokens.redSoft.copy(alpha = 0.4f), padding = PaddingValues(14.dp)) {
                    Text("Insert failed", style = Type.label, color = Tokens.red)
                    Text(truncate(entry.error, 220), style = Type.sub, color = Tokens.inkSoft)
                }
            }
        }
    }
}
