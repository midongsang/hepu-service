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
    private var server: TestHttpServer? = null
    private lateinit var savedDefaultUrls: List<String>

    @Before
    fun setUp() {
        SourceStore.clear(ctx)
        File(ctx.filesDir, "apps").deleteRecursively()
        File(ctx.filesDir, "repo-cache").deleteRecursively()
        savedDefaultUrls = AppStore.DEFAULT_REPO_URLS
        store = AppStore(ctx, requireHttps = false)
    }

    @After
    fun tearDown() {
        server?.close()
        AppStore.DEFAULT_REPO_URLS = savedDefaultUrls
    }

    private fun sampleHug(): File = File("src/test/resources/sample-crash-arm64.hug").let {
        if (it.isFile) it else File("app/src/test/resources/sample-crash-arm64.hug")
    }

    private fun repoJson(name: String, entry: String, sha: String, size: Long) =
        """{"schema":1,"name":"$name","apps":[{"app_id":"com.hepu.sample.crash","name":"赫普示例 · 崩溃日志","version":"1.0.0","entry":"$entry","sha256":"$sha","size":$size,"session":"none"}]}"""

    private fun serve(files: Map<String, ByteArray>, redirects: Map<String, String> = emptyMap()): String {
        val s = TestHttpServer(files, redirects)
        server = s
        return s.baseUrl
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
        val idx = store.fetchIndex().index
        assertEquals("跳转源", idx.name)
        val pkg = store.install(idx.apps[0])
        assertEquals("com.hepu.sample.crash", pkg.appId)
    }

    @Test
    fun defaultSourcePrefersDomesticMirrorsThenGithub() {
        val urls = AppStore.DEFAULT_REPO_URLS
        assertTrue(urls.size >= 3)
        assertTrue(urls[0].startsWith("https://gh-proxy.com/https://github.com/"))
        assertTrue(urls[1].startsWith("https://ghproxy.net/https://github.com/"))
        assertTrue(urls.last() == "https://github.com/midongsang/hepu-service/releases/latest/download/repo.json")
        assertTrue(urls.all { it.endsWith("/repo.json") })
    }

    @Test
    fun autoModeFallsBackToNextMirrorAndRemembersIt() {
        val hug = sampleHug().readBytes()
        val sha = RepoParser.sha256(sampleHug())
        val live = serve(mapOf(
            "repo.json" to repoJson("镜像源", "sample-crash-arm64.hug", sha, hug.size.toLong()).toByteArray(),
            "sample-crash-arm64.hug" to hug
        ))
        val dead = deadLocalUrl()
        AppStore.DEFAULT_REPO_URLS = listOf("$dead/repo.json", "$live/repo.json")
        SourceStore.set(ctx, "auto", "")
        val res = store.fetchIndex()
        assertEquals("镜像源", res.index.name)
        assertEquals("$live/repo.json", res.url)
        assertEquals("$live/repo.json", SourceStore.lastGood(ctx))
        // 候选顺序：上次成功的排最前
        assertEquals("$live/repo.json", store.candidateIndexUrls().first())
        // 包也从同一个镜像取
        val pkg = store.install(res.index.apps[0])
        assertEquals("com.hepu.sample.crash", pkg.appId)
    }

    @Test
    fun autoModeAggregatesErrorsWhenAllMirrorsFail() {
        val dead1 = deadLocalUrl(); val dead2 = deadLocalUrl()
        AppStore.DEFAULT_REPO_URLS = listOf(dead1, dead2)
        SourceStore.set(ctx, "auto", "")
        try {
            store.fetchIndex()
            fail("应当失败")
        } catch (e: RepoException) {
            assertTrue(e.message!!.contains("所有地址都连不上"))
            assertTrue(e.message!!.contains(dead1))
            assertTrue(e.message!!.contains(dead2))
        }
    }

    @Test
    fun autoModeSkipsStaleMirrorWithBadShaAndUsesNext() {
        val hug = sampleHug().readBytes()
        val sha = RepoParser.sha256(sampleHug())
        val badMirror = serve(mapOf(
            "repo.json" to repoJson("旧镜像", "sample-crash-arm64.hug", sha, hug.size.toLong()).toByteArray(),
            "sample-crash-arm64.hug" to hug.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
        ))
        val goodMirror = TestHttpServer(mapOf("sample-crash-arm64.hug" to hug))
        try {
            AppStore.DEFAULT_REPO_URLS = listOf("${badMirror}/repo.json", "${goodMirror.baseUrl}/repo.json")
            SourceStore.set(ctx, "auto", "")
            val res = store.fetchIndex()
            assertEquals("${badMirror}/repo.json", res.url)  // 索引一样，先命中第一个
            // 第一个镜像的包是坏的 → 自动换下一个镜像取到好包
            val f = store.fetchPackage(res.index.apps[0])
            assertEquals(sha, RepoParser.sha256(f))
        } finally {
            goodMirror.close()
        }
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
        val idx = store.fetchIndex().index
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
            store.install(store.fetchIndex().index.apps[0])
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
