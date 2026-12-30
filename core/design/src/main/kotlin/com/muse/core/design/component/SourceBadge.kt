package com.muse.core.design.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** 来源徽章的样式意图 */
enum class BadgeKind {
    /** 普通 Provider 来源（如"本地""Jamendo"） */
    SOURCE,
    /** 官方 App 控制（带 ↗） */
    OFFICIAL_APP,
    /** 试听片段（黄色标签） */
    PREVIEW,
    /** 替代音源（UnblockNeteaseMusic 命中，青色标签） */
    ALTERNATIVE,
}

/**
 * 音源标识（BA 标签）：所有在线内容必须可见其来源和播放模式，不能伪装。
 * 用藏青 / 黄色 / 青色小标签区分，不用红色危险色。
 */
@Composable
fun SourceBadge(
    text: String,
    kind: BadgeKind = BadgeKind.SOURCE,
    modifier: Modifier = Modifier,
) {
    val (label, style) = when (kind) {
        BadgeKind.SOURCE -> text to BaTagStyle.Navy
        BadgeKind.OFFICIAL_APP -> "$text ↗" to BaTagStyle.Outline
        BadgeKind.PREVIEW -> text to BaTagStyle.Yellow
        BadgeKind.ALTERNATIVE -> text to BaTagStyle.Cyan
    }
    BaTag(text = label, modifier = modifier, style = style)
}
