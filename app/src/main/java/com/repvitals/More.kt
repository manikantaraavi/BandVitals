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
    val j = vm.journal; val shown = date; val date = Journal.dayOf(shown, java.time.LocalDateTime.now()); val day = j.days[date]
    Panel("Journal", if (day == null) null else if (day.isEmpty()) "Nothing special" else "${day.size} logged") {
        Note(if (date != shown) "What was part of yesterday? Your night hasn't started yet, so this still counts for the day before." else if (date == vm.today) "What was part of today?" else "What was part of that day?")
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
    val g = vm.gym; val s by vm.ble.state.collectAsState()
    if (g == null) {
        if (vm.live.running || vm.live.samples.isNotEmpty()) return // a recording is under way: one thing at a time
        var rest by rememberSaveable { mutableIntStateOf(90) }; val withPermission = rememberBlePermission(vm) { vm.startGym(rest) } // without a pulse the time still counts
        Panel("Gym mode") {
            Note("Counts your sets and rests, and tells you when your pulse has come down enough for the next one.")
            Text("Shortest rest", style = body(15, Muted, 500))
            Pills(listOf(60, 90, 120, 180), rest, { Gym.time(it.toLong()) }) { rest = it }
            MainButton("Start gym", vm.repStep == null) { withPermission { if (!vm.repLive && s.hasHeartRate != true) vm.startRepLive(); vm.startGym(rest) } }
        }
        return
    }
    val bpm = vm.gymPulse; val calm = remember(vm.days, p) { vm.gymCalm() }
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
        Figure(g.rested(vm.gymNow)?.let(Gym::time) ?: (bpm?.let { "$it bpm" } ?: "Go"), if (g.restFrom == null && bpm != null) 60 else 84)
        if (g.restFrom != null) Note(when {
            bpm == null -> "No live pulse right now, so only the time counts."
            state == Gym.State.READY && bpm > calm -> "Your pulse is still $bpm. Rest longer if you feel you need it."
            state == Gym.State.READY -> "Your pulse is down to $bpm."
            bpm > calm -> "Pulse $bpm, waiting for $calm" + (g.top?.takeIf { it > bpm }?.let { ". Down ${it - bpm} from the top" } ?: "") + "."
            else -> "Pulse $bpm, already calm. Your rest is ${Gym.time(g.rest.toLong())}." })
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
        Note("Wind down buzzes once, long. Charge buzzes three times, short. In gym mode, two buzzes mean your rest is over. It is the phone that buzzes, not the band.", Muted)
        if (!vm.notificationsAllowed) Note("These need notifications, which are off for this app.", Muted)
        NotificationButton(vm)
    }
}

// ---- AI on this phone ----------------------------------------------------------------------

/** Gemini Nano on this phone. [LATER]: the phone offers it and fetches it itself when a note is first written. */
internal enum class Nano { CHECKING, HERE, LATER, NONE }
@Composable
internal fun rememberNano(): Nano { val n by produceState(Nano.CHECKING) { value = when (Coach.nanoReady()) { true -> Nano.HERE; null -> Nano.LATER; false -> Nano.NONE } }; return n }

/** What the phone can run, and who writes the note. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiCard(vm: MainViewModel) {
    val c = LocalContext.current; val phone = remember { Phone.of(c) }; val fits = remember { Model.fitting(phone) }
    val nano = rememberNano()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::takeModel) }
    AiChoice(phone, nano, fits, vm.modelName, LocalAi.failed(c), LocalAi.seconds(c), vm.writer, vm.modelBusy, vm.modelProgress, vm::pickWriter, { open(c, it, vm) }, { pick.launch(arrayOf("*/*")) }, vm::testModel, vm::removeModel)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiChoice(phone: Phone, nano: Nano, fits: List<Model>, name: String?, failed: Boolean, seconds: Int?, writer: LocalAi.Writer, busy: String?, progress: Float?,
    choose: (LocalAi.Writer) -> Unit, page: (Model) -> Unit, file: () -> Unit, test: () -> Unit, remove: () -> Unit) = Section("AI on this phone") {
    val own = nano == Nano.HERE || nano == Nano.LATER; val none = !own && name == null
    val best = when { nano == Nano.HERE -> "Gemini Nano, already built in"; own -> "Gemini Nano, which your phone downloads by itself"; fits.isNotEmpty() -> fits.first().title; else -> "The app's own rules" }
    if (nano == Nano.CHECKING) Note("Checking for a built-in model…", Muted) else Line("Best fit", "", best)
    Note("${(phone.ram / 1000.0).f(1)} GB of memory, ${phone.chip} chip, ${if (phone.wide) "64-bit" else "32-bit"}, Android ${phone.android}", Muted)
    Text("Who writes your daily note", style = body(15, Muted, 500))
    val choices = LocalAi.Writer.entries.filter { when (it) { LocalAi.Writer.NANO -> own; LocalAi.Writer.FILE -> name != null; else -> true } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { PillItems(choices, writer.takeIf { it in choices } ?: LocalAi.Writer.BEST, { it.word }, choose) }
    Note(when {
        writer == LocalAi.Writer.RULES -> "The app writes it by fixed rules, without AI."
        name != null && failed && (writer == LocalAi.Writer.FILE || !own) -> "$name stopped working on this phone, so the app writes the note itself."
        writer == LocalAi.Writer.FILE && name != null -> "$name writes it" + (seconds?.let { ", in about $it seconds" } ?: "") + "."
        nano == Nano.CHECKING && name == null -> "Looking for a model…"
        own -> "Gemini Nano writes it."
        name != null -> "$name writes it" + (seconds?.let { ", in about $it seconds" } ?: "") + "."
        else -> if (fits.isEmpty()) "This phone has too little memory for an AI model, so the app writes it by fixed rules. Everything else works the same." else "No AI model is downloaded yet, so the app writes it by fixed rules. Everything else works the same."
    } + if (writer == LocalAi.Writer.RULES || none) "" else " If an answer doesn't match your numbers, the app uses its own note.")
    if (busy != null) { Syncing(busy, progress); return@Section }
    if (name != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { QuietButton("Test it") { test() }; QuietButton("Change model") { file() }; QuietButton("Remove") { remove() } }
    var all by rememberSaveable { mutableStateOf(false) }
    Column {
        Link(if (all) "Hide the models" else if (name == null) (if (own) "Add another model" else if (fits.isEmpty()) "See the models" else "Get an AI model") else "See all models") { all = !all }
        Unfold(all) {
            Line("Gemini Nano", if (nano == Nano.HERE) "Built in" else if (own) "Available" else "Not here", if (nano == Nano.HERE) null else if (own) "Your phone downloads it when a note is first written" else "Comes with some newer phones only")
            Model.entries.forEach { m -> val no = m.why(phone)
                Line(m.title, if (m.mb >= 1000) "${(m.mb / 1000.0).f(1)} GB" else "${m.mb} MB", if (no != null) "$no, so not for this phone" else if (m == fits.first()) "Fits this phone. ${m.about}" else m.about)
                if (no == null) { Note("File: ${m.file}", Muted); Link("Download ${m.title}") { page(m) } } }
            if (fits.isNotEmpty()) { Note("Your browser downloads the file, because this app has no internet access. Then choose it here. Other .litertlm models may work too.", Muted); if (name == null) MainButton("Choose the file") { file() } }
        }
    }
}
private fun open(c: android.content.Context, m: Model, vm: MainViewModel) { runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(m.url))) }.onFailure { vm.message = "No browser found. The address is ${m.url}" } }

// ---- Updates -------------------------------------------------------------------------------

/** A page in the browser compares this version with the newest release, so this app still needs no internet access. */
internal object Update {
    const val PAGE = "https://github.com/manikantaraavi/BandVitals/releases/latest"
    fun file(abis: List<String>) = when { "arm64-v8a" in abis -> "BandVitals-arm64.apk"; "armeabi-v7a" in abis && "x86_64" !in abis && "x86" !in abis -> "BandVitals-older-32bit.apk"; else -> "BandVitals-universal.apk" }
    /** The browser draws this page over the app, so the app itself needs no internet access. A browser that can't do that opens it the usual way. */
    fun sheet(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url)).putExtras(android.os.Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) }).putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1)
    fun link(version: String?, abis: List<String>) = "https://manikantaraavi.github.io/BandVitals/update.html?v=${version.orEmpty()}&file=${file(abis)}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UpdateCard(vm: MainViewModel) {
    val c = LocalContext.current; val abis = remember { android.os.Build.SUPPORTED_ABIS.toList() }
    val version = remember { runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() }
    fun go(url: String) { runCatching { c.startActivity(Update.sheet(url)) }.onFailure { vm.message = "No browser found. The address is $url" } }
    Section("Update") {
        version?.let { Line("Your version", it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MainButton("Check for updates") { go(Update.link(version, abis)) }; QuietButton("See what's new") { go(Update.PAGE) } }
        Note("Opens a page over the app that tells you if there is a newer version, and downloads it if you want. Your browser loads it, because the app has no internet access. The page gets only the version number and which file suits your phone.", Muted)
    }
}

// ---- What the app may do -------------------------------------------------------------------

/** Every permission the app can ask you for, and why. Internet isn't among them. */
internal enum class Ask(val title: String, val why: String) {
    BAND("Bluetooth", "To read your band. This is the only one the app really needs."), PLACE("Location", "Android 11 and older ask this for Bluetooth. The app never looks up where you are."),
    NOTES("Notifications", "Optional. For your morning and evening note, and the reminders you switch on."), STEPS("Physical activity", "Optional. To count phone steps while the band is off."),
    HEALTH("Health Connect", "Optional. Reads health data other apps saved. It never writes there.");
    /** Null when Android handles it on another screen. */
    fun given(c: android.content.Context): Boolean? { fun ok(p: String) = c.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return when (this) { BAND -> if (android.os.Build.VERSION.SDK_INT >= 31) blePermissions().all(::ok) else true; PLACE -> blePermissions().all(::ok); NOTES -> Coach.allowed(c)
            STEPS -> android.os.Build.VERSION.SDK_INT < 29 || ok(android.Manifest.permission.ACTIVITY_RECOGNITION); HEALTH -> null } }
    companion object { fun here(sdk: Int = android.os.Build.VERSION.SDK_INT) = entries.filter { it != PLACE || sdk < 31 } }
}

@Composable
internal fun PrivacyCard(vm: MainViewModel) {
    val c = LocalContext.current
    Section("Your data and permissions") {
        Note("All your data is on this phone. The app has no internet access, no account and no ads.")
        Ask.here().forEach { a -> Line(a.title, when (a.given(c)) { true -> "Allowed"; false -> "Not allowed"; null -> "" }, a.why) }
        Note("The app also starts its hourly band reading again after the phone restarts. It can wake the phone and buzz, only for a silent alarm that you set.", Muted)
        QuietButton("Change permissions") { runCatching { c.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null))) }.onFailure { vm.message = "Open your phone's settings, then Apps and BandVitals" } }
    }
}
