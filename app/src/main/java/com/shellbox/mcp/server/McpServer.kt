package com.shellbox.mcp.server

import com.shellbox.mcp.AppLog
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.mcpStreamableHttp
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities

object McpServer {

    private const val TAG = "ShellMCP"

    fun start(port: Int = 5556): EmbeddedServer<*, *> {
        System.setProperty("kotlin-logging.logStartupMessage", "false")
        AppLog.i(TAG, "Starting MCP Streamable HTTP server on 127.0.0.1:$port/mcp")
        return embeddedServer(CIO, host = "127.0.0.1", port = port) {
            mcpStreamableHttp(path = "/mcp") {
                createServer()
            }
            routing {
                get("/health") {
                    call.respondText("ShellMCP ok - POST /mcp (Streamable HTTP)")
                }
            }
        }.start(wait = false)
    }

    private fun createServer(): Server = Server(
        Implementation(name = "shellmcp", version = "0.2.0"),
        ServerOptions(
            capabilities = ServerCapabilities(
                tools = ServerCapabilities.Tools(listChanged = true),
            ),
        ),
    ).also { registerDeviceTools(it) }
}
