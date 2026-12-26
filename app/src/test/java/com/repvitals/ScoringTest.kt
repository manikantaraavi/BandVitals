package com.repvitals

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs

class ScoringTest {
    @Test fun theNightTheClocksGoBack() {
        val ny = java.time.ZoneId.of("America/New_York"); val d = LocalDate.of(2026, 11, 1); val a = d.atStartOfDay(ny).toEpochSecond(); fun i(n: Int, v: Long) = RepProtocol.int(n, v)
        val n = RepProtocol.decodeSleep(reply(d, RepProtocol.M_SLEEP, i(2, 1) + i(3, a) + i(4, a + 25200) + i(10, 1080) + i(11, 14400) + i(12, 4320) + i(13, 5400)), ny)
        assertNotNull(n); assertEquals(6.7, n!!.values.getValue(Metric.SLEEP), .01); assertEquals(.3, n.values[Metric.AWAKE] ?: 0.0, .01)
    }
    private val t0 = LocalDate.of(2026, 12, 24)
    private fun usualDays() = (1L..40L).associate { t0.minusDays(it) to mapOf(Metric.RHR to 54.0 + it % 3, Metric.HRV to 95.0 + it % 7, Metric.RESP to 15.0 + it % 2 * .4, Metric.SLEEP to 7.2, Metric.AWAKE to .3, Metric.BED to -1.0, Metric.WAKE to 6.5, Metric.STEPS to 5000.0 + 100 * it) }

    @Test fun findingsSpeakOnlyWhenTrue() {
        val calm = usualDays() + (t0 to mapOf(Metric.RHR to 55.0, Metric.HRV to 98.0, Metric.RESP to 15.2, Metric.SLEEP to 7.2, Metric.AWAKE to .3, Metric.BED to -1.0, Metric.WAKE to 6.5))
        assertNull(Findings.togetherText(calm, t0)); assertNull(Findings.best(calm, 8.0, t0)); assertNull(Findings.weekendShift(calm, t0)); assertNull(Findings.lateNights(calm, t0)); assertNull(Findings.newNormal(calm, 8.0, t0))
        val strained = calm + (t0 to calm.getValue(t0) + mapOf(Metric.RHR to 62.0, Metric.HRV to 70.0))
        assertEquals("Your resting heart rate is on the high side and HRV is on the low side, so today is a good day to go easy.", Findings.togetherText(strained, t0))
        val record = calm + (t0 to calm.getValue(t0) + mapOf(Metric.HRV to 120.0))
        assertEquals("Your HRV of 120 ms is your highest in 5 weeks.", Findings.best(record, 8.0, t0))
        val shifted = calm.mapValues { (d, v) -> if (d.dayOfWeek.value >= 6) v + mapOf(Metric.BED to 0.5, Metric.WAKE to 8.0) else v }
        assertEquals("At weekends the middle of your sleep is about 1 h 30 later than on weekdays.", Findings.weekendShift(shifted, t0))
        assertTrue(Findings.steadyRun(calm, t0)!!.contains("nights in a row"))
    }

    @Test fun findingsNeverCrashOnPatchyData() {
        val r = java.util.Random(3); val p = Profile(LocalDate.of(1990, 3, 5), true, 175.0, 74.0); var said = 0
        repeat(150) { n ->
            val days = (0L..90L).filter { r.nextDouble() < n / 150.0 }.associate { i -> t0.minusDays(i) to Metric.entries.filter { r.nextDouble() < .7 }.associateWith { m -> m.min + r.nextDouble() * (m.max - m.min) } }
            val pulse = List(288) { if (r.nextBoolean()) 50 + r.nextDouble() * 90 else null }
            said += Findings.questions(days, p, t0, pulse).size + Findings.morning(days, 8.0, t0).size + Coach.facts(days, p, t0, Coach.Slot.MORNING).size + Coach.facts(days, p, t0, Coach.Slot.EVENING).size +
                listOfNotNull(Findings.weekendShift(days, t0), Findings.lateNights(days, t0), Findings.steadyRun(days, t0), Findings.newNormal(days, 8.0, t0)).size
            val all = Findings.questions(days, p, t0, pulse).joinToString { it.second }
            assertFalse(all, "NaN" in all || "Infinity" in all || "null" in all)
        }
        assertTrue(said > 100)
    }

    @Test fun coachUsesOnlyGivenNumbers() {
        val t = LocalDate.of(2026, 12, 24); val p = Profile(LocalDate.of(1990, 3, 5), true, 175.0, 74.0)
        val days = (0L..29L).associate { t.minusDays(it) to mapOf(Metric.RHR to 54.0 + it % 3, Metric.HRV to 95.0 + it % 7, Metric.SLEEP to 6.5, Metric.AWAKE to .3, Metric.WAKE to 6.5, Metric.TRIMP to 30.0 + it, Metric.STEPS to 5000.0) }
        val m = Coach.facts(days, p, t, Coach.Slot.MORNING); val e = Coach.facts(days, p, t, Coach.Slot.EVENING, java.time.LocalTime.of(20, 15))
        println("MORNING $m\nEVENING $e")
        assertTrue(m.first().startsWith("You slept 6 h 30")); assertTrue(e.any { "2,000 short" in it }); assertTrue(e.any { "asleep by" in it })
        assertTrue("no sleep yet, no morning note", Coach.facts(days - t, p, t, Coach.Slot.MORNING).isEmpty())
        assertTrue(Coach.acceptable("Good morning! You slept 6 h 30, which is a little short, so go gently.", m))
        assertFalse("invented number", Coach.acceptable("Good morning! You slept 9 h 45, which is a lovely long night.", m))
        assertFalse("medical talk", Coach.acceptable("Good morning! Please see a doctor about your sleep this week.", m))
    }

    private val today = LocalDate.of(2026, 12, 23)
    private val man = Profile(LocalDate.of(1986, 12, 23), true, 178.0, 72.0)
    private fun history(vararg v: Pair<Metric, Double>, n: Long = 20): Days = (0..n).associate { today.minusDays(it) to v.toMap() }

    @Test fun recoveryNeedsBaseline() {
        assertNull(Scoring.recovery(history(Metric.HRV to 50.0, n = 4), today, 8.0))
        assertEquals(1, Scoring.baselineMissing(history(Metric.HRV to 50.0, n = 4), today))
        assertNotNull(Scoring.recovery(history(Metric.HRV to 50.0, n = 5), today, 8.0))
    }

    @Test fun recoveryMovesTheRightWay() {
        val base = history(Metric.HRV to 50.0, Metric.RHR to 58.0, Metric.SLEEP to 7.5)
        fun with(hrv: Double, rhr: Double) = Scoring.recovery(base + (today to mapOf(Metric.HRV to hrv, Metric.RHR to rhr, Metric.SLEEP to 7.5)), today, 8.0)!!.value
        val bad = with(35.0, 66.0); val normal = with(50.0, 58.0); val good = with(62.0, 54.0)
        assertTrue("$bad $normal $good", bad < 34 && normal in 50..75 && good > 75)
    }

    @Test fun sleepScore() {
        assertEquals(100, Scoring.sleep(mapOf(Metric.SLEEP to 9.0), 8.0)!!.value)
        assertEquals(16, Scoring.sleep(mapOf(Metric.SLEEP to 4.0), 8.0)!!.value)
        assertNull(Scoring.sleep(emptyMap(), 8.0))
    }

    @Test fun trimpIgnoresRestAndGaps() {
        val min = 60_000L
        assertEquals(0.0, Scoring.trimp((0..60).map { it * min to 65.0 }, 60.0, 180.0, true), 0.0)
        val hour = Scoring.trimp((0..60).map { it * min to 140.0 }, 60.0, 180.0, true)
        assertTrue("$hour", hour in 80.0..100.0)
        val gap = Scoring.trimp(listOf(0L to 140.0, 600 * min to 140.0), 60.0, 180.0, true)
        assertTrue(gap < hour / 5)
    }

    @Test fun rmssdKnownValueAndArtefacts() {
        val rr = (0..60).map { if (it % 2 == 0) 1000.0 else 1040.0 }
        assertEquals(40.0, Scoring.rmssd(rr)!!, 1e-9)
        assertEquals(40.0, Scoring.rmssd(rr + 2500.0)!!, 1e-9)
        assertNull(Scoring.rmssd(rr.take(10)))
    }

    @Test fun bioAge() {
        val fit = Scoring.bioAge(history(Metric.RHR to 50.0, Metric.STEPS to 11000.0, Metric.SLEEP to 7.5, Metric.HRV to 65.0, Metric.VO2MAX to 50.0), man, today)!!
        val unfit = Scoring.bioAge(history(Metric.RHR to 80.0, Metric.STEPS to 3000.0, Metric.SLEEP to 5.0, Metric.HRV to 20.0, Metric.VO2MAX to 28.0), man, today)!!
        println("fit $fit\nunfit $unfit")
        assertTrue(fit.biological < 36 && fit.biological > 20)
        assertTrue(unfit.biological > 44 && unfit.biological < 65)
        val average = Scoring.bioAge(history(Metric.RHR to 60.0, Metric.STEPS to 7000.0, Metric.SLEEP to 7.5), man, today)!!
        assertEquals(40.0, average.biological, .1)
        assertNull(Scoring.bioAge(history(Metric.RHR to 65.0, Metric.STEPS to 7000.0), man, today))
        assertNull(Scoring.bioAge(history(Metric.RHR to 65.0, Metric.STEPS to 7000.0, Metric.SLEEP to 7.5), man.copy(birth = today.minusYears(16)), today))
    }

    @Test fun heartRatePackets() {
        fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
        assertEquals(72 to emptyList<Double>(), BleBand.parseHr(b(0, 72)))
        assertEquals(300, BleBand.parseHr(b(1, 0x2c, 1))!!.first)
        assertEquals(60 to listOf(1000.0, 500.0), BleBand.parseHr(b(0x18, 60, 9, 9, 0, 4, 0, 2)))
        assertNull(BleBand.parseHr(b(1, 60))); assertNull(BleBand.parseHr(b()))
    }

    @Test fun overlappingSessionsKeepLongest() {
        fun s(a: Long, b: Long) = Instant.ofEpochSecond(a) to Instant.ofEpochSecond(b)
        assertEquals(setOf(s(0, 100), s(200, 220)), distinctSessions(listOf(s(10, 50), s(0, 100), s(200, 220)), { it.first }, { it.second }).toSet())
    }

    @Test fun manualWinsAndDropsStages() {
        val m = Saved(synced = mapOf(today to mapOf(Metric.SLEEP to 6.0, Metric.DEEP to 1.0, Metric.TRIMP to 50.0)),
            manual = mapOf(today to mapOf(Metric.SLEEP to 8.0)), live = mapOf(today to mapOf(Metric.TRIMP to 80.0))).merged()[today]
        assertEquals(mapOf(Metric.SLEEP to 8.0, Metric.TRIMP to 80.0), m)
    }

    @Test fun anUnchangingPulseIsNotLive() {
        val c = PulseCheck(); val s = PulseCheck.State.entries.associateBy { it.name }
        assertEquals(s["NEW"], c.add(87, 0)); assertEquals(s["NEW"], c.add(87, 60_000)); assertEquals(s["STUCK"], c.add(87, 100_000))
        assertEquals(s["LIVE"], c.add(88, 110_000)); assertEquals(s["LIVE"], c.add(88, 150_000)); assertEquals(s["STUCK"], c.add(88, 210_000)); assertEquals(s["LIVE"], c.add(80, 220_000))
    }

    @Test fun loadNeedsEnoughOfTheDay() {
        val t = LocalDate.of(2026, 12, 24); fun every(min: Int, n: Int) = (0L until n).map { it * min * 60_000 }
        assertTrue(Scoring.enough(every(5, 80), t.minusDays(1), t)); assertFalse(Scoring.enough(every(60, 24), t.minusDays(1), t)) // one reading an hour isn't a day
        assertFalse(Scoring.enough(every(5, 40), t.minusDays(1), t)); assertTrue(Scoring.enough(every(5, 40), t, t))
    }

    @Test fun sleepScoreHasApplesParts() {
        val t = LocalDate.of(2026, 12, 24); fun night(h: Double, bed: Double, awake: Double) = mapOf(Metric.SLEEP to h, Metric.BED to bed, Metric.AWAKE to awake)
        val usual = (1L..13L).associate { t.minusDays(it) to night(7.5, -1.5, .4) }
        fun s(n: Map<Metric, Double>, d: Days = usual) = Scoring.sleep(d + (t to n), t, 8.0)!!
        s(night(8.0, -1.5, .2)).let { assertEquals(100, it.value); assertEquals(listOf(50, 30, 20), it.parts.map { p -> p.of }) }
        s(night(6.5, -.13, .43)).let { assertEquals(it.parts.sumOf { p -> p.impact }, it.value.toDouble(), .5); assertTrue("${it.value}", it.value in 68..80) }
        assertTrue("a late night costs points", s(night(8.0, 1.0, .2)).value < 80)
        assertEquals("either side of midnight is the same distance", s(night(8.0, .25, .2), usual.mapValues { it.value + (Metric.BED to -.25) }).value, s(night(8.0, -1.0, .2)).value)
        assertEquals("too few nights: bedtime is left out", listOf("Time asleep", "Interruptions"), s(night(8.0, 3.0, .2), usual.filterKeys { it > t.minusDays(4) }).parts.map { it.name })
        assertTrue("more sleep never scores lower", (8..40).map { s(night(it / 4.0, -1.5, .4)).value }.zipWithNext().all { (a, b) -> b >= a })
    }

    @Test fun bandReadingsAreMatchedToNoiseFit() {
        val t = LocalDate.of(2026, 12, 24); val r = java.util.Random(3)
        val history = (0L..6L).associate { t.minusDays(it) to mapOf(Metric.RHR to 55.0 + it % 3, Metric.HRV to 80.0 + 7 * (it % 4), Metric.BED to 0.0, Metric.WAKE to 7.0) }
        val read = (-1L..6L).associate { t.minusDays(it) to mapOf(Metric.RHR to 53.0 + Math.floorMod(it, 3L), Metric.BED to 0.0, Metric.WAKE to 7.0) }
        fun series(m: Int, v: (LocalDate) -> Double) = read.keys.map { d -> reply(d, m, RepProtocol.sub(3, ByteArray(288) { (v(d) + r.nextGaussian() * 3).toInt().toByte() })) }
        val good = series(RepProtocol.M_27) { d -> history[d]?.get(Metric.HRV) ?: 90.0 }
        Calibrate.learn(good, read, history).let { c -> assertEquals(RepProtocol.M_27, c.hrvSeries); assertEquals(2.0, c.rhr, 0.0)
            val out = c.apply(good, read, history); val new = out.getValue(t.plusDays(1)); assertEquals(90.0, new.getValue(Metric.HRV), 2.0); assertFalse("NoiseFit's own value stays", Metric.HRV in out.getValue(t)); assertEquals(55.0 + Math.floorMod(-1L, 3L), new.getValue(Metric.RHR), 0.0) }
        // Close on average but blind to the ups and downs: not HRV.
        assertNull(Calibrate.learn(series(RepProtocol.M_27) { 89.0 }, read, history).hrvSeries)
        // Shared nights gone: what was learned stays.
        assertEquals(Calibrate(2.0, RepProtocol.M_27), Calibrate.learn(emptyList(), read, emptyMap(), Calibrate(2.0, RepProtocol.M_27)).copy(words = emptyList()))
    }

    @Test fun sparsePulseGivesNoLoad() {
        val t = LocalDate.of(2026, 12, 24)
        assertFalse("one reading every half hour", Scoring.enough((0L until 48).map { it * 30 * 60_000 }, t.minusDays(1), t))
    }

    @Test fun everydayLifeDoesntBreakTheScores() {
        val t = LocalDate.of(2026, 12, 24); val r = java.util.Random(5)
        val profile = Profile(LocalDate.of(1990, 1, 1), true, 175.0, 70.0); fun usualDay(i: Long) = mapOf(Metric.HRV to 80 + r.nextGaussian() * 8, Metric.RHR to 55 + r.nextGaussian() * 2, Metric.SLEEP to 7.5, Metric.BED to -1.5, Metric.WAKE to 6.4, Metric.AWAKE to .4, Metric.RESP to 14 + r.nextGaussian() * .3)
        val past = (1L..30L).associate { t.minusDays(it) to usualDay(it) }
        fun rec(d: Map<Metric, Double>) = Scoring.recovery(past + (t to d), t, 8.0)!!.value
        val normal = mapOf(Metric.HRV to 80.0, Metric.RHR to 55.0, Metric.SLEEP to 7.5, Metric.BED to -1.5, Metric.WAKE to 6.4, Metric.AWAKE to .4, Metric.RESP to 14.0)
        for (h in listOf(4.0, 6.0, 8.0)) { val d = normal + (Metric.SLEEP to h)
            assertTrue("HRV going missing on a usual day must not move the score much: $h h, ${rec(d)} and ${rec(d - Metric.HRV)}", abs(rec(d) - rec(d - Metric.HRV)) <= 6) }
        // Ill: pulse up, HRV down, breathing fast. Score low, target light, and every page says the same.
        val ill = normal + mapOf(Metric.HRV to 50.0, Metric.RHR to 63.0, Metric.RESP to 16.0)
        assertTrue(rec(ill) < 34); assertNotNull(Findings.together(past + (t to ill), t)); assertNull(Findings.together(past + (t to normal), t))
        val loads = past.mapValues { (d, m) -> m + (Metric.TRIMP to 40.0 + d.dayOfMonth) }
        val high = Insights.effortTarget(loads + (t to normal), profile, t, 90)!!; val easy = Insights.effortTarget(loads + (t to ill), profile, t, 90)!!
        assertTrue("a good score doesn't outrank several bad readings", easy.high < high.low)
        // Band and phone left at home on a third of the days.
        val walks = (0L..29L).associate { t.minusDays(it) to mapOf(Metric.STEPS to if (it % 3 == 0L) 500.0 else 7000.0, Metric.RHR to 60.0, Metric.SLEEP to 7.5) }
        assertEquals(0.0, Scoring.ageFactors(walks, profile, t).first { it.name == "Steps" }.years, .01)
        // Sleep that ends either side of midnight has the same bedtime.
        assertEquals(Scoring.sleep(mapOf(Metric.SLEEP to 8.0, Metric.BED to 15.9), 8.0, -8.1)!!.value, Scoring.sleep(mapOf(Metric.SLEEP to 8.0, Metric.BED to -8.1), 8.0, -8.1)!!.value)
    }

    @Test fun pulseGapsAndActiveTimes() {
        val b = MutableList<Double?>(288) { 60.0 }; for (i in 100..124) b[i] = null; for (i in 220..287) b[i] = null; for (i in 150..158) b[i] = 140.0; b[154] = null
        assertEquals(listOf(100..125), Findings.gaps(b, false)); assertEquals(listOf(100..125, 220..288), Findings.gaps(b, true))
        Findings.active(b, 55.0, 190.0, 7.0).single().let { assertEquals(150, it.from); assertEquals(45, it.minutes); assertEquals(140.0, it.bpm, 0.0) }
        assertTrue("asleep doesn't count", Findings.active(b, 55.0, 190.0, 20.0).isEmpty())
        assertTrue(Findings.gaps(List(288) { null }, false).isEmpty())
    }

    @Test fun flightsAndDaySleep() {
        val d = LocalDate.of(2026, 12, 23); val india = java.time.ZoneId.of("Asia/Kolkata"); val ny = java.time.ZoneId.of("America/New_York")
        val a = d.minusDays(1).atTime(23, 0).atZone(india).toEpochSecond(); val e = d.atTime(7, 0).atZone(india).toEpochSecond()
        val night = reply(d, RepProtocol.M_SLEEP, RepProtocol.int(2, 1) + RepProtocol.int(3, a) + RepProtocol.int(4, e) + RepProtocol.int(5, 27000)).also { it.zone = india }
        RepProtocol.daily(listOf(night), null, ny).getValue(d).let { assertEquals(-1.0, it.getValue(Metric.BED), .01); assertEquals(7.0, it.getValue(Metric.WAKE), .01) }
        // Asleep 9:00 to 16:00, known only from breathing.
        val breath = reply(d, RepProtocol.M_BREATH, RepProtocol.sub(2, ByteArray(288) { if (it in 108 until 192) 14 else 0 }))
        // Blood oxygen: only readings inside the night count, and a few of them make no average.
        fun air(every: Int, until: Int = 192) = mutableMapOf<LocalDate, RepProtocol.Oxygen>().let { o -> val s = listOf(breath, reply(d, RepProtocol.M_SPO2, RepProtocol.sub(3, ByteArray(288) { if (it == 0) 71 else if (it == 132) 88 else if (it in 108 until until && it % every == 0) 97 else 0 })))
            RepProtocol.daily(s, null, oxygen = o)[d]?.get(Metric.SPO2) to o.getValue(d) }
        air(3).let { (avg, o) -> assertTrue(o.enough); assertEquals(28, o.points.size); assertEquals((27 * 97 + 88) / 28.0, avg!!, 1e-9); assertEquals(88, o.lowest!!.second); assertEquals(d.atTime(11, 0), o.lowest!!.first); assertTrue(o.alone) }
        air(12).let { (avg, o) -> assertFalse(o.enough); assertNull(avg); assertEquals(7, o.points.size) }
        // Many readings in under an hour are not a night either.
        air(1, 120).let { (avg, o) -> assertEquals(13, o.points.size); assertFalse(o.enough); assertNull(avg) }
        RepProtocol.daily(listOf(breath), null, india).getValue(d).let { assertEquals(7.0, it.getValue(Metric.SLEEP), .1); assertEquals(9.0, it.getValue(Metric.BED), .1) }
    }

    @Test fun noiseFitHrvWinsAndRejectedHrvGoes() {
        val d = LocalDate.of(2026, 12, 23); val s = Saved(band = mapOf(d to mapOf(Metric.HRV to 90.0, Metric.RHR to 55.0)), history = mapOf(d to mapOf(Metric.HRV to 66.0)))
        assertEquals(66.0, s.merged().getValue(d).getValue(Metric.HRV), 0.0)
        assertFalse(Metric.HRV in s.with(mapOf(d to mapOf(Metric.RHR to 55.0, Metric.RESP to 14.0)), PhoneDays(emptyMap(), emptyMap()), false).band.getValue(d))
    }

    @Test fun napsAreKeptApartFromTheNight() {
        val d = LocalDate.of(2026, 12, 24); val z = java.time.ZoneId.of("Asia/Kolkata"); fun s(h: Double) = d.atStartOfDay(z).toEpochSecond() + (h * 3600).toLong()
        fun sleep(a: Double, b: Double) = reply(d, RepProtocol.M_SLEEP, RepProtocol.int(2, 1) + RepProtocol.int(3, s(a)) + RepProtocol.int(4, s(b)) + RepProtocol.int(5, ((b - a) * 3600).toLong()))
        // Two records, in either order.
        for (l in listOf(listOf(sleep(0.0, 6.5), sleep(15.0, 16.5)), listOf(sleep(15.0, 16.5), sleep(0.0, 6.5))))
            RepProtocol.daily(l, null, z).getValue(d).let { assertEquals(6.5, it.getValue(Metric.SLEEP), .01); assertEquals(1.5, it.getValue(Metric.NAP), .01); assertEquals(0.0, it.getValue(Metric.BED), .01) }
        // No record of the nap, only breathing from 15:00 to 16:30.
        val breath = reply(d, RepProtocol.M_BREATH, RepProtocol.sub(2, ByteArray(288) { if (it in 0 until 78 || it in 180 until 198) 14 else 0 }))
        RepProtocol.daily(listOf(sleep(0.0, 6.5), breath), null, z).getValue(d).let { assertEquals(6.5, it.getValue(Metric.SLEEP), .01); assertEquals(1.5, it.getValue(Metric.NAP), .1) }
        // Filed under tomorrow, as NoiseFit does: still today's nap, and the full record beats the shorter breathing run.
        val filed = reply(d.plusDays(1), RepProtocol.M_SLEEP, RepProtocol.int(2, 1) + RepProtocol.int(3, s(15.0)) + RepProtocol.int(4, s(16.42)) + RepProtocol.int(5, 5112))
        val short = reply(d, RepProtocol.M_BREATH, RepProtocol.sub(2, ByteArray(288) { if (it in 182 until 191) 14 else 0 }))
        RepProtocol.daily(listOf(sleep(0.0, 6.5), short, filed), null, z).let { assertEquals(setOf(d), it.keys); assertEquals(1.42, it.getValue(d).getValue(Metric.NAP), .01); assertEquals(6.5, it.getValue(d).getValue(Metric.SLEEP), .01) }
        assertFalse("a night alone has no nap", Metric.NAP in RepProtocol.daily(listOf(sleep(0.0, 6.5)), null, z).getValue(d))
        // The band later reports only the nap: the night stays.
        val night = mapOf(Metric.SLEEP to 6.5, Metric.AWAKE to .4, Metric.BED to 0.0, Metric.WAKE to 6.9); val nap = mapOf(Metric.SLEEP to 1.5, Metric.AWAKE to .1, Metric.BED to 15.0, Metric.WAKE to 16.6)
        val none = PhoneDays(emptyMap(), emptyMap())
        for (x in listOf(Saved(band = mapOf(d to night)).with(mapOf(d to nap), none, false), Saved(history = mapOf(d to night)).with(mapOf(d to nap), none, false), Saved(synced = mapOf(d to night + (Metric.NAP to 1.4)), band = mapOf(d to nap))))
            x.merged().getValue(d).let { assertEquals(6.5, it.getValue(Metric.SLEEP), 0.0); assertEquals(1.5, it.getValue(Metric.NAP), 0.0); assertEquals(0.0, it.getValue(Metric.BED), 0.0) }
        // It pays back sleep and lifts that day's score, never lowers it.
        val week = (0L..6L).associate { d.minusDays(it) to night }; val with = week + (d to night + (Metric.NAP to 1.5))
        assertEquals(1.5, Insights.sleepDebt(week, 8.0, d)!!.hours - Insights.sleepDebt(with, 8.0, d)!!.hours, .01)
        val before = Scoring.sleep(week, d, 8.0)!!; val after = Scoring.sleep(with, d, 8.0)!!
        assertEquals(50.0, after.parts[0].impact, .01); assertEquals(before.parts.drop(1), after.parts.drop(1)); assertTrue(after.value > before.value)
        // The band's own nap list. Before 6 pm counts today, from 6 pm on tomorrow, wherever the band files it.
        fun listed(on: LocalDate, vararg n: Pair<Double, Double>) = reply(on, RepProtocol.M_NAP, RepProtocol.sub(2, n.fold(ByteArray(0)) { x, (a, b) -> x + RepProtocol.sub(1, RepProtocol.int(1, 1) + RepProtocol.int(2, s(a)) + RepProtocol.int(3, s(b)) + RepProtocol.int(4, ((b - a) * 3600).toLong())) }))
        for (on in listOf(d, d.plusDays(1))) { val found = mutableListOf<RepProtocol.Nap>()
            val out = RepProtocol.daily(listOf(sleep(0.0, 6.5), short, listed(on, 15.0 to 16.42, 18.0 to 18.5)), null, z, found)
            assertEquals(1.42, out.getValue(d).getValue(Metric.NAP), .01); assertEquals(.5, out.getValue(d.plusDays(1)).getValue(Metric.NAP), .01); assertEquals(2, found.size); assertTrue(found.all { it.exact }) }
        // The same nap in both records counts once.
        assertEquals(1.42, RepProtocol.daily(listOf(sleep(0.0, 6.5), sleep(15.0, 16.42), listed(d, 15.0 to 16.42)), null, z).getValue(d).getValue(Metric.NAP), .01)
        assertEquals(d, RepProtocol.napDay(d.atTime(17, 59))); assertEquals(d.plusDays(1), RepProtocol.napDay(d.atTime(18, 0)))
        val i = { h: Double -> Instant.ofEpochSecond(s(h)) }
        assertEquals(mapOf(d to listOf(0.0 to 3.0, 4.0 to 7.0)), mainSleeps(listOf(0.0 to 3.0, 4.0 to 7.0, 15.0 to 16.0), { i(it.first) }, { i(it.second) }, z))
    }

    @Test fun batteryIsReadAndJudged() {
        fun b(p: Int, c: Int) = RepProtocol.int(1, p.toLong()) + RepProtocol.int(2, c.toLong())
        assertEquals(RepProtocol.Battery(78, 2), RepProtocol.decodeBattery(RepProtocol.int(1, 33) + RepProtocol.sub(4, RepProtocol.sub(2, b(78, 2)))))
        assertEquals(RepProtocol.Battery(41, 1), RepProtocol.decodeLiveBattery(RepProtocol.int(1, 165) + RepProtocol.sub(12, RepProtocol.sub(4, RepProtocol.int(1, 500) + RepProtocol.sub(7, b(41, 1))))))
        assertNull(RepProtocol.decodeBattery(RepProtocol.int(1, 33)))
        val t = java.time.LocalDateTime.of(2026, 12, 22, 0, 0)
        // Falls half a point an hour for two days, is charged from 52 to 100 in two hours, then falls again.
        val p = Power((0L..48L).map { t.plusHours(it) to (76 - it / 2).toInt() } + listOf(t.plusHours(49) to 80, t.plusHours(50) to 100) + (51L..60L).map { t.plusHours(it) to (100 - (it - 50) / 2).toInt() })
        assertEquals(12.0, p.perDay!!, .5); assertEquals(95 / p.perDay!!, p.daysLeft(95)!!, .01); assertEquals(95 / p.perDay!! - 3, p.daysLeft(95, 3.0)!!, .01); assertTrue(p.daysLeft(12, 4.0)!! < 0); assertEquals(t.plusHours(50) to 100, p.charged)
        assertNull("too little to judge by", Power((0L..5L).map { t.plusHours(it) to 80 }).perDay)
        // Five days with half a percent an hour in the day and a tenth at night, then left on the charger at 100% for a day.
        var left = 100.0; val falling = (0L..119L).map { h -> val x = t.plusHours(h); (x to Math.round(left).toInt()).also { left -= if (x.hour in 7..21) .5 else .1 } }
        val q = Power(falling + (121L..145L).map { t.plusHours(it) to 100 }); assertEquals(7.5, q.day!!, .8); assertEquals(.9, q.night!!, .5); assertEquals("time at 100% on the charger isn't use", 8.4, q.perDay!!, .6); assertEquals(100 / q.perDay!!, q.fullLasts!!, .01)
        val each = q.daily(t.toLocalDate().plusDays(5)); assertEquals(5, each.size); each.forEach { assertEquals(8.4, it.second, 1.1) }; assertEquals("today isn't over", 4, q.daily(t.toLocalDate().plusDays(4)).size); assertTrue(Power(emptyList()).daily(t.toLocalDate()).isEmpty())
        // Hourly readings for some days, with a day's use that grows from 10% to [end], charged when low.
        fun months(days: Int, end: Double): List<Pair<java.time.LocalDateTime, Int>> { var x = 100.0; return (0 until days * 24L).map { h -> x -= (10 + (end - 10) * h / (days * 24.0)) / 24; if (x < 10) x = 100.0; t.plusHours(h) to Math.round(x).toInt() } }
        fun wear(days: Int, end: Double) = Wear.of(months(days, end), t.toLocalDate().plusDays(days.toLong()))
        assertEquals(Wear(null, 31), wear(30, 10.0)); assertTrue(wear(120, 10.0).percent!! >= 95); assertEquals("Good", wear(120, 10.0).word); assertEquals(75.0, wear(120, 15.0).percent!!.toDouble(), 6.0); assertEquals(Wear(null, 0), Wear.of(emptyList()))
    }

    @Test fun awakeTimesComeFromTheNight() {
        val d = LocalDate.of(2026, 12, 24); val z = java.time.ZoneId.of("Asia/Kolkata"); val s0 = d.atStartOfDay(z).toEpochSecond(); var at = s0; var list = ByteArray(0)
        fun i(n: Int, v: Long) = RepProtocol.int(n, v)
        // Awake 5 at first and 7 at the end aren't wake-ups; 6 and 14 are; half a minute is too short to count; neighbours of one kind join.
        for ((k, sec) in listOf(0 to 300, 1 to 1200, 1 to 600, 0 to 360, 2 to 3600, 0 to 30, 3 to 1800, 0 to 840, 1 to 9000, 0 to 420)) { list += RepProtocol.sub(1, i(1, at) + i(2, sec.toLong()) + (if (k == 0) ByteArray(0) else i(3, k.toLong()))); at += sec }
        val night = reply(d, RepProtocol.M_SLEEP, i(2, 1) + i(3, s0) + i(4, at) + i(5, 16200) + i(7, 660) + RepProtocol.sub(14, list))
        val n = RepProtocol.nights(listOf(night), z).getValue(d)
        assertEquals(9, n.stages.size); assertEquals(listOf(6.0, 14.0), n.awake.map { it.minutes }); assertEquals(d.atTime(0, 35), n.awake[0].start); assertEquals(11.0, n.latency!!, 0.0); assertNull(n.inBed)
        assertTrue("a record without stages still works", RepProtocol.nights(listOf(reply(d, RepProtocol.M_SLEEP, i(2, 1) + i(3, s0) + i(4, s0 + 25200) + i(5, 24000))), z).getValue(d).stages.isEmpty())
        val walk = reply(d, RepProtocol.M_SPORT, RepProtocol.sub(2, RepProtocol.sub(1, i(1, 1) + i(3, s0 + 64800) + i(4, 1500) + i(5, 2400) + i(6, 110))))
        RepProtocol.sports(listOf(walk), z).single().let { assertTrue(it.walk); assertEquals(25, it.minutes); assertEquals(2400, it.steps); assertEquals(18, it.start.hour) }
    }

    @Test fun aNapIsFoundWholeFromBreathingAndPulse() {
        val d = LocalDate.of(2026, 12, 24); fun t(h: Int, m: Int) = d.atTime(h, m)
        fun pulse(vararg p: Triple<java.time.LocalDateTime, java.time.LocalDateTime, Int>) = p.flatMap { (a, b, v) -> generateSequence(a) { it.plusSeconds(30) }.takeWhile { it < b }.map { it to v }.toList() }
        val two = listOf(t(15, 15) to t(15, 40), t(16, 10) to t(16, 30))
        // Shaped like a real nap: the pulse falls at 3:05, stays low through the gap, and jumps at 4:30.
        val hr = pulse(Triple(t(14, 30), t(15, 5), 75), Triple(t(15, 5), t(15, 45), 66), Triple(t(15, 45), t(16, 30), 62), Triple(t(16, 30), t(17, 0), 92))
        RepProtocol.wholeNaps(two, hr).single().let { assertEquals(t(15, 5), it.start); assertEquals(t(16, 30), it.end); assertEquals(85 / 60.0, it.hours, 1e-9) }
        // One last breathing reading while already waking up doesn't lengthen it.
        assertEquals(t(16, 30), RepProtocol.wholeNaps(listOf(two[0], t(16, 10) to t(16, 35)), hr).single().end)
        // Up and about in between: two naps, not one.
        val up = pulse(Triple(t(15, 0), t(15, 45), 66), Triple(t(15, 45), t(16, 0), 84), Triple(t(16, 0), t(16, 40), 62))
        assertEquals(2, RepProtocol.wholeNaps(two, up).size)
        // No pulse to go by: only what the breathing shows. A low pulse with no sleeping breath is only rest.
        assertEquals(listOf(25, 20), RepProtocol.wholeNaps(two, emptyList()).map { Math.round(it.hours * 60).toInt() }); assertTrue(RepProtocol.wholeNaps(emptyList(), hr).isEmpty())
        // Lying still for an hour first adds 15 minutes at most.
        val still = pulse(Triple(t(14, 0), t(17, 30), 64)); RepProtocol.wholeNaps(listOf(two[0]), still).single().let { assertEquals(t(15, 0), it.start); assertEquals(t(15, 55), it.end) }
    }

    /** Real readings, only on the computer that has them. */
    @Test fun aRealNapIsFoundWhole() {
        val dir = java.io.File(System.getenv("REP_NAP") ?: "none"); org.junit.Assume.assumeTrue(dir.isDirectory)
        val all = dir.listFiles()!!.filter { it.name.endsWith(".bin") }.mapNotNull { RepProtocol.decodeSeries(it.readBytes()) }
        val found = mutableListOf<RepProtocol.Nap>(); val day = RepProtocol.daily(all, null, java.time.ZoneId.of("Asia/Kolkata"), found).getValue(LocalDate.of(2026, 12, 24))
        println("REAL NAP $found ${day[Metric.NAP]}"); assertEquals(85.0, day.getValue(Metric.NAP) * 60, .1)
    }
}
