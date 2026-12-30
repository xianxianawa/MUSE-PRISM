package com.muse.core.design

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 蔚蓝档案风格动效参数：按下缩到 0.95（167ms，实际关键帧）、背景呼吸 1.25s 单向。
 * 用户开启「减少动效」时组件不播放这些动画（见 [LocalReduceMotion]）。
 */
object BaMotion {
    const val PRESS_DURATION_MS = 167
    val PressEase = CubicBezierEasing(0.42f, 0.34f, 0.12f, 1f)
    const val PRESS_SCALE = 0.95f
    const val BREATHE_PERIOD_MS = 1250
}

/**
 * 蔚蓝档案风格固定浅色主题：浅蓝底 + 白卡 + 藏青字 + 青蓝/黄操作面。
 * BA 的识别色是浅色系（官方 UI 不提供深色主题），因此不跟随系统深色；[themeMode] 仅为兼容旧调用保留。
 */
private val BaLightScheme: ColorScheme = lightColorScheme(
    primary = BaColors.Blue,
    onPrimary = Color.White,
    primaryContainer = BaColors.Cyan,
    onPrimaryContainer = BaColors.Navy,
    inversePrimary = BaColors.Cyan,
    secondary = BaColors.CyanDeep,
    onSecondary = BaColors.Navy,
    secondaryContainer = BaColors.Pale,
    onSecondaryContainer = BaColors.Ink,
    tertiary = BaColors.YellowFill,
    onTertiary = BaColors.Navy,
    tertiaryContainer = BaColors.WarningBg,
    onTertiaryContainer = BaColors.WarningText,
    background = BaColors.Sky,
    onBackground = BaColors.Ink,
    surface = BaColors.Paper,
    onSurface = BaColors.Ink,
    surfaceVariant = BaColors.Pale,
    onSurfaceVariant = BaColors.Muted,
    surfaceTint = BaColors.Cyan,
    inverseSurface = BaColors.Navy,
    inverseOnSurface = BaColors.Paper,
    error = BaColors.ErrorText,
    onError = Color.White,
    errorContainer = BaColors.ErrorContainer,
    onErrorContainer = BaColors.ErrorText,
    outline = BaColors.LineStrong,
    outlineVariant = BaColors.Line,
    scrim = Color.Black,
    surfaceBright = BaColors.Paper,
    surfaceDim = BaColors.Sky,
    surfaceContainer = BaColors.Paper,
    surfaceContainerHigh = BaColors.Paper,
    surfaceContainerHighest = BaColors.Pale,
    surfaceContainerLow = BaColors.Paper,
    surfaceContainerLowest = BaColors.Paper,
)

/**
 * 圆体中文黑体（系统无衬线加粗）+ 适度负字距。
 * 标题 / 入口 / 按钮收紧字距（-0.04em / -0.025em 的 dp 近似），正文保持可读性。
 */
val BaTypography = Typography(
    displayLarge = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.2).sp),
    displayMedium = TextStyle(fontSize = 27.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.9).sp),
    displaySmall = TextStyle(fontSize = 23.sp, lineHeight = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp),
    headlineLarge = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.7).sp),
    headlineMedium = TextStyle(fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontSize = 19.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleSmall = TextStyle(fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.1).sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 23.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp),
)

/** 旧名兼容 */
val MuseTypography = BaTypography

/** 歌词专用字号（不属 Material 标准，通过 CompositionLocal 下发） */
data class LyricsTextStyle(
    val current: TextStyle = TextStyle(fontSize = 22.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp),
    val other: TextStyle = TextStyle(fontSize = 16.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium),
    val translation: TextStyle = TextStyle(fontSize = 13.sp, lineHeight = 20.sp),
)

val LocalLyricsTextStyle = staticCompositionLocalOf { LyricsTextStyle() }

/** 是否允许动效（用户偏好"减少动效"） */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** BA 的纸片感圆角：卡片 6~8dp、弹窗 12dp、按钮小圆角 4dp */
private val BaShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(16.dp),
)

/**
 * 蔚蓝档案风格主题。
 *
 * @param themeMode 兼容旧参数（BA 风格固定浅色，不再切换深色）
 * @param reduceMotion 用户偏好"减少动效"，组件据此关闭非必要动画
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun MuseTheme(
    themeMode: ThemeMode = ThemeMode.FOLLOW_SYSTEM,
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalReduceMotion provides reduceMotion,
        LocalLyricsTextStyle provides LyricsTextStyle(),
    ) {
        MaterialTheme(
            colorScheme = BaLightScheme,
            typography = BaTypography,
            shapes = BaShapes,
            content = content,
        )
    }
}

/** 品牌文案 */
object MuseBrand {
    const val NAME = "PRISM"
    const val PLAYER = "PRISM"
    const val PLAYER_ZH = "棱镜"
    const val TAGLINE = "Your Music. Your Space."
}
