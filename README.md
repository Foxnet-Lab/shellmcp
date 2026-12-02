# ShellMCP

<p align="center">
  <img src="docs/icon.png" alt="ShellMCP icon" width="120">
</p>

**An on-device MCP server that gives agents a real adb shell.**

ShellMCP runs as an Android app and exposes a [Model Context Protocol](https://modelcontextprotocol.io/)
endpoint on **loopback only**. Tools execute through [Shizuku](https://shizuku.rikka.app/)
as `uid 2000` (the shell user), so an agent running on the phone gets adb-level
file and command access without a host PC, root, or a USB cable.

<p align="center">
  <img src="docs/screenshot.png" alt="ShellMCP running state and live log" width="360">
</p>

## Highlights

- **Streamable HTTP MCP** at `http://127.0.0.1:5556/mcp` (`POST`), built with the
  official [Kotlin MCP SDK](https://github.com/modelcontextprotocol/kotlin-sdk) and Ktor CIO.
- **13 tools** covering shell execution, file I/O, screenshots, UI dumps, package
  control, and input injection.
- **Shell identity is `uid 2000`** with groups such as `adb`, `shell`, `sdcard_rw`,
  and SELinux context `u:r:shell:s0` (not the app UID).
- **Foreground service** keeps the server alive; the UI shows running state, a
  start/stop toggle, a copyable URL, and a live diagnostic log.
- **Loopback only** - the server never binds to Wi-Fi or LAN interfaces.

## Quick start

1. Install and start **Shizuku** (`moe.shizuku.privileged.api`) on the device.
2. Install ShellMCP and open it.
3. Grant Shizuku access when prompted (needed for the elevated shell).
4. Tap **START MCP**. The status turns green and the button becomes red **STOP MCP**.
5. Tap **COPY URL** to copy `http://127.0.0.1:5556/mcp`, or use the health check:

```text
http://127.0.0.1:5556/health
```

## Connecting a client

### On the device

Point any MCP client that supports Streamable HTTP at:

```text
http://127.0.0.1:5556/mcp
```

### From a host over adb

```bash
adb forward tcp:5556 tcp:5556
```

Then use `http://127.0.0.1:5556/mcp` in the host client, for example:

```json
{
  "mcpServers": {
    "shellmcp": {
      "url": "http://127.0.0.1:5556/mcp"
    }
  }
}
```

> The phone must stay awake/unlocked for UI tools (`screenshot`, `ui_dump`) to be
> useful. The foreground service keeps the process alive; a partial wake lock
> prevents CPU suspension while the server is running.

## Tools

| Tool | Arguments | What it does |
|---|---|---|
| `shell_exec` | `command`, optional `timeout_ms` | Run any command as uid 2000 - the main workhorse |
| `file_read` | `path`, optional `base64` | `cat` a file as text or base64 |
| `file_write` | `path`, `content_base64` | Write a file from base64 content |
| `file_list` | `path` | `ls -la` a directory |
| `file_delete` | `path` | `rm -rf` a path |
| `screenshot` | - | Return a PNG as MCP image content |
| `ui_dump` | - | `uiautomator dump` of the current screen |
| `list_packages` | optional `all` | `pm list packages` (user apps by default) |
| `launch_app` | `package` | Launch a launcher activity via `monkey` |
| `force_stop` | `package` | `am force-stop` |
| `install_apk` | `path` | `pm install -r` an APK visible to the shell user |
| `device_info` | - | Model, brand, Android version, SDK, ABI, serial |
| `input` | `args` | Inject `input` events, e.g. `tap 500 1200`, `text hello` |

Example MCP call:

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "method": "tools/call",
  "params": {
    "name": "shell_exec",
    "arguments": { "command": "id; whoami" }
  }
}
```

## Live log and UI

The lower pane is a live diagnostic log:

- Server start/stop events carry a short **run ID**, e.g. `MCP #478dfc25 starting`,
  `MCP #478dfc25 listening`, `MCP #478dfc25 stopped, releasing engine`.
- Every tool invocation is logged with its duration, e.g. `MCP/I screenshot 626ms`.
- The log is **selectable** (long-press for Copy / Share / Select all), with
  **COPY LOGS** and **CLEAR LOGS** buttons. It buffers the last 200 entries and
  resets when the app process restarts.

The UI is edge-to-edge compliant and targets Android 15+ behavior.

## Architecture

```text
MCP client
    |  Streamable HTTP (POST /mcp), 127.0.0.1:5556
    v
Ktor CIO server  ->  Kotlin MCP SDK Server (tool registry)
    |
    v
AdbShell / ShizukuProcess
    |  IShizukuService.newProcess (AIDL)
    v
sh (uid 2000, u:r:shell:s0)
```

The shell layer is derived from [ShellBox](https://github.com/xnet-admin-1/shellbox).
Shizuku 13.x exposes `newProcess` on the AIDL interface but the published 13.1.5
API facade does not wrap it, so ShellMCP calls the AIDL directly.

## Troubleshooting

| Symptom | Fix |
|---|---|
| `SHIZUKU NOT READY` | Start Shizuku, open ShellMCP, tap **GRANT SHIZUKU** |
| Server won't start / port refused | Another process owns 5556; stop it and tap **START MCP** again |
| Notification not visible | Grant notifications; the service still runs without it |
| Debug build shows 16 KB warning | Debug includes unaligned native libs; use the signed release |
| `screenshot` / `ui_dump` empty | Unlock the screen and ensure the device is awake |

## Building

```bash
./gradlew :app:assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease   # app/build/outputs/apk/release/app-release-unsigned.apk
```

Min SDK 26, compile SDK 36, Kotlin 2.4, AGP 8.7, Gradle 8.13. R8 is disabled in
release builds to preserve reflection targets in the terminal/JNI-derived code.

## Releases

Signed releases are published at
[github.com/xnet-admin-1/shellmcp/releases](https://github.com/xnet-admin-1/shellmcp/releases).
Release APKs are signed with the XNet upload key and 16 KB page aligned.

## Credits

- Shell execution layer derived from [ShellBox](https://github.com/xnet-admin-1/shellbox).
- Protocol layer: official [Kotlin MCP SDK](https://github.com/modelcontextprotocol/kotlin-sdk).
- Elevated shell: [Shizuku](https://shizuku.rikka.app/).

## License

MIT - see [LICENSE](LICENSE).
