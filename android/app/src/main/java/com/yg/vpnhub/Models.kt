package com.yg.vpnhub

import org.json.JSONObject

data class Node(
    val id: String,
    val proto: String,
    val name: String,
    val server: String,
    val port: Int,
    val latency: Int,
    val tls: Boolean,
    val raw: String,
) {
    companion object {
        fun fromJson(o: JSONObject) = Node(
            id = o.optString("id"),
            proto = o.optString("proto"),
            name = o.optString("name"),
            server = o.optString("server"),
            port = o.optInt("port"),
            latency = o.optInt("latency", -1),
            tls = o.optBoolean("tls"),
            raw = o.optString("raw"),
        )
    }
}
