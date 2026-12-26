package com.repvitals

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs

/** Rarer observations, each back-tested on real history so it speaks seldom. They state what the numbers did, never why. */
object Findings {
    private val VITALS = listOf(Metric.RHR, Metric.HRV, Metric.RESP, Metric.SKIN_TEMP)
    private fun name(m: Metric) = if (m == Metric.HRV) "HRV" else m.short.lowercase()
    /** Minutes at each stress level; one reading stands for five minutes. Levels as the band's own app draws them. */
    fun stressLevels(v: List<Int>): List<Pair<String, Int>> = listOf("Calm, under 30" to v.count { it < 30 } * 5, "Medium, 30 to 59" to v.count { it in 30..59 } * 5, "High, 60 and over" to v.count { it >= 60 } * 5)

    private fun Map<Metric, Double>.recorded() = Metric.BED in this && Metric.WAKE in this && Metric.SLEEP in this && Metric.AWAKE in this
    private fun five(h: Double) = Math.round(h * 12) / 12.0
    private fun weekend(d: LocalDate) = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY

    /** How far a vital sits towards strain: 0 is the middle of your usual range, 1 its edge. */
    private fun drift(days: Days, m: Metric, d: LocalDate): Double? {
        val v = days[d]?.get(m) ?: return null; val u = Insights.usual(days, m, d) ?: return null
        return ((v - (u.start + u.endInclusive) / 2) / ((u.endInclusive - u.start) / 2) * if (m == Metric.HRV) -1 else 1).coerceIn(-2.0, 2.0)
    }
    /** Several vitals leaning the same way on one morning. */
    fun together(days: Days, d: LocalDate): List<Metric>? {
        val all = VITALS.mapNotNull { m -> drift(days, m, d)?.let { m to it } }
        val out = all.filter { it.second >= .6 }.sortedByDescending { it.second }
        return if (all.size >= 3 && all.map { it.second }.average() >= .5 && out.size >= 2) out.take(3).map { it.first } else null
    }
    /** The night's recording may have stopped early: no pulse for an hour or more right after "waking". */
    fun cut(bins: List<Double?>?, day: Map<Metric, Double>, need: Double, over: Boolean): Boolean { val woke = ((day[Metric.WAKE] ?: return false) * 12).toInt()
        return bins != null && (day[Metric.SLEEP] ?: 99.0) < need - 2 && gaps(bins, over).any { it.first in woke - 1..woke + 3 && it.last - it.first >= 12 } }
    /** Every day as a line of comma-separated values: the scores, then each reading. Empty means not recorded. */
    fun table(days: Days, need: Double): String = (listOf(listOf("Date", "Recovery", "Sleep score", "Effort") + Metric.entries.map { it.label.replace(",", "") + if (it.unit.isEmpty()) "" else " (${it.unit})" }) +
        days.toSortedMap().map { (d, v) -> listOf(d.toString(), Scoring.recovery(days, d, need)?.value, Scoring.sleep(days, d, need)?.value, Scoring.effort(v)?.value) + Metric.entries.map { m -> v[m]?.f(maxOf(m.decimals, 0)) } }).joinToString("\r\n") { l -> l.joinToString(",") { it?.toString() ?: "" } } + "\r\n"
    data class Active(val from: Int, val minutes: Int, val bpm: Double)
    /** Stretches of 15 minutes or more at half your heart-rate reserve or higher, since waking. [bins] are five minutes each. */
    fun active(bins: List<Double?>, rest: Double, maxHr: Double, wake: Double?): List<Active> {
        val on = bins.indices.filter { i -> i / 12.0 >= (wake ?: 0.0) && bins[i]?.let { (it - rest) / (maxHr - rest) >= .5 } == true }
        return runs(on, 2).filter { it.size >= 3 }.map { r -> Active(r.first(), (r.last() - r.first() + 1) * 5, (r.first()..r.last()).mapNotNull { bins[it] }.average()) }
    }
    /** Half an hour or more without a pulse, as start and end bins. Time after the last reading isn't known yet, so it doesn't count. */
    fun gaps(bins: List<Double?>, over: Boolean): List<IntRange> {
        val end = if (over) bins.size - 1 else bins.indexOfLast { it != null }
        return runs((0..end).filter { bins[it] == null }, 1).filter { it.size >= 6 }.map { it.first()..it.last() + 1 }
    }
    private fun runs(at: List<Int>, step: Int): List<List<Int>> { val out = mutableListOf<MutableList<Int>>(); at.forEach { if (out.isNotEmpty() && it - out.last().last() <= step) out.last() += it else out += mutableListOf(it) }; return out }

    /** The week in one sentence. */
    fun weekText(week: List<Insights.Change>): String {
        val said = week.filter { it.notable }.map { c -> val up = c.now > c.before; when (c.metric) {
            Metric.SLEEP -> if (up) "you slept longer" else "you slept less"
            Metric.STEPS -> if (up) "you walked more" else "you walked less"
            Metric.RHR -> "your resting heart rate was ${if (up) "higher" else "lower"}"
            Metric.HRV -> "your HRV was ${if (up) "higher" else "lower"}"
            else -> if (up) "your heart worked harder" else "your heart worked less" } }
        return if (said.isEmpty()) "A steady week: nothing changed clearly." else "This week " + (if (said.size == 1) said[0] else said.dropLast(1).joinToString() + " and " + said.last()) + "."
    }

    fun togetherText(days: Days, d: LocalDate): String? = together(days, d)?.let { ms ->
        val said = ms.map { "${name(it)} is on the ${if (it == Metric.HRV) "low" else "high"} side" }
        "Your " + said.dropLast(1).joinToString() + " and " + said.last() + (if (together(days, d.minusDays(1))?.any { it in ms } == true) " again" else "") + ", so today is a good day to go easy."
    }

    private fun calm(days: Days, d: LocalDate): List<Metric>? {
        if (together(days, d) != null || together(days, d.minusDays(1)) != null) return null
        val ms = (2L..7L).firstNotNullOfOrNull { together(days, d.minusDays(it)) } ?: return null
        return ms.takeIf { it.all { m -> listOf(d, d.minusDays(1)).all { x -> (drift(days, m, x) ?: 9.0).let { v -> abs(v) <= .3 } } } }
    }
    fun settled(days: Days, d: LocalDate): String? {
        val ms = calm(days, d) ?: return null
        return if (calm(days, d.minusDays(1)) != null) null else "Your ${ms.map(::name).let { it.dropLast(1).joinToString() + " and " + it.last() }} have been back near your usual for two mornings."
    }

    fun bounceBack(days: Days, need: Double, d: LocalDate): String? {
        fun rise(x: LocalDate): Pair<Score, Score>? { val a = Scoring.recovery(days, x.minusDays(1), need) ?: return null; val b = Scoring.recovery(days, x, need) ?: return null
            return if (a.value < 34 && a.parts.map { it.name } == b.parts.map { it.name }) a to b else null }
        fun up(r: Pair<Score, Score>) = r.second.value >= 34 && r.second.value - r.first.value >= 10
        val now = rise(d)?.takeIf(::up) ?: return null
        val main = now.second.parts.maxBy { p -> p.impact - now.first.parts.first { it.name == p.name }.impact }.name
        val past = (1L..90L).mapNotNull { rise(d.minusDays(it)) }
        return "Recovery is back up from ${now.first.value} to ${now.second.value}, mostly from ${if (main == "HRV") main else main.lowercase().replace("hr", "heart rate")}." + if (past.size >= 6) " It rose the next morning after ${past.count(::up)} of your last ${past.size} low days." else ""
    }

    private val BEST = listOf(Metric.HRV to 2.0, Metric.RHR to 1.0, Metric.SLEEP to .25) // no deep sleep: wrist estimates of it are too rough for a record
    private fun record(days: Days, need: Double, d: LocalDate): Triple<Metric, Double, Int>? = BEST.mapNotNull { (m, edge) ->
        fun v(x: LocalDate) = days[x]?.get(m)?.let { if (m == Metric.RHR) -it else if (m == Metric.SLEEP) minOf(it, need + 1) else it }
        val now = v(d) ?: return@mapNotNull null
        if (m == Metric.SLEEP && Metric.AWAKE !in days[d].orEmpty()) return@mapNotNull null
        val first = days.filterValues { m in it }.keys.min()
        val past = generateSequence(d.minusDays(1)) { it.minusDays(1) }.takeWhile { it >= first }.takeWhile { (v(it) ?: -1e9) < now }.toList()
        val seen = past.mapNotNull(::v)
        if (past.size < 21 || seen.size < 10 || now - seen.max() < edge) null else Triple(m, days[d]!!.getValue(m), past.size / 7)
    }.maxByOrNull { it.third }
    fun best(days: Days, need: Double, d: LocalDate): String? {
        val (m, v, w) = record(days, need, d) ?: return null
        if ((1L..7L).any { record(days, need, d.minusDays(it)) != null }) return null
        return "Your ${name(m)} of ${m.show(v)} is your ${if (m == Metric.RHR) "lowest" else if (m == Metric.HRV) "highest" else "longest"} in $w weeks."
    }

    /** At most two, most useful first. */
    fun morning(days: Days, need: Double, d: LocalDate) = listOfNotNull(settled(days, d) ?: bounceBack(days, need, d), best(days, need, d))

    // ---- Sleep habits --------------------------------------------------------------------

    private fun nights(days: Days, d: LocalDate, n: Long) = days.filterKeys { it > d.minusDays(n) && it <= d }.filterValues { it.recorded() }
    fun weekendShift(days: Days, d: LocalDate): String? {
        val (we, wd) = nights(days, d, 28).entries.partition { weekend(it.key) }
        if (we.size < 6 || wd.size < 12) return null
        fun mid(l: List<Map.Entry<LocalDate, Map<Metric, Double>>>) = Insights.median(l.map { (it.value.getValue(Metric.BED) + it.value.getValue(Metric.WAKE)) / 2 })
        val s = mid(we) - mid(wd)
        return if (abs(s) < .75) null else "At weekends the middle of your sleep is about ${hm(five(abs(s)))} ${if (s > 0) "later" else "earlier"} than on weekdays."
    }
    fun lateNights(days: Days, d: LocalDate): String? {
        val n = nights(days, d, 60).ifEmpty { return null }; val m = Insights.usualBed(n.values.map { it.getValue(Metric.BED) })
        val late = n.filterValues { Insights.apart(it.getValue(Metric.BED), m) >= .75 }; val usual = n.filterValues { abs(Insights.apart(it.getValue(Metric.BED), m)) <= .5 }
        fun med(x: Map<LocalDate, Map<Metric, Double>>, k: Metric) = Insights.median(x.values.map { it.getValue(k) })
        if (late.size < 5 || usual.size < 10) return null
        val a = late.filterKeys { !weekend(it) }; val b = usual.filterKeys { !weekend(it) }
        val lost = med(usual, Metric.SLEEP) - med(late, Metric.SLEEP)
        if (lost < .5 || a.size < 3 || b.size < 3 || med(b, Metric.SLEEP) - med(a, Metric.SLEEP) < .25) return null
        return "After your ${late.size} late nights you slept about ${hm(five(lost))} less than on your usual nights."
    }
    fun steadyRun(days: Days, d: LocalDate): String? {
        var x = if (days[d]?.recorded() == true) d else d.minusDays(1); var run = 0; var skipped = 0
        while (skipped < 3 && run < 60) {
            val bed = days[x]?.takeIf { it.recorded() }?.get(Metric.BED); val past = days.filterKeys { it < x && it >= x.minusDays(14) }.values.mapNotNull { it[Metric.BED] }
            if (bed == null || past.size < 5) skipped++ else if (abs(Insights.apart(bed, Insights.usualBed(past))) <= .5) { run++; skipped = 0 } else break
            x = x.minusDays(1)
        }
        return if (run >= 3) "You have fallen asleep within 30 minutes of your usual time on $run recorded nights in a row." else null
    }
    fun newNormal(days: Days, need: Double, d: LocalDate): String? = listOf(Metric.RHR to 2.0, Metric.HRV to 4.0, Metric.SLEEP to .33).mapNotNull { (m, edge) ->
        fun w(a: Long, b: Long) = days.filterKeys { it in d.minusDays(a)..d.minusDays(b) }.values.mapNotNull { it[m] }.takeIf { it.size >= 15 }?.let(Insights::median)
        val now = w(28, 1) ?: return@mapNotNull null; val was = w(84, 57) ?: return@mapNotNull null
        val gain = (if (m == Metric.RHR) was - now else now - was) / (if (m == Metric.HRV) maxOf(edge, .08 * was) else edge)
        if (gain < 1 || m == Metric.SLEEP && was >= need) null else gain to "Your typical ${name(m)} is now ${m.show(now)}, against ${m.show(was)} two months ago."
    }.maxByOrNull { it.first }?.second

    // ---- Questions -----------------------------------------------------------------------

    /** Only questions the data can answer. Every answer is calculated, never guessed. */
    fun questions(days: Days, p: Profile, d: LocalDate, pulse: List<Double?>?): List<Pair<String, String>> = buildList {
        val day = days[d].orEmpty(); val need = p.sleepNeedH
        Scoring.recovery(days, d, need)?.let { r ->
            val sum = r.parts.sumOf { abs(it.impact) }; val up = r.parts.maxBy { it.impact }; val down = r.parts.minBy { it.impact }
            add("Why this recovery?" to if (sum < .1) "Everything measured was close to your usual, so the score is ${r.value}." else "Your score is ${r.value}." +
                (if (up.impact / sum >= .15) " ${up.name} helped most (${up.detail})." else "") + (if (-down.impact / sum >= .15) " ${down.name} held it back most (${down.detail})." else ""))
        }
        Scoring.sleep(days, d, need)?.takeIf { it.parts.size >= 2 }?.let { s -> val low = s.parts.maxBy { it.of - it.impact }
            add("Why this sleep score?" to if (low.of - low.impact < 3) "Your score is ${s.value}, and no part cost you much." else "Your score is ${s.value}. The weakest part was ${low.name.lowercase()} (${low.detail}).") }
        day[Metric.RHR]?.let { v -> Insights.usual(days, Metric.RHR, d)?.let { u -> add("Is my heart rate usual?" to "${v.f(0)} bpm at rest is ${Insights.side(Metric.RHR, v, u).let { if (it > 0) "above" else if (it < 0) "below" else "inside" }} your usual ${u.start.f(0)} to ${u.endInclusive.f(0)} bpm.") } }
        days.filterKeys { it > d.minusDays(30) && it <= d }.filterValues { it.recorded() }.takeIf { it.size >= 10 }?.let { n ->
            val b = n.maxBy { (_, v) -> minOf(v.getValue(Metric.SLEEP), need) + v.getValue(Metric.SLEEP) / (v.getValue(Metric.SLEEP) + v.getValue(Metric.AWAKE)) }
            add("My best night this month?" to "The night before ${b.key.format(DAY)}: ${hm(b.value.getValue(Metric.SLEEP))} asleep, from ${clock(b.value.getValue(Metric.BED))} to ${clock(b.value.getValue(Metric.WAKE))}. Based on ${n.size} nights.")
        }
        val (we, wd) = days.filterKeys { it > d.minusDays(28) && it <= d }.mapNotNull { (k, v) -> v[Metric.SLEEP]?.let { k to it } }.partition { weekend(it.first) }
        if (we.size >= 6 && wd.size >= 12) { val a = we.map { it.second }.average(); val b = wd.map { it.second }.average()
            add("Do I sleep more at weekends?" to (if (abs(a - b) < .25) "About the same" else if (a > b) "Yes, about ${hm(five(a - b))} longer" else "No, about ${hm(five(b - a))} less") + ": ${hm(a)} at weekends, ${hm(b)} on weekdays. Based on ${we.size + wd.size} nights.") }
        if (pulse != null && pulse.count { it != null } >= 36) { val i = pulse.indices.filter { pulse[it] != null }.maxBy { pulse[it]!! }; add("When did my heart beat fastest?" to "Around ${clock(i / 12.0)}, at ${pulse[i]!!.f(0)} bpm over five minutes.") }
        days.filterKeys { it >= d.minusDays(30) && it < d }.mapNotNull { (k, v) -> v[Metric.STEPS]?.let { k to it } }.takeIf { it.size >= 10 }?.let { s -> val b = s.maxBy { it.second }
            add("How much do I walk?" to "${steps(s.map { it.second }.average())} steps on an average day. Your biggest was ${steps(b.second)} on ${b.first.format(DAY)}. Based on ${s.size} days.") }
    }
}
