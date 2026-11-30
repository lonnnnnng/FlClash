package com.lonnnnnng.flclash.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** 作者 long：规则只用右侧标记表达选择，整组保持中性表面，不能把批选误画成已生效的策略状态。 */
@Composable
internal fun ExtensionRuleSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = AppSuperellipseShape(26.dp), color = dashboardCardColor()) {
        Column(content = content)
    }
}

@Composable
internal fun ExtensionRuleDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier.padding(horizontal = 16.dp), thickness = .75.dp,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .14f))
}

/** 作者 long：18dp圆标保留48dp独立触点；批选不能触发正文编辑，禁用时也不能派发旧选择。 */
@Composable
internal fun ExtensionRuleSelection(checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier) {
    val progress = animateFloatAsState(if (checked) 1f else 0f,
        tween(150, easing = CubicBezierEasing(0f, 0f, .58f, 1f)), label = "extensionRuleCheck")
    val colors = MaterialTheme.colorScheme
    val active = if (enabled) colors.primary else colors.onSurface.copy(alpha = .38f)
    val idle = if (enabled) colors.onSurfaceVariant else colors.onSurface.copy(alpha = .38f)
    val mark = if (enabled) colors.onPrimary else colors.surface
    IconToggleButton(checked, onCheckedChange, enabled = enabled, modifier = modifier.size(48.dp)) {
        Canvas(Modifier.size(18.dp).drawWithCache {
            val path = Path().apply {
                moveTo(size.width * .22f, size.height * .52f)
                lineTo(size.width * .42f, size.height * .72f)
                lineTo(size.width * .78f, size.height * .30f)
            }
            val measure = PathMeasure().apply { setPath(path, false) }
            val segment = Path()
            val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Square)
            // 作者 long：勾线随150ms进度绘制，路径只随尺寸重建，不让每帧动画重组整条规则。
            onDrawBehind {
                val fraction = progress.value
                if (fraction < 1f) drawCircle(idle.copy(alpha = idle.alpha * (1f - fraction)),
                    radius = size.width / 2 - 1.dp.toPx(), style = stroke)
                if (fraction > 0f) {
                    drawCircle(active.copy(alpha = active.alpha * fraction))
                    segment.reset()
                    measure.getSegment(0f, measure.length * fraction, segment, true)
                    drawPath(segment, mark, style = stroke)
                }
            }
        }) { }
    }
}
