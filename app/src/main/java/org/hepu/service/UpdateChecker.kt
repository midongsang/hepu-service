package org.hepu.service

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.io.File

/** 应用自身更新信息（与 repo.json 同目录的 update.json）。 */
class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apk: String,
    val sha256: String,
    val size: Long,
    val notes: String
)

/**
 * 赫普服务自身的更新：从当前应用源（或镜像）同目录取 update.json：
 * { "version_code": 15, "version_name": "0.6.0", "apk": "hepu-service-0.6.0.apk",
 *   "sha256": "<64 hex>", "size": 123456, "notes": "…" }
 * 有新版本 → 下载 APK → SHA-256 校验 → 交给系统安装器（ApkProvider 提供 content://，不暴露文件路径）。
 */
object UpdateChecker {
    private const val MAX_UPDATE_JSON = 64L * 1024

    fun parse(text: String): UpdateInfo {
        val o = try { JSONObject(text) } catch (e: Exception) { throw RepoException("update.json 不是有效的 JSON 对象") }
        val vc = o.optInt("version_code", -1)
        if (vc <= 0) throw RepoException("update.json 缺少或非法的 version_code")
        val vn = o.optString("version_name", "").ifEmpty { vc.toString() }
        val apk = o.optString("apk", "")
        if (!RepoParser.SAFE_FILE.matches(apk) || !apk.endsWith(".apk")) throw RepoException("update.json 的 apk 字段缺失或非法：$apk")
        val sha = o.optString("sha256", "").lowercase()
        if (!RepoParser.SHA256.matches(sha)) throw RepoException("update.json 缺少或非法的 sha256（需要 64 位十六进制）")
        val size = o.optLong("size", -1L)
        if (size <= 0) throw RepoException("update.json 的 size 非法：$size")
        return UpdateInfo(vc, vn, apk, sha, size, o.optString("notes", ""))
    }

    fun isNewer(info: UpdateInfo, currentVersionCode: Int): Boolean = info.versionCode > currentVersionCode

    /** 从当前应用源的候选地址（镜像顺序）取 update.json。 */
    fun fetch(store: AppStore): UpdateInfo {
        val idxUrls = store.candidateIndexUrls()
        if (idxUrls.isEmpty()) throw RepoException("还没有设置应用源")
        val urls = idxUrls.map { AppStore.resolveSibling(it, "update.json") }
        store.cacheDir.mkdirs()
        val dest = File(store.cacheDir, "update.json")
        store.downloadFromCandidates(urls, dest, MAX_UPDATE_JSON, null, null, "update.json")
        return parse(dest.readText(Charsets.UTF_8))
    }

    /** 下载新 APK 到 files/updates/ 并校验 SHA-256（已缓存且校验通过则复用）。 */
    fun downloadApk(store: AppStore, info: UpdateInfo, progress: ((Long, Long) -> Unit)? = null): File {
        val idxUrls = store.candidateIndexUrls()
        if (idxUrls.isEmpty()) throw RepoException("还没有设置应用源")
        store.updatesDir.mkdirs()
        val dest = File(store.updatesDir, info.apk)
        if (dest.isFile && dest.length() == info.size && RepoParser.sha256(dest) == info.sha256) return dest
        val free = store.updatesDir.usableSpace
        val need = info.size + 1024 * 1024
        if (free in 1 until need) {
            throw RepoException("存储空间不足：需要约 ${AppStore.formatSize(need)}，可用 ${AppStore.formatSize(free)}")
        }
        val urls = idxUrls.map { AppStore.resolveSibling(it, info.apk) }
        store.downloadFromCandidates(urls, dest, AppStore.MAX_UPDATE_BYTES, info.sha256, progress, info.apk)
        return dest
    }

    fun installIntent(apk: File): Intent {
        val uri: Uri = ApkProvider.uriFor(apk)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            clipData = ClipData.newRawUri("apk", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun currentVersionCode(ctx: Context): Int = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
    } catch (_: Exception) {
        0
    }
}
