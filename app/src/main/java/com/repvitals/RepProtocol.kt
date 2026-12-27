package com.repvitals

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Noise REP wire format. Independently written from the public protocol notes of the OpenNoiseRep (MIT),
 * Kaya (MIT) and NoiseRepOS projects. Only commands in [ALLOWED] can be encoded: others can make the band
 * delete unsynced data (115, 121, 123), unbind, restart or change settings.
 */
object RepProtocol {
    const val INFO = 32
    const val INDEX = 112
    const val SERIES = 113
    const val BATTERY = 33
    const val LIVE = 164
    const val LIVE_REPORT = 165
    val ALLOWED = setOf(INFO, BATTERY, INDEX, SERIES, LIVE)
    const val CHUNK = 242

    const val M_ACTIVITY = 0; const val M_HR = 2; const val M_SPO2 = 4; const val M_TEMP = 8
    const val M_SLEEP = 15; const val M_NAP = 16; const val M_BATTERY = 23; const val M_SPORT = 20; const val M_STRESS = 22; const val M_BREATH = 19; const val M_21 = 21; const val M_27 = 27
    /** Sensible moments, 2020 to 2100: a damaged record can hold any number. */
    private val MOMENTS = 1_600_000_001L..4_102_444_800L
    /** One value per slot of the day. */
    val SLOTTED = setOf(M_HR, M_SPO2, M_TEMP, M_BREATH, M_21, M_STRESS, M_BATTERY, M_27)

    /** Sleep first: it is what NoiseFit clears first. */
    val WANTED = listOf(M_SLEEP, M_NAP, M_BREATH, M_HR, M_ACTIVITY, M_SPO2, M_TEMP, M_27, M_21, M_STRESS, M_SPORT, M_BATTERY)

    /** The band leaves these out of its list even when it has them, so they are always requested. */
    val UNLISTED = setOf(M_SLEEP, M_NAP, M_SPORT, M_ACTIVITY)
    /** A nap that starts from this hour on belongs to the next day's score. */
    const val NAP_CUT = 18

    // ---- Protobuf ------------------------------------------------------------------------
    class Field(val n: Int, val v: Long, val b: ByteArray?)

    /** Null if [d] isn't a well-formed message. */
    fun parse(d: ByteArray): List<Field>? {
        var i = 0
        fun varint(): Long? {
            var r = 0L; var shift = 0
            while (i < d.size && shift < 64) {
                val x = d[i++].toInt()
                r = r or ((x and 0x7f).toLong() shl shift)
                if (x and 0x80 == 0) return r
                shift += 7
            }
            return null
        }
        val out = mutableListOf<Field>()
        while (i < d.size) {
            val tag = varint() ?: return null
            val n = (tag ushr 3).toInt()
            if (n == 0) return null
            when ((tag and 7).toInt()) {
                0 -> out += Field(n, varint() ?: return null, null)
                1 -> { if (i + 8 > d.size) return null; i += 8 }
                5 -> { if (i + 4 > d.size) return null; i += 4 }
                2 -> {
                    val len = varint() ?: return null
                    if (len < 0 || len > d.size - i) return null
                    out += Field(n, 0, d.copyOfRange(i, i + len.toInt())); i += len.toInt()
                }
                else -> return null
            }
        }
        return out
    }

    fun List<Field>.num(n: Int): Long? = firstOrNull { it.n == n && it.b == null }?.v
    fun List<Field>.bytes(n: Int): ByteArray? = firstOrNull { it.n == n && it.b != null }?.b
    fun List<Field>.msg(n: Int): List<Field>? = bytes(n)?.let { parse(it) }

    fun varint(v: Long): ByteArray {
        val o = mutableListOf<Byte>(); var x = v
        do { val b = (x and 0x7f).toInt(); x = x ushr 7; o += (if (x != 0L) b or 0x80 else b).toByte() } while (x != 0L)
        return o.toByteArray()
    }
    fun int(n: Int, v: Long) = varint((n * 8).toLong()) + varint(v)
    fun sub(n: Int, b: ByteArray) = varint((n * 8 + 2).toLong()) + varint(b.size.toLong()) + b

    // ---- Requests ------------------------------------------------------------------------
    private fun command(type: Int, body: ByteArray = ByteArray(0)): ByteArray {
        require(type in ALLOWED) { "Command $type is not allowed" }
        return int(1, type.toLong()) + body
    }
    fun info() = command(INFO)
    fun battery() = command(BATTERY)
    fun index() = command(INDEX, sub(9, int(29, 3)))
    /** The band only answers for day starts, so the time is always 00:00:00. */
    fun series(d: LocalDate, metric: Int): ByteArray {
        val date = int(1, d.year.toLong()) + int(2, d.monthValue.toLong()) + int(3, d.dayOfMonth.toLong()) + int(4, 0) + int(5, 0) + int(6, 0)
        return command(SERIES, sub(9, sub(1, sub(1, date) + int(2, metric.toLong()))))
    }
    fun live(on: Boolean) = command(LIVE, sub(12, int(3, if (on) 0 else 1)))

    /** First frame announces the chunk count, then numbered chunks follow. */
    fun startFrame(chunks: Int) = byteArrayOf(0, 0, 0, 0, chunks.toByte(), (chunks shr 8).toByte())
    fun chunks(m: ByteArray, size: Int = CHUNK): List<ByteArray> =
        m.toList().chunked(size).mapIndexed { i, c -> byteArrayOf((i + 1).toByte(), ((i + 1) shr 8).toByte()) + c.toByteArray() }

    val ACK_START = byteArrayOf(0, 0, 1, 1)
    val ACK_END = byteArrayOf(0, 0, 1, 0)

    /** Reassembles one characteristic's incoming transfers. Chunks may arrive out of order. */
    class Assembler {
        class Out(val reply: ByteArray? = null, val message: ByteArray? = null, val ack: Int? = null)
        private var total = 0
        private val parts = sortedMapOf<Int, ByteArray>()
        fun feed(f: ByteArray): Out {
            if (f.size < 2) return Out()
            val seq = (f[0].toInt() and 0xff) or ((f[1].toInt() and 0xff) shl 8)
            if (seq == 0) {
                if (f.size >= 6 && f[2].toInt() == 0 && f[3].toInt() == 0) {
                    total = (f[4].toInt() and 0xff) or ((f[5].toInt() and 0xff) shl 8); parts.clear()
                    return Out(reply = if (total > 0) ACK_START else null)
                }
                return if (f.size >= 4 && f[2].toInt() == 1) Out(ack = f[3].toInt()) else Out()
            }
            if (seq > total) return Out()
            parts[seq] = f.copyOfRange(2, f.size)
            if (parts.size < total) return Out()
            val whole = parts.values.fold(ByteArray(0)) { a, b -> a + b }
            total = 0; parts.clear()
            return Out(reply = ACK_END, message = whole)
        }
    }

    // ---- Replies -------------------------------------------------------------------------
    fun type(m: ByteArray): Int? = parse(m)?.num(1)?.toInt()

    data class Info(val firmware: String, val model: String)
    /** The serial number and MAC address are also in this reply; they aren't needed, so they aren't kept. */
    fun decodeInfo(m: ByteArray): Info? = parse(m)?.msg(4)?.msg(1)?.let {
        Info(it.bytes(1)?.decodeToString().orEmpty(), it.bytes(4)?.decodeToString().orEmpty())
    }

    /** [charge]: 1 charging, 2 not charging, 3 full, 0 unknown. */
    data class Battery(val percent: Int, val charge: Int)
    private fun battery(f: List<Field>?): Battery? = f?.num(1)?.toInt()?.takeIf { it in 1..100 }?.let { Battery(it, (f.num(2) ?: 0).toInt()) }
    fun decodeBattery(m: ByteArray): Battery? = battery(parse(m)?.msg(4)?.msg(2))
    fun decodeLiveBattery(m: ByteArray): Battery? = battery(parse(m)?.msg(12)?.msg(4)?.msg(7))

    private fun date(f: List<Field>): LocalDate? =
        runCatching { LocalDate.of(f.num(1)!!.toInt(), f.num(2)!!.toInt(), f.num(3)!!.toInt()) }.getOrNull()

    fun decodeIndex(m: ByteArray): List<Pair<LocalDate, Int>> =
        parse(m)?.msg(9)?.msg(2).orEmpty().filter { it.n == 1 }.mapNotNull { e ->
            val f = e.b?.let { parse(it) } ?: return@mapNotNull null
            val d = f.msg(1)?.let { date(it) } ?: return@mapNotNull null
            d to (f.num(2) ?: 0).toInt()
        }

    class Series(val date: LocalDate, val metric: Int, val body: List<Field>) { /** Where the phone was when this was read. */ var zone: ZoneId? = null }
    /** The container field differs per metric, so look for the one that names a date and a metric. */
    fun decodeSeries(m: ByteArray): Series? = decodeAll(m).firstOrNull()
    /** A reply can carry more than one record, for instance a night and a nap. */
    fun decodeAll(m: ByteArray): List<Series> = buildList {
        parse(m)?.msg(9).orEmpty().forEach { f ->
            val body = f.b?.let { parse(it) } ?: return@forEach
            val entry = body.msg(1) ?: return@forEach
            val d = entry.msg(1)?.let { date(it) } ?: return@forEach
            add(Series(d, (entry.num(2) ?: 0).toInt(), body))
        }
    }

    fun decodeLiveHr(m: ByteArray): Int? = parse(m)?.msg(12)?.msg(4)?.num(4)?.toInt()?.takeIf { it in 25..240 }

    /** Today's step total from a live report. */
    fun decodeLiveSteps(m: ByteArray): Int? = parse(m)?.msg(12)?.msg(4)?.let { (it.num(1) ?: 0).toInt() }?.takeIf { it in 0..200000 }

    /** The last slot has a value, so the band was done with that day. */
    fun ended(s: Series) = (s.body.bytes(3) ?: s.body.bytes(2))?.lastOrNull()?.let { it.toInt() != -1 } ?: true
    /** There is a record inside, readable or not. */
    fun holds(m: ByteArray) = parse(m)?.bytes(9)?.isNotEmpty() == true

    /** How much a reply holds, so a cleared one never replaces a fuller saved copy. */
    fun richness(s: Series): Int = when (s.metric) {
        M_SLEEP -> if ((s.body.num(2) ?: 0) == 0L) 0 else 1
        M_NAP -> decodeNaps(s, ZoneId.systemDefault()).size
        M_SPORT -> s.body.msg(2).orEmpty().size
        M_ACTIVITY -> steps(s)
        else -> slots(s, if (s.metric == M_TEMP) 2 else 1).size
    }

    /**
     * The new reply with slots it lacks filled in from the old one, or null if the two don't line up. A band cleared at noon
     * sends only the afternoon, and neither half may be lost.
     */
    fun mergeSlots(old: ByteArray, new: ByteArray): ByteArray? {
        val a = decodeSeries(old) ?: return null; val b = decodeSeries(new) ?: return null
        if (a.date != b.date || a.metric != b.metric || (b.metric !in SLOTTED && b.metric != M_ACTIVITY)) return null
        val x = a.body.bytes(3) ?: a.body.bytes(2) ?: return null; val y = b.body.bytes(3) ?: b.body.bytes(2) ?: return null
        val w = if (b.metric == M_TEMP || b.metric == M_ACTIVITY) 2 else 1
        if (x.size != y.size || y.size < 24) return null
        fun empty(v: ByteArray, i: Int) = (0 until w).all { v[i + it].toInt() == 0 } || (0 until w).all { v[i + it].toInt() and 0xff == 0xff }
        val m = y.copyOf()
        for (i in 0..m.size - w step w) if (empty(y, i) && !empty(x, i)) x.copyInto(m, i, i, i + w)
        val at = (0..new.size - y.size).firstOrNull { o -> y.indices.all { new[o + it] == y[it] } } ?: return null
        val whole = new.copyOf().also { m.copyInto(it, at) }
        // Only trust the result if it reads back as intended.
        return whole.takeIf { decodeSeries(it)?.let { s -> s.date == b.date && s.metric == b.metric && (s.body.bytes(3) ?: s.body.bytes(2)).contentEquals(m) } == true }
    }

    /** Start and end of everything in a list of naps or walks. */
    fun spans(s: Series): List<Pair<LocalDateTime, LocalDateTime>> = ZoneId.systemDefault().let { z ->
        if (s.metric == M_NAP) decodeNaps(s, z).map { it.start to it.end } else sports(listOf(s), z).map { it.start to it.start.plusMinutes(it.minutes.toLong()) } }

    fun steps(s: Series): Int {
        val sum = s.body.bytes(3)?.let { b -> (0 until b.size / 2).sumOf { val v = ((b[2 * it].toInt() and 0xff) shl 8) or (b[2 * it + 1].toInt() and 0xff); if (v == 0xffff) 0 else v } }
        return maxOf(s.body.num(9)?.toInt() ?: 0, sum ?: 0) // more by the hour: the band's count started again that day, and both parts are here
    }

    // ---- Turning replies into daily readings ---------------------------------------------
    /** Slot values with their local time; 0 and all-ones mean "no reading". */
    /** The day's pulse as 288 averages of five minutes. */
    fun bins(s: Series): List<Double?> { val b = slots(s).filter { it.second in 25..240 }.groupBy({ (it.first.hour * 60 + it.first.minute) / 5 }, { it.second }); return List(288) { b[it]?.average() } }
    fun slots(s: Series, width: Int = 1): List<Pair<LocalDateTime, Int>> {
        val b = s.body.bytes(3) ?: s.body.bytes(2) ?: return emptyList()
        val n = b.size / width
        if (n == 0 || 86400 % n != 0) return emptyList()
        return (0 until n).mapNotNull { i ->
            val v = if (width == 1) b[i].toInt() and 0xff else ((b[2 * i].toInt() and 0xff) shl 8) or (b[2 * i + 1].toInt() and 0xff)
            if (v == 0 || v == (if (width == 1) 0xff else 0xffff)) null else s.date.atStartOfDay().plusSeconds(i * (86400L / n)) to v
        }
    }

    class StepSlot(val start: LocalDateTime, val end: LocalDateTime, var steps: Double)
    /** The band's own timed steps, in order. */
    fun stepSlots(all: List<Series>): List<StepSlot> = all.filter { it.metric == M_ACTIVITY }.associateBy { it.date }.values.flatMap { s ->
        val len = 86400L / ((s.body.bytes(3)?.size ?: 0) / 2).coerceAtLeast(1)
        slots(s, 2).map { (t, n) -> StepSlot(t, t.plusSeconds(len), n.toDouble()) }
    }.sortedBy { it.start }

    /** Share of a period with a pulse reading, or null if the band hasn't reported that period yet. */
    fun worn(all: List<Series>, from: LocalDateTime, to: LocalDateTime): Double? {
        val hr = all.filter { it.metric == M_HR }
        var total = 0; var unknown = 0; var pulse = 0
        var d = from.toLocalDate()
        while (d <= to.toLocalDate()) {
            val b = hr.lastOrNull { it.date == d }?.let { it.body.bytes(3) ?: it.body.bytes(2) }
            val n = b?.size?.takeIf { it > 0 && 86400 % it == 0 } ?: 1440
            // A past day the band never reported, although it reported a later one, was a day off the wrist.
            // If it did report steps for that day, only the pulse record is missing, so nothing can be said.
            val gone = b == null && hr.any { it.date > d } && all.none { it.metric == M_ACTIVITY && it.date == d && steps(it) > 0 }
            for (i in 0 until n) {
                val t = d.atStartOfDay().plusSeconds(i * (86400L / n))
                if (t < from || t >= to) continue
                total++
                val v = if (b != null) b[i].toInt() and 0xff else if (gone) 0 else 0xff
                if (v == 0xff) unknown++ else if (v != 0) pulse++
            }
            d = d.plusDays(1)
        }
        return if (total == 0 || unknown * 2 > total) null else pulse.toDouble() / total
    }

    class Night(val start: LocalDateTime, val end: LocalDateTime, val values: Map<Metric, Double>)

    fun decodeSleep(s: Series, zone: ZoneId): Night? {
        val f = s.body
        if ((f.num(2) ?: 0) == 0L) return null
        fun t(n: Int) = f.num(n)?.takeIf { it in MOMENTS }?.let { java.time.Instant.ofEpochSecond(it).atZone(zone).toLocalDateTime() }
        val start = t(3) ?: return null
        val end = t(4) ?: return null
        fun h(n: Int) = (f.num(n) ?: 0) / 3600.0
        val span = h(4) - h(3) // real time, also in the night the clocks change
        val awake = h(10); val light = h(11); val deep = h(12); val rem = h(13)
        val staged = light + deep + rem
        val asleep = if (staged > 0) staged else h(5)
        if (span !in .5..18.0 || asleep !in .25..(span * 1.1)) return null
        val v = mutableMapOf(Metric.SLEEP to asleep)
        // Trust the stage split only when it adds up to the time in bed.
        if (deep + rem > 0 && staged + awake in span * .85..span * 1.15) { v[Metric.AWAKE] = awake; v[Metric.DEEP] = deep; v[Metric.REM] = rem }
        return Night(start, end, v)
    }

    /** [exact] is false when it was only seen through breathing readings, which can miss part of it. */
    data class Nap(val start: LocalDateTime, val end: LocalDateTime, val hours: Double, val exact: Boolean) {
        fun meets(o: Nap) = start < o.end && o.start < end
        val day: LocalDate get() = napDay(start)
    }
    /** Before 6 pm a nap counts today, from 6 pm on tomorrow. */
    fun napDay(start: LocalDateTime): LocalDate = start.toLocalDate().plusDays(if (start.hour >= NAP_CUT) 1 else 0)
    /** The band's own list of naps: asleep, awake, and seconds slept. */
    fun decodeNaps(s: Series, zone: ZoneId): List<Nap> = s.body.msg(2).orEmpty().filter { it.n == 1 && it.b != null }.mapNotNull { f ->
        val n = parse(f.b!!) ?: return@mapNotNull null
        fun t(i: Int) = n.num(i)?.takeIf { it in MOMENTS }?.let { java.time.Instant.ofEpochSecond(it).atZone(zone).toLocalDateTime() }
        val a = t(2) ?: return@mapNotNull null; val b = t(3) ?: return@mapNotNull null
        val span = ((n.num(3) ?: 0L) - (n.num(2) ?: 0L)) / 3600.0
        // Under 15 minutes asleep isn't a nap. Without the time slept, the whole stretch counts.
        val slept = ((n.num(4) ?: 0) / 3600.0).takeIf { it > 0 && it <= span * 1.05 } ?: span
        if (span > 8 || slept < .25) null else Nap(a, b, slept, true)
    }

    /** [kind]: 0 awake, 1 light, 2 deep, 3 REM. */
    data class Stage(val start: LocalDateTime, val end: LocalDateTime, val kind: Int) { val minutes get() = java.time.Duration.between(start, end).seconds / 60.0 }
    /** The night step by step. */
    fun decodeStages(s: Series, zone: ZoneId): List<Stage> = s.body.msg(14).orEmpty().filter { it.n == 1 && it.b != null }.mapNotNull { f ->
        val n = parse(f.b!!) ?: return@mapNotNull null
        val a = n.num(1)?.takeIf { it in MOMENTS } ?: return@mapNotNull null; val len = n.num(2)?.takeIf { it in 1..36_000 } ?: return@mapNotNull null
        val k = (n.num(3) ?: 0).toInt().takeIf { it in 0..3 } ?: return@mapNotNull null
        fun t(x: Long) = java.time.Instant.ofEpochSecond(x).atZone(zone).toLocalDateTime()
        Stage(t(a), t(a + len), k)
    }.sortedBy { it.start }.fold(mutableListOf()) { l, x -> val p = l.lastOrNull(); if (p != null && p.kind == x.kind && java.time.Duration.between(p.end, x.start).seconds in -60..60) l[l.lastIndex] = Stage(p.start, maxOf(p.end, x.end), p.kind) else l += x; l }

    /** What the band adds about one night: its stages, and how long falling asleep and lying in bed took, in minutes. */
    class NightDetail(val stages: List<Stage>, val latency: Double?, val inBed: Double?, val parts: List<Pair<LocalDateTime, LocalDateTime>> = emptyList()) {
        /** Times awake of a minute or more between falling asleep and finally waking. */
        val awake: List<Stage> = run {
            val from = stages.firstOrNull { it.kind != 0 }?.start; val to = listOfNotNull(stages.lastOrNull { it.kind != 0 }?.end, parts.takeIf { it.size > 1 }?.last()?.second).maxOrNull()
            stages.filter { it.kind == 0 && it.minutes >= 1 && from != null && to != null && it.start > from && it.end < to }
        }
    }
    fun nights(all: List<Series>, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, NightDetail> = sleeps(all, zone).first.mapValues { (_, l) ->
        val first = l.first(); val span = java.time.Duration.between(first.start, first.end).toMinutes()
        val stages = l.flatMapIndexed { i, p -> listOfNotNull(l.getOrNull(i - 1)?.let { Stage(it.end, p.start, 0) }?.takeIf { it.minutes > 0 }) + p.record?.let { decodeStages(it, it.zone ?: zone) }.orEmpty() }
        NightDetail(if (l.any { p -> p.record != null && stages.any { it.kind != 0 && it.start >= p.start && it.start < p.end } }) stages else emptyList(),
            first.record?.body?.num(7)?.div(60.0)?.takeIf { it in 0.5..240.0 }, if (l.size > 1) null else first.record?.body?.num(6)?.div(60.0)?.takeIf { it >= span * .9 && it <= span + 300 }, l.map { it.start to it.end }) }

    /** One stretch of sleep. [record] is null when it comes from the nap list or from breathing. */
    class Part(val start: LocalDateTime, val end: LocalDateTime, val values: Map<Metric, Double>, val record: Series?) { val hours get() = values.getValue(Metric.SLEEP) }

    /** Waking up and falling asleep again is one night: up to 2 hours apart between 8 pm and 8 am, or 45 minutes at any time. */
    fun joins(end: LocalDateTime, start: LocalDateTime): Boolean {
        fun dark(t: LocalDateTime) = t.hour >= 20 || t.hour < 8
        return java.time.Duration.between(end, start).toMinutes() in 0..(if (dark(end) && dark(start)) 120 else 45)
    }
    /** Nodding off in front of the TV isn't the start of the night: under an hour, begun before 9 pm, then up for 45 minutes or more. */
    fun doze(start: LocalDateTime, end: LocalDateTime, next: LocalDateTime) = start.hour in 9..20 && java.time.Duration.between(start, end).toMinutes() < 60 && java.time.Duration.between(end, next).toMinutes() >= 45
    /** A short sleep that starts between 9 am and 9 pm is a nap, even if the night itself is missing. */
    fun onlyNap(start: LocalDateTime, hours: Double) = hours < 3 && start.hour in 9..20
    /** The day a night belongs to: the one you wake up on, also when you have only slept until just before midnight so far. */
    fun nightDay(start: LocalDateTime, end: LocalDateTime): LocalDate = end.toLocalDate().plusDays(if (start.hour >= 20 && start.toLocalDate() == end.toLocalDate()) 1 else 0)

    /** Each night with all its parts, and the naps. */
    fun sleeps(all: List<Series>, zone: ZoneId): Pair<Map<LocalDate, List<Part>>, List<Nap>> {
        val parts = mutableListOf<Part>()
        // One that runs a little into another keeps the part of it that is its own, if that is 15 minutes or more.
        fun add(p: Part) {
            val over = parts.filter { it.start < p.end && p.start < it.end }; if (over.isEmpty()) { parts += p; return }
            val a = p.start to over.minOf { it.start }; val b = over.maxOf { it.end } to p.end
            fun min(r: Pair<LocalDateTime, LocalDateTime>) = java.time.Duration.between(r.first, r.second).toMinutes()
            val own = if (min(a) > min(b)) a else b; if (min(own) < 15 || parts.any { it.start < own.second && own.first < it.end }) return
            parts += Part(own.first, own.second, mapOf(Metric.SLEEP to minOf(p.hours, min(own) / 60.0)), null)
        }
        // The same sleep can be held twice, once from a sync in the middle of it. The longest one counts.
        all.filter { it.metric == M_SLEEP }.mapNotNull { s -> decodeSleep(s, s.zone ?: zone)?.let { Part(it.start, it.end, it.values, s) } }.sortedByDescending { it.hours }.forEach(::add)
        all.filter { it.metric == M_NAP }.flatMap { decodeNaps(it, it.zone ?: zone) }.sortedByDescending { it.hours }.forEach { add(Part(it.start, it.end, mapOf(Metric.SLEEP to it.hours), null)) }
        val chains = parts.sortedBy { it.start }.fold(mutableListOf<MutableList<Part>>()) { l, p -> if (l.isNotEmpty() && joins(l.last().last().end, p.start) && !(l.last().size == 1 && doze(l.last().last().start, l.last().last().end, p.start))) l.last() += p else l += mutableListOf(p); l }
        val nights = mutableMapOf<LocalDate, MutableList<Part>>()
        chains.filter { c -> c.any { it.record != null } && !onlyNap(c.first().start, c.sumOf { it.hours }) }.groupBy { nightDay(it.first().start, it.last().end) }
            .forEach { (d, l) -> nights[d] = l.maxBy { c -> c.sumOf { it.hours } } }
        val used = nights.values.flatten().toSet()
        // Read in the middle of the night, or cleared by NoiseFit, the record can lack a part that the breathing still shows.
        val breath = runs(all.filter { it.metric == M_BREATH }.flatMap { slots(it) }.filter { it.second in 5..40 }.map { it.first }.sorted(), 5)
        val hr = all.filter { it.metric == M_HR }.flatMap { slots(it) }.filter { it.second in 25..240 }.sortedBy { it.first }
        nights.values.forEach { n ->
            val near = n.first().start.minusHours(6); val far = n.last().end.plusHours(6)
            val free = breath.filter { it.first >= near && it.second <= far }.flatMap { r -> parts.fold(listOf(r)) { l, p -> l.flatMap { (a, b) -> if (b <= p.start || a >= p.end) listOf(a to b) else listOf(a to p.start, p.end to b).filter { it.first < it.second } } } }
                // Breathing that simply runs on after the record needs an hour to count; the edges never match exactly.
                .filter { (a, b) -> java.time.Duration.between(a, b).toMinutes() >= if (parts.any { it.end == a || it.start == b }) 60 else 20 }
                // Breathing stops before the sleep does, so the pulse fills in the rest, as it does for naps. It never runs into a recorded part.
                .let { l -> wholeNaps(l, hr.filter { it.first >= near && it.first < far }, 4) }.map { w -> val mid = w.start.plusSeconds(java.time.Duration.between(w.start, w.end).seconds / 2)
                    (parts.map { it.end }.filter { it > w.start && it <= mid }.maxOrNull() ?: w.start) to (parts.map { it.start }.filter { it < w.end && it >= mid }.minOrNull() ?: w.end) }
            fun part(r: Pair<LocalDateTime, LocalDateTime>) = Part(r.first, r.second, mapOf(Metric.SLEEP to java.time.Duration.between(r.first, r.second).toMinutes() / 60.0), null)
            while (true) { val r = free.firstOrNull { it.first >= n.last().end && joins(n.last().end, it.first) } ?: break; n.add(part(r)) }
            while (true) { val r = free.lastOrNull { it.second <= n.first().start && joins(it.second, n.first().start) && !doze(it.first, it.second, n.first().start) } ?: break; n.add(0, part(r)) }
        }
        return nights to parts.filter { it !in used }.map { Nap(it.start, it.end, it.hours, true) }
    }
    /** Stretches of five-minute readings with no more than [gap] minutes missing. */
    private fun runs(t: List<LocalDateTime>, gap: Long): List<Pair<LocalDateTime, LocalDateTime>> = t.fold(mutableListOf()) { l, x ->
        val p = l.lastOrNull(); if (p != null && x <= p.second.plusMinutes(gap)) l[l.lastIndex] = p.first to maxOf(p.second, x.plusMinutes(5)) else l += x to x.plusMinutes(5); l }

    /** Walks and runs the band noticed by itself. */
    data class Sport(val start: LocalDateTime, val minutes: Int, val run: Boolean, val walk: Boolean, val steps: Int, val kcal: Int)
    fun sports(all: List<Series>, zone: ZoneId = ZoneId.systemDefault()): List<Sport> = all.filter { it.metric == M_SPORT }.flatMap { s -> s.body.msg(2).orEmpty().filter { it.n == 1 && it.b != null }.mapNotNull { f ->
        val n = parse(f.b!!) ?: return@mapNotNull null; val a = n.num(3)?.takeIf { it in MOMENTS } ?: return@mapNotNull null; val len = n.num(4)?.takeIf { it in 60..86_400 } ?: return@mapNotNull null
        Sport(java.time.Instant.ofEpochSecond(a).atZone(s.zone ?: zone).toLocalDateTime(), (len / 60).toInt(), n.num(1) == 2L, n.num(1) == 1L, (n.num(5) ?: 0).toInt(), (n.num(6) ?: 0).toInt()) } }.sortedByDescending { it.minutes }
        .fold(mutableListOf<Sport>()) { l, x -> if (l.none { it.start < x.start.plusMinutes(x.minutes.toLong()) && x.start < it.start.plusMinutes(it.minutes.toLong()) }) l += x; l }.sortedBy { it.start }

    /** The band's own day total of metres walked and calories burned. */
    data class Moved(val metres: Int, val kcal: Int, val hourly: List<Int>)
    fun moved(s: Series): Moved {
        fun hours(n: Int) = s.body.bytes(n)?.let { b -> (0 until b.size / 2).map { val v = ((b[2 * it].toInt() and 0xff) shl 8) or (b[2 * it + 1].toInt() and 0xff); if (v == 0xffff) 0 else v } }.orEmpty()
        return Moved(hours(5).sum(), s.body.num(10)?.toInt()?.takeIf { it > 0 } ?: hours(7).sum(), hours(3).takeIf { it.size == 24 }.orEmpty())
    }

    /** Joins and lengthens stretches of sleeping [breath] where the pulse stayed as low as it was while asleep. A pulse alone never makes a nap. */
    fun wholeNaps(breath: List<Pair<LocalDateTime, LocalDateTime>>, hr: List<Pair<LocalDateTime, Int>>, late: Int = 3): List<Nap> {
        fun median(a: LocalDateTime, b: LocalDateTime) = hr.filter { it.first >= a && it.first < b }.map { it.second }.sorted().let { if (it.size < 5) null else it[it.size / 2] }
        fun calm(t: LocalDateTime, level: Int?) = level != null && median(t, t.plusMinutes(5))?.let { it <= level + 4 } == true
        val l = mutableListOf<Pair<LocalDateTime, LocalDateTime>>()
        for (n in breath) {
            val p = l.lastOrNull(); val gap = p?.let { java.time.Duration.between(it.second, n.first).toMinutes() }
            val level = p?.let { listOfNotNull(median(it.first, it.second), median(n.first, n.second)).maxOrNull() }
            if (p != null && gap!! <= 45 && (0 until gap step 5).all { calm(p.second.plusMinutes(it), level) }) l[l.lastIndex] = p.first to n.second else l += n
        }
        return l.mapIndexed { i, (a, end) ->
            val level = median(a, end)
            // The last breathing reading can fall in the minutes of waking up, when the pulse has already jumped.
            val b = if (level != null && end > a.plusMinutes(10) && (median(end.minusMinutes(5), end) ?: 0) > level + 4) end.minusMinutes(5) else end
            var from = a; var to = b
            // Breathing starts a little after sleep does. More than 15 minutes either way would be a guess; [late] steps of 5 at the end, where a night may go on for longer.
            repeat(3) { val t = from.minusMinutes(5); if (from == a.minusMinutes(5L * it) && (i == 0 || t >= l[i - 1].second) && calm(t, level)) from = t }
            repeat(late) { if (to == b.plusMinutes(5L * it) && (i == l.lastIndex || to.plusMinutes(5) <= l[i + 1].first) && calm(to, level)) to = to.plusMinutes(5) }
            Nap(from, to, java.time.Duration.between(from, to).toMinutes() / 60.0, false)
        }
    }

    /** The bare shape of a sleep record, to compare with NoiseFit when a nap is missing. */
    fun outline(s: Series, zone: ZoneId = ZoneId.systemDefault()): String = (if (s.metric == M_NAP) s.body.msg(2).orEmpty().mapNotNull { f -> f.b?.let { parse(it) } }.map { "entry (" + outline(Series(s.date, -1, it), zone) + "), " }.joinToString("") else "") + s.body.joinToString(", ") { f -> "${f.n}: " + when {
        f.b != null -> "${f.b.size} bytes"
        f.v in MOMENTS -> java.time.Instant.ofEpochSecond(f.v).atZone(zone).format(java.time.format.DateTimeFormatter.ofPattern("d MMM HH:mm"))
        else -> "${f.v}" } }

    /** Blood oxygen through one night. An average of a few readings can mislead, so [enough] asks for an hour of them, spread over three. That limit is our own: no brand publishes one. */
    class Oxygen(val points: List<Pair<LocalDateTime, Int>>, val from: LocalDateTime, val to: LocalDateTime) {
        private val fives = points.map { it.first.toLocalDate() to it.first.toSecondOfDay() / 300 }.distinct().size
        val enough = fives >= LEAST && points.map { it.first.toLocalDate() to it.first.hour }.distinct().size >= 3
        val average get() = points.map { it.second }.average()
        /** The first of the lowest readings. */
        val lowest = points.minByOrNull { it.second }
        /** The lowest stands by itself: what was read within a quarter of an hour of it is at least 3 points higher. On a wrist that is often movement. */
        val alone = lowest?.let { l -> points.filter { it !== l && java.time.Duration.between(it.first, l.first).abs().toMinutes() <= 15 }.let { near -> near.isNotEmpty() && near.all { it.second >= l.second + 3 } } } ?: false
        private fun LocalDateTime.toSecondOfDay() = toLocalTime().toSecondOfDay()
        companion object { const val LEAST = 12
            fun of(all: List<Pair<LocalDateTime, Int>>, from: LocalDateTime, to: LocalDateTime) = Oxygen(all.filter { it.first in from..to }.sortedBy { it.first }.distinctBy { it.first }, from, to) }
    }

    /** Decodes everything held for a set of days. Heart rate from the evening before counts towards a night. */
    fun daily(all: List<Series>, profile: Profile?, zone: ZoneId = ZoneId.systemDefault(), found: MutableList<Nap>? = null, skip: List<DayLog.Span> = emptyList(), known: Days = emptyMap(), oxygen: MutableMap<LocalDate, Oxygen>? = null): Days {
        val out = mutableMapOf<LocalDate, MutableMap<Metric, Double>>()
        fun put(d: LocalDate, m: Metric, v: Double) { out.getOrPut(d) { mutableMapOf() }[m] = v }
        fun of(m: Int) = all.filter { it.metric == m }
        val hr = of(M_HR).flatMap { slots(it) }.filter { it.second in 25..240 }.sortedBy { it.first }
        val breath = of(M_BREATH).flatMap { slots(it) }.filter { it.second in 5..40 }.sortedBy { it.first }
        val spo2 = of(M_SPO2).flatMap { slots(it) }.filter { it.second in 70..100 }
        val temp = of(M_TEMP).flatMap { slots(it, 2) }.map { it.first to it.second / 100.0 }.filter { it.second in 25.0..42.0 }

        val nights = mutableMapOf<LocalDate, Pair<LocalDateTime, LocalDateTime>>()
        fun hour(d: LocalDate, t: LocalDateTime) = java.time.Duration.between(d.atStartOfDay(), t).seconds / 3600.0
        val (whole, apart) = sleeps(all, zone); val naps = apart.toMutableList()
        whole.forEach { (d, l) ->
            nights[d] = l.first().start to l.last().end
            put(d, Metric.BED, hour(d, l.first().start)); put(d, Metric.WAKE, hour(d, l.last().end)); put(d, Metric.SLEEP, l.sumOf { it.hours })
            // Time up between two parts is time awake. Stages only count when every part has them.
            if (l.any { Metric.AWAKE in it.values }) put(d, Metric.AWAKE, l.sumOf { it.values[Metric.AWAKE] ?: 0.0 } + l.zipWithNext { a, b -> hour(d, b.start) - hour(d, a.end) }.sum())
            for (m in listOf(Metric.DEEP, Metric.REM)) if (l.all { m in it.values }) put(d, m, l.sumOf { it.values.getValue(m) })
        }
        // Breathing is recorded only while asleep, so it marks the night if NoiseFit already took the sleep record.
        // The sleep time it gives is an estimate: it is stored without stages, which is how the app labels it.
        all.filter { it.metric != M_SLEEP && it.metric != M_NAP }.map { it.date }.distinct().filter { it !in nights }.forEach { d ->
            // A nap the band recorded is counted by itself, never inside the night too.
            val free = breath.filter { b -> naps.none { b.first >= it.start && b.first < it.end } }
            val s = free.filter { it.first >= d.atStartOfDay().minusHours(5) && it.first < d.atTime(12, 0) }.toMutableList()
            // Someone who sleeps by day: follow the same sleep past noon.
            if (s.isNotEmpty()) for (b in free) if (b.first > s.last().first && b.first < d.atTime(20, 0)) { if (java.time.Duration.between(s.last().first, b.first).toMinutes() <= 30) s += b else break }
            runs(s.map { it.first }, 15).let { r -> if (r.size > 1 && doze(r[0].first, r[0].second, r[1].first)) s.removeAll { it.first < r[0].second } }
            if (s.size >= 24) {
                nights[d] = s.first().first to s.last().first
                val slot = s.zipWithNext { a, b -> java.time.Duration.between(a.first, b.first).seconds }.min()
                val asleep = s.size * slot / 3600.0; val from = s.first().first; val to = s.last().first
                put(d, Metric.SLEEP, asleep)
                // A stray reading in the evening isn't a bedtime, so the times only count when they fit the amount, or when the longer stretches make one night.
                val solid = runs(s.map { it.first }, 15).filter { java.time.Duration.between(it.first, it.second).toMinutes() >= 20 }
                val one = solid.isNotEmpty() && solid.zipWithNext().all { (a, b) -> joins(a.second, b.first) }
                if (one || asleep >= .85 * java.time.Duration.between(from, to).seconds / 3600.0) {
                    var bed = if (one) solid.first().first else from; var wake = if (one) solid.last().second else to; var more = 0.0
                    // The band may have listed the last part of the night as a nap.
                    for (n in naps.sortedBy { it.start }) if (n.start >= wake && joins(wake, n.start)) { wake = n.end; more += n.hours; naps -= n }
                    for (n in naps.sortedByDescending { it.start }) if (n.end <= bed && joins(n.end, bed) && !doze(n.start, n.end, bed)) { bed = n.start; more += n.hours; naps -= n }
                    nights[d] = bed to wake; put(d, Metric.SLEEP, asleep + more); put(d, Metric.BED, hour(d, bed)); put(d, Metric.WAKE, hour(d, wake))
                }
            }
        }
        // Breathing recorded well after waking marks a nap the band kept no record for. It can miss part of one, so the pulse fills in the rest.
        all.asSequence().map { it.date }.distinct().sorted().toList().forEach { d -> val w = nights[d]
            val from = w?.second?.plusMinutes(60) ?: d.atTime(9, 0)
            val seen = wholeNaps(runs(breath.map { it.first }.filter { it >= from.minusHours(if (w == null) 1 else 0) && it < d.atTime(21, 0) }, 10), hr).filter { n -> n.start >= from && n.hours >= 1 / 3.0 && naps.none { it.meets(n) } }
            // No night at all, but hours of sleep by day: that was the day's sleep.
            // The band may have listed that sleep as a nap.
            val main = if (w == null) (seen.filter { it.hours >= 3 && it.start.hour < NAP_CUT } + naps.filter { it.hours >= 3 && it.start.hour !in NAP_CUT..19 && nightDay(it.start, it.end) == d }).maxByOrNull { it.hours } else null
            if (main != null) naps -= main
            if (main != null) { nights[d] = main.start to main.end; put(d, Metric.SLEEP, main.hours); put(d, Metric.BED, hour(d, main.start)); put(d, Metric.WAKE, hour(d, main.end)) }
            // In the evening it could be the start of the coming night, so it waits until that night is known to be apart.
            seen.filter { n -> n !== main && (n.start.hour < NAP_CUT || nights[d.plusDays(1)]?.first?.let { n.end <= it && (!joins(n.end, it) || doze(n.start, n.end, it)) } == true) }.forEach { naps += it }
        }
        nights.forEach { (d, w) ->
            fun <T> night(l: List<Pair<LocalDateTime, T>>) = l.filter { it.first >= w.first && it.first <= w.second }.map { it.second }
            night(hr).let { if (it.size >= 120) put(d, Metric.RHR, percentile(it.map { x -> x.toDouble() }, .10)) }
            night(breath).let { if (it.size >= 6) put(d, Metric.RESP, it.average()) }
            Oxygen.of(spo2, w.first, w.second).let { if (it.enough) put(d, Metric.SPO2, it.average); oxygen?.put(d, it) }
            night(temp).let { if (it.size >= 6) put(d, Metric.SKIN_TEMP, it.average()) }
        }
        naps.groupBy { it.day }.forEach { (d, l) -> put(d, Metric.NAP, l.sumOf { it.hours }) }
        found?.addAll(naps.sortedBy { it.start })
        of(M_ACTIVITY).forEach { s ->
            // Zero usually means the band was cleared, and would drag averages down.
            steps(s).takeIf { it in 1..200000 }?.let { put(s.date, Metric.STEPS, it.toDouble()) }
        }
        val rests = if (profile == null) out else Insights.rests(out, known)
        if (profile != null) hr.groupBy { it.first.toLocalDate() }.forEach { (d, s) ->
            if (Scoring.enough(s.map { it.first.atZone(zone).toInstant().toEpochMilli() }, d)) put(d, Metric.TRIMP, Scoring.trimp(s.map { x -> x.first.atZone(zone).toInstant().toEpochMilli() to if (skip.any { x.first >= it.from && x.first < it.to }) 0.0 else x.second.toDouble() }, // no workout: counts like rest
                Insights.restFor(rests, d), profile.maxHr(d), profile.male, capMin = 2.0))
        }
        return out
    }
}
