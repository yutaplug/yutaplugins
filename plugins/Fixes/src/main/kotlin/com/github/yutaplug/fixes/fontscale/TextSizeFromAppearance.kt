package com.github.yutaplug.fixes.fontscale

import android.content.Context
import android.content.res.Configuration
import android.util.DisplayMetrics
import android.util.TypedValue
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.app.AppActivity
import com.discord.stores.StoreStream
import com.discord.utilities.font.FontUtils
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities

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
        val attach = AppActivity::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
        patcher.patch(
            attach,
            PreHook { call ->
                (call.args[0] as? Context)?.let { call.args[0] = withPickedScale(it) }
            },
        )
        // A new size only shows on screens made after it's picked (Discord remakes them), so each new screen is when
        // the sp hook is added or taken off. After Discord's own attachBaseContext, which needs the settings loaded.
        patcher.patch(attach, Hook { updateSpHook() })
        updateSpHook()
    }

    override fun stop(context: Context) {
        synchronized(this) { spHook = null }
    }

    /**
     * The hook on [TypedValue.applyDimension], only there while a size is picked in Appearance. That method converts
     * every size in every layout Android inflates, so with the phone's own size (most people), nothing is hooked.
     */
    private var spHook: Runnable? = null

    private fun updateSpHook() {
        val wanted = pickedPercent() != null
        synchronized(this) {
            if (wanted == (spHook != null)) return
            if (wanted) {
                spHook = patcher.patch(
                    TypedValue::class.java.getDeclaredMethod("applyDimension", Integer.TYPE, java.lang.Float.TYPE, DisplayMetrics::class.java),
                    // Sets a result only for sp; everything else goes on to Android's own method untouched.
                    PreHook { call ->
                        if (call.args[0] != TypedValue.COMPLEX_UNIT_SP) return@PreHook
                        val metrics = call.args[2] as? DisplayMetrics ?: return@PreHook
                        val percent = pickedPercent() ?: return@PreHook
                        call.result = (call.args[1] as Float) * metrics.density * percent / 100f
                    },
                )
            } else {
                spHook?.run()
                spHook = null
            }
        }
    }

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
