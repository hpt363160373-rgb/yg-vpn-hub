package com.yg.vpnhub

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.UUID

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx: Context get() = getApplication<Application>()
    private val prefs = ctx.getSharedPreferences("yg_ui", Context.MODE_PRIVATE)

    val sources = MutableStateFlow<List<SubSource>>(SubStore.sources(ctx).toList())
    val nodes = MutableStateFlow<List<Node>>(emptyList())
    val updating = MutableStateFlow(false)
    val testing = MutableStateFlow(false)
    val selectedId = MutableStateFlow(prefs.getString("selected", "").orEmpty())
    val mode = MutableStateFlow(prefs.getString("mode", "rule").orEmpty())
    val autoUpdate = MutableStateFlow(prefs.getBoolean("auto", true))
    val intervalHours = MutableStateFlow(prefs.getInt("interval", 6))
    val query = MutableStateFlow("")
    val filterProto = MutableStateFlow("all")
    val toast = MutableStateFlow<String?>(null)
    val connected = MutableStateFlow(XrayService.running)

    val selected: StateFlow<Node?> = combine(nodes, selectedId) { list, id ->
        list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val visibleNodes: StateFlow<List<Node>> = combine(nodes, query, filterProto) { list, q, f ->
        var r = list
        if (f != "all") r = r.filter { it.proto == f }
        if (q.isNotBlank()) r = r.filter {
            it.name.contains(q, true) || it.endpoint.contains(q, true) || it.group.contains(q, true)
        }
        r.sortedWith(
            compareBy(
                { if (it.latency > 0) 0 else 1 },
                { if (it.latency > 0) it.latency else Int.MAX_VALUE },
                { it.name },
            )
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        nodes.value = SubStore.allNodes(ctx, sources.value)
        pushWorker()
        viewModelScope.launch {
            if (sources.value.any { it.enabled && it.count == 0 }) refresh(silent = true)
        }
    }

    // ---------------------------------------------------------------- 订阅
    fun refresh(silent: Boolean = false) {
        if (updating.value) return
        viewModelScope.launch {
            updating.value = true
            val updated = SubStore.updateAll(ctx, sources.value)
            sources.value = updated
            SubStore.saveSources(ctx, updated)
            nodes.value = SubStore.allNodes(ctx, updated)
            updating.value = false
            if (!silent) {
                val ok = updated.count { it.enabled && it.count > 0 }
                val bad = updated.count { it.enabled && it.count == 0 }
                setToast(
                    when {
                        nodes.value.isEmpty() -> "订阅拉取失败, 请检查网络或链接"
                        bad > 0 -> "已更新 ${nodes.value.size} 个节点 · $bad 条订阅失败"
                        else -> "已更新 ${nodes.value.size} 个节点 · $ok 条订阅"
                    }
                )
            }
        }
    }

    fun addSource(name: String, url: String) {
        val u = url.trim()
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            setToast("订阅链接需以 http(s):// 开头")
            return
        }
        val src = SubSource(
            id = "c-" + UUID.randomUUID().toString().take(8),
            name = name.trim().ifBlank { "自定义订阅" },
            url = u,
        )
        sources.value = sources.value + src
        SubStore.saveSources(ctx, sources.value)
        viewModelScope.launch {
            updating.value = true
            val r = SubStore.update(ctx, src)
            sources.value = sources.value.map { if (it.id == r.id) r else it }
            SubStore.saveSources(ctx, sources.value)
            nodes.value = SubStore.allNodes(ctx, sources.value)
            updating.value = false
            setToast(
                if (r.count > 0) "已添加「${r.name}」· ${r.count} 个节点"
                else "解析失败: ${r.error.ifBlank { "内容为空" }}"
            )
        }
    }

    fun removeSource(id: String) {
        if (id == SubStore.BUILTIN_ID) {
            setToast("内置订阅不可删除, 可先关闭")
            return
        }
        SubStore.clearNodes(ctx, id)
        sources.value = sources.value.filterNot { it.id == id }
        SubStore.saveSources(ctx, sources.value)
        nodes.value = SubStore.allNodes(ctx, sources.value)
    }

    fun toggleSource(id: String, on: Boolean) {
        sources.value = sources.value.map { if (it.id == id) it.copy(enabled = on) else it }
        SubStore.saveSources(ctx, sources.value)
        nodes.value = SubStore.allNodes(ctx, sources.value)
    }

    fun refreshOne(id: String) {
        val src = sources.value.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            updating.value = true
            val r = SubStore.update(ctx, src)
            sources.value = sources.value.map { if (it.id == id) r else it }
            SubStore.saveSources(ctx, sources.value)
            nodes.value = SubStore.allNodes(ctx, sources.value)
            updating.value = false
            setToast(if (r.count > 0) "${r.name} · ${r.count} 个节点" else "更新失败: ${r.error}")
        }
    }

    // ---------------------------------------------------------------- 测速
    /** fast=true 只测 TCP 端口(秒出), fast=false 走真实代理握手(准但慢) */
    fun testAll(fast: Boolean = false) {
        if (testing.value || nodes.value.isEmpty()) return
        viewModelScope.launch {
            testing.value = true
            val real = !fast && Latency.realMode
            val sem = Semaphore(if (real) 4 else 24)
            val targets = nodes.value
            targets.map { n ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        val ms = if (real) Latency.real(n) else Latency.tcp(n.server, n.port)
                        withContext(Dispatchers.Main) { setLatency(n.id, ms) }
                    }
                }
            }.awaitAll()
            testing.value = false
            val best = nodes.value.filter { it.latency > 0 }.minByOrNull { it.latency }
            val mode = if (real) "真实可用" else "TCP 端口通"
            setToast(if (best != null) "$mode · 最快 ${best.latency}ms" else "$mode · 无可用节点")
        }
    }

    fun testOne(id: String) {
        val n = nodes.value.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            val ms = if (Latency.realMode) Latency.real(n) else Latency.tcp(n.server, n.port)
            setLatency(id, ms)
        }
    }

    private fun setLatency(id: String, ms: Int) {
        nodes.value = nodes.value.map { if (it.id == id) it.copy(latency = ms) else it }
    }

    // ---------------------------------------------------------------- 选择/设置
    fun select(n: Node) {
        selectedId.value = n.id
        prefs.edit().putString("selected", n.id).apply()
    }

    fun setMode(m: String) {
        mode.value = m
        prefs.edit().putString("mode", m).apply()
    }

    fun setAutoUpdate(on: Boolean) {
        autoUpdate.value = on
        prefs.edit().putBoolean("auto", on).apply()
        pushWorker()
    }

    fun setInterval(h: Int) {
        intervalHours.value = h
        prefs.edit().putInt("interval", h).apply()
        pushWorker()
    }

    private fun pushWorker() = RefreshWorker.schedule(ctx, autoUpdate.value, intervalHours.value.toLong())

    fun clearCache() {
        sources.value.forEach { SubStore.clearNodes(ctx, it.id) }
        nodes.value = emptyList()
        setToast("本地节点缓存已清空")
    }

    fun resetBuiltin() {
        val list = sources.value.map {
            if (it.id == SubStore.BUILTIN_ID) SubStore.builtinSource() else it
        }
        sources.value = list
        SubStore.saveSources(ctx, list)
        refresh()
    }

    // ---------------------------------------------------------------- 连接
    fun toggleConnection() {
        if (XrayService.running) {
            XrayService.stop(ctx)
            connected.value = false
            setToast("已断开")
            return
        }
        val n = selected.value
        if (n == null) {
            setToast("还没有可用节点, 先更新订阅")
            return
        }
        if (!XrayBridge.available() && !XrayBridge.ensure()) {
            setToast("未集成 Xray 内核: 把 libXray aar 放进 android/app/libs 后重新构建")
            return
        }
        XrayService.start(ctx, n)
        connected.value = true
        setToast("正在连接 ${n.name}")
    }

    fun syncConnected() {
        connected.value = XrayService.running
    }

    fun setToast(msg: String?) {
        toast.value = msg
    }

    fun consumeToast() {
        toast.value = null
    }
}
