# Usages — AI 订阅额度与余额监控（Android）

面向中国用户的开源 Android AI 订阅额度与余额监控 App，支持 **Kimi Code**（5 小时 / 周 / 月限额）、**DeepSeek**（官方人民币 / 美元余额与充值赠送明细）与 **OpenCode（Go / Zen）**。所有平台均通过当前网络直接查询，不包含代理、节点或 VPN 功能。

## 下载与安装

前往 [GitHub Releases](https://github.com/Martin-ding0918/Usages/releases/latest) 下载最新的 `Usages-v*-universal-release.apk`，适用于 Android 8.0+ 设备。

> 安装完成后可在首页右上角进入「设置 → 检查更新」，直接获取后续正式版并在应用内下载安装。

## 核心特性

- **纯直连额度查询**：
  - Kimi Code、DeepSeek、OpenCode 统一使用直连请求，不启动代理内核，也不需要配置节点。
  - 支持切回前台自动静默刷新、后台定时刷新与手动下拉刷新。
  - 应用内检查更新与 APK 下载同样使用直连。
- **用量趋势、自定义排序、加密备份与双色主题**：
  - 支持「跟随系统 / 浅色 / 深色」主题切换，App、状态栏、导航栏与桌面小组件同步适配。
  - 支持首页自定义排序，并与桌面聚合小组件保持一致。
  - 自动记录近 7 天采样历史，提供当前周期消耗速率、耗尽预测与 24 小时 / 7 天历史趋势折线图。
  - 支持使用自定义口令（`PBKDF2-HMAC-SHA256` + `AES-256-GCM`）导出 / 导入 `.usages` 加密备份文件。
  - 旧版备份可继续导入，其中反重力账号、代理节点与订阅会被忽略，其余受支持账号正常恢复。
- **苹果 Bento 风格桌面小组件与本地提醒**：
  - 提供 Jetpack Glance **2×2 四宫格卡**、**2×2 单账号专注卡** 与 **4×2 宽幅聚合卡**，内置 Kimi / OpenCode / DeepSeek 品牌图标与抗锯齿胶囊进度条，支持自选账号、背景透明度调节（0%–100%）与更新时间角标。
  - 支持可选低优先级静默「通知栏常驻额度简报（带一键刷新按钮）」、按窗口独立去重的低余量预警与额度重置回血提醒，通知栏简报默认关闭。
- **单页轻量导航**：首页集中展示额度，右上角进入设置，无常驻底部导航栏。

## 隐私与安全

- **100% 本地运行**：本项目无任何自建后端服务器、无埋点统计、不上传任何用户数据。
- **硬件级加密存储**：所有 API Key、Coding Plan Key 与访问 Token 均通过 **Android Keystore + Google Tink AEAD** 加密存储在本地，且已关闭系统云备份（`allowBackup="false"`）。
- **加密备份安全**：导出的 `.usages` 文件采用 120,000 次迭代 `PBKDF2-HMAC-SHA256` + `AES-256-GCM` 认证加密，请妥善保管自定义口令。

## 自行编译与签名发布（GitHub Actions）

- Fork 仓库后，推送到 `main` 分支会自动执行单元测试、`lintVitalRelease`，并编译通用 `Debug` 与 `Release` APK（在 **Actions → Artifacts** 下载）。
- 推送 `v*` 版本标签（例如 `git tag v1.5.1 && git push origin v1.5.1`）会自动创建 GitHub Release 并附带 APK 与对应版本的更新说明。
- 如需构建**已签名的正式版 Release APK**，在仓库 **Settings → Secrets and variables → Actions** 中配置以下 4 个 Secrets（支持带或不带 `RELEASE_` 前缀，未配置时自动降级为未签名 Release）：
  - `KEYSTORE_BASE64`（或 `RELEASE_KEYSTORE_BASE64`）：`.jks` 签名证书的 Base64 字符串（`base64 -w 0 release.jks`）
  - `KEYSTORE_PASSWORD`（或 `RELEASE_KEYSTORE_PASSWORD`）：Keystore 密码
  - `KEY_ALIAS`（或 `RELEASE_KEY_ALIAS`）：Key 别名
  - `KEY_PASSWORD`（或 `RELEASE_KEY_PASSWORD`）：Key 密码

## 免责声明

本项目为独立开源的第三方客户端工具，与 Kimi / Moonshot AI、DeepSeek、OpenCode 等服务提供商均无任何官方关联。请遵守各平台的服务条款。

## 文档治理

GitHub `main` 是对外文档的唯一权威来源。文档编辑流程、换行符约定和本地运维文件边界见 [文档治理与本地文件边界](docs/DOCUMENTATION-GOVERNANCE.md)。

## 开源协议

本项目基于 [GNU General Public License v3.0](./LICENSE) 开源。

## 更新日志

完整版本变更记录请查看 [CHANGELOG.md](./CHANGELOG.md)。
