package com.lonnnnnng.flclash.core

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonParser
import java.util.UUID
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import org.json.JSONArray
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class CoreOutboundMode(val wireValue: String) {
    RULE("rule"),
    GLOBAL("global"),
    DIRECT("direct");

    companion object {
        internal fun fromWire(value: String?): CoreOutboundMode = when (value?.trim()?.lowercase()) {
            "rule" -> RULE
            "global" -> GLOBAL
            "direct" -> DIRECT
            else -> throw CoreBridgeException("invalid_outbound_mode", "核心返回了未知的代理模式")
        }
    }
}

data class CoreGeneralConfigUpdate(
    val mixedPort: Int? = null,
    val findProcessMode: String? = null,
    val logLevel: String? = null,
    val ipv6: Boolean? = null,
    val tcpConcurrent: Boolean? = null,
    val unifiedDelay: Boolean? = null,
    val externalController: String? = null,
    val secret: String? = null,
    val authentication: List<String>? = null,
    val testUrl: String? = null,
    val delayTestTimeoutMs: Long? = null,
    val skipCertVerify: Boolean? = null,
) {
    fun hasValues() = mixedPort != null || findProcessMode != null || logLevel != null || ipv6 != null ||
        tcpConcurrent != null || unifiedDelay != null || externalController != null || secret != null ||
        authentication != null || testUrl != null || delayTestTimeoutMs != null || skipCertVerify != null
}

/**
 * 作者 long：把 Go 核心的 JSON method/event 协议收敛成可等待的 Kotlin API，
 * 这样服务层不会在页面或生命周期代码里拼接原始方法名，也不会把错误响应误当成成功。
 */
class CoreBridge {
    /**
     * 作者 long：Go 回调线程不能等待 Compose 或服务层消费事件，因此使用固定容量并显式保持挂起策略，
     * 再通过非阻塞 tryEmit 在缓冲满时丢弃最新事件；这样返回值可以准确统计丢弃数量。
     */
    private val mutableEvents = MutableSharedFlow<CoreEvent>(
        replay = 0,
        extraBufferCapacity = EVENT_BUFFER_SIZE,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    private val mutableEventFlowStats = MutableStateFlow(CoreEventFlowStats())

    /**
     * 作者 long：核心事件从 gomobile 回调线程进入共享流，页面只订阅领域事件，
     * 避免把 JSON 解码和回调线程边界泄露到 ViewModel 或 Compose。
     */
    val events: SharedFlow<CoreEvent> = mutableEvents.asSharedFlow()

    val eventFlowStats: StateFlow<CoreEventFlowStats> = mutableEventFlowStats.asStateFlow()

    suspend fun initialize(homeDir: String, sdkVersion: Int) {
        val response = invoke(
            method = "initClash",
            arguments = JSONObject()
                .put("home-dir", homeDir)
                .put("version", sdkVersion),
        )
        if (!response.optBoolean("result", false)) {
            throw CoreBridgeException("core_init_failed", "Mihomo 核心初始化失败")
        }
    }

    suspend fun validateConfig(path: String) {
        val response = invoke("validateConfig", path)
        parseMessageResult(response.optString("result", ""), "invalid_config")
    }

    suspend fun compileRuleSet(name: String): RuleSetInfo {
        val result = invoke("compileRuleSet", JSONObject().put("name", name).put("url", "")).getJSONObject("result")
        return RuleSetInfo(result.getString("behavior"), result.getString("format"))
    }

    suspend fun dumpRuleSet(path: String): String = invoke("dumpRuleSet", path).getString("result")

    suspend fun validateFilters(filters: List<String>): List<String> {
        // 作者 long：只编译表达式，不读取或修改当前配置，停止态也可检查策略组草稿。
        val result = invoke("validateFilters", JSONArray(filters)).optJSONArray("result")
            ?: throw CoreBridgeException("invalid_filter_result", "核心未返回过滤表达式校验结果")
        if (result.length() != filters.size) throw CoreBridgeException("invalid_filter_result", "核心过滤表达式校验结果不完整")
        return List(result.length()) { result.getString(it) }
    }

    suspend fun validateProxies(definitions: List<JsonObject>): List<String> {
        // 作者 long：复用 Go 协议解析器校验单节点，不为草稿切换或启动当前配置。
        val values = invoke("validateProxies", JSONArray().apply { definitions.forEach { put(JSONObject(it.toString())) } }).getJSONArray("result")
        check(values.length() == definitions.size) { "核心节点校验结果不完整" }
        return List(values.length()) { values.getString(it) }
    }

    suspend fun encodeShareLinks(definitions: List<JsonObject>): List<String> {
        val values = invoke("encodeShareLinks", JSONArray().apply { definitions.forEach { put(JSONObject(it.toString())) } }).getJSONArray("result")
        check(values.length() == definitions.size) { "核心分享链接结果不完整" }
        return List(values.length()) { values.getString(it) }
    }

    suspend fun decodeShareLinks(links: List<String>): List<List<JsonObject>> {
        val values = invoke("decodeShareLinks", JSONArray(links)).getJSONArray("result")
        check(values.length() == links.size) { "核心分享链接结果不完整" }
        return List(values.length()) { index -> values.getJSONArray(index).let { rows ->
            List(rows.length()) { JsonParser.parseString(rows.getJSONObject(it).toString()).asJsonObject }
        } }
    }

    suspend fun getProxyDefinition(name: String): JsonObject? = invoke("getProxyDefinition", name).optJSONObject("result")
        ?.let { JsonParser.parseString(it.toString()).asJsonObject }

    suspend fun decryptConfig(path: String, ageSecretKey: String): String {
        // 作者 long：解密是无核心生命周期副作用的文件转换，复用现有 Go method，不启动或重载 Mihomo。
        val response = invoke("decryptConfig", JSONObject().put("path", path).put("age-secret-key", ageSecretKey))
        return response.get("result") as? String
            ?: throw CoreBridgeException("invalid_decrypt_result", "核心未返回解密配置")
    }

    suspend fun setupConfig(
        selectedMap: Map<String, String> = emptyMap(),
        testUrl: String = DEFAULT_TEST_URL,
        skipCertVerify: Boolean = false,
        testTimeoutMs: Long = DEFAULT_DELAY_TIMEOUT_MS,
    ) {
        val selected = JSONObject()
        selectedMap.forEach { (group, proxy) -> selected.put(group, proxy) }
        val response = invoke(
            method = "setupConfig",
            arguments = JSONObject()
                .put("selected-map", selected)
                .put("test-url", testUrl)
                // 作者 long：自动健康检查和手动测速共用常规设置的毫秒期限，配置重建时一起提交。
                .put("test-timeout", testTimeoutMs)
                .put("skip-cert-verify", skipCertVerify),
        )
        parseMessageResult(response.optString("result", ""), "apply_config_failed")
    }

    suspend fun getConfiguredMode(path: String): CoreOutboundMode {
        val raw = invoke("getConfig", path).optJSONObject("result")
            ?: throw CoreBridgeException("invalid_core_config", "核心配置响应缺少配置对象")
        return CoreOutboundMode.fromWire(raw.optString("mode", "rule"))
    }

    suspend fun updateMode(mode: CoreOutboundMode) {
        val response = invoke(
            method = "updateConfig",
            arguments = JSONObject().put("mode", mode.wireValue),
        )
        parseMessageResult(response.optString("result", ""), "update_mode_failed")
    }

    suspend fun getLanConfig(path: String? = null): CoreLanConfig = parseLanConfig(
        invoke(if (path == null) "getLanConfig" else "getConfig", path ?: JSONObject())
            .optJSONObject("result")?.let { JsonParser.parseString(it.toString()).asJsonObject },
    )

    internal fun parseLanConfig(raw: JsonObject?): CoreLanConfig {
        requireNotNull(raw) { "核心未返回局域网配置" }
        val allow = raw.get("allow-lan")
        val port = raw.get("mixed-port")
        require(allow != null && allow.isJsonPrimitive && allow.asJsonPrimitive.isBoolean) { "局域网开关无效" }
        require(port != null && port.isJsonPrimitive && port.asJsonPrimitive.isNumber) { "代理端口无效" }
        val number = port.asBigDecimal.intValueExact()
        require(number in 0..65535) { "代理端口超出范围" }
        return CoreLanConfig(allow.asBoolean, number)
    }

    suspend fun updateAllowLan(value: Boolean) {
        parseMessageResult(invoke("updateConfig", JSONObject().put("allow-lan", value)).optString("result", ""), "update_lan_failed")
    }

    suspend fun updateGeoSettings(autoUpdate: Boolean, intervalHours: Int, urls: Map<String, String>) {
        val arguments = JSONObject().put("geo-auto-update", autoUpdate).put("geo-update-interval", intervalHours)
            .put("geox-url", JSONObject().apply { urls.forEach { (type, url) -> put(type, url) } })
        parseMessageResult(invoke("updateConfig", arguments).optString("result", ""), "update_geo_settings_failed")
    }

    suspend fun updateGeoData(type: String) {
        // 作者 long：空响应只表示下载已受理，最终结果由 geoUpdate 事件确认。
        parseMessageResult(invoke("updateGeoData", type).optString("result", ""), "update_geo_failed")
    }

    suspend fun getProxyGroups(): ProxyGroupsSnapshot {
        val response = invoke("getProxies", JSONObject())
        return parseProxyGroupsResponse(response.optJSONObject("result"))
    }

    suspend fun changeProxy(groupName: String, proxyName: String): Boolean {
        val response = invoke(
            method = "changeProxy",
            arguments = JSONObject()
                .put("group-name", groupName)
                .put("proxy-name", proxyName),
        )
        return parseChangeProxyResponse(response.optJSONObject("result"))
    }

    /**
     * 作者 long：测速使用核心当前已应用的代理名称和代理组测试地址，
     * 返回空值时表示核心没有拿到并发槽位，不能把它伪装成节点失败。
     */
    suspend fun testDelay(
        proxyName: String,
        testUrl: String = DEFAULT_TEST_URL,
        timeoutMs: Long = DEFAULT_DELAY_TIMEOUT_MS,
    ): ProxyDelay? {
        val response = invoke(
            method = "asyncTestDelay",
            arguments = JSONObject()
                .put("proxy-name", proxyName)
                .put("test-url", testUrl)
                .put("timeout", timeoutMs),
        )
        return parseDelayResponse(response.optJSONObject("result"))
    }

    suspend fun probe(
        url: String,
        proxyName: String = "",
        timeoutMs: Long = DEFAULT_PROBE_TIMEOUT_MS,
    ): CoreProbeResult? {
        require(url.startsWith("http://") || url.startsWith("https://")) {
            "真实请求诊断只支持 HTTP/HTTPS 地址"
        }
        val response = invoke(
            method = "probe",
            arguments = JSONObject()
                .put("url", url)
                .put("proxy-name", proxyName)
                .put("headers", JSONObject())
                .put("timeout", timeoutMs)
                // 作者 long：诊断只需要状态、延迟和路由归因，不读取订阅响应正文，避免把配置内容带入 UI 或日志。
                .put("max-body", 0),
        )
        return parseProbeResponse(response.optJSONObject("result"))
    }

    suspend fun checkServices(targets: List<ServiceTarget>, direct: Boolean, timeoutMs: Long): List<CoreServiceCheck> {
        require(targets.isNotEmpty() && targets.distinct().size == targets.size) { "请选择检测服务" }
        val result = invoke("serviceCheck", JSONObject().put("names", JSONArray(targets.map { it.id }))
            .put("proxy-name", if (direct) "DIRECT" else "").put("timeout", timeoutMs)).optJSONArray("result")
        return parseServiceChecks(result?.let { JsonParser.parseString(it.toString()).asJsonArray }, targets)
    }

    internal fun parseServiceChecks(raw: com.google.gson.JsonArray?, requested: List<ServiceTarget>): List<CoreServiceCheck> {
        requireNotNull(raw) { "核心未返回服务检测结果" }
        val results = raw.map { element ->
            require(element.isJsonObject) { "服务检测结果格式无效" }
            val item = element.asJsonObject
            fun text(key: String): String = item.get(key)?.also {
                require(it.isJsonPrimitive && it.asJsonPrimitive.isString) { "服务检测字段无效" }
            }?.asString.orEmpty()
            fun number(key: String, required: Boolean = true): Long {
                val value = item.get(key)
                if (value == null && !required) return 0L
                require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isNumber) { "服务检测版本或时间无效" }
                return value.asBigDecimal.longValueExact().also { require(it >= 0L) }
            }
            val target = ServiceTarget.entries.firstOrNull { it.id == text("name") }
            require(target != null && target in requested) { "核心返回了未请求的服务" }
            val status = ServiceStatus.entries.firstOrNull { it.wire == text("status") } ?: ServiceStatus.FAILED
            val chains = item.get("chains")?.takeUnless { it.isJsonNull }?.let { value ->
                require(value.isJsonArray) { "服务代理链格式无效" }
                value.asJsonArray.map { require(it.isJsonPrimitive && it.asJsonPrimitive.isString); it.asString }
            }.orEmpty()
            CoreServiceCheck(target, status, number("delay", false).takeIf { it > 0L },
                text("region").takeIf(String::isNotBlank), chains, number("checked-at"),
                CoreRouteStamp(number("core-epoch"), number("route-version")), parseRouteHits(item.get("hits")),
                text("ip").takeIf(String::isNotBlank))
        }
        // 作者 long：遗漏或重复项不能当作整批成功，否则页面会把上一次结果保留下来冒充本次检测。
        require(results.map { it.target }.toSet() == requested.toSet() && results.size == requested.size) { "服务检测结果不完整" }
        return requested.map { target -> results.single { it.target == target } }
    }

    private fun parseRouteHits(raw: com.google.gson.JsonElement?): List<CoreRouteHit> = runCatching {
        require(raw != null && raw.isJsonArray)
        raw.asJsonArray.map { element ->
            require(element.isJsonObject)
            val item = element.asJsonObject
            fun text(key: String, optional: Boolean = false): String {
                val value = item.get(key)
                if (value == null && optional) return ""
                require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString)
                return value.asString
            }
            CoreRouteHit(text("host"), text("proxy", true), text("exit")).also { require(it.reusable) }
        }
        // 作者 long：任一命中损坏就放弃整项复用，仍允许显示本次服务检测结果。
    }.getOrDefault(emptyList())

    suspend fun checkRoutes(routes: List<List<CoreRouteHit>>): CoreRouteCheck {
        val rows = JSONArray()
        routes.forEach { hits ->
            require(hits.isNotEmpty() && hits.all { it.reusable })
            rows.put(JSONArray().apply { hits.forEach { hit ->
                put(JSONObject().put("host", hit.host).put("proxy", hit.proxy).put("exit", hit.exit))
            } })
        }
        val result = invoke("checkRoutes", JSONObject().put("routes", rows)).optJSONObject("result")
        return parseRouteCheck(result?.let { JsonParser.parseString(it.toString()).asJsonObject }, routes.size)
    }

    internal fun parseRouteCheck(result: JsonObject?, count: Int): CoreRouteCheck {
        requireNotNull(result) { "核心未返回路由核验" }
        fun number(key: String): Long {
            val value = result.get(key)
            require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isNumber)
            return value.asBigDecimal.longValueExact().also { require(it >= 0L) }
        }
        val held = result.get("held")
        require(held != null && held.isJsonArray && held.asJsonArray.size() == count) { "路由核验结果不完整" }
        return CoreRouteCheck(CoreRouteStamp(number("core-epoch"), number("route-version")), held.asJsonArray.map {
            require(it.isJsonPrimitive && it.asJsonPrimitive.isBoolean) { "路由核验结果无效" }
            it.asBoolean
        })
    }

    suspend fun providerCounts(): CoreProviderCounts {
        val result = invoke("getExternalProviders", JSONObject()).optJSONArray("result")
        return parseProviderCounts(result?.let { JsonParser.parseString(it.toString()).asJsonArray })
    }

    suspend fun externalProviders(): List<CoreExternalProvider> {
        val raw = invoke("getExternalProviders", JSONObject()).optJSONArray("result")
        return parseExternalProviders(raw?.let { JsonParser.parseString(it.toString()).asJsonArray })
    }

    suspend fun updateExternalProvider(name: String, stamp: CoreRouteStamp) {
        require(name.isNotBlank())
        val result = invoke("updateExternalProviderScoped", JSONObject().put("name", name).put("core-epoch", stamp.epoch)
            .put("route-version", stamp.version)).get("result")
        // 作者 long：消息协议只有空字符串代表成功，缺失或错误类型不能被 optString 当成成功吞掉。
        check(result is String)
        parseMessageResult(result, "provider_update_error")
    }

    private fun providerScope(name: String, stamp: CoreRouteStamp) = JSONObject().put("name", name)
        .put("core-epoch", stamp.epoch).put("route-version", stamp.version)

    suspend fun readExternalProvider(name: String, stamp: CoreRouteStamp): CoreProviderDocument {
        val result = invoke("readExternalProviderScoped", providerScope(name, stamp)).getJSONObject("result")
        return parseProviderDocument(JsonParser.parseString(result.toString()).asJsonObject).also { require(it.name == name) }
    }

    suspend fun sideLoadExternalProvider(name: String, content: String, digest: String, stamp: CoreRouteStamp) {
        require(content.toByteArray(Charsets.UTF_8).size <= 8 * 1024 * 1024 && '\u0000' !in content)
        val result = invoke("sideLoadExternalProviderScoped", providerScope(name, stamp).put("data", content).put("digest", digest)).get("result")
        check(result is String)
        parseMessageResult(result, "provider_content_error")
    }

    suspend fun updateExternalProviders(names: List<String>, stamp: CoreRouteStamp): List<CoreProviderUpdateResult> {
        require(names.isNotEmpty() && names.distinct().size == names.size)
        val result = invoke("updateExternalProvidersScoped", providerScope("", stamp).put("names", JSONArray(names))).getJSONArray("result")
        return parseProviderUpdateResults(JsonParser.parseString(result.toString()).asJsonArray, names)
    }

    internal fun parseProviderDocument(raw: JsonObject): CoreProviderDocument {
        fun text(key: String): String {
            val value = raw.get(key)
            require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString)
            return value.asString
        }
        val name = text("name"); val kind = text("kind"); val content = text("content"); val digest = text("digest")
        require(name.isNotBlank() && kind in setOf("text", "mrs", "binary"))
        require(digest == "missing" || digest.matches(Regex("[0-9a-f]{64}")))
        require(content.toByteArray(Charsets.UTF_8).size <= 8 * 1024 * 1024)
        return CoreProviderDocument(name, kind, content, digest)
    }

    internal fun parseProviderUpdateResults(raw: com.google.gson.JsonArray, names: List<String>): List<CoreProviderUpdateResult> {
        require(raw.size() == names.size)
        return raw.mapIndexed { index, value ->
            val row = value.asJsonObject
            fun text(key: String): String = row.get(key).let {
                require(it != null && it.isJsonPrimitive && it.asJsonPrimitive.isString); it.asString
            }
            val name = text("name"); val code = text("code")
            require(name == names[index] && (code.isEmpty() || code.matches(Regex("[a-z_]{1,80}"))))
            CoreProviderUpdateResult(name, code)
        }
    }

    internal fun parseExternalProviders(raw: com.google.gson.JsonArray?): List<CoreExternalProvider> {
        parseProviderCounts(raw)
        return requireNotNull(raw).map { element ->
            val item = element.asJsonObject
            fun text(key: String): String {
                val value = item.get(key)
                require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString && value.asString.isNotBlank())
                return value.asString
            }
            CoreExternalProvider(text("name"), text("type"), text("vehicle-type"), item.get("count").asBigDecimal.longValueExact(),
                parseProviderTime(text("update-at")), parseProviderSubscription(item.get("subscription-info")),
                item.get("path")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf(String::isNotBlank)?.let {
                    // 作者 long：资源仓库仅比较路径指纹来识别自己登记的文件；原始核心路径不能进入页面状态。
                    java.security.MessageDigest.getInstance("SHA-256").digest(it.toByteArray(Charsets.UTF_8)).joinToString("") { byte -> "%02x".format(byte) }
                })
        }
    }

    private fun parseProviderSubscription(value: com.google.gson.JsonElement?): CoreProviderSubscription? = runCatching {
        val raw = requireNotNull(value).asJsonObject
        fun number(key: String): Long = raw.get(key).let {
            require(it != null && it.isJsonPrimitive && it.asJsonPrimitive.isNumber)
            it.asBigDecimal.longValueExact().also { number -> require(number >= 0) }
        }
        val total = number("Total"); require(total > 0)
        val expiry = number("Expire").takeIf { it in 1..Long.MAX_VALUE / 1000 }?.times(1000)
        CoreProviderSubscription(number("Upload"), number("Download"), total, expiry)
    }.getOrNull()

    internal fun parseProviderTime(value: String): Long? {
        // 作者 long：Go 的零时间表示尚未更新；兼容 API 24 并将纳秒截为毫秒，不依赖 API 26 的 java.time。
        val match = requireNotNull(Regex("""(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.(\d{1,9}))?(Z|[+-]\d{2}:\d{2})""").matchEntire(value))
        if (value == "0001-01-01T00:00:00Z") return null
        val normalized = match.groupValues[1] + "." + match.groupValues[2].padEnd(3, '0').take(3) + match.groupValues[3]
        val format = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", java.util.Locale.ROOT).apply { isLenient = false }
        val position = java.text.ParsePosition(0)
        val date = requireNotNull(format.parse(normalized, position))
        require(position.index == normalized.length)
        return date.time.takeIf { it > 0 }
    }

    internal fun parseProviderCounts(raw: com.google.gson.JsonArray?): CoreProviderCounts {
        requireNotNull(raw) { "核心未返回 Provider 统计" }
        var proxies = 0L
        val names = mutableSetOf<String>()
        raw.forEach { element ->
            require(element.isJsonObject)
            val item = element.asJsonObject
            fun text(key: String): String {
                val value = item.get(key)
                require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString && value.asString.isNotBlank())
                return value.asString
            }
            require(names.add(text("name"))) { "Provider 统计重复" }
            val type = text("type")
            require(type == "Proxy" || type == "Rule") { "Provider 类型无效" }
            val count = item.get("count")
            require(count != null && count.isJsonPrimitive && count.asJsonPrimitive.isNumber)
            val size = count.asBigDecimal.longValueExact().also { require(it >= 0L) }
            // 作者 long：规则 Provider 的条目数不是代理节点；节点仅累加已加载的 Proxy Provider。
            if (type == "Proxy") proxies = Math.addExact(proxies, size)
        }
        return CoreProviderCounts(proxies, raw.size().toLong())
    }

    suspend fun getMemoryStats(): CoreMemoryStats = parseMemoryJson(
        invoke("getMemoryStats", JSONObject()).optJSONObject("result")?.let { JsonParser.parseString(it.toString()).asJsonObject },
    )

    suspend fun releaseMemory() { invoke("forceGc", JSONObject()) }

    internal fun parseMemoryJson(result: JsonObject?): CoreMemoryStats {
        requireNotNull(result) { "核心未返回内存统计" }
        fun bytes(key: String): Long {
            val value = result.get(key)
            require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isNumber) { "内存统计字段缺失或无效" }
            return value.asBigDecimal.longValueExact().also { require(it >= 0L) { "内存统计不能为负数" } }
        }
        return CoreMemoryStats(bytes("rss"), bytes("heapInuse"), bytes("heapIdle"), bytes("stackInuse"), bytes("runtimeOther"))
    }

    suspend fun getTraffic(onlyProxy: Boolean = false): CoreTraffic =
        parseTrafficResponse(invoke("getTraffic", onlyProxy).optJSONObject("result"))

    suspend fun outboundIp(urls: List<String>, timeoutMs: Long, direct: Boolean = false): CoreIpResponse =
        outboundIpForProxy(urls, timeoutMs, if (direct) "DIRECT" else "")

    suspend fun outboundIpForProxy(urls: List<String>, timeoutMs: Long, proxyName: String): CoreIpResponse = parseIpResponse(
        // 作者 long：服务出口来自检测的代理链，查询指定节点才能避免把首页规则出口冒充该服务出口。
        invoke("outboundIp", JSONObject().put("proxy-name", proxyName).put("urls", JSONArray(urls)).put("timeout", timeoutMs))
            .optJSONObject("result"),
    )

    suspend fun ipMetadata(url: String, timeoutMs: Long, direct: Boolean = false): CoreIpResponse {
        // 作者 long：正文能力与诊断 API 分离，仅供固定 IP 信息源使用；诊断仍保持 max-body=0。
        val response = invoke("probe", JSONObject()
            .put("url", url).put("proxy-name", if (direct) "DIRECT" else "").put("timeout", timeoutMs)
            .put("headers", JSONObject().put("User-Agent", "Mozilla/5.0"))
            .put("max-body", 16_384))
        return parseIpResponse(response.optJSONObject("result"))
    }

    suspend fun ipRouteStamp(): CoreRouteStamp {
        // 作者 long：读取快照时刷新自动组选择，但不启动 Go 常驻轮询；首页可见期间由 ViewModel 每秒读取。
        val result = invoke("watchRoute", false).optJSONObject("result")
            ?: throw CoreBridgeException("missing_route_stamp", "核心未返回路由版本")
        return CoreRouteStamp(result.optLong("core-epoch"), result.optLong("route-version"))
    }

    internal fun parseIpResponse(result: JSONObject?): CoreIpResponse =
        parseIpJson(result?.let { JsonParser.parseString(it.toString()).asJsonObject })

    internal fun parseIpJson(result: JsonObject?): CoreIpResponse {
        requireNotNull(result) { "IP 信息查询未返回结果" }
        fun text(key: String) = result.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()
        fun number(key: String, fallback: Long = 0L) = result.get(key)?.takeIf { it.isJsonPrimitive }?.let {
            runCatching { it.asLong }.getOrNull()
        } ?: fallback
        return CoreIpResponse(
            sourceUrl = text("url"),
            body = text("body"),
            error = text("error"),
            statusCode = number("status-code", 200L).toInt(),
            stamp = CoreRouteStamp(number("core-epoch"), number("route-version")),
            hits = parseRouteHits(result.get("hits")),
        )
    }

    suspend fun getTotalTraffic(onlyProxy: Boolean = false): CoreTraffic =
        parseTrafficResponse(invoke("getTotalTraffic", onlyProxy).optJSONObject("result"))

    suspend fun resetTraffic() {
        // 作者 long：结束本次运行需要清除核心累计值，不能只让页面暂时显示零；等待原生回执避免下次启动读到旧计数。
        check(invoke("resetTraffic", JSONObject()).get("result") == true) { "清除本次流量统计失败" }
    }

    suspend fun closeConnections() {
        check(invoke("closeConnections", JSONObject()).optBoolean("result", false)) { "关闭旧连接失败" }
    }

    suspend fun getConnectionCount(): Int =
        invoke("getConnectionCount", JSONObject()).optInt("result", 0).coerceAtLeast(0)

    suspend fun getConnections(): List<CoreConnection> =
        parseConnectionsResponse(invoke("getConnections", JSONObject()).optJSONObject("result"))

    suspend fun getRuntimeRules(position: CoreRulePosition): CoreRuntimeRulePage {
        val offset = position.index / 64 * 64
        val result = invoke("getRuntimeRules", JSONObject().put("scope", position.scope)
            .put("generation", position.generation).put("offset", offset)).optJSONObject("result")
        return parseRuntimeRulePage(result?.let { JsonParser.parseString(it.toString()).asJsonObject }, position, offset)
    }

    internal fun parseRuntimeRulePage(raw: JsonObject?, position: CoreRulePosition, offset: Int): CoreRuntimeRulePage {
        requireNotNull(raw) { "核心未返回运行规则表" }
        fun number(key: String): Long {
            val value = raw.get(key)
            require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isNumber)
            return value.asBigDecimal.longValueExact().also { require(it >= 0L) }
        }
        val generation = number("generation")
        val stale = raw.get("stale")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean } == true
        val scope = raw.get("scope")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()
        val total = number("total").also { require(it <= Int.MAX_VALUE) }.toInt()
        val rows = raw.getAsJsonArray("rows")?.map { element ->
            require(element.isJsonObject)
            val item = element.asJsonObject
            val index = item.get("index")?.asBigDecimal?.longValueExact()?.also { require(it in 0..Int.MAX_VALUE.toLong()) }?.toInt()
                ?: error("核心规则序号无效")
            CoreRuntimeRule(index, item.string("type"), item.string("payload"), item.string("target"))
        }.orEmpty()
        require(scope == position.scope && rows.size <= 64 && rows.all { it.index in offset until offset + 64 && it.index < total })
        require(stale || generation == position.generation && rows.any { it.index == position.index })
        return CoreRuntimeRulePage(generation, scope, total, rows, stale)
    }

    suspend fun clearDnsCache(): Boolean =
        invoke("clearDnsCache", JSONObject()).optBoolean("result", false)

    fun startEventListener() {
        resetEventFlowStats()
        Core.updateEventListener { bytes ->
            dispatchEvents(bytes)
        }
    }

    fun stopEventListener() = Core.updateEventListener(null)

    /**
     * 作者 long：事件流健康统计按一次核心运行会话重新计数，避免上一次运行的丢弃量污染当前诊断证据。
     */
    internal fun resetEventFlowStats() {
        mutableEventFlowStats.value = CoreEventFlowStats()
    }

    /**
     * 作者 long：将单个 Go 回调批次限制在固定大小内，并逐条使用 tryEmit；任何解析成功但未进入
     * 有界共享流的事件都计为丢弃，调用方不会因高频日志或请求事件阻塞核心线程。
     */
    internal fun dispatchEvents(bytes: ByteArray) {
        val batch = parseEventBatch(bytes) ?: return
        val now = System.currentTimeMillis()
        mutableEventFlowStats.update { current ->
            current.copy(
                parsedBatches = current.parsedBatches + 1,
                parsedEvents = current.parsedEvents + batch.events.size,
                truncatedEvents = current.truncatedEvents + batch.truncatedEvents,
                lastEventAtMillis = if (batch.events.isEmpty()) current.lastEventAtMillis else now,
            )
        }
        batch.events.forEach { event ->
            val accepted = mutableEvents.subscriptionCount.value > 0 && mutableEvents.tryEmit(event)
            mutableEventFlowStats.update { current ->
                if (accepted) {
                    current.copy(emittedEvents = current.emittedEvents + 1)
                } else {
                    current.copy(droppedEvents = current.droppedEvents + 1)
                }
            }
        }
    }

    /**
     * 作者 long：Go 核心的日志泵必须显式启动；仅注册事件回调不会订阅 Mihomo 日志，
     * 否则日志卡片会一直保持空态，无法解释真实请求失败原因。
     */
    suspend fun startLog() {
        invoke("startLog", JSONObject())
    }

    suspend fun stopLog() {
        invoke("stopLog", JSONObject())
    }

    suspend fun updateLogLevel(level: String) {
        // 作者 long：诊断窗口只热切日志等级，不重新应用配置或重置连接；拒绝把任意字段带进updateConfig。
        require(level in setOf("debug", "info", "warning", "error", "silent"))
        parseMessageResult(invoke("updateConfig", JSONObject().put("log-level", level)).optString("result", ""), "update_log_level_failed")
    }

    suspend fun updateGeneralConfig(update: CoreGeneralConfigUpdate) {
        val arguments = JSONObject().apply {
            update.mixedPort?.let { put("mixed-port", it) }
            update.findProcessMode?.let { put("find-process-mode", it) }
            update.logLevel?.let { put("log-level", it) }
            update.ipv6?.let { put("ipv6", it) }
            update.tcpConcurrent?.let { put("tcp-concurrent", it) }
            update.unifiedDelay?.let { put("unified-delay", it) }
            update.externalController?.let { put("external-controller", it) }
            update.secret?.let { put("secret", it) }
            update.authentication?.let { put("authentication", JSONArray(it)) }
            // 作者 long：Flutter 将测速目标、超时和证书策略作为 CoreOptions 一起热更新，避免改探测偏好时重跑订阅构建。
            val options = JSONObject().apply {
                update.testUrl?.let { put("test-url", it) }
                update.delayTestTimeoutMs?.let { put("delay-test-timeout", it) }
                update.skipCertVerify?.let { put("skip-cert-verify", it) }
            }
            if (options.length() > 0) put("options", options)
        }
        require(arguments.length() > 0) { "常规核心热更新没有待应用字段" }
        parseMessageResult(invoke("updateConfig", GeneralUpdateBoundary.arguments(arguments)).optString("result", ""), "update_general_settings_failed")
    }

    fun startListener() = Core.startListener()

    fun stopListener() = Core.stopListener()

    internal fun parseProxyGroupsResponse(result: JSONObject?): ProxyGroupsSnapshot {
        requireNotNull(result) { "核心代理组响应缺少 result" }
        val proxies = result.optJSONObject("proxies") ?: JSONObject()
        val names = result.optJSONArray("all").toStringList()
        val payloads = buildMap {
            names.forEach { groupName ->
                val raw = proxies.optJSONObject(groupName) ?: return@forEach
                put(
                    groupName,
                    ProxyGroupPayload(
                        name = raw.optString("name", groupName),
                        type = raw.optString("type", "Unknown"),
                        now = raw.optNullableString("now"),
                        fixed = raw.optNullableString("fixed"),
                        all = raw.optJSONArray("all").toStringList(),
                        hidden = raw.optBoolean("hidden", false),
                        testUrl = raw.optNullableString("testUrl"),
                    ),
                )
            }
        }
        return parseProxyGroupsPayload(names, payloads).copy(
            // 作者 long：all 只列导航分组，叶子协议在完整 proxies map 中；两者分开保存，不能把叶子加入组导航。
            proxyTypes = parseProxyTypes(JsonParser.parseString(proxies.toString()).asJsonObject),
            providerProxies = parseProviderProxies(JsonParser.parseString(proxies.toString()).asJsonObject),
        )
    }

    internal fun parseProxyTypes(proxies: JsonObject): Map<String, String> = buildMap {
        proxies.entrySet().forEach { (name, value) ->
            val type = value.takeIf { it.isJsonObject }?.asJsonObject?.get("type")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            // 作者 long：未知新协议保留核心原名，缺失或损坏字段留空，不拿父组类型冒充节点协议。
            if (!type.isNullOrBlank()) put(name, type)
        }
    }

    internal fun parseProviderProxies(proxies: JsonObject): Set<String> = proxies.entrySet().mapNotNull { (name, value) ->
        // 作者 long：菜单只需要知道节点是否来自Provider，不向页面传递资源名称或完整节点定义。
        val provider = value.takeIf { it.isJsonObject }?.asJsonObject?.get("provider-name")
        name.takeIf { provider?.isJsonPrimitive == true && provider.asJsonPrimitive.isString && provider.asString.isNotBlank() }
    }.toSet()

    internal fun parseProxyGroupsPayload(
        names: List<String>,
        payloads: Map<String, ProxyGroupPayload>,
    ): ProxyGroupsSnapshot {
        val groups = names.mapNotNull { groupName ->
            val payload = payloads[groupName] ?: return@mapNotNull null
            ProxyGroupInfo(
                name = payload.name,
                type = payload.type,
                now = payload.now,
                fixed = payload.fixed,
                all = payload.all,
                hidden = payload.hidden,
                testUrl = payload.testUrl,
            )
        }
        return ProxyGroupsSnapshot(groups)
    }

    internal fun parseChangeProxyResponse(result: JSONObject?): Boolean {
        requireNotNull(result) { "核心代理切换响应缺少 result" }
        return parseChangeProxyPayload(
            message = result.optString("message", ""),
            changed = result.optBoolean("changed", false),
        )
    }

    internal fun parseChangeProxyPayload(message: String?, changed: Boolean): Boolean {
        val message = message.orEmpty()
        if (message.isNotBlank()) {
            throw CoreBridgeException("change_proxy_failed", message)
        }
        return changed
    }

    /**
     * 作者 long：Go 的 withMessage 协议用空字符串表示成功，非空字符串承载 Mihomo 原始错误；
     * 统一在 Bridge 边界转换，确保配置校验和应用不会把具体行号、字段名等诊断信息丢掉。
     */
    internal fun parseMessageResult(message: String?, code: String) {
        val message = message.orEmpty()
        if (message.isNotBlank()) {
            throw CoreBridgeException(code, message)
        }
    }

    /**
     * 作者 long：旧版或异常 Go bridge 可能把 error 编码成字符串而不是对象，
     * 这里保留任意 JSON 错误的文本，避免随后被误报成“缺少 result”而遮住核心原因。
     */
    internal fun parseErrorResponse(response: JSONObject): CoreBridgeException? {
        if (!response.has("error") || response.isNull("error")) return null
        val rawError = response.get("error")
        val payload = when (rawError) {
            is JSONObject -> JsonParser.parseString(rawError.toString())
            is String -> JsonPrimitive(rawError)
            else -> JsonParser.parseString(rawError.toString())
        }
        return parseErrorPayload(payload)
    }

    internal fun parseErrorPayload(error: com.google.gson.JsonElement): CoreBridgeException {
        if (error.isJsonObject) {
            val payload = error.asJsonObject
            return CoreBridgeException(
                code = payload.get("code")?.takeUnless { it.isJsonNull }?.asString ?: "core_error",
                message = payload.get("message")?.takeUnless { it.isJsonNull }?.asString ?: "核心调用失败",
            )
        }
        return CoreBridgeException(
            code = "core_error",
            message = error.toString().removeSurrounding("\"").ifBlank { "核心调用失败" },
        )
    }

    internal fun parseDelayResponse(result: JSONObject?): ProxyDelay? {
        if (result == null) return null
        return parseDelayPayload(
            ProxyDelayPayload(
                url = result.optNullableString("url"),
                name = result.optNullableString("name"),
                value = result.optIntOrNull("value"),
            ),
        )
    }

    internal fun parseDelayPayload(payload: ProxyDelayPayload?): ProxyDelay? {
        if (payload == null) return null
        return ProxyDelay(
            url = payload.url.orEmpty(),
            name = payload.name.orEmpty(),
            value = payload.value ?: DELAY_FAILED,
        )
    }

    internal fun parseProbeResponse(result: JSONObject?): CoreProbeResult? {
        if (result == null) return null
        return parseProbePayload(
            CoreProbePayload(
                statusCode = result.optInt("status-code", 0),
                delay = result.optLong("delay", 0L),
                url = result.optString("url"),
                chains = result.optJSONArray("chains").toStringList(),
                rule = result.optString("rule"),
                rulePayload = result.optString("rule-payload"),
                error = result.optString("error"),
                message = result.optString("message"),
                coreEpoch = result.optLong("core-epoch", 0L),
                routeVersion = result.optLong("route-version", 0L),
            ),
        )
    }

    internal fun parseProbePayload(payload: CoreProbePayload): CoreProbeResult = CoreProbeResult(
        statusCode = payload.statusCode.coerceAtLeast(0),
        delay = payload.delay.coerceAtLeast(0L),
        url = payload.url,
        chains = payload.chains,
        rule = payload.rule,
        rulePayload = payload.rulePayload,
        error = payload.error,
        message = payload.message,
        coreEpoch = payload.coreEpoch.coerceAtLeast(0L),
        routeVersion = payload.routeVersion.coerceAtLeast(0L),
    )

    internal fun parseTrafficResponse(result: JSONObject?): CoreTraffic {
        requireNotNull(result) { "核心流量响应缺少 result" }
        return parseTrafficPayload(
            up = result.optLong("up", 0L),
            down = result.optLong("down", 0L),
        )
    }

    internal fun parseTrafficPayload(up: Long, down: Long): CoreTraffic = CoreTraffic(
        up = up.coerceAtLeast(0L),
        down = down.coerceAtLeast(0L),
    )

    internal fun parseConnectionsResponse(result: JSONObject?): List<CoreConnection> {
        requireNotNull(result) { "核心连接响应缺少 result" }
        return parseConnectionsJson(JsonParser.parseString(result.toString()).asJsonObject)
    }

    internal fun parseConnectionsJson(result: JsonObject): List<CoreConnection> {
        // 作者 long：轮询与 request 事件共用元数据解码，避免同一条连接在两种观测入口丢失不同字段。
        return result.array("connections")?.mapNotNull { raw ->
            raw.takeIf { it.isJsonObject }?.asJsonObject?.let(::parseConnectionJson)
        }.orEmpty()
    }

    internal fun parseConnectionPayload(payload: CoreConnectionPayload): CoreConnection = CoreConnection(
        id = payload.id,
        upload = payload.upload.coerceAtLeast(0L),
        download = payload.download.coerceAtLeast(0L),
        start = payload.start,
        metadata = payload.metadata,
        chains = payload.chains,
        rule = payload.rule,
        rulePayload = payload.rulePayload,
        closed = payload.closed,
        failed = payload.failed,
        failureCategory = payload.failureCategory,
        attemptedTarget = payload.attemptedTarget,
        observation = payload.observation,
    )

    private fun parseConnectionJson(raw: JsonObject): CoreConnection {
        val metadata = raw.objectValue("metadata") ?: JsonObject()
        return parseConnectionPayload(
            CoreConnectionPayload(
                id = raw.string("id"),
                upload = raw.long("upload"),
                download = raw.long("download"),
                start = raw.string("start"),
                metadata = CoreConnectionMetadata(
                    network = metadata.string("network"),
                    sourceIp = metadata.string("sourceIP"),
                    sourcePort = metadata.string("sourcePort"),
                    destinationIp = metadata.string("destinationIP"),
                    destinationPort = metadata.string("destinationPort"),
                    host = metadata.string("host"),
                    process = metadata.string("process"),
                    processPath = metadata.string("processPath"),
                    remoteDestination = metadata.string("remoteDestination"),
                    uid = metadata.long("uid").coerceAtLeast(0L),
                    specialProxy = metadata.string("specialProxy"),
                    specialRules = metadata.string("specialRules"),
                    sourceGeoIp = metadata.array("sourceGeoIP").stringList().filter { it.isNotBlank() },
                    destinationGeoIp = metadata.array("destinationGeoIP").stringList().filter { it.isNotBlank() },
                    sourceIpAsn = metadata.string("sourceIPASN"),
                    destinationIpAsn = metadata.string("destinationIPASN"),
                    dnsMode = metadata.string("dnsMode"),
                ),
                chains = raw.array("chains").stringList(),
                rule = raw.string("rule"),
                rulePayload = raw.string("rulePayload"),
                closed = raw.get("closed")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean } == true,
                failed = raw.get("failed")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean } == true,
                failureCategory = raw.string("failure"),
                attemptedTarget = raw.string("attemptedTarget"),
                observation = parseRequestObservation(raw.objectValue("observation")),
            ),
        )
    }

    private fun parseRequestObservation(raw: JsonObject?): CoreRequestObservation? = raw?.let {
        val rule = parseRulePosition(it.objectValue("rule"))
        val dns = it.getAsJsonArray("dns")?.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val item = element.asJsonObject
            CoreRequestDnsLookup(item.string("domain"), item.string("type"), item.string("initiator"),
                item.string("status"), item.bool("cached"), item.array("addresses").stringList())
        }.orEmpty()
        val omitted = it.get("dnsOmitted")?.takeIf { node -> node.isJsonPrimitive && node.asJsonPrimitive.isNumber }
            ?.asInt?.coerceAtLeast(0) ?: 0
        CoreRequestObservation(rule, dns, omitted)
    }

    private fun parseRulePosition(raw: JsonObject?): CoreRulePosition? {
        raw ?: return null
        val generation = runCatching { raw.get("generation")!!.asBigDecimal.longValueExact() }.getOrNull()
            ?.takeIf { it >= 0L } ?: return null
        val index = runCatching { raw.get("index")!!.asBigDecimal.intValueExact() }.getOrNull()
            ?.takeIf { it >= 0 } ?: return null
        val scope = raw.get("scope")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: return null
        return CoreRulePosition(generation, scope, index)
    }

    /**
     * 作者 long：Go 核心把多个事件放进 `message.arguments` 批次；未知或损坏的事件只丢弃
     * 当前条目，不能让一次异常事件阻断后续请求和流量事件。
     */
    internal fun parseEvents(bytes: ByteArray): List<CoreEvent> {
        return parseEventBatch(bytes)?.events.orEmpty()
    }

    private fun parseEventBatch(bytes: ByteArray): ParsedEventBatch? {
        val envelope = runCatching {
            JsonParser.parseString(bytes.decodeToString()).asJsonObject
        }.getOrNull() ?: return null
        if (envelope.string("method") != "message") return null
        val arguments = envelope.array("arguments") ?: return null
        val limit = minOf(arguments.size(), MAX_EVENTS_PER_BATCH)
        var nestedTruncatedEvents = 0
        val events = buildList(limit) {
            for (index in 0 until limit) {
                val element = arguments[index]
                if (!element.isJsonObject) continue
                val raw = element.asJsonObject
                if (raw.string("type") == "requestTraffic") {
                    val updates = raw.array("data")
                    nestedTruncatedEvents += (updates?.size()?.minus(MAX_TRAFFIC_UPDATES_PER_EVENT) ?: 0)
                        .coerceAtLeast(0)
                }
                parseEvent(raw)?.let(::add)
            }
        }
        return ParsedEventBatch(
            events = events,
            truncatedEvents = (arguments.size() - limit).coerceAtLeast(0) + nestedTruncatedEvents,
        )
    }

    private fun parseEvent(raw: JsonObject): CoreEvent? {
        val type = raw.string("type")
        return runCatching {
            when (type) {
                "request" -> {
                    val data = raw.objectValue("data") ?: return@runCatching null
                    CoreEvent.Request(parseConnectionJson(data))
                }
                "requestTraffic" -> {
                    val data = raw.array("data") ?: return@runCatching null
                    val limit = minOf(data.size(), MAX_TRAFFIC_UPDATES_PER_EVENT)
                    CoreEvent.RequestTraffic(
                        buildList(limit) {
                            for (index in 0 until limit) {
                                val element = data[index]
                                if (!element.isJsonObject) continue
                                val item = element.asJsonObject
                                add(
                                    CoreTrafficUpdate(
                                        id = item.string("id"),
                                        upload = item.long("upload").coerceAtLeast(0L),
                                        download = item.long("download").coerceAtLeast(0L),
                                        closed = item.get("closed")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean } == true,
                                    ),
                                )
                            }
                        },
                    )
                }
                "log" -> {
                    val data = raw.objectValue("data") ?: return@runCatching null
                    CoreEvent.Log(
                        level = parseLogLevel(data["LogLevel"]),
                        payload = data.string("Payload"),
                        timestampMillis = System.currentTimeMillis(),
                    )
                }
                "dns" -> {
                    val data = raw.objectValue("data") ?: return@runCatching null
                    CoreEvent.Dns(
                        CoreDnsQuery(
                            domain = data.string("domain"),
                            type = data.string("type"),
                            initiator = data.string("initiator"),
                            upstream = data.string("upstream"),
                            cached = data.bool("cached"),
                            answers = data.array("answers").stringList(),
                            rcode = data.string("rcode"),
                            error = data.string("error"),
                            delay = data.long("delay").coerceAtLeast(0L),
                            time = data.string("time"),
                            errorCategories = data.array("errorCategories").stringList().filter { it in DNS_DIAGNOSTIC_CATEGORIES }.distinct().take(24),
                            addressAnswers = data.long("addressAnswers").coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                        ),
                    )
                }
                "geoUpdate" -> {
                    val data = raw.objectValue("data") ?: return@runCatching null
                    val resource = data.string("type")
                    if (resource !in setOf("MMDB", "ASN", "GEOIP", "GEOSITE")) return@runCatching null
                    CoreEvent.GeoUpdate(resource, data.bool("updating"), data.bool("skipped"), data.string("error"),
                        data.long("downloaded").coerceAtLeast(0), data.long("total").takeIf { it > 0 },
                        data.long("attempt").coerceIn(1, Int.MAX_VALUE.toLong()).toInt())
                }
                "delay" -> {
                    val data = raw.objectValue("data") ?: return@runCatching null
                    CoreEvent.Delay(
                        ProxyDelay(
                            url = data.string("url"),
                            name = data.string("name"),
                            value = data.long("value")
                                .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                                .toInt(),
                        ),
                    )
                }
                else -> null
            }
        }.getOrNull()
    }

    private fun parseLogLevel(value: com.google.gson.JsonElement?): String = when {
        value?.isJsonPrimitive == true && value.asJsonPrimitive.isNumber -> when (value.asInt) {
            0 -> "debug"
            1 -> "info"
            2 -> "warning"
            3 -> "error"
            4 -> "silent"
            else -> "unknown"
        }
        else -> value?.takeUnless { it.isJsonNull }?.asString?.lowercase().orEmpty().ifBlank { "info" }
    }

    private suspend fun invoke(method: String, arguments: Any): JSONObject =
        suspendCancellableCoroutine { continuation ->
            val request = JSONObject()
                .put("id", UUID.randomUUID().toString())
                .put("method", method)
                .put("arguments", arguments)
                .toString()
            runCatching {
                Core.invokeMethod(request) { bytes ->
                    if (!continuation.isActive) return@invokeMethod
                    val response = runCatching {
                        requireNotNull(bytes) { "核心没有返回响应" }
                        JSONObject(bytes.decodeToString())
                    }.getOrElse { error ->
                        continuation.resumeWithException(
                            CoreBridgeException("invalid_core_response", error.message ?: "核心响应无效", error),
                        )
                        return@invokeMethod
                    }
                    val error = parseErrorResponse(response)
                    if (error != null) {
                        continuation.resumeWithException(error)
                    } else if (!response.has("result")) {
                        continuation.resumeWithException(
                            CoreBridgeException("missing_core_result", "核心响应缺少 result 字段"),
                        )
                    } else {
                        continuation.resume(response)
                    }
                }
            }.onFailure { error ->
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        }

    companion object {
        internal const val EVENT_BUFFER_SIZE = 256
        internal const val MAX_EVENTS_PER_BATCH = 512
        private const val MAX_TRAFFIC_UPDATES_PER_EVENT = 256
        const val DEFAULT_TEST_URL = "https://www.gstatic.com/generate_204"
        const val DEFAULT_DELAY_TIMEOUT_MS = 8_000L
        const val DEFAULT_PROBE_TIMEOUT_MS = 20_000L
        const val DELAY_TIMED_OUT = -1
        const val DELAY_FAILED = -2
    }
}

private data class ParsedEventBatch(
    val events: List<CoreEvent>,
    val truncatedEvents: Int,
)

data class CoreEventFlowStats(
    val parsedBatches: Long = 0L,
    val parsedEvents: Long = 0L,
    val emittedEvents: Long = 0L,
    val droppedEvents: Long = 0L,
    val truncatedEvents: Long = 0L,
    val lastEventAtMillis: Long = 0L,
)

sealed interface CoreEvent {
    data class GeoUpdate(val type: String, val updating: Boolean, val skipped: Boolean = false, val error: String = "",
        val downloadedBytes: Long = 0, val totalBytes: Long? = null, val attempt: Int = 1) : CoreEvent
    data class Request(val connection: CoreConnection) : CoreEvent

    data class RequestTraffic(val updates: List<CoreTrafficUpdate>) : CoreEvent

    data class Log(
        val level: String,
        val payload: String,
        val timestampMillis: Long,
    ) : CoreEvent

    data class Dns(val query: CoreDnsQuery) : CoreEvent

    data class Delay(val result: ProxyDelay) : CoreEvent
}

data class CoreTrafficUpdate(
    val id: String,
    val upload: Long,
    val download: Long,
    val closed: Boolean = false,
)

private val DNS_DIAGNOSTIC_CATEGORIES = setOf("node-dns", "no-host", "dns-all-failed", "ip-not-found", "no-ip",
    "ipv6-disabled", "ip-version", "deadline", "io-timeout", "read-udp", "read-tcp", "dial-udp", "dial-tcp",
    "canceled", "refused", "unreachable", "protect-rejected", "protect-unavailable", "loop", "transport-eof",
    "transport-unexpected-eof", "timeout", "unclassified")

data class CoreDnsQuery(
    val domain: String,
    val type: String,
    val initiator: String,
    val upstream: String,
    val cached: Boolean,
    val answers: List<String>,
    val rcode: String,
    val error: String,
    val delay: Long,
    val time: String,
    val errorCategories: List<String> = emptyList(),
    val addressAnswers: Int = 0,
)

data class ProxyGroupsSnapshot(
    val groups: List<ProxyGroupInfo>,
    val proxyTypes: Map<String, String> = emptyMap(),
    val providerProxies: Set<String> = emptySet(),
)

data class ProxyGroupInfo(
    val name: String,
    val type: String,
    val now: String?,
    val all: List<String>,
    val hidden: Boolean,
    val testUrl: String? = null,
    val fixed: String? = null,
) {
    val isSelector: Boolean
        get() = type.equals("Selector", ignoreCase = true)

    /**
     * 作者 long：URLTest/Fallback 由 Mihomo 自动计算当前节点，但 Flutter 仍允许用户临时指定或清除该选择；
     * 把两类 computed 组单独建模，避免 UI 把它们误当成只能手动切换的 Selector。
     */
    val isComputed: Boolean
        get() = type.equals("URLTest", ignoreCase = true) ||
            type.equals("Fallback", ignoreCase = true)

    val isSelectable: Boolean
        get() = isSelector || isComputed
}

data class ProxyGroupPayload(
    val name: String,
    val type: String,
    val now: String?,
    val all: List<String>,
    val hidden: Boolean,
    val testUrl: String? = null,
    val fixed: String? = null,
)

data class ProxyDelay(
    val url: String,
    val name: String,
    val value: Int,
)

data class ProxyDelayPayload(
    val url: String?,
    val name: String?,
    val value: Int?,
)

data class CoreProbePayload(
    val statusCode: Int,
    val delay: Long,
    val url: String,
    val chains: List<String>,
    val rule: String,
    val rulePayload: String,
    val error: String,
    val message: String,
    val coreEpoch: Long,
    val routeVersion: Long,
)

data class CoreProbeResult(
    val statusCode: Int,
    val delay: Long,
    val url: String,
    val chains: List<String>,
    val rule: String,
    val rulePayload: String,
    val error: String,
    val message: String,
    val coreEpoch: Long,
    val routeVersion: Long,
)

data class CoreTraffic(
    val up: Long,
    val down: Long,
)

data class CoreConnection(
    val id: String,
    val upload: Long,
    val download: Long,
    val start: String,
    val metadata: CoreConnectionMetadata,
    val chains: List<String>,
    val rule: String,
    val rulePayload: String,
    val closed: Boolean = false,
    val failed: Boolean = false,
    val failureCategory: String = "",
    val attemptedTarget: String = "",
    val observation: CoreRequestObservation? = null,
)

data class CoreConnectionPayload(
    val id: String,
    val upload: Long,
    val download: Long,
    val start: String,
    val metadata: CoreConnectionMetadata,
    val chains: List<String>,
    val rule: String,
    val rulePayload: String,
    val closed: Boolean = false,
    val failed: Boolean = false,
    val failureCategory: String = "",
    val attemptedTarget: String = "",
    val observation: CoreRequestObservation? = null,
)

data class CoreRulePosition(val generation: Long, val scope: String, val index: Int)
data class CoreRequestDnsLookup(
    val domain: String, val type: String, val initiator: String, val status: String,
    val cached: Boolean, val addresses: List<String>,
)
data class CoreRequestObservation(val rule: CoreRulePosition?, val dns: List<CoreRequestDnsLookup>, val dnsOmitted: Int)
data class CoreRuntimeRule(val index: Int, val type: String, val payload: String, val target: String)
data class CoreRuntimeRulePage(
    val generation: Long, val scope: String, val total: Int, val rows: List<CoreRuntimeRule>, val stale: Boolean,
)

data class CoreConnectionMetadata(
    val network: String,
    val sourceIp: String,
    val sourcePort: String,
    val destinationIp: String,
    val destinationPort: String,
    val host: String,
    val process: String,
    val processPath: String,
    val remoteDestination: String,
    val uid: Long,
    val specialProxy: String,
    val specialRules: String,
    val sourceGeoIp: List<String> = emptyList(),
    val destinationGeoIp: List<String> = emptyList(),
    val sourceIpAsn: String = "",
    val destinationIpAsn: String = "",
    val dnsMode: String = "",
)

private fun org.json.JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return buildList(length()) {
        for (index in 0 until length()) {
            optString(index).takeIf { it.isNotBlank() }?.let(::add)
        }
    }
}

private fun JsonObject.string(name: String): String =
    get(name)?.takeUnless { it.isJsonNull }?.let { element ->
        runCatching { element.asString }.getOrNull()
    }.orEmpty()

private fun JsonObject.long(name: String): Long =
    get(name)?.takeUnless { it.isJsonNull }?.let { element ->
        runCatching { element.asLong }.getOrNull()
    } ?: 0L

private fun JsonObject.bool(name: String): Boolean =
    get(name)?.takeUnless { it.isJsonNull }?.let { element ->
        runCatching { element.asBoolean }.getOrNull()
    } ?: false

private fun JsonObject.objectValue(name: String): JsonObject? =
    get(name)?.takeIf { it.isJsonObject }?.asJsonObject

private fun JsonObject.array(name: String): com.google.gson.JsonArray? =
    get(name)?.takeIf { it.isJsonArray }?.asJsonArray

private fun com.google.gson.JsonArray?.stringList(): List<String> =
    this?.mapNotNull { element ->
        element.takeUnless { it.isJsonNull }?.let { runCatching { it.asString }.getOrNull() }
    }.orEmpty()

private fun JSONObject.optNullableString(name: String): String? {
    if (isNull(name)) return null
    return optString(name).takeIf { it.isNotBlank() }
}

private fun JSONObject.optIntOrNull(name: String): Int? {
    if (!has(name) || isNull(name)) return null
    return optInt(name)
}

private fun JSONObject.optPort(name: String): String {
    if (!has(name) || isNull(name)) return ""
    return optString(name).takeIf { it.isNotBlank() } ?: optInt(name).toString()
}

class CoreBridgeException(
    val code: String,
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
