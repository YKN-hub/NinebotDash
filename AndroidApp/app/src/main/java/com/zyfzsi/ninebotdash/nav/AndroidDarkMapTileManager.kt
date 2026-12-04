// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.nav

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.zyfzsi.ninebotdash.core.navigation.AmapNavigationException
import com.zyfzsi.ninebotdash.core.navigation.AmapWebServiceClient
import com.zyfzsi.ninebotdash.core.navigation.GeoCoordMath
import com.zyfzsi.ninebotdash.core.navigation.NavigationGeoPoint
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Fetches, dark-styles, and LRU-caches quantized 512x512 Amap static map tiles on Android.
 * Resolves a validated internet `Network` (preferring cellular when Wi-Fi is a no-internet dashboard AP)
 * and scopes all async fetches by generation so `clearCache()` immediately invalidates in-flight work.
 */
class AndroidDarkMapTileManager(private val appContext: Context) {

    data class CachedTile(
        val cell: GeoCoordMath.QuantizedTileCell,
        val bitmap: Bitmap,
        val token: Int
    )

    companion object {
        const val TILE_ZOOM = 17
        const val TILE_SIZE_PX = 1024
        const val GRID_STEP_PX = 128.0
        private const val MAX_CACHED_TILES = 24
        private const val MAX_FAILED_CELLS = 64
        private const val MAX_CONCURRENT_FETCHES = 2

        /** Finds a validated internet network so HTTPS map/route requests still succeed while on a no-internet dashboard AP. */
        fun openInternetConnection(context: Context, url: URL): HttpURLConnection {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                val chosen: Network? = runCatching {
                    @Suppress("DEPRECATION")
                    val nets = cm.allNetworks
                    var cellularFallback: Network? = null
                    var validatedWifi: Network? = null
                    for (net in nets) {
                        val caps = cm.getNetworkCapabilities(net) ?: continue
                        val hasNet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        if (!hasNet) continue
                        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                            cellularFallback = net
                        } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                            validatedWifi = net
                        }
                    }
                    validatedWifi ?: cellularFallback ?: cm.activeNetwork
                }.getOrNull()
                if (chosen != null) {
                    val conn = runCatching { chosen.openConnection(url) as? HttpURLConnection }.getOrNull()
                    if (conn != null) return conn
                }
            }
            return url.openConnection() as HttpURLConnection
        }

        /** Deterministic daylight-to-dark-cockpit pixel transform matching iOS `DarkMapTileProcessor`. */
        fun decodeAndDarkStyle(bytes: ByteArray): Bitmap? {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            val w = raw.width
            val h = raw.height
            if (w <= 0 || h <= 0) {
                raw.recycle()
                return null
            }
            val pixels = IntArray(w * h)
            raw.getPixels(pixels, 0, w, 0, 0, w, h)
            raw.recycle()

            for (i in pixels.indices) {
                val px = pixels[i]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                pixels[i] = transformDaylightMapPixel(r, g, b)
            }
            return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }

        fun transformDaylightMapPixel(r: Int, g: Int, b: Int): Int {
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val sat = maxC - minC
            val lum = (r * 77 + g * 150 + b * 29) ushr 8

            if (b > r + 18 && b > 175 && sat > 18) {
                return Color.argb(255, 44, 88, 140)
            }
            if (g > r + 10 && g >= b + 4 && lum > 150) {
                return Color.argb(255, 52, 100, 72)
            }
            if (r > b + 28 && g > b + 12 && r > 200) {
                return Color.argb(255, 126, 160, 200)
            }
            if (lum >= 249 && sat <= 6) {
                return Color.argb(255, 112, 132, 162)
            }
            if (lum >= 224 && sat <= 18) {
                return Color.argb(255, 70, 88, 112)
            }
            if (lum >= 186) {
                val k = max(0, min(255, 245 - lum))
                val cr = min(255, 62 + (k * 3) / 5)
                val cg = min(255, 80 + (k * 4) / 5)
                val cb = min(255, 104 + k)
                return Color.argb(255, cr, cg, cb)
            }
            val inv = max(0, min(255, 215 - lum))
            val cr = min(190, 80 + inv / 3)
            val cg = min(215, 104 + (inv * 2) / 5)
            val cb = min(245, 138 + inv / 2)
            return Color.argb(255, cr, cg, cb)
        }
    }

    private val lock = Any()
    private val client = AmapWebServiceClient(
        timeoutMs = 10_000,
        connectionOpener = { url -> openInternetConnection(appContext, url) }
    )
    private val executor = Executors.newFixedThreadPool(MAX_CONCURRENT_FETCHES) { r ->
        Thread(r, "NinebotDash-MapTiles").apply { isDaemon = true }
    }
    private val cache = LinkedHashMap<String, CachedTile>(32, 0.75f, true)
    private val inFlight = HashMap<String, Future<*>>()
    private val failedCooldownUntil = HashMap<String, Double>()
    private var nextToken = 1
    private var generation = 1L
    private var lastApiKeyHash = 0
    private var activeTile: CachedTile? = null

    var onLog: ((String) -> Unit)? = null

    fun clearCache() {
        val toCancel = synchronized(lock) {
            generation++
            val futures = ArrayList(inFlight.values)
            inFlight.clear()
            cache.clear()
            failedCooldownUntil.clear()
            activeTile = null
            futures
        }
        toCancel.forEach { it.cancel(true) }
    }

    fun resolveTile(
        gcjPoint: NavigationGeoPoint,
        apiKey: String,
        enabled: Boolean,
        uptimeSec: Double
    ): CachedTile? {
        if (!enabled) return null
        val cleanKey = AmapWebServiceClient.normalizedKey(apiKey)
        if (cleanKey.isEmpty()) return null

        val targetCell = GeoCoordMath.quantizedTileCell(gcjPoint, TILE_ZOOM, GRID_STEP_PX)
        val key = targetCell.cacheKey
        val keyHash = cleanKey.hashCode()

        var fetchGeneration: Long? = null
        var cancelledOld: List<Future<*>> = emptyList()
        val result: CachedTile? = synchronized(lock) {
            if (lastApiKeyHash != 0 && lastApiKeyHash != keyHash) {
                generation++
                cancelledOld = ArrayList(inFlight.values)
                inFlight.clear()
                cache.clear()
                failedCooldownUntil.clear()
                activeTile = null
            }
            lastApiKeyHash = keyHash

            val hit = cache[key]
            if (hit != null) {
                activeTile = hit
                return@synchronized hit
            }
            val cooldown = failedCooldownUntil[key] ?: 0.0
            if (!inFlight.containsKey(key) && inFlight.size < MAX_CONCURRENT_FETCHES && uptimeSec >= cooldown) {
                fetchGeneration = generation
            }
            val prev = activeTile
            if (prev != null) {
                val riderWorld = GeoCoordMath.latLngToWorldPx(gcjPoint, prev.cell.zoom)
                val dx = abs(riderWorld.x - prev.cell.centerWorldPx.x)
                val dy = abs(riderWorld.y - prev.cell.centerWorldPx.y)
                if (dx <= 312.0 && dy <= 312.0) {
                    return@synchronized prev
                }
            }
            null
        }

        cancelledOld.forEach { it.cancel(true) }

        val gen = fetchGeneration
        if (gen != null) {
            val future = executor.submit { fetchAndStyle(targetCell, cleanKey, gen) }
            val stale = synchronized(lock) {
                if (generation != gen || inFlight.containsKey(key)) {
                    true
                } else {
                    inFlight[key] = future
                    false
                }
            }
            if (stale) {
                future.cancel(true)
            }
        }
        return result
    }

    private fun fetchAndStyle(cell: GeoCoordMath.QuantizedTileCell, apiKey: String, expectedGeneration: Long) {
        val key = cell.cacheKey
        try {
            val bytes = client.fetchStaticMapBytes(apiKey, cell.center, cell.zoom, TILE_SIZE_PX)
            if (Thread.currentThread().isInterrupted) return
            val bmp = decodeAndDarkStyle(bytes)
                ?: throw AmapNavigationException("DECODE_ERROR", "地图服务返回格式异常，请稍后重试")
            synchronized(lock) {
                if (generation != expectedGeneration) return
                inFlight.remove(key)
                failedCooldownUntil.remove(key)
                val tok = nextToken++
                val entry = CachedTile(cell, bmp, tok)
                cache[key] = entry
                while (cache.size > MAX_CACHED_TILES) {
                    val eldestKey = cache.entries.firstOrNull()?.key ?: break
                    cache.remove(eldestKey)
                }
                activeTile = entry
            }
        } catch (t: Throwable) {
            if (t is InterruptedException || Thread.currentThread().isInterrupted) {
                synchronized(lock) {
                    if (generation == expectedGeneration) inFlight.remove(key)
                }
                return
            }
            val nowSec = SystemClock.elapsedRealtimeNanos() / 1_000_000_000.0
            val shouldLog = synchronized(lock) {
                if (generation != expectedGeneration) return@synchronized false
                inFlight.remove(key)
                failedCooldownUntil[key] = nowSec + 20.0
                trimFailedCooldownsLocked(nowSec)
                true
            }
            if (shouldLog) {
                val category = (t as? AmapNavigationException)?.diagnosticCategory ?: "tile_error"
                onLog?.invoke("暗黑街道底图加载降级（cell=$key, code=$category）")
            }
        }
    }

    private fun trimFailedCooldownsLocked(nowSec: Double) {
        if (failedCooldownUntil.size <= MAX_FAILED_CELLS) return
        val iter = failedCooldownUntil.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value <= nowSec) iter.remove()
        }
        while (failedCooldownUntil.size > MAX_FAILED_CELLS) {
            val earliest = failedCooldownUntil.minByOrNull { it.value }?.key ?: break
            failedCooldownUntil.remove(earliest)
        }
    }
}
