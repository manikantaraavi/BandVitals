package com.repvitals

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/** How you felt each morning (1 to 5), and stretches of raised pulse that you said were no workout. */
class DayLog(private val file: File) {
    constructor(c: Context) : this(File(c.filesDir, "user/daylog.json"))
    data class Span(val from: LocalDateTime, val to: LocalDateTime) {
        fun covers(a: LocalDateTime, b: LocalDateTime): Boolean { val s = maxOf(a, from); val e = minOf(b, to); return s < e && Duration.between(s, e).seconds * 2 >= Duration.between(a, b).seconds }
    }
    data class Data(val feel: Map<LocalDate, Int> = emptyMap(), val skipped: List<Span> = emptyList())
    var data by mutableStateOf(Data()); private set
    init { load() }
    fun load() { data = runCatching { if (file.exists()) parse(file.readText()) else Data() }.getOrDefault(Data()) }
    /** Tapping the same answer again takes it back. */
    fun feel(d: LocalDate, n: Int) { if (n in 1..5) put(data.copy(feel = if (data.feel[d] == n) data.feel - d else data.feel + (d to n))) }
    fun isSkipped(a: LocalDateTime, b: LocalDateTime) = data.skipped.any { it.covers(a, b) }
    fun skip(a: LocalDateTime, b: LocalDateTime) { if (a < b && !isSkipped(a, b)) put(data.copy(skipped = data.skipped + Span(a, b))) }
    fun count(a: LocalDateTime, b: LocalDateTime) = put(data.copy(skipped = data.skipped.filterNot { it.covers(a, b) }))
    fun clear() { data = Data(); file.delete() }
    private fun put(d: Data) {
        data = d; file.parentFile!!.mkdirs(); val tmp = File(file.path + ".tmp")
        tmp.writeText(JSONObject().put("feel", JSONObject().also { o -> d.feel.forEach { (k, v) -> o.put(k.toString(), v) } }).put("skipped", JSONArray(d.skipped.map { JSONArray(listOf(it.from.toString(), it.to.toString())) })).toString())
        java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    /** What your recovery score was on good and on bad mornings. */
    data class Match(val good: Double, val bad: Double) { val fits get() = good - bad >= 8 }
    companion object {
        val WORDS = listOf("Awful", "Tired", "Okay", "Good", "Great")
        const val NEEDED = 4
        fun parse(s: String): Data { val o = JSONObject(s); val f = o.optJSONObject("feel") ?: JSONObject(); val k = o.optJSONArray("skipped") ?: JSONArray()
            return Data(f.keys().asSequence().associate { LocalDate.parse(it) to f.getInt(it) }.filterValues { it in 1..5 }, (0 until k.length()).map { i -> k.getJSONArray(i).let { Span(LocalDateTime.parse(it.getString(0)), LocalDateTime.parse(it.getString(1))) } }.filter { it.from < it.to }) }
        fun match(feel: Map<LocalDate, Int>, score: (LocalDate) -> Int?): Match? {
            val l = feel.mapNotNull { (d, n) -> score(d)?.let { n to it } }; val good = l.filter { it.first >= 4 }.map { it.second }; val bad = l.filter { it.first <= 2 }.map { it.second }
            return if (good.size < NEEDED || bad.size < NEEDED) null else Match(good.average(), bad.average())
        }
        /** Said only when the score and you clearly disagree. */
        fun clash(feel: Int?, score: Int?) = if (feel == null || score == null) null else if (feel >= 4 && score < 34) "Your score is low but you feel good. A score can be wrong, so go by how you feel and start easy."
            else if (feel <= 2 && score >= 67) "Your score is high but you don't feel well. Trust that, and take it easier today." else null
    }
}

/** Asked once a morning. It never changes a score. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FeelCard(vm: MainViewModel, date: LocalDate, score: Int?, scoreOn: (LocalDate) -> Int?) {
    val feel = vm.dayLog.data.feel; val match = remember(feel, score) { DayLog.match(feel, scoreOn) }
    Panel("How do you feel today?") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { PillItems((1..5).toList(), feel[date], { DayLog.WORDS[it - 1] }) { vm.dayLog.feel(date, it) } }
        DayLog.clash(feel[date], score)?.let { Note(it) }
        if (match != null) { Line("Recovery on good mornings", match.good.f(0)); Line("Recovery on bad mornings", match.bad.f(0)); Note(if (match.fits) "The score fits how you feel." else "So far the score doesn't follow how you feel, so go by how you feel.", Muted) }
        else if (feel[date] != null) Note("After ${DayLog.NEEDED} good and ${DayLog.NEEDED} bad mornings you'll see if your recovery score fits how you feel. Your answer never changes a score.", Muted)
    }
}

/** One stretch of raised pulse, with the way to say it was no workout. [on]: it can still be worked out again. */
@Composable
internal fun Workout(vm: MainViewModel, name: String, right: String, sub: String?, from: LocalDateTime, minutes: Int, on: Boolean) {
    val to = from.plusMinutes(minutes.toLong()); val off = vm.dayLog.isSkipped(from, to)
    Column { Line(name, if (off) "Not counted" else right, sub); if (on) Link(if (off) "Count it again" else "Not a workout") { vm.countWorkout(from, to, off) } }
}

/** The phone's own clock app keeps the alarm, so it rings even when this app is closed. */
object SilentAlarm {
    fun intent(wake: Double): Intent { val m = Math.floorMod(Math.round(wake * 60).toInt(), 1440)
        return Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, m / 60).putExtra(AlarmClock.EXTRA_MINUTES, m % 60).putExtra(AlarmClock.EXTRA_VIBRATE, true).putExtra(AlarmClock.EXTRA_RINGTONE, AlarmClock.VALUE_RINGTONE_SILENT)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "BandVitals").putExtra(AlarmClock.EXTRA_SKIP_UI, false) }
    fun set(c: Context, wake: Double) = runCatching { c.startActivity(intent(wake)) }.isSuccess
}
