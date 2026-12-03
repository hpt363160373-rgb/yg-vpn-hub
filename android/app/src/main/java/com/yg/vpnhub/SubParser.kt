package com.yg.vpnhub

import org.json.JSONObject
import java.net.URLDecoder
import java.util.Base64

/**
 * 订阅文本 -> List<Node>。自动识别:
 *  1. 本仓库 dist/sub.json (nodes[])
 *  2. sing-box config (outbounds[])
 *  3. Clash / Clash.Meta (proxies:)
 *  4. base64 编码的链接列表 (标准/URL-safe, 带或不带 padding)
 *  5. 明文链接列表 (vmess/vless/trojan/ss/ssr/hysteria2/tuic)
 */
object SubParser {

    private val PROXIES_HEAD = Regex("(?m)^\\s*proxies\\s*:")
    private val KV = Regex("^(\\s*)([A-Za-z0-9_.\\-]+):\\s*(.*)$")

    fun parse(body: String, sourceId: String = "", group: String = ""): List<Node> {
        val text = body.trim().removePrefix("\uFEFF").trim()
        if (text.isEmpty()) return emptyList()
        return parseDeep(text, sourceId, group, 0)
            .filter { it.server.isNotBlank() && it.port > 0 }
            .map { if (it.group.isEmpty()) it.copy(group = group) else it }
            .distinctBy { it.id }
    }

    // ---------------------------------------------------------------- 递归/格式判定
    private fun parseDeep(text: String, src: String, grp: String, depth: Int): List<Node> {
        if (depth > 3) return emptyList()

        if (text.startsWith("{")) {
            jsonNodes(text, src, grp)?.let { if (it.isNotEmpty()) return it }
        }
        if (PROXIES_HEAD.containsMatchIn(text)) {
            val n = clashNodes(text, src, grp)
            if (n.isNotEmpty()) return n
        }
        if (!text.contains("://")) {
            val dec = b64(text)
            if (dec != null && (dec.contains("://") || PROXIES_HEAD.containsMatchIn(dec))) {
                val n = parseDeep(dec, src, grp, depth + 1)
                if (n.isNotEmpty()) return n
            }
        }
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val direct = lines.mapNotNull { parseUri(it, src, grp) }
        if (direct.isNotEmpty()) return direct

        // 兜底: 整段 base64 里可能夹换行
        val dec = b64(text)
        if (dec != null && (dec.contains("://") || PROXIES_HEAD.containsMatchIn(dec))) {
            return parseDeep(dec, src, grp, depth + 1)
        }
        return emptyList()
    }

    // ---------------------------------------------------------------- JSON
    private fun jsonNodes(text: String, src: String, grp: String): List<Node>? = runCatching {
        val root = JSONObject(text)
        val out = mutableListOf<Node>()
        root.optJSONArray("nodes")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { j -> hubNode(j, src, grp)?.let(out::add) }
        }
        if (out.isEmpty()) root.optJSONArray("outbounds")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { j -> singboxNode(j, src, grp)?.let(out::add) }
        }
        out
    }.getOrNull()

    private fun hubNode(o: JSONObject, src: String, grp: String): Node? {
        val raw = o.optString("raw")
        if (raw.startsWith("vmess://") || raw.startsWith("vless://") ||
            raw.startsWith("trojan://") || raw.startsWith("ss://") ||
            raw.startsWith("hysteria2://") || raw.startsWith("tuic://")
        ) parseUri(raw, src, grp)?.let { return it }

        val server = o.optString("server"); val port = o.optInt("port")
        if (server.isBlank() || port <= 0) return null
        val proto = o.optString("proto", "vmess").lowercase()
        return Node(
            id = mkId(proto, server, port, o.optString("uuid") + o.optString("password")),
            proto = proto, name = o.optString("name", "$server:$port"),
            server = server, port = port, latency = o.optInt("latency", -1),
            tls = o.optBoolean("tls"), sni = o.optString("sni"),
            network = o.optString("network", "tcp"), path = o.optString("path"),
            host = o.optString("host"), uuid = o.optString("uuid"),
            password = o.optString("password"), method = o.optString("method"),
            raw = raw, sourceId = src, group = o.optString("group", grp),
        )
    }

    private fun singboxNode(o: JSONObject, src: String, grp: String): Node? {
        val type = o.optString("type").lowercase()
        if (type !in setOf("vmess", "vless", "trojan", "shadowsocks", "hysteria2", "tuic")) return null
        val server = o.optString("server"); val port = o.optInt("server_port")
        if (server.isBlank() || port <= 0) return null
        val tls = o.optJSONObject("tls")
        val tr = o.optJSONObject("transport")
        val proto = if (type == "shadowsocks") "ss" else type
        return Node(
            id = mkId(proto, server, port, o.optString("uuid") + o.optString("password")),
            proto = proto, name = o.optString("tag", "$server:$port"),
            server = server, port = port,
            tls = tls?.optBoolean("enabled") == true,
            sni = tls?.optString("server_name").orEmpty(),
            network = tr?.optString("type").orEmpty().ifBlank { "tcp" },
            path = tr?.optString("path").orEmpty(),
            host = tr?.optJSONObject("headers")?.optString("Host").orEmpty(),
            uuid = o.optString("uuid"), password = o.optString("password"),
            method = o.optString("method"), raw = "", sourceId = src, group = grp,
        )
    }

    // ---------------------------------------------------------------- Clash
    private fun clashNodes(text: String, src: String, grp: String): List<Node> {
        val lines = text.lines()
        var baseIndent = -1
        var inProxies = false
        val blocks = mutableListOf<MutableList<String>>()
        var cur: MutableList<String>? = null

        for (raw in lines) {
            val line = raw.trimEnd()
            if (!inProxies) {
                if (PROXIES_HEAD.containsMatchIn(line) && !line.trimStart().startsWith("-")) {
                    baseIndent = line.indexOf("proxies"); inProxies = true
                }
                continue
            }
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            val indent = line.length - line.trimStart().length
            if (indent <= baseIndent) break
            if (line.trimStart().startsWith("-")) {
                cur = mutableListOf(line.trimStart().removePrefix("-").trim())
                blocks.add(cur)
            } else cur?.add(line.trim())
        }
        return blocks.mapNotNull { clashBlock(it, src, grp) }
    }

    private fun clashBlock(block: List<String>, src: String, grp: String): Node? {
        val m = mutableMapOf<String, String>()
        val stack = mutableListOf<Pair<Int, String>>()
        for (line in block) {
            if (line.startsWith("{")) { m.putAll(flowMap(line)); continue }
            val kv = KV.find(line) ?: continue
            val indent = kv.groupValues[1].length
            val key = kv.groupValues[2]
            val value = kv.groupValues[3].trim().trim('"', '\'')
            while (stack.isNotEmpty() && stack.last().first >= indent) stack.removeAt(stack.size - 1)
            val path = (stack.map { it.second } + key).joinToString(".")
            if (value.isEmpty()) stack.add(indent to key) else m[path] = value
        }
        val type = (m["type"] ?: return null).lowercase()
        val server = m["server"] ?: return null
        val port = m["port"]?.trim()?.toIntOrNull() ?: return null
        val proto = when (type) {
            "shadowsocks" -> "ss"
            "hysteria2", "hy2" -> "hysteria2"
            else -> type
        }
        val tls = m["tls"] == "true" || proto in setOf("trojan", "hysteria2", "tuic")
        val sni = m["servername"] ?: m["sni"] ?: m["ws-opts.headers.Host"] ?: m["ws-opts.headers.host"] ?: ""
        return Node(
            id = mkId(proto, server, port, (m["uuid"] ?: "") + (m["password"] ?: "")),
            proto = proto,
            name = (m["name"] ?: "$server:$port").trim('"', '\''),
            server = server, port = port, tls = tls, sni = sni,
            network = m["network"] ?: "tcp",
            path = m["ws-opts.path"] ?: m["grpc-opts.grpc-service-name"] ?: "",
            host = m["ws-opts.headers.Host"] ?: m["ws-opts.headers.host"] ?: "",
            uuid = m["uuid"] ?: "", password = m["password"] ?: "",
            method = if (proto == "ss") m["cipher"] ?: "" else "",
            alterId = m["alterId"]?.toIntOrNull() ?: 0,
            flow = m["flow"] ?: "",
            insecure = m["skip-cert-verify"] == "true",
            raw = "", sourceId = src, group = grp,
        )
    }

    /** flow 风格 {a: 1, b: {c: 2}} -> 扁平 map (b.c) */
    private fun flowMap(s: String): Map<String, String> {
        val body = s.trim().removePrefix("{").removeSuffix("}")
        val parts = mutableListOf<String>()
        val buf = StringBuilder()
        var depth = 0
        var quote: Char? = null
        for (c in body) {
            when {
                quote != null -> { buf.append(c); if (c == quote) quote = null }
                c == '"' || c == '\'' -> { quote = c; buf.append(c) }
                c == '{' || c == '[' -> { depth++; buf.append(c) }
                c == '}' || c == ']' -> { depth--; buf.append(c) }
                c == ',' && depth == 0 -> { parts.add(buf.toString()); buf.clear() }
                else -> buf.append(c)
            }
        }
        if (buf.isNotBlank()) parts.add(buf.toString())

        val out = mutableMapOf<String, String>()
        for (p in parts) {
            val idx = p.indexOf(':')
            if (idx <= 0) continue
            val k = p.substring(0, idx).trim().trim('"', '\'')
            val v = p.substring(idx + 1).trim()
            if (v.startsWith("{")) flowMap(v).forEach { (kk, vv) -> out["$k.$kk"] = vv }
            else out[k] = v.trim('"', '\'')
        }
        return out
    }

    // ---------------------------------------------------------------- 链接
    private fun parseUri(line: String, src: String, grp: String): Node? = runCatching {
        val s = line.trim()
        when {
            s.startsWith("vmess://", true) -> vmess(s, src, grp)
            s.startsWith("vless://", true) -> v2rayLike(s, "vless", src, grp)
            s.startsWith("trojan://", true) -> v2rayLike(s, "trojan", src, grp)
            s.startsWith("ss://", true) -> ss(s, src, grp)
            s.startsWith("ssr://", true) -> ssr(s, src, grp)
            s.startsWith("hysteria2://", true) || s.startsWith("hy2://", true) ||
                s.startsWith("hysteria://", true) -> hysteria(s, src, grp)
            s.startsWith("tuic://", true) -> tuic(s, src, grp)
            else -> null
        }
    }.getOrNull()

    private fun vmess(s: String, src: String, grp: String): Node? {
        val dec = b64(s.substringAfter("://")) ?: return null
        val o = runCatching { JSONObject(dec) }.getOrNull() ?: return null
        val server = o.optString("add")
        val port = o.optString("port").toIntOrNull() ?: return null
        if (server.isBlank()) return null
        val uuid = o.optString("id")
        val net = o.optString("net", "tcp")
        return Node(
            id = mkId("vmess", server, port, uuid),
            proto = "vmess",
            name = o.optString("ps").ifBlank { "$server:$port" },
            server = server, port = port,
            tls = o.optString("tls").equals("tls", true),
            sni = o.optString("sni").ifBlank { o.optString("host") },
            network = net, path = o.optString("path"), host = o.optString("host"),
            uuid = uuid, alterId = o.optString("aid").toIntOrNull() ?: 0,
            method = o.optString("scy", "auto"), raw = s, sourceId = src, group = grp,
        )
    }

    private fun v2rayLike(s: String, proto: String, src: String, grp: String): Node? {
        val body = s.substringAfter("://")
        val name = if (body.contains('#')) dec(body.substringAfter('#')) else ""
        val noFrag = body.substringBefore('#')
        val q = if (noFrag.contains('?')) query(noFrag.substringAfter('?')) else emptyMap()
        val hp = noFrag.substringBefore('?')
        val at = hp.lastIndexOf('@')
        if (at < 0) return null
        val user = dec(hp.substring(0, at))
        val hostPort = hp.substring(at + 1)
        val server = hostPort.substringBeforeLast(':').trim('[', ']')
        val port = hostPort.substringAfterLast(':').toIntOrNull() ?: return null
        if (server.isBlank()) return null
        val sec = q["security"] ?: ""
        val tls = sec == "tls" || sec == "reality" || proto == "trojan"
        val sni = q["sni"] ?: q["peer"] ?: q["host"] ?: ""
        return Node(
            id = mkId(proto, server, port, user),
            proto = proto, name = name.ifBlank { "$server:$port" },
            server = server, port = port, tls = tls,
            sni = sni.ifBlank { if (tls) server else "" },
            network = q["type"] ?: "tcp",
            path = q["path"] ?: q["serviceName"] ?: "",
            host = q["host"] ?: "",
            uuid = if (proto == "vless") user else "",
            password = if (proto == "trojan") user else "",
            flow = q["flow"] ?: "",
            insecure = q["allowInsecure"] == "1" || q["insecure"] == "1",
            raw = s, sourceId = src, group = grp,
        )
    }

    private fun ss(s: String, src: String, grp: String): Node? {
        var body = s.substringAfter("://")
        val name = if (body.contains('#')) dec(body.substringAfter('#')) else ""
        body = body.substringBefore('#').substringBefore('?')
        var method: String; var pass: String; var host: String; val port: Int
        if (body.contains('@')) {
            val at = body.lastIndexOf('@')
            var ui = body.substring(0, at)
            val hp = body.substring(at + 1)
            if (!ui.contains(':')) b64(ui)?.let { ui = it }
            method = ui.substringBefore(':')
            pass = ui.substringAfter(':', "")
            host = hp.substringBeforeLast(':').trim('[', ']')
            port = hp.substringAfterLast(':').toIntOrNull() ?: return null
        } else {
            val decd = b64(body) ?: return null
            val at = decd.lastIndexOf('@')
            if (at < 0) return null
            val ui = decd.substring(0, at)
            val hp = decd.substring(at + 1)
            method = ui.substringBefore(':')
            pass = ui.substringAfter(':', "")
            host = hp.substringBeforeLast(':').trim('[', ']')
            port = hp.substringAfterLast(':').toIntOrNull() ?: return null
        }
        return Node(
            id = mkId("ss", host, port, method + pass),
            proto = "ss", name = name.ifBlank { "$host:$port" },
            server = host, port = port, method = method, password = pass,
            raw = s, sourceId = src, group = grp,
        )
    }

    private fun ssr(s: String, src: String, grp: String): Node? {
        val decd = b64(s.substringAfter("://")) ?: return null
        val main = decd.substringBefore("/?")
        val params = if (decd.contains("/?")) decd.substringAfter("/?") else ""
        val p = main.split(':')
        if (p.size < 6) return null
        val host = p[0]
        val port = p[1].toIntOrNull() ?: return null
        val method = p[3]
        val pass = b64(p[5]).orEmpty()
        val q = if (params.isNotBlank()) query(params) else emptyMap()
        val name = b64(q["remarks"] ?: "").orEmpty()
        return Node(
            id = mkId("ssr", host, port, method + pass),
            proto = "ssr", name = name.ifBlank { "$host:$port" },
            server = host, port = port, method = method, password = pass,
            raw = s, sourceId = src, group = grp,
        )
    }

    private fun hysteria(s: String, src: String, grp: String): Node? {
        val proto = "hysteria2"
        val body = s.substringAfter("://")
        val name = if (body.contains('#')) dec(body.substringAfter('#')) else ""
        val noFrag = body.substringBefore('#')
        val q = if (noFrag.contains('?')) query(noFrag.substringAfter('?')) else emptyMap()
        val hp = noFrag.substringBefore('?')
        val at = hp.lastIndexOf('@')
        val auth = if (at >= 0) dec(hp.substring(0, at)) else ""
        val hostPort = if (at >= 0) hp.substring(at + 1) else hp
        val server = hostPort.substringBeforeLast(':').trim('[', ']')
        val port = hostPort.substringAfterLast(':').toIntOrNull()
            ?: q["port"]?.toIntOrNull() ?: 443
        if (server.isBlank()) return null
        return Node(
            id = mkId(proto, server, port, auth),
            proto = proto, name = name.ifBlank { "$server:$port" },
            server = server, port = port, tls = true,
            sni = q["sni"] ?: q["peer"] ?: server,
            network = "quic", password = auth,
            insecure = q["insecure"] == "1",
            raw = s, sourceId = src, group = grp,
        )
    }

    private fun tuic(s: String, src: String, grp: String): Node? {
        val body = s.substringAfter("://")
        val name = if (body.contains('#')) dec(body.substringAfter('#')) else ""
        val noFrag = body.substringBefore('#')
        val q = if (noFrag.contains('?')) query(noFrag.substringAfter('?')) else emptyMap()
        val hp = noFrag.substringBefore('?')
        val at = hp.lastIndexOf('@')
        if (at < 0) return null
        val user = dec(hp.substring(0, at))
        val hostPort = hp.substring(at + 1)
        val server = hostPort.substringBeforeLast(':').trim('[', ']')
        val port = hostPort.substringAfterLast(':').toIntOrNull() ?: return null
        return Node(
            id = mkId("tuic", server, port, user),
            proto = "tuic", name = name.ifBlank { "$server:$port" },
            server = server, port = port, tls = true,
            sni = q["sni"] ?: server,
            uuid = user.substringBefore(':'), password = user.substringAfter(':', ""),
            network = "quic", raw = s, sourceId = src, group = grp,
        )
    }

    // ---------------------------------------------------------------- 小工具
    private fun mkId(proto: String, server: String, port: Int, secret: String): String =
        "$proto|$server|$port|" + Integer.toHexString((server + port + secret).hashCode())

    private fun dec(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    private fun query(q: String): Map<String, String> =
        q.split('&').mapNotNull { part ->
            val i = part.indexOf('=')
            when {
                i < 0 -> if (part.isBlank()) null else dec(part) to ""
                else -> dec(part.substring(0, i)) to dec(part.substring(i + 1))
            }
        }.toMap()

    fun b64(s: String): String? {
        val cleaned = s.filterNot { it.isWhitespace() }
        if (cleaned.length < 8) return null
        val padded = cleaned + "=".repeat((4 - cleaned.length % 4) % 4)
        for (d in listOf(Base64.getDecoder(), Base64.getUrlDecoder())) {
            val r = runCatching { String(d.decode(padded), Charsets.UTF_8) }.getOrNull()
            if (r != null) return r
        }
        return null
    }
}
