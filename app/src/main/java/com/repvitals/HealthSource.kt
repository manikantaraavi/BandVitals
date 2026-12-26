package com.repvitals

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CancellationException
import java.time.*
import kotlin.reflect.KClass

/** What Health Connect holds for one data type, and which app wrote it. */
data class SourceRow(val type: String, val count: Int, val apps: Set<String>, val latest: Instant?, val problem: String? = null)
data class SyncResult(val days: Days, val sources: List<SourceRow>, val phoneSteps: List<StepSpan>)

class HealthSource(private val context: Context) {
    companion object {
        /** Optional extra: without it Health Connect shares only the 30 days before access was given. */
        const val HISTORY = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
        private val TYPES: Map<KClass<out Record>, String> = linkedMapOf(
            HeartRateRecord::class to "Heart rate",
            RestingHeartRateRecord::class to "Resting heart rate",
            HeartRateVariabilityRmssdRecord::class to "HRV",
            SleepSessionRecord::class to "Sleep",
            StepsRecord::class to "Steps",
            ExerciseSessionRecord::class to "Exercise",
            OxygenSaturationRecord::class to "Blood oxygen",
            RespiratoryRateRecord::class to "Respiratory rate",
            Vo2MaxRecord::class to "VO₂ max",
        )
        val PERMISSIONS: Set<String> = TYPES.keys.map { HealthPermission.getReadPermission(it) }.toSet()
        val REQUEST = PERMISSIONS + HISTORY
    }

    fun available() = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    private val client by lazy { HealthConnectClient.getOrCreate(context) }
    suspend fun granted(): Set<String> = client.permissionController.getGrantedPermissions() intersect PERMISSIONS

    suspend fun sync(profile: Profile?, today: LocalDate = LocalDate.now(), known: Days = emptyMap()): SyncResult {
        val zone = ZoneId.systemDefault()
        val first = today.minusDays(if (HISTORY in client.permissionController.getGrantedPermissions()) 89 else 29)
        // Start 12 h early so the first night's sleep isn't cut in half.
        val start = first.atStartOfDay(zone).minusHours(12).toInstant(); val end = Instant.now()
        val granted = granted()
        val rows = mutableListOf<SourceRow>()

        suspend fun <T : Record> read(type: KClass<T>, time: (T) -> Instant): List<T> {
            val name = TYPES.getValue(type)
            if (HealthPermission.getReadPermission(type) !in granted) {
                rows += SourceRow(name, 0, emptySet(), null, "permission not given"); return emptyList()
            }
            return try {
                val all = salvage(start, end) { a, b -> buildList {
                    var token: String? = null
                    do {
                        val r = client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.between(a, b), pageSize = 5000, pageToken = token))
                        addAll(r.records); token = r.pageToken
                    } while (!token.isNullOrEmpty())
                } }.distinctBy { it.metadata.id.ifEmpty { it } }
                rows += SourceRow(name, all.size, all.map { it.metadata.dataOrigin.packageName }.toSet(), all.maxOfOrNull(time))
                all
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { rows += SourceRow(name, 0, emptySet(), null, e.message ?: "read failed"); emptyList() }
        }

        val days = mutableMapOf<LocalDate, MutableMap<Metric, Double>>()
        fun put(d: LocalDate, m: Metric, v: Double) { if (d in first..today) days.getOrPut(d) { mutableMapOf() }[m] = v }
        fun Instant.day() = atZone(zone).toLocalDate()

        val hr = read(HeartRateRecord::class) { it.endTime }
        val rhr = read(RestingHeartRateRecord::class) { it.time }
        val hrv = read(HeartRateVariabilityRmssdRecord::class) { it.time }
        val sleep = distinctSessions(read(SleepSessionRecord::class) { it.endTime }, { it.startTime }, { it.endTime })
        val steps = read(StepsRecord::class) { it.endTime }
        val exercise = distinctSessions(read(ExerciseSessionRecord::class) { it.endTime }, { it.startTime }, { it.endTime })
        val spo2 = read(OxygenSaturationRecord::class) { it.time }
        val resp = read(RespiratoryRateRecord::class) { it.time }
        val vo2 = read(Vo2MaxRecord::class) { it.time }

        // Sleep belongs to the day you wake up.
        // The night is the longest sleep with whatever closely follows or precedes it; the rest are naps.
        val byNight = mainSleeps(sleep, { it.startTime }, { it.endTime }, zone); val inNight = byNight.values.flatten().toSet()
        sleep.filter { it !in inNight }.forEach { s ->
            val h = hours(s.startTime, s.endTime) - s.stages.filter { it.stage in AWAKE_STAGES }.sumOf { hours(it.startTime, it.endTime) }
            val to = RepProtocol.napDay(s.startTime.atZone(zone).toLocalDateTime())
            if (h >= .25 && to >= first) days.getOrPut(to) { mutableMapOf() }.let { it[Metric.NAP] = (it[Metric.NAP] ?: 0.0) + h }
        }
        byNight.forEach { (d, sessions) ->
            var asleep = 0.0; var awake = 0.0; var deep = 0.0; var rem = 0.0; var staged = true
            awake += sessions.zipWithNext { a, b -> hours(a.endTime, b.startTime) }.sum() // up between two parts
            sessions.forEach { s ->
                val awakeH = s.stages.filter { it.stage in AWAKE_STAGES }.sumOf { hours(it.startTime, it.endTime) }
                asleep += (hours(s.startTime, s.endTime) - awakeH).coerceAtLeast(0.0)
                awake += awakeH
                deep += s.stages.filter { it.stage == SleepSessionRecord.STAGE_TYPE_DEEP }.sumOf { hours(it.startTime, it.endTime) }
                rem += s.stages.filter { it.stage == SleepSessionRecord.STAGE_TYPE_REM }.sumOf { hours(it.startTime, it.endTime) }
                if (s.stages.isEmpty()) staged = false
            }
            put(d, Metric.SLEEP, asleep)
            d.atStartOfDay(zone).toInstant().let { put(d, Metric.BED, java.time.Duration.between(it, sessions.first().startTime).seconds / 3600.0); put(d, Metric.WAKE, java.time.Duration.between(it, sessions.last().endTime).seconds / 3600.0) }
            if (staged) { put(d, Metric.AWAKE, awake); if (deep + rem > 0) { put(d, Metric.DEEP, deep); put(d, Metric.REM, rem) } }
        }

        fun night(t: Instant) = byNight.entries.firstOrNull { (_, l) -> l.any { t >= it.startTime && t <= it.endTime } }?.key // naps left out
        /** Average over that day's night if any reading falls inside it, else over the whole day. */
        fun <T> nightly(items: List<T>, m: Metric, whole: Boolean, time: (T) -> Instant, value: (T) -> Double) {
            val night = items.mapNotNull { i -> night(time(i))?.let { it to value(i) } }.groupBy({ it.first }, { it.second })
            if (whole) items.groupBy({ time(it).day() }, value).forEach { (d, v) -> put(d, m, v.average()) }
            night.forEach { (d, v) -> put(d, m, v.average()) }
        }
        // HRV runs lower while awake, so a daytime average would look like bad recovery. Use sleep readings only.
        hrv.filter { it.heartRateVariabilityMillis in Metric.HRV.min..Metric.HRV.max }.mapNotNull { h -> night(h.time)?.let { Triple(it, h.metadata.dataOrigin.packageName, h.heartRateVariabilityMillis) } }
            .groupBy { it.first }.forEach { (d, v) -> put(d, Metric.HRV, oneApp(v.map { it.second to it.third }).average()) }
        nightly(resp, Metric.RESP, true, { it.time }, { it.rate })
        // NoiseFit leaves out every reading under 95 before sharing, and writes 95 when none are left: not usable.
        nightly(spo2.filter { it.metadata.dataOrigin.packageName != "com.noisefit" }, Metric.SPO2, false, { it.time }, { it.percentage.value })
        vo2.filter { it.vo2MillilitersPerMinuteKilogram in Metric.VO2MAX.min..Metric.VO2MAX.max }.groupBy { it.time.day() }.forEach { (d, v) -> put(d, Metric.VO2MAX, v.map { it.vo2MillilitersPerMinuteKilogram }.average()) }
        exercise.groupBy { it.startTime.day() }.forEach { (d, v) -> put(d, Metric.EXERCISE, v.sumOf { hours(it.startTime, it.endTime) } * 60) }

        // Heart rate: if several apps wrote a day, use only the one with the most samples.
        val samples = hr.flatMap { r -> r.samples.map { Triple(r.metadata.dataOrigin.packageName, it.time, it.beatsPerMinute.toDouble()) } }
        fun densest(list: List<Triple<String, Instant, Double>>) =
            list.groupBy { it.first }.values.maxByOrNull { it.size }.orEmpty().sortedBy { it.second }
        val hrByDay = samples.groupBy { it.second.day() }.mapValues { densest(it.value) }
        // Resting HR: the low end during sleep (same definition as the band reader), unless the source app reports one.
        byNight.forEach { (d, sessions) ->
            val s = densest(samples.filter { x -> sessions.any { x.second >= it.startTime && x.second <= it.endTime } })
            if (s.size >= 10) put(d, Metric.RHR, percentile(s.map { it.third }, .10))
        }
        rhr.filter { it.beatsPerMinute.toDouble() in Metric.RHR.min..Metric.RHR.max }.groupBy { it.time.day() }.forEach { (d, v) -> put(d, Metric.RHR, oneApp(v.map { it.metadata.dataOrigin.packageName to it.beatsPerMinute.toDouble() }).average()) }

        if (profile != null) hrByDay.forEach { (d, s) ->
            if (Scoring.enough(s.map { it.second.toEpochMilli() }, d)) put(d, Metric.TRIMP, Scoring.trimp(
                s.map { it.second.toEpochMilli() to it.third }, Insights.restFor(Insights.rests(days, known), d), profile.maxHr(d), profile.male))
        }

        // Aggregation lets Health Connect remove phone/band double counting.
        // The totals don't need the single entries, so an unreadable one can't take them away.
        if (HealthPermission.getReadPermission(StepsRecord::class) in granted) try {
            client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(
                setOf(StepsRecord.COUNT_TOTAL),
                TimeRangeFilter.between(first.atStartOfDay(), today.plusDays(1).atStartOfDay()), Period.ofDays(1),
            )).forEach { g -> g.result[StepsRecord.COUNT_TOTAL]?.let { put(g.startTime.toLocalDate(), Metric.STEPS, it.toDouble()) } }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { rows += SourceRow("Step totals", 0, emptySet(), null, e.message ?: "read failed") }

        // One source per day (the most detailed that isn't the band's own app), so two phone apps can't both count.
        val phone = steps.filter { it.metadata.dataOrigin.packageName != "com.noisefit" }.groupBy { it.endTime.day() }.values.flatMap { d ->
            d.groupBy { it.metadata.dataOrigin.packageName }.values.maxBy { it.size }
        }.map { StepSpan(it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), it.count) }
        return SyncResult(days, rows, phone)
    }
}

private val AWAKE_STAGES = setOf(SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED)
private fun hours(a: Instant, b: Instant) = Duration.between(a, b).toMillis() / 3_600_000.0
internal fun percentile(v: List<Double>, p: Double) = v.sorted().let { it[((it.size - 1) * p).toInt()] }

/** Two devices measure on their own scales, so their average is neither. The band's own app first, else whichever wrote most. */
internal fun oneApp(l: List<Pair<String, Double>>): List<Double> = l.groupBy({ it.first }, { it.second }).let { g -> g["com.noisefit"] ?: g.values.maxBy { it.size } }

/** Each day's night, with every part of it in order, by the same rule as the band's own records. */
internal fun <T> mainSleeps(all: List<T>, start: (T) -> Instant, end: (T) -> Instant, zone: ZoneId): Map<LocalDate, List<T>> {
    fun at(i: Instant) = i.atZone(zone).toLocalDateTime()
    fun length(l: List<T>) = l.sumOf { hours(start(it), end(it)) }
    return all.sortedBy(start).fold(mutableListOf<MutableList<T>>()) { l, x -> if (l.isNotEmpty() && RepProtocol.joins(at(end(l.last().last())), at(start(x))) && !(l.last().size == 1 && RepProtocol.doze(at(start(l.last().last())), at(end(l.last().last())), at(start(x))))) l.last() += x else l += mutableListOf(x); l }
        .filter { !RepProtocol.onlyNap(at(start(it.first())), length(it)) }.groupBy { RepProtocol.nightDay(at(start(it.first())), at(end(it.last()))) }.mapValues { (_, l) -> l.maxBy(::length) }
}

/** Two apps can log the same night or workout; keep the longest of any overlapping group. */
internal fun <T> distinctSessions(all: List<T>, start: (T) -> Instant, end: (T) -> Instant): List<T> {
    val kept = mutableListOf<T>()
    all.sortedByDescending { Duration.between(start(it), end(it)) }.forEach { s ->
        if (kept.none { start(s) < end(it) && end(s) > start(it) }) kept += s
    }
    return kept
}

/**
 * Reads a stretch of time. One damaged entry, such as steps that start and end at the same moment, makes Health Connect refuse the
 * whole stretch, so it is halved until only the few minutes around that entry are left out. An entry across a cut comes twice.
 */
internal suspend fun <T> salvage(from: Instant, to: Instant, read: suspend (Instant, Instant) -> List<T>): List<T> = try { read(from, to) } catch (e: IllegalArgumentException) {
    val half = java.time.Duration.between(from, to).dividedBy(2)
    if (half < java.time.Duration.ofMinutes(5)) emptyList() else salvage(from, from + half, read) + salvage(from + half, to, read)
}
