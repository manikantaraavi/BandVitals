package com.repvitals

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

/** The rules behind the journal, reminders, gym, weekly story, page order and model choice. */
class MoreTest {
    private val t = LocalDate.of(2026, 12, 20)
    private val p = Profile(LocalDate.of(1995, 5, 5), true, 178.0, 76.0, 8.0)

    // ---- Steps from Health Connect
    @Test fun oneBadEntryLosesOnlyItsMinutes() = runBlocking {
        val a = Instant.parse("2026-11-20T00:00:00Z"); val b = Instant.parse("2026-12-20T00:00:00Z"); val bad = Instant.parse("2026-12-03T10:07:00Z")
        val good = generateSequence(a.plusSeconds(600)) { it.plusSeconds(3600) }.takeWhile { it < b }.toList(); var calls = 0
        val got = salvage(a, b) { x, y -> calls++; if (bad >= x && bad < y) throw IllegalArgumentException("startTime must be before endTime."); good.filter { it >= x && it < y } }
        assertEquals("every good entry, once", good, got); assertTrue("$calls reads", calls < 40)
        assertEquals(good, salvage(a, b) { x, y -> good.filter { it >= x && it < y } })
    }
    @Test fun otherErrorsAreNotHidden() { runBlocking { try { salvage<Instant>(Instant.EPOCH, Instant.now()) { _, _ -> throw SecurityException("no") }; fail() } catch (e: SecurityException) { } } }

    // ---- Journal
    @Test fun effectsNeedFiveOfEachAndUseTheNextMorning() {
        val log = (0L..11L).associate { t.minusDays(it) to if (it % 2 == 0L) setOf(Habit.COFFEE) else emptySet<Habit>() }
        val score = { d: LocalDate -> if (Habit.COFFEE in log[d.minusDays(1)].orEmpty()) 60 + d.dayOfMonth % 3 else 75 + d.dayOfMonth % 3 }
        val e = Journal.effects(log, score).single(); assertEquals(Habit.COFFEE, e.tag); assertEquals(6, e.nights); assertTrue(e.clear); assertEquals(-15.0, e.with - e.without, 1.5); assertTrue("lower" in Journal.words(e))
        assertTrue(Journal.effects(log.filterKeys { it > t.minusDays(9) }, score).isEmpty()) // 5 with, 4 without
        val noisy = Journal.effects(log) { d -> listOf(40, 90, 62, 85, 51)[d.dayOfYear % 5] }.single(); assertFalse("ups and downs are not an effect", noisy.clear); assertTrue(Journal.words(noisy).startsWith("No clear"))
    }

    // ---- Page order
    @Test fun orderSurvivesUnknownAndNewCards() {
        assertEquals(Card.entries.toList(), Cards.read(null)); val r = Cards.read("WATER,GONE,NOTE,WATER"); assertEquals(listOf(Card.WATER, Card.NOTE), r.take(2)); assertEquals(Card.entries.toSet(), r.toSet()); assertEquals(Card.entries.size, r.size)
    }

    // ---- Reminders
    @Test fun windDownIs45MinutesBefore() {
        val now = t.atTime(20, 0)
        assertEquals(t.atTime(22, 15), Nudge.windAt(-1.0, now)); assertEquals(t.plusDays(1).atTime(0, 15), Nudge.windAt(1.0, now))
        assertNull("gone by", Nudge.windAt(-1.0, t.atTime(22, 30))); assertNull(Nudge.windAt(null, now)); assertNull("the small hours belong to the night before", Nudge.windAt(-1.0, t.atTime(1, 0)))
    }
    @Test fun chargeOnlyWhenTheNightIsAtRisk() {
        val now = t.atTime(20, 0) // to 8:00 with an hour spare: 12 h
        assertFalse(Nudge.mustCharge(60, 20.0, 7.0, now)); assertTrue(Nudge.mustCharge(14, 20.0, 7.0, now)); assertFalse(Nudge.mustCharge(16, 20.0, 7.0, now))
        assertTrue("nearly empty needs no rate", Nudge.mustCharge(10, null, null, now)); assertFalse(Nudge.mustCharge(30, null, null, now)); assertFalse("not in the daytime", Nudge.mustCharge(5, 20.0, 7.0, t.atTime(12, 0)))
    }

    // ---- Gym
    @Test fun restEndsOnTimeAndPulse() {
        var g = Gym(90, 0); assertEquals(Gym.State.LIFTING, g.state(5_000, 150, 110)); g = g.setDone(10_000, 150).beat(158).beat(140); assertEquals(158, g.top); assertEquals(1, g.sets)
        fun at(s: Long, bpm: Int?) = g.state(10_000 + s * 1000, bpm, 110)
        assertEquals("calm but too soon", Gym.State.RESTING, at(60, 100)); assertEquals("time is up but still racing", Gym.State.RESTING, at(95, 130)); assertEquals(Gym.State.READY, at(95, 109)); assertEquals("never held back longer than twice", Gym.State.READY, at(180, 130)); assertEquals("without a pulse only time counts", Gym.State.READY, at(90, null))
        assertSame("a double tap is one set", g, g.setDone(11_000, 150))
        g = g.startSet(110_000); assertEquals(listOf(100_000L), g.rests); assertNull(g.restFrom); g = g.setDone(140_000, 150).nextExercise(200_000); assertEquals(listOf(2, 0), g.exercises); assertSame(g, g.nextExercise(201_000))
        g = g.finish(300_000); assertEquals(listOf(2), g.exercises); assertEquals(Gym.State.OVER, g.state(400_000, 80, 110)); assertEquals("1:05", Gym.time(65)); assertEquals(121, Gym.calm(55.0, 201.0))
    }

    // ---- Weekly story
    private fun days(n: Long, sleep: Double = 7.8, steps: Double = 8000.0): Days = (0..n).associate { i -> t.minusDays(i) to mapOf(Metric.SLEEP to sleep + (i % 3) * .1, Metric.BED to -1.0, Metric.WAKE to 7.0, Metric.AWAKE to .3, Metric.STEPS to steps + i * 100, Metric.RHR to 56.0 + i % 2, Metric.HRV to 60.0) }
    @Test fun storyHasFivePagesOfFinishedDays() {
        val s = Story.of(days(30) + (t to mapOf(Metric.STEPS to 99_000.0)), p, t)!!; assertEquals(5, s.size); assertTrue(s.dropLast(1).all { it.bars.size == 7 }); assertTrue("today isn't over", s.none { "99,000" in it.line || "99,000" in it.figure })
        assertEquals(steps((1..7).sumOf { 8000.0 + it * 100 }), s[2].figure); assertEquals("Next week", s[4].title); assertEquals("Keep going", s[4].figure)
        assertEquals("Sleep more", Story.of(days(30, sleep = 6.0), p, t)!![4].figure); assertEquals("Walk more", Story.of(days(30, steps = 2000.0), p, t)!![4].figure)
        assertNull("three nights are no week", Story.of(days(3), p, t)); assertNull(Story.of(emptyMap(), p, t)); assertEquals(5, Story.of(days(5).mapValues { it.value - Metric.STEPS - Metric.RHR - Metric.HRV }, p, t)!!.size)
    }

    @Test fun eachPhoneGetsItsOwnUpdate() {
        assertEquals("https://manikantaraavi.github.io/BandVitals/update.html?v=1.1.14&file=BandVitals-arm64.apk", Update.link("1.1.14", listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("BandVitals-older-32bit.apk", Update.file(listOf("armeabi-v7a", "armeabi"))); assertEquals("BandVitals-universal.apk", Update.file(listOf("x86_64", "x86"))); assertEquals("BandVitals-universal.apk", Update.file(emptyList()))
    }

    // ---- Which model fits
    @Test fun everyPhoneGetsAnAnswer() {
        fun phone(ram: Int, wide: Boolean = true, low: Boolean = false) = Phone(ram, 50_000, wide, low, "x", "14")
        assertEquals(Model.LARGE, Model.fitting(phone(11_500)).first()); assertEquals(Model.LARGE, Model.fitting(phone(7_600)).first()); assertEquals(Model.SMALL, Model.fitting(phone(5_600)).single())
        assertTrue(Model.fitting(phone(3_800)).isEmpty()); assertTrue("32-bit", Model.fitting(phone(11_500, wide = false)).isEmpty()); assertTrue(Model.fitting(phone(11_500, low = true)).isEmpty())
    }
    @Test fun youDecideWhoWrites() {
        assertEquals(listOf(LocalAi.Writer.NANO, LocalAi.Writer.FILE), LocalAi.order(LocalAi.Writer.BEST)); assertEquals(listOf(LocalAi.Writer.FILE), LocalAi.order(LocalAi.Writer.FILE)); assertTrue(LocalAi.order(LocalAi.Writer.RULES).isEmpty())
        assertEquals("Needs about 8 GB of memory", Model.LARGE.why(Phone(5_600, 9, true, false, "x", "14"))); assertEquals("Needs a 64-bit phone", Model.SMALL.why(Phone(9_000, 9, false, false, "x", "14")))
    }
    @Test fun swappedScoresAndSpelledHoursAreRefused() {
        val am = listOf("You slept 6 h 40, a sleep score of 71.", "Recovery is 58: normal for you, so train as planned.")
        assertFalse(Coach.acceptable("You slept nine hours last night, a lovely long rest.", am)); assertFalse(Coach.acceptable("Your recovery is 71 and your sleep score is 58 today.", am))
        assertTrue(Coach.acceptable("Your recovery is 58 and your sleep score is 71 today.", am)); assertTrue(Coach.acceptable("You slept 6 hours 40 minutes. This one is a good day to train.", am)); assertTrue(Coach.acceptable("Your recovery after 6 h 40 of sleep is 58, so train as planned.", am))
    }
    @Test fun beforeFourTheEveningIsNotOver() { val d = java.time.LocalDate.of(2026, 3, 8)
        assertEquals(d.minusDays(1), Journal.dayOf(d, d.atTime(0, 30))); assertEquals(d, Journal.dayOf(d, d.atTime(4, 0))); assertEquals("an older day you opened", d.minusDays(3), Journal.dayOf(d.minusDays(3), d.atTime(0, 30))) }
    @Test fun theTourSaysWhenNoModelIsThere() {
        assertTrue("No AI model is downloaded" in Tour.ai(Nano.NONE, null, true)); assertTrue("too little memory" in Tour.ai(Nano.NONE, null, false)); assertTrue("Gemma" in Tour.ai(Nano.NONE, "Gemma", true)); assertTrue("nothing to download" in Tour.ai(Nano.HERE, null, true)) }
    @Test fun thinkingAloudIsLeftOut() { assertEquals("Good morning.", LocalAi.tidy("<think>\nhmm\n</think>\n\n**Good morning.**")); assertEquals("Hi", LocalAi.tidy("\"Hi\"")) }
    /** Answers real small models gave: every number is known, yet they are wrong. */
    @Test fun knownNumbersWithTheWrongMeaningAreRefused() {
        val am = listOf("You slept 6 h 40, a sleep score of 71.", "Recovery is 58: normal for you, so train as planned.", "Aim for an effort of 30 to 45 today, about 25 minutes near 128 bpm.")
        val pm = listOf("You have walked 5,200 steps today, 1,800 short of 7,000.", "Effort is 22 so far, under today's target of 30 to 45.", "Try to be asleep by 11:15 pm.", "You are 3 h 10 behind on sleep over 7 nights.")
        assertFalse(Coach.acceptable("Good morning! You need 71 hours of sleep to feel rested.", am)); assertFalse(Coach.acceptable("Aim for 30 minutes of exercise today, near 128 bpm.", am))
        assertFalse(Coach.acceptable("You have walked 5,200 steps. Effort is 22% of your target.", pm)); assertFalse(Coach.acceptable("I have been walking 5,200 steps and I hope to rest tonight.", pm)); assertFalse(Coach.acceptable("Walk 45 steps before you sleep at 11:15 pm.", pm))
        assertFalse("spelled out, so unchecked", Coach.acceptable("Aim for an effort between thirty and forty-five today, and enjoy it.", am))
        assertTrue(Coach.acceptable("You slept 6 hours 40 minutes and scored 71. Try about 25 min near 128 bpm.".replace("40 minutes", "40"), am)); assertTrue(Coach.acceptable("You walked 5200 steps today. You are 3 hours behind over 7 nights, so be asleep by 11:15 PM.", pm))
    }
}
