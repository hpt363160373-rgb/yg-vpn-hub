package com.yg.vpnhub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.net.VpnService
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.io.File

/**
 * 前台 VPN 服务: TUN 建立 -> 交给 Xray 内核 (XrayBridge)。
 * 内核 AAR 未集成时给出提示并安全退出, 不影响订阅浏览功能。
 */
class XrayService : VpnService() {

    companion object {
        private const val TAG = "XrayService"
        const val EXTRA_NODE = "node_json"
        const val ACTION_STOP = "stop"

        @Volatile
        var running: Boolean = false
            private set
        var currentName: String = ""
            private set

        fun start(ctx: Context, node: Node) {
            val i = Intent(ctx, XrayService::class.java).apply {
                putExtra(EXTRA_NODE, org.json.JSONObject(mapOf(
                    "id" to node.id, "proto" to node.proto, "name" to node.name,
                    "server" to node.server, "port" to node.port,
                    "latency" to node.latency, "tls" to node.tls, "raw" to node.raw,
                )).toString())
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, XrayService::class.java).setAction(ACTION_STOP))
        }
    }

    override fun onRevoke() {
        running = false
        super.onRevoke()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            teardown()
            stopSelf()
            return START_NOT_STICKY
        }

        // 先建前台通知 (Android 14 specialUse 要求 startForeground 及时调用)
        startForeground(2, buildNotification("正在建立隧道…"))

        val json = intent?.getStringExtra(EXTRA_NODE) ?: return START_NOT_STICKY.also { teardown() }
        val o = org.json.JSONObject(json)
        val node = Node.fromJson(o)

        val prepare = VpnService.prepare(this)
        if (prepare != null) {
            Toast.makeText(this, "请先在系统弹窗授权 VPN 连接", Toast.LENGTH_LONG).show()
            startActivity(prepare.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            stopSelf()
            return START_NOT_STICKY
        }

        val config = NodeConfigJson.build(node)
        if (config == null) {
            Toast.makeText(this, "该协议暂不支持本机内核 (${node.proto})", Toast.LENGTH_SHORT).show()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!XrayBridge.available()) {
            if (!XrayBridge.ensure()) {
                Toast.makeText(this,
                    "未集成 Xray 内核: 在 app/build.gradle.kts 启用 AndroidLibXrayLite 依赖后重新打包",
                    Toast.LENGTH_LONG).show()
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val assetDir = File(filesDir, "xray").apply { mkdirs() }
        File(filesDir, "config.json").writeText(config)

        if (!XrayBridge.startXray(config, assetDir.absolutePath)) {
            Toast.makeText(this, "Xray 内核启动失败", Toast.LENGTH_SHORT).show()
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val builder = Builder()
                .setSession("YG VPN Hub · ${node.name}")
                .addAddress("10.255.0.2", 30)
                .addDnsServer("1.1.1.1")
                .addDnsServer("8.8.8.8")
            builder.addRoute("0.0.0.0", 0)
            builder.addRoute("::", 0)
            builder.setMtu(1500)
            if (Build.VERSION.SDK_INT >= 28) builder.setBlocking(true)

            val tun = builder.establish()
                ?: throw IllegalStateException("establish() == null")

            val fd = tun.detachFd()
            tunRef = android.os.ParcelFileDescriptor.adoptFd(fd)
            if (!XrayBridge.startVpn(fd, "1.1.1.1", "8.8.8.8")) {
                Log.w(TAG, "startVpn 不可用; 若内核提供其它 TUN 接口请在 XrayBridge 适配")
            }
            running = true
            currentName = node.name
            startForeground(1, buildNotification("已连接 · ${node.name}"))
            refreshState()
            return START_STICKY
        } catch (e: Exception) {
            Log.e(TAG, "tun fail", e)
            Toast.makeText(this, "建立隧道失败: ${e.message}", Toast.LENGTH_SHORT).show()
            teardown()
            stopSelf()
            return START_NOT_STICKY
        }
    }

    private var tunRef: android.os.ParcelFileDescriptor? = null

    private fun teardown() {
        runCatching { XrayBridge.stopVpn() }
        runCatching { XrayBridge.stopXray() }
        runCatching { tunRef?.close() }
        tunRef = null
        running = false
        currentName = ""
        refreshState()
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun refreshState() {
        sendBroadcast(Intent(MainActivity.ACTION_STATE).setPackage(packageName))
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            nm.getNotificationChannel("vpn") == null
        ) {
            nm.createNotificationChannel(
                NotificationChannel("vpn", "VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, "vpn")
            .setContentTitle("YG VPN Hub")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.sym_def_app_icon)
            .setContentIntent(pi)
            .setOngoing(true)
            .addAction(
                NotificationCompat.Action(
                    android.R.drawable.ic_menu_close_clear_cancel, "断开",
                    PendingIntent.getService(
                        this, 1,
                        Intent(this, XrayService::class.java).setAction(ACTION_STOP),
                        PendingIntent.FLAG_IMMUTABLE
                    )
                )
            )
            .build()
    }
}
