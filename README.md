# Usages — AI 订阅额度与余额监控（Android）

面向中国用户的 AI 订阅额度与余额监控 App，支持 **Kimi Code**（5 小时 / 周限额）、**DeepSeek**（官方人民币/美元余额与充值/赠送明细）、**OpenCode（Go / Zen）** 与 **Antigravity（反重力，支持 Google 网页 OAuth 登录）**。

## 核心特性

- **进程内按需代理（无需开启全局 VPN）**：
  - 不使用系统 `VpnService`，不会顶掉手机上已有的代理软件。
  - GitHub Actions 自动内置 `sing-box` v1.14.6（仅 `arm64-v8a` 精简包），开箱支持 `VLESS`（含 Reality/uTLS）、`VMess`、`Trojan`、`Shadowsocks`、`Hysteria2`、`SOCKS5`、`HTTP`。
  - 支持导入节点 URI、Base64 订阅、Clash/Mihomo YAML 与 sing-box JSON 订阅，保存订阅后可一键刷新与批量测速。
  - 支持按平台/账号分流：**Kimi Code / DeepSeek 默认直连**，**OpenCode / Antigravity 默认走用户节点**（支持绑定任意独享节点，默认节点故障时可自动切换备用节点）。
  - 前台空闲 15 秒自动停止代理内核；后台 `WorkManager` 刷新完成后立即释放，极低耗电。
- **用量趋势、自定义排序、加密备份与双色主题**：
  - 支持「跟随系统 / 浅色 / 深色」主题切换，App、状态栏、导航栏与桌面小组件同步适配。
  - 支持首页自定义排序（置顶 / 上移 / 下移），并与聚合小组件保持一致。
  - 自动记录近 7 天采样历史，提供当前周期消耗速率、耗尽预测与 24 小时 / 7 天历史趋势折线图。
  - 所有凭证通过 **Android Keystore + Google Tink AEAD** 本地加密存储；支持使用自定义密码（`PBKDF2-HMAC-SHA256` + `AES-256-GCM`）导出/导入 `.usages` 加密备份文件。
- **桌面小组件、新鲜度打磨与应用内直装更新**：
  - 提供苹果 Bento 同心圆角风格的 Jetpack Glance **2×2 四宫格卡**、**2×2 单账号专注卡** 与 **4×2 宽幅聚合卡**，内置 Kimi / Antigravity / OpenCode / DeepSeek 品牌图标与抗锯齿胶囊进度条，支持自选账号、背景透明度调节（0%–100%）与更新时间角标。
  - 支持切回前台自动静默刷新、可选低优先级静默「通知栏常驻额度简报（带一键刷新按钮）」、按窗口独立去重的低余量预警与额度重置回血提醒。
  - 设置页内置 GitHub Releases 检查更新，支持应用内带进度条流式下载（直连失败自动走默认代理节点兜底）并通过 `FileProvider` 直接调起系统安装器。

## 自动编译与正式版签名发布（GitHub Actions）

- 推送到 `main` 分支会自动执行单元测试、`lintVitalRelease`，并内置 `sing-box` 编译 `arm64-v8a` 的 `Debug` 与 `Release` APK（在 **Actions → Artifacts** 下载）。
- 推送 `v*` 版本标签（例如 `git tag v1.3.0 && git push origin v1.3.0`）会自动创建 GitHub Release 并附带 APK。
- 如需构建**已签名的正式版 Release APK**，在仓库 **Settings → Secrets and variables → Actions** 中配置以下 4 个 Secrets（支持带或不带 `RELEASE_` 前缀，未配置时自动降级为未签名 Release）：
  - `KEYSTORE_BASE64`（或 `RELEASE_KEYSTORE_BASE64`）：`.jks` 签名证书的 Base64 字符串（`base64 -w 0 release.jks`）
  - `KEYSTORE_PASSWORD`（或 `RELEASE_KEYSTORE_PASSWORD`）：Keystore 密码
  - `KEY_ALIAS`（或 `RELEASE_KEY_ALIAS`）：Key 别名
  - `KEY_PASSWORD`（或 `RELEASE_KEY_PASSWORD`）：Key 密码

## 更新日志

完整版本变更记录请查看 [CHANGELOG.md](./CHANGELOG.md)。
