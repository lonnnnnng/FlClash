package com.lonnnnnng.flclash.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lonnnnnng.flclash.core.CoreConnection
import com.lonnnnnng.flclash.core.CoreDnsQuery
import com.lonnnnnng.flclash.core.CoreEvent
import com.lonnnnnng.flclash.core.CoreEventFlowStats
import com.lonnnnnng.flclash.core.CoreOutboundMode
import com.lonnnnnng.flclash.core.CoreProbeResult
import com.lonnnnnng.flclash.core.CoreTraffic
import com.lonnnnnng.flclash.service.CoreRuntimeManager
import com.lonnnnnng.flclash.service.CoreRuntimeStatus
import com.lonnnnnng.flclash.service.CoreRuntimeStats
import com.lonnnnnng.flclash.service.RuntimeDiagnosticEvent
import com.lonnnnnng.flclash.service.RuntimeDiagnosticKind
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@HiltViewModel
class MainViewModel @Inject constructor(
    private val runtimeManager: CoreRuntimeManager,
) : ViewModel() {
    val runtimeState = runtimeManager.state
    val outboundMode = runtimeManager.outboundMode
    val vpnSettings = runtimeManager.vpnSettings
    val networkSettings = runtimeManager.networkSettings
    private val mutableNetworkSaving = MutableStateFlow(false)
    val networkSaving = mutableNetworkSaving.asStateFlow()

    fun saveNetworkSettings(value: com.lonnnnnng.flclash.service.NetworkSettings, onComplete: (Boolean) -> Unit) {
        if (mutableNetworkSaving.value) return
        val expected = networkSettings.value
        mutableNetworkSaving.value = true
        viewModelScope.launch {
            try {
                val result = runtimeManager.updateNetworkSettings(expected, value)
                if (result.isFailure) reportError("网络设置未能应用，请检查当前状态后重试")
                onComplete(result.isSuccess)
            } finally { mutableNetworkSaving.value = false }
        }
    }
    val globalDns = runtimeManager.globalDns
    private val mutableDnsSaving = MutableStateFlow(false)
    val dnsSaving = mutableDnsSaving.asStateFlow()

    fun saveGlobalDns(value: com.lonnnnnng.flclash.service.ProfileDnsOverrides, onComplete: (Boolean) -> Unit) {
        if (mutableDnsSaving.value) return
        val expected = globalDns.value
        mutableDnsSaving.value = true
        viewModelScope.launch {
            try {
                val result = runtimeManager.updateGlobalDns(expected, value)
                if (result.isFailure) reportError("DNS 设置未能应用，请检查当前状态后重试")
                onComplete(result.isSuccess)
            } finally { mutableDnsSaving.value = false }
        }
    }

    val generalSettings = runtimeManager.generalSettings
    val onDemandSuspended = runtimeManager.onDemandSuspended
    private val mutableGeneralSaving = MutableStateFlow(false)
    val generalSaving = mutableGeneralSaving.asStateFlow()
    private var autoRunHandled = false

    fun consumeAutoRunRequest(): Boolean {
        if (autoRunHandled) return false
        autoRunHandled = true
        return generalSettings.value.autoRun && runtimeState.value == CoreRuntimeStatus.STOPPED
    }

    fun saveGeneralSettings(value: com.lonnnnnng.flclash.service.GeneralSettings, onComplete: (Boolean) -> Unit) {
        if (mutableGeneralSaving.value) return
        val expected = generalSettings.value
        mutableGeneralSaving.value = true
        viewModelScope.launch {
            try {
                val result = runtimeManager.updateGeneralSettings(expected, value)
                if (result.isFailure) reportError("常规设置未能应用，请检查当前状态后重试")
                onComplete(result.isSuccess)
            } finally { mutableGeneralSaving.value = false }
        }
    }

    val generalLanSharing = runtimeManager.lanSharing
    private val mutableLanSaving = MutableStateFlow(false)
    val lanSaving = mutableLanSaving.asStateFlow()
    fun refreshGeneralLan() { viewModelScope.launch {
        try { runtimeManager.refreshLanSharing() }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { reportError("局域网设置读取失败，请重新打开常规页重试") }
    } }
    fun saveGeneralLan(value: Boolean) {
        if (mutableLanSaving.value) return
        mutableLanSaving.value = true
        viewModelScope.launch {
            try { runtimeManager.updateLanSharing(value) }
            catch (_: Exception) { reportError("局域网设置未能应用，请重试") }
            finally { mutableLanSaving.value = false }
        }
    }
    suspend fun stopForExit(onStopped: () -> Unit) {
        runtimeManager.stop().onSuccess { onStopped() }.onFailure { reportError("停止服务失败，请重试后退出") }
    }

    private val mutableVpnSaving = MutableStateFlow(false)
    val vpnSaving = mutableVpnSaving.asStateFlow()

    fun setVpnEnabled(enabled: Boolean) {
        if (mutableVpnSaving.value) return
        mutableVpnSaving.value = true
        viewModelScope.launch {
            try {
                runtimeManager.setVpnEnabled(enabled).onFailure { reportError("无法保存 VPN 设置，请重试") }
            } finally { mutableVpnSaving.value = false }
        }
    }

    fun restartForVpnSettings() {
        viewModelScope.launch {
            runtimeManager.restartForVpnSettings().onFailure { reportError("应用 VPN 设置失败，请重新启动") }
        }
    }

    private val mutableErrors = MutableSharedFlow<String>(extraBufferCapacity = 1)

    val errors = mutableErrors.asSharedFlow()

    private val mutableStats = MutableStateFlow(RuntimeStatsUiState())
    val stats = mutableStats.asStateFlow()
    private val mutableUptimeMillis = MutableStateFlow<Long?>(null)
    val uptimeMillis = mutableUptimeMillis.asStateFlow()

    private val mutableConnections = MutableStateFlow(ConnectionsUiState())
    val connections = mutableConnections.asStateFlow()

    private val mutableRequests = MutableStateFlow(RequestsUiState())
    val requests = mutableRequests.asStateFlow()

    private val mutableDns = MutableStateFlow(DnsUiState())
    val dns = mutableDns.asStateFlow()

    private val mutableLogs = MutableStateFlow(LogsUiState())
    val logs = mutableLogs.asStateFlow()

    private val mutableProbe = MutableStateFlow(ProbeUiState())
    val probeState = mutableProbe.asStateFlow()

    private val mutableDiagnostic = MutableStateFlow(DiagnosticSessionUiState())
    val diagnosticState = mutableDiagnostic.asStateFlow()
    private val mutableDiagnosticHistory = MutableStateFlow<List<RuntimeDiagnosticEvent>>(emptyList())
    val diagnosticHistory = mutableDiagnosticHistory.asStateFlow()
    private val observationVisible = MutableStateFlow(false)
    private val connectionsVisible = MutableStateFlow(false)
    private var connectionsLoaded = false
    private var diagnosticSequence = 0L

    init {
        viewModelScope.launch {
            runtimeManager.events.collect { event ->
                mutableRequests.update { current -> current.apply(event) }
                mutableDns.update { current -> current.apply(event) }
                mutableLogs.update { current -> current.apply(event) }
                mutableDiagnostic.update { current -> current.withEvent(event) }
            }
        }
        viewModelScope.launch {
            runtimeManager.diagnosticEvents.collect { events ->
                // 作者 long：持久化历史独立于一次 probe 会话，进程重建后即使核心暂未运行也要能在首页显示。
                mutableDiagnosticHistory.value = events.takeLast(MAX_RUNTIME_DIAGNOSTIC_HISTORY)
                mutableDiagnostic.update { current -> current.withRuntimeEvents(events) }
            }
        }
        viewModelScope.launch {
            runtimeManager.eventFlowStats.collect { stats ->
                mutableDiagnostic.update { current -> current.withEventFlowStats(stats) }
            }
        }
        viewModelScope.launch {
            var sampledSession: Long? = null
            combine(runtimeState, runtimeManager.runningSinceElapsedMillis, observationVisible) { state, since, visible ->
                Triple(state, since, visible)
            }.collectLatest { (state, since, visible) ->
                // 作者 long：会话起点也参与订阅，快速停止再启动即使合并了状态事件，也不会沿用旧流量历史。
                if (sampledSession != since) {
                    mutableStats.value = RuntimeStatsUiState()
                    sampledSession = since
                }
                mutableUptimeMillis.value = runtimeManager.uptimeMillis()
                if (!shouldPollRuntimeObservation(state, visible) || since == null) {
                    if (!state.isRunning) {
                        mutableStats.value = RuntimeStatsUiState()
                        mutableConnections.value = ConnectionsUiState()
                        mutableRequests.value = RequestsUiState()
                        mutableDns.value = DnsUiState()
                        mutableLogs.update { it.clear() }
                        mutableProbe.value = ProbeUiState()
                        mutableDiagnostic.value = DiagnosticSessionUiState()
                    }
                    return@collectLatest
                }
                coroutineScope {
                    // 作者 long：计时不等待核心统计或连接列表，慢速 JNI 读取不能让运行时间停止刷新。
                    launch {
                        while (isActive) {
                            mutableUptimeMillis.value = runtimeManager.uptimeMillis()
                            delay(STATS_REFRESH_MILLIS)
                        }
                    }
                    while (isActive) {
                        refreshStats()
                        delay(STATS_REFRESH_MILLIS)
                    }
                }
            }
        }
        viewModelScope.launch {
            var sampledSession: Long? = null
            // 作者 long：首页只需连接计数；完整列表随活动连接Tab订阅，避免配置编辑/菜单动画每秒承担JNI解码和列表分配。
            combine(runtimeState, runtimeManager.runningSinceElapsedMillis, observationVisible, connectionsVisible) { state, since, appVisible, listVisible ->
                Triple(state, since, appVisible && listVisible)
            }.collectLatest { (state, since, visible) ->
                if (sampledSession != since) {
                    sampledSession = since
                    connectionsLoaded = false
                    mutableConnections.value = ConnectionsUiState()
                }
                if (!shouldPollRuntimeObservation(state, visible) || since == null) return@collectLatest
                while (isActive) {
                    refreshConnections()
                    delay(STATS_REFRESH_MILLIS)
                }
            }
        }
    }

    /**
     * 作者 long：核心可以在后台继续运行，但首页离开可见状态后不应继续每秒读取观测数据，
     * 否则系统重建或用户切换页面时会留下无意义的 JNI/锁等待；回到前台再立即恢复一次轮询。
     */
    fun setObservationVisible(visible: Boolean) {
        observationVisible.value = visible
    }

    fun setConnectionsVisible(visible: Boolean) {
        connectionsVisible.value = visible
    }

    fun startRuntime() {
        viewModelScope.launch {
            runtimeManager.startProxy().onFailure { error ->
                mutableErrors.emit(redactSensitiveLogText(error.message ?: "核心启动失败"))
            }
        }
    }

    fun stopRuntime() {
        viewModelScope.launch {
            runtimeManager.stop().onFailure { error ->
                mutableErrors.emit(redactSensitiveLogText(error.message ?: "核心停止失败"))
            }
        }
    }

    fun setOutboundMode(mode: CoreOutboundMode) {
        viewModelScope.launch {
            runtimeManager.setOutboundMode(mode).onFailure { error ->
                mutableErrors.emit(error.message ?: "切换代理模式失败")
            }
        }
    }

    fun reportError(message: String) {
        mutableErrors.tryEmit(message)
    }

    fun clearDns() {
        mutableDns.value = DnsUiState()
    }

    suspend fun lookupRuntimeRule(position: com.lonnnnnng.flclash.core.CoreRulePosition): com.lonnnnnng.flclash.core.CoreRuntimeRulePage =
        runtimeManager.getRuntimeRules(position).getOrThrow()

    suspend fun clearDnsCache(): Result<Unit> = runtimeManager.clearDnsCache()

    fun clearLogs() {
        mutableLogs.update { it.clear() }
    }

    fun probe(url: String) {
        val target = url.trim()
        if (target.isBlank() || mutableProbe.value.isLoading) return
        val sessionId = ++diagnosticSequence
        val startedAt = System.currentTimeMillis()
        mutableDiagnostic.value = DiagnosticSessionUiState(
            status = DiagnosticSessionStatus.RUNNING,
            sessionId = sessionId,
            targetUrl = target,
            startedAtMillis = startedAt,
            runtimeEvents = runtimeManager.diagnosticEvents.value.takeLast(MAX_DIAGNOSTIC_ITEMS),
            eventFlowStats = runtimeManager.eventFlowStats.value,
        )
        viewModelScope.launch {
            mutableProbe.value = ProbeUiState(targetUrl = target, isLoading = true)
            runtimeManager.probe(target)
                .onSuccess { result ->
                    mutableProbe.value = when {
                        result == null -> ProbeUiState(
                            targetUrl = target,
                            error = "核心未返回诊断结果",
                        )

                        result.error.isNotBlank() -> ProbeUiState(
                            targetUrl = target,
                            result = result,
                            error = result.message.ifBlank { result.error },
                        )

                        else -> ProbeUiState(targetUrl = target, result = result)
                    }
                    // 作者 long：核心刚返回 probe 结果时，关联的 request/DNS/log 事件可能仍在事件流中排队，
                    // 留出短暂收敛窗口后再给出会话断言，避免把尚未到达的证据误判为空。
                    delay(DIAGNOSTIC_SETTLE_MILLIS)
                    finishDiagnosticSession(sessionId, result, null)
                }
                .onFailure { error ->
                    mutableProbe.value = ProbeUiState(
                        targetUrl = target,
                        error = error.message ?: "真实请求诊断失败",
                    )
                    finishDiagnosticSession(sessionId, null, error.message ?: "真实请求诊断失败")
                }
        }
    }

    fun toggleRuntime() {
        viewModelScope.launch {
            val result = if (runtimeManager.state.value.isRunning) {
                runtimeManager.stop()
            } else {
                runtimeManager.startProxy()
            }
            result.onFailure { error ->
                mutableErrors.emit(error.message ?: "核心操作失败")
            }
        }
    }

    private suspend fun refreshStats() {
        // 作者 long：已有采样时保留数值和错误直到下一次成功，不让每秒后台读取变成可见加载/错误闪烁。
        mutableStats.value = mutableStats.value.copy(isLoading = mutableStats.value.trafficHistory.isEmpty())
        val result = runtimeManager.getStats()
        currentCoroutineContext().ensureActive()
        result
            .onSuccess { value ->
                mutableStats.update { it.withSample(value) }
            }
            .onFailure { error ->
                // 作者 long：统计轮询失败不能把运行状态改成停止；只在卡片上保留可解释错误，下一轮继续恢复。
                mutableStats.value = mutableStats.value.copy(
                    isLoading = false,
                    error = error.message ?: "读取运行统计失败",
                )
            }
    }

    private suspend fun refreshConnections() {
        // 作者 long：后续轮询保留完整旧列表和错误，避免每秒制造一次加载闪烁；离开页面后拒绝迟到结果。
        mutableConnections.value = mutableConnections.value.copy(isLoading = !connectionsLoaded)
        val result = runtimeManager.getConnections()
        currentCoroutineContext().ensureActive()
        result.onSuccess { value ->
                connectionsLoaded = true
                mutableConnections.value = ConnectionsUiState(connections = value)
            }
            .onFailure { error ->
                // 作者 long：连接列表读取失败只影响观测卡片，不得把核心运行状态误判为停止。
                mutableConnections.value = mutableConnections.value.copy(
                    isLoading = false,
                    error = error.message ?: "读取活动连接失败",
                )
            }
    }

    private fun finishDiagnosticSession(
        sessionId: Long,
        result: CoreProbeResult?,
        error: String?,
    ) {
        if (mutableDiagnostic.value.sessionId != sessionId) return
        val failure = if (result == null && error == null) {
            "核心未返回诊断结果"
        } else {
            error ?: result?.let(::diagnosticFailureReason)
        }
        mutableDiagnostic.update { current ->
            current.copy(
                status = if (result != null && failure == null) {
                    DiagnosticSessionStatus.PASS
                } else {
                    DiagnosticSessionStatus.FAIL
                },
                result = result,
                error = failure,
                assertion = failure ?: "HTTP 状态、代理链和核心归因均有效",
                finishedAtMillis = System.currentTimeMillis(),
            )
        }
    }

    companion object {
        private const val STATS_REFRESH_MILLIS = 1_000L
        private const val DIAGNOSTIC_SETTLE_MILLIS = 750L
    }
}

internal fun shouldPollRuntimeObservation(
    state: CoreRuntimeStatus,
    observationVisible: Boolean,
): Boolean = state == CoreRuntimeStatus.RUNNING && observationVisible

data class RuntimeStatsUiState(
    val traffic: CoreTraffic = CoreTraffic(0L, 0L),
    val totalTraffic: CoreTraffic = CoreTraffic(0L, 0L),
    val connectionCount: Int = 0,
    val isLoading: Boolean = false,
    val error: String? = null,
    val trafficHistory: List<CoreTraffic> = emptyList(),
) {
    // 作者 long：只追加核心读取成功的原始速度，后台和失败轮询不补零；这代表最近 30 次采样而非严格 30 秒。
    internal fun withSample(value: CoreRuntimeStats) = copy(
        traffic = value.traffic,
        totalTraffic = value.totalTraffic,
        connectionCount = value.connectionCount,
        trafficHistory = (trafficHistory + value.traffic).takeLast(DASHBOARD_TRAFFIC_CAPACITY),
        isLoading = false,
        error = null,
    )
}

data class ConnectionsUiState(
    val connections: List<CoreConnection> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
)

// 作者 long：同ID迟到的初始事件不能撤回已关闭状态或累计流量；未知ID的流量不凭空补造缺元数据请求。
private fun CoreConnection.mergeRequest(incoming: CoreConnection) = incoming.copy(
    upload = maxOf(upload, incoming.upload), download = maxOf(download, incoming.download), closed = closed || incoming.closed,
)

data class RequestsUiState(
    val requests: List<CoreConnection> = emptyList(),
) {
    /**
     * 作者 long：请求事件按连接 ID 增量更新，保留最近 2000 条历史，
     * 这样流量事件不会重复插入记录，也不会让长时间运行的手机应用无限增长内存。
     */
    internal fun apply(event: CoreEvent): RequestsUiState = when (event) {
        is CoreEvent.Request -> {
            val replaced = requests.indexOfFirst { it.id == event.connection.id }
            val next = if (replaced >= 0) {
                requests.toMutableList().apply { set(replaced, requests[replaced].mergeRequest(event.connection)) }
            } else {
                (requests + event.connection).takeLast(MAX_REQUEST_HISTORY)
            }
            copy(requests = next)
        }

        is CoreEvent.RequestTraffic -> copy(
            requests = requests.map { request ->
                event.updates.firstOrNull { it.id == request.id }?.let { update ->
                    request.copy(upload = maxOf(request.upload, update.upload), download = maxOf(request.download, update.download),
                        closed = request.closed || update.closed)
                } ?: request
            },
        )

        else -> this
    }
}

/**
 * 作者 long：详情对话框只允许搜索用户可识别的网络字段，避免把 Kotlin 对象的内部格式暴露给 UI，
 * 自由输入忽略大小写，点击标签则按完整名称精确筛选，避免混淆不同节点。
 */
internal fun filterRequests(
    requests: List<CoreConnection>,
    query: String,
    keywords: List<String> = emptyList(),
): List<CoreConnection> {
    val terms = observationSearchTerms(query)
    if (terms.isEmpty() && keywords.isEmpty()) return requests
    return requests.filter { request ->
        val metadata = request.metadata
        val fields = listOf(
            request.metadata.network,
            request.metadata.host,
            metadata.destinationIp,
            metadata.destinationPort,
            metadata.sourceIp,
            metadata.sourcePort,
            metadata.process,
            metadata.processPath,
            metadata.remoteDestination,
            metadata.destinationIpAsn,
            metadata.destinationGeoIp.joinToString(" "),
            metadata.specialProxy,
            metadata.specialRules,
            request.rule,
            request.rulePayload,
        ) + request.chains
        val keywordsMatch = keywords.all { keyword ->
            // 作者 long：标签来自用户点击的完整进程或节点名称，精确匹配防止大小写不同的节点被合并筛选。
            keyword == metadata.process || keyword in request.chains
        }
        keywordsMatch && terms.all { term -> fields.any { it.contains(term, ignoreCase = true) } }
    }
}

data class DnsUiState(
    val queries: List<CoreDnsQuery> = emptyList(),
) {
    /**
     * 作者 long：DNS 查询是高频事件，只保留最近 1000 条，避免长时间运行时把每次解析都永久留在内存中。
     */
    internal fun apply(event: CoreEvent): DnsUiState = when (event) {
        is CoreEvent.Dns -> copy(queries = (queries + event.query).takeLast(MAX_DNS_HISTORY))
        else -> this
    }
}

internal fun filterDnsQueries(
    queries: List<CoreDnsQuery>,
    query: String,
    keywords: List<String> = emptyList(),
): List<CoreDnsQuery> {
    val terms = observationSearchTerms(query)
    if (terms.isEmpty() && keywords.isEmpty()) return queries
    return queries.filter { dns ->
        val failureCode = dns.rcode.isNotBlank() && !dns.rcode.equals("NOERROR", ignoreCase = true)
        val tags = buildList {
            add(dns.type)
            if (dns.initiator.isNotBlank()) add(dns.initiator)
            if (dns.cached) { add("缓存"); add("Cached") }
            if (failureCode) add(dns.rcode)
        }
        val fields = listOf(
            dns.domain,
            *tags.toTypedArray(),
            dns.rcode,
            dns.upstream,
            dns.error,
            *dns.answers.toTypedArray(),
        )
        keywords.all { keyword -> keyword in tags } &&
            terms.all { term -> fields.any { it.contains(term, ignoreCase = true) } }
    }
}

private fun observationSearchTerms(query: String): List<String> =
    query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)

data class LogsUiState(
    val entries: List<CoreEvent.Log> = emptyList(),
    val entryIds: List<Long> = entries.indices.map(Int::toLong),
    private val nextEntryId: Long = (entryIds.maxOrNull() ?: -1L) + 1L,
) {
    init {
        require(entryIds.size == entries.size)
    }

    /**
     * 作者 long：日志需要保留故障上下文但不能无限增长；清空由用户显式触发，便于围绕一次问题重新收集证据。
     */
    internal fun apply(event: CoreEvent): LogsUiState = when (event) {
        is CoreEvent.Log -> {
            // 作者 long：核心时间戳只有毫秒精度，列表身份使用本进程接纳序号，重复事件也必须各自可见。
            val updatedEntries = entries + event
            val updatedIds = entryIds + nextEntryId
            val overflow = (updatedEntries.size - MAX_LOG_HISTORY).coerceAtLeast(0)
            copy(
                entries = updatedEntries.drop(overflow),
                entryIds = updatedIds.drop(overflow),
                nextEntryId = nextEntryId + 1L,
            )
        }
        else -> this
    }

    // 作者 long：日志清除只移除可见记录，不复用仍可能被LazyColumn记住的旧key。
    internal fun clear(): LogsUiState = copy(entries = emptyList(), entryIds = emptyList())
}

internal fun filterLogs(
    entries: List<CoreEvent.Log>,
    query: String,
    level: String?,
): List<CoreEvent.Log> {
    return entries.filter { entry -> matchesLog(entry, query, level) }
}

internal fun matchesLog(entry: CoreEvent.Log, query: String, level: String?): Boolean {
    val needle = query.trim()
    val levelMatches = level.isNullOrBlank() || entry.level.equals(level, ignoreCase = true)
    val textMatches = needle.isEmpty() || listOf(entry.level, entry.payload).containsIgnoreCase(needle)
    return levelMatches && textMatches
}

/**
 * 作者 long：导出日志用于诊断时必须保留时间、级别和正文上下文，同时先遮蔽 URL 参数与常见凭据字段，
 * 避免用户把订阅 Token 或临时认证信息带出应用数据目录。
 */
internal fun formatLogsForExport(entries: List<CoreEvent.Log>): String = buildString {
    appendLine("KClash core logs")
    appendLine("timestamp_millis\tlevel\tmessage")
    entries.forEach { entry ->
        val safePayload = redactSensitiveLogText(entry.payload).replace('\n', ' ')
        append(entry.timestampMillis)
            .append('\t')
            .append(entry.level.ifBlank { "info" })
            .append('\t')
            .appendLine(safePayload)
    }
}

private fun redactSensitiveLogText(value: String): String = value
    .replace(SENSITIVE_QUERY_PARAMETER, "$1[REDACTED_SECRET]")
    .replace(SENSITIVE_JSON_VALUE, "$1[REDACTED_SECRET]$2")

private val SENSITIVE_QUERY_PARAMETER = Regex(
    "(?i)(^|[?&\\s])((?:token|access_token|api_key|key|secret|password|url)=)[^\\s&]+",
)
private val SENSITIVE_JSON_VALUE = Regex(
    "(?i)(\\\"(?:token|access_token|api_key|key|secret|password|url)\\\"\\s*:\\s*\\\")[^\\\"]*(\\\")",
)

data class ProbeUiState(
    val targetUrl: String? = null,
    val isLoading: Boolean = false,
    val result: CoreProbeResult? = null,
    val error: String? = null,
)

enum class DiagnosticSessionStatus {
    IDLE,
    RUNNING,
    PASS,
    FAIL,
}

/**
 * 作者 long：归因码必须跨 UI 和导出保持稳定，HTTP 非 2xx 只表示目标服务返回了业务状态，
 * 不能因为 403/5xx 就把已经具备 HTTP 状态和代理链的传输证据误报成链路失败。
 */
enum class DiagnosticFindingCode {
    IDLE,
    RUNNING,
    HTTP_RESPONSE,
    CORE_ERROR,
    NO_RESULT,
    NO_HTTP_STATUS,
    NO_ROUTE,
    EVENT_EVIDENCE_LOSS,
}

data class DiagnosticSessionUiState(
    val status: DiagnosticSessionStatus = DiagnosticSessionStatus.IDLE,
    val sessionId: Long = 0L,
    val targetUrl: String? = null,
    val startedAtMillis: Long? = null,
    val finishedAtMillis: Long? = null,
    val result: CoreProbeResult? = null,
    val error: String? = null,
    val assertion: String? = null,
    val requests: List<CoreConnection> = emptyList(),
    val dns: List<CoreDnsQuery> = emptyList(),
    val logs: List<CoreEvent.Log> = emptyList(),
    val runtimeEvents: List<RuntimeDiagnosticEvent> = emptyList(),
    val eventFlowStats: CoreEventFlowStats = CoreEventFlowStats(),
) {
    /**
     * 作者 long：新事件只在采样窗口追加；结束后允许已有ID补收关闭终态，避免一秒核心轮询晚于短请求结束而永久丢失关闭。
     */
    internal fun withEvent(event: CoreEvent): DiagnosticSessionUiState = when {
        event is CoreEvent.RequestTraffic && status != DiagnosticSessionStatus.IDLE -> copy(
            requests = requests.map { request ->
                event.updates.firstOrNull { it.id == request.id && (status == DiagnosticSessionStatus.RUNNING || it.closed) }?.let { update ->
                    request.copy(upload = maxOf(request.upload, update.upload), download = maxOf(request.download, update.download),
                        closed = request.closed || update.closed)
                } ?: request
            },
        )
        status != DiagnosticSessionStatus.RUNNING -> this
        event is CoreEvent.Request -> {
            val index = requests.indexOfFirst { it.id == event.connection.id }
            val next = if (index >= 0) {
                requests.toMutableList().apply { set(index, requests[index].mergeRequest(event.connection)) }
            } else {
                (requests + event.connection).takeLast(MAX_DIAGNOSTIC_ITEMS)
            }
            copy(requests = next)
        }

        event is CoreEvent.Dns -> copy(dns = (dns + event.query).takeLast(MAX_DIAGNOSTIC_ITEMS))
        event is CoreEvent.Log -> copy(logs = (logs + event).takeLast(MAX_DIAGNOSTIC_ITEMS))
        else -> this
    }

    internal fun withRuntimeEvents(events: List<RuntimeDiagnosticEvent>): DiagnosticSessionUiState =
        if (status == DiagnosticSessionStatus.RUNNING) {
            copy(runtimeEvents = events.takeLast(MAX_DIAGNOSTIC_ITEMS))
        } else {
            this
        }

    internal fun withEventFlowStats(stats: CoreEventFlowStats): DiagnosticSessionUiState =
        if (status == DiagnosticSessionStatus.RUNNING) copy(eventFlowStats = stats) else this
}

internal fun diagnosticFailureReason(result: CoreProbeResult): String? = when {
    result.error.isNotBlank() -> result.message.ifBlank { result.error }
    result.statusCode <= 0 -> "未收到 HTTP 状态"
    result.chains.isEmpty() -> "核心未返回代理链"
    else -> null
}

internal data class DiagnosticFinding(
    val code: DiagnosticFindingCode,
    val title: String,
    val suggestion: String,
    val rawDetail: String?,
)

internal fun diagnosticFindingCode(
    result: CoreProbeResult?,
    error: String?,
    eventFlowStats: CoreEventFlowStats,
): DiagnosticFindingCode = when {
    result?.error?.isNotBlank() == true -> DiagnosticFindingCode.CORE_ERROR
    result != null && result.statusCode <= 0 -> DiagnosticFindingCode.NO_HTTP_STATUS
    result != null && result.chains.isEmpty() -> DiagnosticFindingCode.NO_ROUTE
    result != null && !error.isNullOrBlank() -> DiagnosticFindingCode.CORE_ERROR
    result == null && !error.isNullOrBlank() -> DiagnosticFindingCode.CORE_ERROR
    result == null -> DiagnosticFindingCode.NO_RESULT
    diagnosticEventFlowHasLoss(eventFlowStats) -> DiagnosticFindingCode.EVENT_EVIDENCE_LOSS
    else -> DiagnosticFindingCode.HTTP_RESPONSE
}

internal fun diagnosticFinding(session: DiagnosticSessionUiState): DiagnosticFinding {
    val code = when (session.status) {
        DiagnosticSessionStatus.IDLE -> DiagnosticFindingCode.IDLE
        DiagnosticSessionStatus.RUNNING -> DiagnosticFindingCode.RUNNING
        DiagnosticSessionStatus.PASS,
        DiagnosticSessionStatus.FAIL,
        -> diagnosticFindingCode(session.result, session.error, session.eventFlowStats)
    }
    val result = session.result
    val rawDetail = session.error?.takeIf { it.isNotBlank() }
        ?: result?.message?.takeIf { it.isNotBlank() }
        ?: result?.error?.takeIf { it.isNotBlank() }
    val title = when (code) {
        DiagnosticFindingCode.IDLE -> "尚未开始诊断"
        DiagnosticFindingCode.RUNNING -> "正在采集诊断证据"
        DiagnosticFindingCode.HTTP_RESPONSE -> "HTTP 响应已收到"
        DiagnosticFindingCode.CORE_ERROR -> "核心诊断调用失败"
        DiagnosticFindingCode.NO_RESULT -> "未返回诊断结果"
        DiagnosticFindingCode.NO_HTTP_STATUS -> "未收到 HTTP 状态"
        DiagnosticFindingCode.NO_ROUTE -> "未返回代理链"
        DiagnosticFindingCode.EVENT_EVIDENCE_LOSS -> "诊断事件证据不完整"
    }
    val suggestion = when (code) {
        DiagnosticFindingCode.IDLE -> "启动核心并选择远程订阅后，可以测试当前路由。"
        DiagnosticFindingCode.RUNNING -> "等待请求、DNS 和核心日志事件收敛。"
        DiagnosticFindingCode.HTTP_RESPONSE -> {
            val statusCode = result?.statusCode ?: 0
            if (statusCode in 200..299) {
                "已收到目标响应，当前代理链可以归因。"
            } else {
                "已收到 HTTP $statusCode；这是目标服务返回的业务状态，不代表传输链路失败。可核对订阅权限或目标地址。"
            }
        }
        DiagnosticFindingCode.CORE_ERROR -> "查看核心日志，确认配置、网络和核心状态后重试。"
        DiagnosticFindingCode.NO_RESULT -> "确认核心仍在运行后重新测试当前路由。"
        DiagnosticFindingCode.NO_HTTP_STATUS -> "检查目标地址、网络和 DNS；确认核心日志没有连接错误后重试。"
        DiagnosticFindingCode.NO_ROUTE -> "检查当前配置和代理组是否已生效，再重新测试当前路由。"
        DiagnosticFindingCode.EVENT_EVIDENCE_LOSS -> "事件流存在丢弃或截断；导出证据并降低并发后重试。"
    }
    return DiagnosticFinding(code, title, suggestion, rawDetail)
}

internal fun redactDiagnosticDetail(value: String): String = redactSensitiveLogText(value)

/**
 * 作者 long：诊断卡片和导出文件使用同一组事件流边界计数，让用户能区分“没有请求事件”和“事件被丢弃”。
 */
internal fun formatDiagnosticEventFlowStats(stats: CoreEventFlowStats): String =
    "事件流：解析 ${stats.parsedEvents} · 投递 ${stats.emittedEvents} · 丢弃 ${stats.droppedEvents} · 截断 ${stats.truncatedEvents}"

internal fun diagnosticEventFlowHasLoss(stats: CoreEventFlowStats): Boolean =
    stats.droppedEvents > 0L || stats.truncatedEvents > 0L

/**
 * 作者 long：诊断证据包与普通日志导出使用相同脱敏边界，既保留请求归因信息，也不把订阅凭据带出应用。
 */
internal fun formatDiagnosticForExport(session: DiagnosticSessionUiState): String = buildString {
    val finding = diagnosticFinding(session)
    appendLine("KClash diagnostic session")
    appendLine("session_id\t${session.sessionId}")
    appendLine("status\t${session.status}")
    appendLine("started_at_millis\t${session.startedAtMillis ?: ""}")
    appendLine("finished_at_millis\t${session.finishedAtMillis ?: ""}")
    appendLine("finding_code\t${finding.code}")
    appendLine("finding_title\t${redactSensitiveLogText(finding.title)}")
    appendLine("finding_suggestion\t${redactSensitiveLogText(finding.suggestion)}")
    appendLine("target\t${redactSensitiveLogText(session.targetUrl.orEmpty())}")
    session.result?.let { result ->
        appendLine("probe\tHTTP ${result.statusCode}\t${result.delay} ms")
        appendLine("route\t${redactSensitiveLogText(result.chains.joinToString(" → "))}")
        appendLine("rule\t${redactSensitiveLogText(result.rule)}\t${redactSensitiveLogText(result.rulePayload)}")
        appendLine("probe_error\t${redactSensitiveLogText(result.error)}")
    }
    appendLine("assertion\t${redactSensitiveLogText(session.assertion.orEmpty())}")
    appendLine("finding_detail\t${redactSensitiveLogText(finding.rawDetail.orEmpty())}")
    appendLine("[runtime]")
    session.runtimeEvents.forEach { event ->
        appendLine("${event.timestampMillis}\t${event.kind}\t${redactSensitiveLogText(event.detail)}")
    }
    appendLine("[event_flow]")
    appendLine("parsed_batches\t${session.eventFlowStats.parsedBatches}")
    appendLine("parsed_events\t${session.eventFlowStats.parsedEvents}")
    appendLine("emitted_events\t${session.eventFlowStats.emittedEvents}")
    appendLine("dropped_events\t${session.eventFlowStats.droppedEvents}")
    appendLine("truncated_events\t${session.eventFlowStats.truncatedEvents}")
    appendLine("last_event_at\t${session.eventFlowStats.lastEventAtMillis}")
    appendLine("[requests]")
    session.requests.forEach { request ->
        appendLine(
            listOf(
                request.metadata.host,
                request.metadata.destinationIp,
                request.metadata.destinationPort,
                request.chains.joinToString(" → "),
                request.rule,
                request.upload.toString(),
                request.download.toString(),
                if (request.closed) "closed" else "unconfirmed",
            ).joinToString("\t") { redactSensitiveLogText(it) },
        )
    }
    appendLine("[dns]")
    session.dns.forEach { query ->
        appendLine(
            listOf(query.domain, query.upstream, query.rcode, query.error, query.answers.joinToString(","))
                .joinToString("\t") { redactSensitiveLogText(it) },
        )
    }
    appendLine("[logs]")
    session.logs.forEach { entry ->
        appendLine("${entry.timestampMillis}\t${entry.level}\t${redactSensitiveLogText(entry.payload).replace('\n', ' ')}")
    }
}

/**
 * 作者 long：运行诊断历史是跨进程恢复的生命周期证据，导出时保留时间线和原始枚举值，
 * 同时复用日志导出的脱敏边界，避免网络回调详情中的临时凭据离开应用数据目录。
 */
internal fun formatRuntimeDiagnosticHistoryForExport(
    events: List<RuntimeDiagnosticEvent>,
): String = buildString {
    appendLine("KClash runtime diagnostic history")
    appendLine("event_count\t${events.size}")
    appendLine("timestamp_millis\tkind\tdetail")
    events.forEach { event ->
        append(event.timestampMillis)
            .append('\t')
            .append(event.kind)
            .append('\t')
            .appendLine(redactSensitiveLogText(event.detail).replace('\n', ' '))
    }
}

private const val MAX_REQUEST_HISTORY = 2_000
private const val MAX_DNS_HISTORY = 1_000
private const val MAX_LOG_HISTORY = 1_000
private const val MAX_DIAGNOSTIC_ITEMS = 100
private const val MAX_RUNTIME_DIAGNOSTIC_HISTORY = 200

internal fun runtimeDiagnosticLabel(kind: RuntimeDiagnosticKind): String = when (kind) {
    RuntimeDiagnosticKind.CORE_STARTED -> "核心启动"
    RuntimeDiagnosticKind.CORE_RESTARTED -> "核心重启"
    RuntimeDiagnosticKind.CORE_STOPPED -> "核心停止"
    RuntimeDiagnosticKind.CORE_FAILED -> "核心失败"
    RuntimeDiagnosticKind.VPN_REVOKED -> "VPN 被系统撤销"
    RuntimeDiagnosticKind.NETWORK_AVAILABLE -> "底层网络可用"
    RuntimeDiagnosticKind.NETWORK_LOSING -> "底层网络即将丢失"
    RuntimeDiagnosticKind.NETWORK_LOST -> "底层网络丢失"
    RuntimeDiagnosticKind.NETWORK_SWITCHED -> "底层网络已切换"
    RuntimeDiagnosticKind.DNS_UPDATED -> "DNS 已更新"
}

private fun List<String>.containsIgnoreCase(needle: String): Boolean =
    any { it.contains(needle, ignoreCase = true) }
