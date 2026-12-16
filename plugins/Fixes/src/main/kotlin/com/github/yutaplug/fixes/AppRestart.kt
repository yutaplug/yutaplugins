package com.github.yutaplug.fixes

import android.content.Context
import android.content.Intent
import com.aliucord.Utils
import kotlin.system.exitProcess

/**
 * Restarts the app. Not through Aliucord's `Utils.restartAliucord`: some Aliucord builds people run (custom and old
 * ones) don't have it, and calling it there crashes with a `NoSuchMethodError`.
 */
internal object AppRestart {
    fun now(context: Context) {
        val launcher = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component
        // Without a screen to open again, closing the app would look like a crash.
        if (launcher == null) {
            Utils.showToast("Couldn't restart. Close and reopen the app yourself.")
            return
        }
        context.startActivity(Intent.makeRestartActivityTask(launcher))
        exitProcess(0)
    }
}
