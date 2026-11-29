package com.github.yutaplug.fixes.fontscale

import android.content.Context
import android.content.res.Configuration
import android.util.DisplayMetrics
import android.util.TypedValue
import com.aliucord.patcher.InsteadHook
import com.aliucord.patcher.PreHook
import com.discord.app.AppActivity
import com.discord.stores.StoreStream
import com.discord.utilities.font.FontUtils
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import de.robv.android.xposed.XposedBridge

/**
 * The font size picked in Appearance does nothing in 126.21: each screen changes the font scale of the configuration
 * its context already uses, then asks Android for a context with that same configuration, which Android sees as
 * unchanged. Here each screen starts from a fresh configuration with the picked scale instead.
 *
 * Sizes in sp also grow by exactly the picked percentage, as Discord meant them to: newer Android grows large text
 * less than small text, and some phones ignore an app's own font scale altogether.
 */
internal class TextSizeFromAppearance :
    Fix(
        "FontScaleFix",
        "Font scaling",
        "Fixes the font scaling option in Appearance not changing the size of text.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            AppActivity::class.java.getDeclaredMethod("attachBaseContext", Context::class.java),
            PreHook { call ->
                (call.args[0] as? Context)?.let { call.args[0] = withPickedScale(it) }
            },
        )
        patcher.patch(
            TypedValue::class.java.getDeclaredMethod("applyDimension", Integer.TYPE, java.lang.Float.TYPE, DisplayMetrics::class.java),
            InsteadHook { call ->
                val percent = if (call.args[0] == TypedValue.COMPLEX_UNIT_SP) pickedPercent() else null
                val metrics = call.args[2] as? DisplayMetrics
                if (percent == null || metrics == null) {
                    XposedBridge.invokeOriginalMethod(call.method, null, call.args)
                } else {
                    (call.args[1] as Float) * metrics.density * percent / 100f
                }
            },
        )
    }

    override fun stop(context: Context) {}

    /**
     * A screen that comes back with another font scale than it was made with is made again by Discord (it compares
     * `AppActivity.q`), as after changing the size in Appearance. The screens behind this one get a scale that can't
     * match, so they're made again with the change when you go back to them.
     */
    override fun onToggled() {
        for (screen in OpenActivities.inBackground()) (screen as? AppActivity)?.q = Int.MIN_VALUE
    }

    private fun withPickedScale(base: Context): Context {
        val fresh = Configuration(base.resources.configuration)
        fresh.fontScale = FontUtils.INSTANCE.getTargetFontScaleFloat(base)
        return base.createConfigurationContext(fresh)
    }

    /** The percentage picked in Appearance, within Discord's limits, or null for the phone's own size. */
    private fun pickedPercent(): Int? {
        val picked = try {
            StoreStream.getUserSettingsSystem().fontScale
        } catch (_: Throwable) {
            // Settings not loaded yet.
            return null
        }
        if (picked == FontUtils.USE_SYSTEM_FONT_SCALE) return null
        return Math.min(FontUtils.MAX_FONT_SCALING, Math.max(FontUtils.MIN_FONT_SCALING, picked))
    }
}
