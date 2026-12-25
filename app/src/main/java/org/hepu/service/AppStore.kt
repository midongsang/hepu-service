package org.hepu.service

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** 应用源设置：kind = "auto"（预置示例源，按镜像顺序自动回退）或 "http"（自定义 https repo.json 地址）。 */
object SourceStore {
    private const val PREFS = "hepu_source"
    fun kind(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("kind", "") ?: ""
    fun value(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("value", "") ?: ""
    fun lastGood(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("last_good", "") ?: ""
    fun set(ctx: Context, kind: String, value: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("kind", kind).putString("value", value).putString("last_good", "").apply()
    }
    fun setLastGood(ctx: Context, url: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("last_good", url).apply()
    }
    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

class IndexResult(val index: RepoIndex, val url: String)

/**
 * M4-lite 应用源（不需要服务器，只有 HTTPS 静态源）：
 *   - 自动模式（示例源）：按 DEFAULT_REPO_URLS 顺序尝试（国内镜像 gh-proxy / ghproxy → GitHub 直连），
 *     哪个通就用哪个，并把「上次成功的索引地址」记住；包和 update.json 都跟着同一个镜像取。
 *   - 自定义模式：用户填的 https://…/repo.json 为唯一来源。
 * 包下载到 files/repo-cache/，必须通过 SHA-256 校验才安装。所有失败都抛 RepoException（中文说明）。
 */
class AppStore(private val ctx: Context, private val requireHttps: Boolean = true) {

    val cacheDir: File = File(ctx.filesDir, "repo-cache")
    val updatesDir: File = File(ctx.filesDir, "updates")

    companion object {
        private const val GH = "https://github.com/midongsang/hepu-service/releases/latest/download"
        /** 预置示例源（国内优先的镜像顺序；都是静态地址，不需要服务器） */
        var DEFAULT_REPO_URLS: List<String> = listOf(
            "https://gh-proxy.com/$GH/repo.json",
            "https://ghproxy.net/$GH/repo.json",
            "$GH/repo.json"
        )
        val DEFAULT_REPO_URL: String get() = DEFAULT_REPO_URLS[0]

        const val MAX_INDEX_BYTES = 1L * 1024 * 1024
        const val MAX_PACKAGE_BYTES = 256L * 1024 * 1024
        const val MAX_UPDATE_BYTES = 128L * 1024 * 1024
        const val USER_AGENT = "HepuService/0.6"

        /** 把相对 entry 解析到 base（repo.json 的 URL）同目录下 */
        fun resolveUrl(baseUrl: String, entry: String): String = resolveSibling(baseUrl, entry)

        /** index/update.json 所在目录下的另一个文件名（indexUrl 可以是 gh-proxy 包裹的长 URL，同样适用） */
        fun resolveSibling(indexUrl: String, name: String): String {
            val clean = indexUrl.substringBefore('#').substringBefore('?')
            return clean.substring(0, clean.lastIndexOf('/') + 1) + name
        }

        fun formatSize(bytes: Long): String =
            if (bytes >= 1024 * 1024) "%.1f MB".format(bytes / 1048576.0) else "%.0f KB".format(bytes / 1024.0)

        fun hostOf(url: String): String = try { URL(url).host } catch (_: Exception) { url }
    }

    /** 当前要尝试的索引地址（自动模式：上次成功的排最前，其后是镜像顺序；自定义：唯一地址）。 */
    fun candidateIndexUrls(): List<String> {
        return when (SourceStore.kind(ctx)) {
            "auto" -> {
                val last = SourceStore.lastGood(ctx)
                val all = DEFAULT_REPO_URLS
                if (last.isNotEmpty() && all.contains(last)) listOf(last) + all.filter { it != last } else all
            }
            "http" -> {
                val v = SourceStore.value(ctx)
                if (v.isEmpty()) emptyList() else listOf(v)
            }
            else -> emptyList()
        }
    }

    /** 读取当前源的索引：依次尝试候选地址，第一个成功的写回 lastGood。 */
    fun fetchIndex(): IndexResult {
        val urls = candidateIndexUrls()
        if (urls.isEmpty()) throw RepoException("还没有设置应用源")
        cacheDir.mkdirs()
        val errs = ArrayList<String>()
        for (u in urls) {
            try {
                checkUrl(u)
                val tmp = File(cacheDir, "repo.json.part")
                tmp.delete()
                httpGet(u, tmp, MAX_INDEX_BYTES, null)
                val text = tmp.readText(Charsets.UTF_8)
                val idx = RepoParser.parse(text)
                SourceStore.setLastGood(ctx, u)
                return IndexResult(idx, u)
            } catch (e: RepoException) {
                errs.add("- $u：${e.message}")
            } catch (e: Exception) {
                errs.add("- $u：${e.message ?: e.javaClass.simpleName}")
            }
        }
        if (errs.size == 1) throw RepoException(errs[0].substringAfter("："))
        throw RepoException("所有地址都连不上：\n" + errs.joinToString("\n"))
    }

    /**
     * 依次从候选地址下载到 dest，可选 SHA-256 校验；成功返回使用的地址，全部失败抛出带各地址原因的 RepoException。
     */
    fun downloadFromCandidates(
        urls: List<String>,
        dest: File,
        maxBytes: Long,
        sha256: String?,
        progress: ((Long, Long) -> Unit)? = null,
        label: String = dest.name
    ): String {
        if (urls.isEmpty()) throw RepoException("没有可用的下载地址")
        val errs = ArrayList<String>()
        for (u in urls) {
            val tmp = File(dest.absolutePath + ".part")
            try {
                checkUrl(u)
                tmp.delete()
                httpGet(u, tmp, maxBytes, progress)
                if (sha256 != null) {
                    val actual = RepoParser.sha256(tmp)
                    if (actual != sha256) {
                        throw RepoException(
                            "校验失败（SHA-256 不一致）：$label 可能损坏或被替换，已拒绝安装\n" +
                                "期望 ${sha256.take(16)}…\n实际 ${actual.take(16)}…"
                        )
                    }
                }
                dest.parentFile?.mkdirs()
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) throw RepoException("保存下载文件失败")
                return u
            } catch (e: RepoException) {
                errs.add("- $u：${e.message}")
            } catch (e: Exception) {
                errs.add("- $u：${e.message ?: e.javaClass.simpleName}")
            } finally {
                tmp.delete()
            }
        }
        if (errs.size == 1) throw RepoException(errs[0].substringAfter("："))
        throw RepoException("所有地址都下载失败：\n" + errs.joinToString("\n"))
    }

    /** 取某个应用的 .hug（下载到缓存）并校验 sha256。返回已校验的文件。 */
    fun fetchPackage(app: RepoApp, progress: ((Long, Long) -> Unit)? = null): File {
        val idxUrls = candidateIndexUrls()
        if (idxUrls.isEmpty()) throw RepoException("还没有设置应用源")
        cacheDir.mkdirs()
        val dest = File(cacheDir, app.entry)
        if (dest.isFile && dest.length() == app.size && RepoParser.sha256(dest) == app.sha256) {
            return dest   // 缓存命中
        }
        val free = cacheDir.usableSpace
        val need = app.size + 1024 * 1024
        if (free in 1 until need) {
            throw RepoException("存储空间不足：需要约 ${formatSize(need)}，可用 ${formatSize(free)}")
        }
        val urls = idxUrls.map { resolveUrl(it, app.entry) }
        downloadFromCandidates(urls, dest, MAX_PACKAGE_BYTES, app.sha256, progress, app.entry)
        return dest
    }

    /** 取包 → 校验 → 安装（HugInstaller 事务）。 */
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
            if (code != 200) throw RepoException("下载失败：服务器返回 HTTP $code")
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
            throw RepoException("连接超时")
        } catch (e: IOException) {
            throw RepoException("网络错误：${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }
}
