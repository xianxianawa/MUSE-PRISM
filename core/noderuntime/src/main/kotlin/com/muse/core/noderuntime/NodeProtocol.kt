package com.muse.core.noderuntime

import com.muse.core.model.ProviderError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Node 桥接协议（MUSE_PROVIDER_TECH_DESIGN.md §10.2）。
 *
 * 请求：`{ id, provider, op, args, credentials? }`
 * 响应：`{ id, ok, data? | error: { code, message, authExpired?, retryAfterMs? }, cookieUpdates? }`
 *
 * 所有消息都是单行 JSON；凭据只在请求方向出现，**不写日志**。
 */
object NodeProtocol {

    /** worker 启动后发的第一条消息 */
    const val OP_READY = "__ready"
    /** 通用 ping，用于健康检查 */
    const val OP_PING = "__ping"
    /** 列出已加载的插件及其 manifest 摘要 */
    const val OP_PLUGINS = "__plugins"

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = false
    }

    fun request(id: Long, provider: String, op: String, args: JsonObject, credentials: JsonObject? = null): String {
        val obj = buildJsonObject {
            put("id", id)
            put("provider", provider)
            put("op", op)
            put("args", args)
            if (credentials != null && credentials.isNotEmpty()) put("credentials", credentials)
        }
        return json.encodeToString(JsonObject.serializer(), obj)
    }

    /** 解析 worker 发来的一行；非法行返回 null 并附带原因 */
    fun parseResponse(line: String): Result<RawResponse> {
        val obj = try {
            json.parseToJsonElement(line).jsonObject
        } catch (e: Exception) {
            return Result.failure(ProtocolException("非 JSON 响应", e))
        }
        val event = (obj["event"] as? JsonPrimitive)?.contentOrNull
        // 事件消息（event 非空）允许无 id；普通响应必须有
        val id = (obj["id"] as? JsonPrimitive)?.longOrNull
            ?: if (event != null) 0L else return Result.failure(ProtocolException("响应缺少 id"))
        val ok = (obj["ok"] as? JsonPrimitive)?.booleanOrNull ?: false
        val error = obj["error"] as? JsonObject
        val data = obj["data"]
        val cookieUpdates = obj["cookieUpdates"] as? JsonObject
        return Result.success(RawResponse(id, ok, data, error, cookieUpdates, event))
    }

    /** 把 worker 的 error 对象映射为 ProviderError */
    fun toProviderError(error: JsonObject?): ProviderError {
        if (error == null) return ProviderError.Upstream(-1, "未知错误")
        val code = (error["code"] as? JsonPrimitive)?.contentOrNull
        val message = (error["message"] as? JsonPrimitive)?.contentOrNull ?: "未知错误"
        val authExpired = (error["authExpired"] as? JsonPrimitive)?.booleanOrNull == true
        val retryAfterMs = (error["retryAfterMs"] as? JsonPrimitive)?.longOrNull
        return when {
            authExpired || code == "AUTH_EXPIRED" -> ProviderError.AuthExpired(message)
            code == "RATE_LIMITED" -> ProviderError.RateLimited(retryAfterMs ?: 0L)
            code == "TIMEOUT" -> ProviderError.Timeout()
            code == "NETWORK" -> ProviderError.Network(message, ProviderError.Upstream(-1, message))
            code == "UNSUPPORTED" -> ProviderError.Unsupported(message)
            code == "INVALID_ARGUMENT" -> ProviderError.InvalidArgument(message)
            code == "PLUGIN_NOT_FOUND" -> ProviderError.Unsupported(message)
            else -> ProviderError.Upstream(
                code?.filter { ch -> ch.isDigit() }?.toIntOrNull() ?: -1,
                message,
            )
        }
    }

    class ProtocolException(message: String, cause: Throwable? = null) : Exception(message, cause)

    data class RawResponse(
        val id: Long,
        val ok: Boolean,
        val data: JsonElement?,
        val error: JsonObject?,
        val cookieUpdates: JsonObject?,
        val event: String?,
    )
}
