package org.hepu.service

import android.graphics.Bitmap
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * M3-A3 共享画布（App 侧）—— 协议见 docs/planning/A3_GFX_SHARED_CANVAS_DESIGN_2026-12-25.md。
 *
 * 一个共享文件 `files/ux/<appId>.shm`：4096 字节控制页 + fb[0] + fb[1]（XRGB8888，stride = width*4）。
 * 程序（hello_gfx 等，经 hepu_ux.h）往后台缓冲画像素并 present（front=back, frame_seq++）；
 * 本类在 App 侧：轮询 frame_seq → copyFrontToBitmap() → 显示；把触摸/按键写入事件环；
 * 置 quit 请求程序退出。全部是对齐 32 位/16 位读写（页缓存跨进程一致），不依赖 fd 传递。
 */
class UxSession(
    dir: File,
    val appId: String,
    val width: Int,
    val height: Int
) : Closeable {

    // 注意：父目录必须在这里就建好——下面的 raf 属性初始化器在 init 块之前执行，
    // 0.3.0 真机 ENOENT 的根因就是 mkdirs 写在 init 里、晚于 RandomAccessFile(file, "rw")。
    val file: File = File(dir, "$appId.shm").also { it.parentFile?.mkdirs() }
    val stride: Int = width * 4
    val fbBytes: Long = stride.toLong() * height.toLong()
    val size: Long = CTRL_SIZE.toLong() + 2L * fbBytes

    private val raf = RandomAccessFile(file, "rw")
    private val channel: FileChannel = raf.channel
    private val buf: MappedByteBuffer

    /** 与画布同尺寸的 Bitmap（ARGB_8888 小端内存序 = B,G,R,A，与 XRGB8888 字 0xAARRGGBB 一致；A 忽略）。 */
    val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }

    private var evSeq: Int = 0

    init {
        require(width > 0 && height > 0) { "画布尺寸非法：${width}x${height}" }
        raf.setLength(size)
        buf = channel.map(FileChannel.MapMode.READ_WRITE, 0, size)
        buf.order(ByteOrder.LITTLE_ENDIAN)
        // 初始化控制页（先清空，再写头）
        for (i in 0 until CTRL_SIZE / 4) buf.putInt(i * 4, 0)
        buf.putInt(O_MAGIC * 4, MAGIC)
        buf.putInt(O_VERSION * 4, VERSION)
        buf.putInt(O_WIDTH * 4, width)
        buf.putInt(O_HEIGHT * 4, height)
        buf.putInt(O_STRIDE * 4, stride)
        buf.putInt(O_FORMAT * 4, FORMAT_XRGB8888)
        buf.putInt(O_FB0 * 4, CTRL_SIZE)
        buf.putInt(O_FB1 * 4, (CTRL_SIZE.toLong() + fbBytes).toInt())
        buf.putInt(O_FRONT * 4, 0)
        buf.putInt(O_FRAME_SEQ * 4, 0)
        buf.putInt(O_QUIT * 4, 0)
        buf.putInt(O_IN_HEAD * 4, 0)
        buf.putInt(O_IN_TAIL * 4, 0)
    }

    fun frameSeq(): Int = buf.getInt(O_FRAME_SEQ * 4)
    fun front(): Int = buf.getInt(O_FRONT * 4) and 1
    fun requestQuit() { buf.putInt(O_QUIT * 4, 1) }

    /** 把当前前台缓冲整块拷进 [bitmap]。返回是否拷贝成功。 */
    fun copyFrontToBitmap(): Boolean {
        return try {
            val f = front()
            val off = (if (f == 0) CTRL_SIZE else CTRL_SIZE + fbBytes).toInt()
            buf.position(off)
            val slice: ByteBuffer = buf.slice().order(ByteOrder.LITTLE_ENDIAN)
            slice.limit((stride.toLong() * height).toInt())
            bitmap.copyPixelsFromBuffer(slice)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** 写一条输入事件（App → 程序）。环形缓冲满 64 条时丢弃并返回 false。 */
    fun pushEvent(type: Int, code: Int, x: Int, y: Int): Boolean {
        val head = buf.getInt(O_IN_HEAD * 4)
        val tail = buf.getInt(O_IN_TAIL * 4)
        if (head - tail >= EV_CAP) return false
        val off = (EV_BASE_WORDS + (head % EV_CAP) * 4) * 4
        buf.putShort(off, type.toShort())
        buf.putShort(off + 2, code.toShort())
        buf.putInt(off + 4, x)
        buf.putInt(off + 8, y)
        buf.putInt(off + 12, ++evSeq)
        buf.putInt(O_IN_HEAD * 4, head + 1)   // 头最后写：程序看到 head 前进时事件内容已就绪
        return true
    }

    /** 测试/诊断用：当前未读事件数（head - tail）。 */
    fun pendingEvents(): Int = buf.getInt(O_IN_HEAD * 4) - buf.getInt(O_IN_TAIL * 4)

    override fun close() {
        try { channel.close() } catch (_: Exception) { }
        try { raf.close() } catch (_: Exception) { }
        try { bitmap.recycle() } catch (_: Exception) { }
    }

    companion object {
        const val MAGIC = 0x31585548        // "HUX1" 小端
        const val VERSION = 1
        const val FORMAT_XRGB8888 = 1
        const val CTRL_SIZE = 4096
        const val EV_CAP = 64

        // 事件类型（与 hepu_ux.h 一致）
        const val EV_TOUCH_DOWN = 1
        const val EV_TOUCH_MOVE = 2
        const val EV_TOUCH_UP = 3
        const val EV_TOUCH_CANCEL = 4
        const val EV_KEY_DOWN = 5
        const val EV_KEY_UP = 6

        // 控制页字下标（每个 4 字节）
        const val O_MAGIC = 0
        const val O_VERSION = 1
        const val O_WIDTH = 2
        const val O_HEIGHT = 3
        const val O_STRIDE = 4
        const val O_FORMAT = 5
        const val O_FB0 = 6
        const val O_FB1 = 7
        const val O_FRONT = 8
        const val O_FRAME_SEQ = 9
        const val O_QUIT = 10
        const val O_IN_HEAD = 11
        const val O_IN_TAIL = 12
        const val EV_BASE_WORDS = 15   // 60 字节头之后是 ev[64]，每条 16 字节 = 4 个字

        /** 画布尺寸：按 View 像素 1:1，宽度上限 [maxWidth]（默认 720），保持宽高比。 */
        fun canvasSize(viewW: Int, viewH: Int, maxWidth: Int = 720): Pair<Int, Int> {
            if (viewW <= 0 || viewH <= 0) return maxWidth to maxWidth
            if (viewW <= maxWidth) return viewW to viewH
            val h = (viewH.toLong() * maxWidth / viewW).toInt().coerceAtLeast(1)
            return maxWidth to h
        }
    }
}