package com.shellbox.mcp.server

import android.util.Xml
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

/**
 * Parses a `uiautomator dump` XML hierarchy into a compact, token-efficient JSON
 * node list that agents can query without guessing pixel coordinates (concept
 * borrowed from Phone-MCP / droidmcp / martingeidobler's element layer).
 */
object UiTree {

    data class Node(
        val index: Int,
        val clazz: String = "",
        val text: String = "",
        val desc: String = "",
        val id: String = "",
        val bounds: String = "",
        val clickable: Boolean = false,
        val enabled: Boolean = true,
        val packageName: String = "",
    ) {
        val centerX: Int get() = center().first
        val centerY: Int get() = center().second

        fun center(): Pair<Int, Int> {
            val m = BOUNDS_REGEX.find(bounds) ?: return 0 to 0
            val (x1, y1, x2, y2) = m.destructured
            return ((x1.toInt() + x2.toInt()) / 2) to ((y1.toInt() + y2.toInt()) / 2)
        }

        fun toJson(): JsonObject = buildJsonObject {
            put("index", index)
            if (clazz.isNotBlank()) put("class", clazz.replace("android.widget.", "").replace("android.view.", ""))
            if (text.isNotBlank()) put("text", text)
            if (desc.isNotBlank()) put("desc", desc)
            if (id.isNotBlank()) put("id", id.substringAfterLast(":id/", id))
            put("clickable", clickable)
            put("enabled", enabled)
            if (bounds.isNotBlank()) {
                put("bounds", bounds)
                putJsonArray("center") { add(JsonPrimitive(centerX)); add(JsonPrimitive(centerY)) }
            }
        }
    }

    class Query(
        val text: String? = null,
        val desc: String? = null,
        val id: String? = null,
        val clazz: String? = null,
        val index: Int = 0,
    ) {
        fun matches(n: Node): Boolean {
            if (text != null && !n.text.contains(text, ignoreCase = true) && !n.desc.contains(text, ignoreCase = true)) return false
            if (desc != null && !n.desc.contains(desc, ignoreCase = true)) return false
            if (id != null) {
                val suffix = id.substringAfterLast(":id/", id)
                if (!n.id.contains(id, ignoreCase = true) && !suffix.contains(id, ignoreCase = true)) return false
            }
            if (clazz != null && !n.clazz.contains(clazz, ignoreCase = true) && !clazz.contains(n.clazz, ignoreCase = true)) return false
            return true
        }
    }

    private val BOUNDS_REGEX = Regex("\\[(\\d+),(\\d+)]\\[(\\d+),(\\d+)]")

    /** Parse uiautomator XML text into a flat list of nodes. */
    fun parse(xml: String): List<Node> {
        val nodes = mutableListOf<Node>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))
        var event = parser.eventType
        var nodeIndex = 0
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val name = parser.name
                if (name.equals("node", ignoreCase = true)) {
                    val clazz = parser.getAttributeValue(null, "class") ?: ""
                    // Skip hierarchy nodes that are just layout containers without any content.
                    val text = parser.getAttributeValue(null, "text") ?: ""
                    val desc = parser.getAttributeValue(null, "content-desc") ?: ""
                    val id = parser.getAttributeValue(null, "resource-id") ?: ""
                    val bounds = parser.getAttributeValue(null, "bounds") ?: ""
                    val clickable = parser.getAttributeValue(null, "clickable") == "true"
                    val enabled = parser.getAttributeValue(null, "enabled") != "false"
                    val pkg = parser.getAttributeValue(null, "package") ?: ""
                    nodes.add(
                        Node(
                            index = nodeIndex++,
                            clazz = clazz,
                            text = text,
                            desc = desc,
                            id = id,
                            bounds = bounds,
                            clickable = clickable,
                            enabled = enabled,
                            packageName = pkg,
                        ),
                    )
                }
            }
            event = parser.next()
        }
        return nodes
    }

    fun toJson(nodes: List<Node>): JsonArray = buildJsonArray {
        nodes.forEach { add(it.toJson()) }
    }

    /** Compact JSON of every node that has any content (text/desc/id or is clickable). */
    fun contentNodesJson(nodes: List<Node>): JsonArray = buildJsonArray {
        nodes.filter { it.text.isNotBlank() || it.desc.isNotBlank() || it.id.isNotBlank() || it.clickable }
            .forEach { add(it.toJson()) }
    }

    /** All nodes matching [query]; deterministic order, so callers can index them. */
    fun find(nodes: List<Node>, query: Query): List<Node> =
        nodes.filter { query.matches(it) }
}