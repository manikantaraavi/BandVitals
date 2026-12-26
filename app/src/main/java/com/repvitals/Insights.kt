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

    /** Hours from [b] to [a] round the clock, -12 to 12. */
    fun apart(a: Double, b: Double) = ((a - b) % 24 + 36) % 24 - 12
    /** The middle bedtime. Values are first lined up round the most central one, so 11 pm and 1 am, or a day sleeper's hours, never look a day apart. */
    fun usualBed(v: List<Double>): Double { val c = v.sorted().minBy { x -> v.sumOf { abs(apart(it, x)) } }; return median(v.map { c + apart(it, c) }) }
    /** A morning check is for lying still: after a workout the pulse would be saved as a resting one. */
    fun lyingStill(bpm: List<Double>, rest: Double, max: Double) = bpm.isNotEmpty() && bpm.average() < rest + .25 * (max - rest)
    /** Your resting heart rate that day, else the middle of the 30 days before, else 60. */
    fun restFor(days: Days, d: LocalDate): Double = days[d]?.get(Metric.RHR) ?: values(days, Metric.RHR, d.minusDays(30), d.minusDays(1)).takeIf { it.size >= 3 }?.let(::median) ?: 60.0
    /** Days to judge the resting pulse by: what you typed or shared, and fresh nights where nothing else is known. */
    fun rests(fresh: Days, known: Days): Days = (fresh.keys + known.keys).associateWith { d -> (known[d]?.get(Metric.RHR) ?: fresh[d]?.get(Metric.RHR))?.let { mapOf(Metric.RHR to it) }.orEmpty() }
    /** 1 above your usual range, -1 below, 0 inside. By the numbers as shown, so the page never says two things about one reading. */
    fun side(m: Metric, v: Double, u: ClosedFloatingPointRange<Double>): Int { fun r(x: Double) = x.f(m.decimals).toDouble()
        return if (r(v) > r(u.endInclusive) && m != Metric.SPO2) 1 else if (r(v) < r(u.start)) -1 else 0 }
    /** Too little sleep for a hard day, naps included, whatever the score says. The share is this app's own choice. */
    fun shortNight(day: Map<Metric, Double>, need: Double) = day[Metric.SLEEP]?.let { it + (day[Metric.NAP] ?: 0.0) < .6 * need } == true
    /** Minutes of raised pulse in the 7 days up to [d], in stretches of 10 minutes or more after waking: from 40% of the way to your highest pulse, and double from 60%. */
    fun activeWeek(pulse: Map<LocalDate, List<Double?>>, days: Days, p: Profile, d: LocalDate): Int? {
        val l = (0L..6L).map { d.minusDays(it) }.filter { it in pulse }; if (l.size < 4) return null
        return l.sumOf { x -> val rest = restFor(days, x); val top = p.maxHr(x); val bins = pulse.getValue(x)
            fun share(i: Int) = bins[i]?.let { (it - rest) / (top - rest) } ?: 0.0
            val on = bins.indices.filter { it / 12.0 >= (days[x]?.get(Metric.WAKE) ?: 0.0) && share(it) >= .4 }
            on.filter { it - 1 in on || it + 1 in on }.sumOf { if (share(it) >= .6) 10 else 5 } }
    }
    /** True once tonight's [bed] has gone by. After 4 am the next night is meant. */
    fun tooLate(bed: Double, now: java.time.LocalTime = java.time.LocalTime.now()) = (now.hour + now.minute / 60.0).let { if (it < 4) it else it - 24 } >= bed

    private val FLOOR = mapOf(Metric.RHR to 1.5, Metric.HRV to 4.0, Metric.RESP to .5, Metric.SKIN_TEMP to .3, Metric.SPO2 to 1.0)
    /** Your usual range from the 30 days before [date]. Needs 10 readings. */
    fun usual(days: Days, m: Metric, date: LocalDate): ClosedFloatingPointRange<Double>? {
        val v = values(days, m, date.minusDays(30), date.minusDays(1))
        if (v.size < 10) return null
        val mid = median(v)
        // A fixed 4 ms would be far too wide for someone whose HRV is usually 20.
        val w = 2 * maxOf(1.4826 * median(v.map { abs(it - mid) }), if (m == Metric.HRV) minOf(4.0, .08 * mid) else FLOOR[m] ?: 0.0)
        return (mid - w)..(if (m == Metric.SPO2) minOf(mid + w, 100.0) else mid + w)
    }

    data class Debt(val hours: Double, val nights: Int, val target: Double)
    fun sleepDebt(days: Days, need: Double, date: LocalDate): Debt? {
        val v = (6L downTo 0L).mapNotNull { i -> days[date.minusDays(i)]?.let { d -> d[Metric.SLEEP]?.let { it + (d[Metric.NAP] ?: 0.0) } } }
        if (v.size < 5) return null
        // One long night can pay back at most an hour.
        val debt = v.sumOf { maxOf(need - it, -1.0) }.coerceAtLeast(0.0)
        return Debt(debt, v.size, need + minOf(1.0, debt / 4))
    }

    /** Tonight's sleep: your [base] need, plus a little for lost sleep and a hard day, less today's nap. Hours; [bed] and [wake] are hours after midnight. */
    data class Tonight(val base: Double, val debt: Double, val effort: Double, val nap: Double, val bed: Double?, val wake: Double?, val behind: Debt?) { val need get() = base + debt + effort - nap }
    /** How much a hard day or a nap should change a night isn't settled, so both stay small: up to 30 minutes more, up to an hour less, never under 7 hours. */
    fun tonight(days: Days, need: Double, date: LocalDate): Tonight {
        fun five(h: Double) = Math.round(h * 12) / 12.0
        val day = days[date].orEmpty(); val napped = (day[Metric.NAP] ?: 0.0) + (days[date.plusDays(1)]?.get(Metric.NAP) ?: 0.0)
        // Today's nap comes off below, so it must not shrink the debt as well.
        val behind = sleepDebt(days + (date to (day - Metric.NAP)), need, date); val debt = five((behind?.target ?: need) - need)
        val past = values(days, Metric.TRIMP, date.minusDays(28), date.minusDays(1)); val load = day[Metric.TRIMP] ?: 0.0
        val hard = if (past.size < 10 || load < 60) 0.0 else five(.5 * (load / maxOf(median(past), 30.0) - 1).coerceIn(0.0, 1.0))
        val nap = five(minOf(napped, 1.0, (need + debt + hard - minOf(need, 7.0)).coerceAtLeast(0.0)))
        val wake = values(days, Metric.WAKE, date.minusDays(13), date).takeIf { it.size >= 5 }?.let(::median)
        return Tonight(need, debt, hard, nap, bedtime(days, need + debt + hard - nap, date)?.let(::five), wake, behind)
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
        val mid = usualBed(v)
        return v.map { abs(apart(it, mid)) }.average() * 60
    }

    data class Target(val low: Int, val high: Int, val minutes: Int, val bpm: Int)
    fun effortTarget(days: Days, p: Profile, date: LocalDate, recovery: Int?): Target? {
        recovery ?: return null
        // Several vitals leaning towards strain ask for a light day, whatever the score says.
        val easy = Findings.together(days, date) != null || shortNight(days[date].orEmpty(), p.sleepNeedH)
        val past = values(days, Metric.TRIMP, date.minusDays(28), date.minusDays(1)).map { 100 * (1 - exp(-it / 120)) }
        if (past.size < 14) return null
        val (a, b) = when { easy || recovery < 34 -> .1 to .35; recovery >= 67 -> .6 to .9; else -> .35 to .65 }
        // After quiet weeks the target would shrink to nothing and count as reached before you move.
        val light = easy || recovery < 34
        // A light day only has an upper end: on an active person's scale the lowest usual day is still a workout.
        val lo = if (light) 0.0 else percentile(past, a).coerceAtLeast(10.0); val hi = percentile(past, b).coerceAtLeast(if (light) 10.0 else 20.0)
        val left = (-120 * ln(1 - minOf(lo, 99.0) / 100) - (days[date]?.get(Metric.TRIMP) ?: 0.0)).coerceAtLeast(0.0)
        val (k, e) = if (p.male) .64 to 1.92 else .86 to 1.67
        val rest = restFor(days, date)
        return Target(lo.toInt(), hi.toInt(), (left / (.55 * k * exp(.55 * e))).toInt(), (rest + .55 * (p.maxHr(date) - rest)).toInt())
    }

    /** Last week's daily load against the last four weeks, that week included: the way the 0.8 and 1.3 limits are published. */
    fun loadRatio(days: Days, date: LocalDate): Double? {
        val now = values(days, Metric.TRIMP, date.minusDays(7), date.minusDays(1)); val base = values(days, Metric.TRIMP, date.minusDays(28), date.minusDays(8))
        return if (now.size < 5 || base.size < 14 || base.average() <= 0) null else now.average() / (now + base).average()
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
