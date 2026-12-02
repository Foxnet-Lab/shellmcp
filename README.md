# ShellMCP

An on-device MCP (Model Context Protocol) server that exposes a Shizuku-backed
adb shell to agents running **on the device**. No host computer is required.

- Endpoint: `http://127.0.0.1:5556/mcp` (Streamable HTTP, POST)
- Health check: `http://127.0.0.1:5556/health`
- Shell identity: `uid 2000` (shell / adb-level), via Shizuku

## Tools

| Tool | Purpose |
|---|---|
| `shell_exec` | Run any shell command as uid 2000 (the main workhorse) |
| `file_read` | Read a file (text or base64) |
| `file_write` | Write a file from base64 content |
| `file_list` | `ls -la` a directory |
| `file_delete` | Remove a file/directory |
| `screenshot` | Return a PNG screenshot as MCP image content |
| `ui_dump` | `uiautomator dump` of the current screen |
| `list_packages` | List installed packages |
| `launch_app` | Launch an app by package name |
| `force_stop` | Force-stop an app |
| `install_apk` | `pm install -r` an APK path |
| `device_info` | Basic device properties |
| `input` | Inject tap/text/key/swipe events |

## Setup

1. Install Shizuku (`moe.shizuku.privileged.api`) and start it.
2. Install ShellMCP, open it, and grant Shizuku access when asked.
3. Tap **START MCP**. The status turns green and the button turns red (**STOP MCP**);
   tapping again stops the server and restores **START MCP**.
4. Use **COPY URL** to copy the endpoint.

The lower pane is a live diagnostic log: server start/stop events carry a short
run ID (e.g. `MCP #478dfc25`), and every MCP tool call is logged with its
duration. The log text is selectable (long-press for Copy / Share / Select all),
with **COPY LOGS** and **CLEAR LOGS** buttons above it.

Only `127.0.0.1` is bound, so the endpoint is reachable by on-device agents and
by `adb shell` on the device; it is not exposed on Wi-Fi.

## Building

```bash
./gradlew :app:assembleDebug
```

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`

## Credits

Shell execution layer (`ShizukuProcess`, `AdbShell`) is derived from
[ShellBox](https://github.com/xnet-admin-1/shellbox). MCP transport uses the
official [Kotlin MCP SDK](https://github.com/modelcontextprotocol/kotlin-sdk).

License: MIT
