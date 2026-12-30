package com.github.yutaplug.fixes.mediagroups

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.Window
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import com.aliucord.Utils
import com.discord.utilities.images.MGImages
import com.discord.widgets.media.WidgetMedia
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap
import b.f.g.e.s as CenterCrop
import b.f.l.b.c as ZoomController

/**
 * Opening media from a group: Discord's own media screen (WidgetMedia, which handles zoom, video and saving) for the
 * item tapped, with the group's thumbnails along the bottom, and a swipe left or right (when not zoomed in) to the
 * next or previous one. Each item is its own media screen, swapped without an animation, so images and videos each
 * get Discord's full viewer.
 */
internal object MediaViewer {
    private const val EXTRA_GROUP = "com.github.yutaplug.fixes.MEDIA_GROUP"
    private const val EXTRA_POSITION = "com.github.yutaplug.fixes.MEDIA_POSITION"
    const val STRIP_TAG = "fixes.mediaStrip"

    /** Thumbnails shown on each side of the open one: a channel's media can be thousands. */
    private const val THUMBS_AROUND = 12

    /** This close to the end, more are asked for. */
    private const val NEAR_END = 5

    /** [items] can grow while it's open: [more] is called near its end. */
    private class Group(val id: Long, val items: List<Viewable>, val more: (() -> Unit)?)

    /** Whether Media groups is on, which adds the swiping to every media screen. */
    @Volatile var isAttachedHere = false

    /** Recently opened groups by id, a message's own (only ids and positions go in the screen's intent). */
    private val groups = object : LinkedHashMap<Long, Group>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Group>?) = size > 30
    }

    private val swipers = WeakHashMap<Activity, Boolean>()

    /** Opens the one at [position]. [id] is a message's id, or a negative number for a group of another kind. */
    fun open(context: Context, id: Long, items: List<Viewable>, position: Int, more: (() -> Unit)? = null) {
        val group = Group(id, items, more)
        synchronized(groups) { groups[id] = group }
        launch(context, group, position, null)
    }

    /** Lets go of a group that nothing opens from anymore. */
    fun forget(id: Long) {
        synchronized(groups) { groups.remove(id) }
    }

    /** Whether [fragment] was opened from a group. */
    fun isInGroup(fragment: WidgetMedia): Boolean {
        val id = fragment.activity?.intent?.getLongExtra(EXTRA_GROUP, 0L) ?: 0L
        return synchronized(groups) { groups.containsKey(id) }
    }

    /**
     * Discord's media screen for one item: its own launcher builds the intent (with the video source), caught here
     * through a context that only records it, so the group's extras can be added before it's really started.
     */
    private fun launch(context: Context, group: Group, position: Int, replacing: Activity?) {
        val item = group.items[position]
        item.uncover()
        var caught: Intent? = null
        val recorder = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                caught = intent
            }

            override fun startActivity(intent: Intent, options: Bundle?) {
                caught = intent
            }
        }
        item.open(recorder)
        val intent = caught ?: return
        intent.putExtra(EXTRA_GROUP, group.id).putExtra(EXTRA_POSITION, position)
        context.startActivity(intent)
        if (replacing != null) {
            replacing.finish()
            replacing.overridePendingTransition(0, 0)
        }
    }

    /**
     * Called when a media screen is shown: adds the strip and sideways swiping if it was opened from a group, and
     * closing with a swipe up or down on any of them when [swipeCloses].
     */
    fun attach(fragment: WidgetMedia, root: View, swipeCloses: Boolean) {
        val activity = fragment.activity ?: return
        val container = root as? FrameLayout ?: return
        val id = activity.intent?.getLongExtra(EXTRA_GROUP, 0L) ?: 0L
        val position = activity.intent?.getIntExtra(EXTRA_POSITION, 0) ?: 0
        val group = synchronized(groups) { groups[id] }?.takeIf { position >= 0 && position < it.items.size }
        if (group != null) {
            addStrip(activity, container, group, position)
            if (position >= group.items.size - NEAR_END) group.more?.invoke()
        }
        if (group != null || swipeCloses) addSwiping(activity, container, group, position, swipeCloses)
    }

    private fun go(activity: Activity, group: Group, position: Int) {
        if (position < 0 || position >= group.items.size) return
        launch(activity, group, position, activity)
    }

    // region strip

    private fun addStrip(activity: Activity, container: FrameLayout, group: Group, position: Int) {
        container.findViewWithTag<View>(STRIP_TAG)?.let { container.removeView(it) }
        val context = container.context
        val size = ThemeUi.dp(context, 48)
        val gap = ThemeUi.dp(context, 6)
        val corner = ThemeUi.dp(context, 6).toFloat()

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(gap, gap, gap, gap)
        }
        var selected: View? = null
        val first = Math.max(0, position - THUMBS_AROUND)
        val end = Math.min(group.items.size, position + THUMBS_AROUND + 1)
        var i = first
        while (i < end) {
            val index = i++
            val item = group.items[index]
            val thumb = FrameLayout(context)
            thumb.clipToOutline = true
            thumb.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, corner)
            }
            thumb.setBackgroundColor(Color.DKGRAY)
            val image = SimpleDraweeView(context)
            MGImages.setScaleType(image, CenterCrop.l)
            thumb.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (item.isCovered) {
                // An unseen spoiler stays covered here too.
                thumb.addView(
                    ImageView(context).apply {
                        setImageResource(Utils.getResId("design_ic_visibility_off", "drawable"))
                        setColorFilter(Color.WHITE)
                        scaleType = ImageView.ScaleType.CENTER
                    },
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
            } else {
                MGImages.setImage(image, item.thumbs(size), size, size)
            }
            if (index == position) {
                thumb.foreground = GradientDrawable().apply {
                    cornerRadius = corner
                    setStroke(ThemeUi.dp(context, 2), Color.WHITE)
                }
                selected = thumb
            } else {
                thumb.alpha = 0.6f
                thumb.setOnClickListener { go(activity, group, index) }
            }
            row.addView(thumb, LinearLayout.LayoutParams(size, size).apply { if (index > first) marginStart = gap })
        }

        val strip = HorizontalScrollView(context).apply {
            tag = STRIP_TAG
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        // Above the video controls for videos, near the bottom edge for images.
        val bottom = ThemeUi.dp(context, if (group.items[position].isVideo) 72 else 16)
        container.addView(
            strip,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = bottom
            },
        )
        // Keeps the current thumbnail in view in a long strip.
        val current = selected
        if (current != null) strip.post { strip.scrollTo(Math.max(0, current.left - (strip.width - current.width) / 2), 0) }
        followTopBar(container, strip, bottom)
    }

    /**
     * Hides the strip along with Discord's top bar (a tap on the media slides it away, another brings it back): the
     * strip slides off the bottom as far as the bar has slid off the top. Read from the bar's position on each frame,
     * so it follows Discord's animation, and works the same with animations off.
     */
    private fun followTopBar(container: FrameLayout, strip: View, bottomMargin: Int) {
        val bar = container.findViewById<View>(Utils.getResId("action_bar_toolbar_layout", "id")) ?: return
        val listener = ViewTreeObserver.OnPreDrawListener {
            val height = bar.height
            val hidden = if (height > 0) Math.min(1f, Math.max(0f, -bar.translationY / height)) else 0f
            val slide = hidden * (strip.height + bottomMargin)
            if (strip.translationY != slide) strip.translationY = slide
            val alpha = 1f - hidden
            if (strip.alpha != alpha) strip.alpha = alpha
            // Its thumbnails can't be tapped while it's away.
            val visibility = if (hidden >= 1f) View.INVISIBLE else View.VISIBLE
            if (strip.visibility != visibility) strip.visibility = visibility
            true
        }
        strip.viewTreeObserver.addOnPreDrawListener(listener)
        strip.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}

            override fun onViewDetachedFromWindow(v: View) {
                v.viewTreeObserver.removeOnPreDrawListener(listener)
            }
        })
    }

    // endregion

    // region swiping

    /**
     * A sideways fling anywhere goes to the next or previous item, and an up or down drag closes the screen
     * ([CloseDrag]). They're watched at the window, which only takes touches once such a drag has begun, so zooming,
     * panning and the video controls work as before; swipes while zoomed in are ignored.
     */
    private fun addSwiping(activity: Activity, container: FrameLayout, group: Group?, position: Int, swipeCloses: Boolean) {
        if (swipers.containsKey(activity)) return
        swipers[activity] = true
        val window = activity.window ?: return
        val base = window.callback ?: return
        val distance = ThemeUi.dp(activity, 80)
        val detector = if (group == null) null else GestureDetector(
            activity,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onFling(down: MotionEvent?, up: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                    down ?: return false
                    val dx = up.x - down.x
                    val dy = up.y - down.y
                    if (Math.abs(dx) < distance || Math.abs(dx) < Math.abs(dy) * 1.5f) return false
                    if (isZoomed(container)) return false
                    go(activity, group, if (dx < 0) position + 1 else position - 1)
                    return true
                }
            },
        )
        window.callback = SwipeWatcher(base, detector, if (swipeCloses) CloseDrag(activity, container) else null)
    }

    fun isZoomed(container: View): Boolean {
        // A video zoomed with the "Zoom into videos" fix (its frame is scaled up).
        val video = container.findViewById<View>(Utils.getResId("exo_content_frame", "id"))
        if (video != null && video.isShown && video.scaleX > 1.01f) return true
        val image = container.findViewById<View>(Utils.getResId("media_image", "id")) ?: return false
        if (image.visibility != View.VISIBLE) return false
        return try {
            // The zoom itself: a tall picture can be zoomed in and still be narrower than the screen.
            val controller = (image as com.facebook.samples.zoomable.ZoomableDraweeView).zoomableController as ZoomController
            val values = FloatArray(9)
            controller.h.getValues(values)
            values[Matrix.MSCALE_X] > 1.02f
        } catch (_: Throwable) {
            false
        }
    }

    private class SwipeWatcher(
        private val base: Window.Callback,
        private val detector: GestureDetector?,
        private val closeDrag: CloseDrag?,
    ) : Window.Callback by base {
        /** A second finger made this gesture a pinch: it isn't a swipe, even when the last finger flicks off. */
        private var pinched = false

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) pinched = false
            if (!pinched && event.pointerCount > 1) {
                pinched = true
                cancelled(event) { detector?.onTouchEvent(it) }
            }
            if (closeDrag != null && closeDrag.handle(event)) {
                if (closeDrag.justBegan) {
                    // The media had the touch until now: without this, letting go would count as a tap on it.
                    cancelled(event) {
                        detector?.onTouchEvent(it)
                        base.dispatchTouchEvent(it)
                    }
                }
                return true
            }
            if (!pinched) detector?.onTouchEvent(event)
            return base.dispatchTouchEvent(event)
        }

        private inline fun cancelled(event: MotionEvent, send: (MotionEvent) -> Unit) {
            val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
            send(cancel)
            cancel.recycle()
        }
    }

    // endregion
}
