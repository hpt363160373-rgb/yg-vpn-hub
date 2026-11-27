# -*- coding: utf-8 -*-
"""离线管线自测: 解析 / 去重 / 改名 / clash 输出 / base64 往返"""
import sys, json, base64
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.path.insert(0, "crawler")
import collect as c

vm = base64.b64encode(json.dumps({
    "v": "2", "ps": "香港 01", "add": "1.2.3.4", "port": "443",
    "id": "aaaa-bbbb", "net": "ws", "path": "/ray", "tls": "tls",
    "sni": "x.com", "aid": "0"}).encode()).decode()

links = [
    "vmess://" + vm,
    "vless://cccc-dddd@5.6.7.8:8443?security=reality&type=tcp&sni=y.com#%E6%97%A5%E6%9C%AC%20A",
    "trojan://pwd@9.9.9.9:443?sni=z.com#US-1",
    "ss://YWVzLTI1Ni1nY206cGFzcw==@8.8.8.8:8388#DE",
    "hysteria2://secret@7.7.7.7:443?insecure=1#SG",
]

nodes = []
for l in links:
    n = c.parse_link(l)
    assert n, "parse fail: " + l
    n["raw"] = l
    n["id"] = c.node_key(n)
    nodes.append(n)
print("parsed:", [(n["proto"], n["server"], n["port"]) for n in nodes])
assert c.node_key(nodes[0]) == c.node_key(dict(nodes[0])), "dedup key unstable"

for i, n in enumerate(nodes, 1):
    n["name"] = c.decorate_name(n["name"], n["proto"], i)
print("names:", [n["name"] for n in nodes])
assert nodes[0]["name"].startswith("\U0001F1ED\U0001F1F0")
assert nodes[1]["name"].startswith("\U0001F1EF\U0001F1F5")

out = c.to_clash(nodes)
assert "proxies:" in out and '"type": "vmess"' in out
print("clash proxies lines:", sum(1 for x in out.splitlines() if x.strip().startswith("- {")))

b64 = c.b64e("\n".join(n["raw"] for n in nodes))
assert c.extract_links(b64) == links, "b64 roundtrip fail"
assert c.extract_links("\n".join(links)) == links, "plain extract fail"
print("ALL PASS")
