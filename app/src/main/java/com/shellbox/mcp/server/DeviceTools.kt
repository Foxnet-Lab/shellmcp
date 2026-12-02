package com.shellbox.mcp.server

import android.util.Base64
import com.shellbox.mcp.AppLog
import com.shellbox.mcp.shell.AdbShell
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private data class Param(val name: String, val type: String, val description: String)
private fun p(name: String, type: String = "string", description: String = "") = Param(name, type, description)

private fun schema(vararg params: Param) = ToolSchema(
    properties = buildJsonObject {
        params.forEach { param ->
            putJsonObject(param.name) {
                put("type", param.type)
                put("description", param.description.ifBlank { param.name })
            }
        }
    },
    required = params.filter { it.name !in listOf("timeout_ms", "all", "base64") }.map { it.name },
)

private fun CallToolRequest.str(name: String): String? =
    arguments?.get(name)?.jsonPrimitive?.content

private fun CallToolRequest.long(name: String, default: Long): Long =
    arguments?.get(name)?.jsonPrimitive?.content?.toLongOrNull() ?: default

private fun CallToolRequest.bool(name: String, default: Boolean = false): Boolean =
    arguments?.get(name)?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: default

private fun text(value: String) = CallToolResult(content = listOf(TextContent(value)))
private fun error(value: String) = text("Error: $value")

/** Registers a tool and logs every invocation into the app's live log pane. */
private fun Server.tool(
    name: String,
    description: String,
    inputSchema: ToolSchema = ToolSchema(),
    handler: suspend (CallToolRequest) -> CallToolResult,
) {
    addTool(name, description, inputSchema) { req ->
        val started = System.currentTimeMillis()
        try {
            val result = handler(req)
            AppLog.i("MCP", "$name ${System.currentTimeMillis() - started}ms")
            result
        } catch (e: Exception) {
            AppLog.e("MCP", "$name failed: ${e.message}")
            error("${e.message}")
        }
    }
}

fun registerDeviceTools(server: Server) {

    server.tool(
        name = "shell_exec",
        description = "Run any shell command as uid 2000 (adb shell / Shizuku). The main workhorse.",
        inputSchema = schema(p("command", description = "Shell command to execute"), p("timeout_ms", "integer", "Timeout in ms (default 30000)")),
    ) { req ->
        val command = req.str("command") ?: return@tool error("command is required")
        val result = AdbShell.exec(command, req.long("timeout_ms", 30_000))
        text(result.combined)
    }

    server.tool(
        name = "file_read",
        description = "Read a file from the device via the elevated shell.",
        inputSchema = schema(p("path"), p("base64", "boolean", "Return base64 instead of UTF-8 text")),
    ) { req ->
        val path = req.str("path") ?: return@tool error("path is required")
        val result = AdbShell.execArgs(arrayOf("cat", "--", path))
        if (result.error != null) return@tool error(result.error)
        text(
            if (req.bool("base64")) Base64.encodeToString(result.stdout, Base64.NO_WRAP)
            else String(result.stdout, Charsets.UTF_8)
        )
    }

    server.tool(
        name = "file_write",
        description = "Write a file on the device. Content must be base64 encoded.",
        inputSchema = schema(p("path"), p("content_base64", description = "Base64-encoded file contents")),
    ) { req ->
        val path = req.str("path") ?: return@tool error("path is required")
        val encoded = req.str("content_base64") ?: return@tool error("content_base64 is required")
        val bytes = try {
            Base64.decode(encoded, Base64.DEFAULT)
        } catch (e: Exception) {
            return@tool error("invalid base64: ${e.message}")
        }
        val result = AdbShell.execArgs(
            arrayOf("sh", "-c", "base64 -d > \"\$1\"", "sh", path),
            stdin = bytes,
        )
        text(if (result.error != null) result.error else "Wrote ${bytes.size} bytes to $path")
    }

    server.tool(
        name = "file_list",
        description = "List a directory on the device (ls -la).",
        inputSchema = schema(p("path")),
    ) { req ->
        val path = req.str("path") ?: return@tool error("path is required")
        text(AdbShell.exec("ls -la -- '$path'").combined)
    }

    server.tool(
        name = "file_delete",
        description = "Delete a file or directory on the device.",
        inputSchema = schema(p("path")),
    ) { req ->
        val path = req.str("path") ?: return@tool error("path is required")
        val result = AdbShell.execArgs(arrayOf("rm", "-rf", "--", path))
        if (result.error != null) error(result.error) else text("Deleted $path")
    }

    server.tool(
        name = "screenshot",
        description = "Take a screenshot and return it as a PNG image.",
        inputSchema = schema(),
    ) {
        val result = AdbShell.execArgs(arrayOf("screencap", "-p"), timeoutMs = 15_000)
        if (result.error != null) return@tool error(result.error)
        if (result.stdout.isEmpty()) return@tool error("screencap produced no output")
        CallToolResult(
            content = listOf(
                ImageContent(Base64.encodeToString(result.stdout, Base64.NO_WRAP), "image/png"),
            ),
        )
    }

    server.tool(
        name = "ui_dump",
        description = "Dump the current UI hierarchy as XML (uiautomator).",
        inputSchema = schema(),
    ) {
        val path = "/data/local/tmp/shellmcp-window.xml"
        val command = "uiautomator dump $path >/dev/null 2>&1; cat $path"
        text(AdbShell.exec(command, 20_000).combined)
    }

    server.tool(
        name = "list_packages",
        description = "List installed packages.",
        inputSchema = schema(p("all", "boolean", "Include system packages (default: user apps only)")),
    ) { req ->
        text(AdbShell.exec(if (req.bool("all")) "pm list packages" else "pm list packages -3").combined)
    }

    server.tool(
        name = "launch_app",
        description = "Launch an installed app by package name.",
        inputSchema = schema(p("package", description = "Package name")),
    ) { req ->
        val pkg = req.str("package") ?: return@tool error("package is required")
        text(AdbShell.exec("monkey -p '$pkg' -c android.intent.category.LAUNCHER 1", 15_000).combined)
    }

    server.tool(
        name = "force_stop",
        description = "Force-stop an app by package name.",
        inputSchema = schema(p("package")),
    ) { req ->
        val pkg = req.str("package") ?: return@tool error("package is required")
        text(AdbShell.exec("am force-stop '$pkg'").combined)
    }

    server.tool(
        name = "install_apk",
        description = "Install an APK path visible to the shell user.",
        inputSchema = schema(p("path")),
    ) { req ->
        val path = req.str("path") ?: return@tool error("path is required")
        text(AdbShell.exec("pm install -r '$path'", 120_000).combined)
    }

    server.tool(
        name = "device_info",
        description = "Return basic device properties.",
        inputSchema = schema(),
    ) {
        val command = "for p in ro.product.model ro.product.brand ro.build.version.release " +
            "ro.build.version.sdk ro.product.cpu.abi ro.serialno; do echo \"\$p=\$(getprop \$p)\"; done"
        text(AdbShell.exec(command).combined)
    }

    server.tool(
        name = "input",
        description = "Inject input events: tap, text, keyevent, swipe, etc. (args passed to the input command).",
        inputSchema = schema(p("args", description = "Arguments for the input command, e.g. 'tap 500 1200'")),
    ) { req ->
        val args = req.str("args") ?: return@tool error("args is required")
        text(AdbShell.exec("input $args").combined)
    }
}
