package com.lonnnnnng.flclash.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.lonnnnnng.flclash.core.*

internal fun ServiceStatus.label(): String = when (this) {
    ServiceStatus.AVAILABLE -> tr("可用")
    ServiceStatus.UNAVAILABLE -> tr("不可用")
    ServiceStatus.RESTRICTED -> tr("访问受限")
    ServiceStatus.DISALLOWED_ISP -> tr("运营商不受支持")
    ServiceStatus.BLOCKED -> tr("已阻止")
    ServiceStatus.UNSUPPORTED_REGION -> tr("地区不受支持")
    ServiceStatus.ORIGINALS_ONLY -> tr("仅限原创内容")
    ServiceStatus.COMING_SOON -> tr("即将推出")
    ServiceStatus.TIMEOUT -> tr("超时")
    ServiceStatus.FAILED -> tr("检测失败")
}

internal fun ServiceEntry.statusText(): String = when {
    loading -> tr("检测中…")
    result != null -> if (result.status == ServiceStatus.AVAILABLE && result.delayMillis != null) "${result.delayMillis} ms" else result.status.label()
    failed -> tr("检测失败")
    else -> tr("待检测")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashboardServiceStatusCard(
    state: ServiceStatusUiState,
    onCheck: (List<ServiceTarget>) -> Unit,
    onToggle: (ServiceTarget, Boolean) -> Unit,
    onMove: (ServiceTarget, Int) -> Unit,
    onDetailVisible: (Boolean) -> Unit,
    onRetrySettings: () -> Unit,
    onRefreshExit: (String) -> Unit = {},
    onOpenQuality: (String) -> Unit = {},
    onCloseQuality: () -> Unit = {},
    onRefreshQuality: () -> Unit = {},
    onReorder: (List<ServiceTarget>) -> Unit = {},
    onOpenServiceQuality: (ServiceTarget) -> Unit = {},
) {
    var detail by rememberSaveable { mutableStateOf(false) }
    var manage by rememberSaveable { mutableStateOf(false) }
    var hiddenIp by rememberSaveable { mutableStateOf(false) }
    val detailScroll = rememberScrollState()
    val qualityScroll = rememberScrollState()
    var managementAtTop by remember { mutableStateOf(true) }
    val quality = state.qualityTarget?.let { state.serviceExits[it] } ?: state.qualityNode?.let { state.exits[it] }
    var lastQuality by remember { mutableStateOf<OutboundIpUiState?>(null) }
    val qualitySnapshot = quality ?: lastQuality
    // 作者 long：关闭质量详情会立即清空选择，离场绘制仍需要最后正文；不能把正在淡出的质量页换成服务列表。
    SideEffect { if (quality != null) lastQuality = quality }
    // 作者 long：弹层打开后仍需前台/路由保护，但展示全部目标不会自动触发一轮全量外部请求。
    DisposableEffect(detail) { onDetailVisible(detail); onDispose { onDetailVisible(false) } }
    DashboardSurface(modifier = Modifier.testTag("dashboard_service_card"), onClick = { detail = true }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Verified, null)
            Text(tr("服务状态"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Icon(Icons.Outlined.ChevronRight, null)
        }
        Spacer(Modifier.height(12.dp))
        val shown = state.settings.enabled.take(2)
        Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            shown.forEach { target ->
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(target.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Box(Modifier.fillMaxWidth().height(20.dp), contentAlignment = Alignment.CenterStart) {
                        ServiceResultText(state.entries[target] ?: ServiceEntry(), "service_card_${target.id}")
                    }
                }
            }
        }
        val entries = shown.mapNotNull { state.entries[it] }
        val abnormal = entries.count { it.failed || it.result?.status?.let { value -> value != ServiceStatus.AVAILABLE } == true }
        val verdict = when {
            abnormal > 0 -> tr("{0} 项异常", abnormal)
            entries.size == shown.size && entries.all { it.result != null && !it.loading } -> tr("全部可用")
            else -> null
        }
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(18.dp), contentAlignment = Alignment.CenterStart) {
            when {
                state.error != null -> Text(tr(state.error), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                verdict != null -> Text(verdict, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
    // 作者 long：把页种类固定到本次内容快照，退场正文不能读取已经切换的 manage 状态。
    val showingManagement = manage
    val sheetPage = if (quality != null) "quality" else if (showingManagement) "manage" else "detail"
    // 作者 long：每个页种类使用独立的 Compose lambda 实例；离场页不能被同一调用位置更新成新页正文。
    val sheetBodies: Map<String, @Composable ColumnScope.(() -> Unit) -> Unit> = listOf("detail", "manage", "quality").associateWith { page ->
        val showingManagement = page == "manage"
        val quality = if (page == "quality") qualitySnapshot else null
        key(page) {
        { _ ->
            state.error?.let { Text(tr(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("service_error")) }
            if (quality != null) {
                Column(Modifier.testTag("service_quality_details"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    IpQualityContent(quality, hiddenIp, { hiddenIp = it })
                }
            } else if (state.settingsLoading) TextButton(onClick = onRetrySettings) { Text(tr("重新读取设置")) }
            else if (showingManagement) {
                ServiceOrderEditor(state.settings, state.saving, onToggle, onMove, onReorder, Modifier.weight(1f),
                    onContentAtTopChanged = { managementAtTop = it })
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { onCheck(state.settings.enabled) }, enabled = state.entries.values.none { it.loading || it.refreshing }, modifier = Modifier.testTag("service_check_all")) { Text(tr("检测全部")) }
                    TextButton(onClick = { manage = true }, modifier = Modifier.testTag("service_manage")) { Text(tr("管理服务")) }
                }
                state.settings.enabled.forEach { target ->
                    val entry = state.entries[target] ?: ServiceEntry()
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(target.label, style = MaterialTheme.typography.titleMedium)
                            ServiceResultText(entry, "service_result_${target.id}")
                            entry.result?.let { result ->
                                val node = result.chains.firstOrNull()
                                val serviceExit = state.serviceExits[target]
                                val exit = serviceExit ?: node?.let { state.exits[it] }
                                val country = exit?.info?.countryCode ?: result.region
                                val value = when {
                                    exit?.info != null -> if (hiddenIp) "*****" else exit.info.ip
                                    exit?.isLoading == true -> tr("正在查询出口…")
                                    else -> node ?: "—"
                                }
                                Text(listOfNotNull(country, value).joinToString(" · "),
                                    modifier = Modifier.testTag("service_exit_${target.id}").then(if (exit?.info != null)
                                        Modifier.clickable { if (serviceExit != null) onOpenServiceQuality(target) else onOpenQuality(checkNotNull(node)) } else Modifier),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (exit?.error != null) TextButton(onClick = { onRefreshExit(checkNotNull(node)) }, modifier = Modifier.testTag("service_exit_retry_${target.id}")) { Text(tr("出口 IP 查询失败，重试")) }
                            }
                        }
                        TextButton(onClick = { onCheck(listOf(target)) }, enabled = !entry.loading && !entry.refreshing, modifier = Modifier.testTag("service_check_${target.id}")) { Text(if (entry.loading || entry.refreshing) tr("检测中…") else tr("检测")) }
                    }
                }
            }
        }
    }
    }
    val sheetActions: @Composable RowScope.() -> Unit = key(sheetPage) {
        {
            if (quality != null) IconButton(onClick = onRefreshQuality, enabled = !quality.qualityLoading,
                modifier = Modifier.testTag("service_quality_refresh")) { Icon(Icons.Outlined.Refresh, null) }
        }
    }
    if (detail) DashboardModalSheet(
        title = if (quality != null) tr("IP 质量") else if (showingManagement) tr("管理服务") else tr("服务状态"),
        sheetTag = "service_detail_sheet", closeTag = "service_detail_close", scrollTag = "service_detail_scroll",
        pageKey = sheetPage,
        pageDepth = if (quality != null || showingManagement) 1 else 0,
        onDismiss = { onCloseQuality(); detail = false; manage = false },
        scrollState = if (quality != null) qualityScroll else detailScroll,
        scrollable = !showingManagement || quality != null, fitsContent = !showingManagement || quality != null,
        isContentAtTop = { if (quality != null) qualityScroll.value == 0 else if (showingManagement) managementAtTop else detailScroll.value == 0 },
        // 作者 long：系统返回与标题返回遵循同一层级，质量详情和管理页先回服务列表，不直接丢弃整个面板。
        onNavigateBack = if (quality != null || showingManagement) ({ if (quality != null) onCloseQuality() else manage = false }) else null,
        backTag = "service_manage_back", actions = sheetActions,
        backPage = if (sheetPage == "detail") null else DashboardSheetPage("detail", 0, tr("服务状态"), detailScroll,
            true, true, null, {}, sheetBodies.getValue("detail")),
        content = sheetBodies.getValue(sheetPage),
    )
}

@Composable
private fun ServiceResultText(entry: ServiceEntry, tag: String) {
    val failed = entry.failed || entry.result?.status in listOf(ServiceStatus.FAILED, ServiceStatus.TIMEOUT, ServiceStatus.UNAVAILABLE)
    if (entry.loading) {
        DashboardSkeletonBar(Modifier.testTag(tag), 44.dp, 14.dp)
    } else {
        Text(entry.statusText(), style = MaterialTheme.typography.bodyMedium,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(tag), maxLines = 1, softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
