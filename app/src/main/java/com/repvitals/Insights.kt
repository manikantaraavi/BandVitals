package com.repvitals

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/** Plain rules on top of the scores. Each returns null until there is enough data to mean something. */
object Insights {
    private fun values(days: Days, m: Metric, from: LocalDate, to: LocalDate) = days.filterKeys { it in from..to }.values.mapNotNull { it[m] }
    fun median(v: List<Double>) = v.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

    private val FLOOR = mapOf(Metric.RHR to 1.5, Metric.HRV to 4.0, Metric.RESP to .5, Metric.SKIN_TEMP to .3, Metric.SPO2 to 1.0)
    /** Your usual range from the 30 days before [date]. Needs 10 readings. */
    fun usual(days: Days, m: Metric, date: LocalDate): ClosedFloatingPointRange<Double>? {
        val v = values(days, m, date.minusDays(30), date.minusDays(1))
        if (v.size < 10) return null
        val mid = median(v)
        val w = 2 * maxOf(1.4826 * median(v.map { abs(it - mid) }), FLOOR[m] ?: 0.0)
        return (mid - w)..(mid + w)
    }

    data class Debt(val hours: Double, val nights: Int, val target: Double)
    fun sleepDebt(days: Days, need: Double, date: LocalDate): Debt? {
        val v = (6L downTo 0L).mapNotNull { i -> days[date.minusDays(i)]?.let { d -> d[Metric.SLEEP]?.let { it + (d[Metric.NAP] ?: 0.0) } } }
        if (v.size < 5) return null
        // One long night can pay back at most an hour.
        val debt = v.sumOf { maxOf(need - it, -1.0) }.coerceAtLeast(0.0)
        return Debt(debt, v.size, need + minOf(1.0, debt / 4))
    }

    /** Hours after midnight (negative: before) to be asleep, for your usual wake time. */
    fun bedtime(days: Days, target: Double, date: LocalDate): Double? {
        val r = days.filterKeys { it in date.minusDays(13)..date }.values
        val wake = r.mapNotNull { it[Metric.WAKE] }
        if (wake.size < 5) return null
        val eff = r.mapNotNull { d -> d[Metric.AWAKE]?.let { a -> d[Metric.SLEEP]?.let { it / (it + a) } } }
        return median(wake) - target / (if (eff.size >= 5) median(eff).coerceIn(.6, 1.0) else .9)
    }

    /** Average minutes your bedtime moves from its middle over 14 nights. */
    fun bedtimeSwing(days: Days, date: LocalDate): Double? {
        val v = values(days, Metric.BED, date.minusDays(13), date)
        if (v.size < 5) return null
        val mid = median(v)
        return v.map { abs(it - mid) }.average() * 60
    }

    data class Target(val low: Int, val high: Int, val minutes: Int, val bpm: Int)
    fun effortTarget(days: Days, p: Profile, date: LocalDate, recovery: Int?): Target? {
        recovery ?: return null
        // Several vitals leaning towards strain ask for a light day, whatever the score says.
        val easy = Findings.together(days, date) != null
        val past = values(days, Metric.TRIMP, date.minusDays(28), date.minusDays(1)).map { 100 * (1 - exp(-it / 120)) }
        if (past.size < 14) return null
        val (a, b) = when { easy || recovery < 34 -> .1 to .35; recovery >= 67 -> .6 to .9; else -> .35 to .65 }
        val lo = percentile(past, a); val hi = percentile(past, b)
        val left = (-120 * ln(1 - minOf(lo, 99.0) / 100) - (days[date]?.get(Metric.TRIMP) ?: 0.0)).coerceAtLeast(0.0)
        val (k, e) = if (p.male) .64 to 1.92 else .86 to 1.67
        val rest = days[date]?.get(Metric.RHR) ?: 60.0
        return Target(lo.toInt(), hi.toInt(), (left / (.55 * k * exp(.55 * e))).toInt(), (rest + .55 * (p.maxHr(date) - rest)).toInt())
    }

    /** Last week's load against the three weeks before it. */
    fun loadRatio(days: Days, date: LocalDate): Double? {
        val now = values(days, Metric.TRIMP, date.minusDays(7), date.minusDays(1)); val base = values(days, Metric.TRIMP, date.minusDays(28), date.minusDays(8))
        return if (now.size < 5 || base.size < 14 || base.average() <= 0) null else now.average() / base.average()
    }

    data class Change(val metric: Metric, val now: Double, val before: Double, val notable: Boolean)
    fun week(days: Days, date: LocalDate): List<Change> = listOf(Metric.SLEEP, Metric.RHR, Metric.HRV, Metric.STEPS, Metric.TRIMP).mapNotNull { m ->
        val a = values(days, m, date.minusDays(7), date.minusDays(1)); val b = values(days, m, date.minusDays(14), date.minusDays(8))
        if (a.size < 4 || b.size < 4) return@mapNotNull null
        val all = values(days, m, date.minusDays(28), date.minusDays(1)); val mean = all.average()
        Change(m, a.average(), b.average(), abs(a.average() - b.average()) > .5 * sqrt(all.sumOf { (it - mean) * (it - mean) } / all.size))
    }

    /** Resting heart rate after longer and shorter nights: a pattern seen together, not a cause. */
    fun sleepPattern(days: Days, need: Double): Pair<Double, Double>? {
        val v = days.values.mapNotNull { d -> d[Metric.SLEEP]?.let { s -> d[Metric.RHR]?.let { s to it } } }
        val (long, short) = v.partition { it.first >= need - .5 }
        if (long.size < 8 || short.size < 8) return null
        val a = long.map { it.second }.average(); val b = short.map { it.second }.average()
        return if (abs(a - b) >= 1) a to b else null
    }

    /** Years the estimate moved in 14 days, only when both dates rest on the same factors. */
    fun ageDirection(days: Days, p: Profile, date: LocalDate): Double? {
        val a = Scoring.bioAge(days, p, date) ?: return null; val b = Scoring.bioAge(days, p, date.minusDays(14)) ?: return null
        return if (a.factors.map { it.name } == b.factors.map { it.name }) (a.biological - a.actual) - (b.biological - b.actual) else null
    }
}
