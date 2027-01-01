<div align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="88" alt="chromix icon" />
  <h1>chromix</h1>
  <p>为 Android 版 Google Chrome 带来用户脚本、Rust 广告拦截与实用浏览器增强的 LSPosed 模块</p>
  <p>
    <a href="https://github.com/hhhy3/chromix-dsh-bridge/releases"><img src="https://img.shields.io/github/v/release/hhhy3/chromix-dsh-bridge?include_prereleases&style=flat-square&label=Release" alt="Release" /></a>
    <a href="https://github.com/hhhy3/chromix-dsh-bridge/releases"><img src="https://img.shields.io/github/downloads/hhhy3/chromix-dsh-bridge/total?style=flat-square&label=Downloads" alt="Downloads" /></a>
    <a href="https://github.com/hhhy3/chromix-dsh-bridge/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/hhhy3/chromix-dsh-bridge/build.yml?style=flat-square&label=CI" alt="CI" /></a>
    <img src="https://img.shields.io/badge/Android-9%2B%20(arm64--v8a)-3DDC84?style=flat-square" alt="Android 9+" />
    <img src="https://img.shields.io/badge/LSPosed-API%20102-6750A4?style=flat-square" alt="LSPosed API 102" />
    <a href="LICENSE.txt"><img src="https://img.shields.io/github/license/hhhy3/chromix-dsh-bridge?style=flat-square" alt="License" /></a>
  </p>
  <p>
    <strong>简体中文</strong> · <a href="README.en.md">English</a>
  </p>
  <p>
    <a href="https://github.com/hhhy3/chromix-dsh-bridge/releases">下载 APK</a> ·
    <a href="#快速开始">快速开始</a> ·
    <a href="#chrome-版本适配">Chrome 版本</a> ·
    <a href="https://github.com/hhhy3/chromix-dsh-bridge/issues">反馈问题</a>
  </p>
</div>

> 本仓库是 [sa-yuyu/chromix](https://github.com/sa-yuyu/chromix) 的独立分支，在原有功能上集成了 dsh-go-browse-use 浏览器桥接。独立包名为 `io.github.hhhy3.chromix`，可与上游版本并存；上游版权与 GPL-3.0 许可保持不变。

## 核心特性

- **用户脚本**：基于 [Violentmonkey 2.50.0](userscripts/vendor/violentmonkey/src/injected/web) 运行时，支持打开 `.user.js` 链接一键预览安装、本地导入、语法高亮编辑与按站点开关/排除，完整支持常用 GM 接口、页面/隔离环境及同源/跨源 iframe。
- **Rust 广告拦截**：内置 `adblock-rust` 引擎，支持网络请求过滤、移除追踪参数、CSP 注入、元素隐藏与手动选择器，并支持 [Brave Scriptlets](adblock-rust/resources/brave/README.md)；按地区自动配置内置订阅（EasyList、AdGuard Mobile Ads、默认受信任的 uBlock filters，中国大陆额外启用 AdGuard Chinese；支持自定义与手动订阅）。
- **主页与新标签页增强**：无缝融入 Chrome 设置，支持启动时打开主页（可选保留上次标签页）、点按「＋」打开主页、仅显示手动快捷方式以及多行快捷方式（兼容构建支持超过 8 个）。
- **搜索引擎增强**：在 Chrome 设置 → chromix 中开启「自定义搜索引擎」后，可管理并添加自定义搜索引擎与网站搜索、在地址栏快速切换搜索引擎，并一键重置为 Chrome 默认搜索引擎（部分改动需重启 Chrome 生效）。
- **外部下载器与网络控制**：可将网页下载转交 ADM、1DM、Aria2 等外部下载器；提供原生「禁用 WebRTC」（限制未代理 UDP）与「禁用 QUIC」（回退 TCP）。
- **隐私与无痕隔离**：完全本地运行、零遥测与数据上报；无痕模式默认关闭，可按广告拦截、用户脚本、外部下载器分别启用，无痕下的拦截计数与模块日志均不落盘。
- **备份与恢复**：一键导出用户脚本、自定义广告规则与 Chrome 设置为 ZIP，恢复前支持预览并按分区合并或覆盖。

## 与 dsh-go 浏览器桥接

Chromix 在 Android Chrome 进程内提供供 [dsh-go-browse-use](https://github.com/YOUNG-FELIX/dsh-go-browse-use) 1.16+ 直接调用的本地 RPC 服务（B1），不需要 Chrome 支持真实扩展：

1. 在 dsh-go 中安装并打开 **dsh-go-browse-use**，在「浏览器桥接」面板点击「打开桥接」；配对和令牌续期仍通过 `127.0.0.1:8790`。
2. Chromix 会自动配对（桥接面板打开自动配对窗口时），或在 Chrome 的 **设置 → chromix → 模块设置 → DSH 浏览器桥接** 输入 dsh-go 面板显示的 6 位配对码。配对后 Chromix 在 `127.0.0.1:8791`（正式版）/ `8794`（Beta）/ `8795`（Dev）监听本地 RPC，所有请求都要带同一枚配对令牌。
3. 之后直接让 dsh-go 调用原有的 `browser` 工具即可：`tabs`、`text`、`snapshot`、`click`、`fill`、`eval`、`goto`、`shot`、`cookies`、`fetch` 等页面与标签操作都可用。命令由 Chromix 执行，插件不再通过长轮询取命令。令牌到期前 Chromix 会自动轮换；万一错过，打开 Chrome 也会自动续期，超过 7 天宽限才需重新配对。

`history.search`、`bookmarks.search` 已支持只读查询：前者读取 Chrome 本地历史记录数据库，后者读取新版 Chrome 的 `AccountBookmarks`（旧版回退 `Bookmarks`）。`tab.group` 仍不可用，因为 Android Chrome 没有标签组 API；`cookie` 仍只回传元数据，截图会保存为文件路径，页面结果沿用 dsh-go-browse-use 的脱敏规则。桥接令牌只保存在 Chrome 的私有设置中，通信只走本机回环地址。

唤醒目标支持 Chrome 正式版、Beta 和 Dev（`com.android.chrome` / `com.chrome.beta` / `com.chrome.dev`）：处理桥接的命令时会优先打开最近上报的渠道；同时安装多个渠道时，记住上次成功唤醒的渠道。系统框架的小窗注入仅作用于 DSH Go 发起、带内部标记的 Chrome 启动。完整适配仍以稳定版为准。

## 快速开始

**环境要求**：Android 9+（`arm64-v8a`）、LSPosed（API 102）、Google Chrome 稳定版（`com.android.chrome`）。

1. 前往 [Releases](https://github.com/hhhy3/chromix-dsh-bridge/releases) 下载并安装 APK（日常推荐正式版，体验新特性可选 Pre-release）。
2. 在 **LSPosed 管理器** 中启用 **chromix**，作用域仅勾选 **Chrome**（`com.android.chrome`）。
3. 强行停止并重新打开 Chrome，随后在 **⋮ → 设置 → chromix** 管理全部功能；针对当前网页可点击地址栏左侧**网站控件**或右上角 **⋮**。

> [!IMPORTANT]
> **广告拦截默认关闭**。首次使用请前往 **设置 → chromix → 模块设置** 打开广告过滤开关。

> [!WARNING]
> **停用或卸载模块前**，请先在 **模块设置 → Chrome 设置** 中关闭已启用的「禁用 WebRTC」和「禁用 QUIC」，以恢复 Chrome 原生默认网络配置。

## Chrome 版本适配

chromix 在运行时动态定位并校验 Java 与原生入口（按构建隔离缓存，校验失败时自动回退至常规 CDP），仅面向 Android Chrome 稳定版维护适配。

以下版本（`arm64-v8a`）已通过真机验收：

- `159.0.8154.112`、`159.0.8154.107`、`159.0.8154.80`、`159.0.8154.58`
- `158.0.8127.125`、`158.0.8127.107`

## 已知限制与常见问题

<details>
<summary><strong>脚本兼容性与已知限制</strong></summary>

- 在 Chrome `159.0.8154.107` / `159.0.8154.112` 上，保留 `window.opener` 的新窗口可能错过用户脚本的 `document-start` 注入。
- 单脚本 GM 存储上限为 **8 MiB**（含键名和编码后的值）。
- XHR 与 HTTP(S) 下载请求正文上限为 **16 MiB**；XHR 响应上限为 HTTP(S) **64 MiB**、`data:` 解码后 **16 MiB**。
- 脚本下载遇到同名文件时自动重命名，暂不支持 `prompt` 和 `overwrite`。
- 广告过滤暂不支持拦截 WebSocket 握手阶段的 `$websocket` 规则。

</details>

<details>
<summary><strong>找不到入口或更新后异常？如何导出诊断报告？</strong></summary>

- **入口异常**：核对 Chrome 稳定版与 LSPosed 作用域，强行停止并重开 Chrome；也可从 **chromix 应用首页 → 打开模块设置** 进入（Chrome 设置入口不可用时自动回退内置设置页）。
- **查看日志与反馈**：在 **模块设置 → 调试** 查看 **Hook 状态**、**模块日志** 与 **网络请求日志**（仅当前进程有效）；在用户脚本页点击 **⋮ → 脚本日志** 查看脚本输出。
- **提交 Issue**：在 **模块日志 → ⋮ → 导出诊断报告** 预览保存（或在 Hook 状态页点击「复制报告」），附带故障时间与复现步骤前往 [Issues](https://github.com/hhhy3/chromix-dsh-bridge/issues) 反馈；分享脚本日志前请检查隐私信息。

</details>

<details>
<summary><strong>从源码构建与回归测试</strong></summary>

需要 JDK 21、Android SDK、NDK 27.2.12479018 与 Rust `aarch64-linux-android` 目标。常规构建直接打包仓库中的 [GM 运行时](app/src/main/resources/io/github/chromix/userscripts/gm.js)，无需安装 Node.js。

```bash
rustup target add aarch64-linux-android
cargo test --locked --manifest-path adblock-rust/Cargo.toml
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
python3 tools/check_adblock_apk.py app/build/outputs/apk/debug/app-debug.apk
```

修改 [userscripts/](userscripts/) 构建输入后，请按 [GM 运行时更新指南](tools/TESTING.md#updating-the-gm-runtime) 重新生成脚本。真机回归由 [tools/test](tools/test) 驱动，完整范围见 [脚本回归说明](tools/TESTING.md#userscript-regression)。

</details>

## 致谢与开源许可

- 感谢 [Violentmonkey](https://github.com/violentmonkey/violentmonkey)、[Brave / adblock-rust](https://github.com/brave/adblock-rust) 与 [LSPosed](https://github.com/LSPosed/LSPosed) 等优秀开源项目。
- 本项目基于 [GNU General Public License v3.0 or later](LICENSE.txt) 开源，第三方组件及许可声明详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
