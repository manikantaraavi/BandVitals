package com.repvitals

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** Mistakes found by checking the formulas against published ones, each with the case that shows it. */
class FairScoresTest {
    private val t = LocalDate.of(2026, 12, 24); private val man = Profile(t.minusYears(40), true, 175.0, 70.0)
    private fun past(vararg v: Pair<Metric, Double>, n: Int = 30) = (1L..n.toLong()).associate { t.minusDays(it) to v.toMap() }
    private val usual = arrayOf(Metric.HRV to 50.0, Metric.RHR to 55.0, Metric.RESP to 15.0)
    private fun night(h: Double, bed: Double = -1.0) = mapOf(Metric.SLEEP to h, Metric.BED to bed, Metric.WAKE to bed + h + .2, Metric.AWAKE to .2)
    private fun rec(p: Days, today: Map<Metric, Double>) = Scoring.recovery(p + (t to today), t, 8.0)!!

    @Test fun ordinaryVitalsAreNotReady() {
        val p = past(*usual, *night(8.0).toList().toTypedArray()); val s = rec(p, usual.toMap() + night(8.0))
        assertTrue("perfect sleep alone: ${s.value}", s.value in 60..66); assertTrue(rec(p, usual.toMap() + night(8.0) + (Metric.HRV to 58.0)).value >= 67)
    }
    @Test fun aZeroNeverSpoilsTheBaseline() {
        val p = past(*usual); val bad = p + (t.minusDays(3) to usual.toMap() + (Metric.HRV to 0.0))
        assertEquals(rec(p, usual.toMap()).value, rec(bad, usual.toMap()).value); assertTrue(rec(p, usual.toMap() + (Metric.HRV to 0.0)).note!!.contains("no HRV"))
        assertEquals("only a resting pulse tonight, only HRV before", 5, Scoring.baselineMissing(past(Metric.HRV to 50.0) + (t to mapOf(Metric.RHR to 55.0)), t))
        assertEquals("HRV still learning", rec(past(Metric.HRV to 50.0, n = 6) + past(Metric.RHR to 55.0).filterKeys { it < t.minusDays(6) } , usual.toMap()).note)
    }
    @Test fun breathingAgreesWithItsRange() {
        val p = (1L..30L).associate { t.minusDays(it) to usual.toMap() + (Metric.RESP to if (it % 2 == 0L) 14.8 else 15.2) }; val u = Insights.usual(p, Metric.RESP, t)!!
        fun part(v: Double) = rec(p, usual.toMap() + (Metric.RESP to v)).parts.first { it.name == "Breathing" }.impact
        assertEquals(0.0, part(u.endInclusive), 1e-9); assertTrue(part(u.endInclusive + .5) < 0)
        assertTrue(Insights.usual(past(Metric.SPO2 to 99.5), Metric.SPO2, t)!!.endInclusive <= 100); assertEquals(16.8, Insights.usual(past(Metric.HRV to 20.0), Metric.HRV, t)!!.start, .01)
    }
    @Test fun bedtimesGoRoundTheClock() {
        assertEquals(9.15, Insights.usualBed(listOf(-3.0, 8.8, 8.9, 9.1, 9.2, 9.3)), .1); assertEquals("2 pm either way", 0.0, Insights.apart(14.0, Insights.usualBed(List(6) { 14.0 } + -10.0)), 1e-9)
        val mixed = listOf(14.0) + List(6) { 1.5 } + List(6) { 2.5 }; assertTrue(Insights.usualBed(mixed) in 1.5..2.5); assertEquals(Insights.usualBed(mixed), Insights.usualBed(mixed.reversed()), 1e-9)
        fun bed(b: Double) = Scoring.sleep(night(8.0, b), 8.0, -1.0)!!.parts[1].impact
        assertEquals("an hour early is what the app asks for", 30.0, bed(-2.0), 1e-9); assertEquals(21.9, bed(0.0), .01); assertTrue(bed(-4.0) < 10)
        assertTrue(Insights.tooLate(-1.0, LocalTime.of(23, 30))); assertFalse(Insights.tooLate(-1.0, LocalTime.of(20, 15))); assertTrue(Insights.tooLate(-1.0, LocalTime.of(0, 30))); assertFalse(Insights.tooLate(1.0, LocalTime.of(0, 30))); assertFalse(Insights.tooLate(-1.0, LocalTime.of(9, 0)))
    }
    @Test fun bodyAge() {
        fun age(vararg v: Pair<Metric, Double>, p: Profile = man) = Scoring.bioAge(past(*v) + (t to v.toMap()), p, t)!!
        fun f(r: BioAge, n: String) = r.factors.first { it.name == n }.years
        val base = arrayOf(Metric.STEPS to 7000.0, Metric.SLEEP to 7.5)
        assertEquals("a low sleeping pulse earns no years", 0.0, f(age(Metric.RHR to 50.0, *base), "Resting heart rate"), 1e-9); assertEquals(.70, f(age(Metric.RHR to 70.0, *base), "Resting heart rate"), .01)
        val short = arrayOf(Metric.RHR to 60.0, Metric.STEPS to 7000.0, Metric.SLEEP to 6.0)
        assertTrue(f(age(*short), "Sleep") > .4); assertEquals("a nap fills a short night", 0.0, f(age(*short, Metric.NAP to 1.0), "Sleep"), 1e-9)
        assertEquals("and is never too much sleep", 0.0, f(age(Metric.RHR to 60.0, *base, Metric.NAP to 1.5), "Sleep"), 1e-9)
        fun bmi(kg: Double) = f(age(*short, p = man.copy(weightKg = kg)), "BMI")
        assertTrue("no cliff at 18.5", kotlin.math.abs(bmi(56.6) - bmi(56.7)) < .1); assertEquals(0.0, bmi(61.3), .01)
        val young = man.copy(birth = t.minusYears(19)); assertEquals(18.0, age(Metric.RHR to 55.0, Metric.STEPS to 11000.0, Metric.SLEEP to 7.5, Metric.VO2MAX to 60.0, p = young).biological, 1e-9)
        assertEquals(listOf("VO₂ max"), Scoring.ageMissing(age(*short)))
    }
    @Test fun loadAndTargets() {
        val quiet = past(*usual, Metric.TRIMP to 0.0); val g = Insights.effortTarget(quiet + (t to usual.toMap()), man, t, 60)!!; assertTrue(g.low >= 10 && g.high >= 20 && g.minutes > 0)
        val week = (1L..28L).associate { t.minusDays(it) to mapOf(Metric.TRIMP to if (it <= 7) 90.0 else 30.0) }; assertEquals(2.0, Insights.loadRatio(week, t)!!, 1e-9)
        assertTrue(Insights.lyingStill(listOf(62.0, 66.0, 60.0), 55.0, 190.0)); assertFalse("a workout", Insights.lyingStill(listOf(118.0, 131.0, 96.0), 55.0, 190.0)); assertFalse(Insights.lyingStill(emptyList(), 55.0, 190.0))
        assertEquals(48.0, Insights.restFor(past(Metric.RHR to 48.0), t), 0.0); assertEquals(60.0, Insights.restFor(emptyMap(), t), 0.0)
        assertEquals("the dip counts in the average", 126.0, Findings.active(List(288) { if (it in 120..124) (if (it % 2 == 0) 150.0 else 90.0) else 60.0 }, 60.0, 180.0, 6.0).single().bpm, 1e-9)
    }
    @Test fun theNightBeatsAMorningCheck() {
        val check = Saved(check = mapOf(t to mapOf(Metric.RHR to 70.0, Metric.HRV to 30.0))); assertEquals(70.0, check.merged().getValue(t)[Metric.RHR]!!, 0.0)
        val later = check.copy(band = mapOf(t to mapOf(Metric.RHR to 52.0))); assertEquals(52.0, later.merged().getValue(t)[Metric.RHR]!!, 0.0); assertEquals(30.0, later.merged().getValue(t)[Metric.HRV]!!, 0.0)
        assertEquals("typed in by hand still wins", 58.0, later.copy(manual = mapOf(t to mapOf(Metric.RHR to 58.0))).merged().getValue(t)[Metric.RHR]!!, 0.0)
        val none = PhoneDays(emptyMap(), emptyMap()); val full = night(7.0) + mapOf(Metric.RHR to 52.0, Metric.HRV to 60.0)
        // An average from too few readings, saved by an older version, goes when the night is read again. A nap leaves it alone.
        val air = Saved(band = mapOf(t to full + (Metric.SPO2 to 88.0))); assertFalse(Metric.SPO2 in air.with(mapOf(t to full - Metric.SPO2), PhoneDays(emptyMap(), emptyMap()), false).merged().getValue(t))
        assertEquals(88.0, air.with(mapOf(t to mapOf(Metric.NAP to 1.0, Metric.STEPS to 900.0)), PhoneDays(emptyMap(), emptyMap()), false).merged().getValue(t).getValue(Metric.SPO2), 0.0)
        Saved(band = mapOf(t to full)).with(mapOf(t to mapOf(Metric.SLEEP to 1.0, Metric.BED to 14.0, Metric.WAKE to 15.0, Metric.RHR to 66.0)), none, false).merged().getValue(t).let { assertEquals(52.0, it[Metric.RHR]!!, 0.0); assertEquals(60.0, it[Metric.HRV]!!, 0.0); assertEquals(1.0, it[Metric.NAP]!!, 0.0) }
        Saved(band = mapOf(t to mapOf(Metric.SLEEP to 1.0, Metric.BED to 14.0, Metric.WAKE to 15.0))).with(mapOf(t to mapOf(Metric.NAP to 1.0, Metric.STEPS to 900.0)), none, false).merged().getValue(t).let { assertFalse(Metric.SLEEP in it); assertEquals(1.0, it[Metric.NAP]!!, 0.0) }
        // Hours corrected by hand that the recorded times can't hold.
        assertFalse(Metric.BED in Saved(band = mapOf(t to night(5.0, 1.5)), manual = mapOf(t to mapOf(Metric.SLEEP to 7.5))).merged().getValue(t)); assertTrue(Metric.BED in Saved(band = mapOf(t to night(7.0)), manual = mapOf(t to mapOf(Metric.SLEEP to 7.2))).merged().getValue(t))
    }
    @Test fun theMorningNoteCountsNaps() {
        val l = Coach.facts(past(*usual) + (t to usual.toMap() + night(6.0) + (Metric.NAP to 2.0)), man, t, Coach.Slot.MORNING); assertTrue(l[0].startsWith("You slept 6 h 00 and napped 2 h 00")); assertTrue(l.none { "less than your need" in it })
    }

    @Test fun tonightAddsUp() {
        val d = java.time.LocalDate.of(2026, 12, 20)
        fun week(sleep: Double, today: Map<Metric, Double> = emptyMap()): Days = (0L..20L).associate { i -> d.minusDays(i) to (mapOf(Metric.SLEEP to sleep, Metric.WAKE to 6.5, Metric.BED to -1.5, Metric.TRIMP to if (i == 0L) 0.0 else 50.0) + if (i == 0L) today else emptyMap()) }
        val calm = Insights.tonight(week(8.0), 8.0, d); assertEquals(8.0, calm.need, .001); assertEquals(6.5, calm.wake!!, .001); assertTrue(calm.bed!! < -1.5)
        val short = Insights.tonight(week(7.5), 8.0, d); assertEquals("3.5 h behind", .875, short.debt, .05)
        val hard = Insights.tonight(week(8.0, mapOf(Metric.TRIMP to 100.0)), 8.0, d); assertEquals(.5, hard.effort, .001); assertEquals(.5, Insights.tonight(week(8.0, mapOf(Metric.TRIMP to 400.0)), 8.0, d).effort, .001)
        assertEquals("a quiet day never adds", 0.0, Insights.tonight(week(8.0, mapOf(Metric.TRIMP to 55.0)), 8.0, d).effort, .001)
        // The nap comes off once: the debt stays what the nights made it.
        val nap = Insights.tonight(week(7.5, mapOf(Metric.NAP to .5)), 8.0, d); assertEquals(short.debt, nap.debt, .001); assertEquals(short.need - .5, nap.need, .001); assertTrue(nap.bed!! > short.bed!!)
        assertEquals("at most an hour", 7.0, Insights.tonight(week(8.0, mapOf(Metric.NAP to 2.5)), 8.0, d).need, .001); assertEquals("never under 7", 7.0, Insights.tonight(week(7.5, mapOf(Metric.NAP to 2.5)), 7.5, d).need, .001)
        assertNull(Insights.tonight(emptyMap(), 8.0, d).bed); assertEquals(8.0, Insights.tonight(emptyMap(), 8.0, d).need, .001)
    }
}
