package com.muse.core.provider.node

import com.muse.core.model.ProviderError
import com.muse.core.model.QrPollResult
import com.muse.core.noderuntime.NodeBridge
import com.muse.core.plugin.PluginEntry
import com.muse.core.plugin.PluginManifest
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 按 operation 返回预设 JSON 的假桥接（值可以是对象也可以是数组） */
private class ScriptedBridge(private val responses: Map<String, JsonElement>) : NodeBridge {
    override val isReady = true
    val calls = mutableListOf<Pair<String, JsonObject>>()
    override suspend fun call(operation: String, args: JsonObject): JsonElement {
        calls += operation to args
        return responses[operation] ?: error("unexpected op $operation")
    }
    override fun dispose() = Unit
}

class NodeProviderLoginTest {

    private val manifest = PluginManifest(
        apiVersion = "1.0",
        id = "netease",
        version = "2.0.0",
        entry = PluginEntry("plugin.cjs", "0".repeat(64), 1),
    )

    private fun provider(bridge: NodeBridge) = NodeProvider.fromManifest(manifest, bridge)

    private fun json(s: String): JsonObject = Json.parseToJsonElement(s) as JsonObject

    @Test
    fun discover_decodesTopLevelArray() = runTest {
        // 插件的 discover / categories 直接返回数组（不是 {items:[...]}），
        // 之前 NodeBridge 把非对象 data 丢成空对象 → 分区列表永远为空
        val bridge = ScriptedBridge(
            mapOf("discover" to Json.parseToJsonElement("""[{"id":"latest","name":"最新专辑"},{"id":"all","name":"全部专辑"}]""")),
        )
        val tabs = provider(bridge).discover()
        assertEquals(listOf("latest", "all"), tabs.map { it.id })
        assertEquals("最新专辑", tabs[0].name)
    }

    @Test
    fun beginQrLogin_decodesSessionWithKey() = runTest {
        val bridge = ScriptedBridge(
            mapOf(
                "loginBegin" to json(
                    """{"qrUrl":"https://music.163.com/login?codekey=k1","qrImage":"data:image/png;base64,AAAA","key":"k1","expiresInMs":300000}""",
                ),
            ),
        )
        val session = provider(bridge).beginQrLogin()
        assertEquals("k1", session.key)
        assertTrue(session.qrImage.startsWith("data:image/png;base64,"))
        assertEquals(300_000L, session.expiresInMs)
    }

    @Test
    fun pollQrLogin_mapsPendingStates() = runTest {
        val cases = listOf(
            "waiting" to QrPollResult.Waiting,
            "scanned" to QrPollResult.Scanned,
            "expired" to QrPollResult.Expired,
        )
        for ((pending, expected) in cases) {
            val bridge = ScriptedBridge(mapOf("loginPoll" to json("""{"pending":"$pending","message":"x"}""")))
            val result = provider(bridge).pollQrLogin("k1")
            assertEquals(expected, result)
            // key 必须随请求传给插件
            assertEquals("k1", (bridge.calls.single().second["key"] as JsonPrimitive).content)
        }
    }

    @Test
    fun pollQrLogin_successWhenAccountObjectReturned() = runTest {
        val bridge = ScriptedBridge(
            mapOf("loginPoll" to json("""{"uid":"1","nickname":"nick","isVip":true}""")),
        )
        val result = provider(bridge).pollQrLogin("k1")
        assertTrue(result is QrPollResult.Success)
        assertEquals("nick", (result as QrPollResult.Success).account.nickname)
        assertTrue(result.account.isVip)
    }

    @Test
    fun pollQrLogin_unknownShapeIsUpstreamError() = runTest {
        val bridge = ScriptedBridge(mapOf("loginPoll" to buildJsonObject { put("foo", "bar") }))
        try {
            provider(bridge).pollQrLogin("k1")
            fail("expected Upstream error")
        } catch (e: ProviderError.Upstream) {
            assertTrue(e.message!!.contains("loginPoll"))
        }
    }
}
