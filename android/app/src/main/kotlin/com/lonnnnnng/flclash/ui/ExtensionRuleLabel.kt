package com.lonnnnnng.flclash.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import com.lonnnnnng.flclash.service.ExtensionRule
import com.lonnnnnng.flclash.service.ExtensionRules
import com.lonnnnnng.flclash.ui.theme.proxyDelaySuccessColor
import com.lonnnnnng.flclash.ui.theme.proxyDelayWarningColor

/** 作者 long：配置扩展与独立全局页共用规则信息层级；展示拆分不改变逻辑表达式、原文或稳定ID。 */
@Composable
internal fun ExtensionRuleLabel(rule: ExtensionRule, modifier: Modifier = Modifier) {
    val fields = remember(rule.value) { ExtensionRules.fields(rule.value) }
    val targetIndex = if (fields.last().equals("no-resolve", true)) fields.lastIndex - 1 else fields.lastIndex
    val target = fields[targetIndex]
    val content = fields.subList(1, targetIndex).joinToString(",")
    val targetColor = when (target.uppercase()) {
        "DIRECT", "COMPATIBLE" -> proxyDelaySuccessColor()
        "REJECT", "REJECT-DROP" -> proxyDelayWarningColor()
        else -> MaterialTheme.colorScheme.tertiary
    }
    Layout(modifier = modifier, content = {
        Text(fields.first(), Modifier.testTag("extension_label_type_${rule.id}"),
            style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(target, Modifier.testTag("extension_label_target_${rule.id}"), color = targetColor,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (content.isNotEmpty()) Text(content, Modifier.testTag("extension_label_content_${rule.id}"),
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = 16.dp.roundToPx().coerceAtMost(width)
        // 作者 long：沿固定Flutter RuleItem按类型字宽给目标30%～50%的上限；在测量期分配，不为每行额外创建子组合。
        val typeWidth = measurables[0].maxIntrinsicWidth(Constraints.Infinity)
        val targetLimit = (width - gap - typeWidth).coerceIn((width * .3f).toInt(), (width * .5f).toInt())
        val targetPlaceable = measurables[1].measure(Constraints(maxWidth = targetLimit))
        val labelWidth = (width - gap - targetPlaceable.width).coerceAtLeast(0)
        val typePlaceable = measurables[0].measure(Constraints(maxWidth = labelWidth))
        val contentPlaceable = measurables.getOrNull(2)?.measure(Constraints(maxWidth = labelWidth))
        val labelHeight = typePlaceable.height + (contentPlaceable?.height ?: 0)
        val height = constraints.constrainHeight(maxOf(labelHeight, targetPlaceable.height))
        layout(width, height) {
            val top = (height - labelHeight) / 2
            typePlaceable.placeRelative(0, top)
            contentPlaceable?.placeRelative(0, top + typePlaceable.height)
            targetPlaceable.placeRelative(width - targetPlaceable.width, (height - targetPlaceable.height) / 2)
        }
    }
}
