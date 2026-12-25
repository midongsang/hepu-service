package org.hepu.service

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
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
}
