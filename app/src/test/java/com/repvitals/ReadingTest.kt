package com.repvitals

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** The tap-to-open reading: what moves, what stays, and every way to work it. One test per class, as in [ScreenTest]. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
abstract class ReadingTest(motion: CoroutineContext = EmptyCoroutineContext) {
    @get:Rule val rule = createEmptyComposeRule(motion)
    protected val today: LocalDate = LocalDate.now()
    /** Yesterday reads 51, the day before 52, and so on, so each position is known. */
    private val days: Days = (0L..29L).associate { today.minusDays(it) to mapOf(Metric.RHR to 50.0 + it) }

    protected fun show(block: () -> Unit) { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(touchMode); ActivityScenario.launch(MainActivity::class.java).use { s ->
        s.onActivity { a -> a.setContent { Look {
            var open by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                Reading(days, Metric.RHR, 50.0, today, 50.0..60.0, "In your usual range", open) { open = !open }
                Text("below")
            }
        } } }
        rule.waitForIdle(); block()
    } }
    protected open val touchMode = true
    protected val row get() = rule.onNode(hasText("Resting heart rate", substring = true) and hasClickAction())
    protected val chart get() = rule.onNode(hasContentDescription("Resting heart rate from", substring = true))
    protected fun top(n: SemanticsNodeInteraction) = n.fetchSemanticsNode().boundsInRoot.top
    protected val below get() = top(rule.onNodeWithText("below"))
    protected fun reads(v: Int) { val s = chart.fetchSemanticsNode().config[SemanticsProperties.StateDescription]; assertTrue("$s should end in $v bpm", s.endsWith(", $v bpm")) }
    /** Frame by frame, because the paused clock alone doesn't lay the screen out. */
    protected fun step(ms: Long) = repeat((ms / 16).toInt()) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
}

class ReadingTouchTest : ReadingTest() {
    @Test fun touch() = show {
        val rowTop = top(row); val rest = below
        rule.mainClock.autoAdvance = false
        row.performClick(); step(120)
        assertEquals("the tapped row stays still", rowTop, top(row), .5f)
        val half = below; assertTrue("only the part below moves", half > rest)
        // Changing your mind halfway goes back without finishing first.
        row.performClick(); step(600)
        assertEquals(rest, below, .5f); chart.assertDoesNotExist()
        row.performClick(); step(400); val full = below; assertTrue(full > half)
        step(400); assertEquals("settled, no bounce", full, below, .5f)
        rule.mainClock.autoAdvance = true

        reads(50)
        chart.performTouchInput { down(centerRight - androidx.compose.ui.geometry.Offset(4f, 0f)); moveTo(center); moveTo(centerLeft + androidx.compose.ui.geometry.Offset(4f, 0f)); up() }
        reads(79) // stays on the day where the finger lifted
        chart.performTouchInput { click(centerRight) }
        reads(50); chart.assertExists() // tapping the graph doesn't close it
        // A fast double tap ends where it began.
        row.performClick(); row.performClick(); rule.waitForIdle(); chart.assertExists()
        row.performClick(); rule.waitForIdle(); assertEquals(rest, below, .5f)
    }
}

@OptIn(ExperimentalTestApi::class)
class ReadingKeyboardTest : ReadingTest() {
    override val touchMode = false
    @Test fun keyboard() = show {
        row.performSemanticsAction(SemanticsActions.RequestFocus); row.assertIsFocused()
        row.performKeyInput { pressKey(Key.Enter) }; rule.waitForIdle(); chart.assertExists()
        rule.onRoot().performKeyInput { pressKey(Key.Tab) }; chart.assertIsFocused()
        chart.performKeyInput { pressKey(Key.DirectionLeft); pressKey(Key.DirectionLeft) }; reads(52)
        chart.performKeyInput { pressKey(Key.DirectionRight) }; reads(51)
        chart.performKeyInput { pressKey(Key.MoveHome); pressKey(Key.DirectionLeft) }; reads(79) // stops at the first day
        chart.performKeyInput { pressKey(Key.MoveEnd) }; reads(50)
        chart.performKeyInput { pressKey(Key.Escape) }; rule.waitForIdle()
        chart.assertDoesNotExist(); row.assertIsFocused()
        // Screen readers get open and close actions.
        row.performSemanticsAction(SemanticsActions.Expand); rule.waitForIdle(); chart.assertExists()
        row.performSemanticsAction(SemanticsActions.Collapse); rule.waitForIdle(); chart.assertDoesNotExist()
    }
}

/** What Android's "remove animations" setting gives the app: every duration is zero. */
private object Still : MotionDurationScale { override val scaleFactor = 0f }
class ReadingStillTest : ReadingTest(Still) {
    @Test fun reducedMotion() = show {
        rule.mainClock.autoAdvance = false
        val rest = below
        row.performClick(); step(64); val open = below; assertTrue(open > rest)
        step(600); assertEquals("opened at once", open, below, .5f)
        chart.performTouchInput { click(centerLeft) }; step(64); reads(79)
        row.performClick(); step(64); assertEquals("closed at once", rest, below, .5f)
    }
}
