package org.hepu.service

import android.content.Context
import android.os.Build
import java.io.File
import java.util.concurrent.TimeUnit

/** 一次原生程序运行的结果。output 为 stdout+stderr 合并文本；note 为运行层给出的中文说明（成功时为空）。 */
class RunResult(
    val ok: Boolean,
    val exitCode: Int,
    val output: String,
    val note: String,
    val elapsedMs: Long
)

/**
 * arm64 原生运行层（M3-A1）的宿主侧封装。
 *
 * 连接方式：APK 带着 `libhpe_runner.so`（aarch64 静态 ELF，见 tools/native/hepu_runner.c）,
 * 由系统解压到应用的只读 native 库目录（applicationInfo.nativeLibraryDir，需要 extractNativeLibs=true）；
 * 该目录在 Android 10+ 仍允许普通应用 exec。HUG 包解出的 ELF 位于可写数据目录（不能直接 exec），
 * 因此统一交给 libhpe_runner.so：先试 memfd + execveat / /proc/self/fd / 直接 execve 三种 exec 方式，
 * 全被拒时回退到「进程内装载」（把静态 ELF 映射进加载器自己的进程并跳转执行，见 hepu_runner.c 注释）。
 * 这里只负责拼命令行、起子进程、收集输出与退出码、超时终止。
 */
object NativeRunner {
    const val RUNNER_NAME = "libhpe_runner.so"
    const val EXIT_NOT_ARM64 = -101
    const val EXIT_ELF_MISSING = -102
    const val EXIT_RUNNER_MISSING = -103
    const val EXIT_TIMEOUT = -104
    const val RUNNER_EXIT_READ_FAIL = 125
    const val RUNNER_EXIT_EXEC_FAIL = 126
    private const val MAX_OUTPUT_CHARS = 64 * 1024

    fun isArm64Device(): Boolean = Build.SUPPORTED_ABIS?.any { it == "arm64-v8a" } == true

    fun runnerFor(context: Context): File = File(context.applicationInfo.nativeLibraryDir, RUNNER_NAME)

    fun buildCommand(context: Context, elf: File, args: List<String> = emptyList()): List<String> =
        listOf(runnerFor(context).absolutePath, elf.absolutePath) + args

    /** 一个已启动的运行层子进程（A3 图形会话用：App 需要边跑边轮询共享画布）。 */
    class RunningProcess(
        private val proc: Process,
        private val sb: StringBuffer,
        private val reader: Thread,
        val startedAt: Long
    ) {
        val isAlive: Boolean get() = try { proc.isAlive } catch (_: Exception) { false }
        fun exitCodeOrNull(): Int? = try { if (proc.isAlive) null else proc.exitValue() } catch (_: Exception) { null }
        fun output(): String = synchronized(sb) { sb.toString() }
        fun waitFor(timeoutMs: Long): Boolean = try { proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS) } catch (_: Exception) { false }
        fun destroy() { try { proc.destroy() } catch (_: Exception) { } }
        fun joinReader(ms: Long = 500) { try { reader.join(ms) } catch (_: Exception) { } }
    }

    /** 启动的结果：成功给出 RunningProcess，失败给出可直接展示的 RunResult。 */
    class Launch(val running: RunningProcess?, val failed: RunResult?)

    /** 启动运行层子进程（不等待结束），可带额外环境变量（A3：HEPU_UX_SHM 等）。 */
    fun launch(context: Context, elf: File, args: List<String> = emptyList(), env: Map<String, String> = emptyMap()): Launch {
        val t0 = System.currentTimeMillis()
        fun fail(code: Int, msg: String) = Launch(null, RunResult(false, code, "", msg, System.currentTimeMillis() - t0))

        if (!isArm64Device()) {
            return fail(EXIT_NOT_ARM64, "本机不是 arm64 设备（${Build.SUPPORTED_ABIS?.joinToString() ?: "?"}），无法运行 arm64 原生程序")
        }
        if (!elf.isFile) return fail(EXIT_ELF_MISSING, "程序文件不存在：${elf.absolutePath}")
        val runner = runnerFor(context)
        if (!runner.isFile) {
            return fail(EXIT_RUNNER_MISSING, "运行层加载器不存在：${runner.absolutePath}\n（native 库没有解压到磁盘，需 extractNativeLibs=true）")
        }
        val cmd = buildCommand(context, elf, args)
        val proc = try {
            val pb = ProcessBuilder(cmd).redirectErrorStream(true)
            pb.environment().putAll(env)
            pb.start()
        } catch (e: Exception) {
            return fail(EXIT_RUNNER_MISSING, "无法启动运行层：${e.message ?: e.javaClass.simpleName}\n命令：${cmd.joinToString(" ")}")
        }
        val sb = StringBuffer()
        val reader = Thread {
            try {
                proc.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                    val buf = CharArray(1024)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        synchronized(sb) { if (sb.length < MAX_OUTPUT_CHARS) sb.append(buf, 0, n) }
                    }
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }
        return Launch(RunningProcess(proc, sb, reader, t0), null)
    }

    fun run(context: Context, elf: File, args: List<String> = emptyList(), timeoutMs: Long = 15_000L): RunResult {
        val t0 = System.currentTimeMillis()
        fun fail(code: Int, msg: String) = RunResult(false, code, "", msg, System.currentTimeMillis() - t0)
        val launch = launch(context, elf, args)
        launch.failed?.let { return it }
        val rp = launch.running!!
        val finished = rp.waitFor(timeoutMs)
        if (!finished) {
            rp.destroy()
            rp.joinReader(300)
            val partial = rp.output()
            return RunResult(false, EXIT_TIMEOUT, partial, "运行超时（> ${timeoutMs / 1000} 秒），已终止", System.currentTimeMillis() - t0)
        }
        rp.joinReader(1000)
        val exit = rp.exitCodeOrNull() ?: -1
        val out = rp.output()
        return RunResult(exit == 0, exit, out, describeExit(exit), System.currentTimeMillis() - t0)
    }

    /** 退出码 → 中文说明（RunActivity 与 DisplayActivity 共用）。 */
    fun describeExit(exit: Int): String = when (exit) {
        0 -> ""
        EXIT_NOT_ARM64 -> "本机不是 arm64 设备，无法运行 arm64 原生程序"
        EXIT_ELF_MISSING -> "程序文件不存在"
        EXIT_RUNNER_MISSING -> "运行层加载器不可用"
        EXIT_TIMEOUT -> "运行超时，已终止"
        RUNNER_EXIT_READ_FAIL -> "运行层读不到或读坏了程序文件（exit=125）"
        RUNNER_EXIT_EXEC_FAIL -> "运行层所有启动方式都被系统拒绝（exit=126）；下面有逐项诊断（exec 三种方式的 errno、execmem 探测），请把这段诊断发给开发者"
        in 129..192 -> "程序被信号 ${exit - 128} 终止（退出码 $exit）；若上面有 hepu-runner[inproc] 的 signal/pc 诊断，请发给开发者"
        else -> "程序以退出码 $exit 结束"
    }
}