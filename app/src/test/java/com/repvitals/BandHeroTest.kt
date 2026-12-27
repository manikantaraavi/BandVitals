package com.repvitals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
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
    @Test fun theBandShowsItsBattery() {
        var opened = 0
        rule.setContent { Column { listOf(false, true).forEach { light -> Look(light) { Column(Modifier.testTag("all$light").padding(12.dp), Arrangement.spacedBy(12.dp)) { BandHero(82, "About 6 days left", "Read 5 min ago", null, false, Tone.MOVE.c) { opened++ }; if (!light) BandHero(14, "Less than a day left", "Read 2 h ago", null, true, Tone.MOVE.c) {} } } } } }
        rule.waitForIdle(); rule.onAllNodesWithText("82%").onFirst().assertExists(); rule.onNodeWithText("14%").assertExists()
        rule.onAllNodesWithText("82%").onFirst().performClick(); rule.waitForIdle(); org.junit.Assert.assertEquals(1, opened); shot("b1-band", rule.onNodeWithTag("allfalse"))
    }
}
