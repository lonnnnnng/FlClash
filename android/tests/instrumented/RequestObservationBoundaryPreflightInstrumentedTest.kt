package com.lonnnnnng.flclash.ui

import android.net.VpnService
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonObject
import com.lonnnnnng.flclash.ConnectionAcceptanceEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.security.MessageDigest

/** 作者 long：真机诊断前只核当前授权Profile身份与运行门禁，不启动服务也不把正文写进验收日志。 */
class RequestObservationBoundaryPreflightInstrumentedTest {
    @Test fun currentRuntimeAndAuthorizedProfileCanSupportLiveBoundaryChecks() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("kclashRequestObservationPreflight") == "true")
        val context = instrumentation.targetContext.applicationContext
        assertEquals("只允许隔离验收包", "com.lonnnnnng.flclash.motion", context.packageName)
        val authorizedYamlSha = checkNotNull(args.getString("kclashAuthorizedYamlSha256"))
        require(authorizedYamlSha.matches(Regex("[0-9a-f]{64}")))
        val authorizedSourceSha = checkNotNull(args.getString("kclashAuthorizedSourceSha256"))
        require(authorizedSourceSha.matches(Regex("[0-9a-f]{64}")))

        val entry = EntryPointAccessors.fromApplication(context, ConnectionAcceptanceEntryPoint::class.java)
        entry.profileRepository().profilesLoaded.first { it }
        val rows = entry.database().profiles().getAll()
        val selectedId = entry.profileRepository().currentProfileId.value
        val active = rows.firstOrNull { it.id == selectedId } ?: rows.firstOrNull()
        val localFileMatches = active?.takeIf { it.type == com.lonnnnnng.flclash.data.ProfileType.FILE }?.let { row ->
            val file = entry.profileRepository().profileFile(row.id)
            file.isFile && sha256(file.readBytes()) == authorizedYamlSha
        } ?: false
        val authorizedUrlMatches = active?.takeIf { it.type == com.lonnnnnng.flclash.data.ProfileType.URL }?.let { row ->
            sha256(row.url.toByteArray()) == authorizedSourceSha
        } ?: false
        val manager = entry.runtimeManager()
        val report = JsonObject().apply {
            addProperty("package", context.packageName)
            addProperty("profileCount", rows.size)
            addProperty("selectedProfilePresent", selectedId != null && rows.any { it.id == selectedId })
            addProperty("activeProfileType", active?.type?.name ?: "NONE")
            addProperty("activeFileMatchesAuthorizedYaml", localFileMatches)
            addProperty("activeUrlMatchesAuthorizedSource", authorizedUrlMatches)
            addProperty("runtimeStatus", manager.state.value.name)
            addProperty("vpnPermissionGranted", VpnService.prepare(context) == null)
            addProperty("vpnDesiredEnabled", entry.vpnSettingsStore().read())
            addProperty("coreStagedConfigExists", entry.paths().configFile.isFile)
            entry.paths().configFile.takeIf { it.isFile }?.let { file ->
                addProperty("stagedConfigSha256", sha256(file.readBytes()))
            }
        }
        instrumentation.sendStatus(2, Bundle().apply { putString("kclash_request_observation_preflight", report.toString()) })
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}
