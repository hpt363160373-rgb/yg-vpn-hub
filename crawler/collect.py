#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
YG VPN Hub - 免费订阅采集器
流程: 拉取源 -> 解码订阅 -> 解析节点 -> 去重 -> TCP 测活/测速 -> 排序截断 -> 输出多格式

零第三方依赖(仅标准库), 可直接在 GitHub Actions 的裸 python 上跑。

环境变量:
  SOURCES       源列表文件, 默认 crawler/sources.txt
  OUT_DIR       输出目录, 默认 dist
  MAX_NODES     保留节点上限, 默认 300
  PROBE_TIMEOUT 单节点 TCP 超时秒, 默认 2.5
  PROBE_WORKERS 并发线程, 默认 64
  FETCH_TIMEOUT 拉取单源超时秒, 默认 20
  MAX_PER_HOST  单域名最多保留节点数, 默认 12 (防单源刷屏)
  VERIFY        1=真实代理探测(默认, 需 xray), 0=只测 TCP 端口
  XRAY_BIN      xray 可执行文件, CI 里由 workflow 下载
  VERIFY_WORKERS 真实探测并发进程数, 默认 8
  VERIFY_TIMEOUT 单节点真实探测超时秒, 默认 6
  VERIFY_MAX_MS  只保留真实延迟 <= 该值(毫秒)的节点, 默认 300, 0=不限
"""
from __future__ import annotations

import base64
import binascii
import gzip
import hashlib
import json
import os
import re
import socket
import sys
import threading
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timezone
from urllib.parse import parse_qs, unquote, urlsplit
from urllib.request import Request, urlopen

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
try:
    from verify import verify_nodes  # 真实代理探测
except Exception:  # noqa: BLE001
    verify_nodes = None

UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")

LINK_RE = re.compile(r"(?:vless|vmess|trojan|ss|ssr|hysteria2|hy2|tuic)://[^\s\"'<>\\`]+", re.I)
IP_ONLY = re.compile(r"^(\d{1,3}\.){3}\d{1,3}$")

CST = timezone.utc  # 统一 UTC 落盘, App 侧自行本地化


# ---------------------------------------------------------------- 抓取
def fetch(url: str, timeout: int = 20, retries: int = 2) -> str:
    last = None
    for i in range(retries + 1):
        try:
            req = Request(url, headers={
                "User-Agent": UA,
                "Accept": "*/*",
                "Accept-Encoding": "gzip",
                "Cache-Control": "no-cache",
            })
            with urlopen(req, timeout=timeout) as r:
                data = r.read()
                if (r.headers.get("Content-Encoding") or "").lower() == "gzip":
                    try:
                        data = gzip.decompress(data)
                    except OSError:
                        pass
                return data.decode("utf-8", "ignore")
        except Exception as e:  # noqa: BLE001
            last = e
            time.sleep(1.0 * (i + 1))
    raise RuntimeError(f"{url} -> {type(last).__name__}: {last}")


def b64d(s: str) -> str:
    s = re.sub(r"\s+", "", s or "")
    if not s:
        return ""
    s = s.replace("-", "+").replace("_", "/")
    s += "=" * (-len(s) % 4)
    try:
        return base64.b64decode(s).decode("utf-8", "ignore")
    except (binascii.Error, ValueError):
        return ""


def b64e(s: str) -> str:
    return base64.b64encode(s.encode("utf-8")).decode("ascii")


def extract_links(text: str) -> list[str]:
    """源可能是 base64 订阅、明文列表、HTML 页面, 统一抽出协议链接。"""
    if not text:
        return []
    if "://" not in text:
        dec = b64d(text)
        if dec and "://" in dec:
            text = dec
    out = []
    for m in LINK_RE.finditer(text):
        out.append(m.group(0).replace("&amp;", "&").strip().rstrip(","))
    return out


# ---------------------------------------------------------------- 解析
def _q(qs: dict, *keys, default=""):
    for k in keys:
        v = qs.get(k)
        if v:
            return v[0]
    return default


def parse_vmess(link: str) -> dict | None:
    body = link[len("vmess://"):]
    js = b64d(body)
    if not js:
        return None
    try:
        o = json.loads(js)
    except json.JSONDecodeError:
        return None
    server = str(o.get("add", "")).strip()
    try:
        port = int(str(o.get("port", 0)).strip() or 0)
    except ValueError:
        return None
    if not server or not (0 < port < 65536):
        return None
    net = str(o.get("net", "tcp") or "tcp")
    tls = str(o.get("tls", "")).lower() in ("tls", "reality")
    return {
        "proto": "vmess", "name": str(o.get("ps", "") or ""),
        "server": server, "port": port, "tls": tls,
        "cred": str(o.get("id", "")), "net": net,
    }


def parse_uri(link: str, proto: str) -> dict | None:
    try:
        u = urlsplit(link)
    except ValueError:
        return None
    host = u.hostname
    port = u.port or 443
    if not host or not (0 < port < 65536):
        return None
    qs = parse_qs(u.query)
    tls = _q(qs, "security", "tls").lower() in ("tls", "reality", "xtls") \
        or proto in ("trojan", "hysteria2", "hy2", "tuic")
    name = unquote(u.fragment or "")
    cred = unquote(u.username or "")
    if proto == "trojan":
        cred = cred or ""
    if not cred and proto in ("vless", "trojan", "hysteria2", "hy2", "tuic"):
        return None
    return {
        "proto": "hy2" if proto == "hy2" else proto, "name": name,
        "server": host, "port": port, "tls": tls,
        "cred": cred, "net": _q(qs, "type", default="tcp") or "tcp",
    }


def parse_ss(link: str) -> dict | None:
    body = link[len("ss://"):]
    if "#" in body:
        body, _, frag = body.partition("#")
    else:
        frag = ""
    body = body.split("?", 1)[0]
    if "@" not in body:  # ss://base64(method:pass@host:port)
        dec = b64d(body)
        if "@" not in dec:
            return None
        body = dec
    userinfo, _, hostpart = body.rpartition("@")
    if not hostpart:
        return None
    method, _, password = userinfo.partition(":")
    if not IP_ONLY.match(userinfo.split(":")[0]) and ":" not in userinfo:
        dec = b64d(userinfo)
        if dec:
            method, _, password = dec.partition(":")
    host, _, p = hostpart.rpartition(":")
    host = host.strip("[]")
    try:
        port = int(p)
    except ValueError:
        return None
    if not host or not (0 < port < 65536):
        return None
    return {"proto": "ss", "name": unquote(frag), "server": host, "port": port,
            "tls": False, "cred": f"{method}:{password}", "net": "tcp"}


def parse_link(link: str) -> dict | None:
    low = link.lower()
    try:
        if low.startswith("vmess://"):
            return parse_vmess(link)
        if low.startswith("ss://"):
            return parse_ss(link)
        for p in ("vless", "trojan", "hy2", "hysteria2", "tuic"):
            if low.startswith(p + "://"):
                return parse_uri(link, p)
    except Exception:  # noqa: BLE001
        return None
    return None


# ---------------------------------------------------------------- 展示加工
FLAG_RULES = [
    (("香港", "hk", "hong", "深港", "沪港"), "🇭🇰"),
    (("台湾", "tw", "taiwan", "台北", "新北"), "🇹🇼"),
    (("日本", "jp", "japan", "东京", "大阪", "埼玉"), "🇯🇵"),
    (("新加坡", "sg", "singapore", "狮城"), "🇸🇬"),
    (("美国", "us", "united states", "洛杉矶", "硅谷", "西雅图", "纽约"), "🇺🇸"),
    (("韩国", "kr", "korea", "首尔"), "🇰🇷"),
    (("英国", "uk", "gb", "britain", "伦敦"), "🇬🇧"),
    (("德国", "de", "germany", "法兰克福"), "🇩🇪"),
    (("法国", "fr", "france", "巴黎"), "🇫🇷"),
    (("荷兰", "nl", "netherlands", "阿姆斯特丹"), "🇳🇱"),
    (("俄罗斯", "ru", "russia", "莫斯科"), "🇷🇺"),
    (("土耳其", "tr", "turkey"), "🇹🇷"),
    (("印度", "in", "india", "孟买"), "🇮🇳"),
    (("越南", "vn", "vietnam"), "🇻🇳"),
    (("马来", "my", "malaysia", "吉隆坡"), "🇲🇾"),
    (("泰国", "th", "thailand", "曼谷"), "🇹🇭"),
    (("加拿大", "ca", "canada", "多伦多"), "🇨🇦"),
    (("澳大利亚", "au", "sydney", "悉尼"), "🇦🇺"),
    (("巴西", "br", "brazil"), "🇧🇷"),
    (("阿联酋", "ae", "dubai", "迪拜"), "🇦🇪"),
    (("阿根廷", "ar", "argentina"), "🇦🇷"),
]


def decorate_name(name: str, proto: str, idx: int) -> str:
    base = (name or "").strip() or f"{proto.upper()}-{idx:03d}"
    for keys, flag in FLAG_RULES:
        low = base.lower()
        if any(k in low for k in keys):
            return f"{flag} {base}"[:48]
    return f"🏴 {base}"[:48]


def node_key(n: dict) -> str:
    raw = f"{n['proto']}|{n['server'].lower()}|{n['port']}|{n['cred']}"
    return hashlib.sha1(raw.encode()).hexdigest()[:12]


# ---------------------------------------------------------------- 测速
_probe_sem = threading.Semaphore(1)


def probe(host: str, port: int, timeout: float) -> int:
    try:
        t0 = time.perf_counter()
        with socket.create_connection((host, int(port)), timeout=timeout):
            return max(1, int((time.perf_counter() - t0) * 1000))
    except Exception:  # noqa: BLE001
        return -1


# ---------------------------------------------------------------- 输出
def to_clash(nodes: list[dict]) -> str:
    proxies = []
    for n in nodes:
        p = n["raw"]
        kind = n["proto"]
        try:
            if kind == "vmess":
                o = json.loads(b64d(p[len("vmess://"):]))
                item = {
                    "name": n["name"], "type": "vmess", "server": o.get("add"),
                    "port": int(o.get("port", 0)), "uuid": o.get("id"),
                    "alterId": int(o.get("aid", 0) or 0),
                    "cipher": o.get("scy") or "auto", "udp": True,
                }
                net = (o.get("net") or "tcp").lower()
                if net in ("ws", "grpc", "h2", "http"):
                    item["network"] = net
                    if net == "ws":
                        item["ws-opts"] = {"path": o.get("path") or "/",
                                           "headers": {"Host": o.get("host") or o.get("add")}}
                if (o.get("tls") or "").lower() in ("tls", "reality"):
                    item["tls"] = True
                    if o.get("sni"):
                        item["servername"] = o["sni"]
            elif kind == "vless":
                u = urlsplit(p)
                qs = parse_qs(u.query)
                item = {"name": n["name"], "type": "vless", "server": u.hostname,
                        "port": u.port or 443, "uuid": unquote(u.username or ""),
                        "udp": True, "network": _q(qs, "type", default="tcp")}
                if n["tls"]:
                    item["tls"] = True
                    item["servername"] = _q(qs, "sni", "peer") or u.hostname
                if _q(qs, "type") == "ws":
                    item["ws-opts"] = {"path": _q(qs, "path", default="/"),
                                       "headers": {"Host": _q(qs, "host") or u.hostname}}
            elif kind == "trojan":
                u = urlsplit(p)
                qs = parse_qs(u.query)
                item = {"name": n["name"], "type": "trojan", "server": u.hostname,
                        "port": u.port or 443, "password": unquote(u.username or ""),
                        "udp": True, "sni": _q(qs, "sni", "peer") or u.hostname,
                        "skip-cert-verify": True}
            elif kind == "ss":
                method, _, pw = n["cred"].partition(":")
                item = {"name": n["name"], "type": "ss", "server": n["server"],
                        "port": n["port"], "cipher": method, "password": pw, "udp": True}
            else:
                continue
            proxies.append(item)
        except Exception:  # noqa: BLE001
            continue

    lines = [
        "# YG VPN Hub 自动生成, 请勿手改",
        "mixed-port: 7890",
        "allow-lan: false",
        "mode: rule",
        "log-level: warning",
        "proxies:",
    ]
    for item in proxies:
        body = json.dumps(item, ensure_ascii=False)
        lines.append(f"  - {body}")
    lines += [
        "proxy-groups:",
        "  - name: PROXY",
        "    type: select",
        "    proxies: [自动选择]",
        "  - name: 自动选择",
        "    type: url-test",
        "    url: http://www.gstatic.com/generate_204",
        "    interval: 300",
        "    tolerance: 80",
        "    proxies: [" + ", ".join(f'"{p["name"]}"' for p in proxies[:80]) + "]",
        "rules:",
        "  - GEOIP,CN,DIRECT",
        "  - MATCH,PROXY",
    ]
    return "\n".join(lines) + "\n"


def main() -> int:
    for s in (sys.stdout, sys.stderr):
        try:
            s.reconfigure(encoding="utf-8", errors="replace")
        except (AttributeError, ValueError):
            pass
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    sources_file = os.environ.get("SOURCES", os.path.join(root, "crawler", "sources.txt"))
    out_dir = os.environ.get("OUT_DIR", os.path.join(root, "dist"))
    max_nodes = int(os.environ.get("MAX_NODES", "300"))
    probe_timeout = float(os.environ.get("PROBE_TIMEOUT", "2.5"))
    workers = int(os.environ.get("PROBE_WORKERS", "64"))
    fetch_timeout = int(os.environ.get("FETCH_TIMEOUT", "20"))
    max_per_host = int(os.environ.get("MAX_PER_HOST", "12"))
    os.makedirs(out_dir, exist_ok=True)

    sources: list[tuple[str, str]] = []
    with open(sources_file, encoding="utf-8") as f:
        for line in f:
            line = line.strip().lstrip("\ufeff").strip()
            if not line or line.startswith("#"):
                continue
            if "|" in line:
                name, url = line.split("|", 1)
            else:
                name, url = (urlsplit(line).netloc or "source"), line
            sources.append((name.strip(), url.strip()))

    print(f"[*] 源 {len(sources)} 个, 输出 {out_dir}")

    raw_links: list[str] = []
    ok_sources = 0
    for i, (name, url) in enumerate(sources, 1):
        try:
            text = fetch(url, timeout=fetch_timeout)
            links = extract_links(text)
            raw_links.extend(links)
            if links:
                ok_sources += 1
            print(f"  [{i}/{len(sources)}] {name}: {len(links)} 条")
        except Exception as e:  # noqa: BLE001
            print(f"  [{i}/{len(sources)}] {name}: 失败 {e}", file=sys.stderr)

    # 解析 + 去重
    seen: set[str] = set()
    nodes: list[dict] = []
    for link in raw_links:
        n = parse_link(link)
        if not n:
            continue
        key = node_key(n)
        if key in seen:
            continue
        seen.add(key)
        n["id"] = key
        n["raw"] = link
        nodes.append(n)

    print(f"[*] 去重后节点 {len(nodes)} 条 (来自 {ok_sources} 个有效源)")
    if not nodes:
        print("[!] 没有采到节点, 保留上一次结果, 退出码 0 避免误报")
        return 0

    # 同一出口主机限流, 保证多样性
    per_host: dict[str, int] = {}
    picked: list[dict] = []
    for n in nodes:
        h = n["server"].lower()
        if per_host.get(h, 0) >= max_per_host:
            continue
        per_host[h] = per_host.get(h, 0) + 1
        picked.append(n)
    nodes = picked
    print(f"[*] 主机限流后 {len(nodes)} 条, 开始测活 (并发 {workers}, 超时 {probe_timeout}s)")

    t0 = time.time()
    verify_on = os.environ.get("VERIFY", "1") == "1" and verify_nodes is not None
    if verify_on:
        print(f"[*] 真实代理探测 (xray, 并发 {os.environ.get('VERIFY_WORKERS','8')}, "
              f"超时 {os.environ.get('VERIFY_TIMEOUT','6')}s), 只保留能真正连通的节点")
        try:
            alive = verify_nodes(
                nodes,
                timeout=float(os.environ.get("VERIFY_TIMEOUT", "6")),
                workers=int(os.environ.get("VERIFY_WORKERS", "8")),
                progress=lambda d, t, o: print(f"    探测 {d}/{t}  可用 {o}  {time.time()-t0:.0f}s"),
            )
            max_ms = int(os.environ.get("VERIFY_MAX_MS", "300"))
            if max_ms > 0:
                before = len(alive)
                alive = [n for n in alive if 0 < n["latency"] <= max_ms]
                print(f"[*] 延迟上限 {max_ms}ms: 剔除 {before - len(alive)} 条, 剩余 {len(alive)} 条")
            alive = alive[:max_nodes]
            for n in alive:
                n["verified"] = True
            print(f"[*] 真实可用 {len(alive)} 条, 用时 {time.time()-t0:.0f}s")
            if not alive:
                print("[!] 真实探测 0 条可用, 跳过写出以保留上次订阅")
                return 0
        except Exception as e:  # noqa: BLE001
            print(f"[!] 真实探测失败({e}), 退回 TCP 测活", file=sys.stderr)
            verify_on = False

    if not verify_on:
        with ThreadPoolExecutor(max_workers=workers) as pool:
            futs = {pool.submit(probe, n["server"], n["port"], probe_timeout): n for n in nodes}
            done = 0
            for fut in as_completed(futs):
                n = futs[fut]
                n["latency"] = fut.result()
                done += 1
                if done % 200 == 0:
                    print(f"    探测 {done}/{len(nodes)}  {time.time() - t0:.0f}s")

        alive = sorted([n for n in nodes if n["latency"] > 0], key=lambda x: x["latency"])[:max_nodes]
        print(f"[*] TCP 存活 {len(alive)} 条, 用时 {time.time() - t0:.0f}s")
        if not alive:
            print("[!] 存活 0 条, 跳过写出以保留上次订阅")
            return 0

    for i, n in enumerate(alive, 1):
        n["name"] = decorate_name(n.get("name", ""), n["proto"], i)

    now = datetime.now(CST).strftime("%Y-%m-%dT%H:%M:%SZ")
    plain = "\n".join(n["raw"] for n in alive)

    out_json = {
        "updated": now,
        "count": len(alive),
        "sources_total": len(sources),
        "sources_ok": ok_sources,
        "nodes": [{
            "id": n["id"], "proto": n["proto"], "name": n["name"],
            "server": n["server"], "port": n["port"],
            "latency": n["latency"], "tls": bool(n["tls"]), "raw": n["raw"],
            "verified": bool(n.get("verified", False)),
        } for n in alive],
    }

    with open(os.path.join(out_dir, "sub.json"), "w", encoding="utf-8") as f:
        json.dump(out_json, f, ensure_ascii=False, indent=1)
    with open(os.path.join(out_dir, "sub.txt"), "w", encoding="ascii") as f:
        f.write(b64e(plain))
    with open(os.path.join(out_dir, "nodes.txt"), "w", encoding="utf-8") as f:
        f.write(plain + "\n")
    with open(os.path.join(out_dir, "clash.yaml"), "w", encoding="utf-8") as f:
        f.write(to_clash(alive))

    stats = {k: v for k, v in out_json.items() if k != "nodes"}
    stats["verify_mode"] = "real-proxy" if verify_on else "tcp"
    stats["max_latency_ms"] = int(os.environ.get("VERIFY_MAX_MS", "300"))
    stats["by_proto"] = {p: sum(1 for n in alive if n["proto"] == p)
                         for p in sorted({n["proto"] for n in alive})}
    with open(os.path.join(out_dir, "stats.json"), "w", encoding="utf-8") as f:
        json.dump(stats, f, ensure_ascii=False, indent=1)

    print(f"[✓] 写出 {len(alive)} 条 -> sub.json / sub.txt / nodes.txt / clash.yaml")
    print(f"[✓] {json.dumps(stats, ensure_ascii=False)}")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except KeyboardInterrupt:
        sys.exit(130)
