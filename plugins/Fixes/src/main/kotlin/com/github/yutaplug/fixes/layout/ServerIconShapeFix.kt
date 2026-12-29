package com.github.yutaplug.fixes.layout

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.guilds.list.FolderItemDecoration
import com.discord.widgets.guilds.list.GuildListViewHolder
import com.discord.widgets.guilds.list.WidgetGuildListAdapter
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import b.f.g.f.c as Rounding

/**
 * Server icons in the server list are circles (and a rounded square while selected) in 126.21. This gives them, and
 * the Direct Messages button, folders and the small icons in them, the Favorites star, and the buttons under the
 * servers (Add a Server, Discover), square corners of a chosen roundness (newer Discord's by default), whether
 * selected or not.
 *
 * Every row the server list binds is gone over afterwards: images get new corners (keeping the overlay color Fresco
 * rounds them with, so animated icons still look right; an image found unrounded is clipped instead), and circle or
 * rounded-square backgrounds
 * (Discord's shape drawables) become rectangles with the same corners. Smaller icons get proportionally smaller corners,
 * and the backgrounds the list draws behind folders get newer Discord's folder corners, with the small icons in a closed
 * folder rounder on the corner that faces the folder's.
 */
internal class ServerIconShapeFix :
    Fix(
        "SquareServers",
        "Square server icons",
        "Server icons in the server list are rounded squares like in newer Discord instead of circles, along with " +
            "Direct Messages, folders, Add a Server and Discover. Pick how rounded their corners are in the options.",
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
    private val folderIconsOption = FixOption(
        "squareServersFolderIcons",
        "Servers in folders like newer Discord",
        "The small server icons in a closed folder are rounder on the corner that faces the folder's own, so the " +
            "four follow the folder's outline. Off, each is evenly rounded like a small server icon.",
        true,
    )

    private val foldersOption = FixOption(
        "squareServersFolders",
        "Folders like newer Discord",
        "Folders get newer Discord's corners: a bit squarer when closed, and like the servers when open. Off, they " +
            "keep this version's.",
        true,
    )

    private val buttonsOption = FixOption(
        "squareServersButtons",
        "Add a Server and Discover too",
        "The buttons under your servers get the same corners. Off, they stay round.",
        true,
    )

    override val fixOptions get() = listOf(buttonsOption, dmsOption, folderIconsOption, foldersOption)

    /** [folderIconsOption], read once per bound row instead of for each view in it. */
    private var folderIconsOn = true

    /** The list's adapter, to redraw it when the options change or the fix is turned off. */
    private var adapter: WeakReference<WidgetGuildListAdapter>? = null

    /** Each image this rounded: Discord's rounding, and the one this gave it. */
    private val images = WeakHashMap<SimpleDraweeView, Rerounded>()

    /** The buttons' images this made narrower, with their gravity before. */
    private val narrowed = WeakHashMap<SimpleDraweeView, Int>()

    /** The rows for unavailable servers, with the icon this gave them. */
    private val outages = WeakHashMap<ImageView, WeakReference<SquaredOutageIcon>>()

    /** Each background this squared, with its shape before. */
    private val backgrounds = WeakHashMap<GradientDrawable, Reshaped>()

    /** The server lists' folder painters, whose drawables are the folder backgrounds. */
    private val decorations = WeakHashMap<FolderItemDecoration, Boolean>()

    /** Discord's server icon size, which [cornersChoice] is for. */
    private var iconSize = 0

    /** Newer Discord's server corners ([NEWER_RADIUS_DP]) in pixels: what the folder icons' corners are made to fit. */
    private var newerRadius = 0f

    /** The ids of the four small icons in a closed folder, top left, top right, bottom left, bottom right. */
    private var folderIconIds = IntArray(0)

    override fun start(context: Context) {
        iconSize = context.resources.getDimensionPixelSize(Utils.getResId("avatar_size_large", "dimen"))
        folderIconIds = IntArray(4) { context.resources.getIdentifier("guild_view_${it + 1}", "id", "com.discord") }
        newerRadius = ThemeUi.dp(context, NEWER_RADIUS_DP).toFloat()
        running = true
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
                        val radius = radius(holder.itemView.context)
                        if (holder is GuildListViewHolder.SimpleViewHolder || holder is GuildListViewHolder.DiscordHubViewHolder) {
                            reshapeButton(holder, radius)
                            return
                        }
                        folderIconsOn = isOptionOn(folderIconsOption)
                        reshape(holder.itemView, radius)
                    } catch (e: Throwable) {
                        logger.error("Couldn't reshape a server icon", e)
                    }
                }
            },
        )
        // The list draws folder backgrounds itself, with the drawables it gives this once per screen. A row being bound
        // isn't in the list yet, so they can't be reached from there.
        patcher.patch(
            FolderItemDecoration::class.java.getDeclaredConstructor(
                Drawable::class.java,
                Drawable::class.java,
                Drawable::class.java,
                Int::class.javaPrimitiveType,
            ),
            Hook { param ->
                val decoration = param.thisObject as FolderItemDecoration
                decorations[decoration] = true
                try {
                    reshapeFolderBackgrounds(decoration, radius(Utils.appContext))
                } catch (e: Throwable) {
                    logger.error("Couldn't reshape the folder backgrounds", e)
                }
            },
        )
        redraw()
    }

    override fun stop(context: Context) {
        running = false
        for (image in ArrayList(images.keys)) giveBack(image)
        for (image in ArrayList(narrowed.keys)) widen(image)
        for (view in ArrayList(outages.keys)) giveBackOutage(view)
        for (background in ArrayList(backgrounds.keys)) giveBack(background)
        images.clear()
        narrowed.clear()
        outages.clear()
        backgrounds.clear()
        decorations.clear()
        redraw()
    }

    /**
     * Which rows get the shape: servers (with the Favorites star), folders, the Direct Messages button, the buttons
     * under the servers ([reshapeButton]) and unread DMs with their options.
     */
    private fun shapes(holder: GuildListViewHolder): Boolean = when (holder) {
        is GuildListViewHolder.GuildViewHolder,
        is GuildListViewHolder.FolderViewHolder,
        is GuildListViewHolder.FriendsViewHolder,
        -> true
        is GuildListViewHolder.SimpleViewHolder,
        is GuildListViewHolder.DiscordHubViewHolder,
        -> isOptionOn(buttonsOption)
        is GuildListViewHolder.PrivateChannelViewHolder -> isOptionOn(dmsOption)
        else -> false
    }

    /**
     * Add a Server, Discover (a copy of it) and the student hubs button, and the icon for unavailable servers. The
     * divider and the help button are the same kind of row, but have no shape to change.
     *
     * The buttons' circle is drawn in the middle of an image as wide as the list, where corners would make a wide box,
     * so that image is made as wide as a server icon first.
     */
    private fun reshapeButton(holder: GuildListViewHolder, radius: Float) {
        val row = holder.itemView
        if (row is ImageView) {
            if (holder.itemViewType != UNAVAILABLE_ROW) return
            val known = outages[row]?.get()
            if (known != null && row.drawable === known) {
                known.radius = radius
                return
            }
            val icon = SquaredOutageIcon(row.drawable ?: return)
            icon.radius = radius
            row.setImageDrawable(icon)
            outages[row] = WeakReference(icon)
            return
        }
        val image = (row as? FrameLayout)?.getChildAt(0) as? SimpleDraweeView ?: return
        val params = image.layoutParams as? FrameLayout.LayoutParams ?: return
        if (params.width == ViewGroup.LayoutParams.MATCH_PARENT && iconSize > 0) {
            narrowed[image] = params.gravity
            params.width = iconSize
            params.gravity = Gravity.CENTER
            image.layoutParams = params
        }
        reround(image, uniform(radius))
    }

    /** Makes a button's image as wide as the list again. */
    private fun widen(image: SimpleDraweeView) {
        val gravity = narrowed.remove(image) ?: return
        val params = image.layoutParams as? FrameLayout.LayoutParams ?: return
        params.width = ViewGroup.LayoutParams.MATCH_PARENT
        params.gravity = gravity
        image.layoutParams = params
    }

    private fun giveBackOutage(view: ImageView) {
        val ours = outages.remove(view)?.get() ?: return
        if (view.drawable === ours) view.setImageDrawable(ours.original)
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
            val list = findList()
            // A list made before the fix started (turned on in the settings) has a folder painter it never saw made.
            if (list != null && running) {
                var i = 0
                while (i < list.itemDecorationCount) {
                    (list.getItemDecorationAt(i++) as? FolderItemDecoration)?.let { decorations[it] = true }
                }
            }
            if (running) {
                val radius = radius(Utils.appContext)
                for (decoration in ArrayList(decorations.keys)) reshapeFolderBackgrounds(decoration, radius)
            }
            val known = adapter?.get() ?: (list?.adapter as? WidgetGuildListAdapter)?.also { adapter = WeakReference(it) }
            known?.notifyDataSetChanged()
            list?.invalidate()
        }
    }

    /** Whether the fix is on, so a redraw posted by [stop] doesn't reshape again. */
    private var running = false

    /** The server list in the open screens (the main one is behind the settings). */
    private fun findList(): RecyclerView? {
        val screens = ArrayList<android.app.Activity>()
        OpenActivities.front()?.let { screens.add(it) }
        screens.addAll(OpenActivities.inBackground())
        for (screen in screens) {
            val root = screen.window?.peekDecorView() ?: continue
            listIn(root)?.let { return it }
        }
        return null
    }

    private fun listIn(view: View): RecyclerView? {
        if (view is RecyclerView && view.adapter is WidgetGuildListAdapter) return view
        if (view is ViewGroup) {
            var i = 0
            while (i < view.childCount) {
                listIn(view.getChildAt(i++))?.let { return it }
            }
        }
        return null
    }

    private fun radius(context: Context): Float {
        val dp = choiceOf(cornersChoice).toIntOrNull() ?: 0
        return ThemeUi.dp(context, dp).toFloat()
    }

    /**
     * [view] and everything in it, with [radius] corners at the full icon size. [corner] is which corner of a closed
     * folder the view sits in (0 to 3, from [folderIconIds]), or -1 outside a folder's small icons.
     */
    private fun reshape(view: View, radius: Float, outerScale: Float = 1f, corner: Int = -1) {
        val scale = scaleOf(view, outerScale)
        val at = folderCorner(view).takeIf { it >= 0 } ?: corner
        val corners = if (at >= 0 && folderIconsOn) folderIconCorners(radius, scale, at) else uniform(radius * scale)
        if (view is SimpleDraweeView) reround(view, corners)
        (view.background as? GradientDrawable)?.let { square(it, corners) }
        if (view is ViewGroup) {
            var i = 0
            while (i < view.childCount) reshape(view.getChildAt(i++), radius, scale, at)
        }
    }

    /**
     * How big [view] is next to a full server icon: the icons in a folder are a third of the size. A view without a
     * size of its own (match_parent, like the image in each of a folder's small `GuildView`s) is as big as the one
     * around it, [outerScale]; taking it as full size gave those images full-size corners, which made them circles.
     */
    private fun scaleOf(view: View, outerScale: Float): Float {
        val width = view.layoutParams?.width ?: return outerScale
        if (width <= 0) return outerScale
        if (iconSize <= 0 || width >= iconSize) return 1f
        return width.toFloat() / iconSize
    }

    private fun folderCorner(view: View): Int {
        val id = view.id
        if (id == View.NO_ID || id == 0) return -1
        var i = 0
        while (i < folderIconIds.size) {
            if (folderIconIds[i] == id) return i
            i++
        }
        return -1
    }

    /**
     * Corners for the small icon in [corner] of a closed folder, like newer Discord's: the corner that faces the
     * folder's own rounded corner is rounder, the three others less, so the four icons follow the folder's outline.
     * Its web app rounds these 17px icons 10px and 4px (`folderPreviewGuildIcon`); this keeps those proportions to
     * the icon's size, scaled with the picked corners ([radius] against newer Discord's [NEWER_RADIUS_DP]).
     */
    private fun folderIconCorners(radius: Float, scale: Float, corner: Int): FloatArray {
        val size = iconSize * scale
        if (newerRadius <= 0f) return uniform(radius * scale)
        val picked = radius / newerRadius
        val outer = size * OUTER_CORNER * picked
        val inner = size * INNER_CORNER * picked
        // Top left, top right, bottom right, bottom left, as Android and Fresco keep them.
        val radii = floatArrayOf(inner, inner, inner, inner)
        when (corner) {
            0 -> radii[0] = outer
            1 -> radii[1] = outer
            2 -> radii[3] = outer
            else -> radii[2] = outer
        }
        return floatArrayOf(radii[0], radii[0], radii[1], radii[1], radii[2], radii[2], radii[3], radii[3])
    }

    private fun uniform(radius: Float) = FloatArray(8) { radius }

    /**
     * The backgrounds the server list draws behind folders itself (its `FolderItemDecoration`, not a row's view):
     * a closed folder's square and an open folder's tall one. Newer Discord rounds a closed folder a bit less than a
     * server (12px on its 44px folders, `folderPreviewWrapper`), and an open folder like a server (16px on its 52px
     * folder group). They follow the picked corners the same way the servers do.
     */
    private fun reshapeFolderBackgrounds(decoration: FolderItemDecoration, radius: Float) {
        if (!isOptionOn(foldersOption)) {
            // Turned off: this version's corners back (nothing happens to one this never changed).
            (closedPlain.get(decoration) as? GradientDrawable)?.let { giveBack(it) }
            (closedTinted.get(decoration) as? GradientDrawable)?.let { giveBack(it) }
            (opened.get(decoration) as? GradientDrawable)?.let { giveBack(it) }
            return
        }
        val closed = uniform(radius * CLOSED_FOLDER)
        (closedPlain.get(decoration) as? GradientDrawable)?.let { square(it, closed) }
        (closedTinted.get(decoration) as? GradientDrawable)?.let { square(it, closed) }
        (opened.get(decoration) as? GradientDrawable)?.let { square(it, uniform(radius)) }
    }

    private val closedPlain by lazy { decorationField("drawableNoChildren") }
    private val closedTinted by lazy { decorationField("tintableDrawableNoChildren") }
    private val opened by lazy { decorationField("drawableWithChildren") }

    private fun decorationField(name: String) =
        FolderItemDecoration::class.java.getDeclaredField(name).apply { isAccessible = true }

    /**
     * New corners for an icon. Rows are reused for other servers, and Discord sets an icon's rounding again on each
     * bind (in a folder it's another color), so what's kept to give back is always Discord's latest, never one from
     * the server shown in the row before.
     *
     * Discord rounds every icon in these rows, but an icon found with no rounding at all (another plugin may draw it
     * differently) still gets corners, clipped from the image itself, and is given back unrounded.
     */
    private fun reround(image: SimpleDraweeView, corners: FloatArray) {
        // Unread DMs with Square avatars on: here they get the servers' corners.
        AvatarShape.undo(image)
        val hierarchy = image.hierarchy ?: return
        val current: Rounding? = hierarchy.c
        val known = images[image]
        val stillOurs = known != null && current != null && current === known.ours
        if (stillOurs && java.util.Arrays.equals(current.c, corners)) return
        val discords = if (stillOurs) known.discords else current
        // Fresco's default method: corners clipped from the image, for an icon Discord didn't round.
        val rounding = Rounding.a(corners[0])
        rounding.c = corners.copyOf()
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
     * A circle or rounded-square background made a rectangle with [corners]. What it was is kept to give it back:
     * Discord sets some of them only once, from the layout (the small icons in folders, the folder backgrounds).
     *
     * Four equal corners are set as one radius, never as a list: a server's icon is clipped to this background's
     * outline, and before Android 13 a view can't be clipped to the path a list makes. The icon's corners are painted
     * over in the server list's color too, but a Nitro theme's is see-through, so without the clip they showed.
     */
    private fun square(background: GradientDrawable, corners: FloatArray) {
        val shape = background.mutate() as GradientDrawable
        if (!backgrounds.containsKey(shape) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            backgrounds[shape] = Reshaped(shape.shape, shape.cornerRadius, cornersOf(shape))
        }
        shape.shape = GradientDrawable.RECTANGLE
        if (allEqual(corners)) shape.cornerRadius = corners[0] else shape.cornerRadii = corners
    }

    private fun allEqual(corners: FloatArray): Boolean {
        var i = 1
        while (i < corners.size) if (corners[i++] != corners[0]) return false
        return true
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
        if (view is SimpleDraweeView) {
            giveBack(view)
            widen(view)
        } else if (view is ImageView) {
            giveBackOutage(view)
        }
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

    private companion object {
        /** The default corners, like newer Discord's server icons. */
        const val NEWER_RADIUS_DP = 14

        /** The list's own view type for its unavailable servers row. */
        const val UNAVAILABLE_ROW = 4

        /** A closed folder's corners next to a server's: newer Discord's 12px on 44px, against 14dp on 46dp. */
        const val CLOSED_FOLDER = (12f / 44f) / (14f / 46f)

        /** The small icons' corners, to their size: newer Discord's 10px (facing the folder's corner) and 4px on 17px. */
        const val OUTER_CORNER = 10f / 17f
        const val INNER_CORNER = 4f / 17f
    }
}
