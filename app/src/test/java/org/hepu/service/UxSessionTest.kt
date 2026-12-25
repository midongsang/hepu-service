package org.hepu.service

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** M3-A3 共享画布协议单测（JVM）：同一文件上模拟「程序侧」写帧/读事件，核对 App 侧 UxSession。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UxSessionTest {

    private lateinit var dir: File
    private var session: UxSession? = null
    private var progRaf: RandomAccessFile? = null
    private var progBuf: ByteBuffer? = null

    @Before
    fun setUp() {
        dir = File(System.getProperty("java.io.tmpdir"), "hepu-ux-test-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        session?.close()
        progRaf?.close()
        dir.deleteRecursively()
    }

    /** 程序侧视图：同一文件再 mmap 一份，模拟 hello_gfx 的读写。 */
    private fun program(): ByteBuffer {
        progBuf?.let { return it }
        val raf = RandomAccessFile(File(dir, "com.hepu.sample.gfx.shm"), "rw")
        val b = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, raf.length()).order(ByteOrder.LITTLE_ENDIAN)
        progRaf = raf
        progBuf = b
        return b
    }

    /** 程序侧像素字：按画布 format（1=RGBA8888：字 0xAABBGGRR；2=BGRA8888：字 0xAARRGGBB）生成 */
    private fun rgba(s: UxSession, r: Int, g: Int, b: Int): Int =
        if (s.format == UxSession.FORMAT_RGBA8888) (0xFF shl 24) or (b shl 16) or (g shl 8) or r
        else (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun newSession(w: Int = 64, h: Int = 48) = UxSession(dir, "com.hepu.sample.gfx", w, h).also { session = it }

    @Test
    fun headerAndFileLayout() {
        val s = newSession(64, 48)
        assertEquals(4096L + 2L * 64 * 4 * 48, s.file.length())
        val b = program()
        assertEquals(UxSession.MAGIC, b.getInt(0))
        assertEquals(UxSession.VERSION, b.getInt(4))
        assertEquals(64, b.getInt(8))
        assertEquals(48, b.getInt(12))
        assertEquals(256, b.getInt(16))
        assertEquals(s.format, b.getInt(20))
        assertTrue(s.format == UxSession.FORMAT_RGBA8888 || s.format == UxSession.FORMAT_BGRA8888)
        assertEquals(4096, b.getInt(24))
        assertEquals(4096 + 256 * 48, b.getInt(28))
        assertEquals(0, s.frameSeq())
        assertEquals(0, s.front())
        assertEquals(64, s.bitmap.width)
        assertEquals(48, s.bitmap.height)
        assertFalse("初始没有可显示帧（frame_seq=0）", s.frameSeq() != 0)
    }

    @Test
    fun programPresentsBackBufferAndAppCopiesFront() {
        val s = newSession(64, 48)
        val b = program()
        // 程序往 fb[1]（back = 1 - front = 1）画：全部赫普蓝，再在 (10,20) 点一块绿。
        // 像素字按 ctrl.format 编码——程序侧用 hepu_ux_color(ux,r,g,b) 得到同样的字。
        // 0.3.0 真机把 0xFFRRGGBB 直接写进去导致 R/B 互换（蓝变棕、琥珀变青），此断言防回归：
        val fb1 = 4096 + 256 * 48
        for (i in 0 until 64 * 48) b.putInt(fb1 + i * 4, rgba(s, 0x1A, 0x36, 0x5D))
        b.putInt(fb1 + (20 * 64 + 10) * 4, rgba(s, 0x00, 0xC9, 0xA7))
        // 也往 fb[0] 写个干扰色，确认 App 拷的是 front=1 那一块
        b.putInt(4096, 0xFF000000.toInt())
        b.putInt(UxSession.O_FRONT * 4, 1)
        b.putInt(UxSession.O_FRAME_SEQ * 4, 1)
        assertEquals(1, s.frameSeq())
        assertEquals(1, s.front())
        assertTrue(s.copyFrontToBitmap())
        // Bitmap.getPixel 返回 0xAARRGGBB：蓝 = 0xFF1A365D，绿 = 0xFF00C9A7（若 R/B 互换这里会读到 0xFF5D361A）
        assertEquals(0xFF1A365D.toInt(), s.bitmap.getPixel(0, 0))
        assertEquals(0xFF00C9A7.toInt(), s.bitmap.getPixel(10, 20))
    }

    @Test
    fun appPushesEventsProgramReadsThem() {
        val s = newSession(360, 640)
        val b = program()
        assertTrue(s.pushEvent(UxSession.EV_TOUCH_DOWN, 0, 120, 300))
        assertTrue(s.pushEvent(UxSession.EV_TOUCH_MOVE, 0, 200, 450))
        assertTrue(s.pushEvent(UxSession.EV_TOUCH_UP, 0, 200, 450))
        assertEquals(3, s.pendingEvents())
        assertEquals(3, b.getInt(UxSession.O_IN_HEAD * 4))
        val base = UxSession.EV_BASE_WORDS * 4
        assertEquals(UxSession.EV_TOUCH_DOWN, b.getShort(base).toInt())
        assertEquals(120, b.getInt(base + 4))
        assertEquals(300, b.getInt(base + 8))
        assertEquals(1, b.getInt(base + 12))
        val second = base + 16
        assertEquals(UxSession.EV_TOUCH_MOVE, b.getShort(second).toInt())
        assertEquals(200, b.getInt(second + 4))
        assertEquals(450, b.getInt(second + 8))
        assertEquals(2, b.getInt(second + 12))
        // 程序读走 1 条（tail=1）→ App 看到未读 2 条
        b.putInt(UxSession.O_IN_TAIL * 4, 1)
        assertEquals(2, s.pendingEvents())
    }

    @Test
    fun ringOverflowIsDroppedNotOverwritten() {
        val s = newSession(32, 32)
        val b = program()
        repeat(UxSession.EV_CAP) { assertTrue(s.pushEvent(UxSession.EV_TOUCH_MOVE, 0, it, it)) }
        assertFalse("环满后丢弃新事件", s.pushEvent(UxSession.EV_TOUCH_MOVE, 0, 999, 999))
        assertEquals(UxSession.EV_CAP, b.getInt(UxSession.O_IN_HEAD * 4))
        // 程序消费 1 条后可再写 1 条，落在 head % CAP 位置
        b.putInt(UxSession.O_IN_TAIL * 4, 1)
        assertTrue(s.pushEvent(UxSession.EV_TOUCH_UP, 0, 7, 8))
        val off = UxSession.EV_BASE_WORDS * 4 + (UxSession.EV_CAP % UxSession.EV_CAP) * 16
        assertEquals(UxSession.EV_TOUCH_UP, b.getShort(off).toInt())
        assertEquals(7, b.getInt(off + 4))
    }

    @Test
    fun quitFlagAndCanvasSize() {
        val s = newSession(64, 64)
        val b = program()
        assertEquals(0, b.getInt(UxSession.O_QUIT * 4))
        s.requestQuit()
        assertEquals(1, b.getInt(UxSession.O_QUIT * 4))
        assertEquals(720 to 1600, UxSession.canvasSize(1080, 2400))
        assertEquals(360 to 640, UxSession.canvasSize(360, 640))
        assertEquals(720 to 720, UxSession.canvasSize(0, 0))
    }

    @Test
    fun createsMissingParentDirectory() {
        // 0.3.0 真机回归：files/ux 目录不存在时，构造 UxSession 必须自己建目录再建文件（否则 ENOENT）
        val newDir = File(dir, "files/ux")   // 多级且不存在
        val s = UxSession(newDir, "com.hepu.sample.gfx", 32, 32)
        session = s
        assertTrue("目录应被创建", newDir.isDirectory)
        assertTrue("共享文件应存在", s.file.isFile)
        assertEquals(4096L + 2L * 32 * 4 * 32, s.file.length())
    }
}
