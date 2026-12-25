package org.hepu.service

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/** 闪退诊断页：显示最近一次崩溃堆栈，支持复制（发截图/粘贴给开发者即可定位）。 */
class CrashActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val trace = intent.getStringExtra(EXTRA_TRACE)
            ?: File(filesDir, "crash_last.txt").takeIf { it.exists() }?.readText()
            ?: "（没有崩溃记录）"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF5F7FA.toInt())
            setPadding(36, 48, 36, 36)
        }
        root.addView(TextView(this).apply {
            text = "赫普服务遇到错误"
            textSize = 22f
            setTextColor(0xFF1A365D.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        val tv = TextView(this).apply {
            text = trace
            textSize = 11f
            setTextColor(0xFF1A1A2E.toInt())
            setTextIsSelectable(true)
            setPadding(0, 24, 0, 24)
        }
        root.addView(ScrollView(this).apply {
            addView(tv)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(Button(this).apply {
            text = "复制错误信息"
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("hepu-crash", trace))
                Toast.makeText(this@CrashActivity, "已复制", Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(Button(this).apply {
            text = "关闭应用"
            setOnClickListener {
                finishAffinity()
                CrashExit.kill()
            }
        })
        setContentView(root)
    }

    @Deprecated("兼容 API 26+，不依赖 OnBackPressedDispatcher")
    override fun onBackPressed() {
        finishAffinity()
        CrashExit.kill()
    }

    companion object {
        const val EXTRA_TRACE = "trace"
    }
}