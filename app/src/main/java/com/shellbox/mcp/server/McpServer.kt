package com.shellbox.mcp.server

import com.shellbox.mcp.AppLog
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.respond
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

    /**
     * @param bearerToken token required on every MCP request as
     *   `Authorization: Bearer <token>`; callers without it get HTTP 401.
     */
    fun start(port: Int = 5556, bearerToken: String): EmbeddedServer<*, *> {
        System.setProperty("kotlin-logging.logStartupMessage", "false")
        AppLog.i(TAG, "Starting MCP Streamable HTTP server on 127.0.0.1:$port/mcp (bearer auth required)")
        return embeddedServer(CIO, host = "127.0.0.1", port = port) {

            // Gate every request (except /health and CORS preflight) behind
            // `Authorization: Bearer <token>`. Runs in the Plugins phase before
            // routing, so it also covers the MCP streamable-HTTP handler and the
            // WebSocket upgrade handshake (the header is present at upgrade time).
            intercept(ApplicationCallPipeline.Plugins) {
                val path = call.request.path()
                if (path == "/health" || call.request.httpMethod == HttpMethod.Options) {
                    return@intercept
                }
                val auth = call.request.headers[HttpHeaders.Authorization]
                if (auth != "Bearer $bearerToken") {
                    AppLog.w(TAG, "Rejected /mcp request: missing or bad Authorization header")
                    call.respond(HttpStatusCode.Unauthorized)
                    finish()
                }
            }

            mcpStreamableHttp(path = "/mcp") {
                createServer()
            }
            routing {
                get("/health") {
                    call.respondText("ShellMCP ok - POST /mcp (Streamable HTTP, bearer auth)")
                }
            }
        }.start(wait = false)
    }

    private fun createServer(): Server = Server(
        Implementation(name = "shellmcp", version = "0.3.0"),
        ServerOptions(
            capabilities = ServerCapabilities(
                tools = ServerCapabilities.Tools(listChanged = true),
            ),
        ),
    ).also { registerDeviceTools(it) }
}