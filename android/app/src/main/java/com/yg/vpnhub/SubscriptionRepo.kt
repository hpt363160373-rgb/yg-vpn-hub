package com.yg.vpnhub

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 订阅仓库: 拉取 GitHub Pages 上的 sub.json -> 缓存 -> 内存 StateFlow
 * 爬虫每天 02:00 (北京时间) 更新该文件, App 每次打开/每 6h 自动对齐。
 */
object SubscriptionRepo {

    private const val TAG = "SubRepo"
    private const val CACHE = "sub.json"
    private val refreshing = AtomicBoolean(false)

    // 候选地址: raw 主 / Pages 备。任一成功即止, 全失败用本地缓存
    fun candidateUrls(): List<String> =
        listOf(BuildConfig.SUB_URL, BuildConfig.PAGES_URL)

    private fun cacheFile(ctx: Context) = java.io.File(ctx.filesDir, CACHE)

    fun loadCache(ctx: Context): List<Node> = runCatching {
        val text = cacheFile(ctx).readText()
        parse(text)
    }.getOrDefault(emptyList())

    fun lastUpdatedIso(ctx: Context): String? = runCatching {
        JSONObject(cacheFile(ctx).readText()).optString("updated").ifBlank { null }
    }.getOrNull()

    private fun parse(text: String): List<Node> {
        val arr = JSONObject(text).optJSONArray("nodes") ?: JSONArray()
        return (0 until arr.length()).map { Node.fromJson(arr.getJSONObject(it)) }
    }

    /** 逐个试候选地址; 全部失败返回 null (保留旧缓存) */
    suspend fun refresh(ctx: Context): List<Node>? {
        if (!refreshing.compareAndSet(false, true)) return loadCache(ctx)
        return try {
            withContext(Dispatchers.IO) {
                for (url in candidateUrls()) {
                    val nodes = runCatching { fetchNodes(url) }.getOrNull()
                    if (!nodes.isNullOrEmpty()) {
                        cacheFile(ctx).writeText(lastBody ?: "")
                        Log.i(TAG, "刷新成功 ${nodes.size} 个节点 <- $url")
                        return@withContext nodes
                    }
                }
                null
            }
        } finally {
            refreshing.set(false)
        }
    }

    private var lastBody: String? = null

    private fun fetchNodes(url: String): List<Node>? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "YG-VPN-HUB/1.0")
            setRequestProperty("Cache-Control", "no-cache")
        }
        if (conn.responseCode !in 200..299) {
            Log.w(TAG, "$url -> http ${conn.responseCode}")
            return null
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val nodes = parse(body)
        if (nodes.isEmpty()) return null
        lastBody = body
        return nodes
    }
}
