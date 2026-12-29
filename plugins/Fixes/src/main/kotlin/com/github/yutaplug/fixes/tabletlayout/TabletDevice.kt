package com.github.yutaplug.fixes.tabletlayout

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display

/**
 * Whether this is a real tablet, for whether Tablet layout is on until someone picks. Unfolded, a foldable's screen is
 * as big as a small tablet's, but people expect their phone's layout on it.
 */
internal object TabletDevice {
    /** The hinge sensor every newer foldable has, since Android 11. */
    private const val HINGE_FEATURE = "android.hardware.sensor.hinge_angle"
    private const val HINGE_SENSOR = 36

    /** The least a tablet's shorter side has, in dp. Android itself draws the line there. */
    private const val SHORT_SIDE = 600

    /** Foldables without the sensor: unfolded they're nearly square (up to 1.2), and no tablet is (from 1.33). */
    private const val LEAST_RATIO = 1.27f

    fun isTablet(context: Context): Boolean = !hasHinge(context) && hasBigScreen(context)

    private fun hasHinge(context: Context): Boolean {
        val packages: PackageManager = context.packageManager
        if (packages.hasSystemFeature(HINGE_FEATURE)) return true
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return false
        val hinge: Sensor? = sensors.getDefaultSensor(HINGE_SENSOR)
        return hinge != null
    }

    /** The screen's own size, not the app's window's. */
    private fun hasBigScreen(context: Context): Boolean {
        val displays = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return false
        val screen = displays.getDisplay(Display.DEFAULT_DISPLAY) ?: return false
        val size = DisplayMetrics()
        @Suppress("DEPRECATION")
        screen.getRealMetrics(size)
        val short = Math.min(size.widthPixels, size.heightPixels)
        val long = Math.max(size.widthPixels, size.heightPixels)
        return short / size.density >= SHORT_SIDE && long.toFloat() / short >= LEAST_RATIO
    }
}
