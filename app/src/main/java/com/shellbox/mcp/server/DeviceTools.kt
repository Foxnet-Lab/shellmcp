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
import kotlin.math.abs
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

private const val MAX_TEXT = 96 * 1024

private data class Param(val name: String, val type: String = "string", val description: String = "", val optional: Boolean = false)
private fun p(name: String, type: String = "string", description: String = "", optional: Boolean = false) =
    Param(name, type, description, optional)

private fun schema(vararg params: Param) = ToolSchema(
    properties = buildJsonObject {
        params.forEach { param ->
            putJsonObject(param.name) {
                put("type", param.type)
                put("description", param.description.ifBlank { param.name })
            }
        }
    },
    required = params.filter { !it.optional }.map { it.name },
)

private fun CallToolRequest.str(name: String): String? =
    arguments?.get(name)?.jsonPrimitive?.content

private fun CallToolRequest.float(name: String): Float? =
    arguments?.get(name)?.jsonPrimitive?.content?.toFloatOrNull()

private fun CallToolRequest.long(name: String, default: Long): Long =
    arguments?.get(name)?.jsonPrimitive?.content?.toLongOrNull() ?: default

private fun CallToolRequest.int(name: String, default: Int): Int =
    arguments?.get(name)?.jsonPrimitive?.content?.toIntOrNull() ?: default

private fun CallToolRequest.bool(name: String, default: Boolean = false): Boolean =
    arguments?.get(name)?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: default

private fun text(value: String) = CallToolResult(content = listOf(TextContent(value)))
private fun error(value: String) = text("Error: $value")

/** exec via argv directly (no shell interpolation) */
private fun run(vararg cmd: String, timeoutMs: Long = 30_000): String {
    val r = AdbShell.execArgs(arrayOf(*cmd), null, timeoutMs)
    return buildString {
        append(r.stdout.toString(Charsets.UTF_8))
        if (r.stderr.isNotBlank()) {
            if (isNotEmpty()) append('\n')
            append(r.stderr)
        }
        if (!r.error.isNullOrBlank()) {
            if (isNotEmpty()) append('\n')
            append(r.error)
        }
    }
}

/** exec via `sh -c` (needed for pipelines / redirection) */
private fun runSh(cmd: String, timeoutMs: Long = 30_000): String =
    AdbShell.exec(cmd, timeoutMs).combined

/** Cap text so a huge dump can't flood the model context window. */
private fun capped(s: String): String {
    if (s.length <= MAX_TEXT) return s
    return s.take(MAX_TEXT) + "\n…[truncated]"
}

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

private object Screen {
    var w = 0
        private set
    var h = 0
        private set

    fun size(): Pair<Int, Int> {
        if (w > 0) return w to h
        val out = runSh("wm size | head -3")
        val m = Regex("(\\d+)x(\\d+)").find(out)
        if (m != null) {
            w = m.groupValues[1].toInt()
            h = m.groupValues[2].toInt()
        }
        if (w <= 0) { w = 1080; h = 2400 }
        return w to h
    }

    /** Values 0..1 are treated as fractions of the screen; anything else is pixels. */
    fun px(v: Float, max: Int): Int = if (abs(v) <= 1.0f) (v * max).toInt().coerceIn(0, max) else v.toInt()
}

private val KEYCODES = mapOf(
    "home" to 3, "back" to 4, "call" to 5, "endcall" to 6, "0" to 7, "1" to 8, "2" to 9, "3" to 10,
    "4" to 11, "5" to 12, "6" to 13, "7" to 14, "8" to 15, "9" to 16, "star" to 17, "pound" to 18,
    "dpad_up" to 19, "dpad_down" to 20, "dpad_left" to 21, "dpad_right" to 22, "dpad_center" to 23,
    "ok" to 23, "volume_up" to 24, "volume_down" to 25, "power" to 26, "camera" to 27, "clear" to 28,
    "tab" to 61, "space" to 62, "enter" to 66, "del" to 67, "delete" to 67, "escape" to 111,
    "menu" to 82, "search" to 84, "mute" to 164, "page_up" to 92, "page_down" to 93,
    "recents" to 187, "app_switch" to 187, "mic" to 231, "forward" to 90, "alt_left" to 57,
)

/** Dump the current UI hierarchy XML (uiautomator). Returns null on failure. */
private fun dumpUiXml(): String? {
    val path = "/data/local/tmp/shellmcp-window.xml"
    val out = runSh("uiautomator dump $path >/dev/null 2>&1; cat $path", 20_000)
    return out.takeIf { it.contains("<hierarchy", ignoreCase = true) }
}

private fun registerUiTools(server: Server) {
    server.tool(
        name = "ui",
        description = "Element-aware UI interaction. Actions: find (match nodes by text/desc/id, returns compact JSON with centers), " +
            "tap_element (tap a matched node's center), tap_and_wait (tap then return the new tree), " +
            "scroll_to (swipe until a node appears). Prefer this over raw ui_dump to avoid context bloat.",
        inputSchema = schema(
            p("action", description = "find | tap_element | tap_and_wait | scroll_to"),
            p("text", description = "Text to match (substring, case-insensitive)", optional = true),
            p("desc", description = "content-desc to match", optional = true),
            p("id", description = "resource-id to match (suffix ok)", optional = true),
            p("clazz", description = "class to match, e.g. Button", optional = true),
            p("index", "integer", "Which match to use (default 0)", optional = true),
            p("x", "number", "Direct x (0..1 normalized or px) — overrides element match", optional = true),
            p("y", "number", "Direct y", optional = true),
            p("direction", "string", "scroll_to direction: up|down|left|right (default down)", optional = true),
            p("max_swipes", "integer", "scroll_to max swipes (default 8)", optional = true),
            p("wait_ms", "integer", "tap_and_wait settle delay (default 1000)", optional = true),
            p("redact", "boolean", "Redact PII from returned text (default false)", optional = true),
        ),
    ) { req ->
        val action = req.str("action") ?: return@tool error("action is required (find|tap_element|tap_and_wait|scroll_to)")
        val xml = dumpUiXml() ?: return@tool error("ui_dump failed — is the screen awake and unlocked?")
        val nodes = UiTree.parse(xml)
        val query = UiTree.Query(
            text = req.str("text"),
            desc = req.str("desc"),
            id = req.str("id"),
            clazz = req.str("clazz"),
            index = req.int("index", 0),
        )
        val redact = req.bool("redact")
        val (w, h) = Screen.size()

        fun jsonText(j: kotlinx.serialization.json.JsonElement): String =
            if (redact) Redact.redact(j.toString()) else j.toString()

        when (action.lowercase()) {
            "find" -> {
                val matches = UiTree.find(nodes, query)
                if (matches.isEmpty()) return@tool text("No matching nodes.")
                text(capped(jsonText(UiTree.toJson(matches))))
            }
            "tap_element" -> {
                val mx = req.float("x")
                val my = req.float("y")
                if (mx != null && my != null) {
                    val xs = Screen.px(mx, w)
                    val ys = Screen.px(my, h)
                    return@tool text("tap $xs $ys\n" + run("input", "tap", "$xs", "$ys"))
                }
                val match = UiTree.find(nodes, query).getOrNull(query.index)
                    ?: return@tool error("No matching node")
                val cx = Screen.px(match.centerX.toFloat(), w)
                val cy = Screen.px(match.centerY.toFloat(), h)
                return@tool text("tap ${match.text.ifBlank { match.desc.ifBlank { match.id } }} @ $cx,$cy\n" + run("input", "tap", "$cx", "$cy"))
            }
            "tap_and_wait" -> {
                val match = UiTree.find(nodes, query).getOrNull(query.index)
                if (match == null) {
                    val mx = req.float("x") ?: return@tool error("no matching node and no x given")
                    val my = req.float("y") ?: return@tool error("no matching node and no y given")
                    val xs = Screen.px(mx, w)
                    val ys = Screen.px(my, h)
                    run("input", "tap", "$xs", "$ys")
                } else {
                    val cx = Screen.px(match.centerX.toFloat(), w)
                    val cy = Screen.px(match.centerY.toFloat(), h)
                    run("input", "tap", "$cx", "$cy")
                }
                Thread.sleep(req.long("wait_ms", 1000).coerceIn(100, 15_000))
                val after = dumpUiXml() ?: return@tool text("Tapped. (ui_dump failed after wait)")
                text(capped(jsonText(UiTree.toJson(UiTree.parse(after)))))
            }
            "scroll_to" -> {
                val direction = req.str("direction") ?: "down"
                val maxSwipes = req.int("max_swipes", 8).coerceIn(1, 30)
                var nodesNow = nodes
                repeat(maxSwipes) { i ->
                    val hit = UiTree.find(nodesNow, query).getOrNull(query.index)
                    if (hit != null) return@tool text(jsonText(UiTree.toJson(listOf(hit))))
                    val cx = w / 2
                    val cy = h / 2
                    val (sx, sy, ex, ey) = when (direction.lowercase()) {
                        "up" -> intArrayOf(cx, (h * 0.7).toInt(), cx, (h * 0.3).toInt())
                        "left" -> intArrayOf((w * 0.7).toInt(), cy, (w * 0.3).toInt(), cy)
                        "right" -> intArrayOf((w * 0.3).toInt(), cy, (w * 0.7).toInt(), cy)
                        else -> intArrayOf(cx, (h * 0.3).toInt(), cx, (h * 0.7).toInt()) // down
                    }
                    run("input", "swipe", "$sx", "$sy", "$ex", "$ey", "150")
                    Thread.sleep(400)
                    nodesNow = UiTree.parse(dumpUiXml() ?: return@tool error("ui_dump failed mid-scroll"))
                }
                text("Not found after $maxSwipes swipes.")
            }
            else -> error("unknown action '$action' (find|tap_element|tap_and_wait|scroll_to)")
        }
    }
}

fun registerDeviceTools(server: Server) {

    server.tool(
        name = "shell_exec",
        description = "Run any shell command as uid 2000 (adb shell / Shizuku). The main workhorse — use it for " +
            "logcat, pm install/uninstall/grant, dumpsys, screenrecord, wifi/bt/cell info, etc. Output is capped.",
        inputSchema = schema(
            p("command", description = "Shell command to execute"),
            p("timeout_ms", "integer", "Timeout in ms (default 30000)", optional = true),
        ),
    ) { req ->
        val command = req.str("command") ?: return@tool error("command is required")
        text(capped(AdbShell.exec(command, req.long("timeout_ms", 30_000)).combined))
    }

    server.tool(
        name = "file_read",
        description = "Read a file via the elevated shell. Use base64 for binary; redact to strip PII.",
        inputSchema = schema(
            p("path"),
            p("base64", "boolean", "Return base64 instead of UTF-8 text", optional = true),
            p("redact", "boolean", "Redact emails/phones/IPs/etc from returned text", optional = true),
        ),
    ) { req ->
        val path = req.str("path") ?: return@tool error("path is required")
        val result = AdbShell.execArgs(arrayOf("cat", "--", path))
        if (result.error != null) return@tool error(result.error)
        val raw = if (req.bool("base64")) Base64.encodeToString(result.stdout, Base64.NO_WRAP)
            else String(result.stdout, Charsets.UTF_8)
        text(capped(if (req.bool("redact")) Redact.redact(raw) else raw))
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
        // Write the decoded bytes straight to the file via stdin redirect — do NOT
        // base64-decode again (that was a v0.1 bug that corrupted non-base64 content).
        val result = AdbShell.execArgs(
            arrayOf("sh", "-c", "cat > \"\$1\"", "sh", path),
            stdin = bytes,
        )
        text(if (result.error != null) result.error else "Wrote ${bytes.size} bytes to $path")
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
        description = "Dump the current UI hierarchy as a compact JSON node list (raw XML in opt-in). " +
            "Prefer the ui tool's find for targeted queries.",
        inputSchema = schema(
            p("raw", "boolean", "Return the raw uiautomator XML instead of JSON", optional = true),
            p("redact", "boolean", "Redact PII from returned text", optional = true),
        ),
    ) { req ->
        val xml = dumpUiXml() ?: return@tool error("ui_dump failed — is the screen awake and unlocked?")
        val out = if (req.bool("raw")) xml else UiTree.toJson(UiTree.parse(xml)).toString()
        text(capped(if (req.bool("redact")) Redact.redact(out) else out))
    }

    server.tool(
        name = "press_key",
        description = "Send a named key event (home, back, recents, enter, tab, del, power, volume_up/down, dpad_*, " +
            "menu, search, camera, space, escape…). Raw keycode integers are also accepted. Prefer over shell_exec keyevents.",
        inputSchema = schema(p("key", description = "Named key or numeric keycode")),
    ) { req ->
        val key = req.str("key") ?: return@tool error("key is required")
        val code = KEYCODES[key.lowercase()] ?: key.toIntOrNull()
        if (code == null) return@tool error("unknown key '$key' — use a name from the docs or a raw keycode")
        text("keyevent $code\n" + run("input", "keyevent", "$code"))
    }

    server.tool(
        name = "input",
        description = "Low-level input passthrough (args appended to the `input` command): " +
            "tap X Y, swipe X1 Y1 X2 Y2 [ms], text <string> (spaces as %s), keyevent <code>. " +
            "Prefer ui/press_key for common cases.",
        inputSchema = schema(p("args", description = "e.g. 'tap 500 1200' or 'swipe 500 800 500 300 200'")),
    ) { req ->
        val args = req.str("args") ?: return@tool error("args is required")
        text(capped(runSh("input $args")))
    }

    server.tool(
        name = "device_info",
        description = "Compact device info: model, Android, SDK, ABI, serial, battery, display, memory, focus — as JSON.",
        inputSchema = schema(),
    ) {
        val props = runSh(
            "for p in ro.product.model ro.product.brand ro.product.device ro.build.version.release " +
                "ro.build.version.sdk ro.product.cpu.abi ro.serialno ro.build.display.id; do " +
                "echo \"\$p=\$(getprop \$p)\"; done",
        ).lines().mapNotNull { it.split("=", limit = 2).takeIf { l -> l.size == 2 } }
            .associate { it[0] to it[1] }
        val battery = runSh("dumpsys battery | grep -E 'level:|scale:|status:|health:|temperature:|AC powered:|USB powered:' | head -8")
        val (dw, dh) = Screen.size()
        val focus = runSh("dumpsys window 2>/dev/null | grep -E 'mCurrentFocus' | head -1")
        val mem = runSh("cat /proc/meminfo | head -1")
        val info = buildJsonObject {
            put("model", props["ro.product.model"] ?: "")
            put("brand", props["ro.product.brand"] ?: "")
            put("device", props["ro.product.device"] ?: "")
            put("android", props["ro.build.version.release"] ?: "")
            put("sdk", props["ro.build.version.sdk"] ?: "")
            put("abi", props["ro.product.cpu.abi"] ?: "")
            put("serial", props["ro.serialno"] ?: "")
            put("build", props["ro.build.display.id"] ?: "")
            put("display", "${dw}x$dh")
            put("focus", focus.substringAfter("mCurrentFocus=").substringBefore("}").trim())
            put("meminfo", mem.trim())
            putJsonArray("battery") { battery.trimEnd().lines().forEach { add(kotlinx.serialization.json.JsonPrimitive(it.trim())) } }
        }
        text(info.toString())
    }

    registerUiTools(server)
}