package com.repvitals

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/** Targets you choose yourself. */
object Goals {
    /** 7,000 is also the reference the body-age estimate uses. */
    var steps by mutableIntStateOf(7000); private set
    var water by mutableIntStateOf(2000); private set
    private fun prefs(c: Context) = c.getSharedPreferences("goals", Context.MODE_PRIVATE)
    fun load(c: Context) { steps = prefs(c).getInt("steps", 7000); water = prefs(c).getInt("water", 2000) }
    fun pickSteps(c: Context, n: Int) { prefs(c).edit().putInt("steps", n).apply(); steps = n }
    fun pickWater(c: Context, n: Int) { prefs(c).edit().putInt("water", n).apply(); water = n }
    fun clear(c: Context) { prefs(c).edit().clear().apply(); load(c) }

    /** Days in a row at the goal. An unfinished [today] adds to the run but never breaks it. */
    fun streak(days: Days, today: LocalDate, goal: Int): Int {
        fun met(d: LocalDate) = (days[d]?.get(Metric.STEPS) ?: 0.0) >= goal
        var d = if (met(today)) today else today.minusDays(1); var n = 0
        while (met(d)) { n++; d = d.minusDays(1) }
        return n
    }
}

/** What you drank, in millilitres, one list per day. Kept on the phone and never part of a score. */
class Water(private val file: File) {
    constructor(c: Context) : this(File(c.filesDir, "user/water.json"))
    var days by mutableStateOf<Map<LocalDate, List<Int>>>(emptyMap()); private set
    init { load() }
    fun load() { days = emptyMap(); runCatching { if (file.exists()) JSONObject(file.readText()).let { o -> days = o.keys().asSequence().associate { k -> LocalDate.parse(k) to o.getJSONArray(k).let { a -> List(a.length()) { a.getInt(it) } } } } } }
    fun total(d: LocalDate) = days[d].orEmpty().sum()
    fun add(d: LocalDate, ml: Int) { if (ml in 1..3000 && total(d) + ml <= 15_000) put(d, days[d].orEmpty() + ml) }
    fun undo(d: LocalDate) = put(d, days[d].orEmpty().dropLast(1))
    fun clear() { days = emptyMap(); file.delete() }
    private fun put(d: LocalDate, l: List<Int>) {
        days = if (l.isEmpty()) days - d else days + (d to l)
        file.parentFile!!.mkdirs(); val tmp = File(file.path + ".tmp")
        tmp.writeText(JSONObject().also { o -> days.forEach { (k, v) -> o.put(k.toString(), org.json.JSONArray(v)) } }.toString())
        java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
}
