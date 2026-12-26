package com.repvitals

import android.graphics.*
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The launcher icon in colour, as a themed icon in four palettes, and the notification mark, saved to app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class IconTest {
    @Test fun iconDrawsInColourAndThemed() {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>(); val d = c.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        assertNotNull("themed icons need the one-colour layer", d.monochrome)
        val b = Bitmap.createBitmap(1500, 620, Bitmap.Config.ARGB_8888); val g = Canvas(b); g.drawColor(0xFFDDE1E6.toInt())
        fun icon(x: Int, y: Int, s: Int, tint: Pair<Int, Int>?) {
            g.save(); g.clipPath(Path().apply { addOval(x.toFloat(), y.toFloat(), (x + s).toFloat(), (y + s).toFloat(), Path.Direction.CW) }); val o = s / 4 // layers reach a quarter past the mask on each side
            if (tint != null) { g.drawColor(tint.first); d.monochrome!!.mutate().apply { setTint(tint.second); setBounds(x - o, y - o, x + s + o, y + s + o); draw(g) } }
            else listOf(d.background, d.foreground).forEach { it.setBounds(x - o, y - o, x + s + o, y + s + o); it.draw(g) }
            g.restore()
        }
        icon(20, 20, 400, null); icon(450, 20, 160, null); icon(450, 220, 96, null); icon(570, 230, 56, null)
        listOf(0xFFD7E3FF to 0xFF0B3D91, 0xFF1B2B45 to 0xFFB5CCFF, 0xFFFFDBCF to 0xFF7A2E12, 0xFF22342A to 0xFFB1E5C4).forEachIndexed { i, (p, q) -> icon(680 + (i % 2) * 220, 20 + (i / 2) * 220, 200, p.toInt() to q.toInt()) }
        g.drawRect(1140f, 20f, 1480f, 200f, Paint().apply { color = 0xFF101418.toInt() }); listOf(120, 48).forEachIndexed { i, s -> c.getDrawable(R.drawable.ic_note)!!.apply { setBounds(1160 + i * 160, 50, 1160 + i * 160 + s, 50 + s); draw(g) } }
        File("build/screens/icon.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
