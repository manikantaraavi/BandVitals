package com.repvitals

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** Draws every widget with made-up readings, in both modes, at several sizes and with nothing recorded. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "xxhdpi")
class WidgetTest {
    private val c = ApplicationProvider.getApplicationContext<android.content.Context>(); private val t = LocalDate.now()
    private fun save(b: Bitmap, n: String) = File("build/screens/widget-$n.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    @Test fun everyWidgetDraws() {
        val r = java.util.Random(4)
        val days = (0L..29L).associate { t.minusDays(it) to mapOf(Metric.RHR to 56 + r.nextGaussian() * 2, Metric.HRV to 60 + r.nextGaussian() * 6, Metric.SLEEP to 7.1 + r.nextGaussian() * .5, Metric.DEEP to 1.4, Metric.REM to 1.7, Metric.AWAKE to .4,
            Metric.BED to -1.0 + r.nextGaussian() * .4, Metric.WAKE to 6.6 + r.nextGaussian() * .3, Metric.STEPS to 7600 + r.nextGaussian() * 1900, Metric.TRIMP to 60 + r.nextGaussian() * 20, Metric.RESP to 14.5) }
        val pulse = List(144) { i -> if (i > 100 || i in 52..56) null else (if (i < 40) 55 + 2 * Math.sin(i * .5) else if (i in 84..90) 128.0 else 78 + 11 * Math.sin(i * .4)) }
        val full = Glance(days, Profile(LocalDate.of(1990, 3, 5), true, 175.0, 74.0), t, 640.0, pulse, "4:50 pm", "4:52 pm"); val empty = Glance(emptyMap(), null, t, 0.0, List(144) { null }, null, null)
        for (f in Face.entries) { val n = f.name.lowercase()
            save(Widgets.draw(c, f, full, f.w, f.h, Night), n); save(Widgets.draw(c, f, full, f.w, f.h, Dawn), "$n-light"); save(Widgets.draw(c, f, empty, f.w, f.h, Night), "$n-empty")
            save(Widgets.draw(c, f, full, f.w, f.h, Lamp), "dots-$n"); save(Widgets.draw(c, f, full, f.w, f.h, Sheet), "dots-$n-light"); save(Widgets.draw(c, f, empty, f.w, f.h, Lamp), "dots-$n-empty")
            save(Widgets.draw(c, f, full, if (f.w > 200) 260 else 130, 112, Lamp), "dots-$n-small")
            save(Widgets.draw(c, f, full, if (f.w > 200) 260 else 130, 112, Night), "$n-small")
            assertTrue(Widgets.spoken(f, full).isNotBlank() && Widgets.spoken(f, empty).isNotBlank())
        }
        assertTrue(Glance.read(c).days.isEmpty()) // nothing saved yet: no crash
    }
}
