package com.lonnnnnng.flclash

import android.net.VpnService
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Base64
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.google.gson.JsonObject
import com.lonnnnnng.flclash.core.CoreConnection
import com.lonnnnnng.flclash.core.CoreEvent
import com.lonnnnnng.flclash.core.CoreRulePosition
import com.lonnnnnng.flclash.data.Profile
import com.lonnnnnng.flclash.service.CoreRuntimeStatus
import com.lonnnnnng.flclash.ui.MainViewModel
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest

/** 作者 long：通过隔离包的本地代理入口制造确定性拨号拒绝，验证Go终态事件确实穿过Bridge进入请求页。 */
@RunWith(AndroidJUnit4::class)
class RequestObservationRuntimeLiveTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun realProxyRuntimePublishesTerminalLoopbackFailureAndRulePosition() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("kclashRequestObservationLive") == "true")
        val context = instrumentation.targetContext.applicationContext
        assertEquals("只允许隔离验收包", "com.lonnnnnng.flclash.motion", context.packageName)

        val inputPath = checkNotNull(args.getString("kclashRequestObservationInputPath"))
        require(inputPath.matches(Regex("/data/local/tmp/kclash-request-observation-[a-f0-9]{32}\\.json")))
        val input = JSONObject(shellText("cat $inputPath"))
        val bytes = Base64.decode(input.getString("configBase64"), Base64.DEFAULT)
        assertEquals("本地授权配置副本的SHA必须匹配", input.getString("configSha256"), sha256(bytes))

        val entry = EntryPointAccessors.fromApplication(context, ConnectionAcceptanceEntryPoint::class.java)
        val profiles = entry.profileRepository()
        profiles.profilesLoaded.first { it }
        assertEquals("只在本轮空隔离库运行", 0, entry.database().profiles().getAll().size)
        val runtime = entry.runtimeManager()
        assertEquals(CoreRuntimeStatus.STOPPED, runtime.state.value)
        val oldProfileId = profiles.currentProfileId.value
        val oldIds = entry.database().profiles().getAll().map { it.id }.toSet()
        val configFile = entry.paths().configFile
        val oldConfig = configFile.takeIf { it.isFile }?.readBytes()
        val oldVpnEnabled = entry.vpnSettingsStore().read()
        val vpnPermissionBefore = VpnService.prepare(context) == null

        lateinit var viewModel: MainViewModel
        compose.activityRule.scenario.onActivity {
            viewModel = ViewModelProvider(it)[MainViewModel::class.java]
        }
        compose.waitForIdle()

        var temporaryProfile: Profile? = null
        var requestSocket: Socket? = null
        var requestEvent: kotlinx.coroutines.Deferred<CoreEvent.Request>? = null
        var failedConnection: CoreConnection? = null
        var position: CoreRulePosition? = null
        var rulePageMatched = false
        var proxyListenerReachable = false
        var destinationPortVerifiedClosed = false
        var connectFailureType = ""
        var error: Throwable? = null
        try {
            val importedProfile = profiles.addFileProfile("请求边界临时验收", bytes)
            temporaryProfile = importedProfile
            profiles.selectProfile(importedProfile.id)
            // 作者 long：本轮只验证本地 SOCKS 与核心事件桥，显式关闭 TUN 以避免申请系统 VPN 接管权限。
            runtime.setVpnEnabled(false).getOrThrow()
            runtime.startProxy().getOrThrow()
            assertEquals(CoreRuntimeStatus.RUNNING, runtime.state.value)
            // 作者 long：端口偏好会覆盖订阅原文端口；读取核心已应用配置，避免向被关闭的原文旧端口发送请求。
            val proxyPort = entry.coreBridge().getLanConfig().mixedPort
            require(proxyPort in 1..65535) { "核心当前没有可用的 mixed-port" }

            var closedPort = 0
            repeat(16) {
                if (closedPort != 0) return@repeat
                val candidate = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
                val directFailure = runCatching {
                    Socket().use { it.connect(InetSocketAddress("127.0.0.1", candidate), 300) }
                }.exceptionOrNull()
                if (candidate != proxyPort && directFailure is java.net.ConnectException) {
                    closedPort = candidate
                    destinationPortVerifiedClosed = true
                }
            }
            assertTrue("必须确认目标是未监听的本机TCP端口", closedPort in 1..65535 && destinationPortVerifiedClosed)
            proxyListenerReachable = runCatching {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", proxyPort), 1_000) }
            }.isSuccess
            assertTrue("实际核心代理监听端口必须可从本机回环访问", proxyListenerReachable)
            val localSocket = Socket(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", proxyPort)))
            requestSocket = localSocket
            localSocket.bind(InetSocketAddress("127.0.0.1", 0))
            val sourcePort = localSocket.localPort.toString()
            requestEvent = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                withTimeout(35_000) {
                    entry.coreBridge().events.filterIsInstance<CoreEvent.Request>().first { item ->
                        item.connection.metadata.sourcePort == sourcePort &&
                            item.connection.metadata.destinationPort == closedPort.toString() && item.connection.failed
                    }
                }
            }
            val connectFailure = runCatching {
                localSocket.connect(InetSocketAddress.createUnresolved("localhost", closedPort), 10_000)
            }.exceptionOrNull()
            connectFailureType = connectFailure?.javaClass?.simpleName.orEmpty()
            if (connectFailure == null) {
                // 作者 long：部分Socket实现把远端拒绝推迟到首个读写；写入无敏感HTTP探测行触发同一请求完成。
                runCatching {
                    localSocket.getOutputStream().apply {
                        write("GET / HTTP/1.1\r\nHost: loopback.invalid\r\nConnection: close\r\n\r\n".toByteArray())
                        flush()
                    }
                }
            }

            val observed = withTimeoutOrNull(25_000) { checkNotNull(requestEvent).await() }
            if (observed == null) {
                val stats = entry.coreBridge().eventFlowStats.value
                val viewModelRows = viewModel.requests.value.requests.count { it.metadata.sourcePort == sourcePort }
                instrumentation.sendStatus(2, Bundle().apply {
                    putString("kclash_request_observation_runtime_debug", JsonObject().apply {
                        addProperty("proxyListenerReachable", proxyListenerReachable)
                        addProperty("destinationPortVerifiedClosed", destinationPortVerifiedClosed)
                        addProperty("connectFailureType", connectFailureType)
                        addProperty("eventParsedBatches", stats.parsedBatches)
                        addProperty("eventParsedEvents", stats.parsedEvents)
                        addProperty("eventEmittedEvents", stats.emittedEvents)
                        addProperty("eventDroppedEvents", stats.droppedEvents)
                        addProperty("matchingViewModelRows", viewModelRows)
                    }.toString())
                })
                error("终态失败请求未进入Android事件流")
            }
            val connection = observed.connection
            failedConnection = connection
            assertEquals("请求主机必须保留为未解析的localhost", "localhost", connection.metadata.host)
            assertTrue("终态失败请求必须标记关闭", connection.closed)
            assertTrue("失败类别必须使用非空白名单值", connection.failureCategory.isNotBlank())
            assertTrue("请求应记录拨号前实际选中的代理目标", connection.attemptedTarget.isNotBlank())
            assertTrue("本地运行规则应由实际匹配循环记录", connection.observation?.rule != null)

            val rulePosition = checkNotNull(connection.observation?.rule)
            position = rulePosition
            val page = runtime.getRuntimeRules(rulePosition).getOrThrow()
            assertFalse("同一运行会话的规则页不能过期", page.stale)
            val row = page.rows.singleOrNull { it.index == rulePosition.index }
            assertNotNull("规则页必须包含观测记录的精确零基索引", row)
            assertEquals("规则页范围必须保持原scope", rulePosition.scope, page.scope)
            if (connection.rulePayload.isNotEmpty()) assertEquals(connection.rulePayload, row?.payload)
            rulePageMatched = true

            compose.waitUntil(10_000) {
                viewModel.requests.value.requests.any { item ->
                    item.metadata.sourcePort == sourcePort && item.failed && item.closed && item.observation?.rule == rulePosition
                }
            }
            val pageRequest = viewModel.requests.value.requests.first {
                it.metadata.sourcePort == sourcePort && it.failed && it.closed
            }
            assertEquals("页面收到的规则位置必须和Bridge事件一致", position, pageRequest.observation?.rule)

        } catch (caught: Throwable) {
            instrumentation.sendStatus(2, Bundle().apply {
                putString("kclash_request_observation_runtime_debug", JsonObject().apply {
                    addProperty("proxyListenerReachable", proxyListenerReachable)
                    addProperty("destinationPortVerifiedClosed", destinationPortVerifiedClosed)
                    addProperty("connectFailureType", connectFailureType)
                    addProperty("runtimeStatusAtFailure", runtime.state.value.name)
                    addProperty("matchingViewModelRows", viewModel.requests.value.requests.size)
                }.toString())
            })
            error = caught
        } finally {
            val cleanupFailures = mutableListOf<String>()
            suspend fun cleanup(name: String, action: suspend () -> Unit) {
                try {
                    action()
                } catch (failure: Throwable) {
                    cleanupFailures += "$name:${failure.javaClass.simpleName}"
                }
            }
            cleanup("关闭本地请求") { requestSocket?.close() }
            cleanup("取消请求事件监听") { requestEvent?.cancel() }
            cleanup("停止核心") {
                runtime.stop().getOrThrow()
                compose.waitUntil(10_000) { runtime.state.value == CoreRuntimeStatus.STOPPED }
            }
            if (runtime.state.value == CoreRuntimeStatus.STOPPED) {
                cleanup("删除临时Profile并恢复选择") {
                    temporaryProfile?.let { profiles.deleteProfile(it.id) }
                    profiles.selectProfile(oldProfileId)
                    compose.waitUntil(10_000) {
                        profiles.profiles.value.map { it.id }.toSet() == oldIds
                    }
                }
                cleanup("恢复核心暂存配置") {
                    if (oldConfig != null) configFile.writeBytes(oldConfig)
                    else if (configFile.exists()) check(configFile.delete()) { "无法清理本轮核心暂存配置" }
                }
                cleanup("恢复VPN偏好") { runtime.setVpnEnabled(oldVpnEnabled).getOrThrow() }
            }
            if (cleanupFailures.isNotEmpty()) {
                val cleanupError = AssertionError("隔离运行态清理未完成：${cleanupFailures.joinToString()}")
                if (error == null) error = cleanupError else error.addSuppressed(cleanupError)
            }
        }
        error?.let { throw it }
        val connection = checkNotNull(failedConnection)
        val matchedPosition = checkNotNull(position)
        assertTrue(rulePageMatched)
        assertEquals("清理后隔离库恢复为空", oldIds, entry.database().profiles().getAll().map { it.id }.toSet())
        assertEquals("清理后VPN偏好恢复", oldVpnEnabled, entry.vpnSettingsStore().read())
        assertEquals("清理后VPN授权状态不变", vpnPermissionBefore, VpnService.prepare(context) == null)
        assertEquals("清理后核心停止", CoreRuntimeStatus.STOPPED, runtime.state.value)
        val result = JsonObject().apply {
            addProperty("package", context.packageName)
            addProperty("runtimeStoppedAfterCleanup", runtime.state.value == CoreRuntimeStatus.STOPPED)
            addProperty("profileCountAfterCleanup", entry.database().profiles().getAll().size)
            addProperty("vpnPreferenceRestored", entry.vpnSettingsStore().read() == oldVpnEnabled)
            addProperty("vpnPermissionUnchanged", (VpnService.prepare(context) == null) == vpnPermissionBefore)
            addProperty("failedRequestReachedBridge", connection.failed)
            addProperty("failedRequestReachedViewModel", true)
            addProperty("failureCategoryPresent", connection.failureCategory.isNotBlank())
            addProperty("attemptedTargetPresent", connection.attemptedTarget.isNotBlank())
            addProperty("ruleGeneration", matchedPosition.generation)
            addProperty("ruleIndexZeroBased", matchedPosition.index)
            addProperty("ruleScopeHash", sha256(matchedPosition.scope.toByteArray()))
            addProperty("runtimeRulePageMatched", rulePageMatched)
            addProperty("requestDnsObservationCount", connection.observation?.dns?.size ?: 0)
        }
        instrumentation.sendStatus(2, Bundle().apply {
            putString("kclash_request_observation_runtime", result.toString())
        })
    }

    private fun shellText(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}
