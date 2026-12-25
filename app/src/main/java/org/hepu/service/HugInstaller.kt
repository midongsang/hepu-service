package org.hepu.service

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** 已安装应用（registry.tsv 行 + 应用目录里的 manifest.json）。 */
class InstalledApp(
    val appId: String,
    val name: String,
    val version: String,
    val category: String,
    val runtime: String,
    val session: String,
    val entry: String,
    val icon: String,
    val minMemoryMb: Long,
    val arch: String,
    val dir: File
)

/**
 * HUG 安装事务（与 tools/hug/hug.c 的 hepkg 同一套语义）：
 *   <files>/apps/<app_id>/          程序本体（manifest.json + entry + 资源）
 *   <files>/apps/.staging/<app_id>/ 安装临时目录，成功后原子改名
 *   <files>/apps/registry.tsv       注册表（tmp + 原子替换）
 *   <files>/cfg/<app_id>/           配置/存档，卸载默认保留
 * 卸载只删程序目录和注册表行。
 */
class HugInstaller(context: Context) {
    private val filesDir: File = context.filesDir
    private val appsDir = File(filesDir, "apps")
    private val stagingBase = File(appsDir, ".staging")
    private val registry = File(appsDir, "registry.tsv")
    private val cfgDir = File(filesDir, "cfg")

    private fun lock() = COMPANION_LOCK

    fun install(hug: File): HugPackage = synchronized(lock()) {
        val pkg = HugParser.parsePackage(hug)
        appsDir.mkdirs()
        stagingBase.mkdirs()

        val staging = File(stagingBase, pkg.appId)
        deleteRecursive(staging)
        if (!staging.mkdirs()) throw HugException("无法创建 staging 目录")

        try {
            writeSynced(File(staging, "manifest.json"), pkg.manifestBytes)
            for (r in pkg.resources) {
                val f = File(staging, r.name)
                f.parentFile?.mkdirs()
                writeSynced(f, r.data)
            }
            if (pkg.elfBytes.isNotEmpty()) {
                val f = File(staging, pkg.entry)
                f.parentFile?.mkdirs()
                writeSynced(f, pkg.elfBytes)
                f.setExecutable(true, false)
            }
        } catch (e: Exception) {
            deleteRecursive(staging)
            throw e
        }

        val finalDir = File(appsDir, pkg.appId)
        val oldDir = File(appsDir, ".old.${pkg.appId}")
        deleteRecursive(oldDir)
        val hadOld = finalDir.exists()
        if (hadOld && !finalDir.renameTo(oldDir)) {
            deleteRecursive(staging)
            throw HugException("旧版本移到 .old 失败")
        }
        if (!staging.renameTo(finalDir)) {
            if (hadOld) oldDir.renameTo(finalDir)
            deleteRecursive(staging)
            throw HugException("原子替换失败")
        }
        if (hadOld) deleteRecursive(oldDir)

        val line = listOf(
            pkg.appId, pkg.name, pkg.category, pkg.runtime, pkg.session,
            pkg.entry, pkg.icon, pkg.minMemoryMb.toString(), pkg.arch
        ).joinToString("\t")
        registryUpdate(pkg.appId, line)
        cfgDir.mkdirs()
        pkg
    }

    fun uninstall(appId: String): Boolean = synchronized(lock()) {
        val dir = File(appsDir, appId)
        val removed = if (dir.exists()) deleteRecursive(dir) else false
        registryUpdate(appId, null)
        removed
    }

    fun listInstalled(): List<InstalledApp> = synchronized(lock()) {
        val out = ArrayList<InstalledApp>()
        if (!registry.exists()) return out
        for (ln in registry.readLines(Charsets.UTF_8)) {
            if (ln.isBlank()) continue
            val p = ln.split("\t")
            if (p.size < 6) continue
            val dir = File(appsDir, p[0])
            var version = ""
            try {
                val mf = File(dir, "manifest.json")
                if (mf.exists()) version = JSONObject(mf.readText(Charsets.UTF_8)).optString("version", "")
            } catch (_: Exception) {
            }
            out.add(
                InstalledApp(
                    p[0], p[1], version, p.getOrElse(2) { "app" }, p.getOrElse(3) { "native64" },
                    p.getOrElse(4) { "none" }, p.getOrElse(5) { "" }, p.getOrElse(6) { "" },
                    p.getOrElse(7) { "0" }.toLongOrNull() ?: 0L, p.getOrElse(8) { "" }, dir
                )
            )
        }
        out
    }

    private fun registryUpdate(appId: String, newLine: String?) {
        appsDir.mkdirs()
        val tmp = File(appsDir, ".registry.tsv.tmp")
        val sb = StringBuilder()
        var wroteNew = false
        if (registry.exists()) {
            for (ln in registry.readLines(Charsets.UTF_8)) {
                val id = ln.substringBefore('\t')
                if (id == appId) {
                    if (newLine != null && !wroteNew) { sb.append(newLine).append('\n'); wroteNew = true }
                    continue
                }
                if (ln.isNotBlank()) sb.append(ln).append('\n')
            }
        }
        if (newLine != null && !wroteNew) sb.append(newLine).append('\n')
        writeSynced(tmp, sb.toString().toByteArray(Charsets.UTF_8))
        if (registry.exists()) registry.delete()
        if (!tmp.renameTo(registry)) throw HugException("注册表写入失败")
    }

    private fun writeSynced(f: File, data: ByteArray) {
        FileOutputStream(f).use { os ->
            os.write(data)
            os.flush()
            os.fd.sync()
        }
    }

    private fun deleteRecursive(f: File): Boolean {
        if (!f.exists()) return true
        if (f.isDirectory) {
            f.listFiles()?.forEach { deleteRecursive(it) }
        }
        return f.delete()
    }

    companion object {
        private val COMPANION_LOCK = Any()
    }
}