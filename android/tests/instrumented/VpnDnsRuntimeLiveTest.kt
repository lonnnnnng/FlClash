package com.lonnnnnng.flclash.ui

import androidx.test.core.app.ActivityScenario
import android.net.VpnService
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.lonnnnnng.flclash.ConnectionAcceptanceEntryPoint
import com.lonnnnnng.flclash.service.CoreRuntimeStatus
import com.lonnnnnng.flclash.service.GlobalDnsSettings
import com.lonnnnnng.flclash.service.YamlConfigCodec
import dagger.hilt.android.EntryPointAccessors
import org.json.JSONObject
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 作者 long：核心自身的 HTTP 探测绕过 Android DNS，必须另用真实 VPN 内的应用 socket 验证 DNS 接管。 */
class VpnDnsRuntimeLiveTest {
    @Test fun importedProfileAnswersAndroidUdpAndSystemDns() = runBlocking(Dispatchers.IO) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("kclashVpnDnsAcceptance") == "true")
        val context = instrumentation.targetContext.applicationContext
        val entry = EntryPointAccessors.fromApplication(context, ConnectionAcceptanceEntryPoint::class.java)
        val repository = entry.profileRepository()
        val rows = entry.database().profiles().getAll()
        val active = repository.activeProfile()
        val profile = rows.single { it.id == active.id }
        val digest = MessageDigest.getInstance("SHA-256").digest(profile.url.toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("只复用已授权配置", args.getString("kclashAuthorizedSourceSha256"), digest)
        val metadata = rows.associate { it.id to repository.profileFile(it.id).let { file -> file.length() to file.lastModified() } }
        assertNull("先通过正式入口授予 VPN 权限", VpnService.prepare(context))
        val manager = entry.runtimeManager()
        val originalVpn = entry.vpnSettingsStore().read()
        try {
            manager.setVpnEnabled(true).getOrThrow()
            manager.startProxy().getOrThrow()
            assertEquals(CoreRuntimeStatus.RUNNING, manager.state.value)
            val config = com.google.gson.JsonParser.parseString(YamlConfigCodec.toJson(entry.paths().configFile.readText())).asJsonObject
            instrumentation.sendStatus(2, Bundle().apply {
                putString("kclash_vpn_config", "dns-enabled=" + config.getAsJsonObject("dns")?.get("enable") +
                    " stack=" + com.lonnnnnng.flclash.service.ServiceConfig.vpnOptions?.stack)
            })
            kotlinx.coroutines.delay(1_500)
            val query = byteArrayOf(0x13, 0x57, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 3, 119, 119, 119,
                5, 98, 97, 105, 100, 117, 3, 99, 111, 109, 0, 0, 1, 0, 1)
            val dns = InetAddress.getByAddress(byteArrayOf(198.toByte(), 18, 0, 2))
            val results = linkedMapOf<String, Boolean>()
            results["udp53"] = runCatching {
                DatagramSocket().use { socket ->
                    socket.soTimeout = 10_000
                    socket.send(DatagramPacket(query, query.size, dns, 53))
                    val reply = DatagramPacket(ByteArray(4096), 4096)
                    socket.receive(reply)
                    reply.length >= 12 && reply.data[0] == query[0] && reply.data[1] == query[1] &&
                        (reply.data[3].toInt() and 15) == 0 && (reply.data[7].toInt() and 255) > 0
                }
            }.getOrDefault(false)
            var tcpStage = "connect"
            var tcpError = ""
            results["tcp53"] = runCatching {
                // 作者 long：VPN 提供者进程的普通 TCP socket 可绕过自身 VPN，必须绑定 VPN 网络才是在验证 TUN。
                val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
                val vpn = connectivity.allNetworks.first { network ->
                    connectivity.getNetworkCapabilities(network)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true
                }
                vpn.socketFactory.createSocket().use { socket ->
                    socket.connect(InetSocketAddress(dns, 53), 10_000)
                    socket.soTimeout = 10_000
                    tcpStage = "read"
                    val output = java.io.DataOutputStream(socket.getOutputStream())
                    output.writeShort(query.size)
                    output.write(query)
                    output.flush()
                    val input = java.io.DataInputStream(socket.getInputStream())
                    val reply = ByteArray(input.readUnsignedShort())
                    input.readFully(reply)
                    reply.size >= 12 && (reply[3].toInt() and 15) == 0 && (reply[7].toInt() and 255) > 0
                }
            }.onFailure { tcpError = it.javaClass.simpleName + ":" + it.message }.getOrDefault(false)
            instrumentation.sendStatus(2, Bundle().apply { putString("kclash_tcp_stage", tcpStage + " " + tcpError) })
            results["system"] = runCatching { InetAddress.getAllByName("www.baidu.com").isNotEmpty() }.getOrDefault(false)
            instrumentation.sendStatus(2, Bundle().apply { putString("kclash_vpn_dns", results.toString()) })
            assertTrue("应用必须能通过 VPN 完成 UDP/TCP 和系统域名解析：$results", results.values.all { it })
        } finally {
            manager.stop().getOrThrow()
            manager.setVpnEnabled(originalVpn).getOrThrow()
            assertEquals(metadata.keys, entry.database().profiles().getAll().map { it.id }.toSet())
            metadata.forEach { (id, stamp) -> assertEquals(stamp, repository.profileFile(id).let { it.length() to it.lastModified() }) }
        }
    }

    @Test fun authorizedLocalFileProfileAnswersDnsOnBoundVpnNetwork() = runBlocking(Dispatchers.IO) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("kclashVpnDnsRouteAcceptance") == "true")
        val context = instrumentation.targetContext.applicationContext
        assertEquals("仅允许隔离验收包", "com.lonnnnnng.flclash.motion", context.packageName)

        val inputPath = checkNotNull(args.getString("kclashVpnDnsInputPath"))
        require(inputPath.matches(Regex("/data/local/tmp/kclash-vpn-dns-[a-f0-9]{32}\\.json")))
        val input = JSONObject(readShellText("cat $inputPath"))
        val sourceBytes = Base64.decode(input.getString("configBase64"), Base64.DEFAULT)
        val sourceSha = MessageDigest.getInstance("SHA-256").digest(sourceBytes).joinToString("") { "%02x".format(it) }
        assertEquals("测试只能加载原1.yaml的字节副本", input.getString("configSha256"), sourceSha)
        val sourceRoot = JsonParser.parseString(YamlConfigCodec.toJson(sourceBytes.toString(Charsets.UTF_8))).asJsonObject
        val sourceDns = sourceRoot.objectValue("dns")
        assertTrue("授权配置必须启用DNS", sourceDns?.get("enable")?.asBoolean == true)
        require((sourceDns?.objectValue("nameserver-policy")?.size() ?: 0) == 0) { "存在会绕开测试DNS出口的 nameserver-policy" }
        require((sourceDns?.objectValue("proxy-server-nameserver-policy")?.size() ?: 0) == 0) { "存在会绕开测试DNS出口的 proxy nameserver policy" }
        require((sourceRoot.objectValue("proxy-providers")?.size() ?: 0) == 0) { "存在需要单独隔离下载的代理Provider" }
        val targetGroups = linkedSetOf<String>()
        sourceRoot.getAsJsonArray("rules")?.forEach { entry ->
            val parts = entry.asString.split(',')
            when (parts.firstOrNull()?.trim()?.uppercase()) {
                "RULE-SET" -> parts.getOrNull(2)?.trim()?.takeIf(String::isNotBlank)?.let(targetGroups::add)
                "MATCH" -> parts.getOrNull(1)?.trim()?.takeIf(String::isNotBlank)?.let(targetGroups::add)
            }
        }
        val groups = sourceRoot.getAsJsonArray("proxy-groups")?.mapNotNull { value ->
            value.takeIf { it.isJsonObject }?.asJsonObject?.let { group ->
                group.stringValue("name").takeIf(String::isNotBlank)?.let { name ->
                    name to group.getAsJsonArray("proxies")?.map { it.asString }.orEmpty()
                }
            }
        }?.toMap().orEmpty()
        targetGroups.filterNot { it == "DIRECT" }.forEach { name ->
            require("DIRECT" in groups[name].orEmpty()) { "规则组不能临时固定为DIRECT，拒绝启动验收核心" }
        }
        val providerDefinitions = sourceRoot.objectValue("rule-providers")
        require(providerDefinitions != null && providerDefinitions.size() > 0)
        providerDefinitions.entrySet().forEach { (_, definition) ->
            val provider = definition.takeIf { it.isJsonObject }?.asJsonObject ?: error("规则Provider定义格式无效")
            require(provider.stringValue("proxy").isBlank()) { "规则Provider配置了代理，不能证明DNS请求留在本机" }
            require(isSafeHostnameUrl(provider.stringValue("url"))) { "规则Provider URL不是可由本机DNS responder阻断的域名地址" }
        }
        val geoUrls = sourceRoot.objectValue("geox-url")
        geoUrls?.entrySet()?.forEach { (_, value) ->
            require(isSafeHostnameUrl(value.asString)) { "Geo URL不是可由本机DNS responder阻断的域名地址" }
        }
        val proxies = sourceRoot.getAsJsonArray("proxies")?.mapNotNull { value ->
            value.takeIf { it.isJsonObject }?.asJsonObject
        }.orEmpty()
        require(proxies.isNotEmpty() && proxies.all { proxy -> proxy.stringValue("server").isNotBlank() }) {
            "授权配置包含未填写的代理服务器"
        }
        sourceRoot.getAsJsonArray("proxy-groups")?.forEach { value ->
            value.takeIf { it.isJsonObject }?.asJsonObject?.get("url")?.takeIf { it.isJsonPrimitive }?.asString?.let { url ->
                require(isSafeHostnameUrl(url)) { "代理组健康检查地址不是可由本机DNS responder阻断的域名" }
            }
        }

        val entry = EntryPointAccessors.fromApplication(context, ConnectionAcceptanceEntryPoint::class.java)
        val repository = entry.profileRepository()
        repository.profilesLoaded.first { it }
        val database = entry.database()
        val oldProfiles = database.profiles().getAll()
        assertTrue("只在隔离包空库运行，不碰正式Profile", oldProfiles.isEmpty())
        val oldProfileIds = oldProfiles.map { it.id }.toSet()
        val oldSelectedProfileId = repository.currentProfileId.value
        val configFile = entry.paths().configFile
        val oldStagedConfig = configFile.takeIf { it.isFile }?.readBytes()
        val runtime = entry.runtimeManager()
        assertEquals(CoreRuntimeStatus.STOPPED, runtime.state.value)
        assertFalse("VPN实核期间不允许后台更新Geo资源", runtime.geoSettings.value.autoUpdate)
        val oldVpnEnabled = entry.vpnSettingsStore().read()
        val vpnPermissionBefore = VpnService.prepare(context) == null
        val dnsStore = entry.globalDnsSettingsStore()
        val oldGlobalDns = dnsStore.read()
        val dnsPreferences = context.getSharedPreferences("global_dns", android.content.Context.MODE_PRIVATE)
        val oldDnsPreferenceSnapshot = dnsPreferences.all.toMap()

        val testHost = "kclash-${UUID.randomUUID().toString().replace("-", "")}.invalid"
        val responder = LoopbackDnsResponder(testHost)
        val testNameserver = "127.0.0.1:${responder.port}"
        val isolatedDns = try {
            GlobalDnsSettings.validate(oldGlobalDns.copy(
            enhancedMode = "redir-host",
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
        } catch (failure: Throwable) {
            responder.close()
            throw failure
        }
        var temporaryProfileId: Long? = null
        var testFailure: Throwable? = null
        var vpnNetwork: android.net.Network? = null
        var udpBoundDnsAnswer = false
        var systemResolverAnswer = false
        var scenario: ActivityScenario<VisualMotionTestActivity>? = null
        try {
            scenario = ActivityScenario.launch(VisualMotionTestActivity::class.java)
            runtime.updateGlobalDns(oldGlobalDns, isolatedDns).getOrThrow()
            val consent = VpnService.prepare(context)
            if (consent != null) {
                // 作者 long：系统按发起Activity的结果关系授权；本轮用户已授权VPN验收，只点击系统VPN确认页。
                scenario.onActivity {
                    @Suppress("DEPRECATION")
                    it.startActivityForResult(consent, 8187)
                }
                withTimeout(15_000) {
                    while (VpnService.prepare(context) != null) {
                        val root = instrumentation.uiAutomation.rootInActiveWindow
                        if (root?.packageName?.toString() == "com.android.vpndialogs") {
                            root.findAccessibilityNodeInfosByViewId("android:id/button1").singleOrNull()
                                ?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
                        }
                        delay(100)
                    }
                }
            }
            val temporary = repository.addFileProfile("VPN DNS 路由隔离验收", sourceBytes)
            temporaryProfileId = temporary.id
            repository.selectProfile(temporary.id)
            runtime.setVpnEnabled(true).getOrThrow()
            runtime.startProxy().getOrThrow()
            assertEquals(CoreRuntimeStatus.RUNNING, runtime.state.value)

            val core = entry.coreBridge()
            val activeGroups = core.getProxyGroups().groups.associateBy { it.name }
            val previousSelections = targetGroups.filterNot { it == "DIRECT" }.associateWith { name ->
                checkNotNull(activeGroups[name]) { "核心没有发布授权规则目标组" }.now
                    ?.takeIf(String::isNotBlank) ?: error("规则目标组没有可恢复的原选择")
            }
            previousSelections.keys.forEach { name -> core.changeProxy(name, "DIRECT") }
            val directGroups = core.getProxyGroups().groups.associateBy { it.name }
            assertTrue("所有可能命中的规则目标组必须实际固定DIRECT", previousSelections.keys.all { directGroups[it]?.now == "DIRECT" })

            val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
            val network = withTimeout(15_000) {
                while (true) {
                    val found = connectivity.allNetworks.firstOrNull { candidate ->
                        connectivity.getNetworkCapabilities(candidate)
                            ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true
                    }
                    if (found != null) return@withTimeout found
                    delay(100)
                }
                error("unreachable")
            }
            vpnNetwork = network
            val runtimeConfig = JsonParser.parseString(YamlConfigCodec.toJson(configFile.readText())).asJsonObject
            val dnsEnabled = runtimeConfig.getAsJsonObject("dns")?.get("enable")?.asBoolean == true
            assertTrue("授权配置必须开启核心DNS", dnsEnabled)
            val appliedNameservers = runtimeConfig.objectValue("dns")?.getAsJsonArray("nameserver")?.map { it.asString }.orEmpty()
            assertEquals("实核Core nameserver仅指向测试进程的loopback UDP responder", listOf(testNameserver), appliedNameservers)
            instrumentation.sendStatus(2, Bundle().apply {
                putString("kclash_vpn_route", "vpnNetwork=true dnsEnabled=true loopbackNameserver=true sourceShaMatched=true")
            })

            val query = dnsQuery(testHost)
            val vpnDns = InetAddress.getByAddress(byteArrayOf(198.toByte(), 18, 0, 2))
            core.clearDnsCache()
            val activeVpn = connectivity.allNetworks.first { network ->
                connectivity.getNetworkCapabilities(network)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true
            }
            udpBoundDnsAnswer = runCatching {
                DatagramSocket().use { socket ->
                    socket.soTimeout = 12_000
                    activeVpn.bindSocket(socket)
                    socket.send(DatagramPacket(query, query.size, vpnDns, 53))
                    val response = DatagramPacket(ByteArray(4096), 4096)
                    socket.receive(response)
                    isExpectedAResponse(response.data.copyOf(response.length), query, testHost) &&
                        responder.matchedAResponses.get() > 0
                }
            }.getOrDefault(false)
            assertTrue("UDP DNS query bound to the real VPN Network must receive a core answer", udpBoundDnsAnswer)
            systemResolverAnswer = runCatching { activeVpn.getAllByName(testHost).any { it.hostAddress == "127.0.0.1" } }.getOrDefault(false)
            instrumentation.sendStatus(2, Bundle().apply {
                putString("kclash_vpn_dns_route", "udpBoundToVpn=$udpBoundDnsAnswer systemResolver=$systemResolverAnswer responderQueries=${responder.matchedQueries.get()} responderA=${responder.matchedAResponses.get()} blockedOtherQueries=${responder.blockedOtherQueries.get()}")
            })
            assertTrue("本机resolver必须实际收到目标A查询并返回唯一loopback A", responder.matchedQueries.get() > 0 && responder.matchedAResponses.get() > 0)
            assertTrue("绑定VPN网络的系统resolver必须返回测试A记录", systemResolverAnswer)
            previousSelections.forEach { (name, selected) -> core.changeProxy(name, selected) }
        } catch (failure: Throwable) {
            testFailure = failure
        } finally {
            val cleanupFailures = mutableListOf<String>()
            suspend fun cleanup(name: String, block: suspend () -> Unit) {
                try {
                    block()
                } catch (failure: Throwable) {
                    cleanupFailures += "$name:${failure.javaClass.simpleName}"
                }
            }
            if (runtime.state.value != CoreRuntimeStatus.STOPPED) {
                cleanup("停止隔离核心") { runtime.stop().getOrThrow() }
            }
            if (runtime.state.value == CoreRuntimeStatus.STOPPED) {
                cleanup("删除测试Profile并恢复选择") {
                    temporaryProfileId?.let { repository.deleteProfile(it) }
                    repository.selectProfile(oldSelectedProfileId)
                    withTimeout(10_000) {
                        repository.profiles.first { rows -> rows.map { it.id }.toSet() == oldProfileIds }
                    }
                }
                cleanup("恢复核心暂存正文") {
                    if (oldStagedConfig != null) configFile.writeBytes(oldStagedConfig)
                    else if (configFile.exists()) check(configFile.delete())
                }
                cleanup("恢复全局DNS偏好") {
                    runtime.updateGlobalDns(dnsStore.read(), oldGlobalDns).getOrThrow()
                    restorePreferences(dnsPreferences, oldDnsPreferenceSnapshot)
                    check(dnsStore.read() == oldGlobalDns)
                    check(dnsPreferences.all == oldDnsPreferenceSnapshot)
                }
                cleanup("恢复VPN开关偏好") { runtime.setVpnEnabled(oldVpnEnabled).getOrThrow() }
            } else {
                cleanupFailures += "核心未停止，保留Profile和运行配置以避免破坏活动会话"
            }
            if (runtime.state.value == CoreRuntimeStatus.STOPPED) {
                cleanup("关闭本机DNS responder") { responder.close() }
            } else {
                cleanupFailures += "核心仍运行，保留本机DNS responder以避免活动会话DNS断流"
            }
            cleanup("删除临时配置输入") { readShellText("rm -- $inputPath") }
            cleanup("关闭本轮前台验收宿主") { scenario?.close() }
            if (cleanupFailures.isNotEmpty()) {
                val cleanupError = AssertionError("VPN DNS验收清理失败：${cleanupFailures.joinToString()}")
                if (testFailure == null) testFailure = cleanupError else testFailure!!.addSuppressed(cleanupError)
            }
        }

        testFailure?.let { throw it }
        assertEquals("临时Profile已删除", oldProfileIds, database.profiles().getAll().map { it.id }.toSet())
        assertEquals("隔离核心已停止", CoreRuntimeStatus.STOPPED, runtime.state.value)
        val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
        withTimeout(10_000) {
            while (connectivity.allNetworks.any { network ->
                    connectivity.getNetworkCapabilities(network)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true
                }) delay(100)
        }
        instrumentation.sendStatus(2, Bundle().apply {
            putString("kclash_vpn_dns_cleanup", "profileCount=0 runtime=STOPPED vpnPermissionBefore=$vpnPermissionBefore vpnPermissionAfter=${VpnService.prepare(context) == null} vpnPreferenceRestored=${entry.vpnSettingsStore().read() == oldVpnEnabled} tunNetworkSeen=${vpnNetwork != null}")
        })
    }

    private fun readShellText(command: String): String {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    // 作者 long：TUN收到的UDP回包必须携带目标域名的实际A值，不能只凭响应头和另一路responder计数判成功。
    private fun isExpectedAResponse(bytes: ByteArray, query: ByteArray, host: String): Boolean {
        fun u16(offset: Int): Int = ((bytes[offset].toInt() and 255) shl 8) or (bytes[offset + 1].toInt() and 255)
        fun nameAt(start: Int): Pair<String, Int>? {
            var offset = start
            var end = -1
            val visited = mutableSetOf<Int>()
            val labels = mutableListOf<String>()
            while (offset < bytes.size && visited.add(offset) && visited.size <= 128) {
                val length = bytes[offset].toInt() and 255
                if (length == 0) return labels.joinToString(".") to if (end < 0) offset + 1 else end
                if (length and 0xc0 == 0xc0) {
                    if (offset + 1 >= bytes.size) return null
                    if (end < 0) end = offset + 2
                    offset = ((length and 63) shl 8) or (bytes[offset + 1].toInt() and 255)
                } else {
                    if (length > 63 || offset + 1 + length > bytes.size) return null
                    labels += String(bytes, offset + 1, length, Charsets.US_ASCII)
                    offset += length + 1
                }
            }
            return null
        }
        if (bytes.size < 12 || bytes[0] != query[0] || bytes[1] != query[1]) return false
        val flags = u16(2)
        if (flags and 0x8000 == 0 || flags and 0x7a0f != 0 || u16(4) != 1) return false
        val (question, questionEnd) = nameAt(12) ?: return false
        if (!question.equals(host, true) || questionEnd + 4 > bytes.size || u16(questionEnd) != 1 || u16(questionEnd + 2) != 1) return false
        var offset = questionEnd + 4
        repeat(u16(6)) {
            val (name, end) = nameAt(offset) ?: return false
            if (end + 10 > bytes.size) return false
            val size = u16(end + 8)
            if (end + 10 + size > bytes.size) return false
            if (name.equals(host, true) && u16(end) == 1 && u16(end + 2) == 1 && size == 4 &&
                bytes.copyOfRange(end + 10, end + 14).contentEquals(byteArrayOf(127, 0, 0, 1))) return true
            offset = end + 10 + size
        }
        return false
    }

    private fun JsonObject.objectValue(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.stringValue(key: String): String = get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

    private fun isIpLiteral(host: String): Boolean {
        if (host.contains(':')) return true
        val parts = host.split('.')
        return parts.size == 4 && parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }
    }

    private fun isSafeHostnameUrl(value: String): Boolean = runCatching {
        val uri = java.net.URI(value)
        uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && !isIpLiteral(uri.host)
    }.getOrDefault(false)

    private fun dnsQuery(host: String): ByteArray {
        val output = ArrayList<Byte>(64).apply {
            add(0x26.toByte()); add(0x41.toByte()); add(1.toByte()); add(0.toByte()); add(0.toByte()); add(1.toByte())
            add(0.toByte()); add(0.toByte()); add(0.toByte()); add(0.toByte()); add(0.toByte()); add(0.toByte())
            host.split('.').forEach { label ->
                require(label.isNotBlank() && label.length <= 63)
                add(label.length.toByte())
                label.toByteArray(Charsets.US_ASCII).forEach(::add)
            }
            add(0.toByte()); add(0.toByte()); add(1.toByte()); add(0.toByte()); add(1.toByte())
        }
        return ByteArray(output.size) { output[it] }
    }

    private fun restorePreferences(preferences: android.content.SharedPreferences, snapshot: Map<String, *>) {
        val editor = preferences.edit().clear()
        snapshot.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        check(editor.commit())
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
        private val failures = AtomicInteger(0)
        private val worker = Thread(::serve, "kclash-vpn-test-dns").apply { isDaemon = true; start() }

        private fun serve() {
            while (closed.get() == 0) {
                try {
                    val packet = DatagramPacket(ByteArray(4096), 4096)
                    socket.receive(packet)
                    val question = parseQuestion(packet.data, packet.length) ?: run { failures.incrementAndGet(); continue }
                    val isTarget = question.name.equals(allowedHost, true)
                    if (isTarget) matchedQueries.incrementAndGet() else blockedOtherQueries.incrementAndGet()
                    val response = responseFor(packet.data, question, isTarget)
                    if (isTarget && question.type == 1) matchedAResponses.incrementAndGet()
                    socket.send(DatagramPacket(response, response.size, packet.socketAddress))
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: java.net.SocketException) {
                    if (closed.get() == 0) failures.incrementAndGet()
                } catch (_: Throwable) {
                    failures.incrementAndGet()
                }
            }
        }

        private data class Question(val name: String, val type: Int, val end: Int)

        private fun parseQuestion(bytes: ByteArray, length: Int): Question? {
            if (length < 17 || (bytes[4].toInt() and 0xff) != 0 || (bytes[5].toInt() and 0xff) != 1) return null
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
                response[index++] = 0; response[index++] = 1
                response[index++] = 0; response[index++] = 1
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
                check(!worker.isAlive) { "VPN DNS responder thread did not stop" }
                check(failures.get() == 0) { "VPN DNS responder reported protocol/socket failures" }
            }
        }
    }
}
