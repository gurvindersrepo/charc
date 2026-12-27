package com.campus.charcoal.data.transport.wifi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Runtime permission helpers for Android Wi-Fi Direct (Wi-Fi P2P).
 * - Android 13+ (API 33+): NEARBY_WIFI_DEVICES (with neverForLocation)
 * - Android 8–12 (API 26–32): ACCESS_FINE_LOCATION
 */
object WifiDirectPermissions {
    fun requiredPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun hasAllPermissions(context: Context): Boolean =
        requiredPermissions().all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
}
