package com.muse.core.provider

import com.muse.core.model.EntityKind
import com.muse.core.model.EntityRef
import com.muse.core.model.ProviderCapabilities
import com.muse.core.model.ProviderDescriptor
import com.muse.core.model.ProviderError
import com.muse.core.model.ProviderKind
import com.muse.core.model.Song
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderRegistryTest {

    private fun song(providerId: String, i: Int) = Song(
        ref = EntityRef(providerId, EntityKind.SONG, "id$i"),
        title = "Song $i from $providerId",
        artist = "Artist",
    )

    /** 正常 Provider：延迟 50ms 返回 N 首歌 */
    private open inner class GoodProvider(override val id: String, private val count: Int) : MusicProvider {
        override val descriptor = ProviderDescriptor(id, id, ProviderKind.BUILTIN, "1.0")
        override val capabilities = ProviderCapabilities(search = true, playback = true)
        override suspend fun initialize() { delay(50) }
        override suspend fun search(keyword: String, kind: EntityKind, page: Int, pageSize: Int) =
            com.muse.core.model.Page((0 until count).map { song(id, it) }, count, more = false)
    }

    /** 记录 logout 调用次数：重装 / 禁用 / 注销插件时不应该被登出（否则 Node 插件会清空凭据保险箱） */
    private inner class LogoutTrackingProvider(id: String) : GoodProvider(id, 1) {
        var logoutCalls = 0
        override suspend fun logout() { logoutCalls += 1 }
    }

    /** 初始化时抛异常的 Provider */
    private inner class ThrowingProvider(override val id: String) : MusicProvider {
        override val descriptor = ProviderDescriptor(id, id, ProviderKind.BUILTIN, "1.0")
        override val capabilities = ProviderCapabilities(search = true)
        override suspend fun initialize() { throw IllegalStateException("boom in $id") }
        override suspend fun search(keyword: String, kind: EntityKind, page: Int, pageSize: Int) =
            com.muse.core.model.Page(listOf(song(id, 0)), 1, more = false)
    }

    /** 初始化永远挂起的 Provider */
    private inner class HangingProvider(override val id: String) : MusicProvider {
        override val descriptor = ProviderDescriptor(id, id, ProviderKind.BUILTIN, "1.0")
        override val capabilities = ProviderCapabilities(search = true)
        override suspend fun initialize() { delay(60_000) }
        override suspend fun search(keyword: String, kind: EntityKind, page: Int, pageSize: Int) =
            com.muse.core.model.Page(listOf(song(id, 0)), 1, more = false)
    }

    /** 搜索时抛异常的 Provider */
    private inner class SearchFailingProvider(override val id: String) : MusicProvider {
        override val descriptor = ProviderDescriptor(id, id, ProviderKind.BUILTIN, "1.0")
        override val capabilities = ProviderCapabilities(search = true)
        override suspend fun search(keyword: String, kind: EntityKind, page: Int, pageSize: Int): Nothing =
            throw ProviderError.Upstream(500, "upstream down")
    }

    /** 搜索时永远挂起的 Provider */
    private inner class SearchHangingProvider(override val id: String) : MusicProvider {
        override val descriptor = ProviderDescriptor(id, id, ProviderKind.BUILTIN, "1.0")
        override val capabilities = ProviderCapabilities(search = true)
        override suspend fun search(keyword: String, kind: EntityKind, page: Int, pageSize: Int): Nothing {
            delay(60_000)
            throw IllegalStateException("unreachable")
        }
    }

    @Test
    fun `一个 Provider 初始化抛异常，其他 Provider 仍然 READY`() = runTest {
        val registry = ProviderRegistry(
            setOf(GoodProvider("good", 3), ThrowingProvider("bad"), GoodProvider("also-good", 2)),
        )
        registry.initialize()

        assertEquals(ProviderState.READY, registry.statusOf("good").state)
        assertEquals(ProviderState.READY, registry.statusOf("also-good").state)
        assertEquals(ProviderState.ERROR, registry.statusOf("bad").state)
        assertEquals("boom in bad", registry.statusOf("bad").message)
        assertEquals(2, registry.ready.size)
    }

    @Test
    fun `一个 Provider 初始化永远挂起，其他 Provider 不受影响且挂起的被标记超时`() = runTest {
        val registry = ProviderRegistry(
            setOf(GoodProvider("good", 1), HangingProvider("hang")),
        )
        // runTest 的虚拟时间会跳过 delay，withTimeout 会触发
        registry.initialize()

        assertEquals(ProviderState.READY, registry.statusOf("good").state)
        assertEquals(ProviderState.ERROR, registry.statusOf("hang").state)
        assertEquals("初始化超时", registry.statusOf("hang").message)
    }

    @Test
    fun `聚合搜索时一个 Provider 抛异常，其他结果正常返回`() = runTest {
        val registry = ProviderRegistry(
            setOf(GoodProvider("good", 3), SearchFailingProvider("failing")),
        )
        registry.initialize()

        val result = registry.searchAll("test", EntityKind.SONG, 0, 20)

        assertTrue(result.hasAnyResult)
        assertEquals(3, result.totalItems)
        assertNotNull(result.itemsByProvider["good"])
        assertFalse(result.itemsByProvider.containsKey("failing"))
        assertTrue(result.failures["failing"] is ProviderError.Upstream)
    }

    @Test
    fun `聚合搜索时一个 Provider 永远挂起，其他结果在超时内正常返回`() = runTest {
        val registry = ProviderRegistry(
            setOf(GoodProvider("good", 2), SearchHangingProvider("hang")),
        )
        registry.initialize()

        // 虚拟时间：挂起的会等到 SEARCH_TIMEOUT，正常的立即返回
        val result = registry.searchAll("test", EntityKind.SONG, 0, 20)

        assertEquals(2, result.itemsByProvider["good"]?.items?.size)
        assertTrue(result.failures["hang"] is ProviderError.Timeout)
    }

    @Test
    fun `Provider id 重复时 initialize 抛出 IllegalStateException`() = runTest {
        val registry = ProviderRegistry(setOf(GoodProvider("dup", 1), GoodProvider("dup", 2)))
        val e = runCatching { registry.initialize() }.exceptionOrNull()
        assertTrue(e is IllegalStateException)
    }

    @Test
    fun `call 对未知 Provider 抛 InvalidArgument`() = runTest {
        val registry = ProviderRegistry(setOf(GoodProvider("good", 1)))
        registry.initialize()
        val e = runCatching { registry.call("nope") { descriptor } }.exceptionOrNull()
        assertTrue(e is ProviderError.InvalidArgument)
    }

    @Test
    fun `call 把 Provider 的原始异常转为 Network 错误`() = runTest {
        val registry = ProviderRegistry(setOf(GoodProvider("good", 1)))
        registry.initialize()
        val e = runCatching { registry.call("good") { throw RuntimeException("io") } }.exceptionOrNull()
        assertTrue(e is ProviderError.Network)
    }

    @Test
    fun `call 透传 ProviderError 不包装`() = runTest {
        val registry = ProviderRegistry(setOf(GoodProvider("good", 1)))
        registry.initialize()
        val e = runCatching { registry.call("good") { throw ProviderError.RateLimited(1000) } }.exceptionOrNull()
        assertTrue(e is ProviderError.RateLimited)
    }

    @Test
    fun `ready 列表只包含 READY 状态的 Provider`() = runTest {
        val registry = ProviderRegistry(
            setOf(GoodProvider("a", 1), ThrowingProvider("b"), GoodProvider("c", 1)),
        )
        registry.initialize()
        assertEquals(setOf("a", "c"), registry.ready.map { it.id }.toSet())
    }

    @Test
    fun `unregister、重新 register、shutdown 都不会触发 logout 清空登录`() = runTest {
        val provider = LogoutTrackingProvider("bilibili")
        val registry = ProviderRegistry(setOf(provider))
        registry.initialize()

        registry.unregister("bilibili")
        assertEquals(0, provider.logoutCalls)

        // 插件重装 / 升级：sync() 会先 unregister 再 register（register 内部也会 unregister 同名旧实例）
        registry.register(provider)
        registry.register(provider)
        assertEquals(0, provider.logoutCalls)

        registry.shutdown()
        assertEquals(0, provider.logoutCalls)
    }
}
