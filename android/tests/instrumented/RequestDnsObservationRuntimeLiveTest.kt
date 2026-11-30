package com.lonnnnnng.flclash

import android.content.Context
import android.net.VpnService
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.lonnnnnng.flclash.core.CoreConnection
import com.lonnnnnng.flclash.core.CoreEvent
import com.lonnnnnng.flclash.core.CoreOutboundMode
import com.lonnnnnng.flclash.core.CoreRulePosition
import com.lonnnnnng.flclash.data.Profile
import com.lonnnnnng.flclash.service.CoreRuntimeStatus
import com.lonnnnnng.flclash.service.GlobalDnsSettings
import com.lonnnnnng.flclash.service.ProfileDnsOverrides
import com.lonnnnnng.flclash.service.YamlConfigCodec
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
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
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** 作者 long：让唯一观测DNS出口落在测试进程自己的UDP responder，其他域名只收NXDOMAIN，避免真机触碰公网DNS。 */
@RunWith(AndroidJUnit4::class)
class RequestDnsObservationRuntimeLiveTest {
    @Test
    fun refusedLocalRequestCarriesItsDnsAnswerAndRestoresAllIsolatedState() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("kclashRequestObservationDnsLive") == "true")
        val context = instrumentation.targetContext.applicationContext
        assertEquals("只允许隔离验收包", "com.lonnnnnng.flclash.motion", context.packageName)

        val inputPath = checkNotNull(args.getString("kclashRequestObservationInputPath"))
        require(inputPath.matches(Regex("/data/local/tmp/kclash-request-observation-[a-f0-9]{32}\\.json")))
        val input = JSONObject(shellText("cat $inputPath"))
        val sourceBytes = Base64.decode(input.getString("configBase64"), Base64.DEFAULT)
        assertEquals("本地授权配置副本的SHA必须匹配", input.getString("configSha256"), sha256(sourceBytes))
        val sourceRoot = JsonParser.parseString(YamlConfigCodec.toJson(sourceBytes.toString(Charsets.UTF_8))).asJsonObject

        // 作者 long：只有远端资源可经本地NXDOMAIN闸门阻断、且规则组都能切到DIRECT时，才运行真核心请求。
        val providers = sourceRoot.objectValue("rule-providers")
        require(providers != null && providers.size() > 0)
        val providerUrls = providers.entrySet().mapNotNull { (_, value) ->
            value.takeIf { it.isJsonObject }?.asJsonObject?.let { provider ->
                val url = provider.stringValue("url")
                if (url.isBlank()) return@let null
                require(provider.stringValue("proxy").isBlank()) { "规则资源配置了代理，不能证明请求只留在本机" }
                val uri = URI(url)
                require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && !isIpLiteral(uri.host)) {
                    "规则资源存在不能由本机DNS responder拦截的地址"
                }
                uri.host
            }
        }
        require(providerUrls.size == providers.size())
        val geoUrlObject = sourceRoot.objectValue("geox-url")
        val geoUrls = geoUrlObject?.entrySet()?.map { (_, value) ->
            val uri = URI(value.asString)
            require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && !isIpLiteral(uri.host)) {
                "Geo资源存在不能由本机DNS responder拦截的地址"
            }
            uri.host
        }.orEmpty()
        require(geoUrls.size == (geoUrlObject?.size() ?: 0))
        val dns = sourceRoot.objectValue("dns")
        require((dns?.objectValue("nameserver-policy")?.size() ?: 0) == 0) { "存在绕过本机DNS responder的 nameserver-policy" }
        require((dns?.objectValue("proxy-server-nameserver-policy")?.size() ?: 0) == 0) {
            "存在绕过本机DNS responder的 proxy nameserver policy"
        }
        require((sourceRoot.objectValue("proxy-providers")?.size() ?: 0) == 0) {
            "存在需要单独封锁出站的代理Provider"
        }

        val ipCidrProviderNames = providers.entrySet().mapNotNull { (name, value) ->
            value.takeIf { it.isJsonObject }?.asJsonObject?.takeIf { it.stringValue("behavior").equals("ipcidr", true) }
                ?.let { name }
        }.toSet()
        assertTrue("授权规则需包含可触发请求域名解析的IP-CIDR provider", ipCidrProviderNames.isNotEmpty())
        val ruleTargets = linkedSetOf<String>()
        var finalTarget: String? = null
        sourceRoot.getAsJsonArray("rules")?.forEach { item ->
            val parts = item.asString.split(',')
            when (parts.firstOrNull()?.trim()?.uppercase()) {
                "RULE-SET" -> parts.getOrNull(2)?.trim()?.takeIf(String::isNotBlank)?.let(ruleTargets::add)
                "MATCH" -> finalTarget = parts.getOrNull(1)?.trim()?.takeIf(String::isNotBlank)
            }
        }
        assertTrue("授权配置没有可核验的规则组路由", ruleTargets.isNotEmpty())
        finalTarget?.let(ruleTargets::add)
        val groupDefinitions = sourceRoot.getAsJsonArray("proxy-groups")?.mapNotNull { value ->
            value.takeIf { it.isJsonObject }?.asJsonObject?.let { group ->
                val name = group.stringValue("name")
                val members = group.getAsJsonArray("proxies")?.map { it.asString }.orEmpty()
                name.takeIf(String::isNotBlank)?.let { it to members }
            }
        }?.toMap().orEmpty()
        ruleTargets.forEach { name ->
            assertTrue("规则目标必须是配置内代理组", groupDefinitions.containsKey(name))
            assertTrue("规则目标必须可安全固定到DIRECT", "DIRECT" in groupDefinitions.getValue(name))
        }

        val testHost = "kclash-${UUID.randomUUID().toString().replace("-", "")}.invalid"
        val entry = EntryPointAccessors.fromApplication(context, ConnectionAcceptanceEntryPoint::class.java)
        val profiles = entry.profileRepository()
        profiles.profilesLoaded.first { it }
        assertEquals("只在本轮空隔离库运行", 0, entry.database().profiles().getAll().size)
        val runtime = entry.runtimeManager()
        val core = entry.coreBridge()
        assertEquals(CoreRuntimeStatus.STOPPED, runtime.state.value)
        assertFalse("应用运行副本必须关闭Geo自动更新", runtime.geoSettings.value.autoUpdate)
        val oldProfileId = profiles.currentProfileId.value
        val oldIds = entry.database().profiles().getAll().map { it.id }.toSet()
        val configFile = entry.paths().configFile
        val oldConfig = configFile.takeIf { it.isFile }?.readBytes()
        val oldVpnEnabled = entry.vpnSettingsStore().read()
        val vpnPermissionBefore = VpnService.prepare(context) == null
        val globalDnsStore = entry.globalDnsSettingsStore()
        val oldGlobalDns = globalDnsStore.read()
        val dnsPrefs = context.getSharedPreferences("global_dns", Context.MODE_PRIVATE)
        val oldDnsPreferenceSnapshot = dnsPrefs.all.toMap()
        assertTrue("授权配置必须已启用DNS", sourceRoot.objectValue("dns")?.get("enable")?.asBoolean == true)

        var responder: LoopbackDnsResponder? = null
        var temporaryProfile: Profile? = null
        var requestSocket: Socket? = null
        var requestEvent: kotlinx.coroutines.Deferred<CoreEvent.Request>? = null
        var observedConnection: CoreConnection? = null
        var rulePageMatched = false
        var selectedGroupsBefore = emptyMap<String, String>()
        var coreConfigured = false
        var error: Throwable? = null
        try {
            val dnsResponder = LoopbackDnsResponder(testHost)
            responder = dnsResponder
            val testNameserver = "127.0.0.1:${dnsResponder.port}"
            val testGlobalDns = GlobalDnsSettings.validate(oldGlobalDns.copy(
                ipv6 = false,
                respectRules = false,
                useHosts = false,
                useSystemHosts = false,
                nameserver = listOf(testNameserver),
                fallback = emptyList(),
                defaultNameserver = listOf(testNameserver),
                proxyServerNameserver = listOf(testNameserver),
                directNameserver = listOf(testNameserver),
            ))
            // 作者 long：先启用本机DNS出口，再应用临时Profile；其Provider主机名查找也只能收到本机NXDOMAIN。
            runtime.updateGlobalDns(oldGlobalDns, testGlobalDns).getOrThrow()
            val imported = profiles.addFileProfile("请求DNS边界临时验收", sourceBytes)
            temporaryProfile = imported
            profiles.selectProfile(imported.id)
            coreConfigured = true
            runtime.setVpnEnabled(false).getOrThrow()
            assertFalse("隔离验收配置不得自动下载Geo资源", runtime.geoSettings.value.autoUpdate)
            runtime.startProxy().getOrThrow()
            assertEquals(CoreRuntimeStatus.RUNNING, runtime.state.value)
            assertEquals("DNS边界用例必须经过实际规则模式", CoreOutboundMode.RULE, core.getConfiguredMode(entry.paths().configFile.path))
            core.clearDnsCache()

            val activeGroups = core.getProxyGroups().groups.associateBy { it.name }
            selectedGroupsBefore = ruleTargets.associateWith { name ->
                checkNotNull(activeGroups[name]) { "核心没有发布已应用规则目标组" }.now
                    ?.takeIf(String::isNotBlank) ?: error("规则目标组没有可恢复的原选择")
            }
            // 作者 long：所有规则组和最终MATCH组临时固定DIRECT，DNS回包只指向loopback，不让节点收到测试流量。
            selectedGroupsBefore.keys.forEach { name -> core.changeProxy(name, "DIRECT") }
            val directGroups = core.getProxyGroups().groups.associateBy { it.name }
            assertTrue("所有可能命中的规则组必须实际固定到DIRECT", selectedGroupsBefore.keys.all { directGroups[it]?.now == "DIRECT" })

            var closedPort = 0
            repeat(16) {
                if (closedPort != 0) return@repeat
                val candidate = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
                val directFailure = runCatching {
                    Socket().use { it.connect(InetSocketAddress("127.0.0.1", candidate), 300) }
                }.exceptionOrNull()
                if (candidate != dnsResponder.port && directFailure is java.net.ConnectException) closedPort = candidate
            }
            assertTrue("必须确认目标是未监听的本机TCP端口", closedPort in 1..65535)
            val proxyPort = core.getLanConfig().mixedPort
            require(proxyPort in 1..65535 && proxyPort != dnsResponder.port)

            val sourceSocket = Socket(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", proxyPort)))
            requestSocket = sourceSocket
            sourceSocket.bind(InetSocketAddress("127.0.0.1", 0))
            val sourcePort = sourceSocket.localPort.toString()
            requestEvent = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                withTimeout(45_000) {
                    core.events.filterIsInstance<CoreEvent.Request>().first { item ->
                        item.connection.metadata.sourcePort == sourcePort &&
                            item.connection.metadata.destinationPort == closedPort.toString() &&
                            item.connection.metadata.host.equals(testHost, true) && item.connection.failed
                    }
                }
            }
            val connectFailure = runCatching {
                sourceSocket.connect(InetSocketAddress.createUnresolved(testHost, closedPort), 15_000)
            }.exceptionOrNull()
            if (connectFailure == null) {
                runCatching {
                    sourceSocket.getOutputStream().apply {
                        write("GET / HTTP/1.1\r\nHost: $testHost\r\nConnection: close\r\n\r\n".toByteArray())
                        flush()
                    }
                }
            }
            val observed = withTimeoutOrNull(40_000) { checkNotNull(requestEvent).await() }
                ?: error("带DNS观察的本地失败请求未进入CoreBridge")
            val connection = observed.connection
            observedConnection = connection
            assertTrue("终态失败请求必须标记关闭", connection.closed)
            assertTrue("失败类别必须使用非空白名单值", connection.failureCategory.isNotBlank())
            assertTrue("请求应记录拨号前实际选中的代理目标", connection.attemptedTarget.isNotBlank())
            val dnsRecord = connection.observation?.dns?.firstOrNull {
                it.domain.equals(testHost, true) && it.type == "A" && it.status == "NOERROR" && "127.0.0.1" in it.addresses
            }
            assertNotNull("真实Resolver的A回执必须冻结到触发它的同一失败请求", dnsRecord)
            assertTrue("A/AAAA query必须实际抵达测试进程的UDP responder", dnsResponder.matchedQueries.get() > 0)
            assertTrue("本机DNS响应只返回目标loopback地址", dnsResponder.matchedAResponses.get() > 0)
            assertEquals("DNS responder协议无错误", 0, dnsResponder.protocolFailureCount)

            val position = checkNotNull(connection.observation?.rule)
            val rulePage = runtime.getRuntimeRules(position).getOrThrow()
            assertFalse("同一配置代次的规则页不能过期", rulePage.stale)
            assertNotNull("DNS失败请求规则位置必须能定位到真实运行规则行", rulePage.rows.singleOrNull { it.index == position.index })
            assertEquals(position.scope, rulePage.scope)
            rulePageMatched = true

            val result = JsonObject().apply {
                addProperty("package", context.packageName)
                addProperty("runtimeDnsAObservationSameRequest", true)
                addProperty("dnsObservationCount", connection.observation?.dns?.size ?: 0)
                addProperty("dnsInitiator", dnsRecord!!.initiator)
                addProperty("dnsCached", dnsRecord.cached)
                addProperty("dnsResponderMatchedQueries", dnsResponder.matchedQueries.get())
                addProperty("dnsResponderMatchedAResponses", dnsResponder.matchedAResponses.get())
                addProperty("nonTestDnsQueriesAnsweredNxDomain", dnsResponder.blockedOtherQueries.get())
                addProperty("remoteRuleProviderUrlsGuardedByLocalDns", providerUrls.size)
                addProperty("geoUrlsGuardedByLocalDns", geoUrls.size)
                addProperty("ipCidrProviderDefinitions", ipCidrProviderNames.size)
                addProperty("ruleGroupsForcedDirect", selectedGroupsBefore.size)
                addProperty("failedRequestReachedBridge", connection.failed)
                addProperty("ruleGeneration", position.generation)
                addProperty("ruleIndexZeroBased", position.index)
                addProperty("runtimeRulePageMatched", rulePageMatched)
            }
            instrumentation.sendStatus(2, Bundle().apply { putString("kclash_request_dns_runtime", result.toString()) })
        } catch (caught: Throwable) {
            error = caught
            instrumentation.sendStatus(2, Bundle().apply {
                putString("kclash_request_dns_runtime_debug", JsonObject().apply {
                    addProperty("responderMatchedQueries", responder?.matchedQueries?.get() ?: 0)
                    addProperty("responderMatchedAResponses", responder?.matchedAResponses?.get() ?: 0)
                    addProperty("nonTestDnsQueriesAnsweredNxDomain", responder?.blockedOtherQueries?.get() ?: 0)
                    addProperty("runtimeStatusAtFailure", runtime.state.value.name)
                }.toString())
            })
        } finally {
            val cleanupFailures = mutableListOf<String>()
            suspend fun cleanup(name: String, action: suspend () -> Unit) {
                try { action() } catch (failure: Throwable) { cleanupFailures += "$name:${failure.javaClass.simpleName}" }
            }
            cleanup("关闭DNS失败请求") { requestSocket?.close() }
            cleanup("取消DNS请求事件监听") { requestEvent?.cancel() }
            if (coreConfigured) cleanup("清理核心DNS缓存") { check(core.clearDnsCache()) }
            if (runtime.state.value == CoreRuntimeStatus.RUNNING) {
                for ((name, selected) in selectedGroupsBefore) {
                    cleanup("恢复临时代理选择") { entry.coreBridge().changeProxy(name, selected) }
                }
            }
            cleanup("停止隔离核心") { runtime.stop().getOrThrow() }
            if (runtime.state.value == CoreRuntimeStatus.STOPPED) {
                cleanup("删除临时Profile并恢复选择") {
                    temporaryProfile?.let { profiles.deleteProfile(it.id) }
                    profiles.selectProfile(oldProfileId)
                    withTimeout(10_000) {
                        profiles.profiles.first { rows -> rows.map { it.id }.toSet() == oldIds }
                    }
                }
                cleanup("恢复核心暂存配置") {
                    if (oldConfig != null) entry.paths().configFile.writeBytes(oldConfig)
                    else if (entry.paths().configFile.exists()) check(entry.paths().configFile.delete())
                }
                cleanup("恢复DNS偏好") {
                    runtime.updateGlobalDns(globalDnsStore.read(), oldGlobalDns).getOrThrow()
                    restorePreferences(dnsPrefs, oldDnsPreferenceSnapshot)
                    check(globalDnsStore.read() == oldGlobalDns)
                    check(dnsPrefs.all == oldDnsPreferenceSnapshot)
                }
                cleanup("恢复VPN偏好") { runtime.setVpnEnabled(oldVpnEnabled).getOrThrow() }
            }
            responder?.let { dnsResponder -> cleanup("关闭本机DNS responder") { dnsResponder.close() } }
            if (cleanupFailures.isNotEmpty()) {
                val cleanupError = AssertionError("本地DNS实核清理未完成：${cleanupFailures.joinToString()}")
                if (error == null) error = cleanupError else error.addSuppressed(cleanupError)
            }
        }
        error?.let { throw it }
        val connection = checkNotNull(observedConnection)
        assertNotNull(connection.observation?.dns?.firstOrNull { it.domain.equals(testHost, true) && it.type == "A" })
        assertTrue(rulePageMatched)
        assertEquals("隔离Profile已回到原数量", oldIds, profiles.profiles.value.map { it.id }.toSet())
        assertEquals("全局DNS偏好已完整恢复", oldDnsPreferenceSnapshot, dnsPrefs.all)
        assertEquals("核心已停止", CoreRuntimeStatus.STOPPED, runtime.state.value)
        assertEquals("测试期间未触碰VPN授权", vpnPermissionBefore, VpnService.prepare(context) == null)
    }

    private class LoopbackDnsResponder(private val allowedHost: String) : Closeable {
        private val closed = AtomicInteger(0)
        private val socket = DatagramSocket(null).apply {
            reuseAddress = false
            bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
            soTimeout = 250
        }
        val port: Int get() = socket.localPort
        val matchedQueries = AtomicInteger(0)
        val matchedAResponses = AtomicInteger(0)
        val blockedOtherQueries = AtomicInteger(0)
        private val responseFailures = AtomicInteger(0)
        val protocolFailureCount: Int get() = responseFailures.get()
        private val worker = Thread(::serve, "kclash-test-dns-responder").apply { isDaemon = true; start() }

        private fun serve() {
            while (closed.get() == 0) {
                try {
                    val bytes = ByteArray(4096)
                    val packet = DatagramPacket(bytes, bytes.size)
                    socket.receive(packet)
                    val question = parseQuestion(packet.data, packet.length) ?: run { responseFailures.incrementAndGet(); continue }
                    val isTarget = question.name.equals(allowedHost, true)
                    if (isTarget) matchedQueries.incrementAndGet() else blockedOtherQueries.incrementAndGet()
                    val response = responseFor(packet.data, question, isTarget)
                    if (isTarget && question.type == 1) matchedAResponses.incrementAndGet()
                    socket.send(DatagramPacket(response, response.size, packet.socketAddress))
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: java.net.SocketException) {
                    if (closed.get() == 0) responseFailures.incrementAndGet()
                } catch (_: Throwable) {
                    responseFailures.incrementAndGet()
                }
            }
        }

        private data class Question(val name: String, val type: Int, val end: Int)

        private fun parseQuestion(bytes: ByteArray, length: Int): Question? {
            if (length < 17 || ((bytes[4].toInt() and 0xff) != 0) || ((bytes[5].toInt() and 0xff) != 1)) return null
            val labels = mutableListOf<String>()
            var offset = 12
            while (offset < length) {
                val size = bytes[offset++].toInt() and 0xff
                if (size == 0) break
                if (size and 0xc0 != 0 || size > 63 || offset + size > length) return null
                labels += String(bytes, offset, size, Charsets.US_ASCII)
                offset += size
            }
            if (offset + 4 > length) return null
            val type = ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)
            return Question(labels.joinToString(".").lowercase(), type, offset + 4)
        }

        private fun responseFor(query: ByteArray, question: Question, isTarget: Boolean): ByteArray {
            val answerA = isTarget && question.type == 1
            val rcode = if (isTarget) 0 else 3
            val questionBytes = question.end - 12
            val answerBytes = if (answerA) 16 else 0
            val response = ByteArray(12 + questionBytes + answerBytes)
            System.arraycopy(query, 0, response, 0, 12)
            val queryFlags = ((query[2].toInt() and 0xff) shl 8) or (query[3].toInt() and 0xff)
            val flags = 0x8000 or 0x0080 or (queryFlags and 0x0100) or rcode
            response[2] = (flags ushr 8).toByte(); response[3] = flags.toByte()
            response[6] = 0; response[7] = if (answerA) 1 else 0
            response[8] = 0; response[9] = 0; response[10] = 0; response[11] = 0
            System.arraycopy(query, 12, response, 12, questionBytes)
            if (answerA) {
                var index = 12 + questionBytes
                response[index++] = 0xc0.toByte(); response[index++] = 0x0c
                response[index++] = 0; response[index++] = 1 // A
                response[index++] = 0; response[index++] = 1 // IN
                response[index++] = 0; response[index++] = 0; response[index++] = 0; response[index++] = 30
                response[index++] = 0; response[index++] = 4
                response[index++] = 127; response[index++] = 0; response[index++] = 0; response[index] = 1
            }
            return response
        }

        override fun close() {
            if (closed.compareAndSet(0, 1)) {
                socket.close()
                worker.join(1_000)
                check(!worker.isAlive) { "本地DNS responder线程未退出" }
                check(responseFailures.get() == 0) { "本地DNS responder出现协议或套接字错误" }
            }
        }
    }

    private fun restorePreferences(preferences: android.content.SharedPreferences, snapshot: Map<String, *>) {
        val editor = preferences.edit().clear()
        snapshot.forEach { (key, value) -> when (value) {
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> error("不支持恢复的偏好值类型")
        } }
        check(editor.commit()) { "DNS偏好精确恢复失败" }
    }

    private fun JsonObject.stringValue(key: String): String =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()

    private fun JsonObject.objectValue(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun isIpLiteral(host: String): Boolean = host.contains(':') || host.matches(Regex("[0-9.]+"))

    private fun shellText(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}
