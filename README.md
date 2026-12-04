# yg-vpn-hub

自用节点聚合 + 订阅分发 + 安卓客户端。

```
crawler/   节点采集 + 真实代理探测(xray socks5 204) (每天 02:00 / 每 6h 由 Actions 跑)
dist/      采集结果: sub.txt(sub.txt 为 base64)、sub.json、clash.yaml、nodes.txt、stats.json
android/   安卓客户端 (Karing 风格界面, Compose)
```

## 客户端

- 界面: 首页(大圆环连接/状态/统计) · 节点(搜索/协议筛选/测速) · 订阅(内置源+自定义) · 设置(更新间隔/缓存)
- 内置订阅: `dist/sub.txt`，多路回退 raw → jsDelivr → clash.yaml → sub.json
- 自定义订阅: 订阅页右上 `+`，填名字和链接即可，保存后立即解析
- 支持的订阅格式: 明文链接列表、base64 列表、Clash / Clash.Meta YAML、sing-box 配置、本仓库 sub.json
- 支持的协议: vmess / vless / trojan / ss / ssr / hysteria2 / tuic
- 后台: WorkManager 按设置的间隔(3/6/12/24h)自动刷新全部启用订阅

## 构建

仓库 Actions 的 `build-apk` 会自动产出 APK 并发布到 Releases(`apk-latest`)。

本地构建:

```bash
cd android && gradle assembleDebug
# 产物: app/build/outputs/apk/debug/app-debug.apk
```

连接引擎(可选): 把 `AndroidLibXrayLite` 编译出的 aar 放进 `android/app/libs/`，
`XrayBridge` 会通过反射自动接管 (未放 aar 时界面与订阅功能正常, 连接会提示未集成内核)。

## 订阅地址

```
https://raw.githubusercontent.com/hpt363160373-rgb/yg-vpn-hub/main/dist/sub.txt
https://raw.githubusercontent.com/hpt363160373-rgb/yg-vpn-hub/main/dist/clash.yaml
https://raw.githubusercontent.com/hpt363160373-rgb/yg-vpn-hub/main/dist/sub.json
```
