// One-shot AMap SDK bootstrap: privacy compliance + runtime API key injection.
//
// SDK 8.1.0+ requires privacy-agreement calls before any map operation, otherwise MapView
// renders a white screen. We also set the SDK key at runtime (rather than via manifest
// meta-data) so the key can come from the encrypted Keystore, not be baked into the APK.

package com.zyfzsi.ninebotdash.nav

import android.content.Context
import android.util.Log
import com.amap.api.maps.MapsInitializer

object AmapSdkInitializer {
    @Volatile private var initialized = false
    @Volatile private var lastKey: String? = null

    /**
     * Must be called on the app's main thread before any TextureMapView is created.
     * Returns true when the SDK is ready to render with [key].
     */
    @Synchronized
    fun ensure(key: String, context: Context): Boolean {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return false
        if (initialized && lastKey == trimmed) return true
        return try {
            // SDK 8.1.0+ privacy compliance — both calls required, no-ops on older versions.
            MapsInitializer.updatePrivacyShow(context, true, true)
            MapsInitializer.updatePrivacyAgree(context, true)
            MapsInitializer.setApiKey(trimmed)
            initialized = true
            lastKey = trimmed
            true
        } catch (t: Throwable) {
            Log.w("AmapSdkInit", "SDK init failed: ${t.message}")
            false
        }
    }

    fun reset() {
        initialized = false
        lastKey = null
    }
}
