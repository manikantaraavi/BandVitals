package com.repvitals

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.sqrt

/** Things of the day that may show in the night after it. */
enum class Habit(val word: String) { COFFEE("Late coffee"), MEAL("Late meal"), STRESS("Stressful day"), DRINK("Alcohol"), SCREEN("Screen in bed"), TRAIN("Late workout"), TRAVEL("Travel"), UNWELL("Felt unwell") }

/** What you tapped in, one set per day. An empty set is a day you marked as "none of these", which is worth as much as a tag. Never part of a score. */
class Journal(private val file: File) {
    constructor(c: Context) : this(File(c.filesDir, "user/journal.json"))
    var days by mutableStateOf<Map<LocalDate, Set<Habit>>>(emptyMap()); private set
    init { load() }
    fun load() { days = runCatching { if (file.exists()) parse(file.readText()) else emptyMap() }.getOrDefault(emptyMap()) }
    fun toggle(d: LocalDate, t: Habit) { val now = days[d].orEmpty(); val next = if (t in now) now - t else now + t; put(if (next.isEmpty()) days - d else days + (d to next)) }
    fun none(d: LocalDate) = put(if (days[d]?.isEmpty() == true) days - d else days + (d to emptySet()))
    fun clear() { days = emptyMap(); file.delete() }
    private fun put(m: Map<LocalDate, Set<Habit>>) {
        days = m; file.parentFile!!.mkdirs(); val tmp = File(file.path + ".tmp")
        tmp.writeText(JSONObject().also { o -> m.forEach { (k, v) -> o.put(k.toString(), JSONArray(v.map { it.name })) } }.toString())
        java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    /** How the nights after a tag compare with the other nights you logged. [clear] only when the gap stands out from the usual ups and downs. */
    data class Effect(val tag: Habit, val with: Double, val without: Double, val nights: Int, val others: Int, val clear: Boolean)
    companion object {
        const val NEEDED = 5
        /** The day a tap belongs to: before 4 am the evening isn't over yet, so it is still the day before. */
        fun dayOf(shown: LocalDate, now: java.time.LocalDateTime) = if (shown == now.toLocalDate() && now.hour < 4) shown.minusDays(1) else shown
        fun parse(s: String): Map<LocalDate, Set<Habit>> = JSONObject(s).let { o -> o.keys().asSequence().associate { k ->
            LocalDate.parse(k) to o.getJSONArray(k).let { a -> (0 until a.length()).mapNotNull { i -> Habit.entries.firstOrNull { it.name == a.getString(i) } }.toSet() } } }

        /** The day's tags against the sleep score of the next morning. Days you didn't log count for neither side. */
        fun effects(log: Map<LocalDate, Set<Habit>>, sleep: (LocalDate) -> Int?): List<Effect> {
            val nights = log.mapNotNull { (d, t) -> sleep(d.plusDays(1))?.let { t to it.toDouble() } }
            return Habit.entries.mapNotNull { t ->
                val (a, b) = nights.partition { t in it.first }.let { (x, y) -> x.map { it.second } to y.map { it.second } }
                if (a.size < NEEDED || b.size < NEEDED) return@mapNotNull null
                fun spread(v: List<Double>) = v.average().let { m -> v.sumOf { (it - m) * (it - m) } / (v.size - 1) }
                val gap = a.average() - b.average(); val noise = sqrt(spread(a) / a.size + spread(b) / b.size)
                Effect(t, a.average(), b.average(), a.size, b.size, abs(gap) >= 4 && abs(gap) > 2 * noise)
            }.sortedByDescending { abs(it.with - it.without) }
        }
        fun words(e: Effect) = if (!e.clear) "No clear difference so far" else "${abs(e.with - e.without).f(0)} points ${if (e.with < e.without) "lower" else "higher"} than your other nights"
    }
}
