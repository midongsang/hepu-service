package org.hepu.service

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * M3-A4 运行层日志回传：每次运行（成功/失败/崩溃）把退出码、耗时、说明与 stdout/stderr
 * 写到应用私有目录 `files/logs/<appId>.log`（覆盖为最近一次），便于用户/开发者回传排查。
 * 崩溃时 output 里会带运行层的 `hepu-runner[inproc]: signal N addr=… pc=… sp=… pc_in_image=+0x…`。
 */
object RunLogStore {

    fun dir(context: Context): File = File(context.filesDir, "logs").apply { mkdirs() }

    fun safeName(appId: String): String =
        appId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "app" }

    fun logFile(context: Context, appId: String): File = File(dir(context), "${safeName(appId)}.log")

    fun format(appId: String, appName: String, r: RunResult, now: Long = System.currentTimeMillis()): String {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(now))
        return buildString {
            appendLine("time=$ts")
            appendLine("app=$appId ($appName)")
            appendLine("ok=${r.ok} exit=${r.exitCode} elapsed_ms=${r.elapsedMs}")
            if (r.note.isNotEmpty()) appendLine("note=${r.note}")
            appendLine("--- output ---")
            append(r.output)
            if (!r.output.endsWith("\n")) appendLine()
        }
    }

    /** 保存最近一次运行日志；返回写入的文件，失败返回 null。 */
    fun save(context: Context, appId: String, appName: String, r: RunResult): File? {
        return try {
            val f = logFile(context, appId)
            f.writeText(format(appId, appName, r))
            f
        } catch (_: Exception) {
            null
        }
    }
}
