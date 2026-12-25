package org.hepu.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** M4-lite 静态应用源：repo.json 解析与校验单测。 */
class RepoParserTest {
    private val sha = "a".repeat(64)
    private fun repo(apps: String) = """{"schema":1,"name":"测试源","apps":[$apps]}"""
    private fun app(extra: String = "") = """{"app_id":"com.example.a","name":"示例","version":"1.0.0","entry":"a.hug","sha256":"$sha","size":1234$extra}"""

    @Test
    fun parsesValidRepo() {
        val idx = RepoParser.parse(repo(app(""","description":"说明","session":"display","arch":"arm64" """)))
        assertEquals("测试源", idx.name)
        assertEquals(1, idx.apps.size)
        val a = idx.apps[0]
        assertEquals("com.example.a", a.appId)
        assertEquals("a.hug", a.entry)
        assertEquals(1234L, a.size)
        assertEquals("display", a.session)
        assertEquals(sha, a.sha256)
    }

    @Test
    fun defaultsOptionalFields() {
        val a = RepoParser.parse(repo(app())).apps[0]
        assertEquals("none", a.session)
        assertEquals("arm64", a.arch)
        assertEquals("", a.description)
    }

    @Test
    fun rejectsBadJsonAndSchema() {
        expect("不是有效的 JSON", "not json")
        expect("不支持的仓库版本", """{"schema":2,"apps":[]}""")
        expect("缺少 apps 列表", """{"schema":1,"name":"x"}""")
        expect("不是对象", """{"schema":1,"apps":["x"]}""")
    }

    @Test
    fun rejectsBadAppFields() {
        expect("app_id 缺失或非法", repo("""{"app_id":"../x","entry":"a.hug","sha256":"$sha","size":1}"""))
        expect("app_id 重复", repo(app() + "," + app()))
        expect("entry 非法", repo("""{"app_id":"com.example.a","entry":"../a.hug","sha256":"$sha","size":1}"""))
        expect("entry 非法", repo("""{"app_id":"com.example.a","entry":"sub/a.hug","sha256":"$sha","size":1}"""))
        expect("不是 .hug", repo("""{"app_id":"com.example.a","entry":"a.apk","sha256":"$sha","size":1}"""))
        expect("sha256", repo("""{"app_id":"com.example.a","entry":"a.hug","sha256":"abc","size":1}"""))
        expect("size 非法", repo("""{"app_id":"com.example.a","entry":"a.hug","sha256":"$sha","size":0}"""))
    }

    @Test
    fun sha256MatchesKnownVector() {
        val f = File.createTempFile("sha", ".bin")
        try {
            f.writeBytes("abc".toByteArray())
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", RepoParser.sha256(f))
        } finally {
            f.delete()
        }
    }

    private fun expect(part: String, text: String) {
        try {
            RepoParser.parse(text)
            fail("应当拒绝：$text")
        } catch (e: RepoException) {
            assertTrue("提示应包含「$part」，实际：${e.message}", e.message!!.contains(part))
        }
    }
}
