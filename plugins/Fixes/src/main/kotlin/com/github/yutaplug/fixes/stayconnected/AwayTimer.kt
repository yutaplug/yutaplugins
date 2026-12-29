package com.github.yutaplug.fixes.stayconnected

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.aliucord.Utils

/**
 * Runs [onEnd] once the time is up, also while the phone sleeps, and [onScreenOn] each time the screen turns on until
 * then. Main thread.
 */
internal class AwayTimer(private val onEnd: () -> Unit, private val onScreenOn: () -> Unit) {
    private val timeUp = Runnable { checkTime() }

    /** An [Alarm], typed loosely since older Android versions lack its interface. */
    private var alarm: Any? = null
    private var endsAt = 0L
    private var running = false

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!running) return
            checkTime()
            if (running) onScreenOn()
        }
    }

    /** With null [minutes] there's no end. */
    fun start(minutes: Int?) {
        stop()
        running = true
        endsAt = if (minutes == null) Long.MAX_VALUE else SystemClock.elapsedRealtime() + minutes * 60_000L
        Utils.appContext.registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON))
        if (minutes == null) return
        if (Build.VERSION.SDK_INT >= 24) {
            alarm = Alarm(timeUp).also { it.set(endsAt) }
        } else {
            Utils.mainThread.postDelayed(timeUp, minutes * 60_000L)
        }
    }

    fun stop() {
        if (!running) return
        running = false
        Utils.appContext.unregisterReceiver(screen)
        Utils.mainThread.removeCallbacks(timeUp)
        if (Build.VERSION.SDK_INT >= 24) (alarm as? Alarm)?.cancel()
        alarm = null
    }

    private fun checkTime() {
        if (!running || SystemClock.elapsedRealtime() < endsAt) return
        stop()
        onEnd()
    }
}

@RequiresApi(24)
private class Alarm(private val work: Runnable) : AlarmManager.OnAlarmListener {
    private val manager get() = Utils.appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    /** Within a few minutes of [time], so Android can wake the phone together with other apps' alarms. */
    fun set(time: Long) =
        manager.setWindow(AlarmManager.ELAPSED_REALTIME_WAKEUP, time, WINDOW_MS, "Fixes:StayConnected", this, Utils.mainThread)

    fun cancel() = manager.cancel(this)

    override fun onAlarm() = work.run()

    private companion object {
        const val WINDOW_MS = 5 * 60_000L
    }
}
