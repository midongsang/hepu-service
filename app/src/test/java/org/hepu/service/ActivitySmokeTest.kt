package org.hepu.service

import android.accounts.AccountManager
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 启动冒烟：在 JVM 里真实走一遍 Activity.onCreate/onResume，抓设备上“启动即闪退”类问题。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class ActivitySmokeTest {

    @Test
    fun settingsCenterLaunches() {
        val c = Robolectric.buildActivity(SettingsCenterActivity::class.java).setup()
        val root = c.get().findViewById<View>(android.R.id.content)
        assertNotNull(root)
        c.pause().stop().destroy()
    }

    @Test
    fun storeLaunchesWithEmptySource() {
        SourceStore.clear(org.robolectric.RuntimeEnvironment.getApplication())
        val c = Robolectric.buildActivity(StoreActivity::class.java).setup()
        val root = c.get().findViewById<ViewGroup>(android.R.id.content)
        assertNotNull(root)
        val label = findTextByPrefix(root, "应用源")!!
        assertEquals(View.VISIBLE, label.visibility)
        c.pause().stop().destroy()
    }

    @Test
    fun appListLaunches() {
        val c = Robolectric.buildActivity(AppListActivity::class.java).setup()
        assertNotNull(c.get().findViewById<View>(android.R.id.content))
    }

    @Test
    fun loginLaunches() {
        val c = Robolectric.buildActivity(LoginActivity::class.java).setup()
        assertNotNull(c.get().findViewById<View>(android.R.id.content))
    }

    @Test
    fun loginCreatesLocalAccount() {
        val c = Robolectric.buildActivity(LoginActivity::class.java).setup()
        val root = c.get().findViewById<ViewGroup>(android.R.id.content)
        val btn = findButtonByText(root, "创建并登录")!!
        btn.performClick()
        val accounts = AccountManager.get(c.get()).getAccountsByType("org.hepu.service.local")
        assertEquals(1, accounts.size)
        assertEquals("本机用户", accounts[0].name)
    }

    @Test
    fun settingsCenterLinksToHepuOs() {
        val c = Robolectric.buildActivity(SettingsCenterActivity::class.java).setup()
        val root = c.get().findViewById<ViewGroup>(android.R.id.content)
        val label = findTextByPrefix(root, "赫普OS 主项目")!!
        (label.parent as View).performClick()
        val started = org.robolectric.Shadows.shadowOf(c.get()).nextStartedActivity
        assertNotNull(started)
        assertEquals("android.intent.action.VIEW", started.action)
        assertEquals("https://github.com/midongsang/hepu-os", started.dataString)
        // 镜像下载链接也在页面上
        assertNotNull(findTextByPrefix(root, "下载赫普OS 镜像"))
    }

    @Test
    fun settingsCenterExplainsSystemLocations() {
        val c = Robolectric.buildActivity(SettingsCenterActivity::class.java).setup()
        val root = c.get().findViewById<ViewGroup>(android.R.id.content)
        assertNotNull(findTextByPrefix(root, "系统里的位置"))
        assertNotNull(findTextByPrefix(root, "账号"))
        assertNotNull(findTextByPrefix(root, "应用信息"))
        assertNotNull(findTextByPrefix(root, "通知栏快捷开关"))
        // 点「应用信息」→ 跳到系统应用详情页
        (findTextByPrefix(root, "应用信息")!!.parent as View).performClick()
        val started = org.robolectric.Shadows.shadowOf(c.get()).nextStartedActivity
        assertEquals("android.settings.APPLICATION_DETAILS_SETTINGS", started.action)
        assertEquals("package:org.hepu.service", started.dataString)
    }

    @Test
    fun quickSettingsTileIsDeclaredAndOpensSettingsCenter() {
        // 清单声明：QS_TILE 服务 + 系统要求的 BIND_QUICK_SETTINGS_TILE 权限
        val svc = Robolectric.buildService(HepuTileService::class.java).create().get()
        val pm = svc.packageManager
        val resolved = pm.queryIntentServices(
            android.content.Intent("android.service.quicksettings.action.QS_TILE"),
            android.content.pm.PackageManager.GET_META_DATA
        )
        val mine = resolved.firstOrNull { it.serviceInfo.name == HepuTileService::class.java.name }
        assertNotNull("清单里应声明 QS_TILE 服务", mine)
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", mine!!.serviceInfo.permission)

        // 点磁贴 → 打开设置中心
        svc.onClick()
        // ShadowTileService 不是 ContextWrapper 影子，改用共享的启动记录（ShadowInstrumentation）观测
        val started = org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication()).nextStartedActivity
        assertNotNull(started)
        assertEquals(SettingsCenterActivity::class.java.name, started.component?.className)
    }

    @Test
    fun runActivityLaunchesAndReportsFailureClearly() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val intent = android.content.Intent(app, RunActivity::class.java)
            .putExtra(RunActivity.EXTRA_NAME, "赫普示例")
            .putExtra(RunActivity.EXTRA_ELF, java.io.File(app.filesDir, "apps/none/bin/hello").absolutePath)
        val c = Robolectric.buildActivity(RunActivity::class.java, intent).setup()
        // 等后台线程把结果 post 回主线程
        Thread.sleep(600)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val root = c.get().findViewById<ViewGroup>(android.R.id.content)
        assertNotNull(root)
        // 失败原因必须明确显示：不是本机不是 arm64，就是程序文件缺失（Robolectric 宿主不是真实 arm64 设备）
        val shown = findTextByPrefix(root, "无法在本机运行") != null ||
            findTextByPrefix(root, "程序文件缺失") != null ||
            findTextByPrefix(root, "运行层不可用") != null
        assertTrue("运行页应给出明确的失败原因", shown)
    }

    @Test
    fun nativeRunnerCommandUsesNativeLibraryDir() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val elf = java.io.File(app.filesDir, "apps/x/bin/hello")
        val cmd = NativeRunner.buildCommand(app, elf, listOf("--flag"))
        val expectedRunner = java.io.File(app.applicationInfo.nativeLibraryDir, NativeRunner.RUNNER_NAME).absolutePath
        assertEquals(expectedRunner, cmd[0])
        assertTrue(cmd[0].endsWith("/libhpe_runner.so"))
        assertEquals(elf.absolutePath, cmd[1])
        assertEquals("--flag", cmd[2])
        val r = NativeRunner.run(app, java.io.File(app.filesDir, "not-there.bin"))
        assertTrue(!r.ok)
        assertTrue(
            "非 arm64 或文件缺失都应给出明确退出码",
            r.exitCode == NativeRunner.EXIT_NOT_ARM64 || r.exitCode == NativeRunner.EXIT_ELF_MISSING
        )
    }

    @Test
    fun crashScreenRenders() {
        val c = Robolectric.buildActivity(CrashActivity::class.java).setup()
        assertNotNull(c.get().findViewById<View>(android.R.id.content))
    }

    private fun findTextByPrefix(v: View, prefix: String): TextView? {
        if (v is TextView && v !is Button && v.text.toString().startsWith(prefix)) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                findTextByPrefix(v.getChildAt(i), prefix)?.let { return it }
            }
        }
        return null
    }

    private fun findButtonByText(v: View, text: String): Button? {
        if (v is Button && v.text.toString() == text) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                findButtonByText(v.getChildAt(i), text)?.let { return it }
            }
        }
        return null
    }
}
