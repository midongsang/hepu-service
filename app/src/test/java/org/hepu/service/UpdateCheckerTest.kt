package org.hepu.service

import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** 0.6.0：赫普服务自身更新（同目录 update.json → 下载 APK → SHA-256 校验 → 交给系统安装器）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class UpdateCheckerTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private lateinit var store: AppStore
    private var server: TestHttpServer? = null
    private lateinit var savedDefaultUrls: List<String>

    @Before
    fun setUp() {
        SourceStore.clear(ctx)
        File(ctx.filesDir, "updates").deleteRecursively()
        File(ctx.filesDir, "repo-cache").deleteRecursively()
        store = AppStore(ctx, requireHttps = false)
        savedDefaultUrls = AppStore.DEFAULT_REPO_URLS
    }

    @After
    fun tearDown() {
        server?.close()
        AppStore.DEFAULT_REPO_URLS = savedDefaultUrls
    }

    private val apkBytes = ByteArray(4096) { (it % 251).toByte() }
    private val apkSha: String get() = java.security.MessageDigest.getInstance("SHA-256").digest(apkBytes).joinToString("") { "%02x".format(it) }
    private fun updateJson(vc: Int = 15, vn: String = "0.6.0", sha: String = apkSha, size: Long = apkBytes.size.toLong(), notes: String = "修复若干问题") =
        """{"version_code":$vc,"version_name":"$vn","apk":"hepu-service-$vn.apk","sha256":"$sha","size":$size,"notes":"$notes"}"""

    @Test
    fun parsesValidUpdateJson() {
        val info = UpdateChecker.parse(updateJson())
        assertEquals(15, info.versionCode)
        assertEquals("0.6.0", info.versionName)
        assertEquals("hepu-service-0.6.0.apk", info.apk)
        assertEquals(apkSha, info.sha256)
        assertEquals(apkBytes.size.toLong(), info.size)
        assertEquals("修复若干问题", info.notes)
    }

    @Test
    fun rejectsBadUpdateJson() {
        expect("不是有效的 JSON", "x")
        expect("version_code", """{"version_name":"1"}""")
        expect("apk 字段", """{"version_code":15,"apk":"../x.apk","sha256":"${"a".repeat(64)}","size":1}""")
        expect("apk 字段", """{"version_code":15,"apk":"x.zip","sha256":"${"a".repeat(64)}","size":1}""")
        expect("sha256", """{"version_code":15,"apk":"x.apk","sha256":"abc","size":1}""")
        expect("size 非法", """{"version_code":15,"apk":"x.apk","sha256":"${"a".repeat(64)}","size":0}""")
    }

    @Test
    fun isNewerComparesVersionCode() {
        val info = UpdateChecker.parse(updateJson(vc = 16))
        assertTrue(UpdateChecker.isNewer(info, 15))
        assertFalse(UpdateChecker.isNewer(info, 16))
        assertFalse(UpdateChecker.isNewer(info, 17))
    }

    @Test
    fun fetchAndDownloadVerifyOverMirrorsWithFallback() {
        val dead = deadLocalUrl("repo.json")
        val s = TestHttpServer(mapOf(
            "repo.json" to """{"schema":1,"name":"x","apps":[]}""".toByteArray(),
            "update.json" to updateJson().toByteArray(),
            "hepu-service-0.6.0.apk" to apkBytes
        ))
        server = s
        // 第一个地址不通（国内镜像挂了）→ 自动回退到第二个
        AppStore.DEFAULT_REPO_URLS = listOf(dead, "${s.baseUrl}/repo.json")
        SourceStore.set(ctx, "auto", "")
        val info = UpdateChecker.fetch(store)
        assertEquals(15, info.versionCode)
        val apk = UpdateChecker.downloadApk(store, info)
        assertEquals(apkBytes.size.toLong(), apk.length())
        assertEquals(apkSha, RepoParser.sha256(apk))
        assertEquals("hepu-service-0.6.0.apk", apk.name)
        // 缓存命中：停服后仍可复用
        s.close(); server = null
        val again = UpdateChecker.downloadApk(store, info)
        assertEquals(apkSha, RepoParser.sha256(again))
    }

    @Test
    fun downloadRejectsTamperedApk() {
        val bad = apkBytes.copyOf().also { it[10] = (it[10].toInt() xor 0xFF).toByte() }
        val s = TestHttpServer(mapOf("hepu-service-0.6.0.apk" to bad))
        server = s
        SourceStore.set(ctx, "http", "${s.baseUrl}/repo.json")
        val info = UpdateChecker.parse(updateJson())
        try {
            UpdateChecker.downloadApk(store, info)
            fail("应当拒绝被篡改的 APK")
        } catch (e: RepoException) {
            assertTrue(e.message!!.contains("SHA-256 不一致"))
        }
        assertFalse(File(ctx.filesDir, "updates/hepu-service-0.6.0.apk").exists())
    }

    @Test
    fun fetchWithoutSourceIsClear() {
        try {
            UpdateChecker.fetch(store)
            fail("应当失败")
        } catch (e: RepoException) {
            assertTrue(e.message!!.contains("还没有设置应用源"))
        }
    }

    @Test
    fun installIntentPointsToOwnProvider() {
        val apk = File(ctx.filesDir, "updates/hepu-service-0.6.0.apk").apply { parentFile!!.mkdirs(); writeBytes(apkBytes) }
        val i = UpdateChecker.installIntent(apk)
        assertEquals(Intent.ACTION_VIEW, i.action)
        assertEquals("application/vnd.android.package-archive", i.type)
        assertEquals("content://${ApkProvider.AUTHORITY}/hepu-service-0.6.0.apk", i.data.toString())
        assertTrue(i.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertTrue(i.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    fun providerServesOnlyApksInUpdatesDir() {
        val apk = File(ctx.filesDir, "updates/hepu-service-0.6.0.apk").apply { parentFile!!.mkdirs(); writeBytes(apkBytes) }
        val info = android.content.pm.ProviderInfo().apply { authority = ApkProvider.AUTHORITY }
        val p = org.robolectric.Robolectric.buildContentProvider(ApkProvider::class.java).create(info).get()
        assertEquals("application/vnd.android.package-archive", p.getType(ApkProvider.uriFor(apk)))
        p.openFile(ApkProvider.uriFor(apk), "r").use { fd ->
            java.io.FileInputStream(fd.fileDescriptor).use { ins ->
                val buf = ByteArray(apkBytes.size)
                var off = 0
                while (off < buf.size) { val n = ins.read(buf, off, buf.size - off); if (n < 0) break; off += n }
                assertEquals(apkSha, java.security.MessageDigest.getInstance("SHA-256").digest(buf.copyOf(off)).joinToString("") { "%02x".format(it) })
            }
        }
        // 目录穿越 / 非 apk 拒绝
        for (bad in listOf("content://${ApkProvider.AUTHORITY}/..%2F..%2Ffiles%2Fsecret.apk", "content://${ApkProvider.AUTHORITY}/x.txt", "content://${ApkProvider.AUTHORITY}/missing.apk")) {
            try {
                p.openFile(android.net.Uri.parse(bad), "r"); fail("应拒绝 $bad")
            } catch (e: java.io.FileNotFoundException) {
            }
        }
    }

    private fun expect(part: String, text: String) {
        try {
            UpdateChecker.parse(text); fail("应当拒绝：$text")
        } catch (e: RepoException) {
            assertTrue("提示应包含「$part」，实际：${e.message}", e.message!!.contains(part))
        }
    }
}
