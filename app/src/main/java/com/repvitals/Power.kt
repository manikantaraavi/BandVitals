package com.repvitals

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/** The band's battery over time, from its own hourly record and from what the app saw. */
class Power(points: List<Pair<LocalDateTime, Int>>) {
    val points = points.distinctBy { it.first }.sortedBy { it.first }
    private val steps = this.points.zipWithNext().filter { (a, b) -> Duration.between(a.first, b.first).toMinutes() <= 180 }
    /** Moments in a stay of 6 hours or more at 100%: it is still on the charger. A shorter stay is only a fresh charge. */
    private val parked: Set<LocalDateTime> = buildSet { var run = mutableListOf<LocalDateTime>()
        fun end() { if (run.size > 1 && Duration.between(run.first(), run.last()).toHours() >= 6) addAll(run); run = mutableListOf() }
        for (p in this@Power.points) if (p.second == 100) run += p.first else end(); end() }
    /** Off the charger. */
    private val used = steps.filter { (a, b) -> b.second <= a.second && !(a.first in parked && b.first in parked) }
    private fun hours(s: List<Pair<Pair<LocalDateTime, Int>, Pair<LocalDateTime, Int>>>) = s.sumOf { (a, b) -> Duration.between(a.first, b.first).toMinutes() / 60.0 }
    private fun rate(s: List<Pair<Pair<LocalDateTime, Int>, Pair<LocalDateTime, Int>>>, least: Double) = hours(s).let { h -> if (h < least) null else s.sumOf { (a, b) -> a.second - b.second } / h }
    private val week = this.points.lastOrNull()?.first?.minusDays(7)?.let { f -> used.filter { it.first.first >= f } }.orEmpty()
    /** Percent used per day over the last 7 days, or null with less than 12 hours to judge by. */
    val perDay: Double? = rate(week, 12.0)?.times(24)
    /** Percent used on each whole day, for days with at least 16 hours off the charger. A few missing hours are filled in at that day's pace. */
    fun daily(today: LocalDate, n: Long = 7): List<Pair<LocalDate, Double>> = used.groupBy { it.first.first.toLocalDate() }.filterKeys { it < today && it >= today.minusDays(n) }.mapNotNull { (d, s) -> rate(s, 16.0)?.let { d to it * 24 } }.sortedBy { it.first }
    /** Percent a night (10 pm to 7 am) and a day (the other 15 hours) take, once 3 nights' worth of each is known. */
    val night: Double? = rate(week.filter { isNight(it.first.first) }, 24.0)?.times(9)
    val day: Double? = rate(week.filter { !isNight(it.first.first) }, 24.0)?.times(15)
    private fun isNight(t: LocalDateTime) = t.hour >= 22 || t.hour < 7
    val fullLasts: Double? = daysLeft(100)
    /** Days left now, when [read] days have gone by since the band said [percent]. Zero or less: it may be empty. */
    fun daysLeft(percent: Int, read: Double) = daysLeft(percent)?.minus(read.coerceAtLeast(0.0))
    fun daysLeft(now: Int): Double? = perDay?.takeIf { it >= 1 }?.let { now / it }
    /** The end of the last rise of 5 points or more: a single point up is only noise. */
    val charged: Pair<LocalDateTime, Int>? = run {
        var low = this.points.firstOrNull() ?: return@run null; var out: Pair<LocalDateTime, Int>? = null
        for (p in this.points) { if (p.second - low.second >= 5) { out = p; low = p } else if (p.second < low.second) low = p }
        out
    }
    companion object {
        fun of(all: List<RepProtocol.Series>, raw: RepRaw): Power {
            val now = LocalDateTime.now()
            // The band writes local time. After a flight, what the app saw must be put in the time of the place each day was read in, or the two zigzag.
            val here = java.time.ZoneId.systemDefault(); val zones = all.mapNotNull { s -> s.zone?.let { s.date to it } }.toMap()
            return Power(all.filter { it.metric == RepProtocol.M_BATTERY }.flatMap { RepProtocol.slots(it) }.filter { it.second in 1..100 && it.first <= now } +
                raw.batteryLog().map { (t, b) -> val i = java.time.Instant.ofEpochMilli(t); i.atZone(zones[i.atZone(here).toLocalDate()] ?: here).toLocalDateTime() to b.percent })
        }
    }
}

/** How the band's battery holds up over months. The band itself doesn't report this, so a day's use now is compared with a day's use at the start. */
data class Wear(val percent: Int?, val day: Int) {
    val word get() = percent?.let { if (it >= 90) "Good" else if (it >= 75) "A little weaker" else "Weaker" }
    companion object {
        const val DAYS = 60
        fun of(points: List<Pair<LocalDateTime, Int>>, today: LocalDate = LocalDate.now()): Wear {
            val first = points.minOfOrNull { it.first }?.toLocalDate() ?: return Wear(null, 0); val day = (today.toEpochDay() - first.toEpochDay()).toInt() + 1
            val all = Power(points).daily(today, day.toLong()); val old = all.filter { it.first < first.plusDays(28) }.map { it.second }; val new = all.filter { it.first >= today.minusDays(28) }.map { it.second }
            if (day <= DAYS || old.size < 10 || new.size < 10 || Insights.median(new) <= 0) return Wear(null, day)
            return Wear(Math.round(100 * Insights.median(old) / Insights.median(new)).toInt().coerceAtMost(100), day)
        }
    }
}
