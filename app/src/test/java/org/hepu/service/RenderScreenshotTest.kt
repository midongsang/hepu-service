package org.hepu.service

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** 用 Robolectric 原生图形把设置中心真实画成 PNG，作为外观（品牌规范）证据；不是真机截图。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26], qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderScreenshotTest {

    private fun render(name: String, cls: Class<out android.app.Activity>, height: Int = 2340) {
        draw(name, Robolectric.buildActivity(cls).setup().get(), height)
    }

    private fun draw(name: String, activity: android.app.Activity, height: Int = 2340) {
        val root = activity.findViewById<View>(android.R.id.content)
        val w = 1080
        val h = height
        root.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File("build/screenshots").apply { mkdirs() }
        FileOutputStream(File(out, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    // 设置中心页面比一屏长：用加高的画布渲染整页，便于核对全部卡片
    fun renderSettingsCenter() = render("settings-center", SettingsCenterActivity::class.java, 3600)

    @Test
    fun renderLogin() = render("login", LoginActivity::class.java)

    @Test
    fun renderAppList() = render("app-list", AppListActivity::class.java)

    // 运行结果页：给一个不存在的程序路径，画面停在“明确的失败原因”状态（真机成功态以真机为准）
    @Test
    fun renderRunPage() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val intent = android.content.Intent(app, RunActivity::class.java)
            .putExtra(RunActivity.EXTRA_NAME, "赫普示例（arm64）")
            .putExtra(RunActivity.EXTRA_ELF, java.io.File(app.filesDir, "apps/none/bin/hello").absolutePath)
        val activity = Robolectric.buildActivity(RunActivity::class.java, intent).setup().get()
        Thread.sleep(600)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        draw("run", activity)
    }

    // M3-A3 共享画布：把 UxSession 前台缓冲经 App 的 copyFrontToBitmap 渲染出来（360x640 画布，模拟程序已 present 一帧）
    @Test
    fun renderUxFrame() {
        val dir = File(System.getProperty("java.io.tmpdir"), "hepu-ux-render-${System.nanoTime()}").apply { mkdirs() }
        val s = UxSession(dir, "com.hepu.sample.gfx", 360, 640)
        try {
            val raf = java.io.RandomAccessFile(s.file, "rw")
            val b = raf.channel.map(java.nio.channels.FileChannel.MapMode.READ_WRITE, 0, raf.length())
                .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val fb = 4096
            // 画布像素字 0xAABBGGRR（内存 R,G,B,A）
            fun rgba(r: Int, g: Int, b: Int): Int =
                if (s.format == UxSession.FORMAT_RGBA8888) (0xFF shl 24) or (b shl 16) or (g shl 8) or r
                else (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            for (y in 0 until 640) for (x in 0 until 360) {
                val color = when {
                    y < 256 -> rgba(0x1A, 0x36, 0x5D)
                    y < 384 -> rgba(0x00, 0xC9, 0xA7)
                    else -> rgba(0xF5, 0xF7, 0xFA)
                }
                b.putInt(fb + (y * 360 + x) * 4, color)
            }
            // 标题色块 + 十字线（模拟文字与触摸点）
            for (y in 40 until 70) for (x in 20 until 200) b.putInt(fb + (y * 360 + x) * 4, rgba(0xFF, 0xFF, 0xFF))
            for (x in 150..210) for (t in 0 until 3) b.putInt(fb + ((450 + t) * 360 + x) * 4, rgba(0xFF, 0xB3, 0x00))
            for (y in 420..480) for (t in 0 until 3) b.putInt(fb + (y * 360 + 179 + t) * 4, rgba(0xFF, 0xB3, 0x00))
            b.putInt(UxSession.O_FRONT * 4, 0)
            b.putInt(UxSession.O_FRAME_SEQ * 4, 1)
            raf.close()
            assertTrue(s.copyFrontToBitmap())
            val out = File("build/screenshots").apply { mkdirs() }
            FileOutputStream(File(out, "ux-frame.png")).use { s.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            s.close()
            dir.deleteRecursively()
        }
    }
}
