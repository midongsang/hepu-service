package org.hepu.service

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/** 已安装应用列表：查看详情、运行（交给 arm64 运行层 RunActivity）、卸载（保留配置/存档）。 */
class AppListActivity : Activity() {

    private lateinit var container: LinearLayout
    private lateinit var emptyText: TextView
    private val installer by lazy { HugInstaller(this) }
    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF5F7FA.toInt())
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }
        root.addView(TextView(this).apply {
            text = "已安装应用"
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFF1A365D.toInt())
        })
        emptyText = TextView(this).apply {
            text = "还没有安装任何应用。\n回到「赫普服务」→ 安装本地 HUG 包。"
            textSize = 14f
            setTextColor(0xFF6B7280.toInt())
            setPadding(0, dp(16), 0, 0)
        }
        root.addView(emptyText)
        container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(container)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        container.removeAllViews()
        val apps = try { installer.listInstalled() } catch (e: Exception) { emptyList<InstalledApp>() }
        emptyText.visibility = if (apps.isEmpty()) View.VISIBLE else View.GONE
        for (a in apps) container.addView(buildRow(a))
    }

    private fun buildRow(a: InstalledApp): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.card_bg)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            setOnClickListener { showDetail(a) }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        }
        val icon = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        val bmp = loadIcon(a)
        if (bmp != null) icon.setImageBitmap(bmp) else icon.setImageResource(R.mipmap.ic_launcher)
        card.addView(icon)

        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        texts.addView(TextView(this).apply {
            text = a.name
            textSize = 17f
            setTextColor(0xFF1A1A2E.toInt())
        })
        texts.addView(TextView(this).apply {
            text = "${a.appId} · ${a.version} · ${a.runtime} · ${a.category}"
            textSize = 12f
            setTextColor(0xFF6B7280.toInt())
            setPadding(0, dp(2), 0, 0)
        })
        card.addView(texts)
        return card
    }

    private fun loadIcon(a: InstalledApp): android.graphics.Bitmap? {
        if (a.icon.isEmpty()) return null
        return try {
            val f = File(a.dir, a.icon)
            if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
        } catch (e: Exception) {
            null
        }
    }

    private fun showDetail(a: InstalledApp) {
        val hostAbi = if (NativeRunner.isArm64Device()) "arm64" else "非 arm64"
        val msg = "标识：${a.appId}\n版本：${a.version}\n架构：${a.arch.ifEmpty { "未知" }}（本机 $hostAbi）\n类别：${a.category}\n运行时：${a.runtime} · 会话：${a.session}\n" +
            "入口：${a.entry}\n最低内存：${if (a.minMemoryMb > 0) "≥ ${a.minMemoryMb} MB" else "未声明"}\n" +
            "安装目录：${a.dir.absolutePath}"
        AlertDialog.Builder(this)
            .setTitle(a.name)
            .setMessage(msg)
            .setNegativeButton("关闭", null)
            .setNeutralButton("运行") { _, _ ->
                val elf = File(a.dir, a.entry)
                // session=display 的包（A3 共享画布）进 DisplayActivity 全屏显示；其余进 RunActivity 看文字输出
                val intent = if (a.session == "display") {
                    Intent(this, DisplayActivity::class.java)
                        .putExtra(DisplayActivity.EXTRA_NAME, a.name)
                        .putExtra(DisplayActivity.EXTRA_ELF, elf.absolutePath)
                        .putExtra(DisplayActivity.EXTRA_APP_ID, a.appId)
                } else {
                    Intent(this, RunActivity::class.java)
                        .putExtra(RunActivity.EXTRA_NAME, a.name)
                        .putExtra(RunActivity.EXTRA_ELF, elf.absolutePath)
                        .putExtra(RunActivity.EXTRA_APP_ID, a.appId)
                }
                startActivity(intent)
            }
            .setPositiveButton("卸载") { _, _ -> confirmUninstall(a) }
            .show()
    }

    private fun confirmUninstall(a: InstalledApp) {
        AlertDialog.Builder(this)
            .setTitle("卸载「${a.name}」")
            .setMessage("将删除程序文件并更新注册表；配置与存档（cfg/${a.appId}）默认保留。")
            .setNegativeButton("取消", null)
            .setPositiveButton("卸载") { _, _ ->
                try {
                    installer.uninstall(a.appId)
                    Toast.makeText(this, "已卸载：${a.name}", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "卸载失败：${e.message}", Toast.LENGTH_LONG).show()
                }
                refresh()
            }
            .show()
    }
}