package org.hepu.service

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** 应用源设置：kind = "local"（已导入到 files/repo-local/）或 "http"（静态 repo.json 的 https 地址）。 */
object SourceStore {
    private const val PREFS = "hepu_source"
    fun kind(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("kind", "") ?: ""
    fun value(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("value", "") ?: ""
    fun set(ctx: Context, kind: String, value: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("kind", kind).putString("value", value).apply()
    }
    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

/**
 * M4-lite 应用源（不需要服务器）：
 *   - 本地仓库：files/repo-local/ 里放 repo.json + *.hug（用户在「应用源」页多选文件导入）
 *   - 静态 HTTPS 源：任意 https://…/repo.json，包按 entry 相对地址下载到 files/repo-cache/ 并校验 sha256
 * 所有失败都抛 RepoException（中文说明），由界面直接展示。
 */
class AppStore(private val ctx: Context, private val requireHttps: Boolean = true) {

    val localDir: File = File(ctx.filesDir, "repo-local")
    val cacheDir: File = File(ctx.filesDir, "repo-cache")

    companion object {
        const val MAX_INDEX_BYTES = 1L * 1024 * 1024
        const val MAX_PACKAGE_BYTES = 256L * 1024 * 1024
        const val USER_AGENT = "HepuService/0.5"

        /** 把相对 entry 解析到 base（repo.json 的 URL）同目录下 */
        fun resolveUrl(baseUrl: String, entry: String): String {
            val clean = baseUrl.substringBefore('#').substringBefore('?')
            val dir = clean.substring(0, clean.lastIndexOf('/') + 1)
            return dir + entry
        }

        fun formatSize(bytes: Long): String =
            if (bytes >= 1024 * 1024) "%.1f MB".format(bytes / 1048576.0) else "%.0f KB".format(bytes / 1024.0)
    }

    /** 导入本地仓库：把用户选中的 files 复制进 files/repo-local/（先清空旧内容）。返回 repo.json 解析结果。 */
    fun importLocal(files: List<Pair<String, java.io.InputStream>>): RepoIndex {
        // 只接受 repo.json + 若干 .hug（其余忽略），文件名只取文件名部分
        val keep = files.filter { (n, _) -> n == "repo.json" || n.lowercase().endsWith(".hug") }
        if (keep.none { it.first == "repo.json" }) throw RepoException("选择里没有 repo.json（请把 repo.json 和 .hug 一起选中）")
        localDir.mkdirs()
        localDir.listFiles()?.forEach { it.delete() }
        for ((name, ins) in keep) {
            val safe = File(name).name
            if (safe != "repo.json" && !RepoParser.SAFE_FILE.matches(safe)) throw RepoException("文件名非法：$name")
            ins.use { input ->
                FileOutputStream(File(localDir, safe)).use { out -> input.copyTo(out) }
            }
        }
        val text = File(localDir, "repo.json").readText(Charsets.UTF_8)
        val idx = RepoParser.parse(text)
        SourceStore.set(ctx, "local", localDir.absolutePath)
        return idx
    }

    /** 读取当前源的索引（本地读文件；http 下载 repo.json）。 */
    fun fetchIndex(): RepoIndex {
        return when (SourceStore.kind(ctx)) {
            "local" -> {
                val f = File(localDir, "repo.json")
                if (!f.isFile) throw RepoException("本地仓库没有 repo.json（请重新导入）")
                RepoParser.parse(f.readText(Charsets.UTF_8))
            }
            "http" -> {
                val url = SourceStore.value(ctx)
                checkUrl(url)
                cacheDir.mkdirs()
                val f = File(cacheDir, "repo.json")
                httpGet(url, f, MAX_INDEX_BYTES, null)
                RepoParser.parse(f.readText(Charsets.UTF_8))
            }
            else -> throw RepoException("还没有设置应用源")
        }
    }

    /** 取某个应用的 .hug（本地拷/读；http 下载到缓存）并校验 sha256。返回已校验的文件。 */
    fun fetchPackage(app: RepoApp, progress: ((Long, Long) -> Unit)? = null): File {
        val f: File = when (SourceStore.kind(ctx)) {
            "local" -> {
                val lf = File(localDir, app.entry)
                if (!lf.isFile) throw RepoException("本地仓库缺少文件：${app.entry}（请把 .hug 和 repo.json 一起导入）")
                lf
            }
            "http" -> {
                val url = resolveUrl(SourceStore.value(ctx), app.entry)
                checkUrl(url)
                cacheDir.mkdirs()
                val dest = File(cacheDir, app.entry)
                if (dest.isFile && dest.length() == app.size && RepoParser.sha256(dest) == app.sha256) {
                    return dest   // 缓存命中
                }
                dest.delete()
                val free = cacheDir.usableSpace
                val need = app.size + 1024 * 1024
                if (free in 1 until need) {
                    throw RepoException("存储空间不足：需要约 ${formatSize(need)}，可用 ${formatSize(free)}")
                }
                val tmp = File(cacheDir, app.entry + ".part")
                tmp.delete()
                try {
                    httpGet(url, tmp, MAX_PACKAGE_BYTES, progress)
                } catch (e: RepoException) {
                    tmp.delete()
                    throw RepoException(e.message ?: "下载失败")
                }
                if (!tmp.renameTo(dest)) { tmp.delete(); throw RepoException("保存下载文件失败") }
                dest
            }
            else -> throw RepoException("还没有设置应用源")
        }
        val actual = RepoParser.sha256(f)
        if (actual != app.sha256) {
            f.delete()
            throw RepoException("校验失败（SHA-256 不一致）：${app.entry} 可能损坏或被替换，已拒绝安装\n期望 ${app.sha256.take(16)}…\n实际 ${actual.take(16)}…")
        }
        return f
    }

    /** 下载/取包 → 校验 → 安装（HugInstaller 事务）。 */
    fun install(app: RepoApp, progress: ((Long, Long) -> Unit)? = null): HugPackage {
        val f = fetchPackage(app, progress)
        return HugInstaller(ctx).install(f)
    }

    private fun checkUrl(url: String) {
        if (url.startsWith("https://")) return
        if (!requireHttps && url.startsWith("http://")) return
        throw RepoException("应用源地址必须是 https:// 开头（当前：$url）")
    }

    private fun httpGet(url: String, dest: File, maxBytes: Long, progress: ((Long, Long) -> Unit)?) {
        var conn: HttpURLConnection? = null
        try {
            val u = try { URL(url) } catch (e: Exception) { throw RepoException("地址格式不对：$url") }
            conn = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val code = conn.responseCode
            if (code != 200) throw RepoException("下载失败：服务器返回 HTTP $code（$url）")
            val total = conn.contentLengthLong
            if (total > maxBytes) throw RepoException("文件过大：${formatSize(total)}（上限 ${formatSize(maxBytes)}）")
            dest.parentFile?.mkdirs()
            var count = 0L
            conn.inputStream.use { ins ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        count += n
                        if (count > maxBytes) throw RepoException("文件过大：超过上限 ${formatSize(maxBytes)}")
                        out.write(buf, 0, n)
                        progress?.invoke(count, if (total > 0) total else -1L)
                    }
                }
            }
            if (total > 0 && count != total) throw RepoException("下载不完整：收到 ${formatSize(count)}，应为 ${formatSize(total)}")
        } catch (e: RepoException) {
            throw e
        } catch (e: UnknownHostException) {
            throw RepoException("网络不可用或域名无法解析：${e.message ?: url}")
        } catch (e: SocketTimeoutException) {
            throw RepoException("连接超时：$url")
        } catch (e: IOException) {
            throw RepoException("网络错误：${e.message ?: e.javaClass.simpleName}（$url）")
        } finally {
            conn?.disconnect()
        }
    }
}
