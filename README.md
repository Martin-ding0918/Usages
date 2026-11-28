# Usages — AI 订阅额度监控（Android）

面向中国用户的 AI 订阅额度余量监控 App，支持 **Kimi Code**、**OpenCode（Go / Zen）** 与 **Antigravity（反重力）**。

## 核心特性

- **进程内按需代理（无需开启全局 VPN）**：
  - 不使用系统 `VpnService`，不会顶掉手机上已有的代理软件。
  - 支持用户导入自己的独享节点（`vless://`、`vmess://`、`trojan://`、`ss://`、`hysteria2://`、`socks5://`、`http://`）或 Base64 订阅链接。
  - 支持按平台分流：**Kimi Code 默认直连**，**OpenCode / Antigravity 默认走用户节点**（且支持单账号绑定独享节点）。
  - 前台空闲 15 秒自动停止代理内核；后台 `WorkManager` 刷新完成后立即释放，极低耗电。
- **本地硬件级加密**：
  - 所有 API Key / Coding Plan Key / OAuth Refresh Token 均通过 **Android Keystore + Google Tink AEAD** 加密存储在本地，关闭系统云备份。
- **桌面小组件与本地提醒**：
  - 提供 Jetpack Glance **2×2 单账号卡** 与 **4×2 多平台聚合卡**。
  - 支持低余量预警（每周期去重不轰炸）与额度重置回血提醒。

## 启用 sing-box 完整协议支持（`libbox.aar`）

默认构建已原生支持直连与 `SOCKS5` / `HTTP` 代理节点。如需启用 `VLESS` / `VMess` / `Trojan` / `Shadowsocks` / `Hysteria2`：

1. 将编译好的 sing-box `libbox.aar` 放入 `app/libs/libbox.aar`。
2. 重新编译或推送代码，GitHub Actions 会自动将 `libbox.aar` 打入 APK。

## 自动编译（GitHub Actions）

每次推送到 `main` 分支，`.github/workflows/android-build.yml` 会自动执行单元测试并编译 `Debug` 与 `Release` APK，可在仓库的 **Actions → Artifacts** 中直接下载安装。
