package com.yg.vpnhub

import org.json.JSONArray
import org.json.JSONObject

/** Node -> xray 配置 JSON (socks 入口 10808, 供 tun2socks 使用)。 */
object NodeConfigJson {

    fun build(node: Node, socksPort: Int = 10808): String? {
        val out = outbound(node) ?: return null
        return JSONObject()
            .put("log", JSONObject().put("loglevel", "warning"))
            .put(
                "inbounds", JSONArray().put(
                    JSONObject()
                        .put("tag", "socks-in")
                        .put("listen", "127.0.0.1")
                        .put("port", socksPort)
                        .put("protocol", "socks")
                        .put("settings", JSONObject().put("udp", true).put("auth", "noauth"))
                )
            )
            .put("outbounds", JSONArray().put(out))
            .put("dns", JSONObject().put("servers", JSONArray().put("1.1.1.1").put("8.8.8.8")))
            .toString(2)
    }

    private fun outbound(n: Node): JSONObject? {
        val stream = streamSettings(n)
        return when (n.proto) {
            "vmess" -> {
                val user = JSONObject()
                    .put("id", n.uuid).put("alterId", n.alterId)
                    .put("security", n.method.ifBlank { "auto" }).put("level", 8)
                val server = JSONObject()
                    .put("address", n.server).put("port", n.port)
                    .put("users", JSONArray().put(user))
                base("vmess", JSONObject().put("vnext", JSONArray().put(server)), stream)
            }
            "vless" -> {
                val user = JSONObject()
                    .put("id", n.uuid).put("encryption", "none").put("level", 8)
                if (n.flow.isNotBlank()) user.put("flow", n.flow)
                val server = JSONObject()
                    .put("address", n.server).put("port", n.port)
                    .put("users", JSONArray().put(user))
                base("vless", JSONObject().put("vnext", JSONArray().put(server)), stream)
            }
            "trojan" -> {
                val server = JSONObject()
                    .put("address", n.server).put("port", n.port)
                    .put("password", n.password).put("level", 8)
                base("trojan", JSONObject().put("servers", JSONArray().put(server)), stream)
            }
            "ss" -> {
                val settings = JSONObject()
                    .put("address", n.server).put("port", n.port)
                    .put("method", n.method.ifBlank { "aes-256-gcm" })
                    .put("password", n.password)
                base("shadowsocks", settings, null)
            }
            "hysteria2" -> {
                val settings = JSONObject()
                    .put("address", n.server).put("port", n.port)
                    .put("password", n.password)
                base("hysteria2", settings, null)
            }
            "tuic" -> {
                val settings = JSONObject()
                    .put("address", n.server).put("port", n.port)
                    .put("uuid", n.uuid).put("password", n.password)
                base("tuic", settings, null)
            }
            else -> null
        }
    }

    private fun base(proto: String, settings: JSONObject, stream: JSONObject?): JSONObject {
        val o = JSONObject().put("tag", "proxy").put("protocol", proto).put("settings", settings)
        if (stream != null) o.put("streamSettings", stream)
        return o
    }

    private fun streamSettings(n: Node): JSONObject? {
        val net = when (n.network.lowercase()) {
            "http" -> "h2"
            "ws" -> "ws"
            "grpc" -> "grpc"
            "h2" -> "h2"
            "quic" -> "quic"
            else -> "tcp"
        }
        val stream = JSONObject().put("network", net)
        when (net) {
            "ws" -> {
                val ws = JSONObject().put("path", n.path.ifBlank { "/" })
                if (n.host.isNotBlank()) ws.put("headers", JSONObject().put("Host", n.host))
                stream.put("wsSettings", ws)
            }
            "grpc" -> stream.put(
                "grpcSettings",
                JSONObject().put("serviceName", n.path)
            )
            "h2" -> {
                val h2 = JSONObject().put("path", n.path.ifBlank { "/" })
                if (n.host.isNotBlank()) h2.put("host", JSONArray().put(n.host))
                stream.put("httpSettings", h2)
            }
        }
        if (n.tls) {
            stream.put("security", "tls")
            stream.put(
                "tlsSettings", JSONObject()
                    .put("serverName", n.sni.ifBlank { n.server })
                    .put("allowInsecure", n.insecure)
            )
        }
        return stream
    }
}
