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

    private fun sampleArm64(): File {
        val url = javaClass.classLoader!!.getResource("sample-arm64.hug") ?: error("sample-arm64.hug missing")
        return File(url.toURI())
    }

    @Test
    fun parsesArm64Sample() {
        val p = HugParser.parsePackage(sampleArm64())
        assertEquals("com.hepu.sample.arm64", p.appId)
        assertEquals("赫普示例（arm64）", p.name)
        assertEquals("bin/hello", p.entry)
        assertEquals("arm64", p.arch)
        assertTrue(p.elfBytes.size > 1000)
        // e_machine（偏移 18，小端）= 183 (EM_AARCH64)
        assertEquals(183, (p.elfBytes[18].toInt() and 0xff) or ((p.elfBytes[19].toInt() and 0xff) shl 8))
    }

    @Test
    fun rejectsUnknownElfMachine() {
        val bytes = sampleArm64().readBytes()
        // ELF 段偏移在头部 [16..20)；把 e_machine 改成 40（ARM 32 位），解析器应明确拒绝
        val elfOff = (bytes[16].toInt() and 0xff) or ((bytes[17].toInt() and 0xff) shl 8) or
            ((bytes[18].toInt() and 0xff) shl 16) or ((bytes[19].toInt() and 0xff) shl 24)
        bytes[elfOff + 18] = 40
        bytes[elfOff + 19] = 0
        try {
            HugParser.parseBytes(bytes, bytes.size.toLong())
            fail("should reject non x86_64/arm64 ELF")
        } catch (e: HugException) {
            assertTrue(e.message!!.contains("架构"))
        }
    }

    @Test
    fun rejectsArchMismatchBetweenManifestAndElf() {
        val bytes = sampleArm64().readBytes()
        val manifestOff = (bytes[8].toInt() and 0xff) or ((bytes[9].toInt() and 0xff) shl 8) or
            ((bytes[10].toInt() and 0xff) shl 16) or ((bytes[11].toInt() and 0xff) shl 24)
        val manifestSize = (bytes[12].toInt() and 0xff) or ((bytes[13].toInt() and 0xff) shl 8) or
            ((bytes[14].toInt() and 0xff) shl 16) or ((bytes[15].toInt() and 0xff) shl 24)
        val mf = String(bytes, manifestOff, manifestSize, Charsets.UTF_8)
        val patched = mf.replace("\"arm64\"", "\"arm32\"")
        assertTrue(patched != mf)
        val pb = patched.toByteArray(Charsets.UTF_8)
        System.arraycopy(pb, 0, bytes, manifestOff, pb.size)
        // 重新计算 manifest CRC32 写回头部偏移 56
        val crc = java.util.zip.CRC32()
        crc.update(bytes, manifestOff, manifestSize)
        for (i in 0 until 4) bytes[56 + i] = ((crc.value shr (8 * i)) and 0xff).toByte()
        try {
            HugParser.parseBytes(bytes, bytes.size.toLong())
            fail("should reject arch mismatch")
        } catch (e: HugException) {
            assertTrue(e.message!!.contains("target_arch=arm32") && e.message!!.contains("arm64"))
        }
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

    @Test
    fun parsesGfxDisplaySample() {
        val url = javaClass.classLoader!!.getResource("sample-gfx-arm64.hug") ?: error("sample-gfx-arm64.hug missing")
        val p = HugParser.parsePackage(File(url.toURI()))
        assertEquals("com.hepu.sample.gfx", p.appId)
        assertEquals("1.0.0", p.version)
        assertEquals("bin/hello_gfx", p.entry)
        assertEquals("arm64", p.arch)
        assertEquals("native64", p.runtime)
        assertEquals("display", p.session)
        assertTrue("ELF 应 > 10KB", p.elfBytes.size > 10_000)
    }

    // M3-A2：hepu-os `hbuild pack --target android-arm64` 交叉构建出的包（tools/hbuild/tests/android-hello）
    @Test
    fun parsesHbuildAndroidTargetSample() {
        val url = javaClass.classLoader!!.getResource("sample-hbuild-android.hug") ?: error("sample-hbuild-android.hug missing")
        val p = HugParser.parsePackage(File(url.toURI()))
        assertEquals("com.hepu.helloandroid", p.appId)
        assertEquals("0.1.0", p.version)
        assertEquals("bin/helloandroid", p.entry)
        assertEquals("arm64", p.arch)
        assertEquals("native64", p.runtime)
        assertEquals("none", p.session)
        assertTrue(p.elfBytes.size > 10_000)
    }
}
