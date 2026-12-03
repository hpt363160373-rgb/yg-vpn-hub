package com.yg.vpnhub

import org.json.JSONObject

/** 一个代理节点。所有字段都能从订阅文本解析出来, 也能还原成 xray outbound。 */
data class Node(
    val id: String,
    val proto: String,            // vmess / vless / trojan / ss / ssr / hysteria2 / tuic
    val name: String,
    val server: String,
    val port: Int,
    val latency: Int = -1,        // -1 未测, -2 超时, >0 毫秒
    val tls: Boolean = false,
    val sni: String = "",
    val network: String = "tcp",  // tcp / ws / grpc / h2 / quic
    val path: String = "",
    val host: String = "",
    val uuid: String = "",
    val password: String = "",
    val method: String = "",
    val alterId: Int = 0,
    val flow: String = "",
    val insecure: Boolean = false,
    val raw: String = "",
    val sourceId: String = "",
    val group: String = "",
) {
    val endpoint: String get() = "$server:$port"

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("proto", proto); put("name", name); put("server", server)
        put("port", port); put("latency", latency); put("tls", tls); put("sni", sni)
        put("network", network); put("path", path); put("host", host); put("uuid", uuid)
        put("password", password); put("method", method); put("alterId", alterId)
        put("flow", flow); put("insecure", insecure); put("raw", raw)
        put("sourceId", sourceId); put("group", group)
    }

    companion object {
        fun fromJson(o: JSONObject) = Node(
            id = o.optString("id"),
            proto = o.optString("proto", "vmess"),
            name = o.optString("name"),
            server = o.optString("server"),
            port = o.optInt("port"),
            latency = o.optInt("latency", -1),
            tls = o.optBoolean("tls"),
            sni = o.optString("sni"),
            network = o.optString("network", "tcp"),
            path = o.optString("path"),
            host = o.optString("host"),
            uuid = o.optString("uuid"),
            password = o.optString("password"),
            method = o.optString("method"),
            alterId = o.optInt("alterId", 0),
            flow = o.optString("flow"),
            insecure = o.optBoolean("insecure"),
            raw = o.optString("raw"),
            sourceId = o.optString("sourceId"),
            group = o.optString("group"),
        )
    }
}

/** 一条订阅来源。内置源 builtin=true, 走多路回退地址。 */
data class SubSource(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val builtin: Boolean = false,
    val lastUpdated: String = "",
    val count: Int = 0,
    val error: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("url", url); put("enabled", enabled)
        put("builtin", builtin); put("lastUpdated", lastUpdated)
        put("count", count); put("error", error)
    }

    companion object {
        fun fromJson(o: JSONObject) = SubSource(
            id = o.optString("id"),
            name = o.optString("name"),
            url = o.optString("url"),
            enabled = o.optBoolean("enabled", true),
            builtin = o.optBoolean("builtin"),
            lastUpdated = o.optString("lastUpdated"),
            count = o.optInt("count"),
            error = o.optString("error"),
        )
    }
}
