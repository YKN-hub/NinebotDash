// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.core.navigation

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class AmapNavigationException(
    val code: String,
    override val message: String
) : Exception(message) {
    /** Safe allowlisted category tag for diagnostic logs ONLY (never contains raw keys, URLs, or provider text). */
    val diagnosticCategory: String
        get() = code.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' }
            .ifEmpty { "service_error" }
}

/**
 * Pure Kotlin JVM client for Amap Web Service cycling & e-bike navigation.
 * Zero third-party dependencies (includes strict built-in RFC 8259 JSON parser so `:core` stays Android-free).
 */
class AmapWebServiceClient(
    private val timeoutMs: Int = 10_000,
    private val connectionOpener: ((URL) -> HttpURLConnection)? = null
) {
    companion object {
        const val BASE_URL = "https://restapi.amap.com"

        fun normalizedKey(raw: String): String = raw.trim()

        fun isPlausibleKey(raw: String): Boolean {
            val k = normalizedKey(raw)
            if (k.length !in 16..64) return false
            return k.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }
        }

        /** Maps Amap `infocode` to fixed plain Chinese messages (NEVER forwards raw provider `info` text). */
        fun friendlyErrorMessage(infocode: String, rawInfo: String = ""): String {
            @Suppress("UNUSED_VARIABLE")
            val ignored = rawInfo
            return when (infocode) {
                "10001" -> "高德 Key 无效或已停用，请核对后重新保存"
                "10002" -> "当前高德 Key 未开通该地图服务权限"
                "10003" -> "高德 Key 今日免费额度已用完，请明日再试"
                "10004" -> "请求过于频繁，请稍后再试"
                "10009" -> "Key 类型不匹配：请在高德控制台新建服务平台为「Web服务」的 Key"
                "10010", "10011", "10012" -> "高德 Key 访问受限，请检查控制台白名单或权限设置"
                "10020", "10021" -> "高德 Key 账号额度受限，请检查控制台实名认证状态"
                "20800" -> "起终点距离过远，超出骑行规划范围"
                "20801" -> "起点或终点附近未找到可骑行道路，请微调地点重试"
                "20802" -> "骑行路线规划失败，请换个目的地重试"
                "20803" -> "起终点距离过近，无需规划骑行路线"
                else -> "高德地图服务暂不可用，请稍后重试"
            }
        }

        fun buildStaticMapUrl(
            rawKey: String,
            centerGcj02: NavigationGeoPoint,
            zoom: Int = 16,
            sizePx: Int = 1024
        ): String? {
            val key = normalizedKey(rawKey)
            if (key.isEmpty()) return null
            val z = max(3, min(17, zoom))
            val loc = encodeQueryComponent(centerGcj02.amapLngLatString)
            val k = encodeQueryComponent(key)
            return "$BASE_URL/v3/staticmap?key=$k&location=$loc&zoom=$z&size=${sizePx}*${sizePx}&scale=1"
        }

        private fun encodeQueryComponent(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        // MARK: - Pure Offline-Testable Parsers

        fun parseInputTipsResponse(
            jsonText: String,
            nearGcj02: NavigationGeoPoint? = null
        ): List<NavigationPOI> {
            val root = parseJsonObject(jsonText)
            checkStatus(root)
            val tips = root["tips"] as? List<*> ?: return emptyList()
            val out = ArrayList<NavigationPOI>(tips.size)
            for ((idx, entry) in tips.withIndex()) {
                val item = entry as? Map<*, *> ?: continue
                val locStr = stringVal(item["location"])
                val coord = NavigationGeoPoint.parseAmapLngLat(locStr) ?: continue
                val name = stringVal(item["name"])
                if (name.isEmpty()) continue
                val id = stringVal(item["id"]).ifEmpty { "tip_${idx}_$locStr" }
                val address = stringVal(item["address"])
                val district = stringVal(item["district"])
                val dist = nearGcj02?.let { GeoCoordMath.haversineMeters(it, coord) }
                out.add(NavigationPOI(id, name, address, district, coord, dist))
            }
            return out
        }

        fun parsePlaceTextResponse(
            jsonText: String,
            nearGcj02: NavigationGeoPoint? = null
        ): List<NavigationPOI> {
            val root = parseJsonObject(jsonText)
            checkStatus(root)
            val pois = root["pois"] as? List<*> ?: return emptyList()
            val out = ArrayList<NavigationPOI>(pois.size)
            for ((idx, entry) in pois.withIndex()) {
                val item = entry as? Map<*, *> ?: continue
                val locStr = stringVal(item["location"])
                val coord = NavigationGeoPoint.parseAmapLngLat(locStr) ?: continue
                val name = stringVal(item["name"])
                if (name.isEmpty()) continue
                val id = stringVal(item["id"]).ifEmpty { "poi_${idx}_$locStr" }
                val address = stringVal(item["address"])
                val city = stringVal(item["cityname"])
                val ad = stringVal(item["adname"])
                val district = when {
                    ad.isEmpty() -> city
                    city.isEmpty() || city == ad -> ad
                    else -> "$city$ad"
                }
                val dist = nearGcj02?.let { GeoCoordMath.haversineMeters(it, coord) }
                out.add(NavigationPOI(id, name, address, district, coord, dist))
            }
            return out
        }

        fun parseDirectionV5Response(
            jsonText: String,
            mode: NavigationTravelMode,
            fallbackOrigin: NavigationGeoPoint,
            fallbackDestination: NavigationGeoPoint,
            destinationName: String
        ): NavigationRoute {
            val root = parseJsonObject(jsonText)
            checkStatus(root)
            val routeObj = root["route"] as? Map<*, *>
                ?: throw AmapNavigationException("EMPTY_ROUTE", "未找到可用骑行路线，请换个目的地重试")
            val paths = routeObj["paths"] as? List<*>
            val bestPath = paths?.firstOrNull() as? Map<*, *>
                ?: throw AmapNavigationException("EMPTY_ROUTE", "未找到可用骑行路线，请换个目的地重试")

            val origin = NavigationGeoPoint.parseAmapLngLat(stringVal(routeObj["origin"])) ?: fallbackOrigin
            val dest = NavigationGeoPoint.parseAmapLngLat(stringVal(routeObj["destination"])) ?: fallbackDestination
            val pathDist = finiteNonNegativeDouble(bestPath["distance"]) ?: 0.0
            val pathCost = bestPath["cost"] as? Map<*, *>
            val pathDur = finiteNonNegativeDouble(bestPath["duration"])
                ?: finiteNonNegativeDouble(pathCost?.get("duration"))
                ?: 0.0

            val rawSteps = bestPath["steps"] as? List<*> ?: emptyList<Any>()
            val steps = ArrayList<NavigationRouteStep>(rawSteps.size)
            var sumDist = 0.0
            var sumDur = 0.0

            for (rawStep in rawSteps) {
                val stepObj = rawStep as? Map<*, *> ?: continue
                val instruction = stringVal(stepObj["instruction"])
                val roadName = stringVal(stepObj["road_name"])
                val orientation = stringVal(stepObj["orientation"])
                val poly = parsePolyline(stringVal(stepObj["polyline"]))
                if (poly.isEmpty()) continue

                val geoLen = polylineLengthMeters(poly)
                val parsedDist = finiteNonNegativeDouble(stepObj["step_distance"])
                    ?: finiteNonNegativeDouble(stepObj["distance"])
                    ?: 0.0
                val stepDist = if (parsedDist > 0.0) parsedDist else geoLen
                val stepCost = stepObj["cost"] as? Map<*, *>
                val stepDur = finiteNonNegativeDouble(stepCost?.get("duration"))
                    ?: finiteNonNegativeDouble(stepObj["duration"])
                    ?: max(1.0, stepDist / if (mode == NavigationTravelMode.ELECTROBIKE) 5.5 else 3.8)
                val naviObj = stepObj["navi"] as? Map<*, *>
                val rawAction = stringVal(naviObj?.get("action")).ifEmpty { stringVal(stepObj["action"]) }
                val assistAction = stringVal(naviObj?.get("assistant_action")).ifEmpty { stringVal(stepObj["assistant_action"]) }
                val maneuver = NavigationManeuver.fromAmapAction(rawAction, assistAction, instruction)
                sumDist += stepDist
                sumDur += stepDur
                steps.add(
                    NavigationRouteStep(
                        instruction = instruction,
                        roadName = roadName,
                        orientation = orientation,
                        distanceMeters = stepDist,
                        durationSeconds = stepDur,
                        maneuver = maneuver,
                        rawAction = rawAction,
                        polyline = poly
                    )
                )
            }

            if (steps.isEmpty()) {
                throw AmapNavigationException("EMPTY_ROUTE", "未找到可用骑行路线，请换个目的地重试")
            }

            return NavigationRoute(
                travelMode = mode,
                origin = origin,
                destination = dest,
                destinationName = destinationName.ifEmpty { "目的地" },
                totalDistanceMeters = if (pathDist > 0.0) pathDist else sumDist,
                totalDurationSeconds = if (pathDur > 0.0) pathDur else sumDur,
                steps = steps
            )
        }

        fun parsePolyline(raw: String): List<NavigationGeoPoint> {
            if (raw.isEmpty()) return emptyList()
            val pairs = raw.split(';')
            val pts = ArrayList<NavigationGeoPoint>(pairs.size)
            for (pair in pairs) {
                val pt = NavigationGeoPoint.parseAmapLngLat(pair) ?: continue
                val last = pts.lastOrNull()
                if (last != null && abs(last.latitude - pt.latitude) < 1e-7 && abs(last.longitude - pt.longitude) < 1e-7) {
                    continue
                }
                pts.add(pt)
            }
            return pts
        }

        private fun polylineLengthMeters(pts: List<NavigationGeoPoint>): Double {
            if (pts.size < 2) return 0.0
            var total = 0.0
            for (i in 0 until pts.size - 1) {
                total += GeoCoordMath.haversineMeters(pts[i], pts[i + 1])
            }
            return total
        }

        private fun checkStatus(root: Map<String, Any?>) {
            val status = stringVal(root["status"])
            if (status == "1") return
            val infocode = stringVal(root["infocode"])
            throw AmapNavigationException(
                code = if (infocode.isEmpty()) "SERVICE_ERROR" else "infocode_$infocode",
                message = friendlyErrorMessage(infocode)
            )
        }

        private fun stringVal(raw: Any?): String = when (raw) {
            is String -> raw.trim()
            is Number -> raw.toString()
            else -> ""
        }

        private fun finiteNonNegativeDouble(raw: Any?): Double? = when (raw) {
            is Number -> raw.toDouble().takeIf { it.isFinite() && it >= 0.0 && it <= 1e8 }
            is String -> raw.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 && it <= 1e8 }
            else -> null
        }

        @Suppress("UNCHECKED_CAST")
        internal fun parseJsonObject(text: String): Map<String, Any?> {
            val parsed = try {
                MiniJsonParser(text).parse()
            } catch (_: Throwable) {
                throw AmapNavigationException("PARSE_ERROR", "地图服务返回格式异常，请稍后重试")
            }
            return parsed as? Map<String, Any?>
                ?: throw AmapNavigationException("INVALID_RESPONSE", "地图服务返回格式异常，请稍后重试")
        }
    }

    // MARK: - Live Synchronous Requests (call off main thread)

    /** Verifies BOTH place search and cycling routing permission on the user's Key. */
    fun validateKey(rawKey: String) {
        val key = normalizedKey(rawKey)
        if (key.isEmpty()) throw AmapNavigationException("MISSING_KEY", "请先配置您自己的高德地图 Key")
        if (!isPlausibleKey(key)) throw AmapNavigationException("INVALID_KEY", "高德地图 Key 格式无效，请检查是否完整复制")
        searchInputTips(key, "天安门", null)
        val probeOrigin = NavigationGeoPoint(39.9977, 116.4806)
        val probeDest = NavigationGeoPoint(39.9997, 116.4806)
        planCyclingRoute(key, probeOrigin, probeDest, "验证路线", NavigationTravelMode.ELECTROBIKE)
    }

    fun searchInputTips(
        rawKey: String,
        keywords: String,
        nearGcj02: NavigationGeoPoint?
    ): List<NavigationPOI> {
        val key = normalizedKey(rawKey)
        if (key.isEmpty()) throw AmapNavigationException("MISSING_KEY", "请先配置您自己的高德地图 Key")
        val q = keywords.trim()
        if (q.isEmpty()) return emptyList()

        val params = LinkedHashMap<String, String>()
        params["key"] = key
        params["keywords"] = q
        params["datatype"] = "poi"
        if (nearGcj02 != null) {
            params["location"] = nearGcj02.amapLngLatString
        }
        val body = httpGetText("/v3/assistant/inputtips", params)
        return parseInputTipsResponse(body, nearGcj02)
    }

    /** Searches POIs with documented `/v5/place/around` locality bias first, falling back to `/v5/place/text`. */
    fun searchPlaceText(
        rawKey: String,
        keywords: String,
        nearGcj02: NavigationGeoPoint?,
        pageSize: Int = 15
    ): List<NavigationPOI> {
        val key = normalizedKey(rawKey)
        if (key.isEmpty()) throw AmapNavigationException("MISSING_KEY", "请先配置您自己的高德地图 Key")
        val q = keywords.trim()
        if (q.isEmpty()) return emptyList()
        val clampedPage = max(1, min(25, pageSize)).toString()

        if (nearGcj02 != null) {
            val aroundParams = LinkedHashMap<String, String>()
            aroundParams["key"] = key
            aroundParams["keywords"] = q
            aroundParams["location"] = nearGcj02.amapLngLatString
            aroundParams["radius"] = "50000"
            aroundParams["sortrule"] = "weight"
            aroundParams["page_size"] = clampedPage
            val localHits = runCatching {
                val aroundBody = httpGetText("/v5/place/around", aroundParams)
                parsePlaceTextResponse(aroundBody, nearGcj02)
            }.getOrNull()
            if (!localHits.isNullOrEmpty()) {
                return localHits
            }
        }

        val params = LinkedHashMap<String, String>()
        params["key"] = key
        params["keywords"] = q
        params["page_size"] = clampedPage
        val body = httpGetText("/v5/place/text", params)
        return parsePlaceTextResponse(body, nearGcj02)
    }

    fun planCyclingRoute(
        rawKey: String,
        originGcj02: NavigationGeoPoint,
        destinationGcj02: NavigationGeoPoint,
        destinationName: String,
        mode: NavigationTravelMode
    ): NavigationRoute {
        val key = normalizedKey(rawKey)
        if (key.isEmpty()) throw AmapNavigationException("MISSING_KEY", "请先配置您自己的高德地图 Key")

        val path = if (mode == NavigationTravelMode.ELECTROBIKE) {
            "/v5/direction/electrobike"
        } else {
            "/v5/direction/bicycling"
        }
        val params = LinkedHashMap<String, String>()
        params["key"] = key
        params["origin"] = originGcj02.amapLngLatString
        params["destination"] = destinationGcj02.amapLngLatString
        params["show_fields"] = "cost,navi,polyline"

        val body = httpGetText(path, params)
        return parseDirectionV5Response(body, mode, originGcj02, destinationGcj02, destinationName)
    }

    fun fetchStaticMapBytes(
        rawKey: String,
        centerGcj02: NavigationGeoPoint,
        zoom: Int = 16,
        sizePx: Int = 1024
    ): ByteArray {
        val urlStr = buildStaticMapUrl(rawKey, centerGcj02, zoom, sizePx)
            ?: throw AmapNavigationException("MISSING_KEY", "请先配置您自己的高德地图 Key")
        val bytes = httpGetBytes(URL(urlStr))
        val isPng = bytes.size > 16 &&
            (bytes[0].toInt() and 0xFF) == 0x89 &&
            bytes[1].toInt() == 0x50 &&
            bytes[2].toInt() == 0x4E &&
            bytes[3].toInt() == 0x47
        val isJpg = bytes.size > 16 &&
            (bytes[0].toInt() and 0xFF) == 0xFF &&
            (bytes[1].toInt() and 0xFF) == 0xD8
        if (!isPng && !isJpg) {
            val txt = String(bytes, StandardCharsets.UTF_8)
            val obj = runCatching { parseJsonObject(txt) }.getOrNull()
            if (obj != null) {
                val code = stringVal(obj["infocode"])
                throw AmapNavigationException(
                    if (code.isEmpty()) "STATICMAP_ERR" else "infocode_$code",
                    friendlyErrorMessage(code)
                )
            }
            throw AmapNavigationException("INVALID_RESPONSE", "地图服务返回格式异常，请稍后重试")
        }
        return bytes
    }

    /** Shared HTTPS GET used by navigation and the weather data source (`core.weather`). */
    fun httpGetText(path: String, params: Map<String, String>): String {
        val query = params.entries.joinToString("&") { (k, v) ->
            "${encodeQueryComponent(k)}=${encodeQueryComponent(v)}"
        }
        val bytes = httpGetBytes(URL("$BASE_URL$path?$query"))
        return String(bytes, StandardCharsets.UTF_8)
    }

    private fun httpGetBytes(url: URL): ByteArray {
        val deadlineNanos = System.nanoTime() + (timeoutMs.toLong() + 4_000L) * 1_000_000L
        var lastEx: AmapNavigationException = AmapNavigationException("NETWORK", "网络连接失败，请检查手机网络后重试")
        for (attempt in 0 until 2) {
            if (Thread.currentThread().isInterrupted) {
                throw AmapNavigationException("CANCELLED", "请求已取消")
            }
            val remainingMs = ((deadlineNanos - System.nanoTime()) / 1_000_000L).toInt()
            if (remainingMs <= 100) {
                throw AmapNavigationException("TIMEOUT", "网络连接超时，请稍后重试")
            }
            val conn = try {
                connectionOpener?.invoke(url) ?: (url.openConnection() as HttpURLConnection)
            } catch (_: Throwable) {
                lastEx = AmapNavigationException("NETWORK", "网络连接失败，请检查手机网络后重试")
                if (attempt == 0) continue
                throw lastEx
            }
            try {
                conn.requestMethod = "GET"
                val stepTimeout = min(timeoutMs, max(500, remainingMs))
                conn.connectTimeout = stepTimeout
                conn.readTimeout = stepTimeout
                conn.useCaches = false
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw AmapNavigationException("http_$code", "地图服务暂时无响应，请稍后重试")
                }
                val stream = conn.inputStream
                val bos = ByteArrayOutputStream(4096)
                val buf = ByteArray(4096)
                stream?.use { inp ->
                    while (true) {
                        if (Thread.currentThread().isInterrupted) {
                            throw AmapNavigationException("CANCELLED", "请求已取消")
                        }
                        if (System.nanoTime() > deadlineNanos) {
                            throw AmapNavigationException("TIMEOUT", "网络连接超时，请稍后重试")
                        }
                        val n = inp.read(buf)
                        if (n <= 0) break
                        bos.write(buf, 0, n)
                    }
                }
                return bos.toByteArray()
            } catch (e: AmapNavigationException) {
                throw e
            } catch (_: SocketTimeoutException) {
                throw AmapNavigationException("TIMEOUT", "网络连接超时，请稍后重试")
            } catch (_: IOException) {
                // Retry once to pick up a newly validated cellular/Wi-Fi network path on handoff.
                lastEx = AmapNavigationException("NETWORK", "网络连接失败，请检查手机网络后重试")
                if (attempt == 0 && System.nanoTime() + 1_500_000_000L < deadlineNanos) {
                    continue
                }
                throw lastEx
            } catch (_: Throwable) {
                throw AmapNavigationException("NETWORK", "网络连接失败，请检查手机网络后重试")
            } finally {
                runCatching { conn.disconnect() }
            }
        }
        throw lastEx
    }
}

/** Strict zero-dependency RFC 8259 JSON parser for pure JVM `:core`. */
internal class MiniJsonParser(private val s: String) {
    private var pos = 0

    fun parse(): Any? {
        skipWs()
        val v = parseValue()
        skipWs()
        if (pos != s.length) throw IllegalArgumentException("Trailing content")
        return v
    }

    private fun parseValue(): Any? {
        skipWs()
        if (pos >= s.length) throw IllegalArgumentException("Unexpected end of JSON")
        return when (s[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> { expect("true"); true }
            'f' -> { expect("false"); false }
            'n' -> { expect("null"); null }
            '-', in '0'..'9' -> parseNumber()
            else -> throw IllegalArgumentException("Unexpected character")
        }
    }

    private fun parseObject(): Map<String, Any?> {
        pos++ // '{'
        val map = LinkedHashMap<String, Any?>()
        skipWs()
        if (pos < s.length && s[pos] == '}') {
            pos++
            return map
        }
        while (pos < s.length) {
            skipWs()
            val key = parseString()
            skipWs()
            if (pos >= s.length || s[pos] != ':') throw IllegalArgumentException("Expected ':'")
            pos++
            map[key] = parseValue()
            skipWs()
            if (pos < s.length && s[pos] == ',') {
                pos++
                continue
            }
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            throw IllegalArgumentException("Expected ',' or '}'")
        }
        throw IllegalArgumentException("Unterminated object")
    }

    private fun parseArray(): List<Any?> {
        pos++ // '['
        val list = ArrayList<Any?>()
        skipWs()
        if (pos < s.length && s[pos] == ']') {
            pos++
            return list
        }
        while (pos < s.length) {
            list.add(parseValue())
            skipWs()
            if (pos < s.length && s[pos] == ',') {
                pos++
                continue
            }
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            throw IllegalArgumentException("Expected ',' or ']'")
        }
        throw IllegalArgumentException("Unterminated array")
    }

    private fun parseString(): String {
        if (pos >= s.length || s[pos] != '"') throw IllegalArgumentException("Expected '\"'")
        pos++
        val sb = StringBuilder()
        while (pos < s.length) {
            val ch = s[pos++]
            if (ch == '"') return sb.toString()
            if (ch.code < 0x20) throw IllegalArgumentException("Unescaped control char")
            if (ch == '\\') {
                if (pos >= s.length) throw IllegalArgumentException("Unterminated escape")
                when (s[pos++]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        val unit = parseHex4()
                        val c = unit.toChar()
                        if (Character.isHighSurrogate(c)) {
                            if (pos + 2 > s.length || s[pos] != '\\' || s[pos + 1] != 'u') {
                                throw IllegalArgumentException("Lone high surrogate")
                            }
                            pos += 2
                            val low = parseHex4().toChar()
                            if (!Character.isLowSurrogate(low)) {
                                throw IllegalArgumentException("Invalid low surrogate")
                            }
                            sb.append(c)
                            sb.append(low)
                        } else if (Character.isLowSurrogate(c)) {
                            throw IllegalArgumentException("Lone low surrogate")
                        } else {
                            sb.append(c)
                        }
                    }
                    else -> throw IllegalArgumentException("Invalid escape")
                }
            } else {
                sb.append(ch)
            }
        }
        throw IllegalArgumentException("Unterminated string")
    }

    private fun parseHex4(): Int {
        if (pos + 4 > s.length) throw IllegalArgumentException("Invalid unicode escape")
        var v = 0
        for (i in 0 until 4) {
            val c = s[pos++]
            val d = when (c) {
                in '0'..'9' -> c - '0'
                in 'a'..'f' -> c - 'a' + 10
                in 'A'..'F' -> c - 'A' + 10
                else -> throw IllegalArgumentException("Invalid hex digit")
            }
            v = (v shl 4) or d
        }
        return v
    }

    private fun parseNumber(): Number {
        val start = pos
        if (pos < s.length && s[pos] == '-') pos++
        if (pos >= s.length) throw IllegalArgumentException("Invalid number")
        if (s[pos] == '0') {
            pos++
            if (pos < s.length && s[pos] in '0'..'9') {
                throw IllegalArgumentException("Leading zero not allowed")
            }
        } else if (s[pos] in '1'..'9') {
            while (pos < s.length && s[pos] in '0'..'9') pos++
        } else {
            throw IllegalArgumentException("Expected digit")
        }
        var isFloat = false
        if (pos < s.length && s[pos] == '.') {
            isFloat = true
            pos++
            val fracStart = pos
            while (pos < s.length && s[pos] in '0'..'9') pos++
            if (pos == fracStart) throw IllegalArgumentException("Empty fraction")
        }
        if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
            isFloat = true
            pos++
            if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
            val expStart = pos
            while (pos < s.length && s[pos] in '0'..'9') pos++
            if (pos == expStart) throw IllegalArgumentException("Empty exponent")
        }
        val token = s.substring(start, pos)
        val num: Number = if (isFloat) {
            val d = token.toDouble()
            if (!d.isFinite()) throw IllegalArgumentException("Non-finite number")
            d
        } else {
            token.toLongOrNull() ?: token.toDouble().also {
                if (!it.isFinite()) throw IllegalArgumentException("Non-finite number")
            }
        }
        return num
    }

    private fun expect(lit: String) {
        if (!s.startsWith(lit, pos)) throw IllegalArgumentException("Expected $lit")
        pos += lit.length
    }

    private fun skipWs() {
        while (pos < s.length && (s[pos] == ' ' || s[pos] == '\n' || s[pos] == '\r' || s[pos] == '\t')) {
            pos++
        }
    }
}
