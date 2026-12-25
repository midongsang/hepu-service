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
        File(ctx.filesDir, "repo-local").deleteRecursively()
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

    @Test
    fun localRepoImportVerifyAndInstall() {
        val hug = sampleHug().readBytes()
        val sha = RepoParser.sha256(sampleHug())
        val json = repoJson("本地测试源", "sample-crash-arm64.hug", sha, hug.size.toLong())
        val idx = store.importLocal(listOf("repo.json" to ByteArrayInputStream(json.toByteArray()), "sample-crash-arm64.hug" to ByteArrayInputStream(hug)))
        assertEquals("本地测试源", idx.name)
        assertEquals(1, idx.apps.size)
        assertEquals("local", SourceStore.kind(ctx))

        val again = store.fetchIndex()
        assertEquals(1, again.apps.size)
        val pkg = store.install(again.apps[0])
        assertEquals("com.hepu.sample.crash", pkg.appId)
        val installed = HugInstaller(ctx).listInstalled()
        assertEquals(1, installed.size)
        assertTrue(File(installed[0].dir, installed[0].entry).isFile)
    }

    @Test
    fun localImportWithoutRepoJsonIsRejected() {
        try {
            store.importLocal(listOf("sample-crash-arm64.hug" to ByteArrayInputStream(ByteArray(10))))
            fail("应当拒绝")
        } catch (e: RepoException) {
            assertTrue(e.message!!.contains("没有 repo.json"))
        }
    }

    @Test
    fun localPackageShaMismatchIsRejected() {
        val hug = sampleHug().readBytes()
        val json = repoJson("坏源", "sample-crash-arm64.hug", "0".repeat(64), hug.size.toLong())
        store.importLocal(listOf("repo.json" to ByteArrayInputStream(json.toByteArray()), "sample-crash-arm64.hug" to ByteArrayInputStream(hug)))
        try {
            store.fetchPackage(store.fetchIndex().apps[0])
            fail("应当拒绝")
        } catch (e: RepoException) {
            assertTrue(e.message!!.contains("SHA-256 不一致"))
        }
        assertFalse(File(store.localDir, "sample-crash-arm64.hug").exists()) // 坏包被删掉
    }

    @Test
    fun localMissingPackageFileIsClear() {
        val json = repoJson("缺文件", "missing.hug", "a".repeat(64), 10)
        store.importLocal(listOf("repo.json" to ByteArrayInputStream(json.toByteArray())))
        try {
            store.fetchPackage(store.fetchIndex().apps[0])
            fail("应当拒绝")
        } catch (e: RepoException) {
            assertTrue(e.message!!.contains("本地仓库缺少文件：missing.hug"))
        }
    }

    /** 极简本机 HTTP/1.1 服务（测试用；android.jar 里没有 com.sun.net.httpserver）。 */
    private class MiniServer(private val files: Map<String, ByteArray>) : Closeable {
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
                        val data = files[path]
                        val out = c.getOutputStream()
                        if (data == null) {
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

    private fun serve(files: Map<String, ByteArray>): String {
        val s = MiniServer(files)
        server = s
        return "http://127.0.0.1:${s.port}"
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
