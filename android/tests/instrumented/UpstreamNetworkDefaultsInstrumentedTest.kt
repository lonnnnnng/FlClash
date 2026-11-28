package com.lonnnnnng.flclash

import android.content.Context
import android.net.ProxyInfo
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.lonnnnnng.flclash.service.CoreRuntimeStatus
import com.lonnnnnng.flclash.service.GlobalDnsSettings
import com.lonnnnnng.flclash.service.NetworkSettings
import com.lonnnnnng.flclash.service.ProfileDnsOverrides
import com.lonnnnnng.flclash.service.SharedPreferencesGlobalDnsSettingsStore
import com.lonnnnnng.flclash.service.SharedPreferencesNetworkSettingsStore
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** 作者 long：只在空库隔离包验证旧默认的真实存储往返，不启动VPN或读取用户配置；结束恢复原键。 */
class UpstreamNetworkDefaultsInstrumentedTest {
    @Test fun legacyDefaultsPersistWithoutChangingInheritanceOrCustomEntries() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assertEquals("true", InstrumentationRegistry.getArguments().getString("kclashNetworkDefaultsAcceptance"))
        assertEquals("com.lonnnnnng.flclash.motion", context.packageName)
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, ConnectionAcceptanceEntryPoint::class.java)
        entry.profileRepository().profilesLoaded.first { it }
        assertTrue(entry.database().profiles().getAll().isEmpty())
        assertNull(entry.profileRepository().currentProfileId.value)
        assertEquals(CoreRuntimeStatus.STOPPED, entry.runtimeManager().state.value)
        val networkPrefs = context.getSharedPreferences("network_settings", Context.MODE_PRIVATE)
        val dnsPrefs = context.getSharedPreferences("global_dns", Context.MODE_PRIVATE)
        val networkSnapshot = networkPrefs.all.toMap()
        val dnsSnapshot = dnsPrefs.all.toMap()
        val oldNetwork = networkPrefs.getString("settings", null)
        val oldDns = dnsPrefs.getString("overrides", null)
        var failure: Throwable? = null
        try {
            val legacy = NetworkSettings(bypassDomain = listOf("172.2*") + (1..127).map { "custom$it.invalid" })
            val raw = Gson().toJson(legacy)
            assertTrue(networkPrefs.edit().putString("settings", raw).commit())
            val networkStore = SharedPreferencesNetworkSettingsStore(context)
            val corrected = networkStore.read()
            assertEquals(137, corrected.bypassDomain.size)
            assertFalse("172.2*" in corrected.bypassDomain)
            assertTrue((20..29).all { "172.$it.*" in corrected.bypassDomain })
            assertTrue((1..127).all { "custom$it.invalid" in corrected.bypassDomain })
            assertEquals(raw, networkPrefs.getString("settings", null))
            networkStore.write(corrected)
            assertEquals(corrected, SharedPreferencesNetworkSettingsStore(context).read())
            val proxy = ProxyInfo.buildDirectProxy("127.0.0.1", 7890, corrected.bypassDomain)
            assertEquals(corrected.bypassDomain.toSet(), proxy.exclusionList.toSet())
            assertFalse(networkPrefs.getString("settings", null)!!.contains("172.2*"))

            val legacyDns = """{"fake-ip-filter":["custom.invalid","dns.msftnsci.com","dns.msftncsi.com","www.msftnsci.com","custom.invalid"],"nameserver":["dns.msftnsci.com"]}"""
            assertTrue(dnsPrefs.edit().putString("overrides", legacyDns).commit())
            val dnsStore = SharedPreferencesGlobalDnsSettingsStore(context)
            val dns = dnsStore.read()
            assertEquals(listOf("custom.invalid", "dns.msftncsi.com", "www.msftncsi.com", "custom.invalid"), dns.fakeIpFilter)
            assertEquals(listOf("dns.msftnsci.com"), dns.nameserver)
            assertEquals(legacyDns, dnsPrefs.getString("overrides", null))
            dnsStore.write(dns)
            assertEquals(dns, SharedPreferencesGlobalDnsSettingsStore(context).read())
            assertFalse(JsonParser.parseString(dnsPrefs.getString("overrides", null)).asJsonObject
                .getAsJsonArray("fake-ip-filter").any { it.asString.contains("msftnsci") })
            dnsStore.write(ProfileDnsOverrides(fakeIpFilter = emptyList()))
            assertEquals(emptyList<String>(), SharedPreferencesGlobalDnsSettingsStore(context).read().fakeIpFilter)
            dnsStore.write(ProfileDnsOverrides())
            assertNull(SharedPreferencesGlobalDnsSettingsStore(context).read().fakeIpFilter)
            dnsStore.write(ProfileDnsOverrides(fakeIpFilter = GlobalDnsSettings.defaultFakeIpFilter))
            assertEquals(GlobalDnsSettings.defaultFakeIpFilter, SharedPreferencesGlobalDnsSettingsStore(context).read().fakeIpFilter)
        } catch (caught: Throwable) {
            failure = caught
            throw caught
        } finally {
            try {
                // 作者 long：只归还本测试修改的两个键，不能清空偏好文件或用默认值替代原先的缺失键。
                assertTrue(networkPrefs.edit().putString("settings", oldNetwork).commit())
                assertTrue(dnsPrefs.edit().putString("overrides", oldDns).commit())
                assertEquals(networkSnapshot, networkPrefs.all)
                assertEquals(dnsSnapshot, dnsPrefs.all)
                assertTrue(entry.database().profiles().getAll().isEmpty())
                assertNull(entry.profileRepository().currentProfileId.value)
                assertEquals(CoreRuntimeStatus.STOPPED, entry.runtimeManager().state.value)
            } catch (cleanup: Throwable) {
                if (failure != null) failure.addSuppressed(cleanup) else throw cleanup
            }
        }
        instrumentation.sendStatus(2, Bundle().apply {
            putString("kclash_network_defaults_verified", "real-SharedPreferences;max-137-roundtrip;Android-ProxyInfo;DNS-null-empty-custom;exact-keys-restored;profiles-empty;STOPPED")
        })
    }
}
