package com.repvitals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h700dp-xhdpi")
class BandHeroTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @Test fun everySideOfEveryColourIsThere() {
        val c = rule.activity
        for (k in BandColour.entries) for (n in 0 until BandSides.COUNT) { val b = android.graphics.BitmapFactory.decodeStream(c.assets.open(BandSides.file(k, n))); org.junit.Assert.assertEquals("$k $n", 480, b.width) }
        org.junit.Assert.assertNotNull("its light can be seen at the start", BandSides.lamp(c, 0)); org.junit.Assert.assertTrue("and is hidden from some sides", (0 until BandSides.COUNT).any { BandSides.lamp(c, it) == null })
        org.junit.Assert.assertEquals(47, BandSides.side(-1f)); org.junit.Assert.assertEquals(0, BandSides.side(48f)); org.junit.Assert.assertEquals(1, BandSides.side(96.6f))
    }
    @Test fun aSidewaysDragTurnsTheBandAndATapOpensIt() {
        var opened = 0; rule.setContent { Look(false) { Column(Modifier.testTag("hero").padding(12.dp)) { BandHero(82, null, null, null, false, Tone.MOVE.c) { opened++ } } } }; rule.waitForIdle()
        fun look() = rule.onNodeWithTag("hero").captureToImage().let { val p = IntArray(it.width * it.height); it.readPixels(p); p }
        val before = look(); rule.onNodeWithTag("hero").performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .8f, height * .5f)); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(-width * .03f, 0f)) }; up() }; rule.waitForIdle()
        org.junit.Assert.assertFalse("it turned", before.contentEquals(look())); org.junit.Assert.assertEquals("a drag is not a tap", 0, opened)
        rule.onNodeWithText("82%").performClick(); rule.waitForIdle(); org.junit.Assert.assertEquals(1, opened)
    }
    /** A finger moving up the page over the band must scroll, and one moving sideways must turn it. */
    @Test fun theBigBandTurnsAndLetsThePageScroll() {
        var opened = 0; val scroll = androidx.compose.foundation.ScrollState(0)
        rule.setContent { Look(false, Colours.DOTS) { Column(Modifier.testTag("page").verticalScroll(scroll)) { Column(Modifier.testTag("hero").padding(12.dp)) { BandHero(82, "About 6 days left", null, null, false, Tone.MOVE.c) { opened++ } }; androidx.compose.foundation.layout.Spacer(Modifier.height(1500.dp)) } } }; rule.waitForIdle()
        fun look() = rule.onNodeWithTag("hero").captureToImage().let { val p = IntArray(it.width * it.height); it.readPixels(p); p }
        val before = look(); rule.onNodeWithTag("hero").performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .7f, height * .4f)); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(-width * .03f, 0f)) }; up() }; rule.waitForIdle()
        org.junit.Assert.assertFalse("it turned", before.contentEquals(look())); org.junit.Assert.assertEquals("the page stayed", 0, scroll.value)
        rule.onNodeWithText("82%").performClick(); rule.waitForIdle(); org.junit.Assert.assertEquals("only the tap opens it", 1, opened)
        rule.onNodeWithTag("hero").performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .5f, height * .6f)); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(0f, -height * .04f)) }; up() }; rule.waitForIdle()
        org.junit.Assert.assertTrue("the page scrolled", scroll.value > 0); org.junit.Assert.assertEquals(1, opened)
    }
    @Test fun theBandShowsItsBattery() {
        var opened = 0
        rule.setContent { Column { listOf(false, true).forEach { light -> Look(light) { Column(Modifier.testTag("all$light").padding(12.dp), Arrangement.spacedBy(12.dp)) { BandHero(82, "About 6 days left", "Read 5 min ago", null, false, Tone.MOVE.c, if (light) BandColour.BEIGE else BandColour.BLACK) { opened++ }; if (!light) BandHero(14, "Less than a day left", "Read 2 h ago", null, true, Tone.MOVE.c, BandColour.NAVY) {} } } } } }
        rule.waitForIdle(); rule.onAllNodesWithText("82%").onFirst().assertExists(); rule.onNodeWithText("14%").assertExists()
        rule.onAllNodesWithText("82%").onFirst().performClick(); rule.waitForIdle(); org.junit.Assert.assertEquals(1, opened); shot("b1-band", rule.onNodeWithTag("allfalse"))
    }
}
