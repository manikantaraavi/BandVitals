package com.repvitals

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import java.time.LocalDate

// ---- Arranging Today -----------------------------------------------------------------------

@Composable
internal fun ArrangeCards(done: () -> Unit) {
    val c = LocalContext.current
    Title("Arrange Today")
    Note("Recovery, sleep, effort and steps always stay on top. Cards you switch off wait under the \"Show more\" button.")
    Panel { Cards.order.forEachIndexed { i, card -> key(card) { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(card.title, Modifier.weight(1f).padding(end = 8.dp), style = body(16, if (card in Cards.folded) Muted else Ink, 500))
        IconButton({ Cards.move(c, card, -1) }, Modifier.size(48.dp), enabled = i > 0) { Icon(Icons.Filled.KeyboardArrowUp, "Move ${card.title} up", tint = if (i > 0) Ink else Rule) }
        IconButton({ Cards.move(c, card, 1) }, Modifier.size(48.dp), enabled = i < Cards.order.size - 1) { Icon(Icons.Filled.KeyboardArrowDown, "Move ${card.title} down", tint = if (i < Cards.order.size - 1) Ink else Rule) }
        Toggle("Show ${card.title} on Today", card !in Cards.folded) { Cards.fold(c, card) }
    } } } }
    MainButton("Done") { done() }
    Link("Back to the usual order") { Cards.reset(c) }
}

@Composable
private fun Toggle(name: String, on: Boolean, change: () -> Unit) = Switch(on, { change() }, Modifier.semantics { contentDescription = name },
    colors = SwitchDefaults.colors(checkedTrackColor = Signal, checkedThumbColor = SignalInk, checkedBorderColor = Signal, uncheckedTrackColor = Sunk, uncheckedThumbColor = Muted, uncheckedBorderColor = Rule))

// ---- Journal -------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JournalCard(vm: MainViewModel, date: LocalDate, effects: List<Journal.Effect>) {
    val j = vm.journal; val day = j.days[date]
    Panel("Journal", if (day == null) null else if (day.isEmpty()) "Nothing special" else "${day.size} logged") {
        Note(if (date == vm.today) "What was part of today?" else "What was part of that day?")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Habit.entries.forEach { t -> Choice(t.word, day?.contains(t) == true) { j.toggle(date, t) } }
            Choice("None of these", day?.isEmpty() == true) { j.none(date) }
        }
        if (effects.isEmpty()) Note("After ${Journal.NEEDED} nights with something and ${Journal.NEEDED} without it, you'll see how your sleep score differs. So far you have logged ${j.days.size} day${if (j.days.size == 1) "" else "s"}.", Muted)
        else { Text("The night after", style = body(15, Muted, 500))
            effects.forEach { e -> Line(e.tag.word, "${e.with.f(0)} against ${e.without.f(0)}", "${Journal.words(e)}. ${e.nights} nights with, ${e.others} without.") }
            Note("Average sleep scores. A pattern in your data, not proof of a cause.", Muted) }
    }
}

// ---- Weekly story --------------------------------------------------------------------------

@Composable
internal fun StoryCard(pages: List<Story.Page>) {
    var open by rememberSaveable { mutableStateOf(false) }
    Panel("Your week") {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) { pages.take(2).forEach { p -> Column(Modifier.weight(1f)) { Text(p.title, style = body(15, Muted, 500)); Text(p.figure, style = display(30), maxLines = 1) } } }
        QuietButton("See the week in ${pages.size} pages") { open = true }
    }
    if (open) StoryPages(pages) { open = false }
}

@Composable
internal fun StoryPages(pages: List<Story.Page>, close: () -> Unit) = Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
    val at = rememberPagerState { pages.size }; val go = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().background(Paper).systemBarsPadding().padding(vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).semantics { stateDescription = "Page ${at.currentPage + 1} of ${pages.size}" }, Arrangement.spacedBy(6.dp)) {
            pages.forEachIndexed { i, p -> Box(Modifier.weight(1f).height(4.dp).background(if (i <= at.currentPage) p.tone.c else Rule, androidx.compose.foundation.shape.CircleShape)) } }
        HorizontalPager(at, Modifier.weight(1f)) { n -> val p = pages[n]
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(p.title, Modifier.semantics { heading() }, style = display(24, weight = 500))
                Spacer(Modifier.height(24.dp))
                Text(p.figure, style = display(if (p.figure.length > 9) 48 else 76))
                Text(p.line, style = body(20, Ink))
                if (p.bars.isNotEmpty()) StoryBars(p)
                p.more?.let { Text(it, style = body(17, Soft)) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            QuietButton(if (at.currentPage == 0) "Close" else "Back") { if (at.currentPage == 0) close() else go.launch { at.animateScrollToPage(at.currentPage - 1) } }
            Spacer(Modifier.weight(1f))
            MainButton(if (at.currentPage == pages.size - 1) "Done" else "Next") { if (at.currentPage == pages.size - 1) close() else go.launch { at.animateScrollToPage(at.currentPage + 1) } }
        }
    }
}

/** Seven days, the best one in full colour. A day without a reading keeps its place as a short outline. */
@Composable
private fun StoryBars(p: Story.Page) {
    val best = p.bars.filterNotNull().maxOrNull(); val from = LocalDate.now().minusDays(7)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val strong = p.tone.c; val weak = p.tone.c.copy(.45f); val none = Rule
        Canvas(Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = "${p.title} for each of the last seven days" }) {
            val w = size.width / 7; val r = CornerRadius(6.dp.toPx())
            p.bars.forEachIndexed { i, v -> val h = if (v == null) 6.dp.toPx() else (v / p.top).toFloat().coerceIn(.04f, 1f) * size.height
                drawRoundRect(if (v == null) none else if (v == best) strong else weak, Offset(i * w + w * .18f, size.height - h), Size(w * .64f, h), r) }
        }
        Row { (0L..6L).forEach { Text(from.plusDays(it).dayOfWeek.name.take(1), Modifier.weight(1f), style = body(13, Muted), textAlign = androidx.compose.ui.text.style.TextAlign.Center) } }
    }
}

// ---- Gym -----------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GymPanel(vm: MainViewModel, p: Profile) {
    val g = vm.gym; val s by vm.ble.state.collectAsState(); val withPermission = rememberBlePermission(vm)
    if (g == null) {
        if (vm.live.running || vm.live.samples.isNotEmpty()) return // a recording is under way: one thing at a time
        var rest by rememberSaveable { mutableIntStateOf(90) }
        Panel("Gym mode") {
            Note("Counts your sets and rests, and tells you when your pulse has come down enough for the next one.")
            Text("Shortest rest", style = body(15, Muted, 500))
            Pills(listOf(60, 90, 120, 180), rest, { Gym.time(it.toLong()) }) { rest = it }
            MainButton("Start gym", vm.repStep == null) { withPermission { if (!vm.repLive && s.hasHeartRate != true) vm.startRepLive(); vm.startGym(rest) } }
        }
        return
    }
    val bpm = vm.repBpm.takeIf { vm.repPulse != PulseCheck.State.STUCK } ?: s.bpm; val calm = remember(vm.days, p) { vm.gymCalm() }
    val state = g.state(vm.gymNow, bpm, calm); val feel = LocalHapticFeedback.current
    val view = androidx.compose.ui.platform.LocalView.current; val going = g.over == null
    DisposableEffect(going) { view.keepScreenOn = going; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(state) { if (state == Gym.State.READY) feel.performHapticFeedback(HapticFeedbackType.LongPress) }
    Panel("Gym mode", if (g.over == null) Gym.time((vm.gymNow - g.began).coerceAtLeast(0) / 1000) else null) {
        if (state == Gym.State.OVER) {
            Figure("${g.sets} set${if (g.sets == 1) "" else "s"}", 64)
            Line("Time", Gym.time((g.over!! - g.began) / 1000)); if (g.exercises.size > 1) Line("Exercises", "${g.exercises.size}", g.exercises.joinToString(", ") { "$it" } + " sets")
            if (g.rests.isNotEmpty()) Line("Average rest", Gym.time(g.rests.average().toLong() / 1000))
            if (vm.live.samples.isNotEmpty()) Note("Save the recording below to add it to today's effort.")
            QuietButton("Close") { vm.closeGym() }
            return@Panel
        }
        Text(when (state) { Gym.State.LIFTING -> "Set ${g.exercises.last() + 1}"; Gym.State.READY -> "Ready for set ${g.exercises.last() + 1}"; else -> "Rest" }, style = body(17, if (state == Gym.State.READY) Tone.RECOVERY.c else Muted, 600))
        Figure(g.rested(vm.gymNow)?.let(Gym::time) ?: (bpm?.let { "$it bpm" } ?: "Go"), 84)
        if (g.restFrom != null) Note(when {
            bpm == null -> "No live pulse right now, so only the time counts."
            state == Gym.State.READY && bpm > calm -> "Your pulse is still $bpm. Rest longer if you feel you need it."
            state == Gym.State.READY -> "Your pulse is down to $bpm."
            bpm > calm -> "Pulse $bpm, waiting for $calm" + (g.top?.takeIf { it > bpm }?.let { ". Down ${it - bpm} from the top" } ?: "") + "."
            else -> "Pulse $bpm, already calm. Resting until ${Gym.time(g.rest.toLong())}." })
        else if (bpm == null) Note("Waiting for a pulse. Sets and rests work without it.")
        MainButton(if (g.restFrom == null) "Set done" else "Start next set") { vm.gymSet() }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton("Next exercise", g.exercises.last() > 0) { vm.gymNext() }
            QuietButton("Finish") { vm.finishGym() }
        }
        Note("Exercise ${g.exercises.size}, ${g.sets} set${if (g.sets == 1) "" else "s"} so far. The band sends a pulse about every 10 seconds.", Muted)
    }
}

// ---- Reminders ----------------------------------------------------------------------------

@Composable
internal fun RemindersCard(vm: MainViewModel) {
    val c = LocalContext.current
    Section("Reminders") {
        Nudge.Kind.entries.forEach { k -> var on by remember { mutableStateOf(Nudge.on(c, k)) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(k.title, style = body(16, Ink, 500)); Text(k.about, style = body(14, Muted)) }
                Toggle(k.title, on) { on = !on; Nudge.set(c, k, on); if (on) vm.saved.profile?.let { Nudge.plan(c, vm.days, it) } }
            } }
        NotificationButton(vm)
    }
}

// ---- AI on this phone ----------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiCard(vm: MainViewModel) {
    val c = LocalContext.current; val phone = remember { Phone.of(c) }; val fits = remember { Model.fitting(phone) }
    val nano by produceState<Result<Boolean?>?>(null) { value = Result.success(Coach.nanoReady()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::takeModel) }
    var other by rememberSaveable { mutableStateOf(false) }
    Section("AI on this phone") {
        Line("Memory", "${(phone.ram / 1000.0).f(1)} GB"); Line("Chip", phone.chip, if (phone.wide) "64-bit" else "32-bit, too old for AI models"); Line("Android", phone.android)
        val own = nano?.getOrNull() == true || nano?.isSuccess == true && nano?.getOrNull() == null
        val name = vm.modelName
        when {
            nano == null -> Note("Checking for a built-in model…", Muted)
            own -> { Text("Gemini Nano is built in", style = body(17, Ink, 600)); Note("The best fit for this phone. It already writes your daily note, so there is nothing to set up.") }
            name != null -> { Text(name, style = body(17, Ink, 600)); Note(if (LocalAi.failed(c)) "It stopped working on this phone, so your notes are written by the app's own rules." else "Writes your daily note" + (LocalAi.seconds(c)?.let { ", in about $it seconds" } ?: "") + ".") }
            fits.isEmpty() -> { Text("The app's own rules fit this phone", style = body(17, Ink, 600)); Note("AI models need more memory or a newer chip. Your notes and every other feature work the same without one.") }
            else -> Suggest(fits.first(), "Best fit for this phone")
        }
        if (!own && nano != null) {
            vm.modelBusy?.let { Syncing(it, vm.modelProgress) }
            if (vm.modelBusy == null && name == null && fits.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MainButton("Open its download page") { open(c, fits.first(), vm) }; QuietButton("Choose the file") { pick.launch(arrayOf("*/*")) } }
                Note("Your browser downloads the file, because this app has no internet access. Then choose it here. The model runs only on your phone.", Muted)
                if (fits.size > 1) { Link(if (other) "Hide the smaller model" else "A smaller model") { other = !other }
                    if (other) fits.drop(1).forEach { m -> Suggest(m, null); Link("Open the page for ${m.title}") { open(c, m, vm) } } }
            }
            if (vm.modelBusy == null && name != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("Test it") { vm.testModel() }; QuietButton("Use another file") { pick.launch(arrayOf("*/*")) }; QuietButton("Remove") { vm.removeModel() } }
        }
    }
}
@Composable
private fun Suggest(m: Model, head: String?) { if (head != null) Text(head, style = body(15, Muted, 500))
    Line(m.title, if (m.mb >= 1000) "${(m.mb / 1000.0).f(1)} GB" else "${m.mb} MB", m.about); Note("File: ${m.file}", Muted) }
private fun open(c: android.content.Context, m: Model, vm: MainViewModel) { runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(m.url))) }.onFailure { vm.message = "No browser found. The address is ${m.url}" } }

// ---- Updates -------------------------------------------------------------------------------

/** The newest release on GitHub. The browser fetches it, so this app still needs no internet access. */
internal object Update {
    const val PAGE = "https://github.com/manikantaraavi/BandVitals/releases/latest"
    fun file(abis: List<String>) = when { "arm64-v8a" in abis -> "BandVitals-arm64.apk"; "armeabi-v7a" in abis && "x86_64" !in abis && "x86" !in abis -> "BandVitals-older-32bit.apk"; else -> "BandVitals-universal.apk" }
    fun link(abis: List<String>) = "$PAGE/download/${file(abis)}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UpdateCard(vm: MainViewModel) {
    val c = LocalContext.current; val abis = remember { android.os.Build.SUPPORTED_ABIS.toList() }
    val version = remember { runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() }
    fun go(url: String) { runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { vm.message = "No browser found. The address is $url" } }
    Section("Update") {
        version?.let { Line("Your version", it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MainButton("Download the newest") { go(Update.link(abis)) }; QuietButton("See what's new") { go(Update.PAGE) } }
        Note("Your browser gets the file from GitHub. Open it when it's done and Android updates the app. Your data stays.", Muted)
    }
}
