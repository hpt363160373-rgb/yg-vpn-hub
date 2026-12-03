package com.yg.vpnhub

import android.util.Log
import java.lang.reflect.Proxy

/**
 * Xray 内核桥 (libv2ray.aar / AndroidLibXrayLite v26 新接口)。
 * 全部走反射, aar 缺席时编译照常通过, 运行期明确告知未加载。
 *
 * 新接口: Libv2ray.initCoreEnv(assetDir, key) -> Libv2ray.newCoreController(cb)
 *         -> controller.startLoop(configJson, tunFd) / controller.stopLoop()
 */
object XrayBridge {

    private const val TAG = "XrayBridge"
    private var libClass: Class<*>? = null
    private var controller: Any? = null

    fun ensure(): Boolean {
        if (libClass != null) return true
        libClass = runCatching { Class.forName("libv2ray.Libv2ray") }.getOrNull()
        if (libClass == null) Log.w(TAG, "libv2ray 未加载: 把 libv2ray.aar 放进 app/libs")
        return libClass != null
    }

    fun available(): Boolean = libClass != null || ensure()

    fun version(): String? = runCatching {
        libClass?.getMethod("checkVersionX")?.invoke(null) as? String
    }.getOrNull()

    /** assets 目录用于 geoip.dat / geosite.dat */
    fun initEnv(assetDir: String): Boolean = runCatching {
        libClass?.getMethod("initCoreEnv", String::class.java, String::class.java)
            ?.invoke(null, assetDir, "")
        true
    }.getOrElse {
        Log.w(TAG, "initCoreEnv: ${it.message}")
        false
    }

    private fun callbackProxy(): Any? = runCatching {
        val iface = Class.forName("libv2ray.CoreCallbackHandler")
        Proxy.newProxyInstance(iface.classLoader, arrayOf(iface)) { _, method, _ ->
            when (method.name) {
                "startup", "shutdown", "onEmitStatus" -> 0
                else -> null
            }
        }
    }.getOrNull()

    /** 独立控制器: 每次真实测速用一个, 用完 stopLoop, 不影响主隧道 */
    fun createController(): Any? {
        if (!ensure()) return null
        val iface = runCatching { Class.forName("libv2ray.CoreCallbackHandler") }.getOrNull() ?: return null
        val proxy = callbackProxy() ?: return null
        return runCatching { libClass?.getMethod("newCoreController", iface)?.invoke(null, proxy) }.getOrNull()
    }

    fun startLoop(ctl: Any, configJson: String, tunFd: Int): Boolean {
        val m = runCatching {
            ctl.javaClass.getMethod("startLoop", String::class.java, Int::class.javaPrimitiveType)
        }.getOrNull() ?: return false
        return runCatching { m.invoke(ctl, configJson, tunFd); true }.getOrElse {
            Log.w(TAG, "startLoop: ${it.cause?.message ?: it.message}")
            false
        }
    }

    fun stopLoop(ctl: Any) {
        runCatching { ctl.javaClass.getMethod("stopLoop").invoke(ctl) }
    }

    private fun controller(): Any? {
        controller?.let { return it }
        if (!ensure()) return null
        val iface = runCatching { Class.forName("libv2ray.CoreCallbackHandler") }.getOrNull() ?: return null
        val proxy = callbackProxy() ?: return null
        val ctl = runCatching {
            libClass?.getMethod("newCoreController", iface)?.invoke(null, proxy)
        }.getOrNull()
        controller = ctl
        return ctl
    }

    /** tunFd: VpnService.establish() 的 fd; 传 0 表示不起 TUN */
    fun start(configJson: String, tunFd: Int): Boolean {
        val ctl = controller() ?: return false
        return startLoop(ctl, configJson, tunFd)
    }

    fun stop() {
        val ctl = controller ?: return
        runCatching { ctl.javaClass.getMethod("stopLoop").invoke(ctl) }
            .onFailure { Log.w(TAG, "stopLoop: ${it.message}") }
        controller = null
    }
}
