package org.hepu.service

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

/**
 * M4-lite 应用源（商店）—— 不需要自建服务器：
 *   - 本地仓库：系统文件选择器多选 repo.json + *.hug（导入到 files/repo-local/）
 *   - HTTPS 静态源：输入 https://…/repo.json（GitHub Releases / Pages、Gitee 静态页等任意静态托管）
 * 列表显示 已安装/可更新，点「安装/更新」下载 → 校验 SHA-256 → 安装（HugInstaller），已装的给「运行」。
 */
class StoreActivity : Activity() {

    private lateinit var sourceText: TextView
    private lateinit var statusText: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var refreshBtn: Button
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * density + 0.5f).toInt()
    private val store by lazy { AppStore(applicationContext) }
    private val installer by lazy { HugInstaller(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        updateSourceText()
        if (SourceStore.kind(applicationContext).isNotEmpty()) refresh()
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
            text = "应用源（商店）"
            textSize = 24f
            setTextColor(COL_BLUE)
            setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "不需要自建服务器：可以导入本地仓库（repo.json + .hug），或填任意 HTTPS 静态 repo.json 地址（如 GitHub Releases/Pages）。"
            textSize = 12f
            setTextColor(COL_SUB)
            setLineSpacing(0f, 1.4f)
            setPadding(0, dp(4), 0, dp(12))
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_bg)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        sourceText = TextView(this).apply {
            text = "当前应用源：未设置"
            textSize = 13f
            setTextColor(COL_TEXT)
            setLineSpacing(0f, 1.5f)
        }
        card.addView(sourceText)

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        val localBtn = Button(this).apply {
            text = "导入本地仓库"
            textSize = 14f
            setTextColor(COL_WHITE)
            isAllCaps = false
            setBackgroundResource(R.drawable.btn_primary_bg)
            backgroundTintList = null
            stateListAnimator = null
            setOnClickListener { pickLocalRepo() }
        }
        row1.addView(localBtn, LinearLayout.LayoutParams(0, dp(44), 1f))
        val urlBtn = Button(this).apply {
            text = "使用 HTTPS 源"
            textSize = 14f
            setTextColor(COL_BLUE)
            isAllCaps = false
            setBackgroundResource(R.drawable.btn_secondary_bg)
            backgroundTintList = null
            stateListAnimator = null
            setOnClickListener { askUrl() }
        }
        row1.addView(urlBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(8) })
        card.addView(row1)

        refreshBtn = Button(this).apply {
            text = "刷新列表"
            textSize = 14f
            setTextColor(COL_BLUE)
            isAllCaps = false
            setBackgroundResource(R.drawable.btn_secondary_bg)
            backgroundTintList = null
            stateListAnimator = null
            setOnClickListener { refresh() }
        }
        card.addView(refreshBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(8) })

        statusText = TextView(this).apply {
            text = ""
            textSize = 12f
            setTextColor(COL_SUB)
            setLineSpacing(0f, 1.4f)
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(statusText)
        root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listBox)
        return ScrollView(this).apply { addView(root) }
    }

    private fun updateSourceText() {
        val k = SourceStore.kind(applicationContext)
        val v = SourceStore.value(applicationContext)
        sourceText.text = when (k) {
            "local" -> "当前应用源：本地仓库（files/repo-local/）"
            "http" -> "当前应用源：HTTPS 静态源\n$v"
            else -> "当前应用源：未设置（可导入本地仓库，或填 HTTPS 静态 repo.json 地址）"
        }
    }

    private fun setStatus(msg: String, error: Boolean = false) {
        statusText.text = msg
        statusText.setTextColor(if (error) COL_ERROR else COL_SUB)
    }

    // ---------- 选择本地仓库 ----------
    private fun pickLocalRepo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try {
            startActivityForResult(intent, REQ_PICK)
        } catch (e: Exception) {
            setStatus("无法打开系统文件选择器：${e.message}", true)
        }
    }

    private fun nameOf(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0) ?: ""
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment ?: "file"
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        val clip = data.clipData
        if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
        else data.data?.let { uris.add(it) }
        if (uris.isEmpty()) return
        val names = uris.map { nameOf(it) }
        setStatus("正在导入本地仓库（${uris.size} 个文件）…")
        io.execute {
            try {
                val idx = store.importLocal(uris.mapIndexed { i, u -> names[i] to (contentResolver.openInputStream(u) ?: error("无法读取 ${names[i]}")) })
                main.post {
                    updateSourceText()
                    setStatus("本地仓库已导入：${idx.name}，共 ${idx.apps.size} 个应用")
                    render(idx)
                }
            } catch (e: Exception) {
                val msg = (e as? RepoException)?.message ?: "导入失败：${e.message ?: e.javaClass.simpleName}"
                main.post { setStatus(msg, true) }
            }
        }
    }

    // ---------- 设置 HTTPS 源 ----------
    private fun askUrl() {
        val edit = EditText(this).apply {
            hint = "https://…/repo.json"
            setSingleLine(true)
            setText(if (SourceStore.kind(applicationContext) == "http") SourceStore.value(applicationContext) else "")
        }
        AlertDialog.Builder(this)
            .setTitle("HTTPS 静态应用源")
            .setMessage("填 repo.json 的 https 地址（包按 repo.json 里的 entry 从同目录下载）。可用 GitHub Releases / Pages、Gitee 静态页等，任何静态托管都行，不需要服务器程序。")
            .setView(edit)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存并刷新") { _, _ ->
                val url = edit.text.toString().trim()
                if (!url.startsWith("https://")) {
                    setStatus("地址必须以 https:// 开头：$url", true)
                    return@setPositiveButton
                }
                SourceStore.set(applicationContext, "http", url)
                updateSourceText()
                refresh()
            }
            .show()
    }

    // ---------- 刷新 & 渲染 ----------
    private fun refresh() {
        val k = SourceStore.kind(applicationContext)
        if (k.isEmpty()) { setStatus("还没有设置应用源"); return }
        refreshBtn.isEnabled = false
        setStatus("正在读取应用源…")
        io.execute {
            try {
                val idx = store.fetchIndex()
                val installed = try { installer.listInstalled().associateBy { it.appId } } catch (_: Exception) { emptyMap() }
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    refreshBtn.isEnabled = true
                    setStatus("应用源：${idx.name} · 共 ${idx.apps.size} 个应用")
                    render(idx, installed)
                }
            } catch (e: Exception) {
                val msg = (e as? RepoException)?.message ?: "读取应用源失败：${e.message ?: e.javaClass.simpleName}"
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    refreshBtn.isEnabled = true
                    listBox.removeAllViews()
                    setStatus(msg, true)
                }
            }
        }
    }

    private fun render(idx: RepoIndex, installedMap: Map<String, InstalledApp>? = null) {
        val installed = installedMap ?: try { installer.listInstalled().associateBy { it.appId } } catch (_: Exception) { emptyMap() }
        listBox.removeAllViews()
        if (idx.apps.isEmpty()) {
            listBox.addView(TextView(this).apply {
                text = "这个应用源里还没有应用。"
                textSize = 13f
                setTextColor(COL_SUB)
                setPadding(dp(4), dp(8), 0, 0)
            })
            return
        }
        for (app in idx.apps) listBox.addView(buildAppCard(app, installed[app.appId]))
    }

    private fun buildAppCard(app: RepoApp, inst: InstalledApp?): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_bg)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(this).apply {
            text = app.name
            textSize = 16f
            setTextColor(COL_TEXT)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val state = when {
            inst == null -> "未安装"
            inst.version == app.version -> "已安装 v${inst.version}"
            else -> "可更新 v${inst.version} → v${app.version}"
        }
        head.addView(TextView(this).apply {
            text = state
            textSize = 12f
            setTextColor(if (inst == null) COL_SUB else COL_GREEN_DARK)
        })
        card.addView(head)
        card.addView(TextView(this).apply {
            text = "${app.appId} · v${app.version} · ${app.arch} · ${AppStore.formatSize(app.size)} · sha256 ${app.sha256.take(12)}…" +
                (if (app.session == "display") " · 图形" else "")
            textSize = 11f
            setTextColor(COL_SUB)
            setPadding(0, dp(4), 0, 0)
        })
        if (app.description.isNotEmpty()) card.addView(TextView(this).apply {
            text = app.description
            textSize = 12f
            setTextColor(COL_TEXT)
            setPadding(0, dp(4), 0, 0)
        })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        val installBtn = Button(this).apply {
            text = if (inst == null) "安装" else "重新安装 / 更新"
            textSize = 14f
            setTextColor(COL_WHITE)
            isAllCaps = false
            setBackgroundResource(R.drawable.btn_primary_bg)
            backgroundTintList = null
            stateListAnimator = null
            setOnClickListener { doInstall(app, this) }
        }
        row.addView(installBtn, LinearLayout.LayoutParams(0, dp(42), 1f))
        if (inst != null) {
            val runBtn = Button(this).apply {
                text = "运行"
                textSize = 14f
                setTextColor(COL_BLUE)
                isAllCaps = false
                setBackgroundResource(R.drawable.btn_secondary_bg)
                backgroundTintList = null
                stateListAnimator = null
                setOnClickListener { launchInstalled(inst) }
            }
            row.addView(runBtn, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(8) })
        }
        card.addView(row)
        return card
    }

    private fun launchInstalled(inst: InstalledApp) {
        val elf = File(inst.dir, inst.entry)
        val intent = if (inst.session == "display") {
            Intent(this, DisplayActivity::class.java)
                .putExtra(DisplayActivity.EXTRA_NAME, inst.name)
                .putExtra(DisplayActivity.EXTRA_ELF, elf.absolutePath)
                .putExtra(DisplayActivity.EXTRA_APP_ID, inst.appId)
        } else {
            Intent(this, RunActivity::class.java)
                .putExtra(RunActivity.EXTRA_NAME, inst.name)
                .putExtra(RunActivity.EXTRA_ELF, elf.absolutePath)
                .putExtra(RunActivity.EXTRA_APP_ID, inst.appId)
        }
        startActivity(intent)
    }

    private fun doInstall(app: RepoApp, btn: Button) {
        btn.isEnabled = false
        val oldText = btn.text
        btn.text = "下载/校验中…"
        setStatus("正在处理 ${app.name}（${AppStore.formatSize(app.size)}）…")
        io.execute {
            try {
                val pkg = store.install(app) { done, total ->
                    val pct = if (total > 0) " ${done * 100 / total}%" else ""
                    main.post { setStatus("正在下载 ${app.entry}：${AppStore.formatSize(done)}${pct}") }
                }
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    Toast.makeText(this, "已安装：${pkg.name} v${pkg.version}", Toast.LENGTH_SHORT).show()
                    refresh()
                }
            } catch (e: Exception) {
                val msg = (e as? RepoException)?.message ?: (e as? HugException)?.message ?: "安装失败：${e.message ?: e.javaClass.simpleName}"
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    btn.isEnabled = true
                    btn.text = oldText
                    setStatus(msg, true)
                }
            }
        }
    }

    companion object {
        private const val REQ_PICK = 41
        private val COL_BLUE = 0xFF1A365D.toInt()
        private val COL_TEXT = 0xFF1A1A2E.toInt()
        private val COL_SUB = 0xFF6B7280.toInt()
        private val COL_BG = 0xFFF5F7FA.toInt()
        private val COL_WHITE = 0xFFFFFFFF.toInt()
        private val COL_ERROR = 0xFFC0392B.toInt()
        private val COL_GREEN_DARK = 0xFF00796B.toInt()
    }
}
