// Offscreen AMap SDK vector-map renderer for the headless dashboard Service.
//
// The dashboard pipeline is a pure Canvas->Bitmap->H264 stream with NO Activity and NO
// visible window. The AMap 3D map is normally a GLSurfaceView that needs a real window.
// We host a `TextureMapView` inside a hidden off-screen view (848x480) attached via
// WindowManager so the SDK's render thread runs, then snapshot it with `getMapScreenShot`
// and hand the Bitmap to the existing `AndroidDashboardRenderer.setDynamicMapBackdrop()`
// injection point.
//
// All GL/View work (create, camera moves, snapshot) is posted to the MAIN thread — the map
// view is a real Android View and crashes otherwise. Only the emitted Bitmap crosses back
// to the pipeline thread. If anything fails (no overlay permission, headless render not
// supported, Key rejected), `onBitmap` simply stops firing and the pipeline falls back to
// the legacy static-tile backdrop. This class never throws upward.

package com.zyfzsi.ninebotdash.nav

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.TextureMapView
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.LatLng
import com.zyfzsi.ninebotdash.core.navigation.NavigationGeoPoint

/**
 * Renders a live, rider-centered AMap vector base map offscreen and emits a Bitmap per frame.
 *
 * Call [start] when navigation begins, [update] each pipeline tick with the rider position +
 * heading, [stop] when navigation ends. [onBitmap] is invoked with the latest rendered map.
 */
class AmapSdkMapRenderer(
    private val appContext: Context,
    private val onBitmap: (Bitmap) -> Unit,
    private val onLog: (String) -> Unit = {}
) {
    companion object {
        // ~8fps snapshots: plenty for a low-res TFT map, well below the engine's full rate.
        private const val SNAPSHOT_INTERVAL_MS = 120L
        // Offscreen view must be a real pixel size or GL renders a blank frame. Match the
        // dashboard buffer so the SDK renders at the exact resolution we stream.
        private const val VIEW_W_PX = 848
        private const val VIEW_H_PX = 480
    }

    private val lock = Any()
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var mapView: TextureMapView? = null
    private var aMap: AMap? = null
    private var mainHandlerStarted = false
    @Volatile private var mainHandlerHasLoop = false

    @Volatile private var running = false
    @Volatile private var snapshotInFlight = false
    @Volatile private var lastHeading = 0f
    @Volatile private var lastCenter: LatLng? = null
    @Volatile private var pendingCenter: LatLng? = null
    @Volatile private var pendingHeading: Float? = null
    @Volatile private var lastSnapshotAt = 0L
    @Volatile private var started = false

    /** Start rendering. Safe to call from any thread; GL work is posted to the main thread. */
    fun start() {
        synchronized(lock) {
            if (started) return
            started = true
            running = true
        }
        if (wm == null) {
            onLog("SDK地图启动失败: 无WindowManager")
            running = false
            return
        }
        mainHandler.post {
            try {
                val mv = TextureMapView(appContext)
                val map = mv.map ?: run {
                    onLog("SDK地图启动失败: getMap()==null")
                    running = false
                    return@post
                }
                map.mapType = AMap.MAP_TYPE_NORMAL
                map.uiSettings.isZoomControlsEnabled = false
                map.uiSettings.isCompassEnabled = false
                map.uiSettings.isScaleControlsEnabled = false
                map.uiSettings.isRotateGesturesEnabled = false
                map.uiSettings.isScrollGesturesEnabled = false
                map.uiSettings.isTiltGesturesEnabled = false
                map.isTrafficEnabled = false
                map.showBuildings(false)

                val lp = WindowManager.LayoutParams(
                    VIEW_W_PX, VIEW_H_PX,
                    WindowManager.LayoutParams.TYPE_APPLICATION,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                )
                lp.gravity = Gravity.TOP or Gravity.START
                lp.x = -32000
                lp.y = -32000
                wm.addView(mv, lp)
                mv.onCreate(null)

                mapView = mv
                aMap = map
                mainHandlerStarted = true
                onLog("SDK地图已启动 (TextureMapView 离屏)")
            } catch (t: Throwable) {
                onLog("SDK地图启动异常: ${t.message}")
                running = false
                teardownMain()
            }
            if (running && mainHandlerStarted && !mainHandlerHasLoop) {
                mainHandlerHasLoop = true
                mainHandler.post(mainLoop)
            }
        }
    }

    /**
     * Feed the rider position + heading. Safe from any thread — just records the target;
     * the main-thread loop applies camera moves and snapshots.
     */
    fun update(gcjPoint: NavigationGeoPoint?, headingDegrees: Double) {
        if (!running) return
        if (gcjPoint == null) return
        pendingCenter = LatLng(gcjPoint.latitude, gcjPoint.longitude)
        pendingHeading = headingDegrees.toFloat()
    }

    private val mainLoop = object : Runnable {
        override fun run() {
            if (!running || !mainHandlerStarted) return
            val map = aMap ?: return
            val target = pendingCenter
            if (target != null) {
                val heading = pendingHeading ?: lastHeading
                lastHeading = heading
                val center = lastCenter
                if (center == null || movedEnough(center, target) || Math.abs(heading - (map.cameraPosition?.bearing ?: heading)) > 4f) {
                    lastCenter = target
                    try {
                        map.moveCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder()
                                    .target(target)
                                    .zoom(17f)
                                    .bearing(heading)
                                    .tilt(0f)
                                    .build()
                            )
                        )
                    } catch (_: Throwable) {
                    }
                }
            }
            val now = android.os.SystemClock.uptimeMillis()
            if (!snapshotInFlight && (now - lastSnapshotAt) >= SNAPSHOT_INTERVAL_MS) {
                snapshotInFlight = true
                lastSnapshotAt = now
                snapshot()
            }
            if (running) mainHandler.postDelayed(this, SNAPSHOT_INTERVAL_MS)
        }
    }

    private fun snapshot() {
        val map = aMap ?: run { snapshotInFlight = false; return }
        try {
            map.getMapScreenShot(object : AMap.OnMapScreenShotListener {
                override fun onMapScreenShot(bmp: Bitmap?) {
                    // Full variant below is always called too; ignore the single-arg callback.
                }
                override fun onMapScreenShot(bmp: Bitmap?, status: Int) {
                    snapshotInFlight = false
                    if (bmp != null && bmp.width > 0 && bmp.height > 0 && status != 0) {
                        val copy = bmp.copy(Bitmap.Config.ARGB_8888, false)
                        if (copy != null) {
                            try {
                                onBitmap(copy)
                            } catch (_: Throwable) {
                            }
                        }
                    }
                }
            })
        } catch (t: Throwable) {
            snapshotInFlight = false
        }
    }

    fun stop() {
        synchronized(lock) {
            if (!started) return
            started = false
            running = false
        }
        mainHandler.post {
            mainHandlerHasLoop = false
            mainHandler.removeCallbacksAndMessages(null)
            teardownMain()
        }
    }

    private fun teardownMain() {
        try {
            mapView?.onPause()
            mapView?.onDestroy()
        } catch (_: Throwable) {
        }
        try {
            mapView?.let { mv ->
                if (mv.isAttachedToWindow) wm?.removeView(mv)
            }
        } catch (_: Throwable) {
        }
        mapView = null
        aMap = null
        mainHandlerStarted = false
        lastCenter = null
        pendingCenter = null
    }
}
