package com.hyperresearch.android.mcp

import com.hyperresearch.android.data.repository.VaultRepository
import com.hyperresearch.android.data.settings.SettingsRepository
import com.hyperresearch.android.engine.CiteChecker
import com.hyperresearch.android.engine.Modality
import com.hyperresearch.android.engine.PipelineTier
import com.hyperresearch.android.engine.ResearchPipelineEngine
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.sse.SSE
import io.ktor.server.sse.sse
import io.ktor.sse.ServerSentEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Embedded Ktor CIO MCP Server supporting dual transports for maximum Android MCP client compatibility:
 * 1. Legacy HTTP+SSE:
 *    - GET  /sse      -> emits `endpoint` event pointing to `/messages?sessionId=<uuid>`, 25s keepalives, and JSON-RPC responses
 *    - POST /messages -> accepts JSON-RPC 2.0 requests and dispatches responses over the SSE channel
 * 2. Streamable HTTP:
 *    - POST /sse      -> accepts direct JSON-RPC 2.0 requests and returns `application/json` immediately
 *    - POST /mcp      -> accepts direct JSON-RPC 2.0 requests and returns `application/json` immediately
 *
 * Binds to `0.0.0.0` so localhost, 127.0.0.1, and LAN clients can connect.
 */
class McpSseServer(
    private val vaultRepository: VaultRepository,
    private val pipelineEngine: ResearchPipelineEngine,
    private val settingsRepository: SettingsRepository,
    private val scope: CoroutineScope
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val sessions = ConcurrentHashMap<String, Channel<ServerSentEvent>>()
    private val activeJobs = ConcurrentHashMap<String, ActiveResearchJob>()
    private var server: EmbeddedServer<*, *>? = null

    private val _status = MutableStateFlow(McpServerStatus())
    val status: StateFlow<McpServerStatus> = _status.asStateFlow()

    private data class ActiveResearchJob(
        val jobId: String,
        val query: String,
        @Volatile var job: Job? = null,
        @Volatile var vaultTag: String? = null,
        @Volatile var currentStep: String = "Initializing"
    )

    private data class ToolCallResult(
        val text: String,
        val isError: Boolean = false
    )

    @Synchronized
    fun start(port: Int) {
        if (server != null) return
        val clampedPort = port.coerceIn(1024, 65535)

        val engine = embeddedServer(CIO, host = "0.0.0.0", port = clampedPort) {
            install(SSE)
            install(ContentNegotiation) { json(json) }
            install(CORS) {
                anyHost()
                allowMethod(HttpMethod.Get)
                allowMethod(HttpMethod.Post)
                allowMethod(HttpMethod.Delete)
                allowMethod(HttpMethod.Options)
                allowHeader(HttpHeaders.ContentType)
                allowHeader(HttpHeaders.Accept)
                allowHeader("Mcp-Session-Id")
                exposeHeader("Mcp-Session-Id")
            }

            routing {
                get("/health") {
                    vaultRepository.appendMcpLog("HTTP", "GET /health", "200 OK · active=${sessions.size}")
                    call.respondText(
                        """{"status":"ok","host":"0.0.0.0","transports":["sse","streamable-http"],"active_connections":${sessions.size}}""",
                        ContentType.Application.Json
                    )
                }

                sse("/sse") {
                    val sessionId = UUID.randomUUID().toString()
                    val outbound = Channel<ServerSentEvent>(capacity = Channel.BUFFERED)
                    sessions[sessionId] = outbound
                    updateActiveConnections()
                    vaultRepository.appendMcpLog("SSE", "GET /sse", "200 OK · session $sessionId connected")

                    val heartbeatJob = launch {
                        while (isActive) {
                            delay(25_000)
                            outbound.trySend(ServerSentEvent(comments = "keepalive"))
                        }
                    }

                    try {
                        send(ServerSentEvent(data = "/messages?sessionId=$sessionId", event = "endpoint"))
                        for (event in outbound) {
                            send(event)
                        }
                    } finally {
                        heartbeatJob.cancel()
                        sessions.remove(sessionId)
                        outbound.close()
                        updateActiveConnections()
                        vaultRepository.appendMcpLog("SSE", "GET /sse", "CLOSED · session $sessionId disconnected")
                    }
                }

                post("/messages") {
                    val sessionId = call.request.queryParameters["sessionId"]
                    val rawBody = call.receiveText()
                    val request = runCatching { json.decodeFromString<JsonRpcRequest>(rawBody) }.getOrNull()
                    if (request == null) {
                        vaultRepository.appendMcpLog("IN", "POST /messages", "400 Bad Request · invalid JSON-RPC")
                        val errPayload = json.encodeToString(
                            JsonRpcResponse(error = JsonRpcError(code = -32700, message = "Parse error: Invalid JSON-RPC payload"))
                        )
                        call.respondText(errPayload, ContentType.Application.Json, HttpStatusCode.BadRequest)
                        return@post
                    }

                    val response = try {
                        handleJsonRpc(request)
                    } catch (e: Exception) {
                        vaultRepository.appendMcpLog("IN", "POST /messages", "500 Error (${request.method}): ${e.message ?: "unknown"}")
                        JsonRpcResponse(
                            id = request.id,
                            error = JsonRpcError(code = -32603, message = "Internal error: ${e.message ?: "unknown"}")
                        )
                    }

                    if (response != null) {
                        val encoded = json.encodeToString(response)
                        val sessionChannel = sessionId?.let { sessions[it] }
                        if (sessionChannel != null) {
                            sessionChannel.trySend(ServerSentEvent(data = encoded, event = "message"))
                            val rpcStatus = if (response.error != null) "error=${response.error.code}" else "ok"
                            vaultRepository.appendMcpLog("IN", "POST /messages", "202 Accepted · ${request.method} -> SSE $sessionId ($rpcStatus)")
                            call.respond(HttpStatusCode.Accepted, "Accepted")
                        } else {
                            val statusLabel = if (response.error != null) "200 OK (JSON-RPC ${response.error.code})" else "200 OK"
                            vaultRepository.appendMcpLog("IN", "POST /messages", "$statusLabel · ${request.method} (direct JSON)")
                            call.respondText(encoded, ContentType.Application.Json)
                        }
                    } else {
                        vaultRepository.appendMcpLog("IN", "POST /messages", "202 Accepted · ${request.method} (notification)")
                        call.respond(HttpStatusCode.Accepted, "Accepted")
                    }
                }

                post("/sse") {
                    handleDirectJsonRpcPost(call, path = "/sse")
                }

                post("/mcp") {
                    handleDirectJsonRpcPost(call, path = "/mcp")
                }

                get("/mcp") {
                    vaultRepository.appendMcpLog("HTTP", "GET /mcp", "405 Method Not Allowed · use POST /mcp or GET /sse")
                    call.response.header(HttpHeaders.Allow, "POST, DELETE")
                    call.respondText(
                        """{"error":"Use POST /mcp for Streamable HTTP or GET /sse for legacy SSE"}""",
                        ContentType.Application.Json,
                        HttpStatusCode.MethodNotAllowed
                    )
                }

                delete("/mcp") {
                    val sessionHeader = call.request.headers["Mcp-Session-Id"] ?: "none"
                    vaultRepository.appendMcpLog("HTTP", "DELETE /mcp", "204 No Content · session=$sessionHeader")
                    call.respond(HttpStatusCode.NoContent)
                }
            }
        }

        engine.start(wait = false)
        server = engine
        _status.value = McpServerStatus(
            running = true,
            host = "0.0.0.0",
            port = clampedPort,
            activeConnections = sessions.size
        )
        scope.launch(Dispatchers.IO) {
            vaultRepository.appendMcpLog(
                "SERVER",
                "START",
                "Listening on 0.0.0.0:$clampedPort (GET/POST /sse, POST /mcp, POST /messages)"
            )
        }
    }

    private suspend fun handleDirectJsonRpcPost(call: ApplicationCall, path: String) {
        val rawBody = call.receiveText()
        val request = runCatching { json.decodeFromString<JsonRpcRequest>(rawBody) }.getOrNull()
        if (request == null) {
            vaultRepository.appendMcpLog("IN", "POST $path", "400 Bad Request · invalid JSON-RPC")
            val errPayload = json.encodeToString(
                JsonRpcResponse(error = JsonRpcError(code = -32700, message = "Parse error: Invalid JSON-RPC payload"))
            )
            call.respondText(errPayload, ContentType.Application.Json, HttpStatusCode.BadRequest)
            return
        }

        val response = try {
            handleJsonRpc(request)
        } catch (e: Exception) {
            vaultRepository.appendMcpLog("IN", "POST $path", "500 Error (${request.method}): ${e.message ?: "unknown"}")
            val errPayload = json.encodeToString(
                JsonRpcResponse(
                    id = request.id,
                    error = JsonRpcError(code = -32603, message = "Internal error: ${e.message ?: "unknown"}")
                )
            )
            call.respondText(errPayload, ContentType.Application.Json, HttpStatusCode.InternalServerError)
            return
        }

        if (response == null) {
            vaultRepository.appendMcpLog("IN", "POST $path", "202 Accepted · ${request.method}")
            call.respond(HttpStatusCode.Accepted)
            return
        }

        if (request.method == "initialize") {
            val sessionHeader = call.request.headers["Mcp-Session-Id"] ?: UUID.randomUUID().toString()
            call.response.header("Mcp-Session-Id", sessionHeader)
        }

        val encoded = json.encodeToString(response)
        val rpcDetail = if (response.error != null) "200 OK (JSON-RPC ${response.error.code})" else "200 OK"
        vaultRepository.appendMcpLog("IN", "POST $path", "$rpcDetail · ${request.method}")
        call.respondText(encoded, ContentType.Application.Json, HttpStatusCode.OK)
    }

    @Synchronized
    fun stop() {
        activeJobs.values.forEach { it.job?.cancel() }
        activeJobs.clear()
        sessions.values.forEach { it.close() }
        sessions.clear()
        server?.stop(gracePeriodMillis = 300, timeoutMillis = 1200)
        server = null
        _status.value = _status.value.copy(running = false, activeConnections = 0)
        scope.launch(Dispatchers.IO) {
            vaultRepository.appendMcpLog("SERVER", "STOP", "Embedded MCP server stopped")
        }
    }

    private fun updateActiveConnections() {
        _status.value = _status.value.copy(activeConnections = sessions.size)
    }

    private suspend fun handleJsonRpc(request: JsonRpcRequest): JsonRpcResponse? {
        return when (request.method) {
            "initialize" -> {
                val clientVersion = request.params?.get("protocolVersion")?.jsonPrimitive?.contentOrNull
                val negotiatedVersion = when (clientVersion) {
                    "2024-11-05", "2025-03-26", "2025-06-18" -> clientVersion
                    else -> "2024-11-05"
                }
                JsonRpcResponse(
                    id = request.id,
                    result = buildJsonObject {
                        put("protocolVersion", negotiatedVersion)
                        put("capabilities", buildJsonObject {
                            put("tools", buildJsonObject { put("listChanged", false) })
                        })
                        put("serverInfo", buildJsonObject {
                            put("name", "hyperresearch-android")
                            put("version", "0.13.3")
                        })
                    }
                )
            }

            "notifications/initialized", "notifications/cancelled" -> null

            "ping" -> JsonRpcResponse(id = request.id, result = buildJsonObject {})

            "tools/list" -> JsonRpcResponse(
                id = request.id,
                result = buildJsonObject {
                    put("tools", buildToolDefinitions())
                }
            )

            "tools/call" -> {
                val name = request.params?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                if (name.isBlank()) {
                    return JsonRpcResponse(
                        id = request.id,
                        error = JsonRpcError(code = -32602, message = "Invalid params: missing tool name")
                    )
                }
                val args = request.params?.get("arguments")?.jsonObject ?: JsonObject(emptyMap())
                val toolResult = executeTool(name, args)
                JsonRpcResponse(
                    id = request.id,
                    result = buildJsonObject {
                        put("content", buildJsonArray {
                            add(buildJsonObject {
                                put("type", "text")
                                put("text", toolResult.text)
                            })
                        })
                        if (toolResult.isError) {
                            put("isError", true)
                        }
                    }
                )
            }

            else -> JsonRpcResponse(
                id = request.id,
                error = JsonRpcError(code = -32601, message = "Method not found: ${request.method}")
            )
        }
    }

    private suspend fun executeTool(name: String, args: JsonObject): ToolCallResult {
        return when (name) {
            "deep_research" -> {
                val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (query.isBlank()) {
                    return ToolCallResult("""{"error":"query is required"}""", isError = true)
                }
                val tierStr = args["tier"]?.jsonPrimitive?.contentOrNull?.uppercase() ?: "FULL"
                val tier = if (tierStr == "LIGHT") PipelineTier.LIGHT else PipelineTier.FULL
                val modalityStr = args["modality"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "synthesize"
                val modality = Modality.entries.firstOrNull { it.cliName == modalityStr } ?: Modality.SYNTHESIZE

                val jobId = UUID.randomUUID().toString().take(8)
                val tracked = ActiveResearchJob(jobId = jobId, query = query)
                activeJobs[jobId] = tracked
                tracked.job = scope.launch(Dispatchers.IO) {
                    try {
                        pipelineEngine.runInvestigation(query, tier, modality, settingsRepository.settings.value)
                            .collect { event ->
                                tracked.vaultTag = event.vaultTag
                                tracked.currentStep = "${event.step.stepCode}: ${event.message}"
                            }
                    } finally {
                        activeJobs.remove(jobId)
                    }
                }

                val payload = buildJsonObject {
                    put("status", "started")
                    put("job_id", jobId)
                    put("tier", tier.name)
                    put("modality", modality.cliName)
                    put("query", query)
                }.toString()
                ToolCallResult(payload)
            }

            "search_vault" -> {
                val query = args["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 10).coerceIn(1, 200)
                val rows = vaultRepository.searchVaultSources(query, limit)
                val payload = buildJsonArray {
                    rows.forEach { src ->
                        add(buildJsonObject {
                            put("id", src.id)
                            put("investigation_id", src.investigationId)
                            put("title", src.title)
                            put("url", src.url)
                            src.doi?.let { put("doi", it) }
                            put("provider", src.provider)
                            put("source_tier", src.sourceTier)
                            put("quality_score", src.qualityScore)
                            put("is_retracted", src.isRetracted)
                            put("summary", src.summary)
                        })
                    }
                }.toString()
                ToolCallResult(payload)
            }

            "verify_citations" -> {
                val investigationId = args["investigation_id"]?.jsonPrimitive?.contentOrNull
                    ?: vaultRepository.observeInvestigations().first().firstOrNull()?.id
                    ?: return ToolCallResult("""{"error":"No investigations in vault"}""", isError = true)

                val report = vaultRepository.getReport(investigationId)
                    ?: return ToolCallResult("""{"error":"No synthesized report found for $investigationId"}""", isError = true)
                val sources = vaultRepository.getSources(investigationId)
                val quotes = vaultRepository.getQuotes(investigationId)
                val findings = CiteChecker.verifyCitations(report.markdownContent, sources, quotes)
                val summary = buildJsonObject {
                    put("investigation_id", investigationId)
                    put("total_bindings", findings.size)
                    put("unresolved_count", findings.count { it.verdict.label == "unresolved" })
                    put("needs_llm_count", findings.count { it.verdict.label == "needs-llm" })
                    put("findings", json.parseToJsonElement(json.encodeToString(findings)))
                }.toString()
                ToolCallResult(summary)
            }

            "get_research_status" -> {
                val tag = args["vault_tag"]?.jsonPrimitive?.contentOrNull
                val inv = if (!tag.isNullOrBlank()) {
                    vaultRepository.getInvestigationByTag(tag)
                } else {
                    vaultRepository.observeInvestigations().first().firstOrNull()
                } ?: return ToolCallResult("""{"status":"idle","message":"No investigations recorded yet."}""")

                val steps = vaultRepository.getSteps(inv.id)
                val payload = buildJsonObject {
                    put("investigation_id", inv.id)
                    put("vault_tag", inv.vaultTag)
                    put("query", inv.query)
                    put("tier", inv.tier)
                    put("status", inv.status)
                    put("current_step", "${inv.currentStepCode}: ${inv.currentStepTitle}")
                    put("progress_fraction", inv.progressFraction)
                    put("source_count", inv.sourceCount)
                    put("contradiction_count", inv.contradictionCount)
                    put("active_background_jobs", activeJobs.size)
                    put("steps", buildJsonArray {
                        steps.forEach { s ->
                            add(buildJsonObject {
                                put("step", s.stepCode)
                                put("title", s.stepTitle)
                                put("status", s.status)
                                put("summary", s.summary)
                            })
                        }
                    })
                }.toString()
                ToolCallResult(payload)
            }

            else -> ToolCallResult("""{"error":"Unknown tool: $name"}""", isError = true)
        }
    }

    private fun buildToolDefinitions(): JsonArray = buildJsonArray {
        add(toolSchema(
            name = "deep_research",
            description = "Launch a tier-adaptive Hyperresearch investigation (LIGHT 5-step or FULL 16-step).",
            properties = buildJsonObject {
                put("query", prop("string", "Canonical research question"))
                put("tier", prop("string", "Pipeline tier: LIGHT or FULL"))
                put("modality", prop("string", "Modality: collect, synthesize, compare, or forecast"))
            },
            required = listOf("query")
        ))
        add(toolSchema(
            name = "search_vault",
            description = "Search saved vault sources by keyword, title, summary, or DOI (max 200 results).",
            properties = buildJsonObject {
                put("query", prop("string", "Search query"))
                put("limit", prop("integer", "Max results (1..200)"))
            },
            required = emptyList()
        ))
        add(toolSchema(
            name = "verify_citations",
            description = "Run Step 14.5 cite-check verifying every [N] and [[source-id]] marker in a saved report.",
            properties = buildJsonObject {
                put("investigation_id", prop("string", "Target investigation UUID (defaults to latest)"))
            },
            required = emptyList()
        ))
        add(toolSchema(
            name = "get_research_status",
            description = "Inspect live progress, step status, and source/contradiction counts for an investigation.",
            properties = buildJsonObject {
                put("vault_tag", prop("string", "Optional vault_tag slug (defaults to latest investigation)"))
            },
            required = emptyList()
        ))
    }

    private fun toolSchema(
        name: String,
        description: String,
        properties: JsonObject,
        required: List<String>
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        put("inputSchema", buildJsonObject {
            put("type", "object")
            put("properties", properties)
            put("required", buildJsonArray { required.forEach { add(it) } })
        })
    }

    private fun prop(type: String, description: String): JsonObject = buildJsonObject {
        put("type", type)
        put("description", description)
    }
}
