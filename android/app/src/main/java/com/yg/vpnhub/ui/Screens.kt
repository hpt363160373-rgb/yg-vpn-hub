@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.yg.vpnhub.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yg.vpnhub.AppViewModel
import com.yg.vpnhub.Node
import com.yg.vpnhub.SubSource

// ============================================================ 根
@Composable
fun AppScaffold(vm: AppViewModel = viewModel()) {
    var tab by remember { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val msg by vm.toast.collectAsState()

    LaunchedEffect(msg) {
        msg?.let {
            snackbar.showSnackbar(it)
            vm.consumeToast()
        }
    }
    LaunchedEffect(Unit) { vm.syncConnected() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavItem("首页", Icons.Rounded.Home, tab == 0) { tab = 0 }
                NavItem("节点", Icons.Rounded.Dns, tab == 1) { tab = 1 }
                NavItem("订阅", Icons.Rounded.Link, tab == 2) { tab = 2 }
                NavItem("设置", Icons.Rounded.Settings, tab == 3) { tab = 3 }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> HomeScreen(vm) { tab = 1 }
                1 -> NodesScreen(vm)
                2 -> SubsScreen(vm)
                else -> SettingsScreen(vm)
            }
        }
    }
}

@Composable
private fun RowScope.NavItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = { Icon(icon, label) },
        label = { Text(label, fontSize = 11.sp) },
    )
}

// ============================================================ 首页
@Composable
fun HomeScreen(vm: AppViewModel, onOpenNodes: () -> Unit) {
    val nodes by vm.nodes.collectAsState()
    val selected by vm.selected.collectAsState()
    val sources by vm.sources.collectAsState()
    val connected by vm.connected.collectAsState()
    val updating by vm.updating.collectAsState()
    val testing by vm.testing.collectAsState()
    val mode by vm.mode.collectAsState()
    val best = nodes.filter { it.latency > 0 }.minByOrNull { it.latency }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 14.dp, 16.dp, 30.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { BrandBar(connected) }
        item { HeroCard(connected, selected, mode) { vm.toggleConnection() } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("节点", nodes.size.toString(), Modifier.weight(1f))
                Stat("订阅", sources.count { it.enabled }.toString(), Modifier.weight(1f))
                Stat("最快", best?.let { "${it.latency}ms" } ?: "—", Modifier.weight(1f))
            }
        }
        item {
            CurrentNodeCard(
                node = selected,
                onOpen = onOpenNodes,
                onPing = { selected?.let { vm.testOne(it.id) } },
            )
        }
        item { ModePicker(mode) { vm.setMode(it) } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionTile("更新订阅", updating, Icons.Rounded.Refresh, Modifier.weight(1f)) { vm.refresh() }
                ActionTile("真实测速", testing, Icons.Rounded.Speed, Modifier.weight(1f)) { vm.testAll(false) }
                ActionTile("快速测速", testing, Icons.Rounded.SwapHoriz, Modifier.weight(1f)) { vm.testAll(true) }
            }
        }
    }
}

@Composable
private fun BrandBar(connected: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(HeroBrush),
            contentAlignment = Alignment.Center,
        ) { Text("YG", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("YG VPN", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                if (connected) "隧道运行中" else "点击圆环开始连接",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(
            Modifier.size(9.dp).clip(CircleShape)
                .background(if (connected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline)
        )
    }
}

@Composable
private fun HeroCard(connected: Boolean, node: Node?, mode: String, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PowerOrb(connected, onClick)
            Spacer(Modifier.height(16.dp))
            Text(
                if (connected) "已连接" else "未连接",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                node?.let { "${it.name} · ${it.endpoint}" } ?: "点击上方圆环连接 · 当前无节点",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Text("↑ 0 B/s", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("↓ 0 B/s", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    when (mode) { "global" -> "全局"; "direct" -> "直连"; else -> "规则" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun PowerOrb(connected: Boolean, onClick: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(1800), RepeatMode.Reverse),
        label = "pulse",
    )
    Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(220.dp).alpha(if (connected) 0.20f * pulse else 0.06f)
                .clip(CircleShape).background(HeroBrush)
        )
        Box(
            Modifier.size(168.dp).clip(CircleShape)
                .background(if (connected) HeroBrush else Brush.linearGradient(
                    listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surfaceVariant)
                ))
                .clickable { onClick() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.PowerSettingsNew,
                contentDescription = "连接",
                modifier = Modifier.size(62.dp),
                tint = if (connected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(vertical = 12.dp, horizontal = 14.dp)) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CurrentNodeCard(node: Node?, onOpen: () -> Unit, onPing: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            ProtoBadge(node?.proto ?: "?", 44)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    node?.name ?: "未选择节点",
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    node?.endpoint ?: "去节点页挑一个吧",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LatencyPill(node?.latency ?: -1)
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = onPing) {
                Icon(Icons.Rounded.SwapHoriz, "测速", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onOpen) { Text("切换") }
        }
    }
}

@Composable
private fun ModePicker(mode: String, onPick: (String) -> Unit) {
    val items = listOf("rule" to "规则", "global" to "全局", "direct" to "直连")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp)
    ) {
        items.forEach { (k, label) ->
            val active = mode == k
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(13.dp))
                    .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .clickable { onPick(k) }.padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ActionTile(label: String, busy: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(
        modifier.clickable(enabled = !busy) { onClick() },
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(icon, label, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(8.dp))
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

// ============================================================ 节点
@Composable
fun NodesScreen(vm: AppViewModel) {
    val list by vm.visibleNodes.collectAsState()
    val all by vm.nodes.collectAsState()
    val q by vm.query.collectAsState()
    val filter by vm.filterProto.collectAsState()
    val selected by vm.selected.collectAsState()
    val testing by vm.testing.collectAsState()
    val protos = remember(all) { all.map { it.proto }.distinct().sorted() }

    Column(Modifier.fillMaxSize()) {
        SectionHeader("节点", "共 ${all.size} 个 · 筛选后 ${list.size} 个")
        OutlinedTextField(
            value = q,
            onValueChange = { vm.query.value = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            placeholder = { Text("搜索名称 / 地址 / 分组") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ProtoChip("全部", filter == "all") { vm.filterProto.value = "all" }
            protos.forEach { p -> ProtoChip(p.uppercase(), filter == p) { vm.filterProto.value = p } }
            ProtoChip(if (testing) "测速中…" else "快测", false) { vm.testAll(true) }
            ProtoChip(if (testing) "…" else "真测", false) { vm.testAll(false) }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(list, key = { it.id }) { n ->
                NodeCard(n, n.id == selected?.id, { vm.select(n) }, { vm.testOne(n.id) })
            }
            if (list.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "暂无节点\n到「订阅」页更新或添加订阅链接",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProtoChip(label: String, active: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = active,
        onClick = onClick,
        label = { Text(label, fontSize = 12.sp) },
        shape = RoundedCornerShape(12.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary,
            selectedLabelColor = Color.White,
        ),
    )
}

@Composable
private fun NodeCard(n: Node, active: Boolean, onSelect: () -> Unit, onPing: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable { onSelect() },
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
            else MaterialTheme.colorScheme.surface
        ),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ProtoBadge(n.proto, 40)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        n.name,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (active) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
                Text(
                    n.endpoint + if (n.group.isNotBlank()) " · ${n.group}" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LatencyPill(n.latency)
            IconButton(onClick = onPing, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Speed, "测速", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ProtoBadge(proto: String, size: Int) {
    val color = when (proto.lowercase()) {
        "vmess" -> Color(0xFF5B6CFF)
        "vless" -> Color(0xFF00A3FF)
        "trojan" -> Color(0xFF8B5CF6)
        "ss", "ssr" -> Color(0xFF00C389)
        "hysteria2" -> Color(0xFFFF8A3D)
        "tuic" -> Color(0xFFFF5C8A)
        else -> Color(0xFF7A8699)
    }
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size / 3).dp)).background(color.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(proto.take(2).uppercase(), color = color, fontWeight = FontWeight.Bold, fontSize = (size / 3.6).sp)
    }
}

@Composable
private fun LatencyPill(ms: Int) {
    val (text, color) = when {
        ms > 0 && ms < 200 -> "$ms" to MaterialTheme.colorScheme.secondary
        ms > 0 -> "$ms" to Color(0xFFFFA53D)
        ms == -2 -> "超时" to MaterialTheme.colorScheme.error
        ms == -1 -> "—" to MaterialTheme.colorScheme.onSurfaceVariant
        else -> "—" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        Modifier.clip(RoundedCornerShape(9.dp)).background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

// ============================================================ 订阅
@Composable
fun SubsScreen(vm: AppViewModel) {
    val list by vm.sources.collectAsState()
    val updating by vm.updating.collectAsState()
    var showAdd by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("订阅", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "内置源与仓库 dist/ 自动同步 · 支持自定义链接",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { vm.refresh() }, enabled = !updating) {
                if (updating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(Icons.Rounded.Refresh, "刷新全部")
            }
            IconButton(onClick = { showAdd = true }) { Icon(Icons.Rounded.Add, "添加订阅") }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(list, key = { it.id }) { s ->
                SubCard(
                    s,
                    onToggle = { vm.toggleSource(s.id, it) },
                    onRefresh = { vm.refreshOne(s.id) },
                    onDelete = { vm.removeSource(s.id) },
                )
            }
            item {
                Text(
                    "支持格式: 明文链接列表 / base64 / Clash YAML / sing-box / 本仓库 sub.json。\n自定义链接解析失败时会保留原链接并显示原因。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (showAdd) {
        AddSubDialog(
            onDismiss = { showAdd = false },
            onAdd = { name, url ->
                vm.addSource(name, url)
                showAdd = false
            },
        )
    }
}

@Composable
private fun SubCard(s: SubSource, onToggle: (Boolean) -> Unit, onRefresh: () -> Unit, onDelete: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (s.builtin) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier.clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text("内置", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    Text(
                        s.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(checked = s.enabled, onCheckedChange = onToggle)
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${s.count} 个节点 · " + (s.lastUpdated.ifBlank { "未更新" }),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRefresh) { Text("更新", fontSize = 12.sp) }
                if (!s.builtin) {
                    TextButton(onClick = onDelete) {
                        Text("删除", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (s.error.isNotBlank()) {
                Text(
                    "错误: ${s.error}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun AddSubDialog(onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加订阅") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("订阅链接") },
                    placeholder = { Text("https://…") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(name, url) }) { Text("添加并解析") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// ============================================================ 设置
@Composable
fun SettingsScreen(vm: AppViewModel) {
    val auto by vm.autoUpdate.collectAsState()
    val interval by vm.intervalHours.collectAsState()
    val nodes by vm.nodes.collectAsState()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp)) {
                SettingSwitch("自动更新订阅", "后台按间隔拉取全部启用订阅", auto) { vm.setAutoUpdate(it) }
                Spacer(Modifier.height(10.dp))
                Text("更新间隔", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(3, 6, 12, 24).forEach { h ->
                        ProtoChip("${h}h", interval == h) { vm.setInterval(h) }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp)) {
                SettingRow("当前节点数", nodes.size.toString())
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                SettingRow("连接引擎", com.yg.vpnhub.XrayBridge.version() ?: if (com.yg.vpnhub.XrayBridge.available()) "内核已加载" else "未集成 (仅订阅功能)")
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                SettingRow(
                    "测速方式",
                    if (com.yg.vpnhub.Latency.realMode) "真实代理探测 (准, 慢)" else "TCP 端口探测 (快, 不代表能用)"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("本地缓存", modifier = Modifier.weight(1f), fontSize = 14.sp)
                    TextButton(onClick = { vm.clearCache() }) { Text("清空") }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("内置订阅", modifier = Modifier.weight(1f), fontSize = 14.sp)
                    TextButton(onClick = { vm.resetBuiltin() }) { Text("重置") }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp)) {
                Text("关于", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "YG VPN 1.2.0 · 界面参考 Karing\n订阅数据由仓库 Actions 每日采集, 客户端 内置源 + 自定义源 双通道更新。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(30.dp))
    }
}

@Composable
private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SettingRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), fontSize = 14.sp)
        Text(value, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ============================================================ 通用
@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Column(Modifier.padding(16.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
