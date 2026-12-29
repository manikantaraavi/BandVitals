package com.repvitals

import kotlinx.coroutines.sync.withLock
import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

enum class Mode(val word: String) { PHONE("Same as phone"), LIGHT("Light"), DARK("Dark") }

/** A real pulse wavers. The band goes on sending its last number when it's off the wrist, so an unchanging one isn't live. */
class PulseCheck {
    enum class State { NEW, LIVE, STUCK }
    private var last: Int? = null; private var since = 0L; private var moved = false
    fun add(bpm: Int, now: Long): State {
        if (last != null && bpm != last) moved = true
        if (bpm != last) { last = bpm; since = now }
        val stuck = now - since > 90_000
        if (stuck) moved = false
        return if (stuck) State.STUCK else if (moved) State.LIVE else State.NEW
    }
}

data class Live(
    val samples: List<Pair<Long, Double>> = emptyList(),
    val rr: List<Double> = emptyList(),
    val running: Boolean = false,
) {
    val seconds: Long get() = if (samples.size < 2) 0 else (samples.last().first - samples.first().first) / 1000
    companion object { fun day(samples: List<Pair<Long, Double>>, now: LocalDate): LocalDate = samples.firstOrNull()?.let { java.time.Instant.ofEpochMilli(it.first).atZone(java.time.ZoneId.systemDefault()).toLocalDate() } ?: now }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    init { Backup.repair(app); LocalAi.sweep(app) }
    private val store = Store(app)
    private val health = HealthSource(app)
    val ble = BleBand(app)
    private val rep = RepBand(app)
    private val repRaw = RepRaw(app)
    private val phoneSteps = PhoneSteps(app)
    private var liveJob: Job? = null
    private var lastRepTry = 0L
    private var timedSteps = emptyList<StepSpan>()
    private var timedReady = false
    private var bandJob: Job? = null
    private var syncJob: Job? = null
    /** When the band last answered, in milliseconds. */
    var lastRead by mutableStateOf<Long?>(null); private set
    /** Five-minute average heart rate per stored day, null where there was no reading. */
    var pulse by mutableStateOf<Map<LocalDate, List<Double?>>>(emptyMap()); private set
    /** The daily note: its text, and whether the phone's model wrote it. */
    var note by mutableStateOf<Pair<String, Boolean>?>(null); private set
    var noteBusy by mutableStateOf<String?>(null); private set
    private var noteFacts = emptyList<String>()
    private var noteAt = 0L
    private var noteSlot: Coach.Slot? = null
    val notificationsAllowed get() = Coach.allowed(getApplication())
    fun notificationsGranted() = Coach.schedule(getApplication())

    private var noteJob: Job? = null
    private var noteOn: Any? = null
    /** The band stopped recording during the night of [d]. */
    fun cut(d: LocalDate) = saved.profile?.let { Findings.cut(pulse[d], days[d].orEmpty(), it.sleepNeedH, d < LocalDate.now()) } == true
    fun refreshNote() {
        val p = saved.profile ?: return
        if (trying) return // the model is being tested; the note follows
        val slot = Coach.slot()
        val d = LocalDate.now(); val unwell = Coach.unwell(dayLog, journal, d); val cut = cut(d)
        val facts = Coach.facts(days, p, d, slot, unwell = unwell, cut = cut)
        if (facts == noteFacts) return
        // Live steps change every few seconds: don't have the model rewrite the note each time.
        val now = System.currentTimeMillis()
        val on = listOf(days[d].orEmpty() - Metric.STEPS - Metric.TRIMP, unwell, cut, Goals.steps, p, saved.manual[d])
        if (repLive && note != null && slot == noteSlot && now - noteAt < 20 * 60_000 && on == noteOn) return
        noteOn = on; noteAt = now; noteSlot = slot
        noteFacts = facts
        // Two at once would wait for each other, and an old one must not answer after you picked another writer.
        val before = noteJob?.also { it.cancel() }
        if (facts.isEmpty()) { note = null; return }
        val old = Coach.saved(getApplication(), facts)
        note = (old ?: facts.take(4).joinToString(" ")) to (old != null)
        if (old != null) return
        noteJob = viewModelScope.launch {
            before?.join(); val gone = LocalAi.left
            // Any problem with the model just leaves the plain note in place.
            val text = try { noteBusy = "Writing…"; Coach.write(getApplication(), facts, slot) { noteBusy = "Getting your phone's AI model ready…" } }
                catch (e: CancellationException) { throw e } catch (e: Throwable) { null } finally { noteBusy = null }
            if (text != null && facts == noteFacts) { Coach.save(getApplication(), facts, text); note = text to true }
            else if (text == null && gone != LocalAi.left && facts == noteFacts) noteFacts = emptyList() // you left meanwhile: try again next time
        }
    }

    /** The screen a widget asked for. */
    var goTo by mutableStateOf<Int?>(null)
    /** The page open inside the Band tab. Null is its menu. */
    internal var page by mutableStateOf<BandPage?>(null)
    /** Goes to a tab. In the Band tab to [at], or its menu: never to whatever was open there last. */
    internal fun show(tab: Int, at: BandPage? = null) { page = at; goTo = tab }
    var wear by mutableStateOf(Wear(null, 0)); private set
    private fun refreshWidgets() { viewModelScope.launch(Dispatchers.Default) { runCatching { Widgets.refresh(getApplication()) } } }

    val bluetoothOn get() = lowEnergyReady(getApplication())
    val phoneStepsAllowed get() = phoneSteps.allowed()

    var saved by mutableStateOf(Saved()); private set
    var days by mutableStateOf<Days>(emptyMap()); private set
    var sources by mutableStateOf<List<SourceRow>>(emptyList()); private set
    var syncing by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null)
    var connected by mutableStateOf(false); private set
    /** What the band connection is doing now, or null when idle. */
    /** The band's battery now, and its history. */
    var battery by mutableStateOf<RepProtocol.Battery?>(null); private set
    var batteryAt by mutableStateOf<Long?>(null); private set
    var power by mutableStateOf(Power(emptyList())); private set
    /** Naps the band itself recorded, with their times. */
    var naps by mutableStateOf<List<RepProtocol.Nap>>(emptyList()); private set
    /** What the band knows beyond the scores, by day. */
    class Extras(val nights: Map<LocalDate, RepProtocol.NightDetail> = emptyMap(), val sports: List<RepProtocol.Sport> = emptyList(), val moved: Map<LocalDate, RepProtocol.Moved> = emptyMap(),
        val energy: Map<LocalDate, List<Pair<java.time.LocalDateTime, Int>>> = emptyMap(), val stress: Map<LocalDate, List<Pair<java.time.LocalDateTime, Int>>> = emptyMap(), val oxygen: Map<LocalDate, RepProtocol.Oxygen> = emptyMap(), val beats: Map<LocalDate, RepProtocol.Series> = emptyMap())
    var extras by mutableStateOf(Extras()); private set
    /** How much of the band has been read, 0 to 1. Null until reading starts. */
    var repProgress by mutableStateOf<Float?>(null); private set
    var repStep by mutableStateOf<String?>(null); private set
    var repReport by mutableStateOf<RepReport?>(null); private set
    var repUnconfirmed by mutableStateOf<List<String>>(emptyList()); private set
    var repBpm by mutableStateOf<Int?>(null); private set
    var live by mutableStateOf(Live()); private set
    val healthAvailable = runCatching { health.available() }.getOrDefault(false)

    init {
        Goals.load(app); Cards.load(app)
        try {
            val o = store.open()
            if (o.failed || o.skipped > 0) RepLog.add(app, RepLog.What.FILE_SET_ASIDE, "lost" to o.failed, "parts" to o.skipped)
            if (o.failed) { val spare = store.setAside(lost = true); apply(spare ?: Saved()); message = if (spare != null) "Your saved data was damaged, so the last good copy is used." else "Your saved data couldn't be read. The damaged file was kept." }
            else { if (o.skipped > 0) store.setAside(lost = false); apply(o.saved) }
        } catch (e: Exception) { RepLog.fault(app, RepLog.What.SAVE_FAILED, e); message = "Couldn't read saved data" }
        ble.onBeat = ::onBeat
        // Picks up what the background reads collected while the app was closed.
        if (saved.profile != null && (saved.bandAddress != null || phoneSteps.allowed())) { RepJob.schedule(app)
            viewModelScope.launch(Dispatchers.Main) { decodeBand() } } // not at once: what it needs is set up further down
    }

    private val looks = app.getSharedPreferences("look", android.content.Context.MODE_PRIVATE)
    var mode by mutableStateOf(Mode.entries.firstOrNull { it.name == looks.getString("mode", null) } ?: Mode.PHONE); private set
    var colours by mutableStateOf(Colours.entries.firstOrNull { it.name == looks.getString("colours", null) } ?: Colours.DOTS); private set
    var bandColour by mutableStateOf(BandColour.entries.firstOrNull { it.name == looks.getString("band", null) } ?: BandColour.BLACK); private set
    fun pickBand(k: BandColour) { bandColour = k; looks.edit().putString("band", k.name).apply() }
    fun pickColours(k: Colours) { colours = k; looks.edit().putString("colours", k.name).apply(); refreshWidgets() }
    fun pickMode(m: Mode) { mode = m; looks.edit().putString("mode", m.name).apply(); refreshWidgets() }

    /** Turns the saved band replies into daily readings. */
    private val decoding = kotlinx.coroutines.sync.Mutex()
    private suspend fun decodeBand() {
        // One at a time: an older one must not finish last and put back what it knew.
        try { decoding.withLock { decodeNow() } } catch (e: CancellationException) { throw e }
        catch (e: Exception) { RepLog.fault(getApplication(), RepLog.What.DECODE_FAILED, e); message = "Couldn't work out the band's readings" }
    }
    val water = Water(app)
    val journal = Journal(app)
    val dayLog = DayLog(app)
    init { Wake.restore(app) }
    /** Each time the app comes to the front: an update that was found or downloaded shows again, and now and then GitHub is asked for a newer one. */
    fun lookForUpdate() { if (updating?.isActive != true) update { Updater.resume(getApplication()); if (Updater.due(getApplication())) Updater.check(getApplication(), quiet = true) } }
    private var updating: kotlinx.coroutines.Job? = null
    /** In the view model, so a download goes on while you look at another tab. */
    fun update(work: suspend () -> Unit) { updating?.cancel(); updating = viewModelScope.launch { work() } }
    fun stopUpdate() { updating?.cancel() }
    /** [again]: it counts after all. The day's effort is worked out anew. */
    fun countWorkout(from: java.time.LocalDateTime, to: java.time.LocalDateTime, again: Boolean) { if (again) dayLog.count(from, to) else dayLog.skip(from, to); viewModelScope.launch { decodeBand() } }

    // ---- Gym -----------------------------------------------------------------------------
    var gym by mutableStateOf<Gym?>(null); private set
    /** Now, for the rest clock. It only ticks during a gym session. */
    var gymNow by mutableStateOf(0L); private set
    private var gymJob: Job? = null
    /** The pulse as far as it can be trusted right now. */
    val gymPulse get() = (repBpm.takeIf { repPulse != PulseCheck.State.STUCK && System.currentTimeMillis() - repBpmAt < 35_000 } ?: ble.state.value.bpm)
    private var repBpmAt = 0L
    fun gymCalm() = LocalDate.now().let { d -> saved.profile?.let { Gym.calm(Insights.restFor(days, d), it.maxHr(d)) } ?: 110 }
    fun startGym(rest: Int) {
        if (gym?.over == null && gym != null) return
        gymNow = System.currentTimeMillis(); gym = Gym(rest, gymNow); if (!live.running) startLive()
        gymJob?.cancel(); gymJob = viewModelScope.launch { while (true) { delay(500); gymTick() } }
    }
    private fun gymTick() {
        gymNow = System.currentTimeMillis(); newDay(); val g = (gym ?: return).beat(gymPulse); if (g != gym) gym = g
        if (g.forgotten(gymNow)) { finishGym(g.touched); message = "Your gym session was finished, because an hour went by without a tap"; if (!visible) hidden(); return }
        if (!g.told && g.state(gymNow, gymPulse, gymCalm()) == Gym.State.READY) { gym = g.copy(told = true); LiveService.ready(getApplication(), g.exercises.last() + 1) }
    }
    fun gymSet() { val now = System.currentTimeMillis(); gymNow = now; gym = gym?.let { if (it.restFrom == null) it.setDone(now, gymPulse) else it.startSet(now) } }
    fun gymNext() { gym = gym?.nextExercise(System.currentTimeMillis()) }
    fun finishGym(at: Long = System.currentTimeMillis()) { gymJob?.cancel(); gym = gym?.finish(at); if (live.running) stopLive() }
    fun closeGym() { gymJob?.cancel(); gym = null }

    // ---- The tour --------------------------------------------------------------------------
    var toured by mutableStateOf(app.getSharedPreferences("look", 0).getBoolean("toured", false)); private set
    var touring by mutableStateOf(false)
    fun endTour() { touring = false; toured = true; getApplication<Application>().getSharedPreferences("look", 0).edit().putBoolean("toured", true).apply() }

    // ---- A model you pick yourself -------------------------------------------------------
    var modelName by mutableStateOf(LocalAi.name(app)); private set
    var modelBusy by mutableStateOf<String?>(null); private set
    var modelProgress by mutableStateOf<Float?>(null); private set
    fun takeModel(uri: android.net.Uri) { if (modelBusy != null) return; val c = getApplication<Application>(); modelBusy = "Copying the model…"; modelProgress = 0f
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    var name = "Your model"; var size = 0L
                    c.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { q -> if (q.moveToFirst()) { q.getString(0)?.let { name = it }; if (!q.isNull(1)) size = q.getLong(1) } }
                    LocalAi.take(c, uri, name.removeSuffix(".litertlm"), size) { modelProgress = it }
                }
                modelName = LocalAi.name(c); tryModel(new = true)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { message = (e as? IllegalArgumentException)?.message ?: "Couldn't copy the model" }
            finally { modelBusy = null; modelProgress = null }
        } }
    /** One short run, so you know at once whether this phone copes. */
    private var trying = false
    private suspend fun tryModel(new: Boolean = false) { val c = getApplication<Application>(); trying = true; try { noteJob?.cancelAndJoin(); LocalAi.retry(c); modelProgress = null; modelBusy = "Trying it out. The first time can take a minute…"
        val ok = LocalAi.ask(c, "Write one short, friendly sentence that wishes someone a good day.") != null
        message = if (ok) "The model works on this phone" else if (LocalAi.short(c)) "The phone is low on memory right now. Close some apps and test it again." else "This phone couldn't run the model. Try a smaller one."; if (ok && new) { LocalAi.pick(c, LocalAi.Writer.FILE); writer = LocalAi.Writer.FILE } } finally { trying = false; rewrite() } }
    fun testModel() { if (modelBusy == null) viewModelScope.launch { try { tryModel() } finally { modelBusy = null } } }
    fun removeModel() { LocalAi.clear(getApplication()); modelName = null; message = "Model removed"; writer = LocalAi.writer(getApplication()); rewrite() }
    var writer by mutableStateOf(LocalAi.writer(app)); private set
    fun pickWriter(w: LocalAi.Writer) { if (w == writer) return; LocalAi.pick(getApplication(), w); writer = w; rewrite() }
    /** Writes today's note again, by whoever is picked now. */
    private fun rewrite() { Coach.forget(getApplication()); noteFacts = emptyList(); noteSlot = null; note = null; refreshNote() }
    private suspend fun decodeNow() {
        val profile = saved.profile ?: return
        // Shown only at the end: "Delete all data" may be tapped while this works.
        var put = {}
        val decoded = withContext(Dispatchers.Default) {
            val from = LocalDate.now().minusDays(30)
            val all = repRaw.load(from.minusDays(1))
            runCatching { phoneSteps.sample() }
            val power = Power.of(all, repRaw); val wear = Wear.of(repRaw.allBattery()); val last = repRaw.batteryLog().lastOrNull()
            fun line(m: Int) = all.filter { it.metric == m }.associate { s -> s.date to RepProtocol.slots(s).filter { it.second in 1..100 } }.filterValues { it.size >= 2 }
            val oxygen = mutableMapOf<LocalDate, RepProtocol.Oxygen>()
            val naps = mutableListOf<RepProtocol.Nap>().also { RepProtocol.daily(all, null, found = it, oxygen = oxygen) }
            val extras = Extras(RepProtocol.nights(all), RepProtocol.sports(all), all.filter { it.metric == RepProtocol.M_ACTIVITY }.associate { it.date to RepProtocol.moved(it) }, line(RepProtocol.M_21), line(RepProtocol.M_STRESS), oxygen, all.filter { it.metric == RepProtocol.M_HR }.associateBy { it.date })
            val pulse = all.filter { it.metric == RepProtocol.M_HR }.associate { it.date to RepProtocol.bins(it) }
            put = { this@MainViewModel.power = power; this@MainViewModel.wear = wear; last?.let { battery = it.second; batteryAt = it.first }; this@MainViewModel.naps = naps; this@MainViewModel.extras = extras; this@MainViewModel.pulse = pulse }
            val (read, words) = Calibrate.days(getApplication(), all, saved, from)
            val sleeps = all.filter { (it.metric == RepProtocol.M_SLEEP || it.metric == RepProtocol.M_NAP) && it.date >= LocalDate.now().minusDays(1) }.map { "${if (it.metric == RepProtocol.M_NAP) "Nap" else "Sleep"} record, ${it.date}: ${RepProtocol.outline(it)}" } +
                naps.filter { it.start.toLocalDate() >= LocalDate.now().minusDays(1) }.map { "Nap found, ${it.start} to ${it.end}: ${hm(it.hours)}, ${if (it.exact) "from the band's record" else "from breathing only"}" } +
                RepProtocol.sleeps(all, java.time.ZoneId.systemDefault()).first.filterKeys { it >= LocalDate.now().minusDays(1) }.values.flatten().map { "Night part, ${it.start} to ${it.end}: ${if (it.record != null) "band's sleep record" else "nap list, or breathing and pulse"}" } +
                listOf(LocalDate.now()).mapNotNull { d -> saved.synced[d]?.let { m -> m[Metric.BED]?.let { b -> m[Metric.WAKE]?.let { w -> "Night shared through Health Connect: ${clock(b)} to ${clock(w)}, ${hm(m[Metric.SLEEP] ?: 0.0)} asleep" } } } } +
                "Breathing today: " + RepProtocol.slots(all.lastOrNull { it.metric == RepProtocol.M_BREATH && it.date == LocalDate.now() } ?: RepProtocol.Series(LocalDate.now(), RepProtocol.M_BREATH, emptyList())).filter { it.second in 5..40 }.map { it.first.hour }.groupingBy { it }.eachCount().entries.joinToString { "${it.key}h ×${it.value}" }.ifEmpty { "none" }
            Triple(words + unconfirmed(all) + sleeps, read, phoneSteps.unworn(timedSteps, all, from, repRaw.stepsRead()))
        }
        if (saved.profile == null) { repRaw.clear(); phoneSteps.clear() } // deleted meanwhile
        if (saved.profile != profile) return
        put()
        repUnconfirmed = decoded.first; lastRead = repRaw.lastRead()
        update(saved.with(decoded.second, decoded.third, timedReady)); refreshWidgets(); refreshBackup()
        runCatching { Nudge.plan(getApplication(), days, profile) }
    }

    private fun onBeat(bpm: Int, rr: List<Double>) {
        // Nobody records for four hours: it was forgotten, and would keep the band from being read.
        if (live.running && (gym == null || gym?.over != null) && (live.samples.firstOrNull()?.first ?: Long.MAX_VALUE) < System.currentTimeMillis() - LiveService.LONGEST) { stopLive(); message = "The recording stopped after 4 hours. You can still save it."; if (!visible) hidden(); return }
        if (live.running) live = live.copy(samples = live.samples + (System.currentTimeMillis() to bpm.toDouble()), rr = live.rr + rr)
    }

    /** Reads the band directly. [quiet] is the automatic read on opening the app: at most every 30 minutes, no error pop-ups. */
    fun syncBand(quiet: Boolean = false) {
        if (bandJob?.isActive == true || saved.profile == null) return
        if (live.running) { if (quiet) startRepLive(auto = true) else message = "Stop the recording first"; return }
        val now = System.currentTimeMillis()
        if (quiet && saved.bandAddress == null) return
        if (quiet && now - lastRepTry < 30 * 60_000) { startRepLive(auto = true); return }
        lastRepTry = now
        val before = bandJob; val started = LocalDate.now()
        bandJob = viewModelScope.launch {
            var done = false
            try {
                before?.join() // a cancelled read may still be letting go of the band
                // Passing through on the way to another app shouldn't touch the band.
                if (quiet) delay(1_500)
                repStep = "Starting…"
                liveJob?.cancelAndJoin() // one conversation with the band at a time
                val r = rep.sync(saved.bandAddress, repRaw, all = !quiet, progress = { repProgress = it }, known = { a -> if (saved.profile != null && saved.bandAddress != a) update(saved.copy(bandAddress = a)) }) { repStep = it }; done = true
                repReport = r
                val today = LocalDate.now()
                if (saved.profile == null) return@launch // deleted meanwhile
                // Around midnight the band's total may still be yesterday's.
                val steps = r.stepsToday?.takeIf { it > 0 && today == started && java.time.LocalTime.now().toSecondOfDay() in 120..86_340 }?.let { mapOf(today to mapOf(Metric.STEPS to it.toDouble())) }.orEmpty()
                update(saved.copy(bandAddress = r.address).with(steps, PhoneDays(emptyMap(), emptyMap()), false))
                decodeBand()
                RepJob.schedule(getApplication())
                if (!quiet) message = when {
                    r.clockUnset -> "The band's clock isn't set. Open NoiseFit once, then try again."
                    r.clockBehind -> "The band's clock may be a day behind, so its steps weren't counted for today. Open NoiseFit once, then try again."
                    r.received.isEmpty() -> "Connected, but the band has no stored readings right now"
                    else -> "Band readings updated"
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (!quiet) message = e.message ?: "Couldn't read the band"; if (saved.profile != null) decodeBand() } // what did arrive is saved, so show it
            finally { repStep = null; repProgress = null; if (!done) lastRepTry = now - 28 * 60_000 } // out of reach or cut short: soon worth another try
            if (visible && wantLive && saved.bandAddress != null) startRepLive(auto = true)
        }
    }

    /** Series whose meaning the public notes disagree on: shown for comparison, never scored. */
    private fun unconfirmed(all: List<RepProtocol.Series>): List<String> =
        listOf(RepProtocol.M_27 to "Series 27 (maybe sleep HRV)", RepProtocol.M_21 to "Series 21 (body battery)").mapNotNull { (m, name) ->
            val s = all.filter { it.metric == m }.maxByOrNull { it.date } ?: return@mapNotNull null
            val v = RepProtocol.slots(s).map { it.second }
            "$name, ${s.date}: " + if (v.isEmpty()) "empty" else "average ${v.average().f(0)}, range ${v.min()}–${v.max()}"
        }

    /** Live runs by itself while the app is on screen, until the user disconnects. */
    private var wantLive = true
    var visible = false; private set
    /** Progress of the live link, or null once readings arrive. */
    var liveStep by mutableStateOf<String?>(null); private set
    private var stepsDecoded = 0L
    private val pulseCheck = PulseCheck()
    var repPulse by mutableStateOf(PulseCheck.State.NEW); private set
    /** How sure the number is, in plain words. */
    val pulseWords get() = when { repBpm == null -> liveStep ?: "Waiting for a pulse. Keep the band snug on your wrist."; repPulse == PulseCheck.State.LIVE -> "Live from your band"
        repPulse == PulseCheck.State.NEW -> "Latest from your band, checking that it's live"; else -> "The band's last reading, not live. Is it on your wrist?" }
    /** The last ten minutes of live readings: when, and beats per minute. */
    var trace by mutableStateOf<List<Pair<Long, Int>>>(emptyList()); private set

    /** [auto] keeps trying quietly when the band is out of reach; a tap reports the problem instead. */
    fun startRepLive(auto: Boolean = false) {
        if (!auto) wantLive = true
        if (!wantLive || (repStep != null && bandJob?.isActive == true) || liveJob?.isActive == true || saved.profile == null) return
        liveJob = viewModelScope.launch {
            try {
                // Passing through on the way to another app shouldn't touch the band.
                if (auto) delay(1_500)
                while (true) {
                    stepsDecoded = 0L
                    var worked = false; var busy = 0L
                    try { rep.live(saved.bandAddress, { liveStep = it }, { b -> repRaw.saveBattery(b); battery = b; batteryAt = System.currentTimeMillis() }, auto = auto) { hr, steps -> worked = true; liveStep = null; onReport(hr, steps) } }
                    catch (e: CancellationException) { throw e }
                    catch (e: RepBusy) { busy = e.wait }
                    catch (e: Exception) { if (!auto && !worked) { message = e.message ?: "Lost the band"; return@launch } }
                    repBpm = null; liveStep = if (busy > 3_000) "Another app seems to be using the band, most likely NoiseFit. Trying again in a minute." else if (busy > 0) "Your band is being read. Live follows in a moment." else "Out of reach. Trying again soon."
                    delay(if (busy > 0) busy else 30_000)
                }
            } finally { liveStep = null; repBpm = null }
        }
    }

    /** [hr] is null when the pulse is gone and -1 when this report just didn't carry one. */
    private fun onReport(hr: Int?, steps: Int?) {
        if (hr == null) repBpm = null else if (hr > 0) { val t = System.currentTimeMillis(); repBpm = hr; repBpmAt = t; repPulse = pulseCheck.add(hr, t); if (repPulse != PulseCheck.State.STUCK) { onBeat(hr, emptyList()); trace = trace.filter { it.first > t - 600_000 } + (t to hr) } }
        newDay(); val clock = java.time.LocalTime.now()
        // Around midnight the band's total may still be yesterday's.
        if (steps == null || steps <= 0 || saved.profile == null || clock.toSecondOfDay() !in 120..86_340) return
        val now = System.currentTimeMillis(); val today = LocalDate.now()
        val changed = saved.band[today]?.get(Metric.STEPS)?.let { steps > it } ?: true
        if (changed && repRaw.yesterdays(steps, today)) return
        // An unchanged total says nothing new: the band may be off, and then the phone's steps since it last moved do count.
        if (changed) repRaw.markSteps()
        if (changed) update(saved.with(mapOf(today to mapOf(Metric.STEPS to steps.toDouble())), PhoneDays(emptyMap(), emptyMap()), false))
        // Work out the phone's share again, so steps it added earlier aren't counted on top of the band's new total.
        if (stepsDecoded == 0L || now - stepsDecoded > (if (changed) 60_000 else 120_000)) { stepsDecoded = now; viewModelScope.launch { decodeBand() } }
    }

    val repLive get() = liveJob?.isActive == true
    /** After this any Noise REP nearby is taken. Until then only yours is ever read. */
    fun useNewBand() { val old = liveJob; stopRepLive(); viewModelScope.launch { bandJob?.cancelAndJoin(); old?.join(); update(saved.copy(bandAddress = null)); wantLive = true; syncBand() } }
    fun stopRepLive() { wantLive = false; liveJob?.cancel() }
    /** The day being lived; an app left open overnight must not stay on yesterday. */
    var today by mutableStateOf(LocalDate.now()); private set
    /** The day every tab shows. It moves on with midnight unless an earlier day was picked. */
    var date by mutableStateOf(LocalDate.now())
    fun shown() { visible = true; showBackup(); newDay() }
    private fun newDay() { val d = LocalDate.now(); if (d != today) { if (date == today) date = d; today = d } }
    /** Off screen the band is released, so NoiseFit can use it. A recording keeps it, and [turning] the phone changes nothing. */
    fun hidden(turning: Boolean = false) { if (turning) return; if (visible) refreshWidgets(); visible = false; if (!live.running) { bandJob?.cancel(); liveJob?.cancel() } }

    private fun apply(s: Saved) { saved = s; days = s.merged() }
    private fun update(s: Saved) {
        apply(s)
        try { store.save(s) } catch (e: Exception) { RepLog.fault(getApplication(), RepLog.What.SAVE_FAILED, e); message = "Couldn't save: ${e.message}" }
    }

    fun sync() {
        // No profile means first run or just after "Delete all data": don't import anything yet.
        if (syncing || saved.profile == null) return
        if (!healthAvailable) { if (!timedReady) { timedReady = true; viewModelScope.launch { decodeBand() } }; return }
        syncing = true
        syncJob = viewModelScope.launch {
            try {
                connected = health.granted().isNotEmpty()
                if (connected) {
                    val r = withContext(Dispatchers.Default) { health.sync(saved.profile, known = days) }
                    sources = r.sources
                    timedSteps = r.phoneSteps; timedReady = true
                    // Loads worked out by older rules must not outlive the rule.
                    update(saved.copy(synced = saved.synced.mapValues { (d, m) -> if (d >= LocalDate.now().minusDays(35)) m - Metric.TRIMP - Metric.SPO2 else m } + r.days))
                    decodeBand()
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { message = "Sync failed: ${e.message}" }
            finally { syncing = false; if (!timedReady) { timedReady = true; if (!connected) decodeBand() } }
        }
    }

    fun phoneStepsGranted() { RepJob.schedule(getApplication()); viewModelScope.launch { decodeBand() } }

    fun setProfile(p: Profile) { update(saved.copy(profile = p)); if (saved.bandAddress != null) viewModelScope.launch { decodeBand() }; sync() }

    /** Adds past days (and optionally your details) from a file. Newer readings from the band still win. */
    fun importFile(uri: android.net.Uri) = viewModelScope.launch {
        // A backup chosen here is still a backup: ask before it takes the place of what is here.
        if (withContext(Dispatchers.IO) { runCatching { getApplication<Application>().contentResolver.openInputStream(uri)!!.use { i -> val b = ByteArray(64); var n = 0; while (n < 64) { val r = i.read(b, n, 64 - n); if (r < 0) break; n += r }; Backup.looksLike(b.copyOf(n)) } }.getOrDefault(false) }) { openBackup(uri); return@launch }
        try {
            val (p, d) = withContext(Dispatchers.IO) {
                store.parseImport(getApplication<Application>().contentResolver.openInputStream(uri)!!.use { i -> val o = java.io.ByteArrayOutputStream(); val b = ByteArray(65_536)
                    while (true) { val r = i.read(b); if (r < 0) break; if (o.size() + r > 30_000_000) throw BackupException("that file is too large to be from BandVitals"); o.write(b, 0, r) }; o.toByteArray().decodeToString() })
            }
            update(saved.copy(history = saved.history + d))
            if (p != null) setProfile(p)
            message = "Added ${d.size} days" + if (p != null) " and your details" else ""
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = "Couldn't import: ${e.message}" }
    }

    /** Replaces the manual values for a day; metrics left out fall back to synced data. */
    fun setManual(date: LocalDate, values: Map<Metric, Double>) =
        update(saved.copy(manual = if (values.isEmpty()) saved.manual - date else saved.manual + (date to values)))

    /** Your own nap time for a day; null goes back to what the band or NoiseFit gave. */
    fun setNap(date: LocalDate, hours: Double?) = setManual(date, saved.manual[date].orEmpty().let { if (hours == null) it - Metric.NAP else it + (Metric.NAP to hours) })

    fun startLive() { live = Live(running = true); LiveService.start(getApplication()) }
    fun stopLive() { live = live.copy(running = false); LiveService.stop(getApplication()) }
    fun discardLive() { live = Live(); LiveService.stop(getApplication()) }

    fun saveMorningCheck() {
        val today = LocalDate.now()
        val v = saved.check[today].orEmpty().toMutableMap()
        // A whole night says more than two minutes awake, so a check only fills what the night left empty.
        val night = saved.copy(check = emptyMap()).merged()[today].orEmpty().keys
        val rhr = if (Metric.RHR in night || live.samples.isEmpty()) null else percentile(live.samples.map { it.second }, .10).takeIf { it in Metric.RHR.min..Metric.RHR.max }
        val hrv = if (Metric.HRV in night) null else Scoring.rmssd(live.rr)?.takeIf { it in Metric.HRV.min..Metric.HRV.max }
        if (rhr != null) v[Metric.RHR] = rhr
        if (hrv != null) v[Metric.HRV] = hrv
        if (rhr != null || hrv != null) update(saved.copy(check = saved.check + (today to v.toMap())))
        message = if (rhr == null) (if (hrv != null) "Saved HRV. Resting HR from last night was kept, because it's more reliable." else "Last night's readings were kept, because they're more reliable than a short check.") else if (hrv != null) "Saved resting HR and HRV for today" else "Saved resting HR. This sensor sent no beat-to-beat data, so HRV couldn't be measured."
        val used = days[today].orEmpty() // left out once your usual comes from nights
        if (rhr != null && Metric.RHR !in used || hrv != null && Metric.HRV !in used) message = "Saved, but not used for Recovery: awake, your pulse is higher than in the nights it would be compared with."
        discardLive()
    }

    fun saveWorkout() {
        val p = saved.profile ?: return
        val today = Live.day(live.samples, LocalDate.now()) // a workout belongs to the day it began
        val load = Scoring.trimp(live.samples, Insights.restFor(days, today), p.maxHr(today), p.male, capMin = .5)
        val old = saved.live[today]?.get(Metric.TRIMP) ?: 0.0
        update(saved.copy(live = saved.live + (today to mapOf(Metric.TRIMP to old + load))))
        message = if (today == LocalDate.now()) "Workout added to today's effort" else "Workout added to yesterday's effort"
        discardLive()
    }

    fun deleteAll() { extras = Extras(); battery = null; batteryAt = null; power = Power(emptyList()); wear = Wear(null, 0); page = null; naps = emptyList(); Calibrate.clear(getApplication()); bandJob?.cancel(); syncJob?.cancel(); lastRead = null; Coach.clear(getApplication()); note = null; noteFacts = emptyList(); RepJob.cancel(getApplication()); ble.close(); stopRepLive(); repRaw.clear(); phoneSteps.clear(); timedSteps = emptyList(); pulse = emptyMap(); trace = emptyList(); repReport = null; repUnconfirmed = emptyList(); discardLive(); sources = emptyList(); water.clear(); journal.clear(); dayLog.clear(); Wake.clear(getApplication()); stopUpdate(); Updater.clear(getApplication()); closeGym(); LocalAi.clear(getApplication()); modelName = null; noteJob?.cancel(); LocalAi.pick(getApplication(), LocalAi.Writer.BEST); writer = LocalAi.Writer.BEST; Nudge.clear(getApplication()); Cards.reset(getApplication()); Backup.clear(getApplication()); showBackup(); Goals.clear(getApplication()); RepLog.clear(getApplication()); update(Saved()); store.deleteCopies()
        // Nothing of it may stay on the lock screen or in a widget, and the next person starts fresh.
        getApplication<Application>().getSystemService(android.app.NotificationManager::class.java).cancelAll(); looks.edit().clear().apply(); mode = Mode.PHONE; colours = Colours.DOTS; bandColour = BandColour.BLACK; toured = false; touring = false; refreshWidgets()
        // A read that was still busy may have written once more.
        val busy = listOfNotNull(bandJob, syncJob, liveJob); viewModelScope.launch { busy.forEach { it.join() }; if (saved.profile == null) { repRaw.clear(); phoneSteps.clear() } } }
    // ---- Backup --------------------------------------------------------------------------
    /** [auto]: the app refreshes the file by itself. */
    class BackupState(val at: Long?, val auto: Boolean, val failed: Boolean, val undo: Boolean, val locked: Boolean)
    private fun backupState() = getApplication<Application>().let { c -> BackupState(Backup.savedAt(c), Backup.file(c) != null, Backup.failed(c), Backup.canUndo(c), Backup.key(c) != null) }
    var backup by mutableStateOf(backupState()); private set
    private fun showBackup() { backup = backupState() }
    /** A checked backup waiting for your yes. */
    class Waiting(val info: Backup.Info, val bytes: ByteArray, val key: Lock.Key? = null)
    var waiting by mutableStateOf<Waiting?>(null)
    private var backingUp = false
    private fun words(e: Exception, other: String) = if (e is BackupException) e.message!! else other

    fun saveBackup(uri: android.net.Uri) = viewModelScope.launch {
        val c = getApplication<Application>()
        message = try { withContext(Dispatchers.IO) { Backup.choose(c, uri); Backup.write(c, uri) }; RepLog.add(c, RepLog.What.BACKUP, "auto" to false); "Backup saved and checked" }
            catch (e: CancellationException) { throw e } catch (e: Exception) { RepLog.fault(c, RepLog.What.BACKUP_FAILED, e); words(e, "Couldn't save the backup") }
        showBackup()
    }
    /** Once a day, quietly. A failure shows on the Band page. */
    private fun refreshBackup() {
        val c = getApplication<Application>(); if (backingUp || saved.profile == null || !Backup.due(c)) return
        backingUp = true
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { Backup.write(c, Backup.file(c)!!) }; RepLog.add(c, RepLog.What.BACKUP, "auto" to true) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { RepLog.fault(c, RepLog.What.BACKUP_FAILED, e) } finally { backingUp = false }
            showBackup()
        }
    }
    fun openBackup(uri: android.net.Uri) = viewModelScope.launch {
        try { waiting = withContext(Dispatchers.IO) { val b = Backup.read(getApplication(), uri); if (Lock.locked(b)) { closed = b; null } else Waiting(Backup.check(b), b) } }
        catch (e: CancellationException) { throw e } catch (e: Exception) { message = words(e, "Couldn't open that file") }
    }
    /** A locked backup waiting for its password. */
    var closed by mutableStateOf<ByteArray?>(null)
    var unlocking by mutableStateOf(false); private set
    var wrong by mutableStateOf<String?>(null)
    fun unlock(password: String) { val b = closed ?: return; if (unlocking) return; unlocking = true; wrong = null
        viewModelScope.launch {
            try { val w = withContext(Dispatchers.Default) { val k = Lock.key(password, Lock.salt(b)); val plain = Lock.open(b, k); Waiting(Backup.check(plain), plain, k) }; if (closed === b) { closed = null; waiting = w } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { wrong = words(e, "Couldn't open that file") } finally { unlocking = false }
        } }
    /** Locks every backup from now on, or no longer when [password] is null. The file you already chose is written again at once. */
    fun lockBackup(password: String?) = viewModelScope.launch {
        val c = getApplication<Application>(); unlocking = true
        try {
            val k = password?.let { withContext(Dispatchers.Default) { Lock.key(it) } }; Backup.lock(c, k); val f = Backup.file(c)
            message = if (f == null) { if (k != null) "Password set. Save a new backup to use it." else "Password removed. New backups aren't locked." }
                else { withContext(Dispatchers.IO) { Backup.write(c, f) }; if (k != null) "Your backup is locked now. Older copies of it, on a computer or in a cloud folder, are still open. Delete them." else "Your backup isn't locked any more" }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { RepLog.fault(c, RepLog.What.BACKUP_FAILED, e); message = words(e, "Couldn't write the backup. Save a new one.") } finally { unlocking = false }
        showBackup()
    }
    val backupMissing get() = backup.at == null && Backup.missing(getApplication(), days.count { it.value.isNotEmpty() })
    fun backupLater() { Backup.later(getApplication()); showBackup() }
    // A phone that was given a locked backup keeps locking its own.
    fun restoreBackup() { val w = waiting ?: return; waiting = null; swap("Restored ${w.info.days} days") { Backup.restore(it, w.bytes); if (w.key != null && Backup.key(it) == null) Backup.lock(it, w.key) } }
    fun undoRestore() = swap("Your earlier data is back") { Backup.undo(it) }
    private fun swap(done: String, work: (Application) -> Unit) = viewModelScope.launch {
        val c = getApplication<Application>()
        try {
            // Nothing may write old readings over the restored ones.
            RepJob.cancel(c); liveJob?.cancelAndJoin(); bandJob?.cancelAndJoin(); syncJob?.cancelAndJoin()
            withContext(Dispatchers.IO) { work(c) }; RepLog.add(c, RepLog.What.RESTORED); message = done
        } catch (e: CancellationException) { throw e } catch (e: Exception) { RepLog.fault(c, RepLog.What.BACKUP_FAILED, e); message = words(e, "Couldn't restore. Your data was not changed.") }
        apply(withContext(Dispatchers.IO) { store.open() }.saved); water.load(); journal.load(); dayLog.load(); Goals.load(c); Cards.load(c); noteJob?.cancel(); writer = LocalAi.writer(c); note = null; noteFacts = emptyList(); extras = Extras(); naps = emptyList(); pulse = emptyMap()
        looks.getString("mode", null)?.let { m -> Mode.entries.firstOrNull { it.name == m } }?.let { mode = it }; looks.getString("colours", null)?.let { k -> Colours.entries.firstOrNull { it.name == k } }?.let { colours = it }; bandColour = BandColour.entries.firstOrNull { it.name == looks.getString("band", null) } ?: bandColour
        if (saved.profile != null) { RepJob.schedule(c); decodeBand(); sync() }
        showBackup(); refreshWidgets()
    }

    /** Every day in one table, for a spreadsheet. */
    fun saveTable(uri: android.net.Uri) = viewModelScope.launch { val need = saved.profile?.sleepNeedH ?: 8.0; val all = days
        message = try { withContext(Dispatchers.IO) { getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Findings.table(all, need).toByteArray()) } }; "Saved ${all.size} days" }
            catch (e: CancellationException) { throw e } catch (e: Exception) { "Couldn't save the table" }
    }
    /** Writes the app log to a file you choose. */
    fun saveLog(uri: android.net.Uri) = viewModelScope.launch {
        message = try { withContext(Dispatchers.IO) { getApplication<Application>().contentResolver.openOutputStream(uri)!!.use { it.write(RepLog.lines(getApplication()).joinToString("\n").toByteArray()) } }; "Log saved" }
            catch (e: CancellationException) { throw e } catch (e: Exception) { "Couldn't save the log" }
    }
    override fun onCleared() { LiveService.stop(getApplication()); ble.stopScan(); ble.close() }
}
