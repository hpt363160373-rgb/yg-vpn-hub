package com.yg.vpnhub

import android.util.Log
import java.lang.reflect.Method

/**
 * Xray 内核桥 (libv2ray / AndroidLibXrayLite)。
 * 用反射调用, AAR 缺失时编译照常通过, 运行期提示"未集成内核"。
 * 在 app/build.gradle.kts 取消注释依赖并填版本即可启用隧道。
 */
object XrayBridge {

    private const val TAG = "XrayBridge"
    private var clazz: Class<*>? = null

    private fun find(name: String): Method? =
        clazz?.methods?.firstOrNull { it.name == name }

    fun ensure(): Boolean {
        if (clazz != null) return true
        clazz = runCatching { Class.forName("libv2ray.Libv2ray") }.getOrNull()
        if (clazz == null) {
            Log.w(TAG, "libv2ray 内核未集成: 请在 build.gradle.kts 添加 AndroidLibXrayLite 依赖")
            return false
        }
        runCatching {
            // v2rayNG 初始化: 机型信息传入 (不同版本签名略有差异, 全部 try)
            val m = clazz!!.methods.firstOrNull { it.name == "initExtConfig" } ?: return@runCatching
            val cfg = Class.forName("libv2ray.ExtraConfig")
            val obj = cfg.getDeclaredConstructor().newInstance()
            m.invoke(null, obj)
        }
        return true
    }

    fun available(): Boolean = clazz != null

    /** 启动内核: runXrayFromJSON(json, assetDir) */
    fun startXray(configJson: String, assetDir: String): Boolean {
        if (!ensure()) return false
        val m = find("runXrayFromJSON") ?: find("RunXrayFromJSON") ?: return false.also {
            Log.e(TAG, "内核无 runXrayFromJSON 接口")
        }
        return runCatching {
            m.invoke(null, configJson, assetDir, 2)
            true
        }.getOrElse {
            Log.e(TAG, "startXray: ${it.message}")
            false
        }
    }

    /** 挂载 TUN fd: startVpn(fd, remoteDns, localDns[, bypassList]) */
    fun startVpn(fd: Int, dns: String, localDns: String): Boolean {
        val m = find("startVpn") ?: return false
        return runCatching {
            val args = when (m.parameterTypes.size) {
                3 -> arrayOf(fd, dns, localDns)
                4 -> arrayOf(fd, dns, localDns, null)
                else -> null
            } ?: return false
            m.invoke(null, *args)
            true
        }.getOrElse {
            Log.e(TAG, "startVpn: ${it.message}")
            false
        }
    }

    fun stopVpn() = runCatching { find("stopVpn")?.invoke(null) }
    fun stopXray() = runCatching {
        (find("stopXray") ?: find("StopXray"))?.invoke(null)
    }
}
