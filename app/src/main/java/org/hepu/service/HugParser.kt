package org.hepu.service

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

class HugException(message: String) : Exception(message)

/** 解析后的 HUG2 包内容（字段与 tools/hug/hug.c 的 verify_hug2 / cmd_install 对齐）。 */
class HugRes(val name: String, val data: ByteArray)

class HugPackage(
    val appId: String,
    val name: String,
    val version: String,
    val entry: String,
    val category: String,
    val runtime: String,
    val session: String,
    val icon: String,
    val abi: String,
    val arch: String,
    val minMemoryMb: Long,
    val minAndroid: Int,
    val resourceCount: Int,
    val hasSignature: Boolean,
    val packageSize: Long,
    val manifestBytes: ByteArray,
    val elfBytes: ByteArray,
    val resources: List<HugRes>
)

object HugParser {
    private const val H2_HEADER_SIZE = 64
    private const val HUG_MAX_FILE = 64L * 1024 * 1024
    private val APP_ID_RE = Regex("^[a-z0-9][a-z0-9._-]{1,63}$")

    private fun rd16(d: ByteArray, o: Int): Int = (d[o].toInt() and 0xff) or ((d[o + 1].toInt() and 0xff) shl 8)
    private fun rd32(d: ByteArray, o: Int): Long =
        (d[o].toLong() and 0xff) or ((d[o + 1].toLong() and 0xff) shl 8) or
            ((d[o + 2].toLong() and 0xff) shl 16) or ((d[o + 3].toLong() and 0xff) shl 24)

    fun isSafeAppId(s: String): Boolean = APP_ID_RE.matches(s) && s != ".." && !s.contains("..")

    fun isSafeRelPath(p: String): Boolean {
        if (p.isEmpty() || p.length > 255) return false
        if (p.startsWith("/") || p.endsWith("/")) return false
        for (seg in p.split('/')) {
            if (seg.isEmpty() || seg == "." || seg == "..") return false
        }
        return true
    }

    fun parsePackage(file: File): HugPackage {
        val size = file.length()
        if (size < H2_HEADER_SIZE) throw HugException("文件太小，不是 HUG 包")
        if (size > HUG_MAX_FILE) throw HugException("HUG2 单包上限 64MB，当前包 ${size / 1024 / 1024}MB")
        val d = file.readBytes()
        return parseBytes(d, size)
    }

    fun parseBytes(d: ByteArray, sz: Long): HugPackage {
        if (sz < H2_HEADER_SIZE) throw HugException("文件太小，不是 HUG 包")
        if (d[0] != 'H'.code.toByte() || d[1] != 'U'.code.toByte() || d[2] != 'G'.code.toByte() || d[3] != '2'.code.toByte()) {
            throw HugException("不是 HUG2 包（当前版本只支持 HUG2）")
        }
        val ver = rd16(d, 4)
        val manifestOff = rd32(d, 8)
        val manifestSize = rd32(d, 12)
        val elfOff = rd32(d, 16)
        val elfSize = rd32(d, 20)
        val resOff = rd32(d, 24)
        val resSize = rd32(d, 28)
        val sigOff = rd32(d, 32)
        val sigSize = rd32(d, 36)
        val headerSize = rd32(d, 40)
        val abiVersion = rd32(d, 44)
        val flags2 = rd32(d, 48)
        val resRawSize = rd32(d, 52)
        val manifestCrc = rd32(d, 56)
        val reserved = rd32(d, 60)

        if (ver != 2 || headerSize != H2_HEADER_SIZE.toLong()) throw HugException("HUG2 头部版本/大小不合法")
        if (abiVersion != 1L) throw HugException("不支持的 abi_version=$abiVersion")
        if (reserved != 0L || (flags2 and 1L.inv()) != 0L) throw HugException("HUG2 保留字段非零")
        if (manifestOff < H2_HEADER_SIZE || (manifestOff and 7L) != 0L || manifestSize == 0L ||
            manifestOff > sz || manifestSize > sz - manifestOff) throw HugException("manifest 段越界")

        var end = manifestOff + manifestSize
        if (elfSize > 0) {
            if (elfOff == 0L || (elfOff and 7L) != 0L || elfOff < end || elfOff > sz || elfSize > sz - elfOff)
                throw HugException("ELF 段越界")
            end = elfOff + elfSize
        }
        if (resSize > 0) {
            if (resOff == 0L || (resOff and 7L) != 0L || resOff < end || resOff > sz || resSize > sz - resOff)
                throw HugException("资源段越界")
            end = resOff + resSize
        }
        if (sigSize > 0) {
            if (sigSize != 64L || sigOff == 0L || (sigOff and 7L) != 0L || sigOff < end || sigOff > sz || sigSize > sz - sigOff)
                throw HugException("签名字段不合法")
        }

        val mf = d.copyOfRange(manifestOff.toInt(), (manifestOff + manifestSize).toInt())
        val crc = CRC32()
        crc.update(mf)
        if (crc.value != manifestCrc) throw HugException("manifest CRC32 不匹配")
        val mfText = String(mf, Charsets.UTF_8).trim()
        if (!mfText.startsWith("{")) throw HugException("manifest 不是 JSON 对象")
        val mj = try { JSONObject(mfText) } catch (e: Exception) { throw HugException("manifest JSON 解析失败") }

        val appId = mj.optString("app_id", "")
        if (!isSafeAppId(appId)) throw HugException("manifest 缺少或非法 app_id")
        val abi = mj.optString("abi", "")
        if (abi != "hepu-elf64" && abi != "web") throw HugException("manifest abi 不受支持：$abi")

        var entry = ""
        var elfBytes = ByteArray(0)
        var elfArch = ""
        if (elfSize > 0) {
            val e = d.copyOfRange(elfOff.toInt(), (elfOff + elfSize).toInt())
            if (e.size < 64 || e[0] != 0x7f.toByte() || e[1] != 'E'.code.toByte() ||
                e[2] != 'L'.code.toByte() || e[3] != 'F'.code.toByte() || e[4] != 2.toByte()) {
                throw HugException("ELF 段不是 64 位 ELF")
            }
            // e_machine（偏移 18，小端 u16）：x86_64 = 62，aarch64 = 183（M3 运行层：手机是 arm64）
            elfArch = when (rd16(e, 18)) {
                62 -> "x86_64"
                183 -> "arm64"
                else -> throw HugException("不支持的 ELF 架构（e_machine=${rd16(e, 18)}），当前支持 x86_64 / arm64")
            }
            entry = mj.optString("entry", "")
            if (!isSafeRelPath(entry)) throw HugException("manifest 缺少或非法 entry")
            elfBytes = e
        }

        val resources = ArrayList<HugRes>()
        if (resSize > 0) {
            val raw: ByteArray = if ((flags2 and 1L) != 0L) {
                if (resRawSize == 0L || resRawSize > HUG_MAX_FILE) throw HugException("资源解压大小不合法")
                inflate(d, resOff.toInt(), resSize.toInt(), resRawSize.toInt())
            } else {
                if (resRawSize != resSize) throw HugException("resources_raw_size 不一致")
                d.copyOfRange(resOff.toInt(), (resOff + resSize).toInt())
            }
            var pos = 0
            val seen = HashSet<String>()
            while (pos < raw.size) {
                if (raw.size - pos < 2) throw HugException("资源记录损坏")
                val nl = rd16(raw, pos); pos += 2
                if (nl == 0 || nl >= 256 || raw.size - pos < nl + 4) throw HugException("资源记录损坏")
                val name = String(raw, pos, nl, Charsets.UTF_8); pos += nl
                if (!isSafeRelPath(name)) throw HugException("资源路径非法：$name")
                if (!seen.add(name)) throw HugException("资源重名：$name")
                val dl = rd32(raw, pos).toInt(); pos += 4
                if (dl < 0 || raw.size - pos < dl) throw HugException("资源记录损坏")
                resources.add(HugRes(name, raw.copyOfRange(pos, pos + dl)))
                pos += dl
            }
        }

        val name = mj.optString("name_zh", "").ifEmpty {
            mj.optString("name", "").ifEmpty {
                mj.optString("app_name", "").ifEmpty { appId }
            }
        }.replace('\t', ' ').replace('\n', ' ')
        val version = mj.optString("version", "0.0.0")
        val category = mj.optString("category", "app")
        val runtime = mj.optString("runtime", "native64")
        val session = mj.optString("session", "none")
        var icon = mj.optString("icon", "")
        if (icon.isEmpty()) {
            val icons = mj.optJSONObject("icons")
            if (icons != null) {
                val it = icons.keys()
                while (it.hasNext()) { val k = it.next(); if (icon.isEmpty()) icon = icons.optString(k, "") }
            }
        }
        var arch = ""
        val ta = mj.optJSONArray("target_arch")
        if (ta is JSONArray && ta.length() > 0) arch = ta.optString(0, "")
        if (abi == "web") {
            arch = "web"
        } else if (elfArch.isNotEmpty()) {
            // 以 ELF 实际架构为准，并核对 manifest 声明，防止把 x86_64/arm64 标错
            if (arch.isNotEmpty() && arch != "any" && arch != elfArch) {
                throw HugException("manifest 声明 target_arch=$arch，但 ELF 实际是 $elfArch")
            }
            arch = elfArch
        } else if (arch.isEmpty()) {
            arch = "x86_64"
        }
        val minMem = mj.optLong("min_memory_mb", 0L)
        val minAndroid = mj.optInt("min_android", 0)

        return HugPackage(
            appId, name, version, entry, category, runtime, session, icon, abi, arch,
            minMem, minAndroid, resources.size, sigSize == 64L, sz, mf, elfBytes, resources
        )
    }

    private fun inflate(src: ByteArray, off: Int, len: Int, rawLen: Int): ByteArray {
        val inf = Inflater()
        inf.setInput(src, off, len)
        val out = ByteArray(rawLen)
        var got = 0
        try {
            while (!inf.finished()) {
                val n = inf.inflate(out, got, rawLen - got)
                if (n == 0) {
                    if (inf.needsInput() || inf.needsDictionary()) break
                }
                got += n
                if (got >= rawLen) break
            }
        } catch (e: DataFormatException) {
            throw HugException("资源 zlib 解压失败")
        } finally {
            inf.end()
        }
        if (got != rawLen) throw HugException("资源解压长度不符")
        return out
    }
}