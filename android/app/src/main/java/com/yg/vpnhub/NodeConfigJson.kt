package com.yg.vpnhub

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Base64

/**
 * Node.raw (协议链接) -> Xray config JSON
 * inbound: socks 127.0.0.1:10808 (供内核侧 tun2socks 使用)
 */
object NodeConfigJson {

    fun build(node: Node): String? = runCatching {
        val out = when (node.proto) {
            "vmess" -> vmess(node.raw)
            "vless" -> vless(node.raw)
            "trojan" -> trojan(node.raw)
            "ss" -> ss(node.raw)
            else -> null
        } ?: return null

        val cfg = JSONObject()
        cfg.put("log", JSONObject().put("loglevel", "warning"))
        cfg.put(
            "inbounds", JSONArray().put(
                JSONObject()
                    .put("port", 10808)
                    .put("protocol", "socks")
                    .put("settings", JSONObject().put("udp", true))
            )
        )
        cfg.put("outbounds", JSONArray().put(out))
        cfg.put(
            "dns", JSONObject().put(
                "servers", JSONArray().put("8.8.8.8").put("1.1.1.1")
            )
        )
        cfg.toString()
    }.getOrNull()

    // ---------------- vmess ----------------
    private fun vmess(link: String): JSONObject? {
        val json = String(Base64.getDecoder().decode(
            link.removePrefix("vmess://").padEnd(
                (link.length - 8 + 3) / 4 * 4, '='
            ).replace('-', '+').replace('_', '/')
        ), Charsets.UTF_8)
        val o = JSONObject(json)
        val user = JSONObject()
            .put("id", o.optString("id"))
            .put("alterId", o.optInt("aid", 0))
            .put("security", o.optString("scy", "auto"))
            .put("level", 8)
        val vnext = JSONObject()
            .put("address", o.optString("add"))
            .put("port", o.optInt("port"))
            .put("users", JSONArray().put(user))
        val settings = JSONObject().put("vnext", JSONArray().put(vnext))
        return outboundCommon("vmess", settings, o.optString("net", "tcp"),
            o.optString("host"), o.optString("path"),
            o.optString("tls") in listOf("tls", "reality"), o.optString("sni"))
    }

    // ---------------- vless ----------------
    private fun vless(link: String): JSONObject? {
        val (uri, q) = splitUri(link) ?: return null
        val uuid = uri.userInfo ?: return null
        val user = JSONObject()
            .put("id", java.net.URLDecoder.decode(uuid, "UTF-8"))
            .put("encryption", q["encryption"] ?: "none")
            .put("level", 8)
        val server = JSONObject()
            .put("address", uri.host)
            .put("port", if (uri.port > 0) uri.port else 443)
            .put("users", JSONArray().put(user))
        val settings = JSONObject().put("vnext", JSONArray().put(server))
        val tlsOn = q["security"] in listOf("tls", "reality")
        return outboundCommon("vless", settings, q["type"] ?: "tcp",
            q["host"], q["path"], tlsOn, q["sni"] ?: q["peer"] ?: uri.host)
    }

    // ---------------- trojan ----------------
    private fun trojan(link: String): JSONObject? {
        val (uri, q) = splitUri(link) ?: return null
        val pass = uri.userInfo ?: return null
        val server = JSONObject()
            .put("address", uri.host)
            .put("port", if (uri.port > 0) uri.port else 443)
            .put("password", java.net.URLDecoder.decode(pass, "UTF-8"))
            .put("level", 8)
        val settings = JSONObject().put("servers", JSONArray().put(server))
        return outboundCommon("trojan", settings, q["type"] ?: "tcp",
            q["host"], q["path"], true, q["sni"] ?: q["peer"] ?: uri.host)
    }

    private fun splitUri(link: String): Pair<URI, Map<String, String>>? {
        val uri = runCatching { URI(link) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        if (host.isBlank()) return null
        val q = uri.query?.split('&')?.mapNotNull {
            val parts = it.split('=', limit = 2)
            if (parts.size == 2) parts[0] to java.net.URLDecoder.decode(parts[1], "UTF-8")
            else null
        }?.toMap() ?: emptyMap()
        return uri to q
    }

    // ---------------- ss ----------------
    private fun ss(link: String): JSONObject? {
        var body = link.removePrefix("ss://")
        val frag = body.substringAfter('#', "")
        body = body.substringBefore('#').substringBefore('?')
        var method = "aes-256-gcm"
        var pass = ""
        var host = ""
        var port = 0
        if (body.contains('@')) {
            val (info, hp) = body.split('@', limit = 2)
            val decoded = runCatching {
                String(
                    Base64.getDecoder().decode(
                        info.padEnd(info.length + (4 - info.length % 4) % 4, '=')
                    ), Charsets.UTF_8
                )
            }.getOrNull()
            val pair = if (!info.contains(':') && decoded?.contains(':') == true) decoded else info
            method = pair.substringBefore(':')
            pass = pair.substringAfter(':')
            host = hp.substringBeforeLast(':')
            port = hp.substringAfterLast(':').toIntOrNull() ?: return null
        } else {
            val dec = String(
                Base64.getDecoder().decode(
                    body.padEnd(body.length + (4 - body.length % 4) % 4, '=')
                ), Charsets.UTF_8
            )
            val info = dec.substringBefore('@')
            val hp = dec.substringAfter('@')
            method = info.substringBefore(':')
            pass = info.substringAfter(':')
            host = hp.substringBeforeLast(':')
            port = hp.substringAfterLast(':').toIntOrNull() ?: return null
        }
        val settings = JSONObject()
            .put("method", method)
            .put("password", pass)
            .put("address", host)
            .put("port", port)
        return JSONObject()
            .put("tag", "proxy")
            .put("protocol", "shadowsocks")
            .put("settings", settings)
            .also { if (frag.isNotEmpty()) it.put("comments", frag) }
    }

    private fun outboundCommon(
        proto: String, settings: JSONObject, network: String,
        host: String?, path: String?, tls: Boolean, sni: String?,
    ): JSONObject {
        val out = JSONObject()
            .put("tag", "proxy")
            .put("protocol", proto)
            .put("settings", settings)
        val stream = JSONObject().put("network", if (network == "http") "h2" else network)
        if (!host.isNullOrBlank()) stream.put(
            "headers", JSONObject().put("Host", host)
        )
        if (!path.isNullOrBlank() && network == "ws") stream.put(
            "headers", ((stream.opt("headers") as? JSONObject) ?: JSONObject())
                .put("Path", path)
        )
        if (tls) stream.put("security", "tls").put(
            "tlsSettings", JSONObject()
                .put("serverName", sni ?: "")
                .put("allowInsecure", true)
        )
        out.put("streamSettings", stream)
        return out
    }
}
