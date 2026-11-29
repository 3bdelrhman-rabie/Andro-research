package com.hyperresearch.android.mcp

import com.hyperresearch.android.data.local.FinalReportEntity
import com.hyperresearch.android.data.local.SourceEntity
import com.hyperresearch.android.data.local.VaultNoteEntity
import com.hyperresearch.android.data.repository.VaultRepository
import com.hyperresearch.android.data.settings.SettingsRepository
import com.hyperresearch.android.engine.CiteChecker
import com.hyperresearch.android.engine.IndependenceAuditor
import com.hyperresearch.android.engine.Modality
import com.hyperresearch.android.engine.PipelineTier
import com.hyperresearch.android.engine.ResearchPipelineEngine
import com.hyperresearch.android.engine.VaultGraphRanker
import com.hyperresearch.android.network.ContentExtractor
import com.hyperresearch.android.security.WikiLinkParser
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Embedded Ktor CIO MCP Server supporting dual transports matching the official MCP Python SDK:
 * 1. Legacy HTTP+SSE (`GET /sse` + `POST /messages?sessionId=...`) using raw flushed UTF-8 SSE
 *    streams (`Content-Type: text/event-stream; charset=utf-8`), 15s keepalive pings,
 *    `Channel.UNLIMITED` queues, and immediate `202 Accepted` responses on `POST /messages`.
 * 2. Streamable HTTP (`POST /mcp`, `GET /mcp`, `DELETE /mcp`, and `POST /sse`) implementing
 *    `Accept` content negotiation (`text/event-stream` vs `application/json`),
 *    `Mcp-Session-Id` lifecycle tracking, and `GET /mcp` SSE keepalive streams.
 *
 * Exposes all 13 original `hyperresearch/mcp/server.py` tools plus the 4 Android pipeline tools
 * (17 tools total) backed by Room (`VaultRepository`), `ContentExtractor`, `ResearchPipelineEngine`,
 * and `CiteChecker`.
 */
class McpSseServer(
    private val vaultRepository: VaultRepository,
    private val pipelineEngine: ResearchPipelineEngine,
    private val settingsRepository: SettingsRepository,
    private val contentExtractor: ContentExtractor,
    private val scope: CoroutineScope
) {
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val sessions = ConcurrentHashMap<String, Channel<OutboundSseEnvelope>>()
    private val streamableSessions = ConcurrentHashMap<String, StreamableSessionState>()
    private val activeJobs = ConcurrentHashMap<String, ActiveResearchJob>()
    private val researchExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        if (throwable !is CancellationException) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    vaultRepository.logMcpEvent(
                        direction = "ERR/PIPELINE",
                        method = "deep_research",
                        detail = "Uncaught research job error: ${throwable::class.simpleName}: ${throwable.message ?: "unknown"}"
                    )
                }
            }
        }
    }
    private val researchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + researchExceptionHandler)
    private var server: EmbeddedServer<*, *>? = null
    private var currentPort: Int = 8080

    private val _status = MutableStateFlow(McpServerStatus())
    val status: StateFlow<McpServerStatus> = _status.asStateFlow()

    private data class OutboundSseEnvelope(
        val eventName: String = "message",
        val data: String,
        val rpcId: String? = null,
        val rpcMethod: String? = null
    )

    private data class StreamableSessionState(
        val sessionId: String,
        val createdAtMs: Long = System.currentTimeMillis(),
        @Volatile var lastSeenMs: Long = System.currentTimeMillis(),
        @Volatile var protocolVersion: String = "2025-03-26",
        @Volatile var initialized: Boolean = false,
        val outbound: Channel<String> = Channel(capacity = Channel.UNLIMITED),
        @Volatile var activeGetStreams: Int = 0
    )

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

    private data class UnifiedNoteRecord(
        val id: String,
        val title: String,
        val status: String,
        val noteType: String,
        val tags: List<String>,
        val parent: String,
        val summary: String,
        val sourceUrl: String,
        val doi: String?,
        val venue: String,
        val citationCount: Int,
        val isRetracted: Boolean,
        val oaVersion: String,
        val wordCount: Int,
        val body: String,
        val createdAtEpochMs: Long,
        val updatedAtEpochMs: Long,
        val path: String
    )

    @Synchronized
    fun start(port: Int) {
        val clampedPort = port.coerceIn(1024, 65535)
        if (server != null) {
            if (currentPort == clampedPort) return
            stop()
        }

        val engine = try {
            val built = embeddedServer(CIO, configure = {
                connector {
                    this.host = "0.0.0.0"
                    this.port = clampedPort
                }
                // Prevent Ktor CIO's 45s default idle timeout from closing long-lived SSE streams.
                connectionIdleTimeoutSeconds = 86400
            }) {
                install(CORS) {
                    anyHost()
                    allowMethod(HttpMethod.Get)
                    allowMethod(HttpMethod.Post)
                    allowMethod(HttpMethod.Delete)
                    allowMethod(HttpMethod.Options)
                    allowMethod(HttpMethod.Head)
                    allowHeader(HttpHeaders.ContentType)
                    allowHeader(HttpHeaders.Accept)
                    allowHeader(HttpHeaders.Authorization)
                    allowHeader("Mcp-Session-Id")
                    allowHeader("MCP-Protocol-Version")
                    allowHeader("Last-Event-ID")
                    exposeHeader("Mcp-Session-Id")
                    exposeHeader("MCP-Protocol-Version")
                }

                routing {
                    get("/health") {
                        val activeCount = sessions.size + streamableSessions.size
                        logMcp("HTTP", "GET /health", "200 OK · sse=${sessions.size} streamable=${streamableSessions.size}")
                        call.respondText(
                            """{"status":"ok","host":"0.0.0.0","transports":["sse","streamable-http"],"active_connections":$activeCount}""",
                            ContentType.Application.Json.withCharset(Charsets.UTF_8)
                        )
                    }

                    get("/sse") {
                        val sessionId = UUID.randomUUID().toString()
                        val outbound = Channel<OutboundSseEnvelope>(capacity = Channel.UNLIMITED)
                        sessions[sessionId] = outbound
                        updateActiveConnections()
                        logMcp("SSE", "GET /sse", "200 OK · session $sessionId connected")

                        call.response.header(HttpHeaders.CacheControl, "no-cache, no-transform")
                        call.response.header("X-Accel-Buffering", "no")

                        try {
                            call.respondBytesWriter(
                                contentType = ContentType.Text.EventStream.withCharset(Charsets.UTF_8),
                                status = HttpStatusCode.OK
                            ) {
                                val endpointPath = "/messages?sessionId=$sessionId"
                                writeSseEvent(this, event = "endpoint", data = endpointPath)
                                logMcp("OUT", "SSE", "sent endpoint=$endpointPath")

                                while (currentCoroutineContext().isActive) {
                                    val envelope = try {
                                        withTimeoutOrNull(SSE_HEARTBEAT_INTERVAL_MS) { outbound.receive() }
                                    } catch (_: ClosedReceiveChannelException) {
                                        break
                                    }

                                    if (envelope == null) {
                                        writeSseComment(this, "ping")
                                    } else {
                                        writeSseEvent(this, event = envelope.eventName, data = envelope.data)
                                        if (envelope.rpcMethod != null) {
                                            logMcp(
                                                "OUT",
                                                "SSE",
                                                "sent id=${envelope.rpcId ?: "null"} method=${envelope.rpcMethod}"
                                            )
                                        }
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            logMcp("SSE", "GET /sse", "ERROR · session $sessionId: ${e.message ?: "disconnected"}")
                        } finally {
                            sessions.remove(sessionId)
                            outbound.close()
                            updateActiveConnections()
                            logMcp("SSE", "GET /sse", "CLOSED · session $sessionId disconnected")
                        }
                    }

                    post("/messages") {
                        val sessionId = (call.request.queryParameters["sessionId"]
                            ?: call.request.queryParameters["session_id"])
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() }

                        if (sessionId == null) {
                            logMcp("IN", "POST /messages", "400 Bad Request · missing session_id")
                            call.respondText(
                                "session_id is required",
                                ContentType.Text.Plain.withCharset(Charsets.UTF_8),
                                HttpStatusCode.BadRequest
                            )
                            return@post
                        }

                        val sessionChannel = sessions[sessionId]
                        if (sessionChannel == null) {
                            logMcp("IN", "POST /messages", "404 Not Found · unknown session=$sessionId")
                            call.respondText(
                                "Could not find session",
                                ContentType.Text.Plain.withCharset(Charsets.UTF_8),
                                HttpStatusCode.NotFound
                            )
                            return@post
                        }

                        val rawBody = call.receiveText()
                        val request = runCatching { json.decodeFromString<JsonRpcRequest>(rawBody) }.getOrNull()
                        if (request == null) {
                            logMcp("IN", "POST /messages", "400 Bad Request · invalid JSON-RPC")
                            val errPayload = json.encodeToString(
                                JsonRpcResponse(
                                    id = JsonNull,
                                    error = JsonRpcError(code = -32700, message = "Parse error: Invalid JSON-RPC payload")
                                )
                            )
                            call.respondText(
                                errPayload,
                                ContentType.Application.Json.withCharset(Charsets.UTF_8),
                                HttpStatusCode.BadRequest
                            )
                            return@post
                        }

                        val method = request.method
                        val isNotificationOrResponse = method.isNullOrBlank() ||
                            request.id == null ||
                            request.id is JsonNull ||
                            method.startsWith("notifications/")

                        if (isNotificationOrResponse) {
                            logMcp("IN", "POST /messages", "202 Accepted · ${method ?: "client-response"}")
                            call.respondText(
                                "Accepted",
                                ContentType.Text.Plain.withCharset(Charsets.UTF_8),
                                HttpStatusCode.Accepted
                            )
                            return@post
                        }

                        call.respondText(
                            "Accepted",
                            ContentType.Text.Plain.withCharset(Charsets.UTF_8),
                            HttpStatusCode.Accepted
                        )
                        logMcp(
                            "IN",
                            "POST /messages",
                            "202 Accepted · dispatching id=${request.id} method=$method -> $sessionId"
                        )
                        scope.launch(Dispatchers.IO) {
                            val response = try {
                                handleJsonRpc(request)
                            } catch (e: Exception) {
                                logMcp(
                                    "IN",
                                    "POST /messages",
                                    "500 Error ($method): ${e.message ?: "unknown"}"
                                )
                                JsonRpcResponse(
                                    id = request.id,
                                    error = JsonRpcError(code = -32603, message = "Internal error: ${e.message ?: "unknown"}")
                                )
                            }
                            if (response != null) {
                                val encoded = json.encodeToString(response)
                                sessionChannel.trySend(
                                    OutboundSseEnvelope(
                                        eventName = "message",
                                        data = encoded,
                                        rpcId = request.id?.toString(),
                                        rpcMethod = method
                                    )
                                )
                            }
                        }
                    }

                    post("/sse") {
                        handleStreamablePost(call, path = "/sse")
                    }

                    post("/mcp") {
                        handleStreamablePost(call, path = "/mcp")
                    }

                    get("/mcp") {
                        handleStreamableGet(call)
                    }

                    delete("/mcp") {
                        handleStreamableDelete(call)
                    }
                }
            }
            built.start(wait = false)
            built
        } catch (e: Exception) {
            server = null
            _status.value = McpServerStatus(
                running = false,
                host = "0.0.0.0",
                port = clampedPort,
                activeConnections = 0,
                lastError = e.message ?: "Failed to bind port $clampedPort"
            )
            logMcp("SERVER", "ERROR", "Failed to start on 0.0.0.0:$clampedPort · ${e.message ?: "unknown"}")
            return
        }

        server = engine
        currentPort = clampedPort
        _status.value = McpServerStatus(
            running = true,
            host = "0.0.0.0",
            port = clampedPort,
            activeConnections = sessions.size + streamableSessions.size,
            lastError = null
        )
        logMcp(
            "SERVER",
            "START",
            "Listening on 0.0.0.0:$clampedPort (GET/POST /sse, POST/GET/DELETE /mcp, POST /messages)"
        )
    }

    private suspend fun handleStreamablePost(call: ApplicationCall, path: String) {
        reapExpiredStreamableSessions()

        val acceptHeader = call.request.headers[HttpHeaders.Accept]?.lowercase().orEmpty()
        val acceptsSse = "text/event-stream" in acceptHeader
        val acceptsJson = "application/json" in acceptHeader
        val acceptsWildcard = acceptHeader.isBlank() ||
            "*/*" in acceptHeader ||
            "application/*" in acceptHeader ||
            "text/*" in acceptHeader

        if (acceptHeader.isNotBlank() && !acceptsSse && !acceptsJson && !acceptsWildcard) {
            logMcp("IN", "POST $path", "406 Not Acceptable · Accept=$acceptHeader")
            val errPayload = json.encodeToString(
                JsonRpcResponse(
                    id = JsonPrimitive("server-error"),
                    error = JsonRpcError(
                        code = -32000,
                        message = "Not Acceptable: Client must accept application/json or text/event-stream"
                    )
                )
            )
            call.respondText(
                errPayload,
                ContentType.Application.Json.withCharset(Charsets.UTF_8),
                HttpStatusCode.NotAcceptable
            )
            return
        }

        val rawBody = call.receiveText()
        val rootElement = runCatching { json.parseToJsonElement(rawBody) }.getOrNull()
        if (rootElement == null || (rootElement !is JsonObject && rootElement !is JsonArray)) {
            logMcp("IN", "POST $path", "400 Bad Request · invalid JSON-RPC")
            val errPayload = json.encodeToString(
                JsonRpcResponse(
                    id = JsonNull,
                    error = JsonRpcError(code = -32700, message = "Parse error: Invalid JSON-RPC payload")
                )
            )
            call.respondText(
                errPayload,
                ContentType.Application.Json.withCharset(Charsets.UTF_8),
                HttpStatusCode.BadRequest
            )
            return
        }

        val isBatch = rootElement is JsonArray
        val requests = try {
            when (rootElement) {
                is JsonObject -> listOf(json.decodeFromJsonElement<JsonRpcRequest>(rootElement))
                is JsonArray -> {
                    if (rootElement.isEmpty()) throw IllegalArgumentException("Empty JSON-RPC batch")
                    rootElement.map { json.decodeFromJsonElement<JsonRpcRequest>(it) }
                }
                else -> emptyList()
            }
        } catch (_: Exception) {
            logMcp("IN", "POST $path", "400 Bad Request · malformed JSON-RPC object")
            val errPayload = json.encodeToString(
                JsonRpcResponse(
                    id = JsonNull,
                    error = JsonRpcError(code = -32600, message = "Invalid Request: Could not parse JSON-RPC message")
                )
            )
            call.respondText(
                errPayload,
                ContentType.Application.Json.withCharset(Charsets.UTF_8),
                HttpStatusCode.BadRequest
            )
            return
        }

        val hasInitialize = requests.any { it.method == "initialize" }
        val incomingSessionId = call.request.headers["Mcp-Session-Id"]?.trim()?.takeIf { it.isNotEmpty() }
        val incomingProtocolVersion = call.request.headers["MCP-Protocol-Version"]?.trim()?.takeIf { it.isNotEmpty() }

        val activeSession: StreamableSessionState? = if (hasInitialize) {
            val newSessionId = UUID.randomUUID().toString()
            val created = StreamableSessionState(sessionId = newSessionId)
            streamableSessions[newSessionId] = created
            updateActiveConnections()
            call.response.header("Mcp-Session-Id", newSessionId)
            created
        } else if (incomingSessionId != null) {
            val candidate = StreamableSessionState(
                sessionId = incomingSessionId,
                protocolVersion = incomingProtocolVersion ?: "2025-03-26",
                initialized = true
            )
            val existing = streamableSessions.putIfAbsent(incomingSessionId, candidate)
            val session = if (existing == null) {
                updateActiveConnections()
                logMcp("IN", "POST $path", "ADOPTED · re-registered Mcp-Session-Id=$incomingSessionId")
                candidate
            } else {
                existing
            }
            session.lastSeenMs = System.currentTimeMillis()
            if (incomingProtocolVersion != null) {
                session.protocolVersion = incomingProtocolVersion
            }
            call.response.header("Mcp-Session-Id", session.sessionId)
            session
        } else {
            null
        }

        val responses = mutableListOf<JsonRpcResponse>()
        for (req in requests) {
            val method = req.method
            val isNotificationOrResponse = method.isNullOrBlank() ||
                req.id == null ||
                req.id is JsonNull ||
                method.startsWith("notifications/")

            if (isNotificationOrResponse) {
                if (method == "notifications/initialized" && activeSession != null) {
                    activeSession.initialized = true
                }
                continue
            }

            val resp = try {
                handleJsonRpc(req)
            } catch (e: Exception) {
                logMcp("IN", "POST $path", "500 Error ($method): ${e.message ?: "unknown"}")
                JsonRpcResponse(
                    id = req.id,
                    error = JsonRpcError(code = -32603, message = "Internal error: ${e.message ?: "unknown"}")
                )
            }
            if (resp != null) {
                if (method == "initialize" && activeSession != null) {
                    val negotiated = (resp.result as? JsonObject)
                        ?.get("protocolVersion")
                        ?.let { it as? JsonPrimitive }
                        ?.contentOrNull
                    if (!negotiated.isNullOrBlank()) {
                        activeSession.protocolVersion = negotiated
                    }
                }
                responses += resp
            }
        }

        if (responses.isEmpty()) {
            val label = requests.joinToString(",") { it.method ?: "client-response" }
            logMcp("IN", "POST $path", "202 Accepted · $label (session=${activeSession?.sessionId ?: "stateless"})")
            call.respond(HttpStatusCode.Accepted)
            return
        }

        val encodedPayload = if (isBatch) {
            json.encodeToString(responses)
        } else {
            json.encodeToString(responses.first())
        }
        val firstReq = requests.firstOrNull()
        val hasError = responses.any { it.error != null }
        val modeLabel = if (acceptsSse) "200 OK (SSE)" else "200 OK (JSON)"
        val errSuffix = if (hasError) " [JSON-RPC error]" else ""
        logMcp(
            "IN",
            "POST $path",
            "$modeLabel$errSuffix · id=${firstReq?.id} method=${firstReq?.method ?: "batch"} (session=${activeSession?.sessionId ?: "stateless"})"
        )

        if (acceptsSse) {
            call.response.header(HttpHeaders.CacheControl, "no-cache, no-transform")
            call.response.header("X-Accel-Buffering", "no")
            call.respondBytesWriter(
                contentType = ContentType.Text.EventStream.withCharset(Charsets.UTF_8),
                status = HttpStatusCode.OK
            ) {
                writeSseEvent(this, event = "message", data = encodedPayload)
            }
        } else {
            call.respondText(
                encodedPayload,
                ContentType.Application.Json.withCharset(Charsets.UTF_8),
                HttpStatusCode.OK
            )
        }
    }

    private suspend fun handleStreamableGet(call: ApplicationCall) {
        reapExpiredStreamableSessions()

        val acceptHeader = call.request.headers[HttpHeaders.Accept]?.lowercase().orEmpty()
        val acceptsSse = "text/event-stream" in acceptHeader || acceptHeader.isBlank() || "*/*" in acceptHeader
        if (!acceptsSse) {
            logMcp("HTTP", "GET /mcp", "406 Not Acceptable · Accept=$acceptHeader")
            val errPayload = json.encodeToString(
                JsonRpcResponse(
                    id = JsonPrimitive("server-error"),
                    error = JsonRpcError(code = -32000, message = "Not Acceptable: Client must accept text/event-stream")
                )
            )
            call.respondText(
                errPayload,
                ContentType.Application.Json.withCharset(Charsets.UTF_8),
                HttpStatusCode.NotAcceptable
            )
            return
        }

        val sessionId = call.request.headers["Mcp-Session-Id"]?.trim()?.takeIf { it.isNotEmpty() }
        if (sessionId == null) {
            logMcp("HTTP", "GET /mcp", "400 Bad Request · missing Mcp-Session-Id")
            val errPayload = json.encodeToString(
                JsonRpcResponse(
                    id = JsonPrimitive("server-error"),
                    error = JsonRpcError(code = -32000, message = "Bad Request: Missing Mcp-Session-Id header")
                )
            )
            call.respondText(
                errPayload,
                ContentType.Application.Json.withCharset(Charsets.UTF_8),
                HttpStatusCode.BadRequest
            )
            return
        }

        val candidate = StreamableSessionState(
            sessionId = sessionId,
            protocolVersion = call.request.headers["MCP-Protocol-Version"]?.trim()?.takeIf { it.isNotEmpty() } ?: "2025-03-26",
            initialized = true
        )
        val existing = streamableSessions.putIfAbsent(sessionId, candidate)
        val session = if (existing == null) {
            updateActiveConnections()
            logMcp("SSE", "GET /mcp", "ADOPTED · re-registered Mcp-Session-Id=$sessionId")
            candidate
        } else {
            existing
        }

        session.activeGetStreams += 1
        session.lastSeenMs = System.currentTimeMillis()
        call.response.header("Mcp-Session-Id", sessionId)
        call.response.header(HttpHeaders.CacheControl, "no-cache, no-transform")
        call.response.header("X-Accel-Buffering", "no")
        logMcp("SSE", "GET /mcp", "200 OK · streamable SSE opened for $sessionId")

        try {
            call.respondBytesWriter(
                contentType = ContentType.Text.EventStream.withCharset(Charsets.UTF_8),
                status = HttpStatusCode.OK
            ) {
                writeSseComment(this, "connected")
                while (currentCoroutineContext().isActive) {
                    val message = try {
                        withTimeoutOrNull(SSE_HEARTBEAT_INTERVAL_MS) { session.outbound.receive() }
                    } catch (_: ClosedReceiveChannelException) {
                        break
                    }
                    session.lastSeenMs = System.currentTimeMillis()
                    if (message == null) {
                        writeSseComment(this, "ping")
                    } else {
                        writeSseEvent(this, event = "message", data = message)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logMcp("SSE", "GET /mcp", "CLOSED · session $sessionId: ${e.message ?: "disconnected"}")
        } finally {
            session.activeGetStreams = (session.activeGetStreams - 1).coerceAtLeast(0)
            session.lastSeenMs = System.currentTimeMillis()
        }
    }

    private suspend fun handleStreamableDelete(call: ApplicationCall) {
        val sessionId = call.request.headers["Mcp-Session-Id"]?.trim()?.takeIf { it.isNotEmpty() }
        if (sessionId == null) {
            logMcp("HTTP", "DELETE /mcp", "400 Bad Request · missing Mcp-Session-Id")
            val errPayload = json.encodeToString(
                JsonRpcResponse(
                    id = JsonPrimitive("server-error"),
                    error = JsonRpcError(code = -32000, message = "Bad Request: Missing Mcp-Session-Id header")
                )
            )
            call.respondText(
                errPayload,
                ContentType.Application.Json.withCharset(Charsets.UTF_8),
                HttpStatusCode.BadRequest
            )
            return
        }

        val removed = streamableSessions.remove(sessionId)
        if (removed == null) {
            logMcp("HTTP", "DELETE /mcp", "404 Not Found · unknown Mcp-Session-Id=$sessionId")
            val errPayload = json.encodeToString(
                JsonRpcResponse(
                    id = JsonPrimitive("server-error"),
                    error = JsonRpcError(code = -32001, message = "Session not found")
                )
            )
            call.respondText(
                errPayload,
                ContentType.Application.Json.withCharset(Charsets.UTF_8),
                HttpStatusCode.NotFound
            )
            return
        }

        removed.outbound.close()
        updateActiveConnections()
        call.response.header("Mcp-Session-Id", sessionId)
        logMcp("HTTP", "DELETE /mcp", "200 OK · terminated session=$sessionId")
        call.respond(HttpStatusCode.OK)
    }

    @Synchronized
    fun stop() {
        activeJobs.values.forEach { it.job?.cancel() }
        activeJobs.clear()
        sessions.values.forEach { it.close() }
        sessions.clear()
        streamableSessions.values.forEach { it.outbound.close() }
        streamableSessions.clear()
        runCatching {
            server?.stop(gracePeriodMillis = 300, timeoutMillis = 1200)
        }
        server = null
        _status.value = _status.value.copy(running = false, activeConnections = 0)
        logMcp("SERVER", "STOP", "Embedded MCP server stopped")
    }

    private fun reapExpiredStreamableSessions() {
        val now = System.currentTimeMillis()
        val iterator = streamableSessions.entries.iterator()
        var removedAny = false
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val s = entry.value
            if (s.activeGetStreams <= 0 && now - s.lastSeenMs > STREAMABLE_SESSION_IDLE_MS) {
                s.outbound.close()
                iterator.remove()
                removedAny = true
            }
        }
        if (removedAny) {
            updateActiveConnections()
        }
    }

    private fun updateActiveConnections() {
        _status.value = _status.value.copy(activeConnections = sessions.size + streamableSessions.size)
    }

    private fun logMcp(direction: String, method: String, detail: String) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                vaultRepository.appendMcpLog(direction, method, detail)
            }
        }
    }

    private suspend fun writeSseEvent(channel: ByteWriteChannel, event: String, data: String) {
        val sb = StringBuilder(data.length + event.length + 24)
        sb.append("event: ").append(event).append('\n')
        for (line in data.split('\n')) {
            sb.append("data: ").append(line).append('\n')
        }
        sb.append('\n')
        channel.writeFully(sb.toString().toByteArray(Charsets.UTF_8))
        channel.flush()
    }

    private suspend fun writeSseComment(channel: ByteWriteChannel, comment: String) {
        val frame = ": $comment\n\n".toByteArray(Charsets.UTF_8)
        channel.writeFully(frame)
        channel.flush()
    }

    private suspend fun handleJsonRpc(request: JsonRpcRequest): JsonRpcResponse? {
        return when (request.method) {
            "initialize" -> {
                val clientVersion = (request.params?.get("protocolVersion") as? JsonPrimitive)?.contentOrNull
                val negotiatedVersion = when (clientVersion) {
                    "2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25" -> clientVersion
                    else -> "2025-03-26"
                }
                JsonRpcResponse(
                    id = request.id,
                    result = buildJsonObject {
                        put("protocolVersion", negotiatedVersion)
                        put("capabilities", buildJsonObject {
                            put("tools", buildJsonObject { put("listChanged", false) })
                        })
                        put("serverInfo", buildJsonObject {
                            put("name", "hyperresearch")
                            put("version", "0.13.3")
                        })
                        put(
                            "instructions",
                            "hyperresearch is an agent-driven research knowledge base and 16-step deep research engine. " +
                                "Use these tools to run investigations, fetch sources, search/read/create/update vault notes, " +
                                "navigate wiki-link backlinks and hubs, and verify citations."
                        )
                    }
                )
            }

            "notifications/initialized", "notifications/cancelled" -> null

            "ping" -> JsonRpcResponse(id = request.id, result = buildJsonObject {})

            "prompts/list" -> JsonRpcResponse(
                id = request.id,
                result = buildJsonObject {
                    put("prompts", buildJsonArray {})
                }
            )

            "resources/list" -> JsonRpcResponse(
                id = request.id,
                result = buildJsonObject {
                    put("resources", buildJsonArray {})
                }
            )

            "resources/templates/list" -> JsonRpcResponse(
                id = request.id,
                result = buildJsonObject {
                    put("resourceTemplates", buildJsonArray {})
                }
            )

            "logging/setLevel" -> JsonRpcResponse(id = request.id, result = buildJsonObject {})

            "tools/list" -> JsonRpcResponse(
                id = request.id,
                result = buildJsonObject {
                    put("tools", buildToolDefinitions())
                }
            )

            "tools/call" -> {
                val name = (request.params?.get("name") as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (name.isBlank()) {
                    return JsonRpcResponse(
                        id = request.id,
                        error = JsonRpcError(code = -32602, message = "Invalid params: missing tool name")
                    )
                }
                val args = (request.params?.get("arguments") as? JsonObject) ?: JsonObject(emptyMap())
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
                        put("isError", toolResult.isError)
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
            "search_notes" -> handleSearchNotes(args)
            "read_note" -> handleReadNote(args)
            "read_many" -> handleReadMany(args)
            "list_notes" -> handleListNotes(args)
            "get_backlinks" -> handleGetBacklinks(args)
            "get_hubs" -> handleGetHubs(args)
            "vault_status" -> handleVaultStatus()
            "lint_vault" -> handleLintVault(args)
            "check_source" -> handleCheckSource(args)
            "list_sources" -> handleListSources(args)
            "fetch_url" -> handleFetchUrl(args)
            "create_note" -> handleCreateNote(args)
            "update_note" -> handleUpdateNote(args)
            "deep_research" -> handleDeepResearch(args)
            "search_vault" -> handleSearchVault(args)
            "verify_citations" -> handleVerifyCitations(args)
            "get_research_status" -> handleGetResearchStatus(args)
            else -> ToolCallResult("""{"error":"Unknown tool: $name"}""", isError = true)
        }
    }

    private suspend fun collectAllNotes(): List<UnifiedNoteRecord> {
        val records = linkedMapOf<String, UnifiedNoteRecord>()

        vaultRepository.getAllNotes().forEach { note ->
            records[note.id] = UnifiedNoteRecord(
                id = note.id,
                title = note.title,
                status = note.status,
                noteType = note.noteType,
                tags = splitCsv(note.tagsCsv),
                parent = note.parent,
                summary = note.summary,
                sourceUrl = note.sourceUrl,
                doi = note.doi,
                venue = note.venue,
                citationCount = note.citationCount,
                isRetracted = note.isRetracted,
                oaVersion = note.oaVersion,
                wordCount = note.wordCount,
                body = note.body,
                createdAtEpochMs = note.createdAtEpochMs,
                updatedAtEpochMs = note.updatedAtEpochMs,
                path = "research/notes/${note.id}.md"
            )
        }

        vaultRepository.getAllReports().forEach { report ->
            val reportId = "final_report_${report.investigationId}"
            if (!records.containsKey(reportId)) {
                records[reportId] = UnifiedNoteRecord(
                    id = reportId,
                    title = report.title,
                    status = if (report.shipGatePassed) "evergreen" else "review",
                    noteType = "report",
                    tags = listOf("report", "ship-gate"),
                    parent = "reports",
                    summary = report.shipGateNotes,
                    sourceUrl = "",
                    doi = null,
                    venue = "",
                    citationCount = report.citationCount,
                    isRetracted = false,
                    oaVersion = "",
                    wordCount = report.wordCount,
                    body = report.markdownContent,
                    createdAtEpochMs = report.createdAtEpochMs,
                    updatedAtEpochMs = report.updatedAtEpochMs,
                    path = "research/notes/$reportId.md"
                )
            }
        }

        vaultRepository.getAllSources(limit = 500).forEach { src ->
            if (!records.containsKey(src.id)) {
                val bodyText = src.rawBody.ifBlank { src.summary }
                records[src.id] = UnifiedNoteRecord(
                    id = src.id,
                    title = src.title,
                    status = if (src.isRetracted) "deprecated" else "review",
                    noteType = "source",
                    tags = listOf(src.provider.lowercase(), src.sourceTier.lowercase()).distinct(),
                    parent = "sources/${src.provider.lowercase()}",
                    summary = src.summary,
                    sourceUrl = src.url,
                    doi = src.doi,
                    venue = src.venue,
                    citationCount = src.citationCount ?: 0,
                    isRetracted = src.isRetracted,
                    oaVersion = src.oaVersion.orEmpty(),
                    wordCount = countWords(bodyText),
                    body = bodyText,
                    createdAtEpochMs = src.fetchedAtEpochMs,
                    updatedAtEpochMs = src.fetchedAtEpochMs,
                    path = "research/sources/${src.id}.md"
                )
            }
        }

        return records.values.toList()
    }

    private suspend fun handleSearchNotes(args: JsonObject): ToolCallResult {
        val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val tagFilter = args["tag"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val statusFilter = args["status"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val parentFilter = args["parent"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 10).coerceIn(1, MAX_RESULTS)
        val doiFilter = args["doi"]?.jsonPrimitive?.contentOrNull?.trim()
        val venueFilter = args["venue"]?.jsonPrimitive?.contentOrNull?.trim()
        val minCitations = args["min_citations"]?.jsonPrimitive?.intOrNull
        val retraction = args["retraction"]?.jsonPrimitive?.contentOrNull?.trim()
        val oaVersion = args["oa_version"]?.jsonPrimitive?.contentOrNull?.trim()

        if (minCitations != null && minCitations < 0) {
            return ToolCallResult("Invalid search filter: min_citations must be nonnegative", isError = true)
        }
        if (!retraction.isNullOrEmpty() && retraction !in setOf("retracted", "not-retracted", "unchecked")) {
            return ToolCallResult(
                "Invalid search filter: retraction must be retracted, not-retracted, or unchecked",
                isError = true
            )
        }
        if (!oaVersion.isNullOrEmpty() && oaVersion !in setOf("submittedVersion", "acceptedVersion", "publishedVersion")) {
            return ToolCallResult(
                "Invalid search filter: oa_version must be submittedVersion, acceptedVersion, or publishedVersion",
                isError = true
            )
        }

        val requiredTags = splitCsv(tagFilter)
        val tokens = query.lowercase().split(Regex("""\s+""")).filter { it.isNotBlank() }

        val matches = collectAllNotes().filter { note ->
            val tagsOk = requiredTags.all { req -> note.tags.any { it.equals(req, ignoreCase = true) } }
            val statusOk = statusFilter.isEmpty() || note.status.equals(statusFilter, ignoreCase = true)
            val parentOk = parentFilter.isEmpty() ||
                note.parent.equals(parentFilter, ignoreCase = true) ||
                note.parent.startsWith("$parentFilter/", ignoreCase = true)
            val doiOk = doiFilter.isNullOrBlank() || (note.doi?.equals(doiFilter, ignoreCase = true) == true)
            val venueOk = venueFilter.isNullOrBlank() || note.venue.equals(venueFilter, ignoreCase = true)
            val citOk = minCitations == null || note.citationCount >= minCitations
            val retractionOk = when (retraction) {
                "retracted" -> note.isRetracted
                "not-retracted" -> !note.isRetracted
                "unchecked" -> note.doi.isNullOrBlank()
                else -> true
            }
            val oaOk = oaVersion.isNullOrBlank() || note.oaVersion == oaVersion
            val textOk = if (tokens.isEmpty()) {
                true
            } else {
                val haystack = "${note.title}\n${note.summary}\n${note.tags.joinToString(" ")}\n${note.body}".lowercase()
                tokens.all { haystack.contains(it) }
            }
            tagsOk && statusOk && parentOk && doiOk && venueOk && citOk && retractionOk && oaOk && textOk
        }.sortedByDescending { note ->
            var score = 0.0
            if (tokens.isNotEmpty()) {
                val titleLower = note.title.lowercase()
                val bodyLower = note.body.lowercase()
                score += tokens.count { titleLower.contains(it) } * 3.0
                score += tokens.count { bodyLower.contains(it) } * 1.0
            }
            if (note.status == "evergreen") score += 1.5
            if (note.status == "deprecated" || note.status == "stale") score -= 1.0
            score
        }.take(limit)

        val payload = buildJsonArray {
            matches.forEach { n ->
                add(buildJsonObject {
                    put("id", n.id)
                    put("title", n.title)
                    put("path", n.path)
                    put("status", n.status)
                    put("tags", buildJsonArray { n.tags.forEach { add(it) } })
                    put("summary", n.summary)
                    n.doi?.let { put("doi", it) }
                    if (n.venue.isNotBlank()) put("venue", n.venue)
                    put("is_retracted", n.isRetracted)
                    put("word_count", n.wordCount)
                    put("body", n.body)
                })
            }
        }.toString()
        return ToolCallResult(payload)
    }

    private suspend fun handleReadNote(args: JsonObject): ToolCallResult {
        val noteId = args["note_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (noteId.isBlank()) {
            return ToolCallResult("""{"error":"note_id is required"}""", isError = true)
        }
        val note = collectAllNotes().firstOrNull { it.id == noteId }
            ?: return ToolCallResult("""{"error":"Note not found: $noteId"}""", isError = true)

        val payload = buildJsonObject {
            put("id", note.id)
            put("title", note.title)
            put("path", note.path)
            put("status", note.status)
            put("type", note.noteType)
            put("tags", buildJsonArray { note.tags.forEach { add(it) } })
            put("created", note.createdAtEpochMs)
            put("updated", note.updatedAtEpochMs)
            put("word_count", note.wordCount)
            put("summary", note.summary)
            put("source", note.sourceUrl)
            put("parent", note.parent)
            put("body", note.body)
        }.toString()
        return ToolCallResult(payload)
    }

    private suspend fun handleReadMany(args: JsonObject): ToolCallResult {
        val rawIds = args["note_ids"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val ids = rawIds.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (ids.isEmpty()) {
            return ToolCallResult("""{"error":"note_ids is required"}""", isError = true)
        }
        val allById = collectAllNotes().associateBy { it.id }
        val found = mutableListOf<UnifiedNoteRecord>()
        val notFound = mutableListOf<String>()
        ids.forEach { id ->
            val match = allById[id]
            if (match != null) found += match else notFound += id
        }
        val payload = buildJsonObject {
            put("notes", buildJsonArray {
                found.forEach { n ->
                    add(buildJsonObject {
                        put("id", n.id)
                        put("title", n.title)
                        put("status", n.status)
                        put("tags", buildJsonArray { n.tags.forEach { add(it) } })
                        put("word_count", n.wordCount)
                        put("summary", n.summary)
                        put("body", n.body)
                    })
                }
            })
            put("not_found", buildJsonArray { notFound.forEach { add(it) } })
        }.toString()
        return ToolCallResult(payload)
    }

    private suspend fun handleListNotes(args: JsonObject): ToolCallResult {
        val status = args["status"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val tag = args["tag"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val parent = args["parent"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val sort = args["sort"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "updated" }
        val rawLimit = args["limit"]?.jsonPrimitive?.intOrNull ?: 50
        val effectiveLimit = if (rawLimit == 0) Int.MAX_VALUE else rawLimit.coerceIn(1, MAX_RESULTS)

        val filtered = collectAllNotes().filter { note ->
            val statusOk = status.isEmpty() || note.status.equals(status, ignoreCase = true)
            val tagOk = tag.isEmpty() || note.tags.any { it.equals(tag, ignoreCase = true) }
            val parentOk = parent.isEmpty() ||
                note.parent.equals(parent, ignoreCase = true) ||
                note.parent.startsWith("$parent/", ignoreCase = true)
            statusOk && tagOk && parentOk
        }

        val sorted = when (sort) {
            "created" -> filtered.sortedByDescending { it.createdAtEpochMs }
            "title" -> filtered.sortedBy { it.title.lowercase() }
            "words" -> filtered.sortedByDescending { it.wordCount }
            else -> filtered.sortedByDescending { it.updatedAtEpochMs }
        }.take(effectiveLimit)

        val payload = buildJsonArray {
            sorted.forEach { n ->
                add(buildJsonObject {
                    put("id", n.id)
                    put("title", n.title)
                    put("status", n.status)
                    put("tags", buildJsonArray { n.tags.forEach { add(it) } })
                    put("word_count", n.wordCount)
                    put("summary", n.summary)
                })
            }
        }.toString()
        return ToolCallResult(payload)
    }

    private suspend fun handleGetBacklinks(args: JsonObject): ToolCallResult {
        val noteId = args["note_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (noteId.isBlank()) {
            return ToolCallResult("""{"error":"note_id is required"}""", isError = true)
        }
        val notes = collectAllNotes()
        val targetNote = notes.firstOrNull { it.id == noteId }
        val targetTitleLower = targetNote?.title?.trim()?.lowercase()

        val backlinks = buildJsonArray {
            notes.forEach { note ->
                if (note.id == noteId) return@forEach
                val fencedStripped = WikiLinkParser.stripFencedBlocks(note.body)
                fencedStripped.lines().forEachIndexed { idx, line ->
                    val codeSafeLine = WikiLinkParser.stripInlineCode(line, keepLength = true)
                    val refs = WikiLinkParser.WIKI_LINK_RE.findAll(codeSafeLine)
                        .map { it.groupValues[1].trim() }
                        .filter { WikiLinkParser.isValidWikiLinkTarget(it) }
                        .toList()
                    val hits = refs.any { ref ->
                        ref == noteId || (targetTitleLower != null && ref.lowercase() == targetTitleLower)
                    }
                    if (hits) {
                        add(buildJsonObject {
                            put("source_id", note.id)
                            put("title", note.title)
                            put("line", idx + 1)
                            put("context", line.trim().take(200))
                        })
                    }
                }
            }
        }
        val payload = buildJsonObject {
            put("note_id", noteId)
            put("backlinks", backlinks)
            put("count", backlinks.size)
        }.toString()
        return ToolCallResult(payload)
    }

    private suspend fun handleGetHubs(args: JsonObject): ToolCallResult {
        val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 20).coerceIn(1, MAX_RESULTS)
        val notes = collectAllNotes().map { n ->
            VaultNoteEntity(
                id = n.id,
                title = n.title,
                body = n.body,
                status = n.status,
                noteType = n.noteType,
                tagsCsv = n.tags.joinToString(","),
                parent = n.parent,
                summary = n.summary,
                sourceUrl = n.sourceUrl,
                doi = n.doi,
                venue = n.venue,
                citationCount = n.citationCount,
                isRetracted = n.isRetracted,
                oaVersion = n.oaVersion,
                wordCount = n.wordCount,
                createdAtEpochMs = n.createdAtEpochMs,
                updatedAtEpochMs = n.updatedAtEpochMs
            )
        }
        val ranked = VaultGraphRanker.rankVaultNotes(notes)
            .filter { it.inboundLinks > 0 || it.rank > 0.0 }
            .take(limit)

        val payload = buildJsonArray {
            ranked.forEach { hub ->
                add(buildJsonObject {
                    put("id", hub.noteId)
                    put("title", hub.title)
                    put("rank", hub.rank)
                    put("inbound_links", hub.inboundLinks)
                })
            }
        }.toString()
        return ToolCallResult(payload)
    }

    private suspend fun handleVaultStatus(): ToolCallResult {
        val notes = collectAllNotes()
        val byId = notes.associateBy { it.id }
        val byTitleLower = notes.mapNotNull { n ->
            n.title.trim().lowercase().takeIf { it.isNotEmpty() }?.let { it to n.id }
        }.toMap()
        val byStatus = notes.groupingBy { it.status }.eachCount()
        val tagCounts = mutableMapOf<String, Int>()
        notes.forEach { n ->
            n.tags.forEach { t -> tagCounts[t] = (tagCounts[t] ?: 0) + 1 }
        }
        var totalLinks = 0
        var brokenLinks = 0
        notes.forEach { n ->
            val refs = WikiLinkParser.extractValidWikiLinks(n.body, deduplicate = false)
            refs.forEach { target ->
                totalLinks++
                val resolved = byId.containsKey(target) || byTitleLower.containsKey(target.lowercase())
                if (!resolved) brokenLinks++
            }
        }
        val totalWords = notes.sumOf { it.wordCount }
        val investigations = vaultRepository.observeInvestigations().first()
        val sources = vaultRepository.getAllSources(limit = 500)

        val payload = buildJsonObject {
            put("vault_name", "hyperresearch-android")
            put("total_notes", notes.size)
            put("by_status", buildJsonObject { byStatus.forEach { (k, v) -> put(k, v) } })
            put("unique_tags", tagCounts.size)
            put("top_tags", buildJsonArray {
                tagCounts.entries.sortedByDescending { it.value }.take(10).forEach { (tag, count) ->
                    add(buildJsonObject {
                        put("tag", tag)
                        put("count", count)
                    })
                }
            })
            put("total_links", totalLinks)
            put("broken_links", brokenLinks)
            put("total_words", totalWords)
            put("total_sources", sources.size)
            put("total_investigations", investigations.size)
        }.toString()
        return ToolCallResult(payload)
    }

    private suspend fun handleLintVault(args: JsonObject): ToolCallResult {
        val rule = args["rule"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val allRules = listOf(
            "missing-tags",
            "missing-title",
            "missing-summary",
            "empty-notes",
            "broken-links",
            "orphaned-notes",
            "retracted-citations"
        )
        val rules = if (rule.isNotEmpty()) listOf(rule) else allRules
        val notes = collectAllNotes()
        val byId = notes.associateBy { it.id }
        val byTitleLower = notes.mapNotNull { n ->
            n.title.trim().lowercase().takeIf { it.isNotEmpty() }?.let { it to n }
        }.toMap()

        val inboundTargets = mutableSetOf<String>()
        val outboundSources = mutableSetOf<String>()
        val issues = mutableListOf<JsonObject>()

        notes.forEach { n ->
            val refs = WikiLinkParser.extractValidWikiLinks(n.body, deduplicate = true)
            refs.forEach { target ->
                outboundSources += n.id
                val targetNote = byId[target] ?: byTitleLower[target.lowercase()]
                if (targetNote != null) {
                    inboundTargets += targetNote.id
                    if ("retracted-citations" in rules && targetNote.isRetracted) {
                        issues += buildJsonObject {
                            put("rule", "retracted-citations")
                            put("severity", "warning")
                            put("note_id", n.id)
                            put("message", "Links to retracted source [[$target]]")
                        }
                    }
                } else if ("broken-links" in rules) {
                    issues += buildJsonObject {
                        put("rule", "broken-links")
                        put("severity", "warning")
                        put("note_id", n.id)
                        put("message", "Broken: [[$target]]")
                    }
                }
            }
        }

        notes.forEach { n ->
            val isReport = n.id.startsWith("final_report_")
            if ("missing-title" in rules && n.title.isBlank()) {
                issues += buildJsonObject {
                    put("rule", "missing-title")
                    put("severity", "warning")
                    put("note_id", n.id)
                    put("message", "Missing title")
                }
            }
            if ("empty-notes" in rules && (n.body.isBlank() || n.wordCount == 0)) {
                issues += buildJsonObject {
                    put("rule", "empty-notes")
                    put("severity", "warning")
                    put("note_id", n.id)
                    put("message", "Empty note body")
                }
            }
            if ("missing-tags" in rules && !isReport && n.tags.isEmpty()) {
                issues += buildJsonObject {
                    put("rule", "missing-tags")
                    put("severity", "warning")
                    put("note_id", n.id)
                    put("message", "No tags")
                }
            }
            if ("missing-summary" in rules && !isReport && n.summary.isBlank()) {
                issues += buildJsonObject {
                    put("rule", "missing-summary")
                    put("severity", "warning")
                    put("note_id", n.id)
                    put("message", "No summary")
                }
            }
            if ("retracted-citations" in rules && n.isRetracted) {
                issues += buildJsonObject {
                    put("rule", "retracted-citations")
                    put("severity", "warning")
                    put("note_id", n.id)
                    put("message", "Source marked retracted")
                }
            }
            if ("orphaned-notes" in rules && !isReport && n.id !in inboundTargets && n.id !in outboundSources) {
                issues += buildJsonObject {
                    put("rule", "orphaned-notes")
                    put("severity", "info")
                    put("note_id", n.id)
                    put("message", "No links")
                }
            }
        }

        val warnings = issues.count { it["severity"]?.jsonPrimitive?.contentOrNull == "warning" }
        val payload = buildJsonObject {
            put("issues", buildJsonArray { issues.forEach { add(it) } })
            put("total", issues.size)
            put("warnings", warnings)
        }.toString()
        return ToolCallResult(payload)
    }

    private suspend fun handleCheckSource(args: JsonObject): ToolCallResult {
        val url = args["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (url.isBlank()) {
            return ToolCallResult("""{"error":"url is required"}""", isError = true)
        }
        val canonicalTarget = IndependenceAuditor.canonicalUrl(url)
        val existing = vaultRepository.getSourceByUrl(url)
            ?: vaultRepository.getAllSources(limit = 500).firstOrNull {
                IndependenceAuditor.canonicalUrl(it.url) == canonicalTarget
            }
        return if (existing != null) {
            val payload = buildJsonObject {
                put("exists", true)
                put("url", existing.url)
                put("canonical_url", canonicalTarget)
                put("note_id", existing.id)
                put("domain", extractDomain(existing.url))
                put("fetched_at", existing.fetchedAtEpochMs)
                put("provider", existing.provider)
                existing.oaVersion?.let { put("oa_version", it) }
            }.toString()
            ToolCallResult(payload)
        } else {
            val payload = buildJsonObject {
                put("exists", false)
                put("url", url)
                put("canonical_url", canonicalTarget)
            }.toString()
            ToolCallResult(payload)
        }
    }

    private suspend fun handleListSources(args: JsonObject): ToolCallResult {
        val domainFilter = args["domain"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
        val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 50).coerceIn(1, MAX_RESULTS)
        val rows = vaultRepository.getAllSources(limit = 500)
            .filter { src ->
                if (domainFilter.isEmpty()) true
                else extractDomain(src.url).lowercase().let { it == domainFilter || it.endsWith(".$domainFilter") }
            }
            .take(limit)

        val payload = buildJsonArray {
            rows.forEach { src ->
                add(buildJsonObject {
                    put("url", src.url)
                    put("note_id", src.id)
                    put("domain", extractDomain(src.url))
                    put("fetched_at", src.fetchedAtEpochMs)
                    put("provider", src.provider)
                    put("status", if (src.isRetracted) "retracted" else "active")
                    src.oaVersion?.let { put("oa_version", it) }
                    put("independence_score", src.independenceScore)
                })
            }
        }.toString()
        return ToolCallResult(payload)
    }

    private suspend fun handleFetchUrl(args: JsonObject): ToolCallResult {
        val url = args["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (url.isBlank()) {
            return ToolCallResult("""{"ok":false,"error":"url is required","error_code":"INVALID_URL"}""", isError = true)
        }
        val canonicalTarget = IndependenceAuditor.canonicalUrl(url)
        val duplicateByUrl = vaultRepository.getSourceByUrl(url)
            ?: vaultRepository.getAllSources(limit = 500).firstOrNull {
                IndependenceAuditor.canonicalUrl(it.url) == canonicalTarget
            }
        if (duplicateByUrl != null) {
            return ToolCallResult(
                """{"ok":false,"error":"URL already exists in vault: ${duplicateByUrl.url}","error_code":"DUPLICATE_URL","note_id":"${duplicateByUrl.id}"}""",
                isError = true
            )
        }
        val tags = splitCsv(args["tags"]?.jsonPrimitive?.contentOrNull.orEmpty())
        val provider = args["provider"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "mcp-fetch" }

        val extracted = contentExtractor.fetchAndExtract(
            url = url,
            settings = settingsRepository.settings.value
        ) ?: return ToolCallResult(
            """{"ok":false,"error":"Failed to fetch or extract public HTTP/HTTPS content from $url","error_code":"FETCH_ERROR"}""",
            isError = true
        )

        val now = System.currentTimeMillis()
        val noteId = allocateUniqueNoteId(extracted.title.ifBlank { extractDomain(url) })
        val invId = vaultRepository.ensureAdHocInvestigationId()
        val summary = extracted.rawText.lineSequence().firstOrNull { it.isNotBlank() }?.take(220).orEmpty()

        val source = SourceEntity(
            id = noteId,
            investigationId = invId,
            title = extracted.title,
            url = extracted.url,
            doi = extracted.detectedDoi,
            provider = provider,
            sourceTier = "unknown",
            qualityScore = 0.65,
            isRetracted = false,
            summary = summary,
            rawBody = extracted.rawText,
            untrustedWrappedBody = extracted.wrappedForLlm,
            fetchedAtEpochMs = now,
            oaUrl = extracted.oaUrl,
            oaSource = extracted.oaSource,
            oaVersion = extracted.oaVersion,
            oaRecoveryKind = extracted.oaRecoveryKind
        )
        vaultRepository.saveSources(listOf(source))

        val note = VaultNoteEntity(
            id = noteId,
            title = extracted.title,
            body = extracted.wrappedForLlm,
            status = "draft",
            noteType = "source",
            tagsCsv = tags.joinToString(","),
            parent = "sources",
            summary = summary,
            sourceUrl = extracted.url,
            doi = extracted.detectedDoi,
            oaVersion = extracted.oaVersion.orEmpty(),
            wordCount = countWords(extracted.rawText),
            createdAtEpochMs = now,
            updatedAtEpochMs = now
        )
        vaultRepository.saveNote(note)

        val payload = buildJsonObject {
            put("ok", true)
            put("data", buildJsonObject {
                put("note_id", noteId)
                put("title", extracted.title)
                put("url", extracted.url)
                put("canonical_url", canonicalTarget)
                put("path", "research/notes/$noteId.md")
                extracted.detectedDoi?.let { put("doi", it) }
                put("content_type", extracted.contentType)
                put("word_count", note.wordCount)
                if (extracted.oaUrl != null) {
                    put("oa", buildJsonObject {
                        put("url", extracted.oaUrl)
                        extracted.oaSource?.let { put("source", it) }
                        extracted.oaVersion?.let { put("version", it) }
                        extracted.oaRecoveryKind?.let { put("recovery_kind", it) }
                    })
                }
            })
        }.toString()
        return ToolCallResult(payload)
    }

    private suspend fun handleCreateNote(args: JsonObject): ToolCallResult {
        val title = args["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val body = args["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (title.isBlank() || body.isBlank()) {
            return ToolCallResult("""{"ok":false,"error":"title and body are required"}""", isError = true)
        }
        val tags = splitCsv(args["tags"]?.jsonPrimitive?.contentOrNull.orEmpty())
        val source = args["source"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val rawSummary = args["summary"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val summary = rawSummary.ifBlank {
            body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }?.take(200).orEmpty()
        }

        val now = System.currentTimeMillis()
        val noteId = allocateUniqueNoteId(title)
        val note = VaultNoteEntity(
            id = noteId,
            title = title,
            body = body,
            status = "draft",
            noteType = "note",
            tagsCsv = tags.joinToString(","),
            parent = "",
            summary = summary,
            sourceUrl = source,
            wordCount = countWords(body),
            createdAtEpochMs = now,
            updatedAtEpochMs = now
        )
        vaultRepository.saveNote(note)

        val payload = buildJsonObject {
            put("ok", true)
            put("data", buildJsonObject {
                put("note_id", noteId)
                put("title", title)
                put("path", "research/notes/$noteId.md")
            })
        }.toString()
        return ToolCallResult(payload)
    }

    private suspend fun handleUpdateNote(args: JsonObject): ToolCallResult {
        val noteId = args["note_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (noteId.isBlank()) {
            return ToolCallResult("""{"ok":false,"error":"note_id is required","error_code":"INVALID_PARAMS"}""", isError = true)
        }
        val status = args["status"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val addTags = splitCsv(args["add_tags"]?.jsonPrimitive?.contentOrNull.orEmpty())
        val removeTags = splitCsv(args["remove_tags"]?.jsonPrimitive?.contentOrNull.orEmpty())
        val summary = args["summary"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

        val validStatuses = setOf("draft", "review", "evergreen", "stale", "deprecated", "archive")
        if (status.isNotEmpty() && status !in validStatuses) {
            return ToolCallResult(
                """{"ok":false,"error":"Invalid status '$status'. Must be one of: ${validStatuses.joinToString(", ")}","error_code":"INVALID_STATUS"}""",
                isError = true
            )
        }

        if (noteId.startsWith("final_report_")) {
            return ToolCallResult(
                """{"ok":false,"error":"Refused to modify frontmatterless final report: $noteId","error_code":"REPORT_WITHOUT_FRONTMATTER"}""",
                isError = true
            )
        }

        val existing = vaultRepository.getNoteById(noteId)
            ?: return ToolCallResult("""{"ok":false,"error":"Note not found: $noteId","error_code":"NOT_FOUND"}""", isError = true)

        val currentTags = splitCsv(existing.tagsCsv).toMutableList()
        val changes = mutableListOf<String>()

        val newStatus = if (status.isNotEmpty() && status != existing.status) {
            changes += "status=$status"
            status
        } else {
            existing.status
        }

        addTags.forEach { t ->
            if (!currentTags.contains(t)) {
                currentTags += t
                changes += "+tag:$t"
            }
        }
        removeTags.forEach { t ->
            if (currentTags.remove(t)) {
                changes += "-tag:$t"
            }
        }

        val newSummary = if (summary.isNotEmpty()) {
            changes += "summary"
            summary
        } else {
            existing.summary
        }

        if (changes.isEmpty()) {
            return ToolCallResult(
                buildJsonObject {
                    put("ok", true)
                    put("data", buildJsonObject {
                        put("note_id", noteId)
                        put("changes", buildJsonArray {})
                    })
                }.toString()
            )
        }

        vaultRepository.saveNote(
            existing.copy(
                status = newStatus,
                tagsCsv = currentTags.joinToString(","),
                summary = newSummary,
                updatedAtEpochMs = System.currentTimeMillis()
            )
        )

        val payload = buildJsonObject {
            put("ok", true)
            put("data", buildJsonObject {
                put("note_id", noteId)
                put("changes", buildJsonArray { changes.forEach { add(it) } })
            })
        }.toString()
        return ToolCallResult(payload)
    }

    private suspend fun handleDeepResearch(args: JsonObject): ToolCallResult {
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
        tracked.job = researchScope.launch {
            try {
                pipelineEngine.runInvestigation(query, tier, modality, settingsRepository.settings.value)
                    .collect { event ->
                        tracked.vaultTag = event.vaultTag
                        tracked.currentStep = "${event.step.stepCode}: ${event.message}"
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                tracked.currentStep = "FAILED: ${t.message ?: t::class.simpleName ?: "error"}"
                vaultRepository.logMcpEvent(
                    direction = "ERR/PIPELINE",
                    method = "deep_research",
                    detail = "job=$jobId failed: ${t.message ?: t::class.simpleName}"
                )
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
        return ToolCallResult(payload)
    }

    private suspend fun handleSearchVault(args: JsonObject): ToolCallResult {
        val query = args["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 10).coerceIn(1, MAX_RESULTS)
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
        return ToolCallResult(payload)
    }

    private suspend fun handleVerifyCitations(args: JsonObject): ToolCallResult {
        val investigationId = args["investigation_id"]?.jsonPrimitive?.contentOrNull
            ?: vaultRepository.observeInvestigations().first().firstOrNull()?.id
            ?: return ToolCallResult("""{"error":"No investigations in vault"}""", isError = true)

        val report = vaultRepository.getReport(investigationId)
            ?: return ToolCallResult("""{"error":"No synthesized report found for $investigationId"}""", isError = true)
        val sources = vaultRepository.getSources(investigationId)
        val quotes = vaultRepository.getQuotes(investigationId)
        val claims = vaultRepository.getClaims(investigationId)
        val findings = CiteChecker.verifyCitations(report.markdownContent, sources, quotes, claims)
        val summary = buildJsonObject {
            put("investigation_id", investigationId)
            put("total_bindings", findings.size)
            put("unresolved_count", findings.count { it.verdict.label == "unresolved" })
            put("needs_llm_count", findings.count { it.verdict.label == "needs-llm" })
            put("findings", json.parseToJsonElement(json.encodeToString(findings)))
        }.toString()
        return ToolCallResult(summary)
    }

    private suspend fun handleGetResearchStatus(args: JsonObject): ToolCallResult {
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
            if (inv.status.equals("RUNNING", ignoreCase = true)) {
                put("poll_after_seconds", 8)
                put("note", "Investigation is actively running. Wait 8 seconds before calling get_research_status again.")
            }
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
        return ToolCallResult(payload)
    }

    private suspend fun allocateUniqueNoteId(title: String): String {
        val baseSlug = slugify(title).take(48).ifBlank { "note" }
        val existingIds = collectAllNotes().mapTo(mutableSetOf()) { it.id }
        if (baseSlug !in existingIds) return baseSlug
        var suffix = 2
        while ("$baseSlug-$suffix" in existingIds) suffix++
        return "$baseSlug-$suffix"
    }

    private fun slugify(text: String): String =
        text.lowercase()
            .replace(Regex("""[^a-z0-9]+"""), "-")
            .trim('-')
            .ifBlank { "note" }

    private fun splitCsv(raw: String): List<String> =
        raw.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()

    private fun countWords(text: String): Int =
        text.trim().split(Regex("""\s+""")).count { it.isNotBlank() }

    private fun extractDomain(rawUrl: String): String =
        runCatching { URI(rawUrl).host.orEmpty().removePrefix("www.") }.getOrDefault("")

    private fun buildToolDefinitions(): JsonArray = buildJsonArray {
        add(toolSchema(
            name = "search_notes",
            description = "Search the research base by text and metadata filters. Returns matching notes with titles, summaries, and full bodies.",
            properties = buildJsonObject {
                put("query", prop("string", "Search text; omit to browse matching metadata without a text constraint"))
                put("tag", prop("string", "Filter by tag (comma-separated for multiple, AND logic)"))
                put("status", propEnum("Filter by status", listOf("draft", "review", "evergreen", "stale", "deprecated", "archive")))
                put("parent", prop("string", "Filter by parent topic (e.g. ml/deep-learning)"))
                put("limit", propInt("Max results to return (default 10, max 200)", defaultVal = 10, min = 1, max = MAX_RESULTS))
                put("doi", prop("string", "Exact DOI or arXiv ID (case-insensitive)"))
                put("venue", prop("string", "Exact publication venue (case-insensitive)"))
                put("min_citations", propInt("Minimum known citation count (nonnegative)", min = 0))
                put("retraction", propEnum("Retraction filter", listOf("retracted", "not-retracted", "unchecked")))
                put("oa_version", propEnum("Open access text version", listOf("submittedVersion", "acceptedVersion", "publishedVersion")))
            },
            required = emptyList()
        ))
        add(toolSchema(
            name = "read_note",
            description = "Read a single note by ID. Returns full metadata and body content.",
            properties = buildJsonObject {
                put("note_id", prop("string", "The note slug ID (e.g. transformer-architecture)"))
            },
            required = listOf("note_id")
        ))
        add(toolSchema(
            name = "read_many",
            description = "Read multiple notes at once. Pass comma-separated IDs.",
            properties = buildJsonObject {
                put("note_ids", prop("string", "Comma-separated note IDs (e.g. auth-flow,session-mgmt)"))
            },
            required = listOf("note_ids")
        ))
        add(toolSchema(
            name = "list_notes",
            description = "List notes with optional filters. Returns summaries without bodies.",
            properties = buildJsonObject {
                put("status", prop("string", "Filter by status"))
                put("tag", prop("string", "Filter by tag"))
                put("parent", prop("string", "Filter by parent topic"))
                put("sort", propEnum("Sort order", listOf("created", "updated", "title", "words")))
                put("limit", propInt("Max results (default 50, 0 for all)", defaultVal = 50, min = 0, max = MAX_RESULTS))
            },
            required = emptyList()
        ))
        add(toolSchema(
            name = "get_backlinks",
            description = "Get all notes that link TO a given note via [[wiki-links]].",
            properties = buildJsonObject {
                put("note_id", prop("string", "The target note ID"))
            },
            required = listOf("note_id")
        ))
        add(toolSchema(
            name = "get_hubs",
            description = "Get the most-linked-to notes in the research base (hub notes).",
            properties = buildJsonObject {
                put("limit", propInt("Max results (default 20, max 200)", defaultVal = 20, min = 1, max = MAX_RESULTS))
            },
            required = emptyList()
        ))
        add(toolSchema(
            name = "vault_status",
            description = "Get vault health overview: note counts, tag distribution, link stats, and word count.",
            properties = buildJsonObject {},
            required = emptyList()
        ))
        add(toolSchema(
            name = "lint_vault",
            description = "Run health checks on the vault (missing-tags, missing-title, missing-summary, empty-notes, broken-links, orphaned-notes, retracted-citations).",
            properties = buildJsonObject {
                put("rule", propEnum("Specific rule to check (omit or empty for all)", listOf("", "missing-tags", "missing-title", "missing-summary", "empty-notes", "broken-links", "orphaned-notes", "retracted-citations")))
            },
            required = emptyList()
        ))
        add(toolSchema(
            name = "check_source",
            description = "Check if a URL has already been fetched into the research base.",
            properties = buildJsonObject {
                put("url", prop("string", "The URL to check"))
            },
            required = listOf("url")
        ))
        add(toolSchema(
            name = "list_sources",
            description = "List fetched web and academic sources, optionally filtered by domain.",
            properties = buildJsonObject {
                put("domain", prop("string", "Filter by domain (e.g. arxiv.org). Leave empty for all."))
                put("limit", propInt("Max results (default 50, max 200)", defaultVal = 50, min = 1, max = MAX_RESULTS))
            },
            required = emptyList()
        ))
        add(toolSchema(
            name = "fetch_url",
            description = "Fetch a URL, extract clean HTML/PDF text wrapped in <untrusted-source>, and save as a research note.",
            properties = buildJsonObject {
                put("url", prop("string", "The public HTTP/HTTPS URL to fetch"))
                put("tags", prop("string", "Comma-separated tags (e.g. ml,transformers)"))
                put("provider", prop("string", "Web provider override (leave empty for default)"))
            },
            required = listOf("url")
        ))
        add(toolSchema(
            name = "create_note",
            description = "Create a new research note in the Room vault.",
            properties = buildJsonObject {
                put("title", prop("string", "Note title"))
                put("body", prop("string", "Note body content (markdown)"))
                put("tags", prop("string", "Comma-separated tags"))
                put("source", prop("string", "Source URL (if from the web)"))
                put("summary", prop("string", "One-line summary (auto-extracted if empty)"))
            },
            required = listOf("title", "body")
        ))
        add(toolSchema(
            name = "update_note",
            description = "Update a note's status, tags, or summary.",
            properties = buildJsonObject {
                put("note_id", prop("string", "The note ID to update"))
                put("status", propEnum("New status", listOf("draft", "review", "evergreen", "stale", "deprecated", "archive")))
                put("add_tags", prop("string", "Comma-separated tags to add"))
                put("remove_tags", prop("string", "Comma-separated tags to remove"))
                put("summary", prop("string", "New summary text"))
            },
            required = listOf("note_id")
        ))
        add(toolSchema(
            name = "deep_research",
            description = "Launch a tier-adaptive 16-step Hyperresearch investigation (LIGHT 5-step or FULL 16-step).",
            properties = buildJsonObject {
                put("query", prop("string", "Canonical research question"))
                put("tier", propEnum("Pipeline tier", listOf("LIGHT", "FULL")))
                put("modality", propEnum("Research modality", listOf("collect", "synthesize", "compare", "forecast")))
            },
            required = listOf("query")
        ))
        add(toolSchema(
            name = "search_vault",
            description = "Search saved vault sources by keyword, title, summary, or DOI (max 200 results).",
            properties = buildJsonObject {
                put("query", prop("string", "Search query"))
                put("limit", propInt("Max results (1..200)", defaultVal = 10, min = 1, max = MAX_RESULTS))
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

    private fun propEnum(description: String, values: List<String>): JsonObject = buildJsonObject {
        put("type", "string")
        put("description", description)
        put("enum", buildJsonArray { values.forEach { add(it) } })
    }

    private fun propInt(
        description: String,
        defaultVal: Int? = null,
        min: Int? = null,
        max: Int? = null
    ): JsonObject = buildJsonObject {
        put("type", "integer")
        put("description", description)
        defaultVal?.let { put("default", it) }
        min?.let { put("minimum", it) }
        max?.let { put("maximum", it) }
    }

    companion object {
        private const val MAX_RESULTS = 200
        private const val SSE_HEARTBEAT_INTERVAL_MS = 15_000L
        private const val STREAMABLE_SESSION_IDLE_MS = 1_800_000L
    }
}

