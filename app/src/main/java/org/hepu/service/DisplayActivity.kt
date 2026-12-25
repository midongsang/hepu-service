package org.hepu.service

import android.app.Activity
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import java.io.File

/**
 * 共享画布运行页（M3-A3）：session=display 的 HUG 应用在这里全屏显示。
 *
 * 生命线：建共享文件（UxSession）→ 起运行层子进程（env HEPU_UX_SHM）→ 每 8ms 轮询 frame_seq，
 * 变了就把前台缓冲拷进 Bitmap 重绘 → 触摸/按键写入事件环 → 返回键/退出时置 quit 请求程序退出，
 * 1.5 秒不退出就 destroy 子进程。程序异常退出则跳到 RunActivity 显示日志。
 * 入参：EXTRA_NAME、EXTRA_ELF、EXTRA_APP_ID。
 */
class DisplayActivity : Activity() {

    private lateinit var canvasView: CanvasView
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var appName: String
    private lateinit var appId: String
    private var elfPath = ""

    private var session: UxSession? = null
    private var proc: NativeRunner.RunningProcess? = null
    private var lastSeq = 0
    private var paused = false
    private var exiting = false
    private var started = false

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (paused || exiting) return
            pollOnce()
            if (!exiting) handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appName = intent.getStringExtra(EXTRA_NAME) ?: "应用"
        appId = intent.getStringExtra(EXTRA_APP_ID) ?: "app"
        elfPath = intent.getStringExtra(EXTRA_ELF) ?: ""
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        canvasView = CanvasView()
        setContentView(canvasView)
        canvasView.post { if (!started) startSession() }
    }

    override fun onResume() {
        super.onResume()
        paused = false
        if (started && !exiting) handler.post(pollRunnable)
    }

    override fun onPause() {
        super.onPause()
        paused = true
        handler.removeCallbacks(pollRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        exited()
        try { proc?.destroy() } catch (_: Exception) { }
        try { session?.close() } catch (_: Exception) { }
    }

    private fun exited() {
        handler.removeCallbacksAndMessages(null)
    }

    private fun startSession() {
        started = true
        val (cw, ch) = UxSession.canvasSize(canvasView.width, canvasView.height)
        val s = try {
            UxSession(File(filesDir, "ux"), appId, cw, ch)
        } catch (e: Exception) {
            showFailure(RunResult(false, -110, "", "无法创建共享画布：${e.message ?: e.javaClass.simpleName}", 0))
            return
        }
        session = s
        canvasView.bitmap = s.bitmap
        lastSeq = s.frameSeq()
        val launch = NativeRunner.launch(
            applicationContext, File(elfPath),
            env = mapOf("HEPU_UX_SHM" to s.file.absolutePath)
        )
        val failed = launch.failed
        if (failed != null) {
            showFailure(failed)
            return
        }
        proc = launch.running
        handler.post(pollRunnable)
    }

    private fun pollOnce() {
        val s = session ?: return
        val p = proc ?: return
        val seq = s.frameSeq()
        if (seq != lastSeq) {
            lastSeq = seq
            if (s.copyFrontToBitmap()) canvasView.invalidate()
        }
        val exit = p.exitCodeOrNull()
        if (exit != null) onProcessExit(p, exit)
    }

    private fun onProcessExit(p: NativeRunner.RunningProcess, exit: Int) {
        if (exiting) return
        exiting = true
        handler.removeCallbacks(pollRunnable)
        p.joinReader(500)
        if (exit == 0) {
            finish()
        } else {
            showFailure(
                RunResult(false, exit, p.output(), NativeRunner.describeExit(exit), System.currentTimeMillis() - p.startedAt)
            )
        }
    }

    private fun showFailure(r: RunResult) {
        exiting = true
        handler.removeCallbacks(pollRunnable)
        if (isFinishing || isDestroyed) return
        startActivity(
            Intent(this, RunActivity::class.java)
                .putExtra(RunActivity.EXTRA_NAME, appName)
                .putExtra(RunActivity.EXTRA_ELF, elfPath)
                .putExtra(RunActivity.EXTRA_APP_ID, appId)
                .putExtra(RunActivity.EXTRA_RESULT_EXIT, r.exitCode)
                .putExtra(RunActivity.EXTRA_RESULT_OUTPUT, r.output)
                .putExtra(RunActivity.EXTRA_RESULT_NOTE, r.note)
                .putExtra(RunActivity.EXTRA_RESULT_ELAPSED, r.elapsedMs)
        )
        finish()
    }

    /** 请求程序退出：置 quit → 等 1.5 秒 → 不退出就销毁子进程。 */
    private fun requestExit() {
        if (exiting) return
        session?.requestQuit()
        val p = proc ?: run { finish(); return }
        Thread {
            val done = p.waitFor(EXIT_GRACE_MS)
            if (!done) p.destroy()
            runOnUiThread {
                if (exiting) return@runOnUiThread
                exiting = true
                handler.removeCallbacks(pollRunnable)
                p.joinReader(300)
                if (p.exitCodeOrNull() == 0) finish() else showFailure(
                    RunResult(false, p.exitCodeOrNull() ?: -1, p.output(), NativeRunner.describeExit(p.exitCodeOrNull() ?: -1), System.currentTimeMillis() - p.startedAt)
                )
            }
        }.apply { isDaemon = true; start() }
    }

    override fun onBackPressed() {
        requestExit()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val s = session
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) requestExit()
            return true
        }
        if (s != null && !exiting) {
            val type = if (event.action == KeyEvent.ACTION_DOWN) UxSession.EV_KEY_DOWN else UxSession.EV_KEY_UP
            s.pushEvent(type, event.keyCode, 0, 0)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** 显示视图：把共享画布 Bitmap 按比例铺满 View（1:1 或等比缩放）。 */
    private inner class CanvasView : View(this@DisplayActivity) {
        var bitmap: android.graphics.Bitmap? = null
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val dst = Rect()

        init {
            setBackgroundColor(Color.BLACK)
            setOnTouchListener { _, e ->
                val s = session ?: return@setOnTouchListener false
                if (width <= 0 || height <= 0) return@setOnTouchListener false
                val x = (e.x * s.width / width).toInt().coerceIn(0, s.width - 1)
                val y = (e.y * s.height / height).toInt().coerceIn(0, s.height - 1)
                val type = when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> UxSession.EV_TOUCH_DOWN
                    MotionEvent.ACTION_MOVE -> UxSession.EV_TOUCH_MOVE
                    MotionEvent.ACTION_UP -> UxSession.EV_TOUCH_UP
                    MotionEvent.ACTION_CANCEL -> UxSession.EV_TOUCH_CANCEL
                    else -> -1
                }
                if (type != -1) s.pushEvent(type, 0, x, y)
                true
            }
        }

        override fun onDraw(c: Canvas) {
            val b = bitmap ?: return
            dst.set(0, 0, width, height)
            c.drawBitmap(b, null, dst, paint)
        }
    }

    companion object {
        const val EXTRA_NAME = "name"
        const val EXTRA_ELF = "elf"
        const val EXTRA_APP_ID = "app_id"
        private const val POLL_MS = 8L
        private const val EXIT_GRACE_MS = 1500L
    }
}