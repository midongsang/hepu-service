package org.hepu.service

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayInputStream
import java.io.File
import java.io.Closeable
import java.net.InetAddress
import java.net.Socket
import java.net.ServerSocket

/** M4-lite 应用源：本地导入、HTTPS 静态源下载、SHA-256 校验、失败提示（Robolectric + 本机 HTTP 服务）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class AppStoreTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private lateinit var store: AppStore
    private var server: MiniServer? = null

    @Before
    fun setUp() {
        SourceStore.clear(ctx)
        File(ctx.filesDir, "apps").deleteRecursively()
        File(ctx.filesDir, "repo-cache").deleteRecursively()
        store = AppStore(ctx, requireHttps = false)
    }

    @After
    fun tearDown() {
        server?.close()
    }

    private fun sampleHug(): File = File("src/test/resources/sample-crash-arm64.hug").let {
        if (it.isFile) it else File("app/src/test/resources/sample-crash-arm64.hug")
    }

    private fun repoJson(name: String, entry: String, sha: String, size: Long) =
        """{"schema":1,"name":"$name","apps":[{"app_id":"com.hepu.sample.crash","name":"赫普示例 · 崩溃日志","version":"1.0.0","entry":"$entry","sha256":"$sha","size":$size,"session":"none"}]}"""

    /** 极简本机 HTTP/1.1 服务（测试用；android.jar 里没有 com.sun.net.httpserver）。支持 302 跳转。 */
    private class MiniServer(private val files: Map<String, ByteArray>, private val redirects: Map<String, String> = emptyMap()) : Closeable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        @Volatile private var running = true
        private val thread = Thread {
            while (running) {
                try {
                    socket.accept().use { c ->
                        val reader = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        val line = reader.readLine() ?: return@use
                        val path = line.split(" ").getOrElse(1) { "/" }.substringBefore('?').removePrefix("/")
                        while (true) { val h = reader.readLine() ?: break; if (h.isEmpty()) break }
                        val loc = redirects[path]
                        val data = if (loc == null) files[path] else null
                        val out = c.getOutputStream()
                        if (loc != null) {
                            out.write("HTTP/1.1 302 Found\r\nLocation: $loc\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        } else if (data == null) {
                            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        } else {
                            out.write(("HTTP/1.1 200 OK\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n").toByteArray())
                            out.write(data)
                        }
                        out.flush()
                    }
                } catch (_: Exception) {
                }
            }
        }.apply { isDaemon = true; start() }

        override fun close() {
            running = false
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun serve(files: Map<String, ByteArray>, redirects: Map<String, String> = emptyMap()): String {
        val s = MiniServer(files, redirects)
        server = s
        return "http://127.0.0.1:${s.port}"
    }

    @Test
    fun follows302RedirectsLikeGithubReleases() {
        // GitHub Releases 资产地址会 302 到另一台主机；这里用同机 302 验证「索引和包都能跟跳转」
        val hug = sampleHug().readBytes()
        val sha = RepoParser.sha256(sampleHug())
        val json = repoJson("跳转源", "sample-crash-arm64.hug", sha, hug.size.toLong()).toByteArray()
        val base = serve(
            mapOf("assets/repo.json" to json, "assets/sample-crash-arm64.hug" to hug),
            mapOf("latest/download/repo.json" to "/assets/repo.json", "latest/download/sample-crash-arm64.hug" to "/assets/sample-crash-arm64.hug")
        )
        SourceStore.set(ctx, "http", "$base/latest/download/repo.json")
        val idx = store.fetchIndex()
        assertEquals("跳转源", idx.name)
        val pkg = store.install(idx.apps[0])
        assertEquals("com.hepu.sample.crash", pkg.appId)
    }

    @Test
    fun defaultSourceIsHttpsGithubRelease() {
        assertTrue(AppStore.DEFAULT_REPO_URL.startsWith("https://github.com/"))
        assertTrue(AppStore.DEFAULT_REPO_URL.endsWith("/releases/latest/download/repo.json"))
    }

    @Test
    fun httpsSourceFlowWorksAndCaches() {
        val hug = sampleHug().readBytes()
        val sha = RepoParser.sha256(sampleHug())
        val base = serve(mapOf(
            "repo.json" to repoJson("网络测试源", "sample-crash-arm64.hug", sha, hug.size.toLong()).toByteArray(),
            "sample-crash-arm64.hug" to hug
        ))
        SourceStore.set(ctx, "http", "$base/repo.json")
        val idx = store.fetchIndex()
        assertEquals("网络测试源", idx.name)
        val pkg = store.install(idx.apps[0])
        assertEquals("com.hepu.sample.crash", pkg.appId)
        // 缓存命中：第二次到 fetchPackage 不再需要网络（缓存文件与 sha 一致直接返回）
        server?.close(); server = null
        val cached = store.fetchPackage(idx.apps[0])
        assertEquals(sha, RepoParser.sha256(cached))
        assertEquals("http", SourceStore.kind(ctx))
    }

    @Test
    fun http404GivesChineseError() {
        val base = serve(mapOf("repo.json" to ByteArray(0)))
        SourceStore.set(ctx, "http", "$base/404.hug")
        try {
            store.fetchIndex()
            fail("应当失败")
        } catch (e: RepoException) {
            assertTrue(e.message!!.contains("HTTP 404"))
        }
    }

    @Test
    fun httpCorruptedPackageIsRejected() {
        val hug = sampleHug().readBytes()
        val bad = hug.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0xFF).toByte() }
        val base = serve(mapOf(
            "repo.json" to repoJson("托管坏包", "sample-crash-arm64.hug", RepoParser.sha256(sampleHug()), hug.size.toLong()).toByteArray(),
            "sample-crash-arm64.hug" to bad
        ))
        SourceStore.set(ctx, "http", "$base/repo.json")
        try {
            store.install(store.fetchIndex().apps[0])
            fail("应当拒绝")
        } catch (e: RepoException) {
            assertTrue(e.message!!.contains("校验失败（SHA-256 不一致）"))
        }
        assertTrue(HugInstaller(ctx).listInstalled().isEmpty())
        assertFalse(File(store.cacheDir, "sample-crash-arm64.hug").exists())
    }

    @Test
    fun connectionRefusedGivesChineseError() {
        val port = ServerSocket(0).use { it.localPort }
        SourceStore.set(ctx, "http", "http://127.0.0.1:$port/repo.json")
        try {
            store.fetchIndex()
            fail("应当失败")
        } catch (e: RepoException) {
            assertTrue("实际：${e.message}", e.message!!.startsWith("网络错误") || e.message!!.startsWith("网络不可用"))
        }
    }

    @Test
    fun httpsEnforcedForRemoteSources() {
        SourceStore.set(ctx, "http", "http://example.com/repo.json")
        try {
            AppStore(ctx).fetchIndex()
            fail("应当拒绝")
        } catch (e: RepoException) {
            assertTrue(e.message!!.contains("必须是 https://"))
        }
    }

    @Test
    fun resolveUrlHandlesQueryAndNesting() {
        assertEquals("https://h/a/b/x.hug", AppStore.resolveUrl("https://h/a/b/repo.json?v=2", "x.hug"))
        assertEquals("https://h/x.hug", AppStore.resolveUrl("https://h/repo.json", "x.hug"))
    }

    @Test
    fun formatSizeIsHumanReadable() {
        assertEquals("7 KB", AppStore.formatSize(6960))
        assertEquals("1.0 MB", AppStore.formatSize(1048576))
    }
}
