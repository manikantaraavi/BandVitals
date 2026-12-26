package com.repvitals

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.*
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The sync bar: finding the band, part way and done, saved to app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h420dp-xhdpi")
class SyncingTest {
    @get:Rule val rule = createEmptyComposeRule()
    @Test fun showsHowMuchIsRead() {
        rule.mainClock.autoAdvance = false
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { a -> a.setContent { Column { listOf(false, true).forEach { light -> key(light) { Look(light) {
                if (skin.light == light) Column(Modifier.fillMaxWidth().background(Paper).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Syncing("Connecting…", null); Syncing("Reading your band…", 0f); Syncing("Reading your band…", .456f); Syncing("Reading your band…", 1f)
                }
            } } } } } }
            repeat(60) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
            assertEquals(2, rule.onAllNodesWithText("45%").fetchSemanticsNodes().size); rule.onAllNodesWithText("Connecting…").onFirst().assertExists()
            s.onActivity { a -> val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File("build/screens/syncing.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }
}
