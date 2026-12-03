package com.yg.vpnhub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

/** 节点延迟: TCP 握手耗时。返回毫秒, -2 超时, -1 其它失败。 */
object Latency {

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
}
