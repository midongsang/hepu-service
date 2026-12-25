package org.hepu.service

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** 应用源里的一个应用条目（repo.json → apps[]）。 */
class RepoApp(
    val appId: String,
    val name: String,
    val version: String,
    val entry: String,        // 仓库内 .hug 文件名（相对仓库根，不允许子目录/..）
    val sha256: String,       // 64 位小写十六进制
    val size: Long,
    val arch: String,
    val session: String,
    val description: String
)

class RepoIndex(val schema: Int, val name: String, val apps: List<RepoApp>)

class RepoException(message: String) : Exception(message)

/**
 * M4-lite「静态应用源」：不需要服务器。一个仓库 = 一个 repo.json + 若干 .hug 文件：
 *   - 本地仓库：用户在应用内多选 repo.json 和 .hug（导入到 files/repo-local/）；
 *   - HTTPS 静态源：repo.json 放在任意静态 HTTPS 地址（GitHub Releases / Pages、Gitee 静态页等），
 *     包按 repo.json 里的 entry 相对 URL 下载，下载后必须通过 sha256 校验才安装。
 * schema 1 示例：
 * { "schema": 1, "name": "赫普示例源",
 *   "apps": [ { "app_id":"com.hepu.sample.gfx", "name":"赫普示例 · 共享画布", "version":"1.0.0",
 *               "entry":"sample-gfx-arm64.hug", "sha256":"<64 hex>", "size":50224,
 *               "arch":"arm64", "session":"display", "description":"…" } ] }
 */
object RepoParser {
    val SAFE_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
    val SAFE_FILE = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
    val SHA256 = Regex("^[0-9a-f]{64}$")

    fun parse(text: String): RepoIndex {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw RepoException("repo.json 不是有效的 JSON 对象")
        }
        val schema = root.optInt("schema", 1)
        if (schema != 1) throw RepoException("不支持的仓库版本 schema=$schema（当前支持 1）")
        val arr = root.optJSONArray("apps") ?: throw RepoException("repo.json 缺少 apps 列表")
        val out = ArrayList<RepoApp>()
        val seenIds = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: throw RepoException("apps[$i] 不是对象")
            val id = o.optString("app_id", "")
            if (!SAFE_ID.matches(id)) throw RepoException("apps[$i] 的 app_id 缺失或非法：「$id」")
            if (!seenIds.add(id)) throw RepoException("apps[$i] 的 app_id 重复：$id")
            val entry = o.optString("entry", "")
            if (!SAFE_FILE.matches(entry)) throw RepoException("apps[$i]（$id）的 entry 非法：必须是仓库内的 .hug 文件名")
            if (!entry.endsWith(".hug")) throw RepoException("apps[$i]（$id）的 entry 不是 .hug 文件：$entry")
            val sha = o.optString("sha256", "").lowercase()
            if (!SHA256.matches(sha)) throw RepoException("apps[$i]（$id）缺少或非法的 sha256（需要 64 位十六进制）")
            val size = o.optLong("size", -1L)
            if (size <= 0) throw RepoException("apps[$i]（$id）的 size 非法：$size")
            out.add(
                RepoApp(
                    appId = id,
                    name = o.optString("name", id).ifEmpty { id },
                    version = o.optString("version", "0.0.0").ifEmpty { "0.0.0" },
                    entry = entry,
                    sha256 = sha,
                    size = size,
                    arch = o.optString("arch", "arm64").ifEmpty { "arm64" },
                    session = o.optString("session", "none").ifEmpty { "none" },
                    description = o.optString("description", "")
                )
            )
        }
        return RepoIndex(schema, root.optString("name", "未命名应用源").ifEmpty { "未命名应用源" }, out)
    }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
