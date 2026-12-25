package org.hepu.service

import android.accounts.AccountManager
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

/** 赫普设置中心（仿系统设置的卡片列表：账号 / 已安装应用 / 安装本地包 / 开发者 / 第三方接入 / 社区 / 关于）。 */
class SettingsCenterActivity : Activity() {

    private lateinit var accountSummary: TextView
    private lateinit var accountAction: Button
    private lateinit var appsSummary: TextView
    private val installer by lazy { HugInstaller(this) }
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var busyDialog: AlertDialog? = null

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
        busyDialog?.dismiss()
    }

    // ---------------- UI ----------------
    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COL_BG)
            setPadding(dp(16), dp(24), dp(16), dp(28))
        }
        // 品牌头：官方 HEPU 应用图标（赫普蓝底白字 HEPU）+ 赫普蓝大标题
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        header.addView(android.widget.ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        })
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        titleCol.addView(TextView(this).apply {
            text = "赫普服务"
            textSize = 26f
            setTextColor(COL_BLUE)
            setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 1.2f)
        })
        titleCol.addView(TextView(this).apply {
            text = "为赫普原生软件与游戏提供安装、账号与生态服务"
            textSize = 12f
            setTextColor(COL_SUB)
            setLineSpacing(0f, 1.4f)
            setPadding(0, dp(2), 0, 0)
        })
        header.addView(titleCol)
        root.addView(header)

        // 账号
        val accountCard = card()
        accountCard.addView(sectionLabel("账号"))
        accountSummary = TextView(this).apply {
            textSize = 14f
            setTextColor(COL_TEXT)
            setLineSpacing(0f, 1.5f)
        }
        accountCard.addView(accountSummary)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        accountAction = Button(this).apply {
            text = "添加赫普账号"
            textSize = 14f
            setTextColor(COL_WHITE)
            isAllCaps = false
            setBackgroundResource(R.drawable.btn_primary_bg)
            backgroundTintList = null
            stateListAnimator = null
            setOnClickListener { startActivity(Intent(this@SettingsCenterActivity, LoginActivity::class.java)) }
        }
        row.addView(accountAction, LinearLayout.LayoutParams(0, dp(44), 1f))
        val sysBtn = Button(this).apply {
            text = "系统账号设置"
            textSize = 14f
            setTextColor(COL_BLUE)
            isAllCaps = false
            setBackgroundResource(R.drawable.btn_secondary_bg)
            backgroundTintList = null
            stateListAnimator = null
            setOnClickListener { openSystemAccounts() }
        }
        row.addView(sysBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(8) })
        accountCard.addView(row)
        root.addView(accountCard)

        // 系统里的位置：说清楚能从哪里进（Android 不允许普通应用把条目加到设置一级列表）
        val locCard = card()
        locCard.addView(sectionLabel("系统里的位置"))
        locCard.addView(TextView(this).apply {
            text = "Android 不允许普通应用把条目加到「设置」一级列表（一级里的「Google」是系统预留给 GMS 的）。赫普服务在系统里的入口有："
            textSize = 12f
            setTextColor(COL_SUB)
            setLineSpacing(0f, 1.5f)
            setPadding(0, dp(2), 0, dp(4))
        })
        addRow(locCard, "账号", "设置 → 账号 → 赫普 · 点此直达添加账号") { openSystemAccounts() }
        addRow(locCard, "应用信息", "设置 → 应用 → 赫普服务（权限、存储、卸载）") { openAppDetails() }
        addRow(locCard, "通知栏快捷开关", "下拉通知栏 → 编辑磁贴 → 添加「赫普服务」，点一下即打开本页") {
            toast("下拉通知栏，点「编辑」（铅笔图标），把「赫普服务」拖到常用开关区")
        }
        root.addView(locCard)

        // 服务
        val serviceCard = card()
        serviceCard.addView(sectionLabel("服务"))
        appsSummary = addRow(serviceCard, "已安装应用", "查看、打开或卸载已安装的软件与游戏") {
            startActivity(Intent(this@SettingsCenterActivity, AppListActivity::class.java))
        }
        addRow(serviceCard, "安装本地 HUG 包", "离线安装 .hug 安装包（HUG2）") { pickHug() }
        addRow(serviceCard, "应用源（商店）", "本地仓库或 HTTPS 静态 repo.json，不需要自建服务器") {
            startActivity(Intent(this@SettingsCenterActivity, StoreActivity::class.java))
        }
        addRow(serviceCard, "开发者", "申请入驻、上传与上架 · 规划中") { comingSoon("开发者服务") }
        addRow(serviceCard, "第三方接入", "SDK 与接口 · 规划中") { comingSoon("第三方接入") }
        addRow(serviceCard, "社区", "用户与开发者社区 · 规划中") { comingSoon("社区") }
        root.addView(serviceCard)

        // 赫普OS
        val osCard = card()
        osCard.addView(sectionLabel("赫普OS"))
        osCard.addView(TextView(this).apply {
            text = "赫普服务是「赫普OS」的安卓端配套服务。赫普OS 是从固件开始写的 32/64 位 x86 操作系统（不基于 Linux）；本服务的软件与游戏将来自赫普OS 原生工具链。"
            textSize = 13f
            setTextColor(COL_TEXT)
            setLineSpacing(0f, 1.6f)
            setPadding(0, dp(2), 0, dp(4))
        })
        addRow(osCard, "赫普OS 主项目（GitHub）", "github.com/midongsang/hepu-os · 点此在浏览器打开") {
            openUrl(HUEPU_OS_URL)
        }
        addRow(osCard, "下载赫普OS 镜像", "hepu64_uefi.img · GitHub Releases 最新镜像") {
            openUrl(HUEPU_OS_IMG_URL)
        }
        root.addView(osCard)

        // 关于
        val aboutCard = card()
        aboutCard.addView(sectionLabel("关于"))
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }
        val aboutBody = TextView(this).apply {
            text = "赫普服务 $versionName · 本地离线版\n" +
                "系统：Android API ${Build.VERSION.SDK_INT}（Android 8.0 及以上均可安装）\n" +
                "当前版本提供：设置入口、本地账号、HUG2 安装/卸载、arm64 原生运行层（CLI / 共享画布 / 崩溃日志）、应用源（本地仓库或 HTTPS 静态 repo.json，无需服务器）。\n" +
                "开发者服务、第三方接入与社区将在后续版本开放。"
            textSize = 13f
            setTextColor(COL_TEXT)
            setLineSpacing(0f, 1.6f)
        }
        aboutCard.addView(aboutBody)
        root.addView(aboutCard)

        return ScrollView(this).apply { addView(root) }
    }

    /** android.R.attr.selectableItemBackground 是 attr id，不能直接传给 setBackgroundResource（会抛 Resources$NotFoundException，0.1.0 启动闪退的根因）；先用主题解析成 drawable 资源 id。 */
    private fun resolveSelectableBackground(): Int {
        val tv = android.util.TypedValue()
        return if (theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) tv.resourceId else 0
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.card_bg)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        }
    }

    /** 小节标题：进化绿圆点（点缀，≤15%）+ 赫普蓝粗体 */
    private fun sectionLabel(t: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(4))
        }
        box.addView(View(this).apply {
            setBackgroundResource(R.drawable.dot_green)
            layoutParams = LinearLayout.LayoutParams(dp(6), dp(6))
        })
        box.addView(TextView(this).apply {
            text = t
            textSize = 13f
            setTextColor(COL_BLUE)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(6), 0, 0, 0)
        })
        return box
    }

    private fun addRow(parent: LinearLayout, title: String, sub: String, onClick: () -> Unit): TextView {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(12))
            isClickable = true
            val bgId = resolveSelectableBackground()
            if (bgId != 0) setBackgroundResource(bgId)
            setOnClickListener { onClick() }
        }
        val t = TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(COL_TEXT)
        }
        box.addView(t)
        val s = TextView(this).apply {
            text = sub
            textSize = 12f
            setTextColor(COL_SUB)
            setLineSpacing(0f, 1.4f)
            setPadding(0, dp(2), 0, 0)
        }
        box.addView(s)
        parent.addView(box)
        val divider = View(this).apply {
            setBackgroundColor(COL_DIVIDER)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        }
        parent.addView(divider)
        return s
    }

    // ---------------- 状态刷新 ----------------
    private fun refresh() {
        val am = AccountManager.get(this)
        val accounts = am.getAccountsByType(getString(R.string.account_type))
        if (accounts.isEmpty()) {
            accountSummary.text = "未添加账号。添加后，可在 系统设置 → 账号 里看到「赫普」。"
            accountAction.text = "添加赫普账号"
        } else {
            accountSummary.text = "当前账号：" + accounts.joinToString("、") { it.name } + "\n系统设置 → 账号 里可见「赫普」"
            accountAction.text = "添加另一个账号"
        }
        Thread {
            val n = try { installer.listInstalled().size } catch (e: Exception) { 0 }
            main.post { if (!isFinishing) appsSummary.text = if (n == 0) "还没有安装应用 · 点此查看" else "已安装 $n 个应用" }
        }.start()
    }

    private fun openSystemAccounts() {
        try {
            val i = Intent(Settings.ACTION_ADD_ACCOUNT)
            i.putExtra(Settings.EXTRA_ACCOUNT_TYPES, arrayOf(getString(R.string.account_type)))
            startActivity(i)
            return
        } catch (_: Exception) {
        }
        try {
            startActivity(Intent(Settings.ACTION_SYNC_SETTINGS))
        } catch (e: Exception) {
            toast("无法打开系统账号设置，请手动进入：设置 → 账号")
        }
    }

    private fun openAppDetails() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            toast("无法打开应用信息，请手动进入：设置 → 应用 → 赫普服务")
        }
    }

    // ---------------- 安装流程 ----------------
    private fun pickHug() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        try {
            startActivityForResult(i, REQ_PICK)
        } catch (e: Exception) {
            toast("没有可用的文件选择器")
        }
    }

    @Deprecated("Activity#onActivityResult 用于兼容 Android 8.0+ 且不引入 AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        showBusy("正在读取安装包…")
        io.execute {
            try {
                val tmp = File(cacheDir, "import.hug")
                contentResolver.openInputStream(uri)?.use { ins ->
                    tmp.outputStream().use { out -> ins.copyTo(out) }
                } ?: throw HugException("无法读取所选文件")
                val pkg = HugParser.parsePackage(tmp)
                main.post {
                    hideBusy()
                    confirmInstall(tmp, pkg)
                }
            } catch (e: Exception) {
                main.post {
                    hideBusy()
                    toast("读取失败：${e.message ?: e.javaClass.simpleName}")
                }
            }
        }
    }

    private fun confirmInstall(tmp: File, pkg: HugPackage) {
        val msg = buildString {
            appendLine("名称：${pkg.name}")
            appendLine("标识：${pkg.appId}")
            appendLine("版本：${pkg.version}")
            appendLine("架构：${pkg.arch} · 运行时：${pkg.runtime}")
            appendLine("大小：${String.format("%.1f", pkg.packageSize / 1024.0 / 1024.0)} MB · 资源 ${pkg.resourceCount} 个")
            if (pkg.minMemoryMb > 0) appendLine("需要内存：≥ ${pkg.minMemoryMb} MB")
            appendLine("签名：${if (pkg.hasSignature) "带签名字段（v0.1 尚未验签）" else "未签名（本地信任）"}")
            append("注意：v0.1 只完成安装与卸载；原生运行层（arm64）将在 v0.2 接入。")
        }
        AlertDialog.Builder(this)
            .setTitle("安装「${pkg.name}」")
            .setMessage(msg)
            .setNegativeButton("取消", null)
            .setPositiveButton("安装") { _, _ -> doInstall(tmp) }
            .show()
    }

    private fun doInstall(tmp: File) {
        showBusy("正在安装…")
        io.execute {
            try {
                val pkg = installer.install(tmp)
                tmp.delete()
                main.post {
                    hideBusy()
                    toast("安装成功：${pkg.name} ${pkg.version}")
                    refresh()
                }
            } catch (e: Exception) {
                main.post {
                    hideBusy()
                    toast("安装失败：${e.message ?: e.javaClass.simpleName}")
                }
            }
        }
    }

    private fun showBusy(text: String) {
        hideBusy()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
        }
        box.addView(ProgressBar(this))
        box.addView(TextView(this).apply {
            this.text = text
            textSize = 15f
            setPadding(dp(16), 0, 0, 0)
        })
        busyDialog = AlertDialog.Builder(this).setView(box).setCancelable(false).show()
    }

    private fun hideBusy() {
        busyDialog?.dismiss()
        busyDialog = null
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        } catch (e: Exception) {
            toast("没有可用的浏览器：$url")
        }
    }

    private fun comingSoon(name: String) {
        toast("「$name」已在规划中，后续版本开放")
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private const val REQ_PICK = 1001
        // 赫普 VI 色板（hepu-os docs/architecture/BRAND_GUIDE.md）
        private val COL_BLUE = 0xFF1A365D.toInt()
        private val COL_TEXT = 0xFF1A1A2E.toInt()
        private val COL_SUB = 0xFF6B7280.toInt()
        private val COL_BG = 0xFFF5F7FA.toInt()
        private val COL_DIVIDER = 0xFFE5E8EE.toInt()
        private val COL_WHITE = 0xFFFFFFFF.toInt()
        private const val HUEPU_OS_URL = "https://github.com/midongsang/hepu-os"
        private const val HUEPU_OS_IMG_URL = "https://github.com/midongsang/hepu-os/releases/latest/download/hepu64_uefi.img"
    }
}