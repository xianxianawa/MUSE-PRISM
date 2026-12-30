package com.muse.core.noderuntime

import com.muse.core.model.ProviderError
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Provider 脚本桥接（MUSE_PROVIDER_TECH_DESIGN.md §10.2）。
 * 每个 Node 插件对应一个 NodeBridge；凭据在请求时从 [CredentialSource] 取出注入，响应里的
 * `cookieUpdates` 回写给 [CredentialSource]，Node 侧不落盘。
 */
interface NodeBridge {
    val isReady: Boolean

    /**
     * 调用插件的某个操作。
     * 返回值的 JSON 类型由 op 决定：绝大多数是对象，`discover` / `categories` 是数组。
     * @throws ProviderError 脚本返回 `{ ok: false, error }` 时按 code 映射；超时抛 [ProviderError.Timeout]
     */
    suspend fun call(operation: String, args: JsonObject): JsonElement

    fun dispose()
}

/** 凭据来源抽象（实现方在 core:provider 的 CredentialStore） */
interface CredentialSource {
    fun get(providerId: String, field: String): String?
    fun put(providerId: String, field: String, value: String)
    /** 该 Provider 的全部凭据（字段名 → 值） */
    fun all(providerId: String): Map<String, String> = emptyMap()
}

/**
 * 持有 [NodeRuntime] 单例的桥接实现。多个 NodeBridge 共享一个 Node 进程。
 */
class DefaultNodeBridge(
    private val runtime: NodeRuntime,
    private val providerId: String,
    private val credentials: CredentialSource,
    /** null = 把该 Provider 的全部凭据都发给插件（Rhine v2 插件的不透明 cookie 罐） */
    private val credentialFields: List<String>?,
    private val timeoutMs: Long = NodeRuntime.DEFAULT_TIMEOUT_MS,
) : NodeBridge {

    override val isReady: Boolean get() = runtime.isReady.value

    override suspend fun call(operation: String, args: JsonObject): JsonElement {
        val creds = JsonObject(
            if (credentialFields == null) {
                credentials.all(providerId).mapValues { JsonPrimitive(it.value) }
            } else {
                credentialFields.mapNotNull { f ->
                    credentials.get(providerId, f)?.let { f to JsonPrimitive(it) }
                }.toMap()
            },
        )
        val resp = runtime.request(providerId, operation, args, creds, timeoutMs).getOrElse { e ->
            throw e as? ProviderError ?: ProviderError.Upstream(-1, e.message ?: "桥接失败")
        }
        // 回写 cookie 更新
        resp.cookieUpdates?.forEach { (k, v) ->
            (v as? JsonPrimitive)?.contentOrNull?.let { credentials.put(providerId, k, it) }
        }
        if (!resp.ok) throw NodeProtocol.toProviderError(resp.error)
        return resp.data ?: JsonObject(emptyMap())
    }

    override fun dispose() {
        // 生命周期由 NodeRuntime 管理，这里不做单插件卸载
    }

    companion object {
        /** 日志脱敏：匹配 cookie/token 等敏感 key */
        private val SENSITIVE = Regex(
            """("(?:cookie|set-cookie|token|authorization|password|secret|music_u|csrf)"\s*:\s*")[^"]*""",
            RegexOption.IGNORE_CASE,
        )

        fun redact(text: String): String = SENSITIVE.replace(text, """$1<redacted>""")
    }
}
