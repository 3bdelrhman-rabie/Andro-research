package com.hyperresearch.android.mcp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class JsonRpcRequest(
    val jsonrpc: String = "2.0",
    val id: JsonElement? = null,
    val method: String? = null,
    val params: JsonObject? = null,
    val result: JsonElement? = null,
    val error: JsonRpcError? = null
)

@Serializable
data class JsonRpcResponse(
    val jsonrpc: String = "2.0",
    val id: JsonElement? = null,
    val result: JsonElement? = null,
    val error: JsonRpcError? = null
)

@Serializable
data class JsonRpcError(
    val code: Int,
    val message: String,
    val data: JsonElement? = null
)

data class McpServerStatus(
    val running: Boolean = false,
    val host: String = "0.0.0.0",
    val port: Int = 8080,
    val activeConnections: Int = 0,
    val lastError: String? = null
) {
    val sseEndpointUrl: String get() = "http://localhost:$port/sse"
    val streamableEndpointUrl: String get() = "http://localhost:$port/mcp"
    val clientConfigJson: String
        get() = """
            {
              "mcpServers": {
                "hyperresearch": {
                  "transport": "sse",
                  "url": "http://localhost:$port/sse"
                }
              }
            }
        """.trimIndent()
}


