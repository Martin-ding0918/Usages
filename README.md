# Usages — AI 订阅额度与余额监控（Android）

面向中国用户的开源 Android AI 订阅额度与余额监控 App，支持 **Kimi Code**（5 小时 / 周 / 月限额）、**DeepSeek**（官方人民币 / 美元余额与充值赠送明细）、**OpenCode（Go / Zen）** 与 **Antigravity（反重力，支持 Google 网页 OAuth 登录）**。

## 下载与安装

前往 [GitHub Releases](https://github.com/Martin-ding0918/Usages/releases/latest) 下载最新的 `Usages-v*-arm64-release.apk`（仅 `arm64-v8a`，约 27 MB，适用于绝大多数现代 64 位 Android 手机，要求 Android 8.0+）。

> 安装完成后可在「设置 → 检查更新」直接获取后续正式版并在应用内流式下载安装。

## 核心特性

- **进程内按需代理（无需开启全局 VPN）**：
  - 不使用系统 `VpnService`，不会顶掉手机上已有的代理软件。
  - GitHub Actions 自动内置 `sing-box` v1.14.6（仅 `arm64-v8a` 精简包），开箱支持 `VLESS`（含 Reality / uTLS）、`VMess`、`Trojan`、`Shadowsocks`、`Hysteria2`、`SOCKS5`、`HTTP`。
  - 支持导入节点 URI、Base64 订阅、Clash/Mihomo YAML 与 sing-box JSON 订阅，保存订阅后可一键刷新与批量测速。
  - 支持按平台/账号分流：**Kimi Code / DeepSeek 默认直连**，**OpenCode / Antigravity 默认走用户节点**（支持绑定任意独享节点，默认节点故障时可自动切换备用节点）。
  - 前台空闲 15 秒自动停止代理内核；后台 `WorkManager` 刷新完成后立即释放，极低耗电。
- **用量趋势、自定义排序、加密备份与双色主题**：
  - 支持「跟随系统 / 浅色 / 深色」主题切换，App、状态栏、导航栏与桌面小组件同步适配。
  - 支持首页自定义排序（置顶 / 上移 / 下移），并与桌面聚合小组件保持一致。
  - 自动记录近 7 天采样历史，提供当前周期消耗速率、耗尽预测与 24 小时 / 7 天历史趋势折线图。
  - 支持使用自定义口令（`PBKDF2-HMAC-SHA256` + `AES-256-GCM`）导出 / 导入 `.usages` 加密备份文件。
- **苹果 Bento 风格桌面小组件与本地提醒**：
  - 提供 Jetpack Glance **2×2 四宫格卡**、**2×2 单账号专注卡** 与 **4×2 宽幅聚合卡**，内置 Kimi / Antigravity / OpenCode / DeepSeek 品牌图标与抗锯齿胶囊进度条，支持自选账号、背景透明度调节（0%–100%）与更新时间角标。
  - 支持切回前台自动静默刷新、可选低优先级静默「通知栏常驻额度简报（带一键刷新按钮）」、按窗口独立去重的低余量预警与额度重置回血提醒。

## 隐私与安全

- **100% 本地运行**：本项目无任何自建后端服务器、无埋点统计、不上传任何用户数据。
- **硬件级加密存储**：所有 API Key、Coding Plan Key 与 OAuth Refresh Token 均通过 **Android Keystore + Google Tink AEAD** 加密存储在本地，且已关闭系统云备份（`allowBackup="false"`）。
- **加密备份安全**：导出的 `.usages` 文件采用 120,000 次迭代 `PBKDF2-HMAC-SHA256` + `AES-256-GCM` 认证加密，请妥善保管自定义口令。

## 自行编译与签名发布（GitHub Actions）

- Fork 仓库后，推送到 `main` 分支会自动执行单元测试、`lintVitalRelease`，并下载 `sing-box` 编译 `arm64-v8a` 的 `Debug` 与 `Release` APK（在 **Actions → Artifacts** 下载）。
- 推送 `v*` 版本标签（例如 `git tag v1.4.1 && git push origin v1.4.1`）会自动创建 GitHub Release 并附带 APK 与对应版本的更新说明。
- 如需构建**已签名的正式版 Release APK**，在仓库 **Settings → Secrets and variables → Actions** 中配置以下 4 个 Secrets（支持带或不带 `RELEASE_` 前缀，未配置时自动降级为未签名 Release）：
  - `KEYSTORE_BASE64`（或 `RELEASE_KEYSTORE_BASE64`）：`.jks` 签名证书的 Base64 字符串（`base64 -w 0 release.jks`）
  - `KEYSTORE_PASSWORD`（或 `RELEASE_KEYSTORE_PASSWORD`）：Keystore 密码
  - `KEY_ALIAS`（或 `RELEASE_KEY_ALIAS`）：Key 别名
  - `KEY_PASSWORD`（或 `RELEASE_KEY_PASSWORD`）：Key 密码

## 免责声明

- 本项目为独立开源的第三方客户端工具，与 Kimi / Moonshot AI、DeepSeek、OpenCode、Google / Antigravity 等服务提供商均无任何官方关联。
- 本项目**不提供任何代理服务器或订阅节点**，内置网络代理核心仅用于在用户主动配置自有节点时完成额度查询请求，请遵守所在地区的法律法规及各平台的服务条款。

## 开源协议与致谢

- 本项目基于 [GNU General Public License v3.0](./LICENSE) 开源。
- 内置代理核心使用开源项目 [SagerNet/sing-box](https://github.com/SagerNet/sing-box)（GPL-3.0）。

## 更新日志

完整版本变更记录请查看 [CHANGELOG.md](./CHANGELOG.md)。
