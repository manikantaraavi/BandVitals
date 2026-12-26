package com.repvitals

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/** [impact] is how far this part pushed the total up or down; where a part has points, how many it got out of [of]. */
data class Part(val name: String, val detail: String, val score: Double, val impact: Double = 0.0, val of: Int = 0)
data class Score(val value: Int, val parts: List<Part>, val note: String? = null)
data class AgeFactor(val name: String, val detail: String, val years: Double)
data class BioAge(val actual: Double, val biological: Double, val factors: List<AgeFactor>)

/**
 * All scores are this app's own transparent formulas. They are wellness estimates, not the
 * WHOOP or Noise algorithms, and not medical measurements.
 */
object Scoring {
    const val MIN_BASELINE_DAYS = 5
    const val MIN_AGE_DAYS = 7
    const val MIN_AGE_FACTORS = 3

    private fun history(days: Days, m: Metric, from: LocalDate, to: LocalDate): List<Double> =
        days.filterKeys { it in from..to }.values.mapNotNull { it[m] }

    private fun z(value: Double, base: List<Double>, minSd: Double): Double {
        // The middle and the usual distance from it: one wrong reading must not hide an illness for the next 30 days.
        val mid = Insights.median(base); val sd = 1.4826 * Insights.median(base.map { abs(it - mid) })
        return ((value - mid) / maxOf(sd, minSd)).coerceIn(-3.0, 3.0)
    }

    /** The 30 nights before. A zero is a failed reading, and one would spoil the whole HRV baseline. */
    private fun base(days: Days, m: Metric, date: LocalDate) = history(days, m, date.minusDays(30), date.minusDays(1)).filter { it > 0 }

    /** Days still needed before Recovery can be scored (0 = ready). */
    fun baselineMissing(days: Days, date: LocalDate): Int {
        // Only what tonight can be compared with counts: plenty of HRV nights don't help a night with only a resting heart rate.
        val day = days[date].orEmpty(); val here = listOf(Metric.HRV, Metric.RHR).filter { (day[it] ?: 0.0) > 0 }.ifEmpty { listOf(Metric.HRV, Metric.RHR) }
        return (MIN_BASELINE_DAYS - here.maxOf { base(days, it, date).size }).coerceAtLeast(0)
    }

    /** 0-100: last night against your own previous 30 days. Needs HRV or resting HR plus a baseline. */
    fun recovery(days: Days, date: LocalDate, sleepNeedH: Double): Score? {
        val day = days[date] ?: return null
        val weighted = mutableListOf<Pair<Double, Double>>() // weight to z
        val parts = mutableListOf<Part>()
        fun add(name: String, weight: Double, z: Double, detail: String) {
            weighted += weight to z
            parts += Part(name, detail, toScore(z), weight * z)
        }
        day[Metric.HRV]?.let { v ->
            val b = base(days, Metric.HRV, date)
            if (v > 0 && b.size >= MIN_BASELINE_DAYS)
                add("HRV", .50, z(ln(v), b.map { ln(it) }, .08), "${v.f(0)} ms, usual ${Insights.median(b).f(0)}")
        }
        day[Metric.RHR]?.let { v ->
            val b = base(days, Metric.RHR, date)
            // Without HRV the pulse is the only sign of strain, so it counts for more when it is up.
            if (v > 0 && b.size >= MIN_BASELINE_DAYS)
                add("Resting HR", if (weighted.isEmpty() && v > Insights.median(b)) .40 else .22, -z(v, b, 1.5), "${v.f(0)} bpm, usual ${Insights.median(b).f(0)}")
        }
        if (weighted.isEmpty()) return null
        // 72 is a middling night on this scale. The upper limit keeps a good sleep score alone from making an ordinary morning "ready".
        sleep(days, date, sleepNeedH)?.let { add("Sleep", .20, ((it.value - 72) / 15.0).coerceIn(-3.0, .8), "score ${it.value}") }
        day[Metric.RESP]?.let { v ->
            // Either direction away from normal counts against you. Inside the usual range the screen shows, it is neutral.
            Insights.usual(days, Metric.RESP, date)?.let { u -> val mid = (u.start + u.endInclusive) / 2; val half = (u.endInclusive - u.start) / 2
                add("Breathing", .08, minOf(0.0, 2 - 2 * abs(v - mid) / half).coerceAtLeast(-3.0), "${v.f(1)}/min, usual ${mid.f(1)}") }
        }
        val total = weighted.sumOf { it.first * it.second } / maxOf(weighted.sumOf { it.first }, 1.0) // a missing reading counts as usual, so the others don't swing the score more
        val hrvNights = base(days, Metric.HRV, date).size; val hasHrv = parts.any { it.name == "HRV" }
        val note = listOfNotNull("no HRV".takeIf { !hasHrv && (day[Metric.HRV] ?: 0.0) <= 0 }, "HRV still learning".takeIf { (day[Metric.HRV] ?: 0.0) > 0 && hrvNights < 10 }, "still learning".takeIf { !hasHrv && base(days, Metric.RHR, date).size < 10 }).joinToString(", ")
        return Score(Math.round(toScore(total * 1.3)).toInt().coerceIn(1, 99), parts, note.ifEmpty { null })
    }

    /** What each part added to a usual day's 60, or took from it. Rounded so that they add up to the score. */
    fun points(s: Score): List<Pair<Part, Int>> { val sum = s.parts.sumOf { it.impact }; val gap = s.value - 60
        val raw = s.parts.map { if (abs(sum) < .03) it.impact * 34 else it.impact / sum * gap }; val out = raw.map { Math.round(it).toInt() }.toMutableList()
        val rest = gap - out.sum(); if (abs(sum) >= .03 && rest != 0) raw.indices.maxBy { (raw[it] - out[it]) * rest }.let { out[it] += rest }
        return s.parts.zip(out) }

    private fun toScore(z: Double) = 100 / (1 + exp(-(1.1 * z + 0.4)))

    private val DURATION = listOf(.25 to 0.0, .5 to .16, .625 to .38, .75 to .64, .875 to .88, 1.0 to 1.0) // share of your need
    private val BEDTIME = listOf(20.0 to 1.0, 60.0 to .73, 120.0 to .33, 180.0 to 0.0)                      // minutes from your usual
    /** Earlier than usual costs less: up to an hour early is what "Be asleep by" itself can ask for. This app's own choice. */
    private val EARLY = BEDTIME.map { (m, s) -> m + 40 to s }
    private val INTERRUPTED = listOf(20.0 to 1.0, 30.0 to .85, 60.0 to .45, 90.0 to .15, 120.0 to 0.0)       // minutes awake

    fun sleep(days: Days, date: LocalDate, needH: Double): Score? =
        sleep(days[date].orEmpty(), needH, history(days, Metric.BED, date.minusDays(13), date.minusDays(1)).takeIf { it.size >= 5 }?.let(Insights::usualBed))

    /**
     * 0-100 in the parts Apple publishes for its own score: 50 points for time asleep, 30 for a regular bedtime (against your last
     * 13 nights), 20 for few interruptions. How points are lost inside a part is not published by anyone, so those curves are this
     * app's own. Sleep stages are shown but not scored: a wrist sensor only estimates them. A missing part is left out of the total.
     */
    fun sleep(day: Map<Metric, Double>, needH: Double, usualBed: Double? = null): Score? {
        val asleep = day[Metric.SLEEP]?.takeIf { it > 0 } ?: return null
        val parts = mutableListOf<Part>()
        fun add(name: String, detail: String, of: Int, share: Double) { parts += Part(name, detail, share * 100, share * of, of) }
        // A nap adds to the time asleep only: it can lift the score, never lower it.
        val nap = day[Metric.NAP] ?: 0.0
        add("Time asleep", "${hm(asleep + nap)} of ${hm(needH)}" + if (nap > 0) ", with a ${hm(nap)} nap" else "", 50, interp(DURATION, (asleep + nap) / needH))
        val bed = day[Metric.BED]
        if (bed != null && usualBed != null) { val off = Insights.apart(bed, usualBed) * 60
            add("Regular bedtime", if (abs(off) < 15) "At your usual time" else "${hm(abs(off) / 60)} ${if (off > 0) "later" else "earlier"} than usual", 30, interp(if (off < 0) EARLY else BEDTIME, abs(off))) }
        day[Metric.AWAKE]?.let { add("Interruptions", "${hm(it)} awake", 20, interp(INTERRUPTED, it * 60)) }
        return Score(Math.round(100 * parts.sumOf { it.impact } / parts.sumOf { it.of }).toInt().coerceIn(0, 100), parts, listOfNotNull("bedtime".takeIf { parts.none { it.of == 30 } }, "interruptions".takeIf { parts.none { it.of == 20 } }).joinToString(" and ").ifEmpty { null }?.let { "$it not counted" })
    }

    /** 0-100 cardiovascular load. Uses heart-rate load if present, else a rough estimate from steps. */
    fun effort(day: Map<Metric, Double>): Score? {
        day[Metric.TRIMP]?.let {
            return Score((100 * (1 - exp(-it / 120))).toInt(), listOf(Part("Heart-rate load", "TRIMP ${it.f(0)}", 0.0)))
        }
        return day[Metric.STEPS]?.let {
            Score((100 * (1 - exp(-it / 18000))).toInt(), listOf(Part("Estimated from steps", "no heart-rate samples", 0.0)))
        }
    }

    /** Banister TRIMP from time-ordered (epochMillis, bpm). Gaps are capped so missing data adds little. */
    fun trimp(samples: List<Pair<Long, Double>>, rest: Double, max: Double, male: Boolean, capMin: Double = 10.0): Double {
        val (a, b) = if (male) .64 to 1.92 else .86 to 1.67
        return samples.zipWithNext().sumOf { (s, n) ->
            val x = ((s.second - rest) / (max - rest)).coerceIn(0.0, 1.0)
            val minutes = ((n.first - s.first) / 60000.0).coerceIn(0.0, capMin)
            if (x < .30) 0.0 else minutes * x * a * exp(b * x)
        }
    }

    /** A past day's load only means something if the heart was measured for at least 6 hours, and at least every 10 minutes: sparser readings undercount it. Today is still filling up. */
    fun enough(times: List<Long>, d: java.time.LocalDate, today: java.time.LocalDate = java.time.LocalDate.now()) =
        times.size >= 20 && (d >= today || times.zipWithNext().sumOf { (a, b) -> ((b - a) / 60000.0).coerceIn(0.0, 10.0) } >= 360 && times.zipWithNext { a, b -> b - a }.sorted().let { it[it.size / 2] } <= 600_000)

    /** RMSSD from RR intervals (ms), dropping ectopic/artefact beats. Null if too few clean pairs. */
    fun rmssd(rr: List<Double>): Double? {
        val sq = rr.zipWithNext()
            .filter { (a, b) -> a in 300.0..2000.0 && b in 300.0..2000.0 && abs(a - b) / a < .20 }
            .map { (a, b) -> (a - b) * (a - b) }
        return if (sq.size < 30) null else sqrt(sq.average())
    }

    // ---- Biological age ------------------------------------------------------------------

    private const val YEARS_PER_LN_HAZARD = 8 / 0.6931 // adult mortality doubles about every 8 years
    private const val OVERLAP = .70                    // factors are correlated, so don't fully add them

    fun interp(points: List<Pair<Double, Double>>, x: Double): Double {
        if (x <= points.first().first) return points.first().second
        if (x >= points.last().first) return points.last().second
        val i = points.indexOfFirst { it.first >= x }
        val (x0, y0) = points[i - 1]; val (x1, y1) = points[i]
        return y0 + (y1 - y0) * (x - x0) / (x1 - x0)
    }

    private val AGES = listOf(25.0, 35.0, 45.0, 55.0, 65.0, 75.0, 85.0)
    // Median treadmill VO2 max by age decade (FRIEND registry, 2022 update, from the authors' published code).
    private val VO2_M = AGES.zip(listOf(45.4, 38.6, 34.8, 29.4, 24.4, 20.6, 17.7))
    private val VO2_F = AGES.zip(listOf(35.6, 28.3, 25.9, 23.1, 19.4, 17.1, 15.1))
    // The study reports whole bands (15-18.5 and 18.5-20); a slope between their middles avoids a cliff at the edge.
    private val THIN = listOf(16.75 to ln(1.51), 19.25 to ln(1.13), 20.0 to 0.0)
    // Mortality hazard by daily steps (Paluch 2022 quartiles).
    private val STEP_HAZARD = listOf(3500.0 to 1.0, 5800.0 to .60, 7850.0 to .55, 10900.0 to .47)

    /** Null until at least [MIN_AGE_FACTORS] factors have enough days, or for under-18s. */
    fun bioAge(days: Days, p: Profile, date: LocalDate): BioAge? {
        val age = p.age(date)
        if (age < 18) return null
        val factors = ageFactors(days, p, date)
        // BMI comes from the profile, so it can't by itself stand in for a measured factor.
        if (factors.count { it.name != "BMI" } < MIN_AGE_FACTORS) return null
        return BioAge(age, (age + factors.sumOf { it.years }).coerceAtLeast(18.0), factors)
    }

    /** What the estimate had to leave out. A missing factor counts as neutral, so it should be said. */
    fun ageMissing(r: BioAge) = listOf("VO₂ max", "Resting heart rate", "Steps", "Sleep") - r.factors.map { it.name }.toSet()

    fun ageFactors(days: Days, p: Profile, date: LocalDate): List<AgeFactor> {
        val age = p.age(date)
        val from = date.minusDays(29)
        val out = mutableListOf<AgeFactor>()
        fun add(name: String, detail: String, lnHazard: Double) {
            out += AgeFactor(name, detail, (lnHazard * YEARS_PER_LN_HAZARD * OVERLAP).coerceIn(-5.0, 5.0))
        }
        fun avg(m: Metric, to: LocalDate = date) =
            history(days, m, from, to).takeIf { it.size >= MIN_AGE_DAYS }?.average()

        history(days, Metric.VO2MAX, date.minusDays(90), date).takeIf { it.isNotEmpty() }?.average()?.let {
            val ref = interp(if (p.male) VO2_M else VO2_F, age)
            add("VO₂ max", "avg ${it.f(1)}, typical for your age ${ref.f(1)}", (it - ref) / 3.5 * ln(.87)) // Kodama 2009, per MET
        }
        avg(Metric.RHR)?.let { add("Resting heart rate", "avg ${it.f(0)} bpm, neutral at 60 or below", maxOf(it - 60, 0.0) / 10 * ln(1.09)) } // Slope: Zhang 2016. Ours is a sleeping pulse, lower than the waking one studied, so a low one earns no years
        // The middle day, not the average: days when band and phone stayed at home would drag an average down. Today is unfinished.
        history(days, Metric.STEPS, from, date.minusDays(1)).takeIf { it.size >= MIN_AGE_DAYS }?.let(Insights::median)?.let {
            add("Steps", "typically ${it.f(0)} a day, reference 7000", ln(interp(STEP_HAZARD, minOf(it, interp(listOf(55.0 to 10000.0, 65.0 to 8000.0), age))) / interp(STEP_HAZARD, 7000.0)))
        }
        avg(Metric.SLEEP)?.let { night -> // Yin 2017: U-shaped around 7 h; 7-8 h treated as ideal
            // Naps can fill up a short night, as in the sleep score, but never count as too much sleep.
            val nap = days.filterKeys { it in from..date }.values.filter { Metric.SLEEP in it }.map { it[Metric.NAP] ?: 0.0 }.average()
            val it = if (night < 7) minOf(7.0, night + nap) else night
            val h = when { it < 7 -> (7 - it) * ln(1.06); it > 8 -> (it - 8) * ln(1.13); else -> 0.0 }
            add("Sleep", "avg ${it.f(1)} h${if (it > night) ", naps included" else ""}, ideal 7–8 h", h)
        }
        val bmi = p.bmi // Global BMI Mortality Collaboration 2016
        val h = when { bmi > 25 -> (bmi - 25) / 5 * ln(if (p.male) 1.51 else 1.30); else -> interp(THIN, bmi) }
        add("BMI", "${bmi.f(1)}, ideal 20–25", h)
        return out
    }
}

fun Double.f(decimals: Int): String = String.format(java.util.Locale.US, "%.${decimals}f", this)
