package com.repvitals

import com.repvitals.RepProtocol.int
import com.repvitals.RepProtocol.sub
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

private fun entry(d: LocalDate, m: Int) = sub(1, sub(1, int(1, d.year.toLong()) + int(2, d.monthValue.toLong()) + int(3, d.dayOfMonth.toLong())) + int(2, m.toLong()))
internal fun replyBytes(d: LocalDate, m: Int, body: ByteArray) = int(1, 113) + sub(9, sub(6, entry(d, m) + body))
internal fun reply(d: LocalDate, m: Int, body: ByteArray) = RepProtocol.decodeSeries(replyBytes(d, m, body))!!

class RepProtocolTest {
    private fun st(n: Double) = mapOf(day to mapOf(Metric.STEPS to n))
    private fun ms(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    @Test fun losingPhoneAccessNeverAddsTheWalkAgain() {
        val none = PhoneDays(emptyMap(), emptyMap()); val two = Saved().with(st(3000.0), none, true).with(emptyMap(), PhoneDays(st(2000.0), st(2000.0)), true)
        assertEquals(5000.0, two.with(st(5000.0), none, true).merged()[day]!![Metric.STEPS]!!, 0.0)
    }
    @Test fun theEveningNoteKnowsTheAfternoon() {
        val noon = Saved().with(st(4000.0), PhoneDays(st(100.0), st(100.0)), true)
        assertEquals(10100.0, noon.with(emptyMap(), PhoneDays(st(6100.0), st(6100.0)), false).merged()[day]!![Metric.STEPS]!!, 0.0)
    }
    @Test fun aLongWeekendIsSharedByItsDays() {
        val a = LocalDate.of(2026, 12, 20); val l = PhoneSteps.split(StepSpan(ms(a, 10), ms(a.plusDays(3), 9), 18000), zone)
        fun d(x: Long) = java.time.Instant.ofEpochMilli(x).atZone(zone).toLocalDate()
        assertEquals(18000L, l.sumOf { it.steps }); assertEquals(4, l.size); assertTrue(l.all { d(it.start) == d(it.end - 1) && it.steps > 0 })
    }
    @Test fun aClockSetAheadInventsNoSteps() = assertEquals(300L, PhoneSteps.spans(listOf(ms(day, 10) to 1000L, ms(day.plusDays(1), 10) to 1200L, ms(day, 12) to 1300L)).sumOf { it.steps })
    @Test fun aFlightNeverCountsAnOldWalkAgain() {
        val next = day.plusDays(1); val steps = ByteArray(192).also { for (i in listOf(48, 50)) { it[i] = 5; it[i + 1] = 0xDC.toByte() } } // 1500 at 6:00 and at 6:15
        val all = listOf(reply(day, 2, sub(3, ByteArray(1440) { if (it in 1140 until 1260) 0 else 70 })), reply(next, 2, sub(3, ByteArray(1440) { 70 })), reply(next, 0, sub(3, steps))).onEach { it.zone = zone }
        for (z in listOf(zone, ZoneId.of("America/New_York"))) assertEquals(0.0, PhoneSteps.unworn(listOf(StepSpan(ms(next, 6), ms(next, 6, 30), 3000)), all, z).extra.values.sumOf { it[Metric.STEPS] ?: 0.0 }, 0.0)
    }
    @Test fun aWalkKeepsItsTimeAfterAFlight() {
        val s = reply(day, 20, sub(2, sub(1, int(1, 1) + int(3, ms(day, 18) / 1000) + int(4, 1800)))).also { it.zone = zone }
        assertEquals(day.atTime(18, 0), RepProtocol.sports(listOf(s), ZoneId.of("America/New_York")).single().start)
    }
    private val day = LocalDate.of(2026, 12, 23)
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test fun requestsMatchPublishedBytes() {
        assertEquals("0820", hex(RepProtocol.info()))
        assertEquals("08704a03e80103", hex(RepProtocol.index()))
        assertEquals("08714a130a110a0d08ea0f100c1817200028003000" + "1002", hex(RepProtocol.series(day, 2)))
        assertEquals("08a40162021800", hex(RepProtocol.live(true)))
        assertEquals("08a40162021801", hex(RepProtocol.live(false)))
        assertEquals("0821", hex(RepProtocol.battery()))
        assertEquals(setOf(32, 33, 112, 113, 164), RepProtocol.ALLOWED)
    }

    @Test fun transferOutOfOrder() {
        val m = ByteArray(600) { it.toByte() }
        val c = RepProtocol.chunks(m)
        assertEquals(3, c.size)
        val a = RepProtocol.Assembler()
        assertArrayEquals(RepProtocol.ACK_START, a.feed(RepProtocol.startFrame(3)).reply)
        assertNull(a.feed(c[1]).message); assertNull(a.feed(c[1]).message); assertNull(a.feed(c[2]).message)
        val o = a.feed(c[0])
        assertArrayEquals(m, o.message); assertArrayEquals(RepProtocol.ACK_END, o.reply)
        assertEquals(1, a.feed(byteArrayOf(0, 0, 1, 1)).ack); assertEquals(2, a.feed(byteArrayOf(0, 0, 1, 2, 0, 0)).ack)
    }

    @Test fun malformedIsRejected() {
        assertNull(RepProtocol.parse(byteArrayOf(0x0a, 50, 1)))
        assertNull(RepProtocol.parse(byteArrayOf(0x08, -1)))
        assertNull(RepProtocol.decodeSeries(int(1, 113) + int(100, 1)))
    }

    @Test fun aFullNight() {
        val sleepStart = day.minusDays(1).atTime(23, 30).atZone(zone).toEpochSecond()
        val h = 3600L
        val sleep = reply(day, 15, int(2, 1) + int(3, sleepStart) + int(4, sleepStart + 8 * h) + int(10, h / 2) + int(11, 4 * h) + int(12, 3 * h / 2) + int(13, 2 * h))
        // 0:00-7:30 at 52 bpm, daytime 80, one hour at 150, rest of day not recorded yet.
        val hr = ByteArray(2880) { i -> val t = i / 120.0; (if (t < 7.5) 52 else if (t < 17) 80 else if (t < 18) 150 else 255).toByte() }
        val steps = ByteArray(48).also { it[20] = 1; it[21] = 0; it[22] = 0; it[23] = 44 } // 256 + 44
        val temp = ByteArray(576) { i -> if (i / 2 < 84) (if (i % 2 == 0) 3450 shr 8 else 3450 and 0xff).toByte() else 0 }
        val v = RepProtocol.daily(listOf(sleep, reply(day, 2, int(2, 30) + sub(3, hr)), reply(day, 0, sub(3, steps)), reply(day, 8, sub(3, temp)),
            reply(day, 19, sub(2, ByteArray(288) { if (it < 90) 15 else 0 }))), Profile(LocalDate.of(1990, 3, 5), true, 175.0, 74.0), zone)[day]!!
        assertEquals(7.5, v[Metric.SLEEP]!!, .001); assertEquals(.5, v[Metric.AWAKE]!!, .001); assertEquals(1.5, v[Metric.DEEP]!!, .001)
        assertEquals(52.0, v[Metric.RHR]!!, 0.0); assertEquals(300.0, v[Metric.STEPS]!!, 0.0)
        assertEquals(34.5, v[Metric.SKIN_TEMP]!!, .001); assertEquals(15.0, v[Metric.RESP]!!, 0.0)
        assertTrue("${v[Metric.TRIMP]}", v[Metric.TRIMP]!! in 80.0..160.0)
        assertNull("unconfirmed HRV must not be scored", v[Metric.HRV])
    }

    @Test fun breathingFindsTheNightWhenSleepIsGone() {
        val v = RepProtocol.daily(listOf(reply(day, 2, sub(3, ByteArray(2880) { 55 })), reply(day, 19, sub(2, ByteArray(288) { if (it in 6..80) 14 else 0 }))), null, zone)[day]!!
        assertEquals(55.0, v[Metric.RHR]!!, 0.0)
        assertEquals(6.25, v[Metric.SLEEP]!!, .001); assertNull("an estimate has no stages", v[Metric.AWAKE])
    }

    @Test fun liveStepsAndClearedReplies() {
        assertEquals(4321, RepProtocol.decodeLiveSteps(int(1, 165) + sub(12, sub(4, int(1, 4321) + int(4, 70)))))
        assertEquals(0, RepProtocol.decodeLiveSteps(int(1, 165) + sub(12, sub(4, int(4, 70)))))
        assertNull(RepProtocol.decodeLiveSteps(int(1, 165)))
        assertTrue(RepProtocol.richness(reply(day, 15, int(2, 1))) > RepProtocol.richness(reply(day, 15, int(2, 0))))
        assertTrue(RepProtocol.richness(reply(day, 2, sub(3, ByteArray(2880) { 60 }))) > RepProtocol.richness(reply(day, 2, sub(3, ByteArray(2880) { -1 }))))
        assertNull("a cleared day isn't zero steps", RepProtocol.daily(listOf(reply(day, 0, sub(3, ByteArray(48)))), null, zone)[day]?.get(Metric.STEPS))
    }

    @Test fun realSleepBeatsAnEstimate() {
        fun s(band: Map<Metric, Double>) = Saved(synced = mapOf(day to mapOf(Metric.SLEEP to 7.0)), band = mapOf(day to band)).merged()[day]!![Metric.SLEEP]!!
        assertEquals(7.0, s(mapOf(Metric.SLEEP to 6.0)), 0.0)
        assertEquals(6.5, s(mapOf(Metric.SLEEP to 6.5, Metric.AWAKE to .5)), 0.0)
    }

    @Test fun phoneStepsFillOnlyTheGaps() {
        fun at(h: Int) = day.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()
        // Worn until 10:00, off the wrist until 14:00, not reported after that.
        val hr = reply(day, 2, sub(3, ByteArray(2880) { i -> val h = i / 120; (if (h < 10) 70 else if (h < 14) 0 else 255).toByte() }))
        val s = listOf(at(8) to 1000L, at(9) to 1500L, at(11) to 1500L, at(12) to 2300L, at(13) to 200L, at(16) to 900L)
        assertEquals(1000.0, PhoneSteps.unworn(PhoneSteps.spans(s), listOf(hr), zone).extra[day]!![Metric.STEPS]!!, 0.0) // 800, then 200 after a restart
        val m = Saved(band = mapOf(day to mapOf(Metric.STEPS to 3000.0)), phone = mapOf(day to mapOf(Metric.STEPS to 1000.0)))
        assertEquals(4000.0, m.merged()[day]!![Metric.STEPS]!!, 0.0)
        assertEquals(4200.0, m.copy(synced = mapOf(day to mapOf(Metric.STEPS to 4200.0))).merged()[day]!![Metric.STEPS]!!, 0.0)
    }

    /** Random days: band on or off, phone carried or not, band read at any time. Truth is known, so every total can be checked. */
    @Test fun randomStepDays() {
        val r = java.util.Random(7); val base = day.atStartOfDay(zone).toInstant().toEpochMilli(); val kinds = IntArray(5); var worst = 0.0
        repeat(5000) { n ->
            val kind = n % 5; kinds[kind]++
            fun blocks(share: Double) = BooleanArray(1440).also { b -> var i = 0; while (i < 1440) { val len = 20 + r.nextInt(200); val on = r.nextDouble() < share; for (j in i until minOf(1440, i + len)) b[j] = on; i += len } }
            val worn = when (kind) { 0 -> BooleanArray(1440); 1, 2 -> BooleanArray(1440) { true }; else -> blocks(.6) }
            val carried = when (kind) { 0, 2 -> BooleanArray(1440) { true }; 1 -> BooleanArray(1440); else -> blocks(.6) }
            val walked = IntArray(1440).also { w -> repeat(r.nextInt(8)) { val s = 360 + r.nextInt(1000); for (j in s until minOf(1440, s + 5 + r.nextInt(50))) w[j] = 60 + r.nextInt(60) } }
            val read = 15 * r.nextInt(97) // minute of the last band read
            val pulse = ByteArray(1440) { (if (it >= read) 255 else if (worn[it]) 70 else 0).toByte() }
            val slots = ByteArray(192); var band = 0
            for (q in 0 until 96) { val c = (0 until 15).sumOf { m -> (q * 15 + m).let { if (it < read && worn[it]) walked[it] else 0 } }; band += c; slots[2 * q] = (c shr 8).toByte(); slots[2 * q + 1] = c.toByte() }
            val spans = buildList { var i = 0; while (i < 1440) { val e = minOf(1440, i + (if (n % 2 == 0) 1 + r.nextInt(7) else 5 * (1 + r.nextInt(12)))); add(StepSpan(base + i * 60_000L, base + e * 60_000L, (i until e).sumOf { if (carried[it]) walked[it] else 0 }.toLong())); i = e } }
            val all = if (read == 0) emptyList() else listOf(reply(day, 2, sub(3, pulse)), reply(day, 0, sub(3, slots)))
            val p = PhoneSteps.unworn(spans, all, zone, if (read == 0) 0L else base + read * 60_000L)
            val s = Saved(band = if (band > 0) mapOf(day to mapOf(Metric.STEPS to band.toDouble())) else emptyMap(), phone = p.extra, phoneAll = p.total)
            val shown = s.merged()[day]?.get(Metric.STEPS) ?: 0.0
            val phone = spans.sumOf { it.steps }.toDouble(); val truth = walked.indices.sumOf { if (it < read && worn[it] || carried[it]) walked[it] else 0 }.toDouble()
            assertTrue("day $n: never below either counter ($shown, band $band, phone $phone)", shown >= maxOf(band.toDouble(), phone) - .5)
            assertTrue("day $n: never counted twice ($shown, really $truth)", shown <= truth + .5)
            when (kind) { 0 -> assertEquals("band off all day: the phone's count", phone, shown, .5); 1 -> assertEquals("phone left at home: the band's count", band.toDouble(), shown, .5); 2 -> assertEquals("both on: counted once", truth, shown, .5) }
            assertEquals(shown - band, s.fromPhone(day), .5)
            if (kind > 2 && truth > 0) worst = maxOf(worst, (truth - shown) / truth)
        }
        println("STEPS ${kinds.sum()} random days checked; largest shortfall on mixed days ${(worst * 100).toInt()}%")
    }

    @Test fun laterBandReadNeverAddsTheSameWalkAgain() {
        val none = PhoneDays(emptyMap(), emptyMap()); fun st(n: Double) = mapOf(day to mapOf(Metric.STEPS to n))
        fun Saved.shown() = merged()[day]!![Metric.STEPS]!!
        // Noon: band 3000. A 2000-step walk with both follows; the app sees only the phone's side at first.
        val two = Saved().with(st(3000.0), none, true).with(emptyMap(), PhoneDays(st(2000.0), st(2000.0)), true)
        assertEquals(5000.0, two.shown(), 0.0)
        assertEquals("the evening read already has that walk", 5000.0, two.with(st(5000.0), none, false).shown(), 0.0)
        assertEquals("half of it was without the band", 5000.0, two.with(st(4000.0), none, false).shown(), 0.0)
        assertEquals("walked on since", 6500.0, two.with(st(6500.0), none, false).shown(), 0.0)
    }

    @Test fun shortPhoneRecordsAndMidnight() {
        val base = day.atStartOfDay(zone).toInstant().toEpochMilli(); fun m(x: Int) = base + x * 60_000L
        val hr = reply(day, 2, sub(3, ByteArray(1440) { (if (it < 605) 70 else 0).toByte() }))
        val steps = reply(day, 0, sub(3, ByteArray(192).also { it[80] = 1; it[81] = 0x90.toByte() })) // 400 in the 10:00 slot
        val p = PhoneSteps.unworn(listOf(StepSpan(m(600), m(605), 400), StepSpan(m(605), m(610), 500), StepSpan(m(610), m(615), 500)), listOf(hr, steps), zone)
        assertEquals("band's 400 are matched once", 1000.0, p.extra[day]!![Metric.STEPS]!!, 0.0)
        val s = PhoneSteps.split(StepSpan(m(1320), m(1440 + 450), 2000), zone) // 10 pm to 7:30 am
        assertEquals(listOf(1143L, 857L), s.map { it.steps }); assertEquals(m(1440), s[0].end)
    }

    @Test fun threePmWatchHasNothingPhoneHasFifty() {
        fun at(h: Int) = day.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()
        fun show(p: PhoneDays, band: Double?) = Saved(band = band?.let { mapOf(day to mapOf(Metric.STEPS to it)) } ?: emptyMap(), phone = p.extra, phoneAll = p.total).merged()[day]?.get(Metric.STEPS)
        val fifty = listOf(StepSpan(at(14), at(15), 50))
        val morning = reply(day, 2, sub(3, ByteArray(1440) { (if (it < 720) 70 else 255).toByte() }))
        assertEquals("watch has nothing", 50.0, show(PhoneSteps.unworn(fifty, emptyList(), zone, 0L), null)!!, 0.0)
        assertEquals("watch read at noon, 50 more on the phone", 3050.0, show(PhoneSteps.unworn(fifty, listOf(morning), zone, at(12)), 3000.0)!!, 0.0)
        assertEquals("phone has nothing", 3000.0, show(PhoneSteps.unworn(emptyList(), listOf(morning), zone, at(12)), 3000.0)!!, 0.0)
        assertNull("neither", show(PhoneSteps.unworn(emptyList(), emptyList(), zone, 0L), null))
        val later = reply(day, 2, sub(3, ByteArray(1440) { (if (it < 960) 70 else 255).toByte() }))
        assertEquals("watch read again at 4 pm and it had those 50 too", 3050.0, show(PhoneSteps.unworn(fifty, listOf(later), zone, at(16)), 3050.0)!!, 0.0)
        assertEquals("the band's total is newer than its pulse record", 3050.0, show(PhoneSteps.unworn(fifty, listOf(morning), zone, at(16)), 3050.0)!!, 0.0)
    }

    @Test fun historyFillsButNeverReplaces() {
        val h = mapOf(day to mapOf(Metric.RHR to 60.0, Metric.SLEEP to 6.0, Metric.AWAKE to .5))
        val v = Saved(history = h, band = mapOf(day to mapOf(Metric.RHR to 53.0, Metric.SLEEP to 5.0)))
        assertEquals(53.0, v.merged()[day]!![Metric.RHR]!!, 0.0)
        assertEquals("a recorded night beats an estimate", 6.0, v.merged()[day]!![Metric.SLEEP]!!, 0.0)
        assertFalse(v.sleepIsEstimate(day)); assertTrue(v.copy(history = emptyMap()).sleepIsEstimate(day))
    }

    /** Optional: REP_FIXTURE points at a real captured heart-rate reply, which isn't ours to bundle. */
    @Test fun realCapture() {
        val f = System.getenv("REP_FIXTURE")?.let(::File)
        assumeTrue(f != null && f.exists())
        val s = RepProtocol.decodeSeries(f!!.readBytes())!!
        val v = RepProtocol.slots(s)
        println("REAL ${s.date} metric ${s.metric}: ${v.size} readings, ${v.minOf { it.second }}-${v.maxOf { it.second }} bpm, avg ${v.map { it.second }.average()}, band says max ${s.body.first { it.n == 4 }.v} min ${s.body.first { it.n == 5 }.v}")
        assertEquals(2, s.metric); assertEquals(LocalDate.of(2026, 10, 28), s.date)
        // The band's own max/min come from finer sampling, so stored values must sit inside them.
        assertTrue(v.size > 2000 && v.all { it.second in s.body.first { f -> f.n == 5 }.v..s.body.first { f -> f.n == 4 }.v })
    }

    /**
     * Live sync, as the app runs it: the band's total arrives every 10 seconds, its pulse and step record stopped at noon,
     * and the phone's counter is read about once a minute. Each minute's true steps are seen by the band, the phone, or both.
     */
    @Test fun liveSyncNeverCountsAWalkTwice() {
        val zone = java.time.ZoneOffset.UTC; val day = LocalDate.of(2026, 12, 24); val noon = day.atTime(12, 0).toInstant(zone).toEpochMilli()
        val hr = RepProtocol.decodeSeries(replyBytes(day, RepProtocol.M_HR, RepProtocol.sub(3, ByteArray(1440) { m -> if (m < 720) 70 else 255.toByte() })))!!
        fun run(band: (Int) -> Int, phone: (Int) -> Int): Double {
            var saved = Saved(band = mapOf(day to mapOf(Metric.STEPS to 3000.0))); var read = noon; var decoded = 0L; var total = 3000; var counter = 0L
            val log = mutableListOf(noon to 0L)
            for (tick in 1..30 * 6) { val now = noon + tick * 10_000L; val minute = (tick - 1) / 6
                total += band(minute) / 6; counter += phone(minute) / 6
                val changed = total > saved.band[day]!![Metric.STEPS]!!
                if (changed) { read = now; saved = saved.with(mapOf(day to mapOf(Metric.STEPS to total.toDouble())), PhoneDays(emptyMap(), emptyMap()), false) }
                if (decoded == 0L || now - decoded > 60_000) { decoded = now; log += (now + 1500) to counter
                    saved = saved.with(emptyMap(), PhoneSteps.unworn(PhoneSteps.spans(log), listOf(hr), zone, read), true) }
            }
            return saved.merged()[day]!![Metric.STEPS]!!
        }
        assertEquals("walking with both", 6000.0, run({ 102 }, { 102 }), 120.0)
        assertEquals("only the band moved", 6060.0, run({ 102 }, { 0 }), 1.0)
        assertEquals("only the phone moved", 6060.0, run({ 0 }, { 102 }), 120.0)
        assertEquals("both, then sitting", 4020.0, run({ if (it < 10) 102 else 0 }, { if (it < 10) 102 else 0 }), 25.0)
        assertEquals("band 10 minutes, then phone 10 minutes", 5040.0, run({ if (it < 10) 102 else 0 }, { if (it in 10..19) 102 else 0 }), 120.0)
    }

    /** Days of swapping: band worn and phone left, phone carried and band left, both, or neither, with the band read several times and the total checked after each read. */
    @Test fun swappingBandAndPhoneAllDay() {
        val r = java.util.Random(11); val base = day.atStartOfDay(zone).toInstant().toEpochMilli(); val short = mutableListOf<Double>(); var checks = 0
        repeat(2000) { n ->
            val worn = BooleanArray(1440); val carried = BooleanArray(1440); val walked = IntArray(1440); var i = 0
            while (i < 1440) { val len = 30 + r.nextInt(180); val k = r.nextInt(8); for (j in i until minOf(1440, i + len)) { worn[j] = k in 0..4; carried[j] = k in 3..6 }; i += len }
            repeat(3 + r.nextInt(8)) { val a = 360 + r.nextInt(1000); for (j in a until minOf(1440, a + 5 + r.nextInt(40))) walked[j] = 60 + r.nextInt(60) }
            val spans = buildList { var a = 0; while (a < 1440) { val e = minOf(1440, a + 1 + r.nextInt(if (n % 2 == 0) 5 else 30)); add(StepSpan(base + a * 60_000L, base + e * 60_000L, (a until e).sumOf { if (carried[it]) walked[it] else 0 }.toLong())); a = e } }
            fun bandAt(m: Int) = (0 until m).sumOf { if (worn[it]) walked[it] else 0 }
            val none = PhoneDays(emptyMap(), emptyMap()); var saved = Saved()
            val reads = (List(5) { 400 + r.nextInt(1030) } + 1440).sorted()
            for ((x, read) in reads.withIndex()) {
                val pulse = reply(day, 2, sub(3, ByteArray(1440) { (if (it >= read) 255 else if (worn[it]) 70 else 0).toByte() }))
                val slots = ByteArray(192); for (q in 0 until 96) { val c = (0 until 15).sumOf { m -> (q * 15 + m).let { if (it < read && worn[it]) walked[it] else 0 } }; slots[2 * q] = (c shr 8).toByte(); slots[2 * q + 1] = c.toByte() }
                val all = listOf(pulse, reply(day, 0, sub(3, slots))); val total = if (bandAt(read) > 0) mapOf(day to mapOf(Metric.STEPS to bandAt(read).toDouble())) else emptyMap()
                // At the read, then once more later, with only the phone counting on.
                for (now in listOf(read, (read + (reads.getOrElse(x + 1) { 1440 } - read) / 2))) {
                    val seen = spans.filter { it.end <= base + now * 60_000L }
                    if (now == read) saved = saved.with(total, none, false)
                    saved = saved.with(total, PhoneSteps.unworn(seen, all, zone, base + read * 60_000L), true)
                    val shown = saved.merged()[day]?.get(Metric.STEPS) ?: 0.0
                    val truth = (0 until now).sumOf { if (worn[it] || carried[it]) walked[it] else 0 }; checks++
                    assertTrue("day $n at $now: counted twice ($shown, really $truth)", shown <= truth + .5)
                    if (read == 1440 && now == 1440 && truth > 0) short += (truth - shown) / truth
                }
            }
        }
        short.sort(); println("SWAP $checks checks; end of day short by ${"%.1f".format(short.average() * 100)}% on average, ${"%.1f".format(short[short.size * 95 / 100] * 100)}% on 1 day in 20, ${"%.1f".format(short.last() * 100)}% at worst")
    }
}
