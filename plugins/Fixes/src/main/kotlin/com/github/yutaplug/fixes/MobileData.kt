package com.github.yutaplug.fixes

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.aliucord.Utils

internal object MobileData {
    /** Whether the phone's connection right now is mobile data (a VPN over mobile data counts too). */
    @Suppress("DEPRECATION")
    fun isUsed(): Boolean {
        val manager = Utils.appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= 23) {
                isMobile(manager.getNetworkCapabilities(manager.activeNetwork ?: return false) ?: return false)
            } else {
                manager.activeNetworkInfo?.type == ConnectivityManager.TYPE_MOBILE
            }
        } catch (e: Throwable) {
            false
        }
    }

    fun isMobile(caps: NetworkCapabilities): Boolean = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
}
