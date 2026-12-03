package com.lonnnnnng.flclash.ui

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.lonnnnnng.flclash.ConnectionAcceptanceEntryPoint
import com.lonnnnnng.flclash.core.ServiceTarget
import com.lonnnnnng.flclash.core.CoreOutboundMode
import com.lonnnnnng.flclash.data.readAuthorizedProxyProfile
import com.lonnnnnng.flclash.data.isPublicIpLiteral
import com.lonnnnnng.flclash.service.CoreRuntimeStatus
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

/** 作者 long：只在空库停止态记录服务真实响应，地址仅保存摘要，外网失败不得伪装字段实网通过。 */
class ServiceTraceIpInstrumentedTest {
    @Test fun chatGptReportsPublicIpThroughAuthorizedLeaf() = runBlocking {
        val ins = InstrumentationRegistry.getInstrumentation()
        require(InstrumentationRegistry.getArguments().getString("kclashRoutedServiceIp") == "true")
        require(ins.targetContext.packageName == "com.lonnnnnng.flclash.motion")
        val entry = EntryPointAccessors.fromApplication(ins.targetContext.applicationContext, ConnectionAcceptanceEntryPoint::class.java)
        val repo = entry.profileRepository()
        repo.profilesLoaded.first { it }
        val manager = entry.runtimeManager()
        assertTrue(entry.database().profiles().getAll().isEmpty())
        assertNull(repo.currentProfileId.value)
        assertEquals(CoreRuntimeStatus.STOPPED, manager.state.value)
        val bytes = readAuthorizedProxyProfile()
        val oldVpn = entry.vpnSettingsStore().read()
        val config = entry.paths().configFile
        val oldConfig = config.takeIf { it.isFile }?.readBytes()
        val profile = repo.addFileProfile("服务出口验收", bytes)
        try {
            repo.selectProfile(profile.id)
            manager.setVpnEnabled(false).getOrThrow()
            androidx.test.core.app.ActivityScenario.launch(VisualMotionTestActivity::class.java).use {
                manager.startProxy().getOrThrow()
                val core = entry.coreBridge()
                val groups = core.getProxyGroups().groups
                val leaves = groups.single { it.name == "GLOBAL" }.all.filter { name ->
                    name !in setOf("DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE") && groups.none { it.name == name }
                }
                require(leaves.isNotEmpty())
                // 作者 long：仅覆盖本次隔离内核的内存路由；逐个节点保留失败并核对服务本身返回的地址。
                core.updateMode(CoreOutboundMode.GLOBAL)
                var verified = false
                for ((index, node) in leaves.withIndex()) {
                    core.changeProxy("GLOBAL", node)
                    var result: com.lonnnnnng.flclash.core.CoreServiceCheck? = null
                    for (attempt in 1..3) {
                        kotlinx.coroutines.delay(1_500)
                        try {
                            result = manager.checkServices(listOf(ServiceTarget.CHATGPT)).single()
                            break
                        } catch (_: com.lonnnnnng.flclash.service.ServiceRouteChangedException) {
                            ins.sendStatus(2, Bundle().apply { putString("kclash_route_change", "index=$index attempt=$attempt") })
                        }
                    }
                    if (result == null) continue
                    val observed = result.ip?.let(::isPublicIpLiteral) == true
                    val routed = result.hits.any { it.exit == node } || node in result.chains
                    ins.sendStatus(2, Bundle().apply { putString("kclash_routed_service",
                        "index=$index status=${result.status.wire} publicIp=$observed selectedLeafHit=$routed") })
                    if (routed && observed) { verified = true; break }
                }
                assertTrue("授权叶节点中尚未观察到 ChatGPT 返回的公网地址", verified)
            }
        } finally {
            manager.stop().getOrThrow()
            manager.setVpnEnabled(oldVpn).getOrThrow()
            repo.deleteProfile(profile.id)
            repo.selectProfile(null)
            if (oldConfig != null) config.writeBytes(oldConfig) else if (config.exists()) check(config.delete())
            assertTrue(entry.database().profiles().getAll().isEmpty())
            assertEquals(CoreRuntimeStatus.STOPPED, manager.state.value)
        }
    }
    @Test fun stoppedDirectServiceTraceReportsObservedIpWithoutMutatingProfiles() = runBlocking {
        val ins = InstrumentationRegistry.getInstrumentation()
        check(InstrumentationRegistry.getArguments().getString("kclashServiceTraceIp") == "true")
        check(ins.targetContext.packageName == "com.lonnnnnng.flclash.motion")
        val entry = EntryPointAccessors.fromApplication(ins.targetContext.applicationContext, ConnectionAcceptanceEntryPoint::class.java)
        entry.profileRepository().profilesLoaded.first { it }
        assertTrue(entry.database().profiles().getAll().isEmpty())
        val manager = entry.runtimeManager()
        assertEquals(CoreRuntimeStatus.STOPPED, manager.state.value)
        val rows = manager.checkServices(listOf(ServiceTarget.CLAUDE, ServiceTarget.CHATGPT))
        val values = JSONArray()
        rows.forEach { row ->
            row.ip?.let { assertTrue(isPublicIpLiteral(it)) }
            values.put(JSONObject().put("target", row.target.id).put("status", row.status.wire)
                .put("hasServiceIp", row.ip != null).put("ipSha256", row.ip?.let { ip ->
                    MessageDigest.getInstance("SHA-256").digest(ip.toByteArray()).joinToString("") { "%02x".format(it) }
                }).put("region", row.region).put("checkedAt", row.checkedAt))
        }
        ins.sendStatus(2, Bundle().apply { putString("kclash_service_trace_ip", values.toString()) })
        assertTrue(entry.database().profiles().getAll().isEmpty())
        assertNull(entry.profileRepository().currentProfileId.value)
        assertEquals(CoreRuntimeStatus.STOPPED, manager.state.value)
    }
}
