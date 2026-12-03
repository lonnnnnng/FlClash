package com.lonnnnnng.flclash.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lonnnnnng.flclash.data.Script
import com.lonnnnnng.flclash.service.ExtensionRule
import com.lonnnnnng.flclash.service.ExtensionRules
import com.lonnnnnng.flclash.service.ExtensionTarget
import java.util.UUID
import kotlin.math.abs

@Composable
internal fun ProfileExtensionRoute(id: Long, controller: ProfileExtensionController, scripts: List<Script>,
    canEditSource: Boolean, onDismiss: () -> Unit, onOpenScripts: () -> Unit, onDns: () -> Unit, onProviders: () -> Unit) {
    val state by controller.state.collectAsState()
    LaunchedEffect(id) { controller.open(id) }
    LaunchedEffect(scripts) { controller.refreshApplied() }
    if (!state.ready || state.loading) {
        // 作者 long：首次读库结束前不能让空profile消费已恢复的保存树，否则子页与批选会被初始空快照重置。
        ProfileEditorPage({}, { Text(tr("扩展")) }, { CircularProgressIndicator(Modifier.padding(24.dp)) })
        return
    }
    val draft = state.draft ?: return
    EncryptedEditorState(draft.session, draft.uiDraft, { controller.ui(draft.session, it) }, controller::uiFailure) { checkpoint ->
        ProfileExtensionEditor(state, scripts, onDismiss = { controller.close(onDismiss) }, onApply = controller::apply,
            onMode = { if (checkpoint()) controller.mode(it) }, onScript = { if (checkpoint()) controller.script(it) },
            onTarget = { if (checkpoint()) controller.target(it) }, onRules = controller::rules,
            onGlobalRules = controller::globalRules, onDisabled = { if (checkpoint()) controller.disabled(it) },
            onRulesFromSnapshot = { before, after -> if (checkpoint()) controller.rules(before, after) },
            onGlobalRulesFromSnapshot = { before, after -> if (checkpoint()) controller.globalRules(before, after) },
            onRetryPending = controller::retryPending, onDiscardPending = controller::discardPending,
            onOpenScripts = onOpenScripts, onRetry = { controller.open(id, reload = true) },
            onSkipApply = { controller.closeWithoutApplying(onDismiss) }, canEditSource = canEditSource, onDns = onDns, onProviders = onProviders)
    }
}

private data class ExtensionPageSnapshot(
    val owner: Long?, val page: Int, val state: ProfileExtensionUiState, val scripts: List<Script>,
    val rules: List<ExtensionRule>, val ordered: List<ExtensionRule>, val visible: List<ExtensionRule>,
    val query: String, val selected: Set<String>, val sorting: Boolean, val selectedVisibleIds: Set<String>,
)

/** 作者 long：列表操作即时保存为扩展元数据；当前配置显式或退出应用，未选中的配置只保存，不切换核心。 */
@Composable
internal fun ProfileExtensionEditor(state: ProfileExtensionUiState, scripts: List<Script>, onDismiss: () -> Unit,
    onApply: () -> Unit, onMode: (String) -> Unit, onScript: (Long?) -> Unit, onTarget: (String?) -> Unit,
    onRules: (List<ExtensionRule>) -> Unit, onGlobalRules: (List<ExtensionRule>) -> Unit, onDisabled: (Set<String>) -> Unit,
    onOpenScripts: () -> Unit, onRetry: () -> Unit, onSkipApply: () -> Unit, canEditSource: Boolean = false,
    onDns: () -> Unit = {}, onProviders: () -> Unit = {},
    onRulesFromSnapshot: ((List<ExtensionRule>, List<ExtensionRule>) -> Unit)? = null,
    onGlobalRulesFromSnapshot: ((List<ExtensionRule>, List<ExtensionRule>) -> Unit)? = null,
    onRetryPending: () -> Unit = {}, onDiscardPending: () -> Unit = {}) {
    val ownerId = state.draft?.profileId ?: state.profile?.id
    // 作者 long：已保存的加密草稿以普通 MutableState<Int> 恢复，页码需接受该类型才能重新打开。
    var subpage by rememberSaveable(ownerId) { mutableStateOf(0) }
    var query by rememberSaveable(ownerId, subpage) { mutableStateOf("") }
    var formId by rememberSaveable(ownerId) { mutableStateOf<String?>(null) }
    // 作者 long：表单持有打开时的原规则身份与原值；列表回读失去该ID不能把“编辑”解释为“新增”。
    var formOriginalValue by rememberSaveable(ownerId) { mutableStateOf<String?>(null) }
    var pendingRuleId by rememberSaveable(ownerId) { mutableStateOf<String?>(null) }
    var pendingRuleValue by rememberSaveable(ownerId) { mutableStateOf<String?>(null) }
    val selectedSaver = listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() })
    var selected by rememberSaveable(ownerId, subpage, stateSaver = selectedSaver) { mutableStateOf(setOf<String>()) }
    var sorting by rememberSaveable(ownerId, subpage) { mutableStateOf(false) }
    var showTarget by rememberSaveable(ownerId) { mutableStateOf(false) }
    var showPresets by rememberSaveable(ownerId) { mutableStateOf(false) }
    var confirmDelete by rememberSaveable(ownerId, subpage) { mutableStateOf(false) }
    var deleteAttempted by rememberSaveable(ownerId, subpage) { mutableStateOf(false) }
    var pendingDeleteIds by rememberSaveable(ownerId, subpage) { mutableStateOf(emptyList<String>()) }
    var pendingDeleteVersion by rememberSaveable(ownerId, subpage) { mutableStateOf<Long?>(null) }
    val busy = state.loading || state.saving || state.applying || pendingDeleteVersion != null
    val canChange = !busy && !state.blocked && !state.interrupted
    val global = subpage == 2
    val rules = if (global) state.globalRules else state.settings.rules
    var ordered by remember(rules) { mutableStateOf(rules) }
    val visible = ordered.filter { it.value.contains(query, true) }
    val selectedVisibleIds = visible.map { it.id }.filter { it in selected }.toSet()
    LaunchedEffect(rules, query, state.loading, state.profile?.id, state.saving, state.saveResultVersion, pendingDeleteVersion) {
        if (!state.loading && !state.saving && (state.profile == null || state.interrupted)) pendingDeleteVersion = null
        if (!state.loading && state.profile != null) {
            // 作者 long：规则被其他入口移除后只保留仍存在的选择；加载中空列表不能擦除重建恢复的批选。
            selected = selected.intersect(rules.map { it.id }.toSet())
            val pendingVersion = pendingDeleteVersion
            if (pendingVersion != null) {
                if (rules.none { it.id in pendingDeleteIds }) {
                    confirmDelete = false
                    pendingDeleteVersion = null
                    pendingDeleteIds = emptyList()
                } else if (!state.saving && state.saveResultVersion > pendingVersion) {
                    // 作者 long：保存失败继续显示同一确认与已选项，不能让用户重新勾选才能重试。
                    pendingDeleteVersion = null
                    pendingDeleteIds = emptyList()
                }
            }
            if (pendingDeleteVersion == null && rules.none { it.id in selected && it.value.contains(query, true) }) confirmDelete = false
        }
    }
    LaunchedEffect(rules, pendingRuleId, pendingRuleValue, state.saving) {
        if (!state.saving && pendingRuleId != null && rules.any { it.id == pendingRuleId && it.value == pendingRuleValue }) {
            formId = null; pendingRuleId = null; pendingRuleValue = null
        }
    }
    fun persist(value: List<ExtensionRule>) {
        if (!canChange) return
        if (global) onGlobalRulesFromSnapshot?.invoke(rules, value) ?: onGlobalRules(value)
        else onRulesFromSnapshot?.invoke(rules, value) ?: onRules(value)
    }
    fun back() {
        if (!busy) {
            if (selected.isNotEmpty()) selected = emptySet()
            else if (subpage > 0) { subpage--; query = ""; sorting = false }
            else onDismiss()
        }
    }
    val rootScroll = rememberSaveable(ownerId, saver = ScrollState.Saver) { ScrollState(0) }
    val controlsScroll = rememberSaveable(ownerId, saver = ScrollState.Saver) { ScrollState(0) }
    val globalScroll = rememberSaveable(ownerId, saver = ScrollState.Saver) { ScrollState(0) }
    val pageSnapshot = ExtensionPageSnapshot(ownerId, subpage, state, scripts, rules, ordered, visible, query, selected, sorting, selectedVisibleIds)
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    fun navigate(page: Int) {
        if (busy) return
        subpage = page; query = ""; selected = emptySet(); sorting = false
    }
    ProfileEditorWindow(onDismissRequest = ::back) {
        // 作者 long：标题、返回和保存操作与正文共享同一页面快照和时钟，不能先切标题再让旧正文退场。
        key(ownerId) {
            // 作者 long：新旧页同时淡变时仍有不透明底面，不能透出Dialog的系统遮罩而让浅色整屏闪灰。
            AnimatedContent(pageSnapshot, contentKey = { it.page }, modifier = Modifier.fillMaxSize().background(dashboardPageColor()).clipToBounds(),
                transitionSpec = {
                    val sign = if (targetState.page > initialState.page) direction else -direction
                    ((slideInHorizontally(tween(450, easing = SheetPageEasing)) { it * sign / 4 } + fadeIn(tween(180, delayMillis = 68))) togetherWith
                        (slideOutHorizontally(tween(450, easing = SheetPageEasing)) { -it * sign / 4 } + fadeOut(tween(135)))).using(null)
                }, label = "extensionPage") { shown ->
                val pageActive = shown.owner == ownerId && shown.page == subpage
                val pageCanChange = canChange && pageActive
                val pageScroll = when (shown.page) { 1 -> controlsScroll; 2 -> globalScroll; else -> rootScroll }
                Box(Modifier.fillMaxSize().background(dashboardPageColor()).testTag("extension_page_${shown.page}").blockSheetInput(!pageActive)) {
                    ProfileEditorPageContent(onDismissRequest = { if (pageActive) back() },
                        title = { Text(when (shown.page) { 1 -> tr("管理全局附加规则"); 2 -> tr("全局附加规则"); else -> tr("扩展") }) },
                        backTag = "profile_extension_back", navigationButtonSurface = true,
                        navigationButtonSize = 40.dp, toolbarHeight = 72.dp,
                        bottomBar = if (shown.page == 0) null else ({
                            // 作者 long：停靠条与退场页共用冻结快照；隐藏页不得消费新查询或在转场中修改当前草稿。
                            DockedProfileSearch(shown.query, { if (pageActive) query = it },
                                tag = if (shown.page == 1) "extension_global_search" else "extension_rules_search",
                                placeholder = if (shown.page == 1) tr("搜索全局规则") else tr("搜索规则"),
                                enabled = pageActive && !busy)
                        }),
                        confirmButton = {
                            if (shown.page == 0 && shown.state.isCurrent && (!shown.state.applied || shown.state.applying)) {
                                TextButton(onClick = { if (pageActive) onApply() }, enabled = pageCanChange,
                                    modifier = Modifier.testTag("profile_extension_apply")) {
                                    if (shown.state.applying) CircularProgressIndicator(Modifier.size(20.dp)) else Text(tr("立即应用"))
                                }
                            }
                        }, text = {
                        Column(Modifier.fillMaxWidth().verticalScroll(pageScroll), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            shown.state.error?.let { error ->
                                Text(tr(error), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("profile_extension_error"))
                                Row {
                                    TextButton(onClick = when { shown.state.draft?.pending != null -> onRetryPending; shown.state.profile == null -> onRetry; else -> onApply },
                                        enabled = pageActive && !busy && !shown.state.blocked) { Text(if (shown.state.draft?.pending?.committed == true) tr("继续编辑") else tr("重试")) }
                                    if (shown.state.draft?.pending != null) TextButton(onClick = onDiscardPending, enabled = pageActive && !busy) { Text(tr("放弃这次保存")) }
                                    TextButton(onClick = onSkipApply, enabled = pageActive && !busy) { Text(tr("暂不应用并退出")) }
                                }
                            }
                            if (shown.state.loading) CircularProgressIndicator(Modifier.padding(24.dp))
                            shown.state.profile?.let { profile ->
                                if (shown.page == 0) {
                                    Text(profile.realLabel, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(if (shown.state.saving) tr("保存中…") else if (shown.state.draft?.pending != null) tr("上次保存待处理") else if (!shown.state.isCurrent) tr("已保存，选用此配置时应用") else if (shown.state.applied) tr("已应用") else tr("已保存，返回时自动应用"),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    ProfileFormSection {
                                        listOf("standard" to tr("标准"), "script" to tr("脚本")).forEach { (mode, label) ->
                                            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(enabled = pageCanChange) { onMode(mode) }.testTag("profile_extension_mode_$mode"), verticalAlignment = Alignment.CenterVertically) {
                                                RadioButton(selected = shown.state.mode == mode, onClick = null)
                                                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                                    Text(label, style = MaterialTheme.typography.titleSmall)
                                                    Text(if (mode == "standard") tr("附加规则并设置默认目标") else tr("通过 JavaScript 修改配置"), style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                        }
                                    }
                                }
                                if (shown.page == 1) {
                                    val visibleGlobals = shown.state.globalRules.filter { it.value.contains(shown.query, true) }
                                    if (visibleGlobals.isNotEmpty()) ExtensionRuleSurface(Modifier.testTag("extension_global_surface")) {
                                        visibleGlobals.forEachIndexed { index, rule -> key(rule.id) {
                                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(pageCanChange) {
                                                onDisabled(shown.state.settings.disabledGlobalRuleIds.let { if (rule.id in it) it - rule.id else it + rule.id })
                                            }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                                ExtensionRuleLabel(rule, Modifier.weight(1f).padding(end = 12.dp, top = 7.dp, bottom = 7.dp))
                                                Switch(checked = rule.id !in shown.state.settings.disabledGlobalRuleIds, onCheckedChange = { checked ->
                                                    onDisabled(if (checked) shown.state.settings.disabledGlobalRuleIds - rule.id else shown.state.settings.disabledGlobalRuleIds + rule.id)
                                                }, enabled = pageCanChange, modifier = Modifier.testTag("extension_global_toggle_${rule.id}"))
                                            }
                                            if (index != visibleGlobals.lastIndex) ExtensionRuleDivider()
                                        } }
                                    }
                                    if (shown.state.globalRules.isEmpty()) Text(tr("暂无全局附加规则"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    TextButton(onClick = { if (pageActive) navigate(2) }, enabled = pageActive && !busy, modifier = Modifier.testTag("extension_global_edit")) { Text(tr("前往配置全局附加规则")) }
                                } else if (shown.page == 2 || shown.state.mode == "standard") {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (shown.selected.isEmpty()) tr("附加规则 · {0}", shown.rules.size) else tr("已选 {0} 项", shown.selected.size), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                        if (shown.selected.isNotEmpty()) {
                                            IconButton(onClick = { selected = if (shown.visible.all { it.id in shown.selected }) emptySet() else shown.visible.map { it.id }.toSet() }, enabled = pageCanChange,
                                                modifier = Modifier.testTag("extension_select_all")) { Icon(Icons.Outlined.SelectAll, null) }
                                            IconButton(onClick = { deleteAttempted = false; confirmDelete = true }, enabled = pageCanChange && shown.selectedVisibleIds.isNotEmpty(), modifier = Modifier.testTag("extension_delete_selected")) { Icon(Icons.Outlined.Delete, null) }
                                        } else {
                                            IconButton(onClick = { sorting = !shown.sorting }, enabled = pageCanChange && shown.rules.size > 1, modifier = Modifier.testTag("extension_sort")) { Icon(Icons.Outlined.SwapVert, null) }
                                            IconButton(onClick = { showPresets = true }, enabled = pageCanChange, modifier = Modifier.testTag("extension_presets")) { Icon(Icons.Outlined.AutoAwesome, null) }
                                            IconButton(onClick = { formOriginalValue = null; formId = "new" }, enabled = pageCanChange, modifier = Modifier.testTag("extension_rule_add")) { Icon(Icons.Outlined.Add, null) }
                                        }
                                    }
                                    if (shown.sorting) Text(tr("长按拖动调整顺序，或使用上下移动按钮"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (shown.rules.isEmpty()) Text(tr("暂无附加规则"), Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (shown.visible.isNotEmpty()) ExtensionRuleSurface(Modifier.testTag("extension_rules_surface")) {
                                    shown.visible.forEachIndexed { visibleIndex, rule -> key(rule.id) {
                                        ExtensionRuleRow(rule, shown.ordered.indexOf(rule), shown.ordered.size, shown.sorting, pageCanChange, rule.id in shown.selected, shown.selected.isNotEmpty(),
                                            onSelected = { selected = if (rule.id in shown.selected) shown.selected - rule.id else shown.selected + rule.id },
                                            onEdit = { formOriginalValue = rule.value; formId = rule.id },
                                            onMove = { to ->
                                                val from = ordered.indexOfFirst { it.id == rule.id }
                                                if (pageActive && from >= 0 && to in ordered.indices) ordered = ordered.toMutableList().apply { add(to, removeAt(from)) }
                                            // 作者 long：上移按钮同一回调先改顺序再提交；绘制快照尚未重组，提交必须读取当前草稿。
                                            }, onDrop = { if (pageActive) persist(ordered) }, onCancel = { if (pageActive) ordered = rules })
                                        if (visibleIndex != shown.visible.lastIndex) ExtensionRuleDivider()
                                    } }
                                    }
                                    if (shown.page != 2) {
                                        ProfileSectionRow(tr("默认目标"), modifier = Modifier.testTag("extension_match_target"),
                                            detail = profile.matchTarget ?: tr("跟随配置"), icon = Icons.Outlined.Route, enabled = pageCanChange) { showTarget = true }
                                        if (profile.matchTarget != null && profile.matchTarget !in shown.state.targets) Text(tr("默认目标已不在配置中，请重新选择"), color = MaterialTheme.colorScheme.error)
                                        TextButton(onClick = { if (pageActive) navigate(1) }, enabled = pageActive && !busy, modifier = Modifier.testTag("extension_global_control")) { Text(tr("管理全局附加规则")) }
                                    }
                                } else {
                                    Text(tr("脚本"), style = MaterialTheme.typography.titleSmall)
                                    if (shown.scripts.isEmpty()) Text(tr("暂无脚本，请先前往配置脚本"), Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    shown.scripts.forEach { script ->
                                        Row(Modifier.fillMaxWidth().clickable(enabled = pageCanChange) { onScript(if (profile.scriptId == script.id) null else script.id) }
                                            .padding(vertical = 8.dp).testTag("extension_script_${script.id}"), verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Outlined.Code, null)
                                            Text(script.label, Modifier.weight(1f).padding(horizontal = 16.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            Checkbox(profile.scriptId == script.id, onCheckedChange = null)
                                        }
                                    }
                                    TextButton(onClick = onOpenScripts, enabled = pageCanChange, modifier = Modifier.testTag("extension_manage_scripts")) { Text(tr("前往配置脚本")) }
                                }
                                if (shown.page == 0) {
                                    HorizontalDivider(Modifier.padding(top = 12.dp))
                                    ProfileSectionRow("DNS", modifier = Modifier.testTag("profile_extension_dns"), detail = tr("覆盖当前配置的 DNS 设置"),
                                        icon = Icons.Outlined.Dns, enabled = canEditSource && pageCanChange, onClick = onDns)
                                    ProfileSectionRow("Provider", modifier = Modifier.testTag("profile_extension_providers"), detail = tr("代理和规则资源"),
                                        icon = Icons.Outlined.Cloud, enabled = canEditSource && pageCanChange, onClick = onProviders)
                                }
                                Spacer(Modifier.height(16.dp))
                            }
                        }
                    })
                }
            }
        }
    }
    if (showTarget) ExtensionTargetPicker(state.profile?.matchTarget, state.targets, true, { showTarget = false }, state.targetChoices) { showTarget = false; onTarget(it) }
    if (showPresets) ExtensionPresets({ showPresets = false }) { values ->
        showPresets = false
        persist(rules + values.map { ExtensionRule(UUID.randomUUID().toString(), it) })
    }
    formId?.let { id ->
        val initial = formOriginalValue?.let { ExtensionRule(id, it) }
        val actual = rules.firstOrNull { it.id == id }
        val ownResult = pendingRuleId == id && actual?.value == pendingRuleValue
        val conflict = when {
            state.blocked -> tr("配置或规则已变化，草稿已保留，请返回后重新打开")
            id != "new" && !ownResult && actual != initial -> tr("原规则已被修改或删除，草稿已保留，请返回后重新打开")
            else -> null
        }
        ExtensionRuleForm(initial, state.targets, state.saving, state.error,
            blockedMessage = conflict,
            onRetryPending = onRetryPending.takeIf { state.interrupted },
            onDiscardPending = onDiscardPending.takeIf { state.interrupted },
            committed = state.draft?.pending?.committed == true,
            onDismiss = { formId = null; formOriginalValue = null; pendingRuleId = null; pendingRuleValue = null; if (state.draft?.pending != null) onDiscardPending() }) { rule ->
            if (conflict == null && canChange) {
                pendingRuleId = rule.id; pendingRuleValue = rule.value
                persist(if (id == "new") rules + rule else rules.map { if (it.id == id) rule else it })
            }
        }
    }
    if (confirmDelete) EditorAlertDialog(onDismissRequest = { if (!busy) confirmDelete = false }, title = { Text(tr("删除规则")) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tr("删除所选 {0} 条规则？", selectedVisibleIds.size))
            if (deleteAttempted && pendingDeleteVersion == null) state.error?.let {
                Text(tr(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("extension_delete_error"))
            }
            if (state.interrupted) Row {
                TextButton(onClick = onRetryPending, enabled = !busy && !state.blocked,
                    modifier = Modifier.testTag("extension_delete_retry")) { Text(if (state.draft?.pending?.committed == true) tr("继续编辑") else tr("重试删除")) }
                TextButton(onClick = { confirmDelete = false; onDiscardPending() }, enabled = !busy) { Text(tr("放弃这次保存")) }
            }
        }
    }, confirmButton = { TextButton(onClick = {
        if (!busy && pendingDeleteVersion == null && selectedVisibleIds.isNotEmpty()) {
            // 作者 long：与Flutter全局规则一致，只删除当前筛选结果中的已选项；隐藏选择留待用户继续处理。
            pendingDeleteIds = selectedVisibleIds.toList()
            pendingDeleteVersion = state.saveResultVersion
            deleteAttempted = true
            persist(rules.filterNot { it.id in selectedVisibleIds })
        }
    }, enabled = canChange && selectedVisibleIds.isNotEmpty(), modifier = Modifier.testTag("extension_delete_confirm")) {
        Text(if (pendingDeleteVersion != null) tr("删除中…") else tr("删除"))
    } }, dismissButton = { TextButton(onClick = { confirmDelete = false; if (state.draft?.pending != null) onDiscardPending() }, enabled = !busy,
        modifier = Modifier.testTag("extension_delete_cancel")) { Text(tr("取消")) } })
}

@Composable
private fun ExtensionRuleRow(rule: ExtensionRule, index: Int, count: Int, sorting: Boolean, enabled: Boolean, selected: Boolean, selecting: Boolean,
    onSelected: () -> Unit, onEdit: () -> Unit, onMove: (Int) -> Unit, onDrop: () -> Unit, onCancel: () -> Unit) {
    val move by rememberUpdatedState(onMove)
    val drop by rememberUpdatedState(onDrop)
    val cancel by rememberUpdatedState(onCancel)
    val position by rememberUpdatedState(index)
    var measuredHeight by remember { mutableIntStateOf(0) }
    val extent by rememberUpdatedState(measuredHeight.toFloat())
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).onSizeChanged { measuredHeight = it.height }
        .then(if (sorting && enabled) Modifier.pointerInput(rule.id, count) {
        var distance = 0f
        var dragging = false
        // 作者 long：删除/筛选会取消旧列表项的手势，取消时绝不能提交旧顺序，否则会把刚删除的规则重新写回。
        detectDragGesturesAfterLongPress(onDragStart = { distance = 0f; dragging = true }, onDragEnd = {
            if (dragging) { dragging = false; drop() }
        }, onDragCancel = {
            if (dragging) { dragging = false; cancel() }
        }, onDrag = { change, delta ->
            change.consume(); distance += delta.y
            if (extent > 0 && abs(distance) >= extent) { val to = (position + if (distance > 0) 1 else -1).coerceIn(0, count - 1); if (to != position) move(to); distance = 0f }
        })
    } else Modifier).clickable(enabled) {
        // 作者 long：已有批选时正文继续选取，不能突然打开编辑器丢失批选语境；全部取消后恢复编辑入口。
        if (selecting) onSelected() else onEdit()
    }.padding(start = 16.dp, end = 1.dp).testTag("extension_rule_${rule.id}"), verticalAlignment = Alignment.CenterVertically) {
        ExtensionRuleLabel(rule, Modifier.weight(1f).padding(vertical = 7.dp))
        if (sorting) {
            IconButton(onClick = { move(index - 1); drop() }, enabled = enabled && index > 0, modifier = Modifier.testTag("extension_up_${rule.id}")) { Icon(Icons.Outlined.KeyboardArrowUp, null) }
            IconButton(onClick = { move(index + 1); drop() }, enabled = enabled && index < count - 1, modifier = Modifier.testTag("extension_down_${rule.id}")) { Icon(Icons.Outlined.KeyboardArrowDown, null) }
        }
        ExtensionRuleSelection(selected, enabled, { onSelected() }, Modifier.testTag("extension_rule_select_${rule.id}"))
    }
}

@Composable
private fun ExtensionTargetPicker(selected: String?, targets: List<String>, follow: Boolean, onDismiss: () -> Unit,
    choices: List<ExtensionTarget> = emptyList(), onSelect: (String?) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val followLabel = tr("跟随配置")
    val descriptions = remember(choices) { choices.associateBy { it.name } }
    val sections = remember(targets, descriptions, query, follow, followLabel) {
        val filter = query.trim()
        buildList<String?> {
            if (follow && followLabel.contains(filter, ignoreCase = true)) add(null)
            addAll(targets.filter { it.contains(filter, ignoreCase = true) || descriptions[it]?.type?.contains(filter, ignoreCase = true) == true })
        }.groupBy { descriptions[it]?.section.orEmpty() }
    }
    val scroll = rememberScrollState()
    val rows: @Composable ((String?) -> Unit) -> Unit = { choose ->
        if (sections.isEmpty()) Text(tr("没有匹配的结果"), Modifier.fillMaxWidth().padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        sections.forEach { (section, visibleTargets) ->
            if (section.isNotEmpty()) Text(tr(section), Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ExtensionRuleSurface(Modifier.testTag("extension_target_surface${section}")) {
                visibleTargets.forEachIndexed { index, target ->
                    val tag = if (target == null) "extension_follow_profile" else "extension_target_$target"
                    Row(Modifier.fillMaxWidth().selectable(target == selected, role = Role.RadioButton) { choose(target) }
                        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(target ?: followLabel, maxLines = if (follow) 1 else 2, overflow = TextOverflow.Ellipsis)
                            descriptions[target]?.type?.takeIf { it.isNotEmpty() }?.let { type ->
                                Text(type, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (target == selected) {
                            Spacer(Modifier.width(16.dp))
                            AppGlyphIcon(AppGlyphs.check, Modifier.size(24.dp).testTag("${tag}_selected"), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (index != visibleTargets.lastIndex) ExtensionRuleDivider()
                }
            }
        }
    }
    val search: @Composable () -> Unit = {
        DockedProfileSearch(query, { query = it }, "extension_target_search", placeholder = tr("搜索目标"))
    }
    if (!follow) {
        ProfileEditorPage(onDismiss, { Text(tr("选择目标")) }, {
            Column(Modifier.fillMaxWidth().verticalScroll(scroll)) { rows(onSelect) }
        }, bottomBar = search)
        return
    }
    // 作者 long：null 本身就是有效的「跟随配置」，需单独记录用户是否点选，避免返回误清已有目标。
    var picked by rememberSaveable { mutableStateOf(false) }
    var pendingTarget by rememberSaveable { mutableStateOf<String?>(null) }
    ConnectionModalSheet(onDismiss = { if (picked) onSelect(pendingTarget) else onDismiss() },
        contentScrollState = scroll, avoidIme = true, restoreDetentAfterIme = true,
        sheetTag = "extension_target_sheet", handleHeight = 12.dp,
        sheetShape = AppSuperellipseShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 0.dp, bottomEnd = 0.dp)) { close ->
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        DashboardSheetHeader(tr("选择目标"), "extension_target_close", close)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 8.dp)) {
            rows { target ->
                if (!picked) {
                    pendingTarget = target
                    picked = true
                    keyboard?.hide()
                    close()
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { search() }
    }
}

@Composable
internal fun ExtensionRuleForm(initial: ExtensionRule?, targets: List<String>, saving: Boolean, saveError: String?,
    blockedMessage: String? = null, onRetryPending: (() -> Unit)? = null, onDiscardPending: (() -> Unit)? = null,
    committed: Boolean = false, sheetPresentation: Boolean = false, sheetCloseRequested: Boolean = false,
    defaultType: String = "DOMAIN-SUFFIX",
    onDismiss: () -> Unit, onSave: (ExtensionRule) -> Unit) {
    val fields = remember(initial) { initial?.let { ExtensionRules.fields(it.value) }.orEmpty() }
    var type by rememberSaveable { mutableStateOf(fields.firstOrNull() ?: defaultType) }
    var content by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(if (fields.size > 2) fields[1] else "")) }
    val ruleId = rememberSaveable { initial?.id ?: UUID.randomUUID().toString() }
    var target by rememberSaveable { mutableStateOf(fields.getOrNull(if (fields.lastOrNull() == "no-resolve") fields.lastIndex - 1 else fields.lastIndex) ?: "DIRECT") }
    var noResolve by rememberSaveable { mutableStateOf(fields.lastOrNull() == "no-resolve") }
    var rawMode by rememberSaveable { mutableStateOf(false) }
    var raw by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initial?.value.orEmpty())) }
    // 作者 long：错误和放弃确认属于尚未提交的表单，重建后应继续原决策，不得静默撤销确认或隐藏错误。
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var selectTarget by rememberSaveable { mutableStateOf(false) }
    var typeMenu by rememberSaveable { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    var closeSheet by rememberSaveable { mutableStateOf(false) }
    val editable = !saving && onRetryPending == null
    val includeNoResolve = noResolve && type in extensionRuleNoResolveTypes
    val value = if (rawMode) raw.text.trim() else listOfNotNull(type, content.text.trim().takeUnless { type in setOf("MATCH", "FINAL") }, target,
        "no-resolve".takeIf { includeNoResolve }).joinToString(",")
    val changed = if (initial != null) value != initial.value else
        type != defaultType || target != "DIRECT" || includeNoResolve || content.text.isNotEmpty() || raw.text.isNotEmpty()
    LaunchedEffect(sheetCloseRequested) { if (sheetCloseRequested) closeSheet = true }
    fun back() {
        if (saving) return
        // 作者 long：MATCH等无匹配内容规则也有类型/目标草稿，不能因为内容为空就静默丢弃。
        if (changed) discard = true else onDismiss()
    }
    fun saveRule() {
        if (saving || blockedMessage != null || onRetryPending != null) return
        val rule = ExtensionRule(ruleId, value)
        runCatching { ExtensionRules.validate(listOf(rule)) }.onSuccess { onSave(rule) }.onFailure { error = it.message }
    }
    fun toggleRawMode() {
        if (!rawMode) {
            raw = TextFieldValue(value)
            rawMode = true
        } else runCatching {
            ExtensionRules.validate(listOf(ExtensionRule("draft", raw.text)))
            val parsed = ExtensionRules.fields(raw.text)
            type = parsed.first(); content = TextFieldValue(if (parsed.size > 2) parsed[1] else "")
            noResolve = parsed.last() == "no-resolve"
            target = parsed[if (noResolve) parsed.lastIndex - 1 else parsed.lastIndex]
            rawMode = false; error = null
        }.onFailure { error = it.message }
    }
    val ruleFields: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            (blockedMessage ?: error ?: saveError)?.let { Text(tr(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("extension_rule_error")) }
            if (onRetryPending != null) Row {
                TextButton(onClick = onRetryPending, enabled = !saving && blockedMessage == null,
                    modifier = Modifier.testTag("extension_rule_retry")) { Text(if (committed) tr("继续编辑") else tr("重试保存")) }
                if (onDiscardPending != null) TextButton(onClick = onDiscardPending, enabled = !saving,
                    modifier = Modifier.testTag("extension_rule_discard_pending")) { Text(tr("放弃这次保存")) }
            }
            if (rawMode) OutlinedTextField(raw, { raw = it }, readOnly = !editable, label = { Text(tr("原始规则")) },
                modifier = Modifier.fillMaxWidth().testTag("extension_rule_raw"))
            else {
                Text(tr("基础信息"), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleSmall)
                ProfileFormSection(modifier = Modifier.fillMaxWidth().testTag("extension_rule_basic_section"),
                    contentPadding = PaddingValues(0.dp), spacing = 0.dp, color = profileInputSurfaceColor()) {
                    Box {
                        ProfileFormRow(tr("代理类型"), Modifier.clickable(enabled = editable) { typeMenu = true }
                            .testTag("extension_rule_type")) {
                            Text(type, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(4.dp)); Icon(Icons.Outlined.UnfoldMore, null, Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        DropdownMenu(typeMenu, { typeMenu = false }) {
                            listOf("DOMAIN", "DOMAIN-SUFFIX", "DOMAIN-KEYWORD", "DOMAIN-REGEX", "GEOSITE", "GEOIP", "IP-CIDR", "IP-CIDR6", "SRC-IP-CIDR", "DST-PORT", "SRC-PORT", "PROCESS-NAME", "PROCESS-PATH", "NETWORK", "UID", "AND", "OR", "NOT", "MATCH").forEach { action ->
                                DropdownMenuItem({ Text(action) }, onClick = { type = action; typeMenu = false }, enabled = editable,
                                    modifier = Modifier.testTag("extension_rule_option_$action"))
                            }
                        }
                    }
                    ProfileFormDivider()
                    if (type !in setOf("MATCH", "FINAL")) ProfileFormInput(tr("内容"), content.text,
                        { content = TextFieldValue(it) }, "extension_rule_content", enabled = editable,
                        invalid = error != null && content.text.isBlank(), placeholder = tr("输入规则内容"))
                    ProfileFormDivider()
                    ProfileFormRow(tr("分流策略"), Modifier.clickable(enabled = editable) { selectTarget = true }
                        .testTag("extension_rule_target")) {
                        Text(target, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(4.dp)); Icon(Icons.Outlined.UnfoldMore, null, Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (type in extensionRuleNoResolveTypes) {
                    Text(tr("附加参数"), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleSmall)
                    ProfileFormSection(modifier = Modifier.fillMaxWidth().testTag("extension_rule_parameters"),
                        contentPadding = PaddingValues(0.dp), spacing = 0.dp, color = profileInputSurfaceColor()) {
                        ProfileFormRow(tr("不解析域名"), Modifier.testTag("extension_rule_no_resolve")) {
                            Switch(noResolve, { noResolve = it }, enabled = editable)
                        }
                    }
                }
            }
        }
    }
    if (sheetPresentation) {
        val scroll = rememberScrollState()
        var formHeight by remember { mutableStateOf<Int?>(null) }
        val headerHeight = with(LocalDensity.current) { 68.dp.roundToPx() }
        ConnectionModalSheet(onDismiss = onDismiss, contentScrollState = scroll, avoidIme = true, restoreDetentAfterIme = true,
            dismissAllowed = { !saving && !changed }, sheetTag = "extension_rule_form_sheet", closeRequested = closeSheet,
            floatingForm = true, fitFormOverKeyboard = true, handleHeight = 10.dp, handleWidth = 28.dp, handleVerticalOffset = 3.dp,
            // 作者 long：键盘先占用短表单的留白；缺少正文实测高度会被当作整页内容，输入时错误拉满屏幕。
            naturalContentHeight = formHeight?.plus(headerHeight),
            onBackRequest = {
                when { saving -> true; changed -> { discard = true; true }; else -> false }
            }) { requestDismiss ->
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                ProfileFormHeader(if (initial == null) tr("添加规则") else tr("编辑规则"),
                    onClose = { if (changed) discard = true else requestDismiss() }, closeEnabled = !saving,
                    closeTag = "extension_rule_form_close", actionSurface = false) {
                    IconButton(::toggleRawMode, Modifier.size(44.dp).testTag("extension_rule_raw_mode"), enabled = editable) {
                        Icon(if (rawMode) Icons.Outlined.Edit else Icons.Outlined.Code,
                            contentDescription = tr(if (rawMode) "切换表单编辑" else "切换原始规则"))
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(::saveRule, Modifier.size(44.dp).background(profileInputSurfaceColor(), AppSuperellipseShape(1000.dp))
                        .testTag("extension_rule_confirm"),
                        enabled = !saving && blockedMessage == null && onRetryPending == null) {
                        if (saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else AppGlyphIcon(AppGlyphs.check, Modifier.size(24.dp))
                    }
                }
                ruleFields(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)
                    .wrapContentHeight(Alignment.Top, unbounded = true).onSizeChanged { formHeight = it.height })
            }
        }
    } else {
        ProfileEditorPage(::back, { Text(if (initial == null) tr("添加规则") else tr("编辑规则")) },
            { Column { TextButton(::toggleRawMode, enabled = editable, modifier = Modifier.testTag("extension_rule_raw_mode")) {
                    Text(if (rawMode) tr("表单编辑") else tr("原始规则"))
                }; ruleFields(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) } }, confirmButton = {
                TextButton(::saveRule, enabled = !saving && blockedMessage == null && onRetryPending == null,
                    modifier = Modifier.testTag("extension_rule_confirm")) { Text(if (saving) tr("保存中…") else tr("确认")) }
            })
    }
    if (selectTarget) ExtensionTargetPicker(target, (listOf("MATCH") + targets).distinct(), false, { selectTarget = false }) { target = it ?: "DIRECT"; selectTarget = false }
    if (discard) EditorAlertDialog(onDismissRequest = { discard = false }, title = { Text(tr("放弃未保存修改？")) },
        confirmButton = { TextButton(onClick = { discard = false; if (sheetPresentation) closeSheet = true else onDismiss() }) { Text(tr("放弃")) } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text(tr("继续编辑")) } })
}

private val extensionRuleNoResolveTypes = setOf("GEOIP", "IP-ASN", "IP-CIDR", "IP-CIDR6", "IP-SUFFIX", "RULE-SET")

private val extensionPresets get() = listOf(
    tr("阻止 QUIC") to listOf("AND,((NETWORK,UDP),(DST-PORT,443)),REJECT-DROP"),
    tr("阻止 STUN") to listOf("AND,((NETWORK,UDP),(DST-PORT,3478/19302)),REJECT-DROP"),
    tr("阻止 DNS over TLS") to listOf("DST-PORT,853,REJECT"),
    tr("阻止回环连接") to listOf("IP-CIDR,127.0.0.0/8,REJECT,no-resolve", "IP-CIDR,0.0.0.0/32,REJECT,no-resolve", "IP-CIDR6,::1/128,REJECT,no-resolve", "IP-CIDR6,::/128,REJECT,no-resolve", "AND,((IN-TYPE,TUN),(DST-PORT,853)),REJECT"),
    tr("局域网直连") to listOf("GEOSITE,private,DIRECT", "GEOIP,LAN,DIRECT,no-resolve"),
    tr("系统服务直连") to listOf("GEOSITE,apple,DIRECT", "GEOSITE,microsoft,DIRECT"),
    tr("BitTorrent 直连") to listOf("GEOSITE,category-public-tracker,DIRECT", "GEOSITE,category-pt,DIRECT", "PROCESS-NAME-REGEX,(?i)^(qbittorrent|transmission.*|deluge.*|aria2c|motrix|utorrent|bitcomet)(\\.exe)?$,DIRECT"),
)

@Composable
internal fun ExtensionPresets(onDismiss: () -> Unit, onAdd: (List<String>) -> Unit) {
    // 作者 long：Sheet 重建时只恢复选中的预设编号，保持 Bundle 可保存且不持久化实际规则正文。
    var selected by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    var confirmed by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    // 作者 long：关闭动画结束后才交回已确认的预设，取消和系统返回不会向父列表追加规则。
    ConnectionModalSheet(onDismiss = {
        if (confirmed) {
            confirmed = false
            onAdd(extensionPresets.filterIndexed { index, _ -> index in selected }.flatMap { it.second })
        }
        else onDismiss()
    }, contentScrollState = scroll,
        handleHeight = 12.dp, sheetTag = "extension_presets_sheet", sheetShape = AppSuperellipseShape(
            topStart = 28.dp, topEnd = 28.dp, bottomStart = 0.dp, bottomEnd = 0.dp),
        content = { requestDismiss ->
            Column(Modifier.fillMaxSize()) {
                DashboardSheetHeader(tr("快捷操作"), "extension_presets_close", requestDismiss, actions = {
                    if (selected.isNotEmpty()) IconButton(onClick = { confirmed = true; requestDismiss() }, modifier = Modifier.testTag("extension_preset_confirm")) {
                        AppGlyphIcon(AppGlyphs.check)
                    }
                })
                Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 20.dp)) {
                    Surface(shape = AppSuperellipseShape(26.dp), color = dashboardCardColor()) {
                    Column {
                    extensionPresets.forEachIndexed { index, (label, rules) ->
                        Row(Modifier.fillMaxWidth().selectable(index in selected, role = Role.Checkbox) {
                            selected = if (index in selected) selected - index else selected + index
                        }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp).testTag("extension_preset_$index"), verticalAlignment = Alignment.CenterVertically) {
                            Icon(extensionPresetIcons[index], null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(label, style = MaterialTheme.typography.titleMedium)
                                rules.forEach { raw ->
                                    Text(raw, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (index in selected) {
                                Spacer(Modifier.width(16.dp))
                                AppGlyphIcon(AppGlyphs.check, Modifier.size(24.dp).testTag("extension_preset_check_$index"), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        if (index != extensionPresets.lastIndex) HorizontalDivider(Modifier.padding(start = 56.dp, end = 16.dp), thickness = .75.dp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .14f))
                    }
                    }
                    }
                }
            }
        })
}

private val extensionPresetIcons get() = listOf(
    Icons.Outlined.Block,
    Icons.Outlined.VisibilityOff,
    Icons.Outlined.Dns,
    Icons.Outlined.Sync,
    Icons.Outlined.Wifi,
    Icons.Outlined.Devices,
    Icons.Outlined.CloudDownload,
)
