package com.lonnnnnng.flclash.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

private data class RetainedEntry<K, T>(val key: K, val value: T, val initial: Boolean)

/** 作者 long：退出项留在下一个旧邻居之前，不能追加到末尾，否则删除中间行会先跳位再收缩。 */
internal fun <T, K> retainLeavingEntries(previous: List<T>, next: List<T>, keyOf: (T) -> K): List<T> {
    val keys = next.map(keyOf).toSet()
    val before = mutableMapOf<K, List<T>>()
    var pending = mutableListOf<T>()
    previous.forEach { item ->
        val key = keyOf(item)
        if (key !in keys) pending.add(item)
        else if (pending.isNotEmpty()) { before[key] = pending; pending = mutableListOf() }
    }
    return next.flatMap { before[keyOf(it)].orEmpty() + it } + pending
}

/** 作者 long：首次数据直接稳定；新项入场，旧项冻结最后有效值，重加同一身份反向接管现有动画。 */
@Composable
internal fun <K, T> RetainedEntryColumn(entries: List<T>, keyOf: (T) -> K, tag: String,
    modifier: Modifier = Modifier, content: @Composable (T, Boolean, Int) -> Unit) {
    var shown by remember { mutableStateOf(entries.map { RetainedEntry(keyOf(it), it, true) }) }
    val current = entries.associateBy(keyOf)
    val latestKeys by rememberUpdatedState(current.keys)
    LaunchedEffect(entries) {
        val old = shown.associateBy { it.key }
        val next = entries.map { RetainedEntry(keyOf(it), it, old[keyOf(it)]?.initial ?: false) }
        shown = retainLeavingEntries(shown, next) { it.key }
    }
    Column(modifier) {
        shown.forEachIndexed { index, entry -> key(entry.key) {
            val active = entry.key in current
            SelectionEntryTransition(active, Modifier.testTag("${tag}_${entry.key}"), initiallyVisible = entry.initial,
                onHidden = {
                    // 作者 long：旧退出回执可能晚于重加；只回收当前仍缺失的身份，不能误删刚恢复的行。
                    if (entry.key !in latestKeys) shown = shown.filterNot { it.key == entry.key }
                }) { content(current[entry.key] ?: entry.value, active, index) }
        } }
    }
}
