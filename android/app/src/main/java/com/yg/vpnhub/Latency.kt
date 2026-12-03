package com.yg.vpnhub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * 节点延迟。
 * real(): 真起内核 -> 通过 socks5 请求 204 页面, 能拿到 HTTP 响应才算可用 (准确但慢)
 * tcp():  只做端口握手, 只说明端口开着 (快, 不代表能用), 内核缺失时兜底
 */
object Latency {

    private const val TEST_HOST = "cp.cloudflare.com"
    private const val TEST_PATH = "/generate_204"
    private val probeLock = Semaphore(2)

    val realMode: Boolean get() = XrayBridge.available()

    suspend fun measure(node: Node, timeoutMs: Int = 6000): Int =
        if (realMode) real(node, timeoutMs) else tcp(node.server, node.port)

    suspend fun real(node: Node, timeoutMs: Int = 6000): Int = withContext(Dispatchers.IO) {
        probeLock.withPermit {
            val port = freePort()
            val config = NodeConfigJson.build(node, port) ?: return@withPermit -1
            val ctl = XrayBridge.createController() ?: return@withPermit -1
            try {
                if (!XrayBridge.startLoop(ctl, config, 0)) return@withPermit -1
                var ms = -1
                for (i in 0 until 12) {
                    Thread.sleep(120)
                    ms = httpViaSocks(port, timeoutMs)
                    if (ms > 0) break
                }
                ms
            } catch (e: Exception) {
                -1
            } finally {
                XrayBridge.stopLoop(ctl)
            }
        }
    }

    suspend fun tcp(host: String, port: Int, timeoutMs: Int = 3500): Int =
        withContext(Dispatchers.IO) {
            if (host.isBlank() || port <= 0) return@withContext -1
            try {
                val t0 = System.nanoTime()
                Socket().use { s -> s.connect(InetSocketAddress(host, port), timeoutMs) }
                ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
            } catch (e: java.net.SocketTimeoutException) {
                -2
            } catch (e: Exception) {
                -1
            }
        }

    private fun httpViaSocks(port: Int, timeoutMs: Int): Int {
        var s: Socket? = null
        val t0 = System.nanoTime()
        try {
            s = Socket()
            s.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
            s.soTimeout = timeoutMs
            val out = s.getOutputStream()
            val inp = s.getInputStream()

            out.write(byteArrayOf(0x05, 0x01, 0x00)); out.flush()
            val hello = ByteArray(2)
            if (inp.read(hello) != 2 || hello[0] != 0x05.toByte()) return -1

            val host = TEST_HOST.toByteArray()
            val reqSocks = byteArrayOf(0x05, 0x01, 0x00, 0x03, host.size.toByte(), *host, 0x00, 0x50.toByte())
            out.write(reqSocks); out.flush()
            val rep = ByteArray(10)
            if (inp.read(rep) < 2 || rep[0] != 0x05.toByte() || rep[1] != 0x00.toByte()) return -1

            val req = "GET $TEST_PATH HTTP/1.1\r\nHost: $TEST_HOST\r\n" +
                "User-Agent: Karing/1.1\r\nConnection: close\r\n\r\n"
            out.write(req.toByteArray()); out.flush()
            val buf = ByteArray(16)
            val n = inp.read(buf)
            if (n <= 0) return -1
            val head = String(buf, 0, n, Charsets.US_ASCII)
            if (!head.startsWith("HTTP/1.")) return -1
            return ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
        } catch (e: Exception) {
            return -1
        } finally {
            runCatching { s?.close() }
        }
    }

    private fun freePort(): Int = runCatching {
        ServerSocket(0).use { it.localPort }
    }.getOrDefault(10809 + (System.nanoTime() % 1000).toInt())
}
