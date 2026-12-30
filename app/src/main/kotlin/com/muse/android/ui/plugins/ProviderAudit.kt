package com.muse.android.ui.plugins

import com.muse.core.model.Page
import com.muse.core.model.ProviderError
import com.muse.core.provider.MusicProvider
import com.muse.core.provider.ProviderRegistry
import com.muse.core.provider.ProviderState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 阶段二「五大音乐源验收」的程序化检查（ADR-029，仅 debug 构建在 UI 暴露）。
 *
 * 对一个 Provider 顺序跑 12 项检查，每项记录 [CheckResult]。只调用 [MusicProvider] 公开接口，
 * 不绕过 Provider 直接打接口——所以这里通过 = App 内该功能可用。
 */
@Singleton
class ProviderAudit @Inject constructor(
    private val registry: ProviderRegistry,
) {
    /** status: PASS / FAIL / UNSUPPORTED（Provider 明确抛 Unsupported） */
    data class CheckResult(val name: String, val status: String, val detail: String, val ms: Long) {
        val ok get() = status == "PASS"
    }

    data class Report(
        val providerId: String,
        val displayName: String,
        val checks: List<CheckResult>,
    ) {
        val passCount get() = checks.count { it.status == "PASS" }
        val failCount get() = checks.count { it.status == "FAIL" }
        val unsupportedCount get() = checks.count { it.status == "UNSUPPORTED" }
        val totalMs get() = checks.sumOf { it.ms }
    }

    private class Holder<T>(val value: T?, val result: CheckResult)

    /** 对单个 Provider 跑完整验收 */
    suspend fun run(providerId: String, keyword: String = "周杰伦"): Report = withContext(Dispatchers.IO) {
        val p: MusicProvider = registry.get(providerId) ?: return@withContext Report(
            providerId, providerId, listOf(CheckResult("provider", "FAIL", "未注册（禁用或未就绪）", 0)),
        )
        val name = p.descriptor.displayName
        val c = mutableListOf<CheckResult>()

        // 1. 搜索（歌曲 / 专辑 / 歌手 / 歌单）
        val songs = check("1 搜索歌曲", { it.items.size.toString() + " 首" }) { p.searchSongs(keyword, 1, 5) }
        val albums = check("1 搜索专辑", { it.items.size.toString() + " 张" }) { p.searchAlbums(keyword, 1, 3) }
        val artists = check("1 搜索歌手", { it.items.size.toString() + " 位" }) { p.searchArtists(keyword, 1, 3) }
        val playlists = check("1 搜索歌单", { it.items.size.toString() + " 个" }) { p.searchPlaylists(keyword, 1, 3) }
        c += listOf(songs, albums, artists, playlists).map { it.result }

        val song = songs.value?.items?.firstOrNull()
        val albumRef = albums.value?.items?.firstOrNull()?.ref
        val artistRef = artists.value?.items?.firstOrNull()?.ref
        val plRef = playlists.value?.items?.firstOrNull()?.ref

        // 2. 歌曲详情
        if (song != null) c += check("2 歌曲详情 getSong", { it?.title ?: "<null>" }) { p.getSong(song.ref) }.result

        // 3. 专辑 / 歌手
        if (albumRef != null) {
            c += check("3 专辑详情 getAlbum", { it?.title ?: "<null>" }) { p.getAlbum(albumRef) }.result
            c += check("3 专辑曲目 getAlbumSongs", { it.items.size.toString() + " 首" }) { p.getAlbumSongs(albumRef, 1, 3) }.result
        }
        if (artistRef != null) {
            c += check("3 歌手详情 getArtist", { it?.title ?: "<null>" }) { p.getArtist(artistRef) }.result
            c += check("3 歌手歌曲 getArtistSongs", { it.items.size.toString() + " 首" }) { p.getArtistSongs(artistRef, 1, 3) }.result
            c += check("3 歌手专辑 getArtistAlbums", { it.items.size.toString() + " 张" }) { p.getArtistAlbums(artistRef, 1, 3) }.result
        }

        // 4. 歌单
        if (plRef != null) {
            c += check("4 歌单详情 getPlaylist", { it?.title ?: "<null>" }) { p.getPlaylist(plRef) }.result
            c += check("4 歌单曲目 getPlaylistSongs", { it.items.size.toString() + " 首" }) { p.getPlaylistSongs(plRef, 1, 3) }.result
        }

        // 5. 推荐
        val sections = check("5 推荐 discover", { it.size.toString() + " 个分区" }) { p.discover() }
        c += sections.result
        sections.value?.firstOrNull()?.let { s ->
            c += check("5 推荐分页 discoverPage", { it.items.size.toString() + " 条" }) { p.discoverPage(s.id, 1, 3) }.result
        }

        // 6 / 7. 收藏列表、收藏/取消收藏（需登录）
        c += check("6 收藏列表 likedSongs", { it.items.size.toString() + " 首" }) { p.likedSongs(1, 3) }.result
        if (song != null) c += check<Unit>("7 取消收藏 likeSong(false)", { "ok" }) { p.likeSong(song.ref, false) }.result

        // 8. 播放资源获取
        if (song != null) c += check("8 播放资源 resolvePlayback", { it?.url?.take(70) ?: "<null>" }) { p.resolvePlayback(song.ref, null) }.result

        // 9. 歌词
        if (song != null) c += check("9 歌词 getLyrics", { it.lines.size.toString() + " 行" }) { p.getLyrics(song.ref) }.result

        // 10. 登录态
        c += check("10 登录态 currentAccount", { acc -> acc?.let { "${it.nickname}（uid=${it.uid}）" } ?: "未登录" }) { p.currentAccount() }.result
        c += check("10 登录方式 loginMethods", { l -> l.joinToString { it.label }.ifEmpty { "无" } }) { p.loginMethods() }.result

        Report(providerId, name, c)
    }

    /** 对所有 READY 的 Provider 跑一遍 */
    suspend fun runAll(keyword: String = "周杰伦"): List<Report> {
        val ready = registry.status.value.filter { it.value.state == ProviderState.READY }.keys.toList()
        return ready.map { run(it, keyword) }
    }

    fun summarize(report: Report): String = buildString {
        appendLine("[${report.providerId}] ${report.displayName}  PASS ${report.passCount} / FAIL ${report.failCount} / UNSUPPORTED ${report.unsupportedCount}  ${report.totalMs}ms")
        report.checks.forEach { r ->
            val mark = when (r.status) { "PASS" -> "✓"; "FAIL" -> "✗"; else -> "—" }
            appendLine("  $mark ${r.name}  ${r.ms}ms  ${r.detail}")
        }
    }.trim()

    /** 执行一项检查；Unsupported → UNSUPPORTED，其他异常 → FAIL，不抛出 */
    private suspend fun <T> check(name: String, describe: (T) -> String = { it.toString() }, block: suspend () -> T): Holder<T> {
        val t0 = System.currentTimeMillis()
        return try {
            val v = block()
            Holder(v, CheckResult(name, "PASS", describe(v).take(160), System.currentTimeMillis() - t0))
        } catch (e: ProviderError.Unsupported) {
            Holder(null, CheckResult(name, "UNSUPPORTED", e.message ?: "", System.currentTimeMillis() - t0))
        } catch (e: Exception) {
            val msg = (e as? ProviderError)?.let { "${e.javaClass.simpleName}: ${e.message}" } ?: "${e.javaClass.simpleName}: ${e.message}"
            Holder(null, CheckResult(name, "FAIL", msg.take(160), System.currentTimeMillis() - t0))
        }
    }
}
