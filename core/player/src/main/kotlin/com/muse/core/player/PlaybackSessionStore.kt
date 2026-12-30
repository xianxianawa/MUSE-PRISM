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

    fun clear() = prefs.edit().clear().apply()

    private companion object {
        const val C_UNSET = -1
        const val KEY_CURRENT = "currentKey"
        const val KEY_INDEX = "index"
        const val KEY_POSITION = "positionMs"
        const val KEY_SAVED_AT = "savedAt"
        const val KEY_QUEUE = "queueKeys"
    }
}
