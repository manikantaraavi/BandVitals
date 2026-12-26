package com.repvitals

import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class NudgeTest {
    @Test fun openingTheAppAfterMidnightKeepsTheReminder() {
        val p = Profile(LocalDate.of(1995, 5, 5), true, 178.0, 76.0, 8.0)
        for ((bed, times) in listOf(1.5 to listOf(0), 6.0 to listOf(1, 4))) for (h in times) {
            val late: Days = (0L..13L).associate { t.minusDays(it) to mapOf(Metric.SLEEP to 8.0, Metric.BED to bed, Metric.WAKE to bed + 8.5, Metric.AWAKE to .5) }
            val at = Nudge.windAt(Insights.tonight(late, 8.0, t).bed, t.atTime(18, 0))!!
            Nudge.clear(c); Nudge.plan(c, late, p, t.atTime(18, 0)); Nudge.plan(c, late, p, t.plusDays(1).atTime(h, 5)); Nudge.wind(c, at); assertEquals("opened at $h:05", t.toString(), Nudge.sent(c, Nudge.Kind.WIND))
        }
    }
    private val c = ApplicationProvider.getApplicationContext<Context>(); private val t = LocalDate.now()
    private val notes get() = shadowOf(c.getSystemService(NotificationManager::class.java)).allNotifications.map { it.extras.getString("android.title") }
    private val days: Days = (0L..13L).associate { t.minusDays(it) to mapOf(Metric.SLEEP to 8.0, Metric.BED to -1.0, Metric.WAKE to 7.0, Metric.AWAKE to .5) }
    @Test fun eachReminderComesOnceAndCanBeSwitchedOff() {
        val p = Profile(LocalDate.of(1995, 5, 5), true, 178.0, 76.0, 8.0); val at = Nudge.windAt(Insights.tonight(days, 8.0, t).bed, t.atTime(18, 0))!!
        Nudge.wind(c, at); assertTrue("nothing planned", notes.isEmpty())
        Nudge.plan(c, days, p, t.atTime(18, 0)); Nudge.wind(c, at.plusMinutes(50)); assertTrue("too late to help", notes.isEmpty())
        Nudge.wind(c, at.plusMinutes(3)); Nudge.wind(c, at.plusMinutes(4)); assertEquals(listOf("Wind down"), notes)
        Nudge.charge(c, 10, 20.0, 7.0, t.atTime(20, 0)); Nudge.charge(c, 9, 20.0, 7.0, t.atTime(21, 0)); assertEquals(2, notes.size)
        Nudge.clear(c); Nudge.set(c, Nudge.Kind.CHARGE, false); Nudge.charge(c, 10, 20.0, 7.0, t.atTime(20, 0)); assertEquals(2, notes.size)
    }
    @Test fun aReminderFromOldReadingsIsCalledOff() {
        val p = Profile(LocalDate.of(1995, 5, 5), true, 178.0, 76.0, 8.0); val at = Nudge.windAt(Insights.tonight(days, 8.0, t).bed, t.atTime(18, 0))!!
        Nudge.plan(c, days, p, t.atTime(18, 0)); Nudge.plan(c, emptyMap(), p, t.atTime(19, 0)); Nudge.wind(c, at); assertTrue("no time is known any more", notes.isEmpty())
    }
    @Test fun lateSleepersAreRemindedEveryNight() {
        val p = Profile(LocalDate.of(1995, 5, 5), true, 178.0, 76.0, 8.0); val late: Days = (0L..13L).associate { t.minusDays(it) to mapOf(Metric.SLEEP to 8.0, Metric.BED to 6.0, Metric.WAKE to 14.5, Metric.AWAKE to .5) }
        val at = Nudge.windAt(Insights.tonight(late, 8.0, t).bed, t.atTime(18, 0))!!; assertTrue("$at", at.toLocalDate() == t.plusDays(1) && at.hour >= 4)
        Nudge.plan(c, late, p, t.atTime(18, 0)); Nudge.wind(c, at); assertEquals(t.toString(), Nudge.sent(c, Nudge.Kind.WIND))
    }
    @Test fun eachReminderHasItsOwnBuzz() {
        Nudge.charge(c, 10, 20.0, 7.0, t.atTime(20, 0)); val nm = c.getSystemService(NotificationManager::class.java); assertArrayEquals(Nudge.Kind.CHARGE.buzz, nm.getNotificationChannel("remind_CHARGE").vibrationPattern); assertTrue(nm.getNotificationChannel("remind_CHARGE").shouldVibrate())
        assertEquals(2, Nudge.Kind.entries.map { it.buzz.toList() }.distinct().size); Nudge.Kind.entries.forEach { k -> assertTrue("starts at once, ends within a second", k.buzz[0] == 0L && k.buzz.all { it >= 0 } && k.buzz.sum() <= 1000) }
    }
    @Test fun aCutOffCopyIsRemoved() { val f = java.io.File(LocalAi.file(c).path + ".tmp").apply { parentFile!!.mkdirs(); writeText("x") }; LocalAi.sweep(c); assertFalse(f.exists()) }
    @Test fun deletingEverythingLeavesNoNote() {
        fillDays(c); LocalAi.pick(c, LocalAi.Writer.RULES); val vm = MainViewModel(c as android.app.Application); vm.refreshNote(); vm.deleteAll(); shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNull(vm.note); assertEquals(LocalAi.Writer.BEST, vm.writer); assertTrue(c.getSharedPreferences("coach", 0).all.isEmpty())
    }
    @Test fun journalKeepsTagsAndEmptyDays() {
        val f = java.io.File.createTempFile("journal", ".json").apply { delete() }; val j = Journal(f)
        j.toggle(t, Habit.COFFEE); j.toggle(t, Habit.STRESS); j.none(t.minusDays(1)); assertEquals(mapOf(t to setOf(Habit.COFFEE, Habit.STRESS), t.minusDays(1) to emptySet()), Journal(f).days)
        j.none(t); assertEquals(emptySet<Habit>(), j.days[t]); j.toggle(t, Habit.MEAL); j.toggle(t, Habit.MEAL); assertFalse("taking the last one off is not 'none'", t in j.days)
        f.writeText("{broken"); assertTrue(Journal(f).days.isEmpty()); f.delete()
    }
    @Test fun onlyRealModelFilesAreTaken() {
        val bad = java.io.File(c.cacheDir, "a.litertlm").apply { writeText("hello, not a model") }; val good = java.io.File(c.cacheDir, "b.litertlm").apply { writeBytes("LITERTLM".toByteArray() + ByteArray(5000)) }
        try { LocalAi.take(c, Uri.fromFile(bad), "a", bad.length()) {}; fail() } catch (e: IllegalArgumentException) { }; assertNull(LocalAi.name(c)); assertFalse(LocalAi.file(c).exists())
        try { LocalAi.take(c, Uri.fromFile(good), "b", Long.MAX_VALUE / 2) {}; fail() } catch (e: IllegalArgumentException) { assertTrue("storage" in e.message!!) }
        LocalAi.take(c, Uri.fromFile(good), "b", good.length()) {}; assertEquals("b", LocalAi.name(c)); assertEquals(5008, LocalAi.file(c).length()); LocalAi.clear(c); assertNull(LocalAi.name(c))
    }
    @Test fun arrangingIsKept() { Cards.load(c); Cards.move(c, Card.WATER, -1); Cards.fold(c, Card.NOTE); val o = Cards.order; val f = Cards.folded; Cards.load(c); assertEquals(o, Cards.order); assertEquals(f, Cards.folded); Cards.reset(c); assertEquals(Card.entries.toList(), Cards.order) }
}

/** The whole app opens and works on the oldest Android it supports. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26], qualifiers = "w360dp-h2300dp-xhdpi")
class OldAndroidTest {
    @get:Rule val rule = createEmptyComposeRule()
    @Test fun opensOnAndroid8() {
        val c = ApplicationProvider.getApplicationContext<Context>(); android.provider.Settings.Global.putFloat(c.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f); fillDays(c)
        ActivityScenario.launch(MainActivity::class.java).use { listOf("Sleep", "Activity", "Trends", "Band", "Today").forEach { n -> rule.onAllNodes(hasText(n) and hasClickAction() and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Selected)).onFirst().performClick(); rule.waitForIdle() }
            rule.onNodeWithText("Journal").assertExists() }
    }
}

internal fun fillDays(c: Context) {
    val t = LocalDate.now(); val r = java.util.Random(4)
    Store(c).save(Saved(profile = Profile(LocalDate.of(1995, 5, 5), true, 178.0, 76.0, 8.0), history = (0L..40L).associate { val asleep = 6.6 + r.nextDouble() * 1.8; val bed = -1.0 + r.nextDouble(); t.minusDays(it) to mapOf(Metric.SLEEP to asleep, Metric.DEEP to 1.2, Metric.REM to 1.5, Metric.AWAKE to .4, Metric.BED to bed, Metric.WAKE to bed + asleep + .4,
        Metric.RHR to 54.0 + r.nextInt(6), Metric.HRV to 55.0 + r.nextInt(20), Metric.RESP to 14.5, Metric.STEPS to 5000.0 + r.nextInt(6000), Metric.TRIMP to 40.0 + r.nextInt(60)) }))
    Journal(c).let { j -> (1L..14L).forEach { d -> if (d % 2 == 0L) j.toggle(t.minusDays(d), Habit.COFFEE) else j.none(t.minusDays(d)) } }
}

/** Pictures of the new parts, in both looks. */
class MoreDarkScreenTest : MoreScreenTest("DARK", "")
class MoreLightScreenTest : MoreScreenTest("LIGHT", "light-")
abstract class MoreScreenTest(private val mode: String, private val prefix: String) : ScreenTest() {
    /** The dock covers the lower edge, where a finger can't reach but a scrolled button may lie. */
    private fun SemanticsNodeInteraction.tap() { performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); rule.waitForIdle() }
    @Test fun newParts() {
        val c = ApplicationProvider.getApplicationContext<Context>(); c.getSharedPreferences("look", 0).edit().putString("mode", mode).commit(); fillDays(c); lateinit var vm: MainViewModel
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { vm = androidx.lifecycle.ViewModelProvider(it)[MainViewModel::class.java] }
            s.shot("${prefix}n1-today"); rule.onNodeWithText("Show 4 more").tap(); rule.onNodeWithText("Ask your data").assertExists()
            rule.onNodeWithText("Stressful day").tap(); assertTrue(Habit.STRESS in vm.journal.days[LocalDate.now()]!!); rule.onNodeWithText("Show less").performScrollTo(); s.shot("${prefix}n2-today-more")
            rule.onNodeWithText("Arrange this page").tap(); rule.onNodeWithContentDescription("Move Water up").tap(); s.shot("${prefix}n3-arrange"); rule.onNodeWithText("Done").tap()
            rule.onNodeWithText("See the week in 5 pages").tap(); rule.waitForIdle()
            repeat(4) { i -> pop("${prefix}n4-story$i"); rule.onNodeWithText("Next").tap(); rule.waitForIdle() }; pop("${prefix}n4-story4"); rule.onNodeWithText("Done").tap()
            s.onActivity { vm.goTo = 2 }; rule.waitForIdle(); s.onActivity { vm.startGym(90) }; rule.onNodeWithText("Set done").tap(); rule.onNodeWithText("Rest").assertExists(); s.shot("${prefix}n5-gym")
            rule.onNodeWithText("Start next set").tap(); assertEquals(1, vm.gym!!.sets); rule.onNodeWithText("Finish").tap(); rule.onNodeWithText("1 set").assertExists(); s.shot("${prefix}n6-gym-over"); rule.onNodeWithText("Close").tap()
            s.onActivity { vm.goTo = 4; vm.page = BandPage.AI }; rule.waitForIdle(); rule.onNodeWithText("AI on this phone").assertExists(); s.shot("${prefix}n7-band")
        }
    }
    /** A dialog has a window of its own. */
    private fun pop(name: String) { val root = rule.onAllNodes(isRoot()).onLast().fetchSemanticsNode().root as androidx.compose.ui.node.RootForTest
        rule.runOnIdle { val v = (root as androidx.compose.ui.platform.ViewRootForTest).view; val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(b))
            java.io.File("build/screens/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } } }
}

/** The tour opens from Today, says what this phone has, and stays away afterwards. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
class TourTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @Test fun walksThroughAndEnds() {
        android.provider.Settings.Global.putFloat(rule.activity.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val c = ApplicationProvider.getApplicationContext<android.app.Application>(); val vm = MainViewModel(c)
        rule.setContent { Look(false) { TourCard(vm); if (vm.touring) TourPages(vm) { vm.endTour() } } }
        rule.onNodeWithText("Take the tour").performClick()
        repeat(4) { rule.onNodeWithText("Next").performClick(); rule.waitForIdle() }
        rule.onNodeWithText("AI on your phone").assertIsDisplayed(); shot("n9-tour-ai", rule.onNodeWithText("AI on your phone")); repeat(2) { rule.onNodeWithText("Next").performClick(); rule.waitForIdle() }; rule.onNodeWithText("Your data stays yours").assertIsDisplayed()
        rule.onNodeWithText("Done").performClick(); rule.waitForIdle(); rule.onNodeWithText("Take the tour").assertDoesNotExist(); assertTrue(MainViewModel(c).toured)
    }
}

internal fun shot(name: String, n: SemanticsNodeInteraction) { val v = (n.fetchSemanticsNode().root as androidx.compose.ui.platform.ViewRootForTest).view
    val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(b)); java.io.File("build/screens/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }

/** What the app may do is listed in full, with the reason. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
class PrivacyTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @Test fun everyPermissionIsExplained() {
        val c = ApplicationProvider.getApplicationContext<android.app.Application>()
        val asked = c.packageManager.getPackageInfo(c.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions!!.toSet()
        assertFalse("android.permission.ACCESS_NETWORK_STATE" in asked)
        val told = listOf("BLUETOOTH", "LOCATION", "POST_NOTIFICATIONS", "ACTIVITY_RECOGNITION", "permission.health.", "FOREGROUND_SERVICE", "BOOT_COMPLETED", "permission.INTERNET", "INSTALL_PACKAGES", "EXACT_ALARM", "VIBRATE", "WAKE_LOCK", "aicore", "DYNAMIC_RECEIVER"); assertEquals("a new permission needs a reason on the card", emptyList<String>(), asked.filter { a -> told.none { it in a } }.filter { "test" !in it.lowercase() && "REORDER_TASKS" !in it })
        assertTrue(Ask.PLACE in Ask.here(30) && Ask.PLACE !in Ask.here(35))
        rule.setContent { Look(false) { PrivacyCard(MainViewModel(c)) } }; rule.onNodeWithText("Bluetooth").assertExists(); assertEquals(3, rule.onAllNodesWithText("Not allowed").fetchSemanticsNodes().size); shot("n10-privacy", rule.onNodeWithText("Your data and permissions"))
    }
}

/** The model choice on three kinds of phone. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1200dp-h1000dp-xhdpi")
class AiChoiceTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @Test fun eachPhoneCanChoose() {
        android.provider.Settings.Global.putFloat(rule.activity.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val picked = mutableListOf<LocalAi.Writer>(); val opened = mutableListOf<Model>(); var files = 0
        rule.setContent { Look(false) { androidx.compose.foundation.layout.Row(androidx.compose.ui.Modifier.fillMaxSize().background(Paper)) {
            listOf(Triple(Phone(15_400, 90_000, true, false, "SM8850", "16"), true, "Gemma 4 E2B"), Triple(Phone(7_600, 90_000, true, false, "MT6897", "15"), false, null), Triple(Phone(3_700, 9_000, true, false, "SM4350", "12"), false, null)).forEach { (p, own, name) ->
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.weight(1f).padding(8.dp)) { AiChoice(p, if (own) Nano.HERE else Nano.NONE, Model.fitting(p), name, false, 6, if (own) LocalAi.Writer.FILE else LocalAi.Writer.BEST, null, null, { picked += it }, { opened += it }, { files++ }, {}, {}) } } } } }
        rule.onNodeWithText("See all models").performClick(); rule.onNodeWithText("Get an AI model").performClick(); rule.onNodeWithText("See the models").performClick(); assertEquals(1, rule.onAllNodesWithText("No AI model is downloaded yet", substring = true).fetchSemanticsNodes().size); rule.waitForIdle()
        rule.onNode(hasText("Gemini Nano") and SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.RadioButton)).performClick(); rule.onNodeWithText("Change model").performClick(); assertEquals(listOf(LocalAi.Writer.NANO), picked); assertEquals(1, files)
        rule.onAllNodesWithText("Download Gemma 4 E2B").onFirst().performClick(); assertEquals(listOf(Model.LARGE), opened); assertTrue(rule.onAllNodesWithText("Needs about 8 GB of memory", substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.runOnIdle { val v = rule.activity.window.decorView; val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(b)); java.io.File("build/screens/n8-ai.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
    }
}
