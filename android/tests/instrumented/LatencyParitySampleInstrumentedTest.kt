package com.lonnnnnng.flclash.ui

import android.Manifest
import android.os.Bundle
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.google.gson.JsonParser
import com.lonnnnnng.flclash.ConnectionAcceptanceEntryPoint
import com.lonnnnnng.flclash.MainActivity
import com.lonnnnnng.flclash.data.readAuthorizedProxyProfile
import com.lonnnnnng.flclash.service.CoreRuntimeStatus
import com.lonnnnnng.flclash.service.YamlConfigCodec
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.security.MessageDigest

/** 作者 long：只在空库独立包采停止监听态的指定叶节点，固定参数且保留失败样本，不自动换节点凑成功。 */
class LatencyParitySampleInstrumentedTest {
    @get:Rule(order = 0) val notification = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    @Test fun stoppedCoreSamplesExactAuthorizedLeafAndRestoresEmptyStore() = runBlocking {
        val ins = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        check(args.getString("kclashLatencyParity") == "true")
        check(ins.targetContext.packageName == "com.lonnnnnng.flclash.motion")
        val bytes = readAuthorizedProxyProfile()
        val source = JsonParser.parseString(YamlConfigCodec.toJson(bytes.toString(Charsets.UTF_8))).asJsonObject
        val index = checkNotNull(args.getString("kclashLatencyLeafIndex")).toInt()
        val definition = source.getAsJsonArray("proxies")[index].asJsonObject
        val name = definition.get("name").asString
        val expectedName = checkNotNull(args.getString("kclashLatencyLeafSha256"))
        assertEquals(expectedName, sha(name.toByteArray()))
        assertTrue(source.getAsJsonObject("proxy-providers")?.size()?.let { it == 0 } != false)
        val url = "https://www.gstatic.com/generate_204"
        val entry = EntryPointAccessors.fromApplication(ins.targetContext.applicationContext, ConnectionAcceptanceEntryPoint::class.java)
        val repository = entry.profileRepository()
        val manager = entry.runtimeManager()
        repository.profilesLoaded.first { it }
        assertTrue(entry.database().profiles().getAll().isEmpty())
        assertNull(repository.currentProfileId.value)
        assertEquals(CoreRuntimeStatus.STOPPED, manager.state.value)
        val oldGeneral = entry.generalSettingsStore().read()
        val oldVpn = entry.vpnSettingsStore().read()
        var ownedId: Long? = null
        val samples = JSONArray()
        try {
            manager.setVpnEnabled(false).getOrThrow()
            manager.updateGeneralSettings(oldGeneral, oldGeneral.copy(testUrl = url, delayTestTimeout = 8000,
                generalOverrideKeys = emptySet(), checkCertificate = true)).getOrThrow()
            val profile = repository.addFileProfile("测速同条件临时配置", bytes)
            ownedId = profile.id
            manager.selectProfile(profile.id, repository::selectProfile)
            // 作者 long：停止态读取会真实加载核心，禁止启动代理监听/TUN，保持与Flutter SAFE_MODE同一测量模式。
            manager.testDelay(name, url, 8000).getOrThrow()
            val staged = JsonParser.parseString(YamlConfigCodec.toJson(entry.paths().configFile.readText())).asJsonObject
            assertEquals(source.get("unified-delay").asBoolean, staged.get("unified-delay").asBoolean)
            assertEquals(CoreRuntimeStatus.STOPPED, manager.state.value)
            repeat(5) { pass ->
                val started = System.currentTimeMillis()
                val result = checkNotNull(manager.testDelay(name, url, 8000).getOrThrow())
                assertEquals(url, result.url)
                assertEquals(expectedName, sha(result.name.toByteArray()))
                samples.put(JSONObject().put("index", pass).put("startedAtEpochMs", started)
                    .put("valueMs", result.value).put("elapsedMs", System.currentTimeMillis() - started))
                delay(2000)
            }
            ins.sendStatus(2, Bundle().apply { putString("kclash_latency_parity", JSONObject()
                .put("leafIndex", index).put("leafNameSha256", expectedName).put("configSha256", sha(bytes))
                .put("url", url).put("timeoutMs", 8000).put("unifiedDelay", staged.get("unified-delay").asBoolean)
                .put("runtime", manager.state.value.name).put("providerCount", 0).put("warmupExcluded", true)
                .put("samples", samples).toString()) })
        } finally {
            manager.stop().getOrThrow()
            ownedId?.let { repository.deleteProfile(it) }
            val current = entry.generalSettingsStore().read()
            if (current != oldGeneral) manager.updateGeneralSettings(current, oldGeneral).getOrThrow()
            manager.setVpnEnabled(oldVpn).getOrThrow()
            assertTrue(entry.database().profiles().getAll().isEmpty())
            assertNull(repository.currentProfileId.value)
            assertEquals(oldGeneral, entry.generalSettingsStore().read())
            assertEquals(oldVpn, entry.vpnSettingsStore().read())
            assertEquals(CoreRuntimeStatus.STOPPED, manager.state.value)
        }
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
