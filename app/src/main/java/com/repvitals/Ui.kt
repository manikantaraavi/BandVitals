package com.repvitals

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val STEP_GOAL get() = Goals.steps.toDouble()

private class Status(val word: String, val advice: String, val easy: Boolean = false)
/** An average day scores about 60, so the middle must not read like a warning. */
private fun status(v: Int?) = when {
    v == null -> Status("No score yet", "")
    v >= 67 -> Status("Ready", "Your body looks ready for a harder day.")
    v >= 34 -> Status("Normal for you", "Train as planned.")
    else -> Status("Take it easier", "Keep today light if you can.", true)
}
/** Several readings leaning towards strain outrank a good score, so the page never says two things. */
private fun saying(vm: MainViewModel, p: Profile, date: LocalDate, recovery: Int?): Status {
    val days = vm.days
    return if (recovery != null && recovery >= 34 && Insights.shortNight(days[date].orEmpty(), p.sleepNeedH) && !vm.cut(date)) Status("Take it easier", "But you slept very little, so keep the day light.", true)
        else if (recovery != null && Findings.together(days, date) != null) Status("Take it easier", "But several readings lean the wrong way together, so go easy.", true) else status(recovery)
}

private val TABS = listOf("Today", "Sleep", "Activity", "Trends", "Band")

@Composable
fun App(vm: MainViewModel) {
    val light = when (vm.mode) { Mode.PHONE -> !isSystemInDarkTheme(); Mode.LIGHT -> true; Mode.DARK -> false }
    val context = LocalContext.current
    // The clock and gesture bar have to stay readable on either background.
    LaunchedEffect(light, vm.colours) { (context as? MainActivity)?.bars(light, vm.colours) }
    Look(light, vm.colours) { Screens(vm) }
}

@Composable
private fun Screens(vm: MainViewModel) {
    val profile = vm.saved.profile
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) { vm.message?.let { snack.showSnackbar(it); vm.message = null } }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    androidx.activity.compose.BackHandler(profile != null && tab != 0) { tab = 0 }
    if (profile != null && vm.touring) TourPages(vm) { vm.endTour() }
    LaunchedEffect(vm.goTo) { vm.goTo?.let { if (profile != null) tab = it; vm.goTo = null } }
    val wall = rememberGraphicsLayer(); val scene = rememberGraphicsLayer()
    val evening = vm.date == vm.today && DayMood.evening()
    val mood = remember(vm.days, vm.pulse, vm.date, profile, evening, vm.dayLog.data, vm.journal.days) { if (profile == null) Mood.STEADY else Scoring.recovery(vm.days, vm.date, profile.sleepNeedH)?.value.let { DayMood.of(it, it != null && (saying(vm, profile, vm.date, it).easy || Coach.unwell(vm.dayLog, vm.journal, vm.date)), evening) } }
    val (one, two, top) = when (if (profile == null) 0 else tab) { 0 -> DayMood.lights(mood); 1 -> Triple(Tone.NIGHT.c, Tone.HEART.c, Tone.NIGHT.c); 2 -> Triple(Tone.MOVE.c, Tone.HEART.c, Tone.MOVE.c); 3 -> Triple(Tone.HEART.c, Tone.NIGHT.c, Tone.RECOVERY.c); else -> Triple(Tone.NIGHT.c, Tone.RECOVERY.c, Tone.NIGHT.c) }
    CompositionLocalProvider(LocalWall provides wall, LocalScene provides scene) { Scaffold(containerColor = Paper, snackbarHost = { SnackbarHost(snack) { News(it.visuals.message) } }, bottomBar = { if (profile != null) NavBar(tab) { if (it == 4) vm.page = null; tab = it } }) { pad ->
        Box(Modifier.fillMaxSize().seenBy(scene)) {
        Wall(one, two, top, Modifier.seenBy(wall))
        // Each tab keeps its place, and one fades into the next.
        val places = rememberSaveableStateHolder()
        // After "Delete all data" the first page must not remember what you once typed into it.
        LaunchedEffect(profile == null) { if (profile == null) tab = 0 else places.removeState(-1) }
        // A page inside the Band tab counts as a page of its own, so it starts at its top and the menu keeps its place.
        AnimatedContent(if (profile == null) -1 else if (tab == 4) 4 + 10 * ((vm.page?.ordinal ?: -1) + 1) else tab, transitionSpec = { fadeIn(tween(170, 40)) togetherWith fadeOut(tween(70)) }) { at -> val page = if (at < 0) at else at % 10; places.SaveableStateProvider(at) {
            val scroll = rememberScrollState()
            Column(Modifier.padding(top = pad.calculateTopPadding()).imePadding().fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp).padding(top = 12.dp, bottom = pad.calculateBottomPadding() + 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (page < 0 || profile == null) {
                    if (page >= 0) return@Column
                    Title("BandVitals")
                    Note("Recovery, effort, sleep and biological age from your Noise REP. Everything stays on this phone.")
                    ProfileForm(null) { vm.setProfile(it) }
                    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openBackup) }
                    if (vm.closed != null) Section { OpenLocked(vm) } else Link("Restore a backup instead") { open.launch(ANY_FILE) }
                } else when (page) {
                    0 -> Today(vm, profile, scroll) { if (it == 4) vm.page = null; tab = it }
                    1 -> SleepScreen(vm, profile)
                    2 -> ActivityScreen(vm, profile)
                    3 -> TrendsScreen(vm, profile)
                    else -> BandScreen(vm, profile, BandPage.entries.getOrNull(at / 10 - 1))
                }
            }
        } }
        vm.waiting?.let { w -> Question("Restore this backup?", "It was saved ${w.info.made?.let { "on ${it.format(DAY)}" } ?: "earlier"} and holds ${w.info.days} days. It takes the place of what is in the app now." + if (profile != null) " You can undo this afterwards." else "", "Restore", "Cancel", { vm.waiting = null }) { vm.restoreBackup() } }
        // The page fades away under the dock, so no half words show below it.
        if (profile != null) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(pad.calculateBottomPadding()).background(Brush.verticalGradient(0f to Paper.copy(0f), .55f to Paper.copy(.50f), 1f to Paper.copy(.92f))))
        }
    } }
}

/** Five plain words; a drop marks where you are and flows to the next tab, its front edge ahead of its back. */
@Composable
internal fun NavBar(tab: Int, pick: (Int) -> Unit) = LocalDensity.current.let { d -> CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.15f))) {
    var from by remember { mutableIntStateOf(tab) }; val right = tab >= from
    SideEffect { from = tab }
    val quick = spring<Float>(.85f, 700f); val slow = spring<Float>(.9f, 220f)
    var ahead by remember { mutableStateOf(true) }; if (tab != from) ahead = right
    val start by animateFloatAsState(tab.toFloat(), if (ahead) slow else quick); val end by animateFloatAsState(tab + 1f, if (ahead) quick else slow)
    val here = Tone.HEART.c; val drop = Signal.copy(if (skin.light) .14f else .2f)
    Row(Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 8.dp).fillMaxWidth().glass(32.dp, floating = true).padding(horizontal = 6.dp).drawBehind {
        val w = size.width / TABS.size; val gap = 3.dp.toPx(); val wide = ((end - start) - 1).coerceAtLeast(0f)
        if (skin.dots) { drawCircle(here, 3.dp.toPx(), Offset((start + end) / 2 * w, 13.dp.toPx())); return@drawBehind }
        // It thins as it stretches, as a drop would.
        val h = 40.dp.toPx() / (1 + wide * .35f); val l = start * w + gap
        drawRoundRect(drop, Offset(l, (size.height - h) / 2), androidx.compose.ui.geometry.Size((end * w - gap - l).coerceAtLeast(h), h), androidx.compose.ui.geometry.CornerRadius(h / 2))
    }) {
        TABS.forEachIndexed { i, name -> val touch = remember { MutableInteractionSource() }
            Box(Modifier.weight(1f).heightIn(min = 60.dp).ring(touch, CircleShape).selectable(tab == i, touch, null, role = Role.Tab) { pick(i) }, Alignment.Center) { Text(name, style = body(15, if (tab == i) Ink else Muted, if (tab == i) 600 else 500), maxLines = 1) }
        }
    }
}}

// ---- Today -------------------------------------------------------------------------------

/** The one thing that moved the score most, in plain words. */
private fun reason(s: Score): String {
    val p = s.parts.maxByOrNull { abs(it.impact) } ?: return ""
    if (abs(p.impact) < .08) return "Everything is close to your usual."
    val up = p.impact > 0
    return when (p.name) {
        "HRV" -> if (up) "Your HRV is above your usual" else "Your HRV is below your usual"
        "Resting HR" -> if (up) "Your resting heart rate is lower than usual" else "Your resting heart rate is higher than usual"
        "Sleep" -> if (up) "You slept well" else "Your sleep fell short"
        else -> "Your breathing rate is different from usual"
    } + " (${p.detail})."
}

/** The title with a day before and after. Every tab uses it, so they all show the same day. */
@Composable
private fun DayTitle(vm: MainViewModel, name: String?, extra: String? = null) {
    val date = vm.date; val today = vm.today
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Title(name ?: if (date == today) "Today" else date.format(DateTimeFormatter.ofPattern("EEEE")))
            Note((if (name == null) "" else if (date == today) "Today, " else date.format(DateTimeFormatter.ofPattern("EEEE, "))) + date.format(DateTimeFormatter.ofPattern("d MMMM yyyy")), Muted)
            if (extra != null) Note(extra, Muted)
            if (date != today) Link("Back to today") { vm.date = today } }
        IconButton({ vm.date = date.minusDays(1) }, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Day before", tint = Ink) }
        IconButton({ vm.date = date.plusDays(1) }, Modifier.size(48.dp), enabled = date < today) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Day after", tint = if (date < today) Ink else Rule) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Today(vm: MainViewModel, p: Profile, scroll: ScrollState, open: (Int) -> Unit) {
    val today = vm.today
    val date = vm.date
    var editing by rememberSaveable { mutableStateOf(false) }
    val days = vm.days; val day = days[date].orEmpty()
    BackHandler(editing) { editing = false }
    var arranging by rememberSaveable { mutableStateOf(false) }
    // To the top when a form opens or closes, but not each time you come back to this tab.
    var shown by rememberSaveable { mutableIntStateOf(0) }; val form = if (editing) 1 else if (arranging) 2 else 0
    LaunchedEffect(form) { if (shown != form) { shown = form; scroll.scrollTo(0) } }
    BackHandler(arranging) { arranging = false }
    if (arranging) { ArrangeCards { arranging = false }; return }
    if (editing) {
        ManualForm(date, vm.saved.manual[date].orEmpty(), day, { editing = false }) { vm.setManual(date, it + vm.saved.manual[date].orEmpty().filterKeys { m -> m == Metric.NAP }); editing = false }
        return
    }
    val scores = remember(days, date, p) { (30L downTo 0L).map { date.minusDays(it) }.associateWith { Scoring.recovery(days, it, p.sleepNeedH) } }
    val recovery = scores[date]
    val st = saying(vm, p, date, recovery?.value)
    val evening = date == today && DayMood.evening(); val unwell = Coach.unwell(vm.dayLog, vm.journal, date); val mood = DayMood.of(recovery?.value, st.easy || unwell, false)
    val sleep = Scoring.sleep(days, date, p.sleepNeedH); val effort = Scoring.effort(day)
    val target = Insights.effortTarget(days, p, date, recovery?.value)

    DayTitle(vm, null, if (date == today && vm.battery == null) vm.lastRead?.let { "Band read ${ago(it)}" + if (vm.bluetoothOn) "" else ". Bluetooth is off" } else null)
    vm.battery?.takeIf { date == today && it.percent <= 20 && it.charge != 1 && it.charge != 3 }?.let { Panel { Text("Charge your band", style = body(17, Bad, 600)); Note("Its battery is at ${it.percent}%, so it may not last the night.") } }
    if (vm.repStep != null) Syncing(vm.repStep!!, vm.repProgress) else if (vm.syncing) Busy()
    RingingCard(); UpdateNews(vm); if (date == today) BandTop(vm, DayMood.lights(if (evening) Mood.EVENING else mood).third) { open(4) }; if (date == today) { TourCard(vm); BackupReminder(vm) }
    if (days.isEmpty() && !vm.syncing) Panel("No readings yet") {
        Note("Read your Noise REP directly, or type in the numbers you see in NoiseFit.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { MainButton("Connect") { open(4) }; QuietButton("Enter by hand") { editing = true } }
    }

    @Composable fun score() = Panel(if (skin.dots) "Recovery" else null) {
        if (skin.dots) {
            val before = scores.filterKeys { it < date }.values.mapNotNull { it?.value }
            DotDial(recovery?.value, before, null, "Recovery ${recovery?.value ?: "not available"} out of 100, with your last ${before.size} scores marked", Modifier.align(Alignment.CenterHorizontally)) { Inside(recovery?.value?.toString() ?: "–", 88, "of 100", if (recovery != null && recovery.value < 34) Bad else Ink) }
            Text(st.word, style = display(26, if (recovery != null && recovery.value < 34) Bad else Ink, 500))
        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.Bottom) {
            if (recovery != null) LiquidScore(recovery.value, 116, "Recovery ${recovery.value}")
            Column(Modifier.padding(bottom = if (recovery != null) 18.dp else 0.dp)) { Text("Recovery", style = body(16, Muted, 500)); Text(st.word, style = display(26, if (recovery != null && recovery.value < 34) Bad else Ink, 500, dots = false)) }
        }
        val missing = Scoring.baselineMissing(days, date)
        Text(when {
            recovery != null -> reason(recovery) + " " + st.advice
            missing > 0 -> "Learning your baseline: $missing more day${if (missing == 1) "" else "s"} needed"
            (day[Metric.RHR] ?: 0.0) <= 0 && (day[Metric.HRV] ?: 0.0) <= 0 -> "No resting heart rate for this night. Was the band on?"
            else -> "Not enough earlier nights to compare with yet"
        }, style = body(18, Soft))
        val past = scores.filterKeys { it < date }.values.mapNotNull { it?.value }
        if (recovery != null || past.isNotEmpty()) {
            if (!skin.dots) Scale(recovery?.value, Tone.RECOVERY, past, spoken = "Recovery scale, 0 to 100, with your last ${past.size} scores marked")
            Note((if (past.isNotEmpty()) "${if (skin.dots) "The small dots outside" else "Thin marks"} are your last ${past.size} days." else "") + (recovery?.note?.let { " " + it.replaceFirstChar(Char::uppercase) + "." } ?: ""), Muted)
        }
        if (recovery != null) {
            var why by remember(date) { mutableStateOf(false) }
            Column {
                Link(if (why) "Hide what counted" else "See what counted") { why = !why }
                Unfold(why) { Scoring.points(recovery).forEach { (it, n) -> Line(it.name, (if (it.score >= 67) "Helping" else if (it.score >= 40) "Usual" else "Holding back") + if (n > 0) ", +$n" else if (n < 0) ", −${-n}" else "", it.detail) }; Note("A usual day scores 60. The numbers are the points each reading added or took away.", Muted) }
            }
        }
    }
    @Composable fun figures() = if (skin.dots) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { DayFigures(vm, p, date, day, sleep, effort, target, open); PhoneStepsButton(vm, true) } else Panel { DayFigures(vm, p, date, day, sleep, effort, target, open); PhoneStepsButton(vm) }
    // In the evening the page turns to what is left; the score of the morning moves down.
    if (evening && days.isNotEmpty()) {
        val context = LocalContext.current; val bed = remember(days, p, date) { Insights.tonight(days, p.sleepNeedH, date).bed }
        val remind = bed?.minus(.75)?.takeIf { Nudge.on(context, Nudge.Kind.WIND) && Coach.allowed(context) && !Insights.tooLate(it, DayMood.now()) }
        key("evening") { EveningCard(bed, remind, day[Metric.STEPS], STEP_GOAL) }; key("figures") { figures() }; key("score") { score() }
    } else { key("score") { score() }; key("figures") { figures() }
        if (recovery != null && !vm.cut(date)) DayMood.headline(mood, day[Metric.SLEEP]?.plus(day[Metric.NAP] ?: 0.0), p.sleepNeedH, unwell)?.let { HeadlineCard(it) } }
    if (date == today && vm.repLive) Panel(edge = Modifier.beat(vm.trace.lastOrNull()?.takeIf { vm.repPulse != PulseCheck.State.STUCK })) { Column(Modifier.press(bleed = 10) { open(2) }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val stuck = vm.repPulse == PulseCheck.State.STUCK
        Line(if (stuck) "Last heart rate" else "Heart rate now", vm.repBpm?.let { "$it bpm" } ?: "–", vm.pulseWords)
        if (!stuck) LiveTrace(vm.trace, 72)
    } }

    val bins = vm.pulse[date]; val eve = vm.pulse[date.minusDays(1)]
    val effects = remember(days, vm.journal.days, p) { Journal.effects(vm.journal.days) { Scoring.sleep(days, it, p.sleepNeedH)?.value } }
    val story = remember(days, p, today, effects) { Story.of(days, p, today, effects) }
    @Composable fun show(card: Card) { when (card) {
        Card.FEEL -> if (date == today && days.isNotEmpty() && java.time.LocalTime.now().hour >= 4) FeelCard(vm, date, recovery?.value) { Scoring.recovery(days, it, p.sleepNeedH)?.value }
        Card.TONIGHT -> if (date == today && days.isNotEmpty()) TonightCard(days, p, date)
        Card.ALARM -> if (date == today) AlarmPanel(short = true, usual = remember(days, p, date) { Insights.tonight(days, p.sleepNeedH, date).wake }) { vm.message = it }
        Card.NOTE -> if (date == today && days.isNotEmpty()) NoteCard(vm)
        Card.STORY -> if (date == today && story != null) StoryCard(story)
        Card.JOURNAL -> JournalCard(vm, date, effects)
        Card.WATER -> WaterCard(vm, date)
        Card.WEEK -> {
            if ((0L..6L).any { scores[date.minusDays(it)] != null }) Panel("Recovery this week") { WeekFaders((6L downTo 0L).map { date.minusDays(it) }.map { it to scores[it]?.value }, date, Tone.RECOVERY) { vm.date = it } }
        }
        Card.HEART -> {
            if (bins != null || eve != null) Panel {
                val now = java.time.LocalTime.now()
                Text(if (date == today) "Your heart rate since last evening" else "Your heart rate that day", Modifier.semantics { heading() }, style = display(20, weight = 500))
                DayStrap(date, eve, bins, day[Metric.BED], day[Metric.WAKE], p.maxHr(date), if (date == today) now.hour + now.minute / 60.0 else null)
                bins?.let { b -> Findings.gaps(b, date < today && vm.pulse.keys.any { it > date }).sortedByDescending { it.last - it.first }.take(2).sortedBy { it.first }.takeIf { it.isNotEmpty() }?.let { g ->
                    Note("No pulse recorded " + g.joinToString(" or ") { "${clock(it.first / 12.0)} to ${clock(it.last / 12.0)}" } + ".", Muted) } }
            }
        }
        Card.SHAPE -> {
            val corners = remember(days, date, p) { shape(days, p, date) }
            if (corners.size >= 3) Panel("Your day's shape") { Radar(corners, Tone.RECOVERY); Note(if (corners.all { it.third != null }) "Filled: this day. Dashed: your average over the 7 days before." else "Each corner is a score out of 100.", Muted) }
        }
        Card.AGE -> {
            Panel {
                val age = remember(days, p, date) { Scoring.bioAge(days, p, date) }
                Level("Biological age", age?.let { ageWords(it) } ?: if (p.age(date) < 18) "Only from age 18" else "Needs more days of readings", age?.biological?.f(0), { open(3) })
            }
        }
        Card.BODY -> {
            val vitals = listOf(Metric.HRV, Metric.RHR, Metric.RESP, Metric.SPO2, Metric.SKIN_TEMP).filter { it in day }
            if (vitals.isNotEmpty()) Panel("Your body last night") {
                var opened by rememberSaveable(date) { mutableStateOf<Metric?>(null) }
                val known = vitals.mapNotNull { m -> Insights.usual(days, m, date)?.let { u -> m to (day.getValue(m).let { v -> Insights.side(m, v, u).let { if (it < 0) "below" else if (it > 0) "above" else null } }) } }
                if (known.size >= 2) { val odd = known.filter { it.second != null }
                    Text(if (odd.isEmpty()) "All ${known.size} in your usual range" else "${known.size - odd.size} of ${known.size} in your usual range. " + odd.joinToString(", ") { (m, w) -> "${m.label.substringBefore(" (")} is $w" } + ".", style = body(17, Ink, 600)) }
                vitals.forEach { m ->
                    val u = Insights.usual(days, m, date); val v = day.getValue(m)
                    val part = recovery?.parts?.firstOrNull { it.name == when (m) { Metric.HRV -> "HRV"; Metric.RHR -> "Resting HR"; Metric.RESP -> "Breathing"; else -> "" } }
                    Reading(days, m, v, date, u, when {
                        u == null -> "Learning your usual"
                        Insights.side(m, v, u) > 0 -> "Above your usual"
                        Insights.side(m, v, u) < 0 -> "Below your usual"
                        else -> "In your usual range"
                    } + when { part == null -> ""; part.score >= 67 -> ", helping recovery"; part.score < 40 -> ", holding recovery back"; else -> "" }, opened == m) { opened = if (opened == m) null else m }
                }
                if (vitals.any { Insights.usual(days, it, date) != null }) Note((if (skin.dots) "The lit stretch" else "The coloured stretch") + " is your usual range. Tap a reading to see its last 30 days.", Muted)
            }
        }
        Card.ASK -> {
            val asks = remember(days, date, p, bins) { Findings.questions(days, p, date, bins) }
            if (asks.isNotEmpty()) Section("Ask your data") {
                var asked by remember(date) { mutableStateOf<String?>(null) }
                Pills(asks.map { it.first }, asked, { it }) { asked = if (asked == it) null else it }
                var last by remember(date) { mutableStateOf<String?>(null) }
                LaunchedEffect(asked) { if (asked != null) last = asked }
                // The old answer stays while it folds away.
                Unfold(asked != null) { asks.firstOrNull { it.first == (asked ?: last) }?.let { (q, answer) -> Column(Modifier.fillMaxWidth().animateContentSize(tween(OPEN_MS)), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(answer, style = body(18, Ink))
                    // The answer's own evidence, drawn under it.
                    when (q) {
                        "Why this recovery?" -> recovery?.parts?.forEach { Line(it.name, if (it.score >= 67) "Helping" else if (it.score >= 40) "Usual" else "Holding back", it.detail) }
                        "Why this sleep score?" -> sleep?.parts?.forEach { Line(it.name, "${it.impact.f(0)} of ${it.of}", it.detail) }
                        "Is my heart rate usual?" -> MonthTrend(days, Metric.RHR, date, Insights.usual(days, Metric.RHR, date))
                        "How much do I walk?" -> StepsChart(days, vm.saved::fromPhone, date, STEP_GOAL)
                        "When did my heart beat fastest?" -> if (bins != null) PulseChart(bins)
                        "My best night this month?", "Do I sleep more at weekends?" -> SleepSchedule(days, date)
                    }
                } } }
            }
        }
    } }
    Cards.order.filter { it !in Cards.folded }.forEach { key(it) { show(it) } }
    var more by rememberSaveable { mutableStateOf(false) }
    val rest = Cards.order.filter { it in Cards.folded }
    if (rest.isNotEmpty()) QuietButton(if (more) "Show less" else "Show ${rest.size} more") { more = !more }
    if (more) rest.forEach { key(it) { show(it) } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        QuietButton("Add or edit readings") { editing = true }
        QuietButton("Arrange this page") { arranging = true }
    }
}

/** When to sleep tonight and how long, with the sum behind it. */
@Composable
private fun TonightCard(days: Days, p: Profile, date: LocalDate) {
    val t = remember(days, p, date) { Insights.tonight(days, p.sleepNeedH, date) }
    // Another wake-up time, picked by dragging, moves the bedtime with it.
    var picked by rememberSaveable(date) { mutableStateOf<Double?>(null) }
    val wake = picked ?: t.wake; val bed = if (t.bed != null && t.wake != null && wake != null) Math.round((t.bed + wake - t.wake) * 12) / 12.0 else t.bed; val late = bed?.let { Insights.tooLate(it) } == true
    Panel("Tonight") {
        // The layout never depends on the time shown, so the bar stays under the finger while it slides.
        val parts: @Composable (Modifier) -> Unit = { m ->
            if (bed != null) Column(m) { Text("Be asleep by", style = body(15, Muted, 500)); Text(colon(if (late) "Now" else clock(bed)), style = display(if (skin.dots) 28 else 34), maxLines = 1) }
            Column(m) { Text("Sleep you need", style = body(15, Muted, 500)); Text(colon(hm(t.need)), style = display(if (skin.dots) 28 else 34), maxLines = 1) }
        }
        if (LocalDensity.current.fontScale > 1.15f) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { parts(Modifier) } else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) { parts(Modifier.weight(1f)) }
        if (bed != null && wake != null) {
            SleepWindow(days, date, bed, wake) { picked = it }
            Note(if (late) "Your bedtime has passed, so sleep as soon as you can." else "Start winding down around ${clock(Math.round((bed - .75) * 12) / 12.0)}, to wake at ${if (picked == null) "your usual " else ""}${clock(wake)}.")
            if (picked != null) Link("Back to my usual wake time") { picked = null } else Note("Slide the bar to try another wake-up time.", Muted)
        } else Note("A bedtime appears after 5 nights with a wake-up time.")
        var why by rememberSaveable { mutableStateOf(false) }
        Column {
            Link(if (why) "Hide the sum" else "Why ${hm(t.need)}?") { why = !why }
            Unfold(why) {
                Line("Your usual need", hm(t.base), "Set in your profile")
                Line("Catching up", if (t.debt > 0) "+" + hm(t.debt) else "Nothing", t.behind?.let { if (it.hours < .25) "You aren't behind" else "${hm(it.hours)} behind over ${it.nights} nights" } ?: "Needs 5 nights in the last 7")
                Line("Today's effort", if (t.effort > 0) "+" + hm(t.effort) else "Nothing", if (t.effort > 0) "Harder than your usual day" else "Adds up to 30 min after a hard day")
                Line("Today's nap", if (t.nap > 0) "\u2212" + hm(t.nap) else "Nothing", "Takes off up to an hour")
                Note("A simple estimate. It never goes under 7 hours, unless your own need is lower.", Muted)
            }
        }
    }
}

/** A reading you can tap. Its row stays still and its last 30 days open underneath. Escape closes it and returns to the row. */
@Composable
internal fun Reading(days: Days, m: Metric, v: Double, date: LocalDate, usual: ClosedFloatingPointRange<Double>?, status: String, open: Boolean, toggle: () -> Unit) {
    val touch = remember { MutableInteractionSource() }; val row = remember { FocusRequester() }; val view = remember { BringIntoViewRequester() }
    LaunchedEffect(open) { if (open) { kotlinx.coroutines.delay(OPEN_MS + 20L); view.bringIntoView() } }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(view).onPreviewKeyEvent { k ->
        if (!open || k.key != Key.Escape) false else { if (k.type == KeyEventType.KeyDown) { toggle(); row.requestFocus() }; true }
    }) {
        Fader(m, v, usual, status, Modifier.focusRequester(row).press(bleed = 10, label = if (open) "Hide the last 30 days" else "Show the last 30 days", touch = touch, click = toggle)
            .semantics { if (open) collapse { toggle(); true } else expand { toggle(); true } }.padding(vertical = 4.dp), open)
        Unfold(open) { MonthTrend(days, m, date, usual) }
    }
}

/** One reading's last 30 days, opened in place. */
@Composable
private fun MonthTrend(days: Days, m: Metric, to: LocalDate, usual: ClosedFloatingPointRange<Double>?) {
    val from = to.minusDays(29)
    val pts = remember(days, m, to) { (29L downTo 0L).mapNotNull { n -> to.minusDays(n).let { d -> days[d]?.get(m)?.let { d to it } } } }
    if (pts.size >= 2) TrendChart(m.short, m.tone, pts, from, to, usual, m::show, inPlace = true)
    else Note("Not enough days for a graph yet.", Muted)
}

private fun ago(t: Long): String { val m = (System.currentTimeMillis() - t) / 60_000
    return when { m < 2 -> "just now"; m < 60 -> "$m minutes ago"; m < 120 -> "an hour ago"; m < 1440 -> "${m / 60} hours ago"; m < 2880 -> "yesterday"; else -> "${m / 1440} days ago" } }

/** A name and what it means on the left, its figure on the right. Opens the full page. */
@Composable
private fun Level(name: String, line: String, figure: String?, click: (() -> Unit)?) =
    Row(Modifier.fillMaxWidth().then(if (click != null) Modifier.press(bleed = 10, click = click) else Modifier).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(name, style = display(21, weight = 500)); Text(line, style = body(15, Muted)) }
        Text(figure ?: "–", style = display(38))
    }

/** The corners of the day: scores out of 100, each with its average over the week before. */
private fun shape(days: Days, p: Profile, date: LocalDate): List<Triple<String, Float, Float?>> {
    fun all(d: LocalDate): Map<String, Float> { val x = days[d].orEmpty(); return buildMap {
        Scoring.recovery(days, d, p.sleepNeedH)?.let { put("Recovery", it.value.toFloat()) }
        Scoring.sleep(days, d, p.sleepNeedH)?.let { put("Sleep", it.value.toFloat()) }
        Scoring.sleep(days, d, p.sleepNeedH)?.parts?.firstOrNull { it.of == 30 }?.let { put("Bedtime", it.score.toFloat()) }
        x[Metric.STEPS]?.let { put("Steps", (it / STEP_GOAL * 100).toFloat().coerceAtMost(100f)) }
        Scoring.effort(x)?.let { put("Effort", it.value.toFloat()) }
    } }
    val week = (1L..7L).map { all(date.minusDays(it)) }
    return all(date).map { (k, v) -> Triple(k, v, week.mapNotNull { it[k] }.takeIf { it.size >= 3 }?.average()?.toFloat()) }
}

/** Minutes today below zone 1 and in zones 1 to 5, from every reading of the band's pulse, asleep time left out. */
private fun zones(beats: RepProtocol.Series, day: Map<Metric, Double>, rest: Double, p: Profile, date: LocalDate): List<Int> {
    val top = p.maxHr(date); val out = IntArray(6)
    val l = RepProtocol.slots(beats).filter { it.second in 25..240 }; val every = l.zipWithNext { a, b -> java.time.Duration.between(a.first, b.first).seconds }.minOrNull() ?: return out.toList()
    l.forEach { (t, v) -> if (t.hour + t.minute / 60.0 >= (day[Metric.WAKE] ?: 0.0)) out[zoneOf(v.toDouble(), rest, top)] += every.toInt() }
    return out.map { Math.round(it / 60.0).toInt() }
}

/** Sleep, effort and steps side by side, or as a list when the phone's text is large. */
@Composable
private fun DayFigures(vm: MainViewModel, p: Profile, date: LocalDate, day: Map<Metric, Double>, sleep: Score?, effort: Score?, target: Insights.Target?, open: (Int) -> Unit) {
    val now = date == LocalDate.now(); val total = day[Metric.STEPS]
    val slept = day[Metric.SLEEP]?.let { val n = day[Metric.NAP] ?: 0.0; hm(it + n) + " of " + hm(p.sleepNeedH) + if (n > 0) ", with a ${hm(n)} nap" else "" } ?: "No data"
    val worked = when { effort == null -> "No data"; Metric.TRIMP !in day -> "From steps"; effort.value >= 67 -> "Hard"; effort.value >= 34 -> "Moderate"; else -> "Light" } + if (now && target != null) (if (target.low <= 0) ", keep it under ${target.high}" else ", target ${target.low} to ${target.high}") else ""
    val walked = stepsLine(vm, date, total)
    fun go(i: Int): (() -> Unit)? = if (now) ({ open(i) }) else null
    // Three beside each other need room: large letters or a narrow phone get a list.
    if (LocalDensity.current.fontScale * 400 / androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp > 1.25f) Column(if (skin.dots) Modifier.fillMaxWidth().glass(28.dp).padding(20.dp) else Modifier) {
        Level("Sleep", slept, sleep?.value?.toString(), go(1)); Level("Effort", worked, effort?.value?.toString(), go(2)); Level("Steps", walked, total?.let(::steps), go(2))
    } else if (skin.dots) {
        val week = (6L downTo 0L).map { date.minusDays(it) }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
                DialTile("Sleep", sleep?.value, slept, Modifier.weight(1f), go(1)); DialTile("Effort", effort?.value, worked, Modifier.weight(1f), go(2)) }
            WeekTile("Steps", total?.let(::steps), walked, week.map { it to vm.days[it]?.get(Metric.STEPS) }, STEP_GOAL, go(2))
        }
    } else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
        val week = (6L downTo 0L).map { date.minusDays(it) }
        val slepts = remember(vm.days, p, date) { week.map { Scoring.sleep(vm.days, it, p.sleepNeedH)?.value?.toDouble() } }; val efforts = remember(vm.days, date) { week.map { Scoring.effort(vm.days[it].orEmpty())?.value?.toDouble() } }
        Gauge("Sleep", sleep?.value?.toString(), slept, sleep?.value?.div(100f), Tone.NIGHT, Modifier.weight(1f), slepts, false, go(1))
        Gauge("Effort", effort?.value?.toString(), worked, effort?.value?.div(100f), Tone.MOVE, Modifier.weight(1f), efforts, now, go(2))
        Gauge("Steps", total?.let(::steps), walked, total?.let { (it / STEP_GOAL).toFloat() }, Tone.RECOVERY, Modifier.weight(1f), week.map { vm.days[it]?.get(Metric.STEPS) }, now, go(2))
    }
}

private fun ageWords(r: BioAge) = (r.biological - r.actual).let { if (abs(it) < .5) "About your actual age" else "About ${abs(it).f(1)} years ${if (it < 0) "younger" else "older"}" }

private fun stepsLine(vm: MainViewModel, date: LocalDate, total: Double?): String {
    val phone = vm.saved.fromPhone(date)
    return when {
        total == null -> "No steps recorded yet"
        phone >= 1 && total - phone < 1 -> "Counted by your phone"
        phone >= 1 -> "${steps(total - phone)} band, ${steps(phone)} added by your phone"
        total >= STEP_GOAL -> "Past the ${steps(STEP_GOAL)} mark"
        else -> "${steps(STEP_GOAL - total)} to reach ${steps(STEP_GOAL)}"
    }
}

@Composable
private fun NoteCard(vm: MainViewModel) {
    // Wait for syncing to settle, so the model writes once about complete readings.
    LaunchedEffect(vm.days, vm.syncing, vm.repStep, vm.dayLog.data.feel, vm.journal.days, Goals.steps) { if (!vm.syncing && vm.repStep == null) vm.refreshNote() }
    val (text, ai) = vm.note ?: return
    Section(Coach.slot().title, if (ai) "Written by AI on this phone" else null) {
        Text(text, style = body(18, Ink))
        vm.noteBusy?.let { Note(it, Muted) }
        NotificationButton(vm)
    }
}

@Composable
internal fun NotificationButton(vm: MainViewModel) {
    var allowed by remember { mutableStateOf(vm.notificationsAllowed) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> allowed = ok; if (ok) vm.notificationsGranted() else vm.message = "Notifications are off. You can allow them for BandVitals in your phone's settings." }
    LaunchedEffect(allowed) { if (allowed) vm.notificationsGranted() }
    if (!allowed && Build.VERSION.SDK_INT >= 33) QuietButton("Notify me morning and evening") { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
}

@Composable
private fun PhoneStepsButton(vm: MainViewModel, card: Boolean = false) {
    var allowed by remember { mutableStateOf(vm.phoneStepsAllowed) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> allowed = ok; if (ok) vm.phoneStepsGranted() else vm.message = "Without this, steps are missed when the band is off" }
    if (!allowed && Build.VERSION.SDK_INT >= 29) Column((if (card) Modifier.fillMaxWidth().glass(28.dp).padding(20.dp) else Modifier), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Note("Let the phone fill in steps for times you forget the band.")
        QuietButton("Allow phone steps") { ask.launch(Manifest.permission.ACTIVITY_RECOGNITION) }
    }
}

@Composable
private fun ManualForm(date: LocalDate, manual: Map<Metric, Double>, current: Map<Metric, Double>, close: () -> Unit, save: (Map<Metric, Double>) -> Unit) {
    val fields = Metric.entries.filter { it.manual }
    val text = rememberSaveable(saver = androidx.compose.runtime.saveable.mapSaver({ t -> t.toMap().mapKeys { it.key.name } }, { o -> mutableStateMapOf<Metric, String>().apply { o.forEach { (k, v) -> put(Metric.valueOf(k), v as String) } } })) { mutableStateMapOf<Metric, String>().apply { manual.forEach { (m, v) -> put(m, v.f(m.decimals)) } } }
    fun bad(m: Metric) = text[m].orEmpty().let { t -> t.isNotBlank() && typed(t, m)?.let { it in m.min..m.max } != true }
    Title("Readings for ${date.format(DAY)}")
    Note("Blank fields use the band's data.")
    fields.forEach { m ->
        Entry(m.label + if (m.unit.isEmpty()) "" else " (${m.unit})", text[m].orEmpty(), if (bad(m)) "Enter ${m.min.f(0)} to ${m.max.f(0)}" else null, current[m]?.f(m.decimals)) { text[m] = it }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MainButton("Save", enabled = fields.none { bad(it) }) { save(fields.mapNotNull { m -> (if (text[m] != null && text[m] == manual[m]?.f(m.decimals)) manual[m] else text[m]?.let { typed(it, m) })?.let { m to it } }.toMap()) }
        QuietButton("Cancel", click = close)
    }
}

// ---- Biological age ----------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BodyAgeCard(vm: MainViewModel, p: Profile, date: LocalDate) {
    val r = remember(vm.days, p, date) { Scoring.bioAge(vm.days, p, date) }
    Panel("Biological age", "Estimate") {
        if (r == null) {
            if (p.age(date) < 18) Note("This estimate uses adult research, so it only works from age 18.")
            else {
                val have = Scoring.ageFactors(vm.days, p, date).map { it.name }
                Note("Needs any ${Scoring.MIN_AGE_FACTORS} of these, with ${Scoring.MIN_AGE_DAYS} days of readings each in the last 30. One VO₂ max reading from the last 90 days is enough.")
                listOf("VO₂ max", "Resting heart rate", "Steps", "Sleep").forEach { Line(it, if (it in have) "Ready" else "Waiting") }
            }
            return@Panel
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(r.biological.f(0), style = display(84))
            Column { Text(ageWords(r), style = body(17, Ink, 600)); Note("Your actual age is ${r.actual.f(1)}", Muted) }
        }
        r.factors.filter { it.years > .15 }.maxByOrNull { it.years }?.let { Note("Biggest thing to improve: ${it.name.lowercase()} (${it.detail})") }
        Scoring.ageMissing(r).takeIf { it.isNotEmpty() }?.let { l -> Note("Left out, so counted as neutral: ${l.joinToString(", ") { if (it == l[0]) it else it.lowercase() }}." + if ("VO₂ max" in l) " The band doesn't measure VO₂ max. You can type one in." else "", Muted) }
        val most = r.factors.maxOf { abs(it.years) }
        r.factors.sortedByDescending { abs(it.years) }.forEach { f ->
            val t = f.years.f(1)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { Line(f.name, if (t == "0.0" || t == "-0.0") "neutral" else "${if (f.years > 0) "+" else "−"}${abs(f.years).f(1)} yr", f.detail); YearsBar(f.years, most) }
        }
        Insights.ageDirection(vm.days, p, date)?.let { Line("Compared with 14 days ago", if (abs(it) < .5) "about the same" else "${abs(it).f(1)} yr ${if (it < 0) "younger" else "older"}") }
        Note((if (skin.dots) "To the left means younger." else "Green, to the left, means younger.") + " This is a wellness estimate built from published links between these habits and long-term health. It isn't a medical test, it isn't the same as WHOOP Age, and it leaves out smoking, blood pressure, blood tests and family history.", Muted)
    }
}

// ---- Sleep -------------------------------------------------------------------------------

@Composable
private fun SleepScreen(vm: MainViewModel, p: Profile) {
    val today = vm.date; val date = today; val days = vm.days; val now = vm.today
    DayTitle(vm, "Sleep")
    val nap = days[date]?.get(Metric.NAP)
    if (days[date]?.containsKey(Metric.SLEEP) != true) {
        Panel { Note(if (date == now) "No sleep read for last night yet. Read the band, or step back a day." else "No sleep was recorded for this night.") }
        NapCard(vm, date, nap)
        if (date == now) AlarmPanel(usual = null) { vm.message = it }
        return
    }
    val day = days.getValue(date); val score = Scoring.sleep(days, date, p.sleepNeedH)
    val slept = day.getValue(Metric.SLEEP)
    Panel {
        val night = if (date == now) "Last night" else "Night before ${date.format(DAY)}"
        Text(if (nap != null) "Total sleep, with your nap" else night, style = body(16, Muted, 500))
        val nights = (1L..30L).mapNotNull { Scoring.sleep(days, date.minusDays(it), p.sleepNeedH)?.value }
        if (skin.dots) DotDial(score?.value, nights, null, "Slept ${hm(slept + (nap ?: 0.0))}. Sleep score ${score?.value ?: "not available"} out of 100, with your last 30 nights marked", Modifier.align(Alignment.CenterHorizontally)) { Inside(hm(slept + (nap ?: 0.0)), 58, score?.value?.let { "score $it" } ?: "no score") } else Figure(hm(slept + (nap ?: 0.0)), 64)
        if (nap != null) { Line(night, hm(slept)); Line("Nap", hm(nap)) }
        Note((if (Metric.BED in day && Metric.WAKE in day) "${clock(day.getValue(Metric.BED))} to ${clock(day.getValue(Metric.WAKE))}. " else "") + "Your need is ${hm(p.sleepNeedH)}.")
        vm.extras.nights[date]?.parts?.takeIf { it.size > 1 && Metric.SLEEP !in vm.saved.manual[date].orEmpty() }?.let { l -> fun at(t: java.time.LocalDateTime) = clock(t.hour + t.minute / 60.0)
            Line("Slept in ${l.size} parts", hm(l.zipWithNext { a, b -> java.time.Duration.between(a.second, b.first).toMinutes() }.sum() / 60.0) + " up", l.joinToString(", ") { "${at(it.first)} to ${at(it.second)}" }) }
        if (!skin.dots) Scale(score?.value, Tone.NIGHT, nights, spoken = "Sleep score ${score?.value ?: "not available"} out of 100, with your last 30 nights marked")
        Line("Sleep score", score?.value?.toString() ?: "–", if (vm.saved.sleepIsEstimate(date)) "Estimated from your overnight breathing: the band's full sleep record wasn't available" else null)
        score?.parts?.forEach { Line(it.name, "${it.impact.f(0)} of ${it.of}", it.detail) }
        score?.note?.let { Note("${it.replaceFirstChar(Char::uppercase)} for this night, so the score is less exact.", Muted) }
        if (vm.cut(date))
            Note("The band had no pulse right after this. If you took it off or it came loose, you may have slept longer than shown.")
    }
    val stages = buildList {
        val deep = day[Metric.DEEP]; val rem = day[Metric.REM]
        if (deep != null) add(Triple("Deep", deep, Color(skin.stages[0]))); if (rem != null) add(Triple("REM", rem, Color(skin.stages[1])))
        if (deep != null && rem != null && slept - deep - rem > 0) add(Triple("Light", slept - deep - rem, Color(skin.stages[2])))
        day[Metric.AWAKE]?.let { add(Triple("Awake", it, if (skin.dots) Tone.HEART.c else Muted)) }
    }
    NapCard(vm, date, nap)
    if (stages.size > 1) Panel("Sleep stages") { StageBar(stages); stages.forEach { (n, v, c) -> Line(n, hm(v), if (n == "Awake") null else "${(100 * v / slept).f(0)}% of your sleep", c) }; Note("The band estimates these. Wrist trackers often miss short times awake.", Muted) }
    else day[Metric.AWAKE]?.let { Section("In bed") { Line(Metric.AWAKE.label, hm(it)) } }
    if (days.count { (d, v) -> d > date.minusDays(14) && d <= date && Metric.DEEP in v && Metric.REM in v && Metric.SLEEP in v } >= 2) Panel("What your nights were made of") { StageNights(days, date, p.sleepNeedH); Note("Dashed line: your need of ${hm(p.sleepNeedH)}. Tap a night to read it.", Muted) }
    val from = day[Metric.BED]; val to = day[Metric.WAKE]
    if (from != null && to != null && to > from) { val a = (from * 12).toInt(); val v = (a until (to * 12).toInt()).map { i -> if (i < 0) vm.pulse[date.minusDays(1)]?.getOrNull(288 + i) else vm.pulse[date]?.getOrNull(i) }
        if (v.count { it != null } >= 24) Panel("Your pulse through the night") { NightPulse(a / 12.0, v)
            Insights.usual(days, Metric.RHR, date)?.let { u -> day[Metric.RHR]?.let { Line("Resting heart rate", Metric.RHR.show(it), "Usual ${Metric.RHR.show(u.start)} to ${Metric.RHR.show(u.endInclusive)}") } }
            Note("Five minutes at a time. A pulse that settles early often follows a calm evening. A late meal, alcohol or a hard workout can keep it up.", Muted) } }
    vm.extras.nights[date]?.let { n ->
        if (n.stages.size > 1) Panel("Your night, step by step") {
            NightSteps(n.stages)
            Line("Woke up", if (n.awake.isEmpty()) "Not once" else if (n.awake.size == 1) "1 time" else "${n.awake.size} times", if (n.awake.isEmpty()) "No time awake of a minute or more" else "${hm(n.awake.sumOf { it.minutes } / 60)} awake between falling asleep and getting up. ${n.awake.count { it.minutes >= 5 }} lasted 5 minutes or more")
            var every by rememberSaveable(date) { mutableStateOf(false) }; val list = if (every) n.awake else n.awake.sortedByDescending { it.minutes }.take(3).sortedBy { it.start }
            list.forEach { Line(clock(it.start.hour + it.start.minute / 60.0), "${maxOf(1, Math.round(it.minutes).toInt())} min") }
            if (n.awake.size > 3) Link(if (every) "Show the longest 3" else "Show all ${n.awake.size}") { every = !every }
        }
        if (n.latency != null || n.inBed != null) Section("Falling asleep") {
            n.latency?.let { Line("Time to fall asleep", "${it.f(0)} min") }
            n.inBed?.let { Line("Time in bed", hm(it / 60), "${(100 * slept / (it / 60)).coerceAtMost(100.0).f(0)}% of it asleep") }
        }
    }
    if (today == now) { TonightCard(days, p, today); AlarmPanel(usual = remember(days, p, today) { Insights.tonight(days, p.sleepNeedH, today).wake }) { vm.message = it } }
    val debt = Insights.sleepDebt(days, p.sleepNeedH, today)
    Section("Sleep bank") {
        if (debt == null) Note("Needs 5 nights in the last 7.")
        else Line("Behind over ${debt.nights} nights", if (debt.hours < .25) "Nothing" else hm(debt.hours))
    }
    Panel("Your schedule") {
        if (days.any { it.key > today.minusDays(14) && Metric.BED in it.value }) SleepSchedule(days, today) else Note("Sleep times appear after the next night with the band.")
        Insights.bedtimeSwing(days, today)?.let { Line("Bedtime moves by about", "${it.f(0)} min", if (it <= 30) "Very regular" else if (it <= 60) "Fairly regular" else "A steadier bedtime may help") }
    }
    val habits = remember(days) { listOfNotNull(Findings.steadyRun(days, today), Findings.weekendShift(days, today), Findings.lateNights(days, today)) }
    if (habits.isNotEmpty()) Section("What your nights show") { habits.forEach { Text(it, style = body(17, Ink)) } }
    vm.extras.oxygen[date]?.let { OxygenCard(it, date == now) }
    val night = listOf(Metric.RHR, Metric.RESP, Metric.SPO2, Metric.SKIN_TEMP).filter { it in day }
    if (night.isNotEmpty()) Panel("Overnight") {
        var opened by rememberSaveable(date) { mutableStateOf<Metric?>(null) }
        night.forEach { m -> val u = Insights.usual(days, m, date); Reading(days, m, day.getValue(m), date, u, u?.let { "Usual ${m.show(it.start)} to ${m.show(it.endInclusive)}" } ?: "Learning your usual", opened == m) { opened = if (opened == m) null else m } }
    }
}

@Composable
internal fun OxygenCard(o: RepProtocol.Oxygen, last: Boolean) = Panel("Blood oxygen", if (o.enough) null else "Not enough readings") {
    val n = o.points.size; val night = if (last) "last night" else "this night"
    if (n >= 3) OxygenChart(o)
    if (o.enough) { Line("Average", "${o.average.f(0)}%", "$n readings. The dashed line marks it")
        o.lowest?.let { (t, v) -> Line("Lowest reading", "$v%", "At ${clock(t.hour + t.minute / 60.0)}" + if (o.alone) ". The readings around it were higher, so it may be movement" else "") } }
    else { Note(if (n == 0) "The band took no blood oxygen readings $night." else "The band took ${if (n == 1) "1 reading" else "$n readings"} $night. An average needs at least ${RepProtocol.Oxygen.LEAST}, spread over 3 hours, so none is shown.")
        Note("Wear the band snugly, a finger's width above the wrist bone. Cold hands and movement also stop readings.", Muted) }
    Note("Wrist readings can be a few points off. This isn't a medical test. If you often see low readings or wake up tired, ask a doctor.", Muted)
}

/** [counted] is what the day's score includes: naps before 6 pm, and any from the evening before. */
@Composable
private fun NapCard(vm: MainViewModel, date: LocalDate, counted: Double?) {
    val taken = vm.naps.filter { it.start.toLocalDate() == date || it.day == date }; val own = vm.saved.manual[date]?.get(Metric.NAP)
    var editing by rememberSaveable(date) { mutableStateOf(false) }
    fun h(t: java.time.LocalDateTime) = clock(t.hour + t.minute / 60.0)
    Panel("Naps") {
        val sure = own != null || taken.filter { it.day == date }.let { l -> l.isEmpty() || l.all { it.exact } || (counted ?: 0.0) > l.sumOf { it.hours } + .05 }
        counted?.let { Figure((if (sure) "" else "At least ") + hm(it), 44); Note(if (own != null) "You entered this. It counts in this day's sleep score and sleep bank." else if (vm.days[date]?.containsKey(Metric.SLEEP) == true) "Counted in this day's sleep score and sleep bank." else "Not counted yet: no night was recorded for this day.") }
        if (counted == null && taken.isEmpty()) Note("No nap found for this day.")
        taken.forEach { n -> Line("${h(n.start)} to ${h(n.end)}", hm(n.hours), when { n.day > date -> "After 6 pm, so it counts tomorrow"; n.start.toLocalDate() < date -> "The evening before"; !n.exact -> "Worked out from your breathing and pulse"; else -> null }) }
        if (own == null && counted != null && counted > taken.filter { it.day == date }.sumOf { it.hours } + .05) Note("The longer time was shared by NoiseFit.", Muted)
        if (!editing) Link(if (counted == null) "Add a nap" else "Correct the nap time") { editing = true }
        else {
            var hrs by rememberSaveable { mutableStateOf("") }; var min by rememberSaveable { mutableStateOf("") }
            val total = (if (hrs.isBlank()) 0 else hrs.trim().toIntOrNull() ?: -999) * 60 + (if (min.isBlank()) 0 else min.trim().toIntOrNull()?.takeIf { it in 0..599 } ?: -999)
            Note("How long did you nap in all? Naps from 6 pm on belong to the next day.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { Entry("Hours", hrs, type = KeyboardType.Number) { hrs = it } }; Box(Modifier.weight(1f)) { Entry("Minutes", min, type = KeyboardType.Number) { min = it } } }
            if ((hrs.isNotBlank() || min.isNotBlank()) && total !in 1..480) Note("Enter between 1 minute and 8 hours.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { MainButton("Save nap", total in 1..480) { vm.setNap(date, total / 60.0); editing = false }; QuietButton("Cancel") { editing = false } }
            if (own != null) Link("Use the band's time instead") { vm.setNap(date, null); editing = false }
        }
    }
}

// ---- Activity ----------------------------------------------------------------------------

@Composable
private fun ActivityScreen(vm: MainViewModel, p: Profile) {
    val today = vm.date; val now = vm.today; val days = vm.days; val day = days[today].orEmpty()
    val effort = Scoring.effort(day)
    val target = Insights.effortTarget(days, p, today, Scoring.recovery(days, today, p.sleepNeedH)?.value)
    DayTitle(vm, "Activity")
    Panel {
        Text((if (today == now) "Effort so far" else "Effort that day") + if (effort != null && Metric.TRIMP !in day) ", from steps" else "", style = body(16, Muted, 500))
        val before = (1L..30L).mapNotNull { Scoring.effort(days[today.minusDays(it)].orEmpty())?.value }; val aim = target?.let { it.low..maxOf(it.high, it.low + 2) }
        if (skin.dots) DotDial(effort?.value, before, aim, "Effort ${effort?.value ?: "not available"} out of 100", Modifier.align(Alignment.CenterHorizontally)) { Inside(effort?.value?.toString() ?: "–", 88, "of 100") } else Figure(effort?.value?.toString() ?: "–", 84)
        Note(target?.let { if (it.low <= 0) "A light day suits you: up to ${it.high}." else if (today != now) "The target was ${it.low} to ${it.high}." else "Today's target is ${it.low} to ${it.high}" + if (it.minutes > 0) ", about ${it.minutes} min near ${it.bpm} bpm." else ". You've reached it." } ?: "A daily target appears after 14 days of heart-rate load.")
        if (!skin.dots) Scale(effort?.value, Tone.MOVE, before, aim, "Effort ${effort?.value ?: "not available"} out of 100")
        if (target != null) Note(if (skin.dots) "Half lit: the day's target. Small dots outside: the 30 days before." else "Striped: the day's target. Thin marks: the 30 days before.", Muted)
        Insights.loadRatio(days, today)?.let { Line(if (today == now) "This week's load" else "Load in the week before", if (it < .8) "Lighter" else if (it <= 1.3) "Steady" else "Rising fast", "${it.f(1)}× your last four weeks") }
    }
    if (today == now) { GymPanel(vm, p); if (vm.gym == null || vm.gym?.over != null) LivePanel(vm, p) }
    (if (today == now) vm.pulse.keys.maxOrNull() else today.takeIf { it in vm.pulse })?.let { d -> vm.pulse.getValue(d).takeIf { v -> v.any { it != null } }?.let { v -> Panel("Heart rate, ${if (d == now) "today" else d.format(DAY)}") { PulseChart(v)
        val busy = Findings.active(v, Insights.restFor(days, d), p.maxHr(d), days[d]?.get(Metric.WAKE)).sortedByDescending { it.minutes }.take(3).sortedBy { it.from }
        busy.forEach { Workout(vm, "Raised from ${clock(it.from / 12.0)}", "${it.minutes} min", "Average ${it.bpm.f(0)} bpm", d.atStartOfDay().plusMinutes(it.from * 5L), it.minutes, d > now.minusDays(29)) }
        if (busy.isNotEmpty()) Note("Found by itself and already part of your effort. Exercise, heat, stress or a motorbike ride can all raise it. \"Not a workout\" takes it out of your effort.", Muted) } } }
    Insights.activeWeek(vm.pulse, days, p, today)?.let { n -> Panel("Active minutes, 7 days") { Figure("$n", 64); Scale((n * 100 / 300).coerceAtMost(100), Tone.HEART, emptyList(), 50..100, "$n active minutes in 7 days. The advice is 150 to 300.")
        Note("The World Health Organization advises 150 to 300 a week. Minutes with a clearly raised pulse count once, and hard ones twice. Heat, stress or a motorbike ride can raise it too.", Muted) } }
    vm.extras.beats[today]?.let { v -> zones(v, day, Insights.restFor(days, today), p, today).takeIf { it.sum() >= 30 }?.let { z -> Panel(if (today == now) "Time in each zone, today" else "Time in each zone") { ZoneBars(z); Note("Every reading after waking counts. The zones follow your own resting and highest pulse.", Muted) } } }
    vm.extras.energy[today]?.let { e -> Panel("Body energy") { DayLine("Body energy", e, Tone.RECOVERY)
        Line("Highest", "${e.maxOf { it.second }}", e.maxBy { it.second }.first.let { clock(it.hour + it.minute / 60.0) }); Line("Lowest", "${e.minOf { it.second }}", e.minBy { it.second }.first.let { clock(it.hour + it.minute / 60.0) })
        Note("The band's own number, up to 100. It looks like its energy estimate, but how it's worked out isn't published. It isn't part of your scores.", Muted) } }
    vm.extras.stress[today]?.let { e -> Panel("Stress") { DayLine("Stress", e, Tone.HEART); Line("Average", e.map { it.second }.average().f(0), "Highest ${e.maxOf { it.second }} at ${e.maxBy { it.second }.first.let { clock(it.hour + it.minute / 60.0) }}")
        Findings.stressLevels(e.map { it.second }).forEach { (n, m) -> Line(n, hm(m / 60.0)) }
        Note("The band's own estimate, up to 100. Exercise and coffee can raise it too. It isn't a medical reading.", Muted) } }
    vm.extras.sports.filter { it.start.toLocalDate() == today }.takeIf { it.isNotEmpty() }?.let { l -> Section("Noticed by your band") { l.forEach { x ->
        Workout(vm, "${if (x.run) "Run" else if (x.walk) "Walk" else "Activity"}, ${clock(x.start.hour + x.start.minute / 60.0)}", "${x.minutes} min", listOfNotNull(x.steps.takeIf { it > 0 }?.let { "${steps(it.toDouble())} steps" }, x.kcal.takeIf { it > 0 }?.let { "$it kcal" }).joinToString(", ").ifEmpty { null }, x.start, x.minutes, today > now.minusDays(29)) } } }
    vm.extras.moved[today]?.let { m -> if (m.metres > 0 || m.kcal > 0 || m.hourly.any { it > 0 }) Panel("Movement, from the band") {
        if (m.hourly.any { it > 0 }) HourBars(m.hourly)
        if (m.metres > 0) Line("Distance", "${(m.metres / 1000.0).f(2)} km"); if (m.kcal > 0) Line("Calories burned", "${steps(m.kcal.toDouble())} kcal") } }
    Panel("Steps, 14 days") {
        if (days.any { it.key > today.minusDays(14) && Metric.STEPS in it.value }) StepsChart(days, vm.saved::fromPhone, today, STEP_GOAL) else Note("No steps yet.")
        Note("Dashed line: ${steps(STEP_GOAL)}. ${if (skin.dots) "Dimmer" else "Striped"}: added from the phone while the band was off.")
        Goals.streak(days, vm.today, Goals.steps).let { if (it > 0) Line("Days in a row at your goal", "$it") }
        Line("Goal days, last 30", "${(0L..29L).count { (days[today.minusDays(it)]?.get(Metric.STEPS) ?: 0.0) >= STEP_GOAL }}")
        Text("Your daily goal", style = body(15, Muted, 500)); val c = LocalContext.current
        Pills(listOf(5000, 7000, 8000, 10000, 12000), Goals.steps, { steps(it.toDouble()) }) { Goals.pickSteps(c, it) }
        PhoneStepsButton(vm)
    }
}

@Composable
private fun LivePanel(vm: MainViewModel, p: Profile) {
    val s by vm.ble.state.collectAsState(); val live = vm.live; val view = LocalView.current
    var other by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(live.running) { view.keepScreenOn = live.running; onDispose { view.keepScreenOn = false } }
    val withPermission = rememberBlePermission(vm)
    val bpm = vm.repBpm ?: s.bpm; val on = vm.repLive || s.hasHeartRate == true
    val stuck = vm.repLive && vm.repPulse == PulseCheck.State.STUCK
    Panel(if (stuck) "Last heart rate" else "Live heart rate", if (live.running) "Recording" else null) {
        if (on || live.samples.isNotEmpty()) {
            Figure(bpm?.let { "$it bpm" } ?: "–", 64)
            val rest = Insights.restFor(vm.days, LocalDate.now())
            if (vm.repLive) Note(vm.pulseWords, Muted)
            if (bpm != null && !stuck) Note(zoneOf(bpm.toDouble(), rest, p.maxHr(LocalDate.now())).let { if (it == 0) "Easy, below zone 1" else ZONES[it] })
            if (!stuck) LiveTrace(vm.trace)
        }
        if (live.running) {
            Line("Time", "%d:%02d".format(java.util.Locale.US, live.seconds / 60, live.seconds % 60), "Keeps going with the screen off")
            MainButton("Stop") { vm.stopLive() }
        } else if (live.samples.isNotEmpty()) {
            val v = live.samples.map { it.second }
            Line("Average", "${v.average().f(0)} bpm"); Line("Highest", "${v.max().f(0)} bpm")
            if (live.seconds >= 60) { MainButton("Save as workout") { vm.saveWorkout() }; if (Insights.lyingStill(v, Insights.restFor(vm.days, LocalDate.now()), p.maxHr(LocalDate.now()))) QuietButton("Save as morning check") { vm.saveMorningCheck() } } else Note("Too short to save. Record at least 1 minute.")
            QuietButton("Discard") { vm.discardLive() }
        } else if (on) {
            MainButton("Start recording", bpm != null && !stuck) { vm.startLive() }
            Note("Record a workout to add it to your effort, or lie still for 2 minutes after waking for a morning check.")
        } else {
            MainButton("Connect to my band", vm.repStep == null) { withPermission { vm.startRepLive() } }
            Note("Heart rate and steps update about every 10 seconds while the app is open.")
        }
        if (vm.repLive) QuietButton("Disconnect") { vm.stopRepLive() }
        else if (!other && !s.connected) Link("Use another sensor") { other = true }
    }
    if (other || s.connected) BlePicker(vm, s)
}

@Composable
private fun BlePicker(vm: MainViewModel, s: BleState) {
    val withPermission = rememberBlePermission(vm)
    Section("Chest strap or other sensor") {
        Line(s.status, s.battery?.let { "Battery $it%" } ?: "")
        if (s.connected) QuietButton("Disconnect") { vm.ble.close() }
        else {
            QuietButton(if (s.scanning) "Searching…" else "Find a sensor", !s.scanning) { withPermission { vm.ble.scan() } }
            s.found.forEach { d -> Row(Modifier.fillMaxWidth().clickable { vm.ble.connect(d) }.padding(vertical = 10.dp)) { Line(d.name, "Connect", if (d.paired) "Paired with this phone" else null) } }
            Note("For standard Bluetooth heart-rate sensors. A chest strap can also measure HRV.")
        }
        if (s.hasHeartRate == false) Note("This device doesn't share heart rate over standard Bluetooth. For your Noise REP, use the button above.")
    }
}

/** Only what you tap in: the band can't measure drinking. */
@Composable
private fun WaterCard(vm: MainViewModel, date: LocalDate) {
    val c = LocalContext.current; val w = vm.water; val ml = w.total(date); fun litres(v: Int) = "${(v / 1000.0).f(2).trimEnd('0').trimEnd('.')} L"
    Panel("Water") {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Figure(litres(ml)); Text(if (ml >= Goals.water) "Goal reached" else "of ${litres(Goals.water)}", Modifier.padding(bottom = 8.dp), style = body(16, Muted, 500)) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { listOf(150, 250, 500).forEach { n -> QuietButton("+$n ml") { w.add(date, n) } } }
        if (ml > 0) Link("Undo the last one") { w.undo(date) }
        val past = (1L..7L).map { w.total(date.minusDays(it)) }.filter { it > 0 }
        if (past.size >= 2) Line("Average of the last ${past.size} logged days", litres(past.average().toInt()))
        var goal by rememberSaveable { mutableStateOf(false) }
        Link(if (goal) "Close" else "Change my goal") { goal = !goal }
        if (goal) Pills(listOf(1500, 2000, 2500, 3000), Goals.water, ::litres) { Goals.pickWater(c, it) }
    }
}

// ---- Trends ------------------------------------------------------------------------------

private class Series(val name: String, val tone: Tone, val metric: Metric?, val show: (Double) -> String, val value: (LocalDate) -> Double?)

@Composable
private fun TrendsScreen(vm: MainViewModel, p: Profile) {
    val today = vm.date; val now = vm.today; val days = vm.days
    val first = minOf(days.keys.minOrNull() ?: today, today)
    var span by rememberSaveable { mutableStateOf("30 days") }
    var chosen by rememberSaveable { mutableStateOf("Recovery") }
    val recovery = remember(days, p) { days.keys.associateWith { Scoring.recovery(days, it, p.sleepNeedH)?.value } }
    val from = when (span) { "7 days" -> today.minusDays(6); "30 days" -> today.minusDays(29); else -> first }
    val all = listOf(
        Series("Recovery", Tone.RECOVERY, null, { it.f(0) }) { recovery[it]?.toDouble() },
        Series("Sleep score", Tone.NIGHT, null, { it.f(0) }) { d -> Scoring.sleep(days, d, p.sleepNeedH)?.value?.toDouble() },
        Series("Effort", Tone.MOVE, null, { it.f(0) }) { d -> Scoring.effort(days[d].orEmpty())?.value?.toDouble() },
    ) + listOf(Metric.RHR, Metric.HRV, Metric.SLEEP, Metric.STEPS, Metric.RESP, Metric.SPO2, Metric.SKIN_TEMP, Metric.VO2MAX).map { m -> Series(m.label.substringBefore(" ("), m.tone, m, m::show) { days[it]?.get(m) } }
    val points = remember(days, p, from) { val n = today.toEpochDay() - from.toEpochDay(); all.associate { s -> s.name to (0..n).mapNotNull { i -> val d = from.plusDays(i); s.value(d)?.let { d to it } } } }
    DayTitle(vm, "Trends")
    Pills(listOf("7 days", "30 days", "All"), span, { it }) { span = it }
    val usable = all.filter { points.getValue(it.name).size >= 2 }
    if (usable.isEmpty()) Section() { Note("Charts appear once a reading has at least two days of data.") }
    else {
        val s = usable.firstOrNull { it.name == chosen } ?: usable.first()
        Pills(usable, s, { it.name }) { chosen = it.name }
        Panel(s.name) { TrendChart(s.name, s.tone, points.getValue(s.name), from, today, s.metric?.takeIf { it != Metric.STEPS && it != Metric.SLEEP }?.let { Insights.usual(days, it, today) }, s.show, grows = s.name == "Effort" || s.metric == Metric.STEPS) }
    }
    BodyAgeCard(vm, p, today)
    val week = Insights.week(days, today)
    if (week.isNotEmpty()) Section(if (today == now) "Last 7 days against the 7 before" else "The 7 days before against the 7 before those") {
        if (week.size >= 2) Text(Findings.weekText(week), style = body(17, Ink, 600))
        week.forEach { c -> Line(c.metric.label.substringBefore(" ("), c.metric.show(c.now), "Before: ${c.metric.show(c.before)}" + if (c.notable) ", clearly ${if (c.now > c.before) "higher" else "lower"} now" else "") }
    }
    if (recovery.values.any { it != null }) Panel("Recovery calendar") {
        val start = now.minusDays(now.dayOfWeek.value - 1L + 28)
        Row { "MTWTFSS".forEach { Text("$it", Modifier.weight(1f), style = body(13, Muted), textAlign = TextAlign.Center) } }
        (0L..4L).filter { w -> (0L..6L).any { recovery[start.plusDays(w * 7 + it)] != null } }.forEach { w -> Row { (0L..6L).forEach { i -> val d = start.plusDays(w * 7 + i)
            if (d > now) Spacer(Modifier.weight(1f)) else DayCell("${d.dayOfMonth}", recovery[d], d == today, Modifier.weight(1f), "${d.format(DAY)}, recovery ${recovery[d] ?: "not available"}") {
                vm.date = d; vm.message = "${d.format(DAY)}: " + (recovery[d]?.let { "recovery $it, ${status(it).word.lowercase()}" } ?: "no score") } } } }
        Note("Tap a day to see it on every tab. " + (if (skin.dots) "Bright: ready. Dim: normal for you." else "Green: ready. Amber: normal for you.") + " Red: take it easier. An outline means no score.")
    }
    Findings.newNormal(days, p.sleepNeedH, today)?.let { Section("Your new normal") { Text(it, style = body(17, Ink)) } }
    Insights.sleepPattern(days, p.sleepNeedH)?.let { (long, short) -> Section("A pattern in your data") {
        Line("Resting HR after longer nights", "${long.f(1)} bpm"); Line("After shorter nights", "${short.f(1)} bpm"); Note("These happened alongside each other. It doesn't prove one caused the other.")
    } }
}

// ---- Live permissions --------------------------------------------------------------------

fun blePermissions() = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

/** Returns a runner that asks for Bluetooth permission if needed, then does the action. */
@Composable
internal fun rememberBlePermission(vm: MainViewModel, refused: (() -> Unit)? = null): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) pending?.invoke() else { vm.message = "Bluetooth permission is needed to find the band"; refused?.invoke() }
        pending = null
    }
    return { action ->
        if (blePermissions().all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) action()
        else { pending = action; ask.launch(blePermissions()) }
    }
}

// ---- Band and settings -------------------------------------------------------------------

/** The pages behind the Band tab's menu, by what you come to do. */
internal enum class BandPage(val title: String) { BATTERY("Band battery"), PROFILE("Your profile"), REMINDERS("Reminders"), LOOK("Look and widgets"), AI("Daily note and AI"), BACKUP("Backup and data"), HEALTH("Health Connect"), PRIVACY("Privacy and permissions"), UPDATE("Update"), DETAILS("Help and details") }

/** A row that opens a page. */
@Composable
private fun MenuRow(title: String, sub: String?, bad: Boolean = false, click: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).press(bleed = 10, click = click), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(title, style = body(17, Ink, 500)); if (sub != null) Text(sub, style = body(14, if (bad) Bad else Muted)) }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Muted)
    }

@Composable
private fun BandScreen(vm: MainViewModel, p: Profile, page: BandPage?) {
    BackHandler(page != null && vm.page != null) { vm.page = null }
    if (page == null) { BandMenu(vm, p); return }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        IconButton({ vm.page = null }, Modifier.size(48.dp).offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Back to Band", tint = Ink) }
        Box(Modifier.offset(x = (-12).dp)) { Title(page.title) }
    }
    when (page) {
        BandPage.BATTERY -> BatteryPage(vm)
        BandPage.PROFILE -> ProfilePage(vm, p)
        BandPage.REMINDERS -> RemindersCard(vm)
        BandPage.LOOK -> { Section("Appearance") { Pills(Mode.entries, vm.mode, Mode::word) { vm.pickMode(it) }; Text("Style", style = body(16, Ink, 500)); Pills(Colours.entries, vm.colours, Colours::word) { vm.pickColours(it) } }
            Section("Your band") { BandPicture(null, false, vm.bandColour, Modifier.fillMaxWidth().height(210.dp)); FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { PillItems(BandColour.entries, vm.bandColour, BandColour::word) { vm.pickBand(it) } }; Note("Drag the band to turn it. Today shows it in this colour.") }; WidgetsCard(vm) }
        BandPage.AI -> AiCard(vm)
        BandPage.BACKUP -> { BackupCard(vm); DataCards(vm) }
        BandPage.HEALTH -> HealthPage(vm)
        BandPage.PRIVACY -> PrivacyCard(vm)
        BandPage.UPDATE -> UpdateCard(vm)
        BandPage.DETAILS -> DetailsPage(vm)
    }
}

@Composable
private fun BandMenu(vm: MainViewModel, p: Profile) {
    val c = LocalContext.current; val withPermission = rememberBlePermission(vm)
    Title("Band")
    Panel("Noise REP", when (vm.battery?.charge) { 1 -> "Charging"; 3 -> "Full"; else -> null }) {
        vm.battery?.let { b -> FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(colon("${b.percent}%"), style = display(64, if (b.percent <= 20 && b.charge != 1) Bad else Ink))
            Column { DaysLeft(vm, b); vm.batteryAt?.let { Note("Read ${ago(it)}", Muted) } } } }
        if (skin.dots) vm.battery?.let { BatteryDots(it.percent, it.percent <= 20 && it.charge != 1) }
        MainButton(if (vm.repStep == null) "Read my band" else "Working…", enabled = vm.repStep == null) { withPermission { vm.syncBand() } }
        var other by remember { mutableStateOf(false) }
        if (vm.saved.bandAddress != null && vm.repStep == null) Link("I have a new band") { other = true }
        if (other) Question("Connect a new band?", "The app only reads the band it knows. Keep the new one close and other Noise REP bands away. Your saved days stay.", "Connect", "Cancel", { other = false }) { other = false; withPermission { vm.useNewBand() } }
        vm.repStep?.let { Syncing(it, vm.repProgress) }
        vm.repReport?.let { r -> Line("Steps today", r.stepsToday?.toString() ?: "Not sent"); Line("Readings received", "${r.received.values.sumOf { it.size }}", r.received.values.flatten().distinct().mapNotNull { REP_NAMES[it] }.joinToString()) }
        if (vm.battery == null) Note("If it isn't found, put it on its powered dock until the light flashes blue. Don't unpair it: that erases the band.", Muted)
        else MenuRow("Band battery", vm.wear.word?.let { "Health: $it" } ?: "Use each day, how long it lasts, health") { vm.page = BandPage.BATTERY }
    }
    fun open(x: BandPage): () -> Unit = { vm.page = x }
    Section("You") {
        MenuRow(BandPage.PROFILE.title, "${p.age(LocalDate.now()).toInt()} years, ${p.heightCm.f(0)} cm, ${p.weightKg.f(0)} kg", click = open(BandPage.PROFILE))
        MenuRow(BandPage.REMINDERS.title, Nudge.Kind.entries.filter { Nudge.on(c, it) }.joinToString { it.title }.ifEmpty { "All off" }, click = open(BandPage.REMINDERS))
        MenuRow(BandPage.LOOK.title, vm.mode.word, click = open(BandPage.LOOK))
        MenuRow(BandPage.AI.title, "Who writes your daily note", click = open(BandPage.AI))
    }
    Section("Your data") {
        val b = vm.backup; MenuRow(BandPage.BACKUP.title, if (b.failed) "The last backup didn't work" else b.at?.let { "Last saved ${ago(it)}" } ?: "No backup yet", bad = b.failed, click = open(BandPage.BACKUP))
        MenuRow(BandPage.HEALTH.title, if (vm.connected) "Connected" else "Optional", click = open(BandPage.HEALTH))
        MenuRow(BandPage.PRIVACY.title, "What the app may do, and why", click = open(BandPage.PRIVACY))
    }
    Section("App") {
        MenuRow(BandPage.UPDATE.title, Updater.found(LocalContext.current)?.let { "Version ${it.version} is ready" } ?: "Version ${Updater.version(c)}", click = open(BandPage.UPDATE))
        MenuRow("Take the tour", "What each tab shows") { vm.touring = true }
        MenuRow(BandPage.DETAILS.title, "Finding the band, app log", click = open(BandPage.DETAILS))
    }
}

/** The band on top of Today: its light beats with your pulse while the heart rate is live. */
@Composable
private fun BandTop(vm: MainViewModel, light: Color, open: () -> Unit) {
    val b = vm.battery ?: return; val low = b.percent <= 20 && b.charge != 1 && b.charge != 3
    BandHero(b.percent, when { b.charge == 1 -> "Charging"; b.charge == 3 -> "Full"; else -> leftNow(vm, b)?.let { d -> if (d <= 0) "May be empty by now" else if (d < 1) "Less than a day left" else "About ${d.f(if (d < 3) 1 else 0)} days left" } },
        if (!vm.bluetoothOn) "Bluetooth is off" else vm.lastRead?.let { "Read ${ago(it)}" }, vm.repBpm.takeIf { vm.repLive && vm.repPulse != PulseCheck.State.STUCK }, low, light, vm.bandColour, open)
}

@Composable
private fun DaysLeft(vm: MainViewModel, b: RepProtocol.Battery) { leftNow(vm, b)?.let { d -> Text(if (d <= 0) "It may be empty by now" else if (d < 1) "Less than a day left" else "About ${d.f(if (d < 3) 1 else 0)} days left", style = body(17, Ink, 600)) } }
private fun leftNow(vm: MainViewModel, b: RepProtocol.Battery) = if (b.charge == 1) null else vm.power.daysLeft(b.percent, vm.batteryAt?.let { (System.currentTimeMillis() - it) / 86_400_000.0 } ?: 0.0)

@Composable
private fun BatteryPage(vm: MainViewModel) {
    val b = vm.battery ?: return Note("Read your band first, then its battery shows here."); val power = vm.power; val byDay = remember(power) { power.daily(LocalDate.now()) }
    Panel("Now", when (b.charge) { 1 -> "Charging"; 3 -> "Full"; else -> null }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.CenterVertically) { Text(colon("${b.percent}%"), style = display(64, if (b.percent <= 20 && b.charge != 1) Bad else Ink)); Column { DaysLeft(vm, b); vm.batteryAt?.let { Note("Read ${ago(it)}", Muted) } } }
        BatteryChart(power.points)
        leftNow(vm, b)?.takeIf { it > 0 }?.let { d -> java.time.LocalDateTime.now().plusMinutes((d * 1440).toLong()).let { Line("Runs out around", it.format(DateTimeFormatter.ofPattern("EEE d MMM")), "At the pace of the last 7 days") } }
        power.charged?.let { (t, v) -> Line("Last charged", "to $v%", "${t.toLocalDate().format(DAY)}, ${clock(t.hour + t.minute / 60.0)}") }
    }
    Panel("Battery use") {
        power.perDay?.let { Line("Average a day", "${it.f(0)}%") } ?: Note("This appears after about 12 hours of readings.")
        power.fullLasts?.let { Line("A full charge lasts", "about ${it.f(if (it < 3) 1 else 0)} days") }
        power.day?.let { v -> Line("In the day", "${v.f(0)}%", "7 am to 10 pm") }; power.night?.let { v -> Line("In the night", "${v.f(0)}%", "10 pm to 7 am") }
        if (byDay.size >= 2) { Text("Used each day", style = body(15, Muted, 500)); UseBars(byDay.map { (d, v) -> d.format(DateTimeFormatter.ofPattern("EEE")) to v }) }
    }
    val w = vm.wear
    Panel("Battery health", w.word) {
        if (w.percent != null) { Text(colon("${w.percent}%"), style = display(48)); Note(if (w.percent >= 100) "A full charge lasts as long as when you started." else "A full charge lasts about ${100 - w.percent}% less than when you started.") }
        else if (w.day in 1..Wear.DAYS) { Text("Learning, day ${w.day} of ${Wear.DAYS}", style = body(17, Ink, 600)); Note("It compares how fast the battery drains now with your first weeks. Batteries age slowly, so an earlier answer would be a guess.") }
        else Note("Not enough full days of battery readings yet.")
        Note("An estimate. The band doesn't report its own battery health. Cold, long workouts and more frequent measuring also use more.", Muted)
    }
}

@Composable
private fun ProfilePage(vm: MainViewModel, p: Profile) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Section("About you") {
        Line("Age", p.age(LocalDate.now()).f(1)); Line("Height", "${p.heightCm.f(0)} cm"); Line("Weight", "${p.weightKg.f(1)} kg"); Line("Sleep need", hm(p.sleepNeedH))
        QuietButton(if (editing) "Close" else "Edit profile") { editing = !editing }
    }
    if (editing) ProfileForm(p) { vm.setProfile(it); editing = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WidgetsCard(vm: MainViewModel) {
    val context = LocalContext.current
    Section("Home screen widgets") {
        Note("Tap one to put it on your home screen. They update about every half hour, and whenever you use the app.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Face.entries.forEach { f -> QuietButton(f.title) { if (!Widgets.add(context, f)) vm.message = "Hold an empty spot on your home screen, then choose Widgets and BandVitals" } }
        }
    }
}

@Composable
private fun DataCards(vm: MainViewModel) {
    var deleting by remember { mutableStateOf(false) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> vm.importFile(uri) } }
    Section("Past data", if (vm.saved.history.isEmpty()) null else "${vm.saved.history.size} days") {
        Note("Bring in earlier days from a BandVitals data file or backup.")
        QuietButton("Import a file") { import.launch(ANY_FILE) }
    }
    Section("Start over") { Note("Removes everything stored in this app. Save a backup first."); Link("Delete all data", Bad) { deleting = true } }
    if (deleting) Question("Delete all data?", "This removes your profile and every reading stored in this app. Data in Health Connect and NoiseFit isn't touched.", "Delete", "Cancel", { deleting = false }) { deleting = false; vm.deleteAll() }
}

@Composable
private fun HealthPage(vm: MainViewModel) {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        if (granted.isEmpty()) vm.message = "No access given. You can allow it in Health Connect settings."
        vm.sync()
    }
    fun openHealthConnect() = runCatching { context.startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }.onFailure { vm.message = "Couldn't open Health Connect" }
    Section("Health Connect (optional)") {
        if (!vm.healthAvailable) Note("Health Connect isn't available on this phone. Install or update it from the Play Store.")
        else {
            Note("Works on the phone, without a Google account. It brings in what NoiseFit shares, plus the phone's own steps.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MainButton(if (vm.connected) "Change access" else "Allow access") { ask.launch(HealthSource.REQUEST) }
                QuietButton("Settings") { openHealthConnect() }
            }
            if (vm.connected) QuietButton(if (vm.syncing) "Syncing…" else "Sync now", !vm.syncing) { vm.sync() }
            vm.sources.filter { it.count > 0 || it.problem != null }.forEach { r -> Line(r.type, if (r.count == 0) "None" else "${r.count}", r.problem ?: r.apps.joinToString { appName(context.packageManager, it) }.ifEmpty { null }) }
        }
    }
}

@Composable
private fun DetailsPage(vm: MainViewModel) {
    val context = LocalContext.current; val saveLog = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { it?.let(vm::saveLog) }
    Section("If the band isn't found") {
        Note("Put it on its powered dock until the light flashes blue, then tap Read my band. Close NoiseFit if it is open. Don't unpair the band: that erases it.")
        Note("The app only reads: nothing on the band is changed or deleted. It also reads it about once an hour in the background to record your sleep, though Android may delay that.", Muted)
    }
    Section("Technical details") {
        val r = vm.repReport
        if (r == null) Note("Read the band to see details.") else {
            r.info?.let { Line("Firmware", it.firmware, it.model) }
            r.received.toSortedMap(reverseOrder()).forEach { (d, m) -> Line(d.format(DAY), "${m.size} series", m.joinToString { REP_NAMES[it] ?: "$it" }) }
        }
        Text("App log", style = body(16, Ink, 600)); Note("What the app did and when, to find faults. It holds no readings and stays on your phone unless you save it.", Muted)
        QuietButton("Save the log") { saveLog.launch("bandvitals-log.txt") }
        remember(vm.repStep, vm.repReport) { RepLog.lines(context).takeLast(6) }.forEach { Note(it, Muted) }
        if (vm.repUnconfirmed.isNotEmpty()) { Note("Not used in scores yet:"); vm.repUnconfirmed.forEach { Note(it) } }
    }
}

/** Phones name the type of the same file differently, and a wrong guess greys it out. What is inside is checked instead. */
private val ANY_FILE = arrayOf("*/*")
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackupCard(vm: MainViewModel) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let(vm::saveBackup) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openBackup) }
    val b = vm.backup
    Section("Backup") {
        b.at?.let { Line("Last saved", ago(it), if (b.auto) "Updated by itself about once a day" else "This place can't be updated by itself, so save again now and then") }
        if (b.failed) Text("The last backup didn't work. The file may have been moved or deleted. Save a new one.", style = body(16, Bad, 600))
        else if (b.at == null) Note("Save everything to one file, so changing phones or removing the app loses nothing. It can stay on this phone. Copy it to a computer now and then, in case the phone is lost.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val name = BACKUP_NAME
            if (b.at == null || b.failed) MainButton("Save a backup") { save.launch(name) } else QuietButton("Save another") { save.launch(name) }
            QuietButton("Restore") { open.launch(ANY_FILE) }
        }
        BackupPassword(vm)
        val table = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let(vm::saveTable) }
        if (vm.days.isNotEmpty()) { Link("Save my days for a spreadsheet") { table.launch("bandvitals-days.csv") }; Note("Anyone who gets that file can read it. It can't be used to restore.", Muted) }
        var asking by remember { mutableStateOf(false) }
        if (b.undo) Link("Undo the last restore") { asking = true }
        if (asking) Question("Go back to before the restore?", "The readings from before your last restore come back. What is in the app now is kept, so you can switch back here.", "Go back", "Cancel", { asking = false }) { asking = false; vm.undoRestore() }
    }
}

private val REP_NAMES = mapOf(0 to "steps", 2 to "heart rate", 4 to "SpO₂", 8 to "skin temperature", 15 to "sleep", 16 to "naps", 19 to "breathing", 20 to "walks and runs", 21 to "body energy", 22 to "stress", 23 to "battery", 27 to "series 27")

private fun appName(pm: PackageManager, pkg: String) =
    runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

@Composable
private fun ProfileForm(old: Profile?, save: (Profile) -> Unit) {
    var birth by rememberSaveable { mutableStateOf(old?.birth?.format(BIRTH) ?: "") }
    var male by rememberSaveable { mutableStateOf(old?.male) }
    var height by rememberSaveable { mutableStateOf(old?.heightCm?.f(0) ?: "") }
    var weight by rememberSaveable { mutableStateOf(old?.weightKg?.f(1) ?: "") }
    var need by rememberSaveable { mutableStateOf((old?.sleepNeedH ?: 8.0).f(1)) }
    val b = runCatching { LocalDate.parse(plain(birth).trim().replace('.', '/').replace('-', '/'), BIRTH) }.getOrNull()?.takeIf { it < LocalDate.now().minusYears(10) && it.year > 1905 }
    fun num(t: String, lo: Double, hi: Double) = plain(t).replace(',', '.').toDoubleOrNull()?.takeIf { it in lo..hi }
    val h = num(height, 100.0, 250.0); val w = num(weight, 25.0, 300.0); val n = if (old != null && need == old.sleepNeedH.f(1)) old.sleepNeedH else num(need, 5.0, 12.0)
    Section("About you") {
        Field("Birth date (DD/MM/YYYY)", birth, if (b == null) "Enter it like 25/12/1990. You need to be at least 10" else null, KeyboardType.Text) { birth = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pills(listOf(true, false), male, { if (it) "Male" else "Female" }) { male = it }
        }
        Note("Sex is used only to pick the right reference tables.")
        Field("Height (cm)", height, if (h == null) "Enter 100 to 250" else null) { height = it }
        Field("Weight (kg)", weight, if (w == null) "Enter 25 to 300" else null) { weight = it }
        Field("Sleep you need (hours)", need, if (n == null) "Enter 5 to 12" else null) { need = it }
        MainButton("Save", enabled = b != null && male != null && h != null && w != null && n != null) { save(Profile(b!!, male!!, h!!, w!!, n!!)) }
    }
}

private val BIRTH = DateTimeFormatter.ofPattern("d/M/yyyy")

@Composable
private fun Field(label: String, value: String, wrong: String?, type: KeyboardType = KeyboardType.Decimal, change: (String) -> Unit) =
    Entry(label, value, wrong?.takeIf { value.isNotEmpty() }, type = type, change = change)
