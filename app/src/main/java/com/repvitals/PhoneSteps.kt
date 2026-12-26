package com.repvitals

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class PhoneDays(val extra: Days, val total: Days)
data class StepSpan(val start: Long, val end: Long, val steps: Long)

/**
 * Phone steps count only for periods when the band had no pulse reading, so a walk with both is never counted
 * twice. Health Connect's timed phone steps are the main source; this counter log is the fallback, because
 * Android often withholds the step sensor from apps in the background.
 */
class PhoneSteps(private val context: Context) {
    private val file = File(context.filesDir, "phone_steps.csv")

    fun allowed() = Build.VERSION.SDK_INT < 29 || context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    suspend fun sample() {
        if (!allowed()) return
        val sm = context.getSystemService(SensorManager::class.java) ?: return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return
        val got = CompletableDeferred<Long>()
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) { got.complete(e.values[0].toLong()) }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        val n = try { withTimeoutOrNull(5_000) { got.await() } } finally { sm.unregisterListener(l) } ?: return
        val now = System.currentTimeMillis()
        synchronized(LOCK) {
            val keep = if (file.exists()) file.readLines().filter { (it.substringBefore(',').toLongOrNull() ?: 0) > now - 35 * 86_400_000L } else emptyList()
            file.writeText((keep + "$now,$n").joinToString("\n", postfix = "\n"))
        }
    }

    private fun samples(): List<Pair<Long, Long>> = synchronized(LOCK) { if (file.exists()) file.readLines() else emptyList() }
        .mapNotNull { l -> l.split(',').let { p -> if (p.size == 2) (p[0].toLongOrNull() ?: return@mapNotNull null) to (p[1].toLongOrNull() ?: return@mapNotNull null) else null } }

    /** [timed] comes from Health Connect; the counter log fills days it doesn't cover and the time since its last record. [from] is the first day with band data loaded. */
    fun unworn(timed: List<StepSpan>, all: List<RepProtocol.Series>, from: LocalDate, readAt: Long, zone: ZoneId = ZoneId.systemDefault()): PhoneDays {
        val zones = zones(all)
        // Health Connect can start in the middle of a day, when it was only just allowed: the hours before its first record are the log's.
        val first = timed.groupBy { day(it, zones, zone) }.mapValues { (_, l) -> l.minOf { it.start } }
        val until = timed.maxOfOrNull { it.end } ?: 0L
        val own = spans(samples()).flatMap { split(it, zoneAt(it.end, zones, zone)) }.filter { s -> first[day(s, zones, zone)].let { it == null || s.end <= it } || s.start >= until - SLACK }
        return unworn(timed + own, all, zone, readAt).let { r -> PhoneDays(r.extra.filterKeys { it > from }, r.total.filterKeys { it > from }) }
    }
    fun clear() { file.delete() }

    companion object {
        private val LOCK = Any()
        /** The phone is counted a moment before the band answers. */
        private const val SLACK = 120_000L
        /** A walk ending at midnight belongs to the day it happened on. */
        private fun day(s: StepSpan, zones: Map<LocalDate, ZoneId>, zone: ZoneId): LocalDate = ((s.start + s.end) / 2).let { Instant.ofEpochMilli(it).atZone(zoneAt(it, zones, zone)).toLocalDate() }
        /** The zone each day was recorded in. The band writes its own local time, so after a flight older walks must be compared in the old one. */
        private fun zones(all: List<RepProtocol.Series>) = all.filter { it.metric == RepProtocol.M_HR || it.metric == RepProtocol.M_ACTIVITY }.mapNotNull { s -> s.zone?.let { s.date to it } }.toMap()
        private fun zoneAt(ms: Long, zones: Map<LocalDate, ZoneId>, zone: ZoneId) = zones[Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()] ?: zone
        /** The counter restarts with the phone. The samples come in the order they were written: one stamped later than the next was taken while the phone's clock was wrong. */
        fun spans(samples: List<Pair<Long, Long>>) = samples.foldRight(mutableListOf<Pair<Long, Long>>()) { s, l -> if (l.isEmpty() || s.first <= l.last().first) l += s; l }.asReversed()
            .zipWithNext { (t0, n0), (t1, n1) -> StepSpan(t0, t1, if (n1 >= n0) n1 - n0 else n1) }

        /** A long gap over one or more midnights is shared by each day's part outside midnight to 6 am, when people rarely walk. */
        fun split(s: StepSpan, zone: ZoneId): List<StepSpan> {
            fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
            val nights = generateSequence(date(s.start).plusDays(1)) { it.plusDays(1) }.takeWhile { it <= date(s.end) }.map { it.atStartOfDay(zone).toInstant().toEpochMilli() }.toList()
            if (nights.isEmpty() || s.end - s.start < 3_600_000L) return listOf(s)
            val edges = listOf(s.start) + nights + s.end
            val awake = edges.zipWithNext { a, b -> b - a }.mapIndexed { i, ms -> (if (i == 0) ms else (ms - 6 * 3_600_000L).coerceAtLeast(0L)).toDouble() }
            var sum = 0.0; var given = 0L
            return awake.mapIndexed { i, w -> sum += w; val to = Math.round(s.steps * sum / awake.sum()); StepSpan(edges[i], edges[i + 1], to - given).also { given = to } }
        }

        /**
         * STEPS is what the phone counted while the band was off or hadn't been read yet. Where both counted, only the phone's
         * extra counts. EVERY phone step of the day is in the second map: a day can't have fewer steps than that.
         */
        fun unworn(spans: List<StepSpan>, all: List<RepProtocol.Series>, zone: ZoneId, readAt: Long = Long.MAX_VALUE): PhoneDays {
            val extra = mutableMapOf<LocalDate, Double>(); val total = mutableMapOf<LocalDate, Double>()
            val zones = zones(all)
            val left = RepProtocol.stepSlots(all) // each band step can be matched to a phone step only once
            for (s in spans.sortedBy { it.start }) {
                if (s.steps <= 0 || s.end <= s.start) continue
                val z = zoneAt((s.start + s.end) / 2, zones, zone)
                val a = Instant.ofEpochMilli(s.start).atZone(z).toLocalDateTime(); val b = Instant.ofEpochMilli(s.end).atZone(z).toLocalDateTime(); val d = day(s, zones, zone)
                total.merge(d, s.steps.toDouble(), Double::plus); extra.merge(d, 0.0, Double::plus)
                // No pulse record: only a period after the last band read is certain to be missing from the band's total.
                // Steps taken before that read are already in the band's total. When in the period they fell isn't known,
                // so as many as a fast runner could have taken by then are left out: better a few short than counted twice.
                val known = RepProtocol.worn(all, a, b)
                if (known == null && (s.start < readAt - SLACK || s.end <= readAt)) continue
                val worn = known ?: 0.0
                val before = if (known == null) (readAt - s.start).coerceAtLeast(0) / 60000.0 * 200 else 0.0
                if (worn in .75..<1.0) continue
                var rest = (s.steps - before).coerceAtLeast(0.0)
                for (slot in left) if (slot.start < b && slot.end > a) { val n = minOf(rest, slot.steps); slot.steps -= n; rest -= n }
                if (worn < .25 || worn < .75 && left.any { it.start.toLocalDate() == d }) extra.merge(d, rest, Double::plus)
            }
            return PhoneDays(extra.mapValues { mapOf(Metric.STEPS to it.value) }, total.mapValues { mapOf(Metric.STEPS to it.value) })
        }
    }
}
