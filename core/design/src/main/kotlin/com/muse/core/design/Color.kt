package com.muse.core.design

import androidx.compose.ui.graphics.Color

/**
 * 蔚蓝档案（Blue Archive）风格色板。
 *
 * 依据 ba-frontend-style v3.4.0 的 design-system 参考（非官方实现，视觉适配）：
 * - 藏青文字 / 深蓝标题块、青蓝按钮面、浅蓝背景、白色内容卡、少量黄色强调
 * - 按钮填充只用四种：青蓝 [Cyan] #72DAFF / 浅蓝 [Pale] #EAF4FF / 白 [Paper] / 黄 [YellowFill] #FFD340
 * - UI 不使用紫色；错误 / 警告只用文字、图标或描边表达，不用红色「危险」按钮
 */
object BaColors {
    // —— 文字与结构 ——
    /** 深蓝结构：标题块、章节牌、按钮文字 */
    val Navy = Color(0xFF2D4C72)
    /** 藏青内容：正文主色 */
    val Ink = Color(0xFF2D4664)
    /** 蓝灰图标 */
    val Icon = Color(0xFF466397)
    /** 次要文字 */
    val Muted = Color(0xFF4C5866)
    val Muted2 = Color(0xFF5A626E)

    // —— 操作面（按钮只允许这四种填充 + 描边/文字）——
    /** 青蓝：主操作 / 强调 */
    val Cyan = Color(0xFF72DAFF)
    /** 深一档的青蓝（图标渐变、进度条、选中态） */
    val CyanDeep = Color(0xFF36B7ED)
    /** 品牌蓝（logo、强调文字） */
    val Blue = Color(0xFF128AFA)
    /** 浅蓝：次操作 */
    val Pale = Color(0xFFEAF4FF)
    /** 黄色强调线 */
    val Yellow = Color(0xFFFFEE00)
    /** 黄色操作面：确认 / 进入 */
    val YellowFill = Color(0xFFFFD340)

    // —— 背景与容器 ——
    val Sky = Color(0xFFEAF4FB)
    val SkyDeep = Color(0xFFB7E0F6)
    val Paper = Color(0xFFFFFFFF)
    val Popup = Color(0xFFF0F2F3)
    val PopupHeader = Color(0xFFEEF3F4)
    val InputBg = Color(0xFFF3F8FC)
    val Line = Color(0xFFD4E2EB)
    val LineSoft = Color(0xFFDCE9F2)
    val LineStrong = Color(0xFFA6BFD1)

    // —— 状态 ——
    val DisabledBg = Color(0xFFDCE3E9)
    val DisabledText = Color(0xFF617386)
    val Scrim = Color(0x7F000000)
    /** 阴影色（藏青 20% 左右） */
    val Shadow = Color(0x332D4C72)

    val ErrorText = Color(0xFF913333)
    val ErrorLine = Color(0xFFA33B3B)
    val ErrorContainer = Color(0xFFFBE9E9)
    val WarningText = Color(0xFF8A5A00)
    val WarningBg = Color(0xFFFFF3D6)
    val SuccessText = Color(0xFF1F6E5A)
    val SuccessBg = Color(0xFFE3F7F1)
}

/**
 * 旧品牌色名（黑白灰 + 光谱）到蔚蓝档案色板的兼容映射。
 * 新代码请直接用 [BaColors] 或 MaterialTheme.colorScheme；保留此对象只为旧调用点不炸。
 */
object PrismColors {
    val DarkBgBase = BaColors.Navy
    val DarkBgElevated = BaColors.Navy
    val DarkBgSunken = BaColors.Ink
    val DarkTextPrimary = BaColors.Paper
    val DarkTextSecondary = BaColors.Pale
    val DarkTextTertiary = BaColors.Cyan
    val DarkBorderSubtle = BaColors.Icon
    val DarkBorderStrong = BaColors.Icon

    val LightBgBase = BaColors.Sky
    val LightBgElevated = BaColors.Paper
    val LightBgSunken = BaColors.Pale
    val LightTextPrimary = BaColors.Ink
    val LightTextSecondary = BaColors.Muted
    val LightTextTertiary = BaColors.Muted2
    val LightBorderSubtle = BaColors.Line
    val LightBorderStrong = BaColors.LineStrong

    val Error = BaColors.ErrorText
    val Success = BaColors.SuccessText
    val Warning = BaColors.WarningText

    val SpectrumViolet = BaColors.Blue
    val SpectrumBlue = BaColors.Blue
    val SpectrumCyan = BaColors.Cyan
    val SpectrumOrange = BaColors.YellowFill
    val SpectrumRose = BaColors.CyanDeep
    val Spectrum = listOf(BaColors.Blue, BaColors.Cyan, BaColors.YellowFill, BaColors.CyanDeep)
}
