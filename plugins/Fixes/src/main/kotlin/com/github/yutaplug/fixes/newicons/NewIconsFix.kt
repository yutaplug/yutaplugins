package com.github.yutaplug.fixes.newicons

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import com.aliucord.Utils
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.newicons.NewIcon.Companion.parse

/**
 * Newer Discord's icons in place of 126.21's, everywhere in the app.
 *
 * Android loads drawables far too often to hook it. But it keeps each one it has loaded in a cache and looks there
 * first, so this puts the new icons in that cache ([IconCache]) before a screen asks for the old ones. That costs a
 * few milliseconds when a screen with its own resources opens, and nothing after. An icon's picture is only drawn once
 * something shows it ([NewIcon]).
 *
 * `res/raw/new_icons.txt` says which icon replaces which, with the old one's size and color.
 */
internal class NewIconsFix :
    Fix(
        "NewIcons",
        "Newer icons",
        "Replaces Discord's icons with the ones from newer Discord, everywhere in the app. They keep the old icons' " +
            "colors and sizes. Icons newer Discord has no version of stay the same.",
        requiresRestart = true,
        disabledReason = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) "Needs Android 6 or newer." else null,
    ) {
    override val alsoReplaces get() = listOf("UITweaks")

    override val fixOptions = listOf(ChannelThreadIcons.OPTION)

    private val threadIcons by lazy { ChannelThreadIcons(plugin, FixPatcher(patcher.api)) }

    /** The new icons by the old ones' ids. Android's cache only holds them weakly, so this is what keeps them. */
    private val icons = LinkedHashMap<Int, NewIcon>()

    private var cache: IconCache? = null
    private val screens = Screens()

    override fun start(context: Context) {
        showThreadIcons(isOptionOn(ChannelThreadIcons.OPTION))
        val own = resources ?: return
        val app = Utils.appContext
        load(own, app.resources)
        cache = IconCache()
        fill(app.resources)
        (app.applicationContext as? Application)?.registerActivityLifecycleCallbacks(screens)
        fill((Utils.appActivity as Activity?)?.resources ?: return)
    }

    override fun stop(context: Context) {
        showThreadIcons(false)
        (Utils.appContext.applicationContext as? Application)?.unregisterActivityLifecycleCallbacks(screens)
        // What's in Android's cache goes with the restart.
        cache = null
        icons.clear()
    }

    /** Without restarting the fix, whose icons stay as they are. */
    override fun onOptionChanged(option: FixOption) = showThreadIcons(isOptionOn(option))

    private fun showThreadIcons(on: Boolean) {
        try {
            threadIcons.turn(on)
        } catch (e: Throwable) {
            logger.error("Couldn't change the icons of channels with threads", e)
        }
    }

    private fun load(own: Resources, discord: Resources) {
        val list = own.getIdentifier("new_icons", "raw", "com.github.yutaplug.fixes")
        if (list == 0) throw IllegalStateException("The icon list is missing")
        own.openRawResource(list).bufferedReader().use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                val end = line.indexOf(' ')
                if (end <= 0) continue
                // Not Utils.getResId: some of these names are theme attributes too, and it mixes the two up.
                val id = discord.getIdentifier(line.substring(0, end), "drawable", "com.discord")
                if (id != 0) icons[id] = parse(line.substring(end + 1), own, logger)
            }
        }
    }

    private fun fill(resources: Resources) {
        try {
            if (isFilled(resources)) return
            cache?.fill(resources, icons)
        } catch (e: Throwable) {
            logger.error("Couldn't put the newer icons in place", e)
        }
    }

    /** Android empties the cache when the font size changes, and the Themes plugin when a theme does. */
    private fun isFilled(resources: Resources): Boolean {
        val (id, icon) = icons.entries.firstOrNull() ?: return true
        return icon.drew(resources.getDrawable(id, null))
    }

    private inner class Screens : Application.ActivityLifecycleCallbacks {
        // Before the screen makes its views.
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = fill(activity.resources)

        override fun onActivityStarted(activity: Activity) = fill(activity.resources)

        override fun onActivityResumed(activity: Activity) {}

        override fun onActivityPaused(activity: Activity) {}

        override fun onActivityStopped(activity: Activity) {}

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

        override fun onActivityDestroyed(activity: Activity) {}
    }
}

/** Android's cache of loaded drawables, which each [Resources] has and apps can't normally reach. */
internal class IconCache {
    private val holder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        Resources::class.java.getDeclaredField("mResourcesImpl").apply { isAccessible = true }
    } else {
        null
    }
    private val cacheField = (holder?.type ?: Resources::class.java).getDeclaredField("mDrawableCache").apply { isAccessible = true }

    /** (key, theme, drawable, whether it depends on the theme), with the cache's generation too on newer Android. */
    private val put = methodsOf(cacheField.type).first { method ->
        val types = method.parameterTypes
        method.name == "put" && types.size >= 4 && types[0] == java.lang.Long.TYPE && types.last() == java.lang.Boolean.TYPE
    }.apply { isAccessible = true }

    private val generation = if (put.parameterTypes.size > 4) {
        methodsOf(cacheField.type).first { it.name == "getGeneration" && it.parameterTypes.isEmpty() }.apply { isAccessible = true }
    } else {
        null
    }

    private fun methodsOf(type: Class<*>): List<java.lang.reflect.Method> {
        val found = ArrayList<java.lang.reflect.Method>()
        var current: Class<*>? = type
        while (current != null && current != Any::class.java) {
            found.addAll(current.declaredMethods)
            current = current.superclass
        }
        return found
    }

    fun fill(resources: Resources, icons: Map<Int, NewIcon>) {
        val cache = cacheField.get(if (holder == null) resources else holder.get(resources)) ?: return
        val now = generation?.invoke(cache)
        val value = TypedValue()
        for ((id, icon) in icons) {
            resources.getValue(id, value, true)
            // The key Android looks a drawable up by: which app file it's in, and its place in there.
            val key = (value.assetCookie.toLong() shl 32) or value.data.toLong()
            if (now == null) put.invoke(cache, key, null, icon, false) else put.invoke(cache, key, null, icon, now, false)
        }
    }
}
