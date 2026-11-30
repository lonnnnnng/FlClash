package com.lonnnnnng.flclash.ui

import android.os.Bundle
import androidx.compose.runtime.saveable.Saver
import com.lonnnnnng.flclash.core.CoreConnection
import com.lonnnnnng.flclash.core.CoreConnectionMetadata

// 作者 long：只保存一条已打开详情的快照，不保存整个连接列表；字段显式写入 Bundle，避免依赖反射和 Release 混淆后的字段名。
internal val ConnectionDetailSaver = Saver<CoreConnection?, Bundle>(
    save = { connection ->
        connection?.let {
            Bundle().apply {
                putString("id", it.id)
                putLong("upload", it.upload)
                putLong("download", it.download)
                putString("start", it.start)
                putStringArrayList("chains", ArrayList(it.chains))
                putString("rule", it.rule)
                putString("rulePayload", it.rulePayload)
                putBoolean("closed", it.closed)
                putBoolean("failed", it.failed)
                putString("failureCategory", it.failureCategory)
                putString("attemptedTarget", it.attemptedTarget)
                it.observation?.let { observation ->
                    putString("observation", org.json.JSONObject().apply {
                        observation.rule?.let { rule -> put("rule", org.json.JSONObject().put("generation", rule.generation)
                            .put("scope", rule.scope).put("index", rule.index)) }
                        put("dnsOmitted", observation.dnsOmitted)
                        put("dns", org.json.JSONArray().apply {
                            observation.dns.forEach { lookup -> put(org.json.JSONObject().put("domain", lookup.domain)
                                .put("type", lookup.type).put("initiator", lookup.initiator).put("status", lookup.status)
                                .put("cached", lookup.cached).put("addresses", org.json.JSONArray(lookup.addresses))) }
                        })
                    }.toString())
                }
                with(it.metadata) {
                    putString("network", network)
                    putString("sourceIp", sourceIp)
                    putString("sourcePort", sourcePort)
                    putString("destinationIp", destinationIp)
                    putString("destinationPort", destinationPort)
                    putString("host", host)
                    putString("process", process)
                    putString("processPath", processPath)
                    putString("remoteDestination", remoteDestination)
                    putLong("uid", uid)
                    putString("specialProxy", specialProxy)
                    putString("specialRules", specialRules)
                    putStringArrayList("sourceGeoIp", ArrayList(sourceGeoIp))
                    putStringArrayList("destinationGeoIp", ArrayList(destinationGeoIp))
                    putString("sourceIpAsn", sourceIpAsn)
                    putString("destinationIpAsn", destinationIpAsn)
                    putString("dnsMode", dnsMode)
                }
            }
        }
    },
    restore = { saved ->
        CoreConnection(
            id = saved.getString("id").orEmpty(),
            upload = saved.getLong("upload"),
            download = saved.getLong("download"),
            start = saved.getString("start").orEmpty(),
            chains = saved.getStringArrayList("chains").orEmpty(),
            rule = saved.getString("rule").orEmpty(),
            rulePayload = saved.getString("rulePayload").orEmpty(),
            closed = saved.getBoolean("closed"),
            failed = saved.getBoolean("failed"),
            failureCategory = saved.getString("failureCategory").orEmpty(),
            attemptedTarget = saved.getString("attemptedTarget").orEmpty(),
            observation = saved.getString("observation")?.let { encoded -> runCatching {
                val value = org.json.JSONObject(encoded)
                val rule = value.optJSONObject("rule")?.let { position ->
                    com.lonnnnnng.flclash.core.CoreRulePosition(position.getLong("generation"), position.getString("scope"), position.getInt("index"))
                }
                val dns = value.optJSONArray("dns")?.let { rows -> (0 until rows.length()).mapNotNull { index ->
                    rows.optJSONObject(index)?.let { row -> com.lonnnnnng.flclash.core.CoreRequestDnsLookup(
                        row.optString("domain"), row.optString("type"), row.optString("initiator"), row.optString("status"),
                        row.optBoolean("cached"), row.optJSONArray("addresses")?.let { addresses -> (0 until addresses.length()).map { addresses.optString(it) } }.orEmpty(),
                    ) }
                } }.orEmpty()
                com.lonnnnnng.flclash.core.CoreRequestObservation(rule, dns, value.optInt("dnsOmitted").coerceAtLeast(0))
            }.getOrNull() },
            metadata = CoreConnectionMetadata(
                network = saved.getString("network").orEmpty(),
                sourceIp = saved.getString("sourceIp").orEmpty(),
                sourcePort = saved.getString("sourcePort").orEmpty(),
                destinationIp = saved.getString("destinationIp").orEmpty(),
                destinationPort = saved.getString("destinationPort").orEmpty(),
                host = saved.getString("host").orEmpty(),
                process = saved.getString("process").orEmpty(),
                processPath = saved.getString("processPath").orEmpty(),
                remoteDestination = saved.getString("remoteDestination").orEmpty(),
                uid = saved.getLong("uid"),
                specialProxy = saved.getString("specialProxy").orEmpty(),
                specialRules = saved.getString("specialRules").orEmpty(),
                sourceGeoIp = saved.getStringArrayList("sourceGeoIp").orEmpty(),
                destinationGeoIp = saved.getStringArrayList("destinationGeoIp").orEmpty(),
                sourceIpAsn = saved.getString("sourceIpAsn").orEmpty(),
                destinationIpAsn = saved.getString("destinationIpAsn").orEmpty(),
                dnsMode = saved.getString("dnsMode").orEmpty(),
            ),
        )
    },
)
