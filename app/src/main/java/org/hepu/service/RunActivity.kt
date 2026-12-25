package org.hepu.service

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

/**
 * 运行结果页（M3-A1）：把 HUG 包解出的 arm64 原生程序交给运行层（libhpe_runner.so）启动，
 * 回显 stdout/stderr 合并输出、退出码与耗时。
 * 入参：EXTRA_NAME（应用名）、EXTRA_ELF（程序 ELF 的绝对路径）。
 */
class RunActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var outputText: TextView
    private lateinit var runButton: Button
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * density + 0.5f).toInt()

    private var appName = "应用"
    private var elfPath = ""
    private var appId = ""
    private lateinit var logText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appName = intent.getStringExtra(EXTRA_NAME) ?: "应用"
        elfPath = intent.getStringExtra(EXTRA_ELF) ?: ""
        appId = intent.getStringExtra(EXTRA_APP_ID) ?: guessAppId(elfPath)
        setContentView(buildUi())
        // 从 DisplayActivity 跳来时带着已收集的运行结果：直接展示，不重跑
        val preExit = intent.getIntExtra(EXTRA_RESULT_EXIT, Int.MIN_VALUE)
        if (preExit != Int.MIN_VALUE) {
            runButton.isEnabled = true
            show(
                RunResult(
                    ok = false,
                    exitCode = preExit,
                    output = intent.getStringExtra(EXTRA_RESULT_OUTPUT) ?: "",
                    note = intent.getStringExtra(EXTRA_RESULT_NOTE) ?: NativeRunner.describeExit(preExit),
                    elapsedMs = intent.getLongExtra(EXTRA_RESULT_ELAPSED, 0L)
                )
            )
        } else {
            startRun()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COL_BG)
            setPadding(dp(16), dp(24), dp(16), dp(28))
        }
        root.addView(TextView(this).apply {
            text = "运行 · $appName"
            textSize = 24f
            setTextColor(COL_BLUE)
            setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 1.2f)
        })
        root.addView(TextView(this).apply {
            text = "arm64 原生运行层（M3）· 下面是程序的输出（stdout + stderr）"
            textSize = 12f
            setTextColor(COL_SUB)
            setPadding(0, dp(4), 0, dp(14))
        })

        // 状态 + 按钮卡片
        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_bg)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        statusText = TextView(this).apply {
            text = "准备运行…"
            textSize = 14f
            setTextColor(COL_TEXT)
            setLineSpacing(0f, 1.5f)
        }
        statusCard.addView(statusText)
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        runButton = Button(this).apply {
            text = "重新运行"
            textSize = 14f
            setTextColor(COL_WHITE)
            isAllCaps = false
            setBackgroundResource(R.drawable.btn_primary_bg)
            backgroundTintList = null
            stateListAnimator = null
            setOnClickListener { startRun() }
        }
        btnRow.addView(runButton, LinearLayout.LayoutParams(0, dp(44), 1f))
        val back = Button(this).apply {
            text = "返回"
            textSize = 14f
            setTextColor(COL_BLUE)
            isAllCaps = false
            setBackgroundResource(R.drawable.btn_secondary_bg)
            backgroundTintList = null
            stateListAnimator = null
            setOnClickListener { finish() }
        }
        btnRow.addView(back, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(8) })
        statusCard.addView(btnRow)
        logText = TextView(this).apply {
            text = ""
            textSize = 11f
            setTextColor(COL_SUB)
            setPadding(0, dp(8), 0, 0)
        }
        statusCard.addView(logText)
        root.addView(statusCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        // 输出卡片
        val outCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_bg)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        outCard.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(View(this@RunActivity).apply {
                setBackgroundResource(R.drawable.dot_green)
                layoutParams = LinearLayout.LayoutParams(dp(6), dp(6))
            })
            addView(TextView(this@RunActivity).apply {
                text = "程序输出"
                textSize = 13f
                setTextColor(COL_BLUE)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(6), 0, 0, 0)
            })
        })
        outputText = TextView(this).apply {
            text = "（等待输出…）"
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(COL_TEXT)
            setLineSpacing(0f, 1.4f)
            setTextIsSelectable(true)
            setPadding(0, dp(8), 0, 0)
        }
        outCard.addView(outputText)
        root.addView(outCard)

        return ScrollView(this).apply {
            setBackgroundColor(COL_BG)
            addView(root)
        }
    }

    private fun startRun() {
        runButton.isEnabled = false
        statusText.text = "运行中…"
        statusText.setTextColor(COL_TEXT)
        outputText.text = "（等待输出…）"
        val elf = File(elfPath)
        io.execute {
            val r = NativeRunner.run(applicationContext, elf)
            main.post {
                if (isFinishing || isDestroyed) return@post
                runButton.isEnabled = true
                show(r)
            }
        }
    }

    private fun show(r: RunResult) {
        // A4 日志回传：每次运行（含崩溃/失败）都落一份最近日志 files/logs/<appId>.log
        val logFile = RunLogStore.save(applicationContext, appId.ifEmpty { "app" }, appName, r)
        logText.text = if (logFile != null) "运行日志已保存：files/logs/${logFile.name}${if (!r.ok) "（失败/崩溃请把这份日志发给开发者）" else ""}" else ""
        if (r.ok) {
            statusText.setTextColor(COL_GREEN_DARK)
            statusText.text = "运行成功 · 退出码 ${r.exitCode} · 耗时 ${r.elapsedMs} ms"
            outputText.text = r.output.ifEmpty { "（程序没有输出）" }
        } else {
            statusText.setTextColor(COL_ERROR)
            val head = when (r.exitCode) {
                NativeRunner.EXIT_NOT_ARM64 -> "无法在本机运行"
                NativeRunner.EXIT_RUNNER_MISSING -> "运行层不可用"
                NativeRunner.EXIT_ELF_MISSING -> "程序文件缺失"
                NativeRunner.EXIT_TIMEOUT -> "运行超时"
                NativeRunner.RUNNER_EXIT_EXEC_FAIL -> "系统拒绝了运行层的所有启动方式（exit=126）"
                NativeRunner.RUNNER_EXIT_READ_FAIL -> "运行层读取程序失败（exit=125）"
                else -> "程序异常结束 · 退出码 ${r.exitCode} · 耗时 ${r.elapsedMs} ms"
            }
            statusText.text = head + if (r.note.isNotEmpty() && !head.contains(r.note)) "\n${r.note}" else ""
            outputText.text = r.output.ifEmpty { "（无输出）" }
        }
    }

    /** 从 ELF 路径猜 appId：files/apps/<appId>/bin/hello → <appId>（没传 EXTRA_APP_ID 时的兜底） */
    private fun guessAppId(elf: String): String {
        val p = File(elf).parentFile?.parentFile
        return p?.name ?: "app"
    }

    companion object {
        const val EXTRA_APP_ID = "app_id"
        const val EXTRA_NAME = "name"
        const val EXTRA_ELF = "elf"
        const val EXTRA_RESULT_EXIT = "result_exit"
        const val EXTRA_RESULT_OUTPUT = "result_output"
        const val EXTRA_RESULT_NOTE = "result_note"
        const val EXTRA_RESULT_ELAPSED = "result_elapsed"
        private val COL_BLUE = 0xFF1A365D.toInt()
        private val COL_TEXT = 0xFF1A1A2E.toInt()
        private val COL_SUB = 0xFF6B7280.toInt()
        private val COL_BG = 0xFFF5F7FA.toInt()
        private val COL_WHITE = 0xFFFFFFFF.toInt()
        private val COL_ERROR = 0xFFC0392B.toInt()
        private val COL_GREEN_DARK = 0xFF00796B.toInt() // 进化绿同色系的深色文字版（保证浅底可读）
    }
}