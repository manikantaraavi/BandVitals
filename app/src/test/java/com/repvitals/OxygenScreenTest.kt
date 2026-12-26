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
@Config(sdk = [35], qualifiers = "w400dp-h1500dp-xhdpi")
class OxygenScreenTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @Test fun fullThinAndEmptyNights() {
        val bed = LocalDate.of(2026, 1, 5).atTime(23, 40); fun night(n: Int, gap: Long) = RepProtocol.Oxygen.of(List(n) { bed.plusMinutes(it * gap) to if (it == 12) 91 else 96 + it % 4 }, bed, bed.plusHours(8))
        val r = java.util.Random(3); val real = RepProtocol.Oxygen.of(List(29) { bed.plusMinutes(it * 15L + r.nextInt(3) * 5) to if (it == 12) 91 else 96 + r.nextInt(4) }, bed, bed.plusHours(8))
        rule.setContent { Look(false) { Column(Modifier.testTag("all").padding(12.dp), Arrangement.spacedBy(12.dp)) { OxygenCard(real, true); OxygenCard(night(5, 90), false); OxygenCard(night(0, 1), true) } } }
        rule.waitForIdle()
        rule.onNodeWithText("Lowest reading").assertExists(); rule.onAllNodesWithText("91%").assertCountEquals(2) // the graph opens on the lowest
        rule.onAllNodesWithText("Not enough readings").assertCountEquals(2); rule.onNodeWithText("The band took 5 readings this night.", substring = true).assertExists(); rule.onNodeWithText("The band took no blood oxygen readings last night.").assertExists()
        rule.mainClock.advanceTimeBy(3000); shot("o1-oxygen", rule.onNodeWithTag("all"))
    }
}
