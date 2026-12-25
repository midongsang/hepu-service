package org.hepu.service

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket

/** 测试用极简本机 HTTP/1.1 服务（android.jar 里没有 com.sun.net.httpserver）；支持 302 跳转。 */
class TestHttpServer(private val files: Map<String, ByteArray>, private val redirects: Map<String, String> = emptyMap()) : Closeable {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort
    val baseUrl: String get() = "http://127.0.0.1:$port"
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

/** 拿一个当前没人监听的本机端口（用来模拟连不上）。 */
fun deadLocalUrl(path: String = "repo.json"): String {
    val port = ServerSocket(0).use { it.localPort }
    return "http://127.0.0.1:$port/$path"
}
