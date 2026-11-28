package com.lonnnnnng.flclash.service

internal val private172Twenties = (20..29).map { "172.$it.*" }

internal fun correctLegacyBypassDomains(values: List<String>): List<String> = replaceFormerDefaults(
    values, mapOf("172.2*" to private172Twenties),
)

internal fun correctLegacyNcsiHosts(values: List<String>): List<String> = replaceFormerDefaults(
    values, mapOf("dns.msftnsci.com" to listOf("dns.msftncsi.com"), "www.msftnsci.com" to listOf("www.msftncsi.com")),
)

private fun replaceFormerDefaults(values: List<String>, replacements: Map<String, List<String>>): List<String> {
    if (values.none(replacements::containsKey)) return values
    // 作者 long：只替换旧默认的精确条目；已存在的新值留在原位，用户其他条目和重复项不重新排序。
    val present = values.toMutableSet()
    return buildList {
        values.forEach { value ->
            val corrected = replacements[value]
            if (corrected == null) add(value)
            else corrected.forEach { if (present.add(it)) add(it) }
        }
    }
}
