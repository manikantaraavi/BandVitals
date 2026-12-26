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

/** The liquid score, the moving tab drop and the live graph, frame by frame, saved to app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class LiquidTest {
    @get:Rule val rule = createEmptyComposeRule()
    @Test fun fillsSettlesAndFlows() {
        rule.mainClock.autoAdvance = false
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            val now = System.currentTimeMillis(); val beats = (0..40).map { now - (40 - it) * 10_000L to (84 + 14 * Math.sin(it / 5.0)).toInt() }
            s.onActivity { a -> a.setContent { Column { listOf(false, true).forEach { light -> key(light) { Look(light) {
                if (skin.light == light) Column(Modifier.fillMaxWidth().background(Paper).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { LiquidScore(84, 90, "high"); LiquidScore(52, 90, "middle"); LiquidScore(21, 90, "low") }
                    LiveTrace(beats, 72)
                    var tab by remember { mutableIntStateOf(0) }; NavBar(tab) { tab = it }
                }
            } } } } } }
            fun shot(n: String): Bitmap { var b: Bitmap? = null; rule.waitForIdle()
                s.onActivity { a -> val v = a.window.decorView; b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }; File("build/screens/liquid-$n.png").apply { parentFile!!.mkdirs() }.outputStream().use { o -> b!!.compress(Bitmap.CompressFormat.PNG, 100, o) } }; return b!! }
            fun step(ms: Int) = repeat(ms / 16) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
            step(250); val early = shot("1"); step(500); shot("2"); step(2200); val still = shot("3"); step(1000)
            assertFalse("it moves while filling", early.sameAs(still)); assertTrue("it comes to rest", still.sameAs(shot("4")))
            rule.onAllNodesWithText("Trends").onFirst().performClick(); step(130); shot("5"); step(1200); shot("6")
        }
    }
}
