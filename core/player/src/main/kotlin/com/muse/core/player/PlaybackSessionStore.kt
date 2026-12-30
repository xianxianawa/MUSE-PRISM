package com.muse.core.player

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 上次播放会话：队列 key 列表 + 第几首 + 进度。
 *
 * 队列在 Room `play_queue` 也有一份，但切平台会清 Room；这里的一份不清，这样用户切到别的平台
 * 搜了首歌再杀进程重启，仍能恢复到切平台前在听的那个会话（ADR-031 的「一键续播」不该被切平台打断）。
 * 恢复时 [QueueManager.loadSnapshot] 优先读这里，Room 为空才回退。
 *
 * 用 SharedPreferences 而不是 DataStore：`core:player` 不依赖 DataStore，且写得频繁（每 10 秒），
 * 同步提交更简单。
 */
@Singleton
class PlaybackSessionStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs: SharedPreferences = context.getSharedPreferences("muse_playback_session", Context.MODE_PRIVATE)

    /** 当前曲目的 key（`provider:kind:id`），恢复时用来核对队列没变 */
    var currentKey: String?
        get() = prefs.getString(KEY_CURRENT, null)
        set(value) = prefs.edit().putString(KEY_CURRENT, value).apply()

    /** 当前曲目在队列里的下标 */
    var currentIndex: Int
        get() = prefs.getInt(KEY_INDEX, C_UNSET)
        set(value) = prefs.edit().putInt(KEY_INDEX, value).apply()

    /** 当前曲目进度（毫秒） */
    var positionMs: Long
        get() = prefs.getLong(KEY_POSITION, 0L)
        set(value) = prefs.edit().putLong(KEY_POSITION, value).apply()

    /** 上次保存时间；用于「会话太旧就不恢复」之类的策略，暂未启用 */
    var savedAt: Long
        get() = prefs.getLong(KEY_SAVED_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_SAVED_AT, value).apply()

    val hasSession: Boolean get() = currentKey != null && currentIndex >= 0

    /** 队列里所有曲目的 key（`provider:kind:id`），换行分隔；队列上限几百首，一个 String 够用 */
    var queueKeys: List<String>
        get() = prefs.getString(KEY_QUEUE, null)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()
        set(value) = prefs.edit().putString(KEY_QUEUE, value.joinToString("\n")).apply()

    /**
     * 当前播放队列的「来源歌单」完整 key 顺序（整张专辑 / 歌单 / 喜欢的音乐 / 我的收藏）。
     *
     * 懒解析队列后播放器里只保留当前曲附近的前瞻窗口（几首），仅靠 `queueKeys` 重启只能恢复那几首；
     * 这里额外记住整张来源歌单 + 当前在歌单里的下标，重启后能重建完整歌单上下文并继续随播放补队列。
     * 为空表示当前不是从歌单/列表起播（单曲、本地队列等），恢复时退回 `queueKeys`。
     */
    var sourceKeys: List<String>
        get() = prefs.getString(KEY_SOURCE, null)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()
        set(value) = prefs.edit().putString(KEY_SOURCE, value.joinToString("\n")).apply()

    /** 当前曲目在 [sourceKeys] 里的下标；-1 表示没有来源歌单上下文 */
    var sourceIndex: Int
        get() = prefs.getInt(KEY_SOURCE_INDEX, C_UNSET)
        set(value) = prefs.edit().putInt(KEY_SOURCE_INDEX, value).apply()

    /**
     * 来源类型：`online`（在线歌单/专辑/喜欢的音乐，可从头重建）、`favorites`（我的收藏，可能混合本地/在线）、
     * `queue`（手动加入播放列表，无完整来源歌单）。用于在播放列表里点未解析曲目时按正确方式起播。
     */
    var sourceKind: String
        get() = prefs.getString(KEY_SOURCE_KIND, "queue") ?: "queue"
        set(value) = prefs.edit().putString(KEY_SOURCE_KIND, value).apply()

    fun setSource(keys: List<String>, index: Int, kind: String = "queue") {
        prefs.edit()
            .putString(KEY_SOURCE, keys.joinToString("\n"))
            .putInt(KEY_SOURCE_INDEX, index)
            .putString(KEY_SOURCE_KIND, kind)
            .apply()
    }

    fun clearSource() = prefs.edit().remove(KEY_SOURCE).remove(KEY_SOURCE_INDEX).remove(KEY_SOURCE_KIND).apply()

    /**
     * 把内存里的会话值同步落盘（commit）。只在暂停 / 划掉任务 / 服务销毁这些「可能马上被杀」的时机调用；
     * 常规的每 10 秒进度保存仍用 apply()，避免主线程频繁同步写盘。
     */
    fun flush() {
        prefs.edit()
            .putString(KEY_CURRENT, currentKey)
            .putInt(KEY_INDEX, currentIndex)
            .putLong(KEY_POSITION, positionMs)
            .putLong(KEY_SAVED_AT, savedAt)
            .putString(KEY_QUEUE, queueKeys.joinToString("\n"))
            .putString(KEY_SOURCE, sourceKeys.joinToString("\n"))
            .putInt(KEY_SOURCE_INDEX, sourceIndex)
            .putString(KEY_SOURCE_KIND, sourceKind)
            .commit()
    }

    fun clear() = prefs.edit().clear().apply()

    private companion object {
        const val C_UNSET = -1
        const val KEY_CURRENT = "currentKey"
        const val KEY_INDEX = "index"
        const val KEY_POSITION = "positionMs"
        const val KEY_SAVED_AT = "savedAt"
        const val KEY_QUEUE = "queueKeys"
        const val KEY_SOURCE = "sourceKeys"
        const val KEY_SOURCE_INDEX = "sourceIndex"
        const val KEY_SOURCE_KIND = "sourceKind"
    }
}
