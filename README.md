# YG VPN Hub

免费订阅采集 + Android 客户端 + GitHub 全自动更新。

```
┌──────────────────────┐   每天 02:00 (北京)    ┌─────────────────────┐
│ GitHub Actions 爬虫   │ ────────────────────→ │ dist/sub.json       │──→ App 自动拉取
│ crawler/collect.py   │                        │ dist/sub.txt        │    (打开时 + 每6h)
│ 源列表 sources.txt    │                        │ dist/clash.yaml     │──→ Clash/v2rayNG 备用
└──────────────────────┘                        └─────────────────────┘
```

## 目录

| 路径 | 作用 |
|---|---|
| `crawler/collect.py` | 采集→解析→去重→测活→排序→输出 4 种订阅格式，零第三方依赖 |
| `crawler/sources.txt` | 订阅源列表（`名称\|URL`），想加就加一行 |
| `crawler/selftest.py` | 离线自测（解析/去重/clash 生成） |
| `.github/workflows/collect.yml` | 定时采集，结果提交回 `dist/` |
| `android/` | Android App（订阅同步 / 节点列表 / TCP 测速 / VpnService+Xray 内核桥） |

## 部署（3 步，全自动对接）

1. 把本目录整体推送到你的 GitHub 仓库（main 分支）。
2. **Repository Settings → Actions → General** → Workflow permissions 选 **Read and write permissions**（工作流要回推 `dist/`）。
3. 到 Actions 页手动 Run `collect-sub` 验证一次。此后每天 02:00（北京时间）自动采集 → 自动 push `dist/`。

App 与脚本的对接是全自动的，不需要任何服务端配置：

- 订阅主地址 `https://raw.githubusercontent.com/<用户>/<仓库>/main/dist/sub.json` —— 工作流 push 完即生效，**不依赖 GitHub Pages**。
- Pages 只是可选加速（仓库若开了 Pages，App 自动切备用地址；workflow 里的 `pages` job 没开 Pages 也会跳过，不影响采集）。
- App 侧：`YGApp` 进程启动即挂 `WorkManager` 每 6h 后台刷新；打开界面若缓存超 12h 立刻再拉一次 → 服务器每天更新后，手机当天必然同步到新节点。

唯一要改的代码：`android/app/build.gradle.kts` 顶部两行 `subUser` / `subRepo`。

## App 构建说明

- 内核：取消 `app/build.gradle.kts` 里 `AndroidLibXrayLite` 注释，版本填 jitpack 上最新 release
  （`https://jitpack.io/#torinko/AndroidLibXrayLite`，与 v2rayNG 同源）。
  代码通过反射桥接（`XrayBridge.kt`），**不加 AAR 也能编译**，订阅浏览/测速功能不受影响，只是连不上隧道。
- 如需分流路由（国内直连），把 `geoip.dat` / `geosite.dat` 放入 `app/src/main/assets/`，并在 `NodeConfigJson.build` 的 routing 中启用 geo 规则。
- 真机：minSdk 26，首次点"连接"会弹系统 VPN 授权。

## 订阅输出格式

| 文件 | 用途 |
|---|---|
| `dist/sub.json` | 本 App 专用（含测速延迟/元数据） |
| `dist/sub.txt` | 标准 base64 订阅，可直接喂 v2rayNG / Clash 等 |
| `dist/nodes.txt` | 明文链接列表 |
| `dist/clash.yaml` | Clash Meta 配置（含 url-test 自动选优） |

## App 行为

- 打开即拉最新订阅（raw 主 + Pages 备容灾）；`WorkManager` 每 6 小时静默刷新（可开关），装机后无需打开界面也会按周期更新。
- 服务端每天重测存活/延迟，只下发可用节点，按延迟排序、带国旗名。
- 点击"连接"：链接 → Xray config JSON → 内核 + TUN；断开走前台通知按钮。

## 爬虫调参（环境变量）

`MAX_NODES=300` `PROBE_TIMEOUT=2.5` `PROBE_WORKERS=64` `MAX_PER_HOST=12` `FETCH_TIMEOUT=20`

免费节点存活率低是常态：源建议 15–30 个，脚本自动跳过死源、测活失败时保留上次订阅不误清。

## 本地测试

```
python crawler/selftest.py        # 离线管线自测
python crawler/collect.py         # 真实采集（需能访问 GitHub raw）
```
