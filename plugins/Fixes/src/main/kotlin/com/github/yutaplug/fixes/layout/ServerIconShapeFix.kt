package com.github.yutaplug.fixes.layout

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.widgets.guilds.list.GuildListViewHolder
import com.discord.widgets.guilds.list.WidgetGuildListAdapter
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import b.f.g.f.c as Rounding

/**
 * Server icons in the server list are circles (and a rounded square while selected) in 126.21. This gives them, and
 * the Direct Messages button, folders and the small icons in them, and the Favorites star, square corners of a chosen
 * roundness (newer Discord's by default), whether selected or not.
 *
 * Every row the server list binds is gone over afterwards: images get new corners (keeping the overlay color Fresco
 * rounds them with, so animated icons still look right; an image found unrounded is clipped instead), and circle or
 * rounded-square backgrounds
 * (Discord's shape drawables) become rectangles with the same corners. Smaller icons get proportionally smaller corners.
 */
internal class ServerIconShapeFix :
    Fix(
        "SquareServers",
        "Square server icons",
        "Server icons in the server list are rounded squares like in newer Discord instead of circles, along with " +
            "Direct Messages and folders. Pick how rounded their corners are in the options.",
    ) {
    private val cornersChoice = FixChoice(
        "squareServersCorners",
        "Corners",
        "How rounded the icons' corners are.",
        listOf(
            "Like newer Discord (14dp)" to "14",
            "Square" to "0",
            "Slightly rounded (4dp)" to "4",
            "Rounded (8dp)" to "8",
            "Like a selected server in this version (12dp)" to "12",
            "Very rounded (18dp)" to "18",
        ),
        // Newer Discord's server icons share one squircle mask whose corner curves cover 46% of each side; at this
        // version's 46dp icons, it looks closest to plain 14dp corners (about 30% of the icon).
        "14",
    )

    private val dmsOption = FixOption(
        "squareServersDms",
        "Unread DMs too",
        "The avatars of unread direct messages at the top of the server list get the same corners.",
        false,
    )

    override val fixChoices get() = listOf(cornersChoice)
    override val fixOptions get() = listOf(dmsOption)

    /** The list's adapter, to redraw it when the options change or the fix is turned off. */
    private var adapter: WeakReference<WidgetGuildListAdapter>? = null

    /** Each image this rounded: Discord's rounding, and the one this gave it. */
    private val images = WeakHashMap<SimpleDraweeView, Rerounded>()

    /** Each background this squared, with its shape before. */
    private val backgrounds = WeakHashMap<GradientDrawable, Reshaped>()

    /** Discord's server icon size, which [cornersChoice] is for. */
    private var iconSize = 0

    override fun start(context: Context) {
        iconSize = context.resources.getDimensionPixelSize(Utils.getResId("avatar_size_large", "dimen"))
        loggedUnrounded = false
        patcher.patch(
            WidgetGuildListAdapter::class.java.getDeclaredMethod("onBindViewHolder", GuildListViewHolder::class.java, Int::class.javaPrimitiveType),
            // Highest priority: its after-part runs last, after other fixes drew their own rows (and even if one of
            // them replaced the method).
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(param: MethodHookParam) {
                    adapter = WeakReference(param.thisObject as WidgetGuildListAdapter)
                    val holder = param.args[0] as? GuildListViewHolder ?: return
                    try {
                        if (!shapes(holder)) {
                            restore(holder.itemView)
                            return
                        }
                        reshape(holder.itemView, radius(holder.itemView.context))
                    } catch (e: Throwable) {
                        logger.error("Couldn't reshape a server icon", e)
                    }
                }
            },
        )
        redraw()
    }

    override fun stop(context: Context) {
        for (image in ArrayList(images.keys)) giveBack(image)
        for (background in ArrayList(backgrounds.keys)) giveBack(background)
        images.clear()
        backgrounds.clear()
        redraw()
    }

    /**
     * Which rows get the shape: servers (with the Favorites star), folders, the Direct Messages button, and unread
     * DMs with their option. Add a Server, Discover and the other buttons stay round: their circle is drawn in a view
     * wider than the circle, which corners would show as a wide rounded box.
     */
    private fun shapes(holder: GuildListViewHolder): Boolean = when (holder) {
        is GuildListViewHolder.GuildViewHolder,
        is GuildListViewHolder.FolderViewHolder,
        is GuildListViewHolder.FriendsViewHolder,
        -> true
        is GuildListViewHolder.PrivateChannelViewHolder -> isOptionOn(dmsOption)
        else -> false
    }

    override fun onChoiceChanged(choice: FixChoice) = redraw()

    override fun onOptionChanged(option: FixOption) = redraw()

    /**
     * Redraws the server list. Its adapter is only learned when a row is bound, which hasn't happened yet when the
     * fix is just turned on in the settings, so it's then looked for in the open screens (the main one is behind the
     * settings).
     */
    private fun redraw() {
        Utils.mainThread.post {
            val known = adapter?.get() ?: findAdapter()?.also { adapter = WeakReference(it) }
            known?.notifyDataSetChanged()
        }
    }

    private fun findAdapter(): WidgetGuildListAdapter? {
        val screens = ArrayList<android.app.Activity>()
        OpenActivities.front()?.let { screens.add(it) }
        screens.addAll(OpenActivities.inBackground())
        for (screen in screens) {
            val root = screen.window?.peekDecorView() ?: continue
            adapterIn(root)?.let { return it }
        }
        return null
    }

    private fun adapterIn(view: View): WidgetGuildListAdapter? {
        if (view is RecyclerView) (view.adapter as? WidgetGuildListAdapter)?.let { return it }
        if (view is ViewGroup) {
            var i = 0
            while (i < view.childCount) {
                adapterIn(view.getChildAt(i++))?.let { return it }
            }
        }
        return null
    }

    private fun radius(context: Context): Float {
        val dp = choiceOf(cornersChoice).toIntOrNull() ?: 0
        return ThemeUi.dp(context, dp).toFloat()
    }

    /** [view] and everything in it, with [radius] corners at the full icon size. */
    private fun reshape(view: View, radius: Float) {
        val scaled = radius * scaleOf(view)
        if (view is SimpleDraweeView) reround(view, scaled)
        (view.background as? GradientDrawable)?.let { square(it, scaled) }
        if (view is ViewGroup) {
            var i = 0
            while (i < view.childCount) reshape(view.getChildAt(i++), radius)
        }
    }

    /** How big [view] is next to a full server icon: the icons in a folder are a third of the size. */
    private fun scaleOf(view: View): Float {
        val width = view.layoutParams?.width ?: return 1f
        if (width <= 0 || iconSize <= 0 || width >= iconSize) return 1f
        return width.toFloat() / iconSize
    }

    /**
     * New corners for an icon. Rows are reused for other servers, and Discord sets an icon's rounding again on each
     * bind (in a folder it's another color), so what's kept to give back is always Discord's latest, never one from
     * the server shown in the row before.
     *
     * Discord rounds every icon in these rows, but an icon found with no rounding at all (another plugin may draw it
     * differently) still gets corners, clipped from the image itself, and is given back unrounded.
     */
    private fun reround(image: SimpleDraweeView, radius: Float) {
        val hierarchy = image.hierarchy ?: return
        val current: Rounding? = hierarchy.c
        val known = images[image]
        val stillOurs = known != null && current != null && current === known.ours
        if (stillOurs) {
            val corners = current.c
            if (corners != null && corners.isNotEmpty() && corners[0] == radius) return
        }
        val discords = if (stillOurs) known.discords else current
        // Fresco's default method: corners clipped from the image, for an icon Discord didn't round.
        val rounding = Rounding.a(radius)
        if (discords != null) {
            // Same method, overlay color and border as Discord's.
            rounding.a = discords.a
            rounding.d = discords.d
            rounding.e = discords.e
            rounding.f = discords.f
            rounding.g = discords.g
            rounding.h = discords.h
        } else if (!loggedUnrounded) {
            loggedUnrounded = true
            logger.info("A server icon had no rounding; giving it corners anyway")
        }
        hierarchy.s(rounding)
        images[image] = Rerounded(discords, rounding)
    }

    /** Whether [reround] has logged finding an icon with no rounding, once per start, for reports. */
    private var loggedUnrounded = false

    /**
     * A circle or rounded-square background made a rectangle with [radius] corners. What it was is kept to give it
     * back: Discord sets some of them only once, from the layout (the small icons in folders).
     */
    private fun square(background: GradientDrawable, radius: Float) {
        val shape = background.mutate() as GradientDrawable
        if (!backgrounds.containsKey(shape) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            backgrounds[shape] = Reshaped(shape.shape, shape.cornerRadius, cornersOf(shape))
        }
        shape.shape = GradientDrawable.RECTANGLE
        shape.cornerRadius = radius
    }

    /**
     * [shape]'s own corner radii, or null when it has one radius for all corners. Before Android 12 the getter
     * clones the array without checking it, so it throws a NullPointerException instead of returning null.
     */
    private fun cornersOf(shape: GradientDrawable): FloatArray? = try {
        shape.cornerRadii
    } catch (e: NullPointerException) {
        null
    }

    /** Gives back Discord's rounding and backgrounds to [view] and everything in it. */
    private fun restore(view: View) {
        if (view is SimpleDraweeView) giveBack(view)
        (view.background as? GradientDrawable)?.let { giveBack(it) }
        if (view is ViewGroup) {
            var i = 0
            while (i < view.childCount) restore(view.getChildAt(i++))
        }
    }

    private fun giveBack(image: SimpleDraweeView) {
        val known = images.remove(image) ?: return
        val hierarchy = image.hierarchy ?: return
        // Only if it's still this fix's: otherwise Discord has already set its own since.
        if (hierarchy.c === known.ours) hierarchy.s(known.discords)
    }

    private fun giveBack(background: GradientDrawable) {
        val before = backgrounds.remove(background) ?: return
        background.shape = before.shape
        val radii = before.radii
        if (radii != null) background.cornerRadii = radii else background.cornerRadius = before.radius
    }

    /** [discords] is null for an icon Discord drew unrounded. */
    private class Rerounded(val discords: Rounding?, val ours: Rounding)

    private class Reshaped(val shape: Int, val radius: Float, val radii: FloatArray?)
}
