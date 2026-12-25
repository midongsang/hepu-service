package org.hepu.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** M3-A4：运行层日志回传落盘单测。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class RunLogStoreTest {

    private val ctx get() = org.robolectric.RuntimeEnvironment.getApplication()

    @Test
    fun savesCrashLogWithDiagnostics() {
        val r = RunResult(
            ok = false, exitCode = 139,
            output = "CRASH-SAMPLE-BEGIN\nhepu-runner[inproc]: signal 11 addr=0x0 pc=0x100144a sp=0x7f00 pc_in_image=+0x144a\n",
            note = NativeRunner.describeExit(139), elapsedMs = 55
        )
        val f = RunLogStore.save(ctx, "com.hepu.sample.crash", "赫普示例 · 崩溃日志", r)
        assertNotNull(f)
        f!!
        assertTrue(f.isFile)
        assertEquals("com.hepu.sample.crash.log", f.name)
        val t = f.readText()
        assertTrue(t.contains("app=com.hepu.sample.crash (赫普示例 · 崩溃日志)"))
        assertTrue(t.contains("ok=false exit=139 elapsed_ms=55"))
        assertTrue(t.contains("signal 11"))
        assertTrue(t.contains("程序被信号 11 终止"))
        assertTrue(t.contains("CRASH-SAMPLE-BEGIN"))
        // 同一 app 再次运行覆盖为最新
        val r2 = RunResult(ok = true, exitCode = 0, output = "HELLO-OK\n", note = "", elapsedMs = 12)
        RunLogStore.save(ctx, "com.hepu.sample.crash", "赫普示例 · 崩溃日志", r2)
        val t2 = f.readText()
        assertTrue(t2.contains("ok=true exit=0"))
        assertTrue(!t2.contains("signal 11"))
        assertEquals(ctx.filesDir, f.parentFile!!.parentFile)
    }

    @Test
    fun sanitizesUnsafeAppIdAndFormatsTime() {
        assertEquals("a_b_c", RunLogStore.safeName("a/b:c"))
        assertEquals("app", RunLogStore.safeName(""))
        val r = RunResult(ok = false, exitCode = -110, output = "", note = "无法创建共享画布", elapsedMs = 0)
        val txt = RunLogStore.format("com.hepu.x", "X", r, now = 0L)
        assertTrue(txt.contains("exit=-110"))
        assertTrue(txt.contains("note=无法创建共享画布"))
        assertTrue(txt.contains("--- output ---"))
        assertTrue(File(RunLogStore.dir(ctx), "x").parentFile == RunLogStore.dir(ctx))
    }
}
