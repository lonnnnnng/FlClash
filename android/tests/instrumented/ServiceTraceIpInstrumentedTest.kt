package com.lonnnnnng.flclash.ui

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.lonnnnnng.flclash.ConnectionAcceptanceEntryPoint
import com.lonnnnnng.flclash.core.ServiceTarget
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
