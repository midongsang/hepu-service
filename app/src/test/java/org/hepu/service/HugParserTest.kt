package org.hepu.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** JVM 单测：用宿主 tools/hug 打包出的真实 HUG2 样本验证解析器。 */
class HugParserTest {
    private fun sample(): File {
        val url = javaClass.classLoader!!.getResource("sample.hug") ?: error("sample.hug missing")
        return File(url.toURI())
    }

    @Test
    fun parsesValidHug2Sample() {
        val p = HugParser.parsePackage(sample())
        assertEquals("com.hepu.sample", p.appId)
        assertEquals("赫普示例", p.name)
        assertEquals("1.0.0", p.version)
        assertEquals("bin/hello", p.entry)
        assertEquals("x86_64", p.arch)
        assertEquals("native64", p.runtime)
        assertEquals(64L, p.minMemoryMb)
        assertEquals(1, p.resourceCount)
        assertEquals("res/note.txt", p.resources[0].name)
        assertEquals(16, p.resources[0].data.size)
        assertTrue(p.elfBytes.size > 1000)
        assertFalse(p.hasSignature)
    }

    @Test
    fun rejectsNonHug2Bytes() {
        val f = File.createTempFile("bad", ".hug")
        try {
            f.writeBytes("HUG\u0000not-a-hug2".toByteArray(Charsets.ISO_8859_1))
            try {
                HugParser.parsePackage(f)
                fail("should reject HUG0/non-HUG2")
            } catch (e: HugException) {
                assertTrue(e.message!!.isNotEmpty())
            }
        } finally {
            f.delete()
        }
    }

    @Test
    fun rejectsCorruptedManifestCrc() {
        val bytes = sample().readBytes()
        bytes[70] = (bytes[70].toInt() xor 0x01).toByte() // 改 manifest 区一个字节
        try {
            HugParser.parseBytes(bytes, bytes.size.toLong())
            fail("should reject crc mismatch")
        } catch (e: HugException) {
            assertTrue(e.message!!.contains("CRC32"))
        }
    }

    @Test
    fun rejectsTruncatedPackage() {
        val bytes = sample().readBytes()
        val cut = bytes.copyOf(bytes.size / 2)
        try {
            HugParser.parseBytes(cut, cut.size.toLong())
            fail("should reject truncated package")
        } catch (e: HugException) {
            // 任何明确拒绝都算通过
        }
    }

    @Test
    fun pathSafety() {
        assertTrue(HugParser.isSafeRelPath("bin/hello"))
        assertTrue(HugParser.isSafeRelPath("res/a.txt"))
        assertFalse(HugParser.isSafeRelPath(""))
        assertFalse(HugParser.isSafeRelPath("/etc/passwd"))
        assertFalse(HugParser.isSafeRelPath("../x"))
        assertFalse(HugParser.isSafeRelPath("bin/../x"))
        assertFalse(HugParser.isSafeRelPath("bin/"))
        assertTrue(HugParser.isSafeAppId("com.hepu.sample"))
        assertFalse(HugParser.isSafeAppId("../bad"))
        assertFalse(HugParser.isSafeAppId("a"))
    }
}
