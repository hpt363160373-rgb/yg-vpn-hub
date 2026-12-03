package com.yg.vpnhub

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 订阅来源与节点缓存的持久层。内置源指向本仓库 dist/, 每次更新自动对齐。 */
object SubStore {

    private const val TAG = "SubStore"
    private const val PREF = "yg_hub_v2"
    private const val K_SOURCES = "sources"
    const val BUILTIN_ID = "builtin"

    /** 内置源多路回退: raw -> jsdelivr -> Pages -> 备用 raw */
    val BUILTIN_URLS = listOf(
        "https://raw.githubusercontent.com/hpt363160373-rgb/yg-vpn-hub/main/dist/sub.txt",
        "https://cdn.jsdelivr.net/gh/hpt363160373-rgb/yg-vpn-hub@main/dist/sub.txt",
        "https://raw.githubusercontent.com/hpt363160373-rgb/yg-vpn-hub/main/dist/clash.yaml",
        "https://raw.githubusercontent.com/hpt363160373-rgb/yg-vpn-hub/main/dist/sub.json",
    )

    fun builtinSource() = SubSource(
        id = BUILTIN_ID, name = "YG VPN Hub · 内置",
        url = BUILTIN_URLS.first(), enabled = true, builtin = true,
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun sources(ctx: Context): MutableList<SubSource> {
        val raw = prefs(ctx).getString(K_SOURCES, null)
        val list = mutableListOf<SubSource>()
        if (!raw.isNullOrBlank()) runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) list.add(SubSource.fromJson(arr.getJSONObject(i)))
        }.onFailure { Log.w(TAG, "sources 解析失败: ${it.message}") }
        if (list.none { it.id == BUILTIN_ID }) list.add(0, builtinSource())
        return list
    }

    fun saveSources(ctx: Context, list: List<SubSource>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs(ctx).edit().putString(K_SOURCES, arr.toString()).apply()
    }

    private fun cacheFile(ctx: Context, id: String) = File(ctx.filesDir, "nodes_$id.json")

    fun nodes(ctx: Context, id: String): List<Node> = runCatching {
        val f = cacheFile(ctx, id)
        if (!f.exists()) return emptyList()
        val arr = JSONArray(f.readText())
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { Node.fromJson(it) } }
    }.getOrDefault(emptyList())

    fun saveNodes(ctx: Context, id: String, nodes: List<Node>) = runCatching {
        val arr = JSONArray()
        nodes.forEach { arr.put(it.toJson()) }
        cacheFile(ctx, id).writeText(arr.toString())
    }.onFailure { Log.w(TAG, "写缓存失败: ${it.message}") }

    fun clearNodes(ctx: Context, id: String) = runCatching { cacheFile(ctx, id).delete() }

    fun allNodes(ctx: Context, list: List<SubSource>): List<Node> =
        list.filter { it.enabled }.flatMap { nodes(ctx, it.id) }

    suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 25_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Karing/1.1 YG-VPN-Hub")
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    fun nowIso(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date())

    /** 拉取单条订阅, 成功返回带 count/lastUpdated 的新对象, 失败把原因写进 error */
    suspend fun update(ctx: Context, src: SubSource): SubSource = withContext(Dispatchers.IO) {
        val urls = if (src.builtin) BUILTIN_URLS else listOf(src.url)
        var lastErr = ""
        for (u in urls) {
            val body = try {
                fetch(u)
            } catch (e: Exception) {
                lastErr = e.message ?: "网络错误"
                continue
            }
            val parsed = runCatching { SubParser.parse(body, src.id) }.getOrElse { e ->
                lastErr = "解析异常: ${e.message}"
                emptyList()
            }
            if (parsed.isNotEmpty()) {
                saveNodes(ctx, src.id, parsed)
                Log.i(TAG, "${src.name} 解析到 ${parsed.size} 个节点 <- $u")
                return@withContext src.copy(
                    url = src.url, lastUpdated = nowIso(),
                    count = parsed.size, error = "",
                )
            }
            lastErr = if (lastErr.isBlank()) "解析结果为空" else lastErr
        }
        src.copy(error = lastErr.ifBlank { "更新失败" })
    }

    suspend fun updateAll(ctx: Context, list: List<SubSource>): List<SubSource> =
        list.map { if (it.enabled) update(ctx, it) else it }
}
