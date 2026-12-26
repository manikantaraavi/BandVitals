package com.repvitals

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * A short insight each morning and evening. Fixed rules pick the facts, so it always works. When the phone has
 * Gemini Nano, that model rewrites the facts in a friendlier way, on the phone, while the app is open.
 */
object Coach {
    enum class Slot(val title: String) { MORNING("Your morning"), EVENING("Your evening") }
    fun slot(now: LocalDateTime = LocalDateTime.now()) = if (now.hour in 4..16) Slot.MORNING else Slot.EVENING

    /** You said so yourself this morning, which outranks any score. */
    fun unwell(log: DayLog, journal: Journal, d: LocalDate) = (log.data.feel[d] ?: 3) <= 2 || Habit.UNWELL in journal.days[d].orEmpty()
    /** Plain sentences, most important first. [cut]: the band stopped recording during the night. Empty when there is nothing to say yet. */
    fun facts(days: Days, p: Profile, date: LocalDate, slot: Slot, now: java.time.LocalTime = java.time.LocalTime.now(), unwell: Boolean = false, cut: Boolean = false): List<String> {
        val day = days[date].orEmpty(); val out = mutableListOf<String>()
        val recovery = Scoring.recovery(days, date, p.sleepNeedH)
        val target = Insights.effortTarget(days, p, date, recovery?.value)
        val debt = Insights.sleepDebt(days, p.sleepNeedH, date)
        val bed = Insights.tonight(days, p.sleepNeedH, date).bed
        if (slot == Slot.MORNING) {
            val night = day[Metric.SLEEP] ?: return emptyList(); val nap = day[Metric.NAP] ?: 0.0; val sleep = night + nap
            val score = Scoring.sleep(days, date, p.sleepNeedH)
            out += "You slept ${hm(night)}" + (if (nap > 0) " and napped ${hm(nap)}" else "") + (score?.let { ", a sleep score of ${it.value}." } ?: ".")
            val drifting = Findings.togetherText(days, date)?.also { out += it }
            val short = !cut && Insights.shortNight(day, p.sleepNeedH)
            if (cut) out += "The band stopped recording around ${clock(day[Metric.WAKE] ?: 0.0)}, so you may have slept longer."
            else if (p.sleepNeedH - sleep > .5) out += "That is ${hm(p.sleepNeedH - sleep)} less than your need."
            if (drifting != null) recovery?.let { out += "Recovery is ${it.value}." }
            else recovery?.let { out += "Recovery is ${it.value}: " + when { it.value < 34 -> "take it easier today."; unwell -> "but you don't feel well, so take it easier today."; short -> "but you slept very little, so keep today light."; it.value >= 67 -> "ready for a harder day."; else -> "normal for you, so train as planned." } }
            val odd = listOf(Metric.RHR, Metric.HRV, Metric.RESP, Metric.SKIN_TEMP).mapNotNull { m ->
                val v = day[m] ?: return@mapNotNull null; val u = Insights.usual(days, m, date) ?: return@mapNotNull null
                val name = m.label.substringBefore(" (").let { if (m == Metric.HRV) it else it.lowercase() }
                val side = Insights.side(m, v, u); if (side > 0) "Your $name (${m.show(v)}) is above your usual range." else if (side < 0) "Your $name (${m.show(v)}) is below your usual range." else null
            }
            if (drifting == null) out += odd.take(2)
            out += Findings.morning(days, p.sleepNeedH, date)
            target?.takeIf { it.low > 0 && it.minutes > 3 && drifting == null && !unwell }?.let { out += "Aim for an effort of ${it.low} to ${it.high} today, about ${it.minutes} minutes near ${it.bpm} bpm." }
        } else {
            day[Metric.STEPS]?.let { s -> out += "You have walked ${steps(s)} steps today" + if (s < Goals.steps) ", ${steps(Goals.steps - s)} short of ${steps(Goals.steps.toDouble())}." else ", past ${steps(Goals.steps.toDouble())}." }
            Scoring.effort(day)?.let { e -> out += "Effort is ${e.value} so far" + (target?.let { if (it.low <= 0 || unwell) (if (e.value > it.high) ", more than the ${it.high} that suits a light day." else ", fine for a light day.") else if (e.value < it.low) ", under today's target of ${it.low} to ${it.high}." else if (e.value > it.high) ", above today's target of ${it.low} to ${it.high}." else ", inside today's target." } ?: ".") }
            if (out.isEmpty() && bed == null) return emptyList()
            bed?.let { out += if (Insights.tooLate(it, now)) "Try to sleep as soon as you can." else "Try to be asleep by ${clock(it)}." }
            debt?.takeIf { it.hours >= 1 }?.let { out += "You are ${hm(it.hours)} behind on sleep over ${it.nights} nights." }
        }
        return out
    }

    private val EASY = Regex("go easy|take it easier|keep today light|light day"); private val PUSH = Regex("\\b(hard|harder|push|intense|workout|train|training|challenge|charged)\\b", RegexOption.IGNORE_CASE)
    private val SICK = Regex("\\b(sick|ill|flu|fever|virus|a cold)\\b", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("\\d+(?:[.:,]\\d+)*")
    private val MEASURED = Regex("(\\d+(?:[.:,]\\d+)*)\\s*(%|[A-Za-z]+)")
    /** Numbers written as words can't be checked, so they aren't taken. */
    private val SPELLED = Regex("\\b(two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|\\w+teen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand|one (?=hour|minute|night|day|week|step|point|percent))\\b", RegexOption.IGNORE_CASE)
    /** A score and its number: "recovery is 58", but not "recovery after 7 hours". */
    private val SCORED = Regex("\\b(recovery|sleep score|effort)\\b[^\\d.,;]{0,25}(\\d+)(?![\\d.:,]*\\d|\\s*(?:h|hours?|hrs?|mins?|minutes?|bpm|ms|steps?|nights?|days?|weeks?|am|pm)\\b)", RegexOption.IGNORE_CASE)
    private val HOURS = Regex("\\d+ h (\\d\\d)\\b")
    private val UNITS = mapOf("h" to "h", "hour" to "h", "hours" to "h", "hr" to "h", "hrs" to "h", "min" to "min", "mins" to "min", "minute" to "min", "minutes" to "min", "%" to "%", "percent" to "%", "bpm" to "bpm", "beats" to "bpm",
        "ms" to "ms", "step" to "steps", "steps" to "steps", "point" to "points", "points" to "points", "am" to "am", "pm" to "pm", "night" to "nights", "nights" to "nights", "day" to "days", "days" to "days", "week" to "weeks", "weeks" to "weeks")
    /**
     * The model may only repeat numbers it was given, each with the unit it was given: small models like to turn a sleep score of 71 into
     * "71 hours". It must speak to you, not as you, and stay away from medical talk.
     */
    fun acceptable(text: String, facts: List<String>): Boolean {
        fun nums(s: String) = NUMBER.findAll(s).map { it.value.replace(",", "") }.toSet()
        fun units(s: String) = MEASURED.findAll(s).mapNotNull { m -> UNITS[m.groupValues[2].lowercase()]?.let { m.groupValues[1].replace(",", "") to it } }.toSet()
        fun scores(s: String) = SCORED.findAll(s).map { it.groupValues[1].lowercase() to it.groupValues[2] }.toSet()
        // "6 h 40" may also be told as "6 hours 40 minutes".
        val all = facts.joinToString(" "); val known = units(all) + HOURS.findAll(all).map { it.groupValues[1] to "min" }
        // Small models like to cheer people on, also when the facts say to rest.
        if (EASY.containsMatchIn(all) && PUSH.containsMatchIn(text) || SICK.containsMatchIn(text)) return false
        return text.length in 30..600 && nums(all).containsAll(nums(text)) && known.containsAll(units(text)) && scores(all).containsAll(scores(text)) && !SPELLED.containsMatchIn(text) && !Regex("\\b(I|I'm|I've|my|me)\\b").containsMatchIn(text.replace('’', '\'')) &&
            listOf("doctor", "diagnos", "disease", "illness", "medical", "medication", "disorder", "infection").none { text.contains(it, ignoreCase = true) }
    }

    fun prompt(facts: List<String>, slot: Slot) = "You write a short " + (if (slot == Slot.MORNING) "good-morning" else "evening") + " note in a fitness app.\n" +
        "Facts:\n" + facts.joinToString("\n") { "- $it" } + "\n\nWrite 2 or 3 short, warm, simple sentences to the person, then one practical tip for " + (if (slot == Slot.MORNING) "today" else "tonight") + ". " +
        "Use only these facts. Do not add any other numbers, and write numbers as digits exactly as given. Do not mention health conditions, causes or medicine. Plain text, no headings, no emoji."

    /** Asks the models you allow, in order. Null when none gives an answer that is safe to show. Only while the app is open. */
    suspend fun write(c: Context, facts: List<String>, slot: Slot, busy: () -> Unit): String? =
        LocalAi.order(LocalAi.writer(c)).firstNotNullOfOrNull { w ->
            if (w == LocalAi.Writer.FILE) LocalAi.ask(c, prompt(facts, slot))?.takeIf { acceptable(it, facts) }
            else try { nano(facts, slot, busy) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { null }
        }
    /** Whether this phone comes with Gemini Nano: true, false, or null when it could be fetched by the phone. */
    suspend fun nanoReady(): Boolean? = try { Generation.getClient().let { m -> try { when (m.checkStatus()) { FeatureStatus.AVAILABLE -> true; FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> null; else -> false } } finally { m.close() } } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { false }
    private suspend fun nano(facts: List<String>, slot: Slot, busy: () -> Unit): String? {
        val model = Generation.getClient()
        try {
            when (model.checkStatus()) {
                FeatureStatus.AVAILABLE -> Unit
                FeatureStatus.DOWNLOADABLE -> { busy(); var ok = false; model.download().collect { if (it is DownloadStatus.DownloadCompleted) ok = true }; if (!ok) return null }
                else -> return null
            }
            return model.generateContent(prompt(facts, slot)).candidates.firstOrNull()?.text?.trim()?.replace("**", "")?.takeIf { acceptable(it, facts) }
        } finally { model.close() }
    }

    // ---- Remembering and notifying -------------------------------------------------------

    private fun prefs(c: Context) = c.getSharedPreferences("coach", Context.MODE_PRIVATE)
    /** Keyed by the facts, so a new reading gets a new note. */
    fun saved(c: Context, facts: List<String>): String? = prefs(c).let { if (it.getInt("facts", 0) == facts.hashCode()) it.getString("text", null) else null }
    fun save(c: Context, facts: List<String>, text: String) = prefs(c).edit().putInt("facts", facts.hashCode()).putString("text", text).apply()
    fun forget(c: Context) = prefs(c).edit().remove("facts").remove("text").apply()
    fun clear(c: Context) { prefs(c).edit().clear().apply(); alarms(c).let { am -> Slot.entries.forEach { am.cancel(intent(c, it)) } } }

    fun allowed(c: Context) = (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) && c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    /** Half an hour after waking, an hour when that was before 7. */
    fun stillNight(wake: Double?, now: java.time.LocalTime) = if (wake == null) now.hour < 7 else now.hour + now.minute / 60.0 < wake + if (now.hour < 7) 1.0 else .5
    /** Once per slot per day. */
    fun notify(c: Context, days: Days, p: Profile, slot: Slot, date: LocalDate = LocalDate.now(), battery: Int? = null, cut: Boolean = false) {
        if (!allowed(c) || prefs(c).getString("sent_$slot", null) == date.toString()) return
        val low = battery?.takeIf { slot == Slot.EVENING && it <= 25 && Nudge.on(c, Nudge.Kind.CHARGE) && Nudge.sent(c, Nudge.Kind.CHARGE) != date.toString() }?.let { "Your band's battery is at $it%. Charge it before bed." }
        Goals.load(c)
        val facts = (listOfNotNull(low) + facts(days, p, date, slot, unwell = unwell(DayLog(c), Journal(c), date), cut = cut).take(3)).ifEmpty { return } // the battery line must not push out the bedtime
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("insights", "Daily insights", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val text = facts.joinToString(" ")
        nm.notify(slot.ordinal + 1, Notification.Builder(c, "insights").setSmallIcon(R.drawable.ic_note).setContentTitle(slot.title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).build())
        prefs(c).edit().putString("sent_$slot", date.toString()).apply()
    }

    private fun alarms(c: Context) = c.getSystemService(AlarmManager::class.java)
    private fun intent(c: Context, s: Slot) = PendingIntent.getBroadcast(c, s.ordinal, Intent(c, CoachAlarm::class.java).setAction(s.name), PendingIntent.FLAG_IMMUTABLE)
    /** 7:00 for a morning read and 20:15 for the evening note, so it lands before 9 pm. Repeating this only resets the same two alarms. */
    fun schedule(c: Context) = Slot.entries.forEach { s ->
        val now = LocalDateTime.now(); val at = LocalDate.now().atTime(if (s == Slot.MORNING) 7 else 20, if (s == Slot.MORNING) 0 else 15)
        alarms(c).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, (if (at > now) at else at.plusDays(1)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), intent(c, s))
    }
}

/** Starts a fresh band read; the job sends the note when it finishes. */
class CoachAlarm : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { Coach.schedule(c); RepJob.now(c, evening = i.action == Coach.Slot.EVENING.name) }
}
