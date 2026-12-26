package com.repvitals

import java.time.Duration
import java.time.LocalDateTime

/** The band's battery over time, from its own hourly record and from what the app saw. */
class Power(points: List<Pair<LocalDateTime, Int>>) {
    val points = points.distinctBy { it.first }.sortedBy { it.first }
    private val steps = this.points.zipWithNext().filter { (a, b) -> Duration.between(a.first, b.first).toMinutes() <= 180 }
    /** Percent used per day while off the charger, or null with less than 12 hours to judge by. */
    val perDay: Double? = steps.filter { (a, b) -> b.second <= a.second }.let { s ->
        val h = s.sumOf { (a, b) -> Duration.between(a.first, b.first).toMinutes() / 60.0 }
        if (h < 12) null else s.sumOf { (a, b) -> a.second - b.second } / h * 24 }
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
            return Power(all.filter { it.metric == RepProtocol.M_BATTERY }.flatMap { RepProtocol.slots(it) }.filter { it.second in 1..100 && it.first <= now } +
                raw.batteryLog().map { (t, b) -> java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime() to b.percent })
        }
    }
}
