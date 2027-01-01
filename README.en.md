<div align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="88" alt="chromix icon" />
  <h1>chromix</h1>
  <p>An LSPosed module bringing userscripts, Rust-powered ad blocking, and browser enhancements to Google Chrome on Android</p>
  <p>
    <a href="https://github.com/hhhy3/chromix-dsh-bridge/releases"><img src="https://img.shields.io/github/v/release/hhhy3/chromix-dsh-bridge?include_prereleases&style=flat-square&label=Release" alt="Release" /></a>
    <a href="https://github.com/hhhy3/chromix-dsh-bridge/releases"><img src="https://img.shields.io/github/downloads/hhhy3/chromix-dsh-bridge/total?style=flat-square&label=Downloads" alt="Downloads" /></a>
    <a href="https://github.com/hhhy3/chromix-dsh-bridge/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/hhhy3/chromix-dsh-bridge/build.yml?style=flat-square&label=CI" alt="CI" /></a>
    <img src="https://img.shields.io/badge/Android-9%2B%20(arm64--v8a)-3DDC84?style=flat-square" alt="Android 9+" />
    <img src="https://img.shields.io/badge/LSPosed-API%20102-6750A4?style=flat-square" alt="LSPosed API 102" />
    <a href="LICENSE.txt"><img src="https://img.shields.io/github/license/hhhy3/chromix-dsh-bridge?style=flat-square" alt="License" /></a>
  </p>
  <p>
    <a href="README.md">简体中文</a> · <strong>English</strong>
  </p>
  <p>
    <a href="https://github.com/hhhy3/chromix-dsh-bridge/releases">Download APK</a> ·
    <a href="#quick-start">Quick start</a> ·
    <a href="#chrome-compatibility">Chrome builds</a> ·
    <a href="https://github.com/hhhy3/chromix-dsh-bridge/issues">Issues</a>
  </p>
</div>

> This is an independent branch of [sa-yuyu/chromix](https://github.com/sa-yuyu/chromix) that adds the dsh-go-browse-use browser bridge. Its application ID is `io.github.hhhy3.chromix`, so it can coexist with the upstream build; upstream copyright and the GPL-3.0 license remain unchanged.

## Features

- **Userscripts**: Powered by the [Violentmonkey 2.50.0](userscripts/vendor/violentmonkey/src/injected/web) runtime with `.user.js` install preview, local import, syntax-highlighted editor, per-site toggles/exclusions, common GM APIs, page/isolated worlds, and same/cross-origin iframe support.
- **Rust Ad Blocking**: Built-in `adblock-rust` engine for network filtering, query-parameter stripping, CSP injection, cosmetic hiding with an element picker, and [Brave scriptlets](adblock-rust/resources/brave/README.md). Auto-selects regional built-in lists on first setup (EasyList, AdGuard Mobile Ads, trusted-by-default uBlock filters, plus AdGuard Chinese in CN; custom and manual lists supported).
- **Homepage & New Tab Enhancements**: Native Chrome settings integration for opening your homepage on startup (optionally keeping previous tabs) or via the **+** button, showing only manually added shortcuts, and multi-row shortcuts (supports >8 shortcuts on compatible builds).
- **Search Engine Enhancements**: Turn on **Custom search engines** under Chrome Settings → chromix to manage and add custom engines or site searches, quickly switch engines from the address bar, and reset to Chrome's default search engine in one tap (some changes take effect after restarting Chrome).
- **External Downloaders & Network Controls**: Forward web downloads to external managers such as ADM, 1DM, or Aria2, and toggle native **Disable WebRTC** (blocks non-proxied UDP) and **Disable QUIC** (falls back to TCP).
- **Privacy & Incognito Isolation**: Runs entirely locally with zero telemetry. Incognito mode is off by default and can be enabled per feature (ad blocking, userscripts, external downloader) without persisting incognito block counts or module logs.
- **Backup & Restore**: Export userscripts, custom ad rules, and Chrome settings into a ZIP archive with previewable section-level merge or replace restore.

## dsh-go browser bridge

Chromix serves a local RPC endpoint inside Android Chrome for [dsh-go-browse-use](https://github.com/YOUNG-FELIX/dsh-go-browse-use) 1.16+ (B1), so no real Chrome extension support is needed:

1. Open **dsh-go-browse-use** in dsh-go and turn on its **Browser bridge** panel. Pairing and token renewal still use loopback `127.0.0.1:8790`.
2. Chromix pairs automatically when the bridge opens its pairing window, or enter the 6-digit code under **Settings → chromix → Module settings → DSH browser bridge**. Once paired, Chromix listens for local RPC on `127.0.0.1:8791` (Stable) / `8794` (Beta) / `8795` (Dev); every request must carry the same pairing token.
3. Use the existing dsh-go `browser` tool as usual (`tabs`, `text`, `snapshot`, `click`, `fill`, `eval`, `goto`, `shot`, `cookies`, `fetch`, and more). Chromix executes commands directly; the plugin no longer polls for commands. It renews the token automatically before expiry, and opening Chrome after a miss renews it for up to 7 days before re-pairing is required.

`history.search` and `bookmarks.search` are supported as read-only lookups: the former reads Chrome's local history database, the latter reads the newer `AccountBookmarks` file (falling back to `Bookmarks` on older builds). `tab.group` remains unavailable because Android Chrome has no tab-group API; cookie values stay outside the model, screenshots are returned as saved file paths, and outbound results use the dsh-go-browse-use masking rules. Tokens live in Chrome's private settings and traffic stays on loopback.

Wake targets include Chrome Stable, Beta and Dev (`com.android.chrome` / `com.chrome.beta` / `com.chrome.dev`): bridge commands prefer the most recently reported channel, and the last successfully woken channel is remembered when several are installed. The system-server freeform injection only applies to Chrome launches from DSH Go carrying an internal marker. Full adaptation remains based on Chrome Stable.

## Quick start

**Requirements**: Android 9+ (`arm64-v8a`), LSPosed (API 102), and Google Chrome Stable (`com.android.chrome`).

1. Download and install an APK from [Releases](https://github.com/hhhy3/chromix-dsh-bridge/releases) (stable for daily use, pre-release for upcoming features).
2. Enable **chromix** in **LSPosed Manager** with scope limited to **Chrome** (`com.android.chrome`).
3. Force-stop and reopen Chrome, then manage all features under **⋮ → Settings → chromix** (or tap the **site controls** left of the address bar / **⋮** menu for per-site toggles).

> [!IMPORTANT]
> **Ad blocking starts turned off.** Enable the ad filtering switch in **Settings → chromix → Module settings** before use.

> [!WARNING]
> **Before disabling or uninstalling chromix**, turn off any enabled **Disable WebRTC** or **Disable QUIC** overrides under **Module settings → Chrome settings** to restore Chrome’s native defaults.

## Chrome compatibility

chromix dynamically locates and verifies Java and native entry points at runtime (with per-build caches and automatic fallback to regular CDP). Compatibility is maintained for Android Chrome Stable.

The following builds (`arm64-v8a`) have passed device verification:

- `159.0.8154.112`, `159.0.8154.107`, `159.0.8154.80`, `159.0.8154.58`
- `158.0.8127.125`, `158.0.8127.107`

## Limitations & FAQ

<details>
<summary><strong>Userscript compatibility & known limitations</strong></summary>

- On Chrome `159.0.8154.107` / `159.0.8154.112`, new windows retaining `window.opener` may miss `document-start` userscript injection.
- GM storage is capped at **8 MiB** per script (including keys and encoded values).
- Request bodies for XHR and HTTP(S) downloads are capped at **16 MiB**; XHR responses are capped at **64 MiB** for HTTP(S) and **16 MiB** for decoded `data:` URLs.
- Userscript downloads auto-rename on filename conflicts; `prompt` and `overwrite` are unsupported.
- `$websocket` handshake blocking is not supported.

</details>

<details>
<summary><strong>Missing controls, troubleshooting & diagnostic reports</strong></summary>

- **Missing entry or post-update issues**: Confirm your Chrome Stable build and LSPosed scope, then force-stop and reopen Chrome. You can also launch settings from **chromix app home → Module settings** (falls back to a built-in page if Chrome’s settings entry is unavailable).
- **Logs & status**: Check **Hook status**, **Module log**, and **Network request log** (current process only) under **Module settings → Debugging**, or view script output via **Userscripts → ⋮ → Script log**.
- **Filing an issue**: Export a report via **Module log → ⋮ → Export diagnostic report** (or tap **Copy report** on the Hook status page) and attach the timestamp and repro steps on [Issues](https://github.com/hhhy3/chromix-dsh-bridge/issues). Review script logs for private data before sharing.

</details>

<details>
<summary><strong>Building from source & testing</strong></summary>

Requires JDK 21, Android SDK, NDK 27.2.12479018, and the Rust `aarch64-linux-android` target. Regular builds bundle the checked-in [GM runtime](app/src/main/resources/io/github/chromix/userscripts/gm.js) with no Node.js required.

```bash
rustup target add aarch64-linux-android
cargo test --locked --manifest-path adblock-rust/Cargo.toml
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
python3 tools/check_adblock_apk.py app/build/outputs/apk/debug/app-debug.apk
```

After changing [userscripts/](userscripts/) build inputs, [regenerate and check the script](tools/TESTING.md#updating-the-gm-runtime). Run device regressions with [tools/test](tools/test); see [Userscript regression](tools/TESTING.md#userscript-regression) for details.

</details>

## Credits & License

- Built with inspiration and components from [Violentmonkey](https://github.com/violentmonkey/violentmonkey), [Brave / adblock-rust](https://github.com/brave/adblock-rust), and [LSPosed](https://github.com/LSPosed/LSPosed).
- Licensed under the [GNU General Public License v3.0 or later](LICENSE.txt). Third-party notices are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
