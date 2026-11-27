package com.yg.vpnhub

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    companion object {
        const val ACTION_STATE = "com.yg.vpnhub.STATE"
    }

    private val notifPerm =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        RefreshWorker.schedule(this)   // 保证每 6h 后台对齐订阅
        setContent {
            MaterialTheme { VpnScreen() }
        }
    }
}

class VpnViewModel(app: android.app.Application) : AndroidViewModel(app) {
    val nodes = MutableStateFlow<List<Node>>(SubscriptionRepo.loadCache(app))
    val updated = MutableStateFlow(SubscriptionRepo.lastUpdatedIso(app))
    val loading = MutableStateFlow(false)
    val testing = MutableStateFlow<Set<String>>(emptySet())
    val latencies = MutableStateFlow<Map<String, Int>>(emptyMap())

    fun refresh(ctx: Context) {
        viewModelScope.launch {
            loading.value = true
            val list = SubscriptionRepo.refresh(ctx)
            if (list != null) {
                nodes.value = list
                updated.value = SubscriptionRepo.lastUpdatedIso(ctx)
            } else {
                Toast.makeText(ctx, "订阅刷新失败, 使用缓存", Toast.LENGTH_SHORT).show()
            }
            loading.value = false
        }
    }

    fun testPing(ctx: Context, node: Node) {
        viewModelScope.launch {
            testing.value = testing.value + node.id
            val ms = withContext(Dispatchers.IO) {
                runCatching {
                    val t0 = System.nanoTime()
                    java.net.Socket().apply {
                        connect(java.net.InetSocketAddress(node.server, node.port), 3000)
                        close()
                    }
                    ((System.nanoTime() - t0) / 1_000_000).toInt()
                }.getOrDefault(-1)
            }
            latencies.value = latencies.value + (node.id to ms)
            testing.value = testing.value - node.id
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VpnScreen() {
    val ctx = LocalContext.current
    val vm: VpnViewModel = viewModel()
    val scope = rememberCoroutineScope()

    val nodes by vm.nodes.collectAsState()
    val updated by vm.updated.collectAsState()
    val loading by vm.loading.collectAsState()
    val latencies by vm.latencies.collectAsState()
    val testing by vm.testing.collectAsState()

    var connected by remember { mutableStateOf(XrayService.running) }
    var connectedName by remember { mutableStateOf(XrayService.currentName) }
    var autoRefresh by remember {
        mutableStateOf(
            ctx.getSharedPreferences("yg", Context.MODE_PRIVATE)
                .getBoolean("auto", true)
        )
    }

    DisposableEffect(Unit) {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                connected = XrayService.running
                connectedName = XrayService.currentName
            }
        }
        ContextCompat.registerReceiver(
            ctx, r, IntentFilter(MainActivity.ACTION_STATE),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose { ctx.unregisterReceiver(r) }
    }

    // 打开时自动拉一次
    LaunchedEffect(Unit) {
        if (nodes.isEmpty() || (updated ?: "").isBeforeHours(12)) vm.refresh(ctx)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("YG VPN Hub", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {

            // ---- 状态卡 ----
            Card(
                Modifier.fillMaxWidth().padding(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (connected)
                        MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (connected) "● 已连接 $connectedName" else "○ 未连接",
                            style = MaterialTheme.typography.titleMedium,
                            color = if (connected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                if (connected) XrayService.stop(ctx)
                                else nodes.firstOrNull()?.let { XrayService.start(ctx, it) }
                                    ?: Toast.makeText(ctx, "暂无节点", Toast.LENGTH_SHORT).show()
                            },
                            enabled = connected || nodes.isNotEmpty()
                        ) { Text(if (connected) "断开" else "快速连接") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "节点 ${nodes.size} · 订阅更新 ${updated ?: "从未"}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = autoRefresh,
                            onCheckedChange = {
                                autoRefresh = it
                                RefreshWorker.schedule(ctx, it)
                                ctx.getSharedPreferences("yg", Context.MODE_PRIVATE)
                                    .edit().putBoolean("auto", it).apply()
                            }
                        )
                        Text("自动更新订阅 (每 6h)")
                        Spacer(Modifier.weight(1f))
                        if (loading)
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        else
                            TextButton(onClick = { vm.refresh(ctx) }) { Text("立即更新") }
                    }
                }
            }

            // ---- 节点列表 ----
            if (nodes.isEmpty() && !loading) {
                Box(Modifier.fillMaxSize().weight(1f), Alignment.Center) {
                    Text("暂无节点\n等待服务器首次采集完成", textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            } else {
                LazyColumn(Modifier.weight(1f)) {
                    items(nodes, key = { it.id }) { n ->
                        NodeRow(
                            n, latencies[n.id], testing.contains(n.id),
                            onTest = { vm.testPing(ctx, n) },
                            onConnect = {
                                if (!XrayBridge.available()) Toast.makeText(
                                    ctx, "未集成 Xray 内核 (见 README 第 3 步)", Toast.LENGTH_LONG
                                ).show()
                                XrayService.start(ctx, n)
                            },
                            active = connected && connectedName == n.name,
                        )
                    }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            }
        }
    }
}

@Composable
fun NodeRow(
    n: Node,
    latency: Int?,
    testing: Boolean,
    onTest: () -> Unit,
    onConnect: () -> Unit,
    active: Boolean,
) {
    OutlinedCard(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (active)
                MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        )
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(n.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold)
                Text(
                    "${n.proto.uppercase()} · ${n.server}:${n.port}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val shown = latency ?: n.latency
            AssistChip(
                onClick = onTest,
                label = {
                    Text(
                        if (testing) "…"
                        else if (shown != null && shown > 0) "$shown ms"
                        else if (shown == -1) "×"
                        else "测速"
                    )
                }
            )
            Spacer(Modifier.width(6.dp))
            FilledTonalButton(onClick = onConnect) {
                Text(if (active) "重连" else "连接")
            }
        }
    }
}

private fun String?.isBeforeHours(hours: Int): Boolean {
    if (this.isNullOrBlank()) return true
    val t = runCatching {
        java.time.Instant.parse(if (endsWith("Z")) this else this + "Z").toEpochMilli()
    }.getOrNull() ?: return true
    return System.currentTimeMillis() - t > hours * 3600_000L
}
