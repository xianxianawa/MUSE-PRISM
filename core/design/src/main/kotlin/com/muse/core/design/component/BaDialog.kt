package com.muse.core.design.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSpacing

/**
 * BA 风格弹窗：半透明黑遮罩 + 浅灰面（12dp 圆角）+ 浅灰蓝标题带（左侧三角拼片、居中藏青粗标题、
 * 标题下短黄线、右上无框藏青关闭叉）+ 可滚动内容区 + 右下操作按钮。
 * 按钮由调用方传入（通常是 [BaButton]）。
 */
@Composable
fun BaDialog(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    confirmButton: (@Composable () -> Unit)? = null,
    dismissButton: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        // 弹窗是独立窗口，主窗口的全局光效覆盖不到这里，所以弹窗内部同样包一层 BA 点击光效
        BaClickFxBox(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BaColors.Scrim)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismissRequest,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = modifier
                    .padding(horizontal = 22.dp)
                    .widthIn(max = 440.dp)
                    .fillMaxWidth()
                    .heightIn(max = 660.dp)
                    .shadow(18.dp, RoundedCornerShape(12.dp), ambientColor = BaColors.Shadow, spotColor = BaColors.Shadow)
                    .clip(RoundedCornerShape(12.dp))
                    .background(BaColors.Popup)
                    // 吃掉卡片内点击，避免冒泡到遮罩触发关闭
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                // —— 标题带 ——
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .background(BaColors.PopupHeader)
                        .drawBehind {
                            val h = size.height
                            val tri1 = Path().apply {
                                moveTo(0f, 0f); lineTo(92.dp.toPx(), 0f); lineTo(30.dp.toPx(), h); lineTo(0f, h); close()
                            }
                            drawPath(tri1, BaColors.Cyan.copy(alpha = 0.22f))
                            val tri2 = Path().apply {
                                moveTo(74.dp.toPx(), 0f); lineTo(150.dp.toPx(), 0f); lineTo(90.dp.toPx(), h); lineTo(18.dp.toPx(), h); close()
                            }
                            drawPath(tri2, BaColors.Cyan.copy(alpha = 0.12f))
                            drawRect(
                                BaColors.Line,
                                topLeft = Offset(0f, h - 2.dp.toPx()),
                                size = Size(size.width, 2.dp.toPx()),
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = BaColors.Navy,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 56.dp),
                        )
                        Spacer(Modifier.height(5.dp))
                        Spacer(
                            Modifier
                                .width(46.dp)
                                .height(4.dp)
                                .background(BaColors.YellowFill, RoundedCornerShape(2.dp)),
                        )
                    }
                    Box(modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp)) {
                        BaIconButton(
                            onClick = onDismissRequest,
                            icon = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            style = BaButtonStyle.Ghost,
                            tint = BaColors.Ink,
                        )
                    }
                }
                // —— 内容区（可滚动） ——
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    content = content,
                )
                // —— 操作区 ——
                if (confirmButton != null || dismissButton != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (dismissButton != null) dismissButton()
                        if (dismissButton != null && confirmButton != null) Spacer(Modifier.width(MuseSpacing.md))
                        if (confirmButton != null) confirmButton()
                    }
                }
            }
        }
        }
    }
}
