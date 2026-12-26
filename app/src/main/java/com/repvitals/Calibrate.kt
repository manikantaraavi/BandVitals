package com.repvitals

import android.content.Context
import java.time.LocalDate
import kotlin.math.abs

/**
 * Keeps the band's own readings on the same scale as the imported NoiseFit ones, so a baseline never mixes two definitions.
 * Learned only from nights that both have, and kept once those nights are gone.
 */
data class Calibrate(val rhr: Double = 0.0, val hrvSeries: Int? = null, val words: List<String> = emptyList()) {
    fun apply(all: List<RepProtocol.Series>, read: Days, history: Days): Days = read.mapValues { (d, m) ->
        val hrv = if (hrvSeries == null || Metric.HRV in history[d].orEmpty()) null else night(all, hrvSeries, d, m, history)
        m.mapValues { (k, v) -> if (k == Metric.RHR) v + rhr else v } + (if (hrv != null) mapOf(Metric.HRV to hrv) else emptyMap())
    }

    companion object {
        private fun night(all: List<RepProtocol.Series>, series: Int, d: LocalDate, m: Map<Metric, Double>, history: Days): Double? {
            val w = listOf(m, history[d].orEmpty()).firstOrNull { Metric.BED in it && Metric.WAKE in it } ?: return null
            val from = d.atStartOfDay().plusSeconds((w.getValue(Metric.BED) * 3600).toLong()); val to = d.atStartOfDay().plusSeconds((w.getValue(Metric.WAKE) * 3600).toLong())
            return all.filter { it.metric == series }.flatMap { RepProtocol.slots(it) }.filter { it.first >= from && it.first <= to && it.second in 5..250 }.map { it.second.toDouble() }.takeIf { it.size >= 4 }?.average()
        }

        /** [old] stays in force for whatever too few shared nights can settle. */
        fun learn(all: List<RepProtocol.Series>, read: Days, history: Days, old: Calibrate = Calibrate()): Calibrate {
            val words = mutableListOf<String>()
            val gaps = read.mapNotNull { (d, m) -> history[d]?.get(Metric.RHR)?.let { h -> m[Metric.RHR]?.let { h - it } } }
            val shift = if (gaps.size >= 3) Insights.median(gaps).coerceIn(-10.0, 10.0) else old.rhr
            if (gaps.size >= 3) words += "Resting heart rate matched to NoiseFit on ${gaps.size} nights: ${if (shift >= 0) "+" else "−"}${abs(shift).f(1)} bpm"
            var pick = old.hrvSeries
            for ((s, name) in listOf(RepProtocol.M_27 to "Series 27")) {
                val pairs = read.mapNotNull { (d, m) -> history[d]?.get(Metric.HRV)?.let { h -> night(all, s, d, m, history)?.let { h to it } } }
                if (pairs.size < 3) { words += "$name against NoiseFit's HRV: only ${pairs.size} shared nights"; continue }
                val mean = pairs.map { it.first }.average(); val off = pairs.map { (h, b) -> abs(h - b) / h }.average(); val flat = pairs.map { abs(it.first - mean) / it.first }.average()
                // Being close isn't enough: it must follow the nightly ups and downs better than one fixed number would.
                val same = pairs.size >= 5 && off <= .06 && off < .6 * flat
                words += "$name against NoiseFit's HRV: ${(off * 100).f(0)}% apart over ${pairs.size} nights, ${if (same) "used as HRV" else "not used"}"
                if (same) { pick = s; break } else if (pick == s && pairs.size >= 5) pick = null
            }
            return Calibrate(shift, pick, words)
        }

        /** The band's daily readings, put on the same scale as the imported ones. */
        fun days(c: Context, all: List<RepProtocol.Series>, s: Saved, from: LocalDate): Pair<Days, List<String>> {
            val look = c.getSharedPreferences("calibration", Context.MODE_PRIVATE); val read = RepProtocol.daily(all, s.profile, skip = DayLog(c).data.skipped, known = s.merged()).filterKeys { it >= from } // the day before is only there to complete the first night
            // NoiseFit's HRV reaches the app by import or through Health Connect.
            val known = (s.history.keys + s.synced.keys).associateWith { d -> s.history[d].orEmpty().let { h -> if (Metric.HRV in h) h else h + s.synced[d].orEmpty().filterKeys { it == Metric.HRV } } }
            val cal = learn(all, read, known, Calibrate(look.getFloat("rhr", 0f).toDouble(), look.getInt("hrv", -1).takeIf { it >= 0 }))
            look.edit().putFloat("rhr", cal.rhr.toFloat()).putInt("hrv", cal.hrvSeries ?: -1).apply()
            return cal.apply(all, read, known) to cal.words
        }
        fun clear(c: Context) = c.getSharedPreferences("calibration", Context.MODE_PRIVATE).edit().clear().apply()
    }
}
