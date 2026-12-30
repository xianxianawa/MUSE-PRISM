package com.muse.core.model

import kotlinx.serialization.Serializable

/**
 * 分页结果（借鉴 Rhine Page 思想）。
 *
 * @param rawCount 过滤/去重前的上游条目数，用于推进 offset
 * @param more 是否还有下一页
 * @param incomplete Provider 无法可靠续页时为 true
 */
data class Page<out T>(
    val items: List<T>,
    val rawCount: Int,
    val total: Int? = null,
    val more: Boolean,
    val notice: String? = null,
    val incomplete: Boolean = false,
) {
    /** 映射元素类型，保留分页元信息（协变类不能 copy，提供 map 替代） */
    fun <R> map(transform: (T) -> R): Page<R> =
        Page(items.map(transform), rawCount, total, more, notice, incomplete)

    companion object {
        fun <T> empty(): Page<T> = Page(emptyList(), 0, null, more = false)
    }
}

/** 带名字的 ID（分类、地区等） */
@Serializable
data class NamedId(val id: String, val name: String)
