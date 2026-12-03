#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
真实连通性探测 —— 起一个 xray-core 实例, 通过它的 socks5 入口请求 204 页面。
TCP 端口能连不代表节点可用 (大量 Cloudflare 假节点), 所以必须走真实代理握手。

用法:
  XRAY_BIN=/path/to/xray python3 crawler/verify.py   # 手动自测
  在 collect.py 里通过 verify_nodes(nodes) 调用

环境变量:
  XRAY_BIN        xray 可执行文件路径, 缺省则自动探测 PATH
  VERIFY_HOST     探测目标主机, 默认 cp.cloudflare.com
  VERIFY_PATH     探测路径, 默认 /generate_204
  VERIFY_TIMEOUT  单节点超时秒, 默认 6
  VERIFY_WORKERS  并发进程数, 默认 8
"""
from __future__ import annotations

import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from urllib.parse import parse_qs, unquote, urlsplit

TEST_HOST = os.environ.get("VERIFY_HOST", "cp.cloudflare.com")
TEST_PATH = os.environ.get("VERIFY_PATH", "/generate_204")
TEST_PORT = int(os.environ.get("VERIFY_PORT", "80"))


def xray_bin() -> str | None:
    p = os.environ.get("XRAY_BIN", "")
    if p and os.path.isfile(p) and os.access(p, os.X_OK):
        return p
    return shutil.which("xray")


def _free_port() -> int:
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    port = s.getsockname()[1]
    s.close()
    return port


def _q(qs, *keys, default=""):
    for k in keys:
        v = qs.get(k)
        if v:
            return v[0]
    return default


# ---------------------------------------------------------------- 出站配置
def _b64d(s: str) -> str:
    import base64
    s = s.strip().replace("-", "+").replace("_", "/")
    s += "=" * (-len(s) % 4)
    try:
        return base64.b64decode(s).decode("utf-8", "ignore")
    except Exception:  # noqa: BLE001
        return ""


def _stream(net: str, host: str, path: str, tls: bool, sni: str) -> dict:
    stream: dict = {"network": net or "tcp"}
    if net == "ws":
        ws = {"path": path or "/"}
        if host:
            ws["headers"] = {"Host": host}
        stream["wsSettings"] = ws
    elif net == "grpc":
        stream["grpcSettings"] = {"serviceName": path or ""}
    if tls:
        stream["security"] = "tls"
        stream["tlsSettings"] = {"serverName": sni or host or "", "allowInsecure": True}
    return stream


def outbound(raw: str, proto: str) -> dict | None:
    """把分享链接转成 xray outbound。不支持的类型返回 None。"""
    try:
        if proto == "vmess":
            o = json.loads(_b64d(raw[len("vmess://"):]))
            server = str(o.get("add", "")).strip()
            port = int(o.get("port", 0) or 0)
            if not server or not port:
                return None
            net = (o.get("net") or "tcp").lower()
            tls = (o.get("tls") or "").lower() in ("tls", "reality")
            user = {
                "id": o.get("id"), "alterId": int(o.get("aid", 0) or 0),
                "security": o.get("scy") or "auto", "level": 8,
            }
            return {
                "tag": "proxy", "protocol": "vmess",
                "settings": {"vnext": [{"address": server, "port": port, "users": [user]}]},
                "streamSettings": _stream(net, o.get("host") or "", o.get("path") or "",
                                          tls, o.get("sni") or ""),
            }
        u = urlsplit(raw)
        host = u.hostname or ""
        port = u.port or 443
        qs = parse_qs(u.query)
        net = _q(qs, "type", default="tcp") or "tcp"
        tls = _q(qs, "security").lower() in ("tls", "reality", "xtls") or proto in ("trojan", "hy2", "hysteria2", "tuic")
        sni = _q(qs, "sni", "peer") or host
        ws_host = _q(qs, "host")
        path = _q(qs, "path") or "/"

        if proto == "vless":
            user = {"id": unquote(u.username or ""), "encryption": "none", "level": 8}
            flow = _q(qs, "flow")
            if flow:
                user["flow"] = flow
            return {
                "tag": "proxy", "protocol": "vless",
                "settings": {"vnext": [{"address": host, "port": port, "users": [user]}]},
                "streamSettings": _stream(net, ws_host, path, tls, sni),
            }
        if proto == "trojan":
            return {
                "tag": "proxy", "protocol": "trojan",
                "settings": {"servers": [{"address": host, "port": port,
                                          "password": unquote(u.username or ""), "level": 8}]},
                "streamSettings": _stream(net, ws_host, path, True, sni),
            }
        if proto == "ss":
            body = raw[len("ss://"):].split("#", 1)[0].split("?", 1)[0]
            if "@" in body:
                ui, _, hp = body.rpartition("@")
                if ":" not in ui:
                    ui = _b64d(ui)
                method, _, pw = ui.partition(":")
                h, _, p = hp.rpartition(":")
                return {
                    "tag": "proxy", "protocol": "shadowsocks",
                    "settings": {"servers": [{"address": h.strip("[]"), "port": int(p),
                                              "method": method, "password": pw}]},
                }
            dec = _b64d(body)
            if "@" not in dec:
                return None
            ui, _, hp = dec.rpartition("@")
            method, _, pw = ui.partition(":")
            h, _, p = hp.rpartition(":")
            return {
                "tag": "proxy", "protocol": "shadowsocks",
                "settings": {"servers": [{"address": h.strip("[]"), "port": int(p),
                                          "method": method, "password": pw}]},
            }
    except Exception:  # noqa: BLE001
        return None
    return None


# ---------------------------------------------------------------- socks 探测
def socks_probe(proxy_port: int, timeout: float) -> int:
    """经 socks5 请求 204, 返回毫秒; 失败返回 -1"""
    t0 = time.perf_counter()
    s = None
    try:
        s = socket.create_connection(("127.0.0.1", proxy_port), timeout=timeout)
        s.settimeout(timeout)
        s.sendall(b"\x05\x01\x00")
        if s.recv(2) != b"\x05\x00":
            return -1
        hb = TEST_HOST.encode()
        s.sendall(b"\x05\x01\x00\x03" + bytes([len(hb)]) + hb + TEST_PORT.to_bytes(2, "big"))
        rep = s.recv(10)
        if len(rep) < 2 or rep[0] != 5 or rep[1] != 0:
            return -1
        req = (f"GET {TEST_PATH} HTTP/1.1\r\nHost: {TEST_HOST}\r\n"
               "User-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n")
        s.sendall(req.encode())
        data = s.recv(96)
        if not data.startswith(b"HTTP/1."):
            return -1
        return max(1, int((time.perf_counter() - t0) * 1000))
    except Exception:  # noqa: BLE001
        return -1
    finally:
        if s is not None:
            try:
                s.close()
            except OSError:
                pass


def verify_one(node: dict, binary: str, timeout: float) -> int:
    ob = outbound(node.get("raw", ""), node.get("proto", ""))
    if not ob:
        return -1
    port = _free_port()
    cfg = {
        "log": {"loglevel": "error"},
        "inbounds": [{
            "port": port, "listen": "127.0.0.1", "protocol": "socks",
            "settings": {"auth": "noauth", "udp": False},
        }],
        "outbounds": [ob],
    }
    with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False, encoding="utf-8") as f:
        json.dump(cfg, f)
        cfg_path = f.name
    proc = None
    try:
        proc = subprocess.Popen(
            [binary, "run", "-c", cfg_path],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        )
        # 等地址端口就绪 (xray 起得很快)
        deadline = time.time() + 1.2
        while time.time() < deadline:
            if proc.poll() is not None:
                return -1
            try:
                with socket.create_connection(("127.0.0.1", port), timeout=0.25):
                    break
            except OSError:
                time.sleep(0.05)
        return socks_probe(port, timeout)
    except Exception:  # noqa: BLE001
        return -1
    finally:
        if proc and proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(timeout=3)
            except subprocess.TimeoutExpired:
                proc.kill()
        try:
            os.unlink(cfg_path)
        except OSError:
            pass


def verify_nodes(nodes: list[dict], timeout: float = 6.0, workers: int = 8,
                 progress=None) -> list[dict]:
    """就地写入 latency (真实毫秒, -1 表示不可用), 返回可用节点列表"""
    binary = xray_bin()
    if not binary:
        raise RuntimeError("找不到 xray 可执行文件 (XRAY_BIN)")
    out: list[dict] = []
    done = 0
    with ThreadPoolExecutor(max_workers=workers) as pool:
        futs = {pool.submit(verify_one, n, binary, timeout): n for n in nodes}
        for fut in as_completed(futs):
            n = futs[fut]
            n["latency"] = int(fut.result())
            done += 1
            if n["latency"] > 0:
                out.append(n)
            if progress and done % 50 == 0:
                progress(done, len(nodes), len(out))
    out.sort(key=lambda x: x["latency"])
    return out


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    samples = [l.strip() for l in sys.stdin if l.strip()]
    nodes = [{"raw": s, "proto": s.split("://", 1)[0].lower()} for s in samples]
    for n in verify_nodes(nodes, workers=4, progress=lambda d, t, o: print(f"  {d}/{t} ok={o}")):
        print(f"OK {n['latency']}ms {n['raw'][:70]}")
