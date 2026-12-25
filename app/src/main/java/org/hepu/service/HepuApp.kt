package org.hepu.service

import android.app.Application
import android.content.Intent
import android.os.Process
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 全局异常兜底：闪退时把堆栈落到 files/crash_last.txt，并弹出 CrashActivity 显示堆栈（真机无 adb 也能看到原因）。 */
class HepuApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            val trace = try {
                buildString {
                    append("时间：")
                    append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
                    append("\n线程：").append(t.name)
                    append("\n应用版本：").append(packageManager.getPackageInfo(packageName, 0).versionName)
                    append("\nAndroid：").append(android.os.Build.VERSION.RELEASE).append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(") ")
                    append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL)
                    append("\n\n").append(e.stackTraceToString())
                }
            } catch (_: Throwable) {
                e.stackTraceToString()
            }
            try {
                File(filesDir, "crash_last.txt").writeText(trace)
                val i = Intent(this, CrashActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra(CrashActivity.EXTRA_TRACE, trace)
                startActivity(i)
            } catch (_: Throwable) {
                prev?.uncaughtException(t, e)
            }
        }
    }
}

/** 供 CrashActivity 关闭页面后结束进程。 */
object CrashExit {
    fun kill() {
        Process.killProcess(Process.myPid())
    }
}