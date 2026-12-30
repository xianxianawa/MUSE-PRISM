package com.muse.core.noderuntime

import com.muse.core.model.ProviderError
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeProtocolTest {

    @Test
    fun request_serializesIdProviderOpArgs() {
        val args = buildJsonObject { put("keyword", "周杰伦") }
        val line = NodeProtocol.request(7L, "netease", "search", args)
        val obj = NodeProtocol.json.parseToJsonElement(line).let { it as kotlinx.serialization.json.JsonObject }
        assertEquals(JsonPrimitive(7L), obj["id"])
        assertEquals(JsonPrimitive("netease"), obj["provider"])
        assertEquals(JsonPrimitive("search"), obj["op"])
        assertEquals(args, obj["args"])
        assertFalse("无凭据时不应出现 credentials 字段", obj.containsKey("credentials"))
    }

    @Test
    fun request_includesCredentialsWhenPresent() {
        val creds = buildJsonObject { put("MUSIC_U", "secret") }
        val line = NodeProtocol.request(1L, "netease", "search", buildJsonObject {}, creds)
        assertTrue(line.contains("\"credentials\":{\"MUSIC_U\":\"secret\"}"))
    }

    @Test
    fun parseResponse_okWithData() {
        val r = NodeProtocol.parseResponse("""{"id":3,"ok":true,"data":{"songs":[]}}""").getOrThrow()
        assertEquals(3L, r.id)
        assertTrue(r.ok)
        assertEquals("""{"songs":[]}""", NodeProtocol.json.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), r.data!!))
    }

    @Test
    fun parseResponse_errorWithCookieUpdates() {
        val r = NodeProtocol.parseResponse(
            """{"id":4,"ok":false,"error":{"code":"AUTH_EXPIRED","message":"登录过期"},"cookieUpdates":{"MUSIC_U":"new"}}""",
        ).getOrThrow()
        assertFalse(r.ok)
        assertEquals("AUTH_EXPIRED", (r.error!!["code"] as JsonPrimitive).content)
        assertEquals("new", (r.cookieUpdates!!["MUSIC_U"] as JsonPrimitive).content)
    }

    @Test
    fun parseResponse_eventReady() {
        val r = NodeProtocol.parseResponse("""{"event":"ready","data":{"node":"v18.20.4"}}""").getOrThrow()
        assertEquals("ready", r.event)
        assertEquals(0L, r.id)
    }

    @Test
    fun parseResponse_rejectsNonJson() {
        assertTrue(NodeProtocol.parseResponse("not json").isFailure)
        assertTrue(NodeProtocol.parseResponse("""{"ok":true}""").isFailure) // 缺 id
    }

    @Test
    fun toProviderError_mapsCodes() {
        assertTrue(NodeProtocol.toProviderError(err("AUTH_EXPIRED")) is ProviderError.AuthExpired)
        assertTrue(NodeProtocol.toProviderError(err("X", authExpired = true)) is ProviderError.AuthExpired)
        val rate = NodeProtocol.toProviderError(err("RATE_LIMITED", retryAfterMs = 5000L))
        assertTrue(rate is ProviderError.RateLimited)
        assertEquals(5000L, (rate as ProviderError.RateLimited).retryAfterMs)
        assertTrue(NodeProtocol.toProviderError(err("TIMEOUT")) is ProviderError.Timeout)
        // NETWORK 要带上插件给的具体提示（「请检查网络」），不能被固定文案吞掉
        val net = NodeProtocol.toProviderError(err("NETWORK", "网络连接失败，请检查网络后重试"))
        assertTrue(net is ProviderError.Network)
        assertEquals("网络连接失败，请检查网络后重试", net.message)
        assertTrue(NodeProtocol.toProviderError(err("UNSUPPORTED", "foo")) is ProviderError.Unsupported)
        assertTrue(NodeProtocol.toProviderError(err("INVALID_ARGUMENT", "bad")) is ProviderError.InvalidArgument)
        val upstream = NodeProtocol.toProviderError(err("301", "需要登录"))
        assertTrue(upstream is ProviderError.Upstream)
        assertEquals(301, (upstream as ProviderError.Upstream).code)
    }

    @Test
    fun redact_masksSensitiveValues() {
        val raw = """{"cookie":"MUSIC_U=abc","token":"xyz","keyword":"ok"}"""
        val out = DefaultNodeBridge.redact(raw)
        assertFalse(out.contains("abc"))
        assertFalse(out.contains("xyz"))
        assertTrue(out.contains("ok"))
        assertTrue(out.contains("<redacted>"))
    }

    private fun err(code: String, message: String = "x", authExpired: Boolean = false, retryAfterMs: Long? = null) =
        buildJsonObject {
            put("code", code)
            put("message", message)
            if (authExpired) put("authExpired", true)
            if (retryAfterMs != null) put("retryAfterMs", retryAfterMs)
        }
}
