# CredSwitcher

**简体中文** | [English](README_EN.md) · [前往 GitHub Releases 下载](https://github.com/LittleMiaoo/CredSwitcher/releases)

一款面向 **Android 14+** 的免 Root 凭据管理切换工具，用于自由切换与管理系统的**通行密钥提供方（Credential Provider）**和**密码自动填充服务（Autofill Service）**。

---

## 为什么做这个 App？

在部分 Android 定制系统（例如国行 HyperOS / MIUI 等）中，系统设置可能隐藏或限制了通行密钥提供方切换、其他提供方开关管理，或者导致通行密钥与自动填充服务指向不一致的应用。

**CredSwitcher** 通过本机无线调试或 Shizuku 获取受限设置读写权限，直接修改系统对应的凭据配置；保存完成后即可断开连接或关闭调试开关，已生效的设置不受影响。

---

## 界面预览

<p align="center">
  <img src="assets/screenshots/zh/01_connect.png" width="23%" alt="无线调试引导连接页" />
  <img src="assets/screenshots/zh/02_switch.png" width="23%" alt="切换主页面" />
  <img src="assets/screenshots/zh/03_sheet.png" width="23%" alt="通行密钥提供方选择面板" />
  <img src="assets/screenshots/zh/04_settings_dark.png" width="23%" alt="深色模式设置页" />
</p>

---

## 主要功能

- **通行密钥提供方管理**
  - 切换系统首选通行密钥提供方（或取消首选，保留其他已启用项）；
  - 在「管理其他提供方」中单独开启或关闭首选以外的提供方；
  - 读取服务声明并标注能力标签（支持通行密钥 / 不支持 / 未知 / 系统自带），兼容如 1Password 等未导出服务组件的管理器。
- **密码填充服务与一键统一**
  - 单独更换系统密码自动填充服务（或设为「无」）；
  - 支持「统一为一个应用」，一键将通行密钥与自动填充同时切到同一款密码管理器。
- **安全保障与可回溯机制**
  - **首次修改前自动备份**：随时可预览当前值与原始备份值的逐项差异，并一键「恢复到使用本 App 之前的设置」；
  - **支持撤销上一次改动**：操作结果就地核对，支持直接撤销；
  - **写前校验与写后核对**：每次写入后自动读回系统设置确认结果；写入失败尝试自动撤回，读回不一致时交由用户选择撤回或接受当前配置。
- **免 Root 双通道连接**
  - **本机无线调试**：内置 6 步时间线引导、mDNS 自动发现与通知栏快速输入配对码（也支持手动输入端口与配对码），无需连接电脑；
  - **Shizuku**：已安装并启动 Shizuku 时，可直接请求授权连接。
- **外观与体验**
  - 支持浅色 / 深色 / 跟随系统主题（Material 3 动态取色），中英双语（跟随系统语言，可在系统「应用语言」中单独指定）；
  - 支持手动检查 GitHub Releases 更新。

---

## 使用要求与注意事项

- **系统要求**：Android 14（API 34）及以上。
- **无线调试**：需要先连接 Wi-Fi，任意网络均可。
- **小米 / HyperOS 提示**：
  - 修改系统凭据设置需要打开开发者选项中的 **「USB 调试（安全设置）」**；App 在写入前会自动检测该开关，未开启时给出提示，并可直接跳转到开发者选项。
  - 若需直接在通知栏输入无线调试配对码，请在系统「设置 → 通知管理 → 通知显示设置」中切为 **“原生样式”**，否则可使用 App 内的手动输入表单（分屏或小窗保持系统配对窗口打开）。
- **关于第三方管理器报错**：如果密码管理器在使用时提示“关联 URL 与 App 不匹配”一类错误，属于该应用自身或网站关联配置问题，切换提供方无法解决。

---

## 下载与反馈

- **发布版本**：[GitHub Releases](https://github.com/LittleMiaoo/CredSwitcher/releases)
- **问题反馈**：[GitHub Issues](https://github.com/LittleMiaoo/CredSwitcher/issues)。反馈时建议附带 App 右上角菜单复制的诊断信息，其中包括机型、系统版本、已安装的密码管理器、当前与备份的设置值和操作记录，不含账号和密码。

---

## 安全与隐私边界

- **不常驻后台**：通道连接仅在前台操作期间保持（应用退到后台超过 30 秒，或前台空闲超过 5 分钟自动断开）。
- **最小命令白名单**：Shizuku UserService 与无线调试 shell 通道仅放行白名单内的 `settings` 凭据设置读写及安全属性只读检查，不执行任意 shell 命令。
- **零静默联网**：仅在用户主动点击「关于 → 检查更新」时请求一次 GitHub Releases API；「复制诊断信息」仅写入本机剪贴板，绝不自动上传。

---

## 本地构建

- **环境要求**：JDK 17、Android SDK（`compileSdk 37.2`，`minSdk 34`，`targetSdk 36`）

```bash
# 构建 Debug 包
./gradlew assembleDebug

# 运行单元测试与 Lint 检查
./gradlew testDebugUnitTest lintDebug

# 构建 Release 包（未签名，输出 CredSwitcher-<version>-unsigned.apk）
./gradlew assembleRelease
```

### 源码模块

```text
app/src/main/java/io/github/littlemiaoo/passkeyswitch/
├── core/      # 凭据设置模型、shell 协议、备份与读写核对引擎、连接会话管理
├── adb/       # 免 Root 无线调试 mDNS 发现、配对前台服务与 Kadb 通道
├── shizuku/   # Shizuku 授权监听、UserService 与通道实现
├── channel/   # 多通道组合调度
├── system/    # 系统服务发现、SharedPreferences 存储、链接与手动更新检查
└── ui/        # Jetpack Compose 双页界面、引导时间线、选择面板与设置/关于页
```

---

## 开源协议与致谢

本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 开源。

感谢以下开源项目与协作支持：
- [Kadb](https://github.com/Flyfish233/kadb)（无线调试 ADB / mDNS 实现）
- [Shizuku](https://github.com/RikkaApps/Shizuku-API)（免 Root 系统能力通道）
- 本项目由作者主导需求设计、代码审查与真机验收，开发过程中与 **Claude、GPT、Gemini** 协作完成代码实现、界面打磨与测试验证。
