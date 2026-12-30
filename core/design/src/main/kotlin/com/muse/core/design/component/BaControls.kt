package com.muse.core.design.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muse.core.design.BaColors
import com.muse.core.design.BaMotion
import com.muse.core.design.LocalReduceMotion
import com.muse.core.design.MuseSpacing
import kotlin.math.tan

/** 按钮的四种填充 + 描边 / 文字（BA：按钮底色只用青蓝、浅蓝、白、黄） */
enum class BaButtonStyle { Primary, Secondary, White, Accent, Ghost }

/** 标签样式 */
enum class BaTagStyle { Navy, Pale, Cyan, Yellow, Outline, Muted }

/** 提示条语气（只用文字/细边表达，不用红色大按钮） */
enum class BaNoticeTone { Info, Warning, Error, Success }

/**
 * BA 风格按钮：斜切平行四边形底（默认 10°）+ 顶部斜向高光 + 轻阴影；按下缩到 0.95。
 * 主操作青蓝、次操作浅蓝、确认/进入用黄；禁用态去掉高光与阴影。
 */
@Composable
fun BaButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: BaButtonStyle = BaButtonStyle.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null,
    angle: Float = 10f,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 11.dp),
) {
    val reduceMotion = LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) BaMotion.PRESS_SCALE else 1f,
        animationSpec = tween(BaMotion.PRESS_DURATION_MS, easing = BaMotion.PressEase),
        label = "ba-press",
    )
    val active = enabled && !loading
    val fill = when {
        !enabled -> BaColors.DisabledBg
        else -> when (style) {
            BaButtonStyle.Primary -> BaColors.Cyan
            BaButtonStyle.Secondary -> BaColors.Pale
            BaButtonStyle.White -> BaColors.Paper
            BaButtonStyle.Accent -> BaColors.YellowFill
            BaButtonStyle.Ghost -> Color.Transparent
        }
    }
    val textColor = when {
        !enabled -> BaColors.DisabledText
        style == BaButtonStyle.Ghost -> BaColors.Ink
        else -> BaColors.Navy
    }
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .then(
                if (reduceMotion) Modifier else Modifier.scale(scale),
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = active,
                role = Role.Button,
                onClick = onClick,
            )
            .drawBehind {
                val h = size.height
                val w = size.width
                val s = h * tan(Math.toRadians(angle.toDouble())).toFloat()
                fun shape(dy: Float) = Path().apply {
                    moveTo(s, dy); lineTo(w, dy); lineTo(w - s, h + dy); lineTo(0f, h + dy); close()
                }
                if (style != BaButtonStyle.Ghost || !enabled) {
                    if (enabled) drawPath(shape(3.dp.toPx()), BaColors.Navy.copy(alpha = 0.20f))
                    drawPath(shape(0f), fill)
                    if (enabled && style != BaButtonStyle.Ghost) {
                        // 顶部斜向高光（对应 CSS 的 56%~75% 白色斜带）
                        clipPath(shape(0f)) {
                            val band = Path().apply {
                                moveTo(w * 0.56f, 0f); lineTo(w * 0.76f, 0f)
                                lineTo(w * 0.76f - s, h); lineTo(w * 0.56f - s, h); close()
                            }
                            drawPath(band, Color.White.copy(alpha = 0.30f))
                        }
                    }
                }
                if (style == BaButtonStyle.White && enabled) {
                    drawPath(shape(0f), BaColors.LineStrong, style = Stroke(width = 1.dp.toPx()))
                }
            }
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (loading) {
                CircularProgressIndicator(
                    color = textColor,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
            } else if (icon != null) {
                Icon(icon, contentDescription = null, tint = textColor, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * BA 图标按钮：底座走 [baIconChrome]（亮面 + 细描边 + 纸片阴影），44dp 热区，按下 0.95。
 * 图标用 [BaGlyph]（白色微偏移亮面副本），active 时品牌蓝图标 + 蓝描边。
 */
@Composable
fun BaIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: BaButtonStyle = BaButtonStyle.Secondary,
    tint: Color? = null,
    active: Boolean = false,
) {
    val reduceMotion = LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) BaMotion.PRESS_SCALE else 1f,
        animationSpec = tween(BaMotion.PRESS_DURATION_MS, easing = BaMotion.PressEase),
        label = "ba-icon-press",
    )
    val bg = when {
        !enabled -> BaColors.DisabledBg
        style == BaButtonStyle.Ghost -> Color.Transparent
        style == BaButtonStyle.White -> BaColors.Paper
        style == BaButtonStyle.Primary -> BaColors.Cyan
        style == BaButtonStyle.Accent -> BaColors.YellowFill
        else -> BaColors.Pale
    }
    val ghost = style == BaButtonStyle.Ghost
    Box(
        modifier = modifier
            .size(44.dp)
            .then(if (reduceMotion) Modifier else Modifier.scale(scale))
            .then(if (ghost) Modifier.background(Color.Transparent) else Modifier.baIconChrome(bg, RoundedCornerShape(8.dp), active, enabled))
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        BaGlyph(
            icon = icon,
            contentDescription = contentDescription,
            size = 22.dp,
            tint = tint ?: BaColors.Navy,
            enabled = enabled,
            active = active,
        )
    }
}

/** 藏青小标签（分类牌 / 来源 / 状态） */
@Composable
fun BaTag(
    text: String,
    modifier: Modifier = Modifier,
    style: BaTagStyle = BaTagStyle.Navy,
    maxLines: Int = 1,
) {
    val (bg, fg, border) = when (style) {
        BaTagStyle.Navy -> Triple(BaColors.Navy, Color.White, null)
        BaTagStyle.Pale -> Triple(BaColors.Pale, BaColors.Navy, null)
        BaTagStyle.Cyan -> Triple(BaColors.Cyan, BaColors.Navy, null)
        BaTagStyle.Yellow -> Triple(BaColors.YellowFill, BaColors.Navy, null)
        BaTagStyle.Outline -> Triple(Color.White, BaColors.Navy, BaColors.Navy)
        BaTagStyle.Muted -> Triple(BaColors.Pale, BaColors.Muted, null)
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(3.dp))
            .background(bg)
            .then(if (border != null) Modifier.border(1.dp, border, RoundedCornerShape(3.dp)) else Modifier)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 14.sp),
            color = fg,
            fontWeight = FontWeight.Bold,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 可点选 chip（筛选项 / 快捷词）：选中青蓝、未选中白底描边 */
@Composable
fun BaChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 0.96f else 1f,
        animationSpec = tween(BaMotion.PRESS_DURATION_MS, easing = BaMotion.PressEase),
        label = "ba-chip-press",
    )
    val bg by animateColorAsState(
        targetValue = if (selected) BaColors.Cyan else BaColors.Paper,
        animationSpec = tween(120),
        label = "ba-chip-bg",
    )
    Box(
        modifier = modifier
            .then(if (reduceMotion) Modifier else Modifier.scale(scale))
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, if (selected) BaColors.CyanDeep else BaColors.Line, RoundedCornerShape(50))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
            color = BaColors.Navy,
            maxLines = 1,
        )
    }
}

/** BA 输入框：#F3F8FC 底 + 1dp 蓝灰描边 + 4dp 圆角，聚焦变品牌蓝 */
@Composable
fun BaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    label: String? = null,
    singleLine: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    var focused by remember { mutableStateOf(false) }
    val borderColor = when {
        !enabled -> BaColors.Line
        focused -> BaColors.Blue
        else -> BaColors.LineStrong
    }
    Column(modifier = modifier) {
        if (label != null) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = BaColors.Muted,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            enabled = enabled,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = BaColors.Ink),
            cursorBrush = SolidColor(BaColors.Blue),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
            decorationBox = { inner ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 46.dp)
                        .background(BaColors.InputBg, RoundedCornerShape(6.dp))
                        .border(1.dp, borderColor, RoundedCornerShape(6.dp))
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (leadingIcon != null) {
                        Icon(
                            imageVector = leadingIcon,
                            contentDescription = null,
                            tint = BaColors.Icon,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty() && placeholder != null) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = BaColors.Muted2.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                    if (trailingIcon != null) {
                        Spacer(Modifier.width(4.dp))
                        trailingIcon()
                    }
                }
            },
        )
    }
}

/** BA 开关：开 = 青蓝轨，关 = 蓝灰轨；白色圆钮 */
@Composable
fun BaSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val reduceMotion = LocalReduceMotion.current
    val offset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = if (reduceMotion) tween(0) else tween(180),
        label = "ba-switch",
    )
    Box(
        modifier = modifier
            .size(width = 48.dp, height = 28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (checked) BaColors.Cyan else BaColors.LineStrong)
            .alpha(if (enabled) 1f else 0.55f)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = offset)
                .size(24.dp)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/** 提示条：浅色底 + 左侧细彩条；错误 / 警告只用文字色表达 */
@Composable
fun BaNotice(
    text: String,
    modifier: Modifier = Modifier,
    tone: BaNoticeTone = BaNoticeTone.Info,
    action: (@Composable () -> Unit)? = null,
) {
    val (bg, fg, bar) = when (tone) {
        BaNoticeTone.Info -> Triple(BaColors.Pale, BaColors.Ink, BaColors.Cyan)
        BaNoticeTone.Warning -> Triple(BaColors.WarningBg, BaColors.WarningText, BaColors.YellowFill)
        BaNoticeTone.Error -> Triple(BaColors.ErrorContainer, BaColors.ErrorText, BaColors.ErrorLine)
        BaNoticeTone.Success -> Triple(BaColors.SuccessBg, BaColors.SuccessText, BaColors.SuccessText)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .drawBehind {
                drawRect(bar, topLeft = Offset(0f, 0f), size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height))
            }
            .padding(start = 14.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = fg,
            modifier = Modifier.weight(1f),
        )
        if (action != null) {
            Spacer(Modifier.width(8.dp))
            action()
        }
    }
}

/** 分区标题：藏青斜切章节牌 + 白字 + 左侧青边；右侧可带小号 tag */
@Composable
fun BaSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    index: String? = null,
    tag: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .drawBehind {
                    val h = size.height
                    val w = size.width
                    val s = h * 0.36f
                    val p = Path().apply {
                        moveTo(s, 0f); lineTo(w, 0f); lineTo(w - s, h); lineTo(0f, h); close()
                    }
                    drawPath(p, BaColors.Navy)
                    // 左侧青色边（贴着斜边）
                    drawLine(
                        color = BaColors.Cyan,
                        start = Offset(s, 0f),
                        end = Offset(0f, h),
                        strokeWidth = 4.dp.toPx(),
                    )
                }
                .padding(start = 20.dp, end = 18.dp, top = 7.dp, bottom = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (index != null) {
                    Text(
                        text = index,
                        style = MaterialTheme.typography.labelSmall,
                        color = BaColors.Cyan,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        if (tag != null) {
            Text(
                text = tag,
                style = MaterialTheme.typography.labelSmall,
                color = BaColors.Muted,
                maxLines = 1,
            )
        }
    }
}

/** 空态 */
@Composable
fun BaEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    icon: ImageVector? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.xl, vertical = MuseSpacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .baIconChrome(fill = BaColors.Cyan, shape = RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                BaGlyph(icon = icon, contentDescription = null, size = 28.dp, tint = BaColors.Navy)
            }
            Spacer(Modifier.height(MuseSpacing.md))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = BaColors.Navy,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (message != null) {
            Spacer(Modifier.height(MuseSpacing.xs))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = BaColors.Muted,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        if (action != null) {
            Spacer(Modifier.height(MuseSpacing.md))
            action()
        }
    }
}

/** 加载中 */
@Composable
fun BaLoading(text: String = "正在读取…", modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = MuseSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = BaColors.CyanDeep, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(MuseSpacing.sm))
        Text(text, style = MaterialTheme.typography.bodySmall, color = BaColors.Muted)
    }
}
