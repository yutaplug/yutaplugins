package com.github.yutaplug.fixes.activities

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.MutableContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.Outline
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.squareavatars.AvatarPlace
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import com.lytefast.flexinput.R
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.UUID

/**
 * The activity being played, in a web view over Discord's screen. Full size it covers the screen under a bar with its
 * name, Minimize and Leave; minimized it's a small window in a corner, which can be dragged and is tapped to bring it
 * back, while the rest of the app is used as usual (like newer Discord's picture in picture). It moves along to each
 * screen that's opened, so it keeps running. Back minimizes it.
 *
 * The web view loads a small page at discord.com's address holding the activity in a frame, as Discord's own clients
 * do: the activity's SDK talks to that parent page with postMessage, and only accepts answers from discord.com. The
 * page hands each message to [ActivityBridge] and posts its answers back.
 */
internal object ActivityWindow : ActivityHost, Application.ActivityLifecycleCallbacks {
    private val logger = Logger("Fixes/Activities")

    private var root: FrameLayout? = null
    private var panel: LinearLayout? = null
    private var bar: View? = null
    private var cover: View? = null
    private var miniClose: View? = null
    private var web: WebView? = null
    private var webContext: MutableContextWrapper? = null
    private var bridge: ActivityBridge? = null
    private var host = WeakReference<Activity>(null)

    /** The players' avatars in the full-size bar, between the name and Leave. */
    private var playersRow: LinearLayout? = null

    /** Clips a player avatar to a circle, whatever the image is. */
    private val OvalOutline = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
    }

    /** Avatars shown in the bar before "+N". */
    private const val MAX_AVATARS = 4

    private var minimized = false
    private var lockState = 1
    private var savedOrientation: Int? = null
    private var callbacksOn = false

    private val instanceListener: (ActivityInstance) -> Unit = { changed -> onInstanceChanged(changed) }

    /** The instance on screen, if any. */
    val openInstanceId: String?
        get() = bridge?.instance?.compositeId

    val isOpen: Boolean
        get() = web != null

    /** Opens [instance] of [app] full size, leaving whatever activity was open. Main thread. */
    fun open(screen: FragmentActivity, app: ActivityApp, instance: ActivityInstance) {
        close(leave = true)
        val me = StoreStream.getUsers().me?.id ?: 0L
        val context = MutableContextWrapper(screen)
        webContext = context
        minimized = false
        lockState = 1
        val newBridge = ActivityBridge(this, app, instance)
        bridge = newBridge
        web = makeWebView(context, newBridge, app, instance)
        buildViews(screen, app)
        showPlayers(instance.userIds)
        attach(screen)
        ActivityInstances.listeners.add(instanceListener)
        startFollowing(screen)
        logger.info("Opened ${app.name} (${instance.compositeId}) as $me")
    }

    /** Closes the activity; with [leave], also tells Discord you left it. Main thread. */
    fun close(leave: Boolean) {
        val view = web ?: return
        val instance = bridge?.instance
        ActivityInstances.listeners.remove(instanceListener)
        restoreOrientation()
        (root?.parent as? ViewGroup)?.removeView(root)
        try {
            view.loadUrl("about:blank")
            view.destroy()
        } catch (_: Throwable) {
        }
        web = null
        bridge = null
        root = null
        panel = null
        bar = null
        cover = null
        miniClose = null
        webContext = null
        host = WeakReference(null)
        stopFollowing()
        if (leave && instance != null) {
            Utils.threadPool.execute {
                try {
                    ActivityApi.leave(instance)
                } catch (e: Throwable) {
                    logger.warn("Couldn't leave the activity: ${e.message}")
                }
            }
        }
    }

    /** Back on a screen with the activity full size minimizes it instead. */
    fun handleBack(screen: Activity): Boolean {
        if (web == null || minimized || host.get() !== screen) return false
        minimize()
        return true
    }

    // region ActivityHost

    override fun post(message: String) {
        val view = web ?: return
        view.post { if (web === view) view.evaluateJavascript("window.fixesSend(${JSONObject.quote(message)})", null) }
    }

    override fun closeFromActivity() = close(leave = true)

    override fun lockOrientation(state: Int) {
        lockState = state
        if (!minimized) applyOrientation()
    }

    override fun screen(): FragmentActivity? = host.get() as? FragmentActivity

    override fun layoutMode(): Int = if (minimized) 1 else 0

    // endregion

    // region views

    @SuppressLint("SetJavaScriptEnabled")
    private fun makeWebView(context: Context, bridge: ActivityBridge, app: ActivityApp, instance: ActivityInstance): WebView {
        val view = WebView(context)
        view.setBackgroundColor(Color.BLACK)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.webChromeClient = object : WebChromeClient() {
            // A plain file input in the activity: without this, Android's WebView does nothing when it's tapped.
            override fun onShowFileChooser(
                webView: WebView,
                callback: android.webkit.ValueCallback<Array<Uri>>,
                params: FileChooserParams,
            ): Boolean {
                val screen = host.get() as? FragmentActivity
                if (screen == null) {
                    callback.onReceiveValue(null)
                    return true
                }
                val wanted = params.acceptTypes?.firstOrNull { it.contains('/') } ?: "*/*"
                ActivityFiles.pick(screen, wanted) { picked -> callback.onReceiveValue(picked?.let { arrayOf(it) }) }
                return true
            }
        }
        view.webViewClient = object : WebViewClient() {
            // The activity's frame may navigate itself; only the page around it stays put.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false
        }
        view.addJavascriptInterface(bridge, "FixesActivity")
        view.loadDataWithBaseURL("https://discord.com/activities/${app.id}", page(activityUrl(app, instance)), "text/html", "utf-8", null)
        return view
    }

    /** The activity's address, with what the SDK reads at start (frame_id, instance_id and platform are required). */
    private fun activityUrl(app: ActivityApp, instance: ActivityInstance): String {
        val url = Uri.parse("https://${app.id}.discordsays.com/").buildUpon()
            .appendQueryParameter("instance_id", instance.compositeId)
            .appendQueryParameter("location_id", instance.locationId)
            .appendQueryParameter("channel_id", instance.channelId.toString())
            .appendQueryParameter("frame_id", UUID.randomUUID().toString())
            .appendQueryParameter("platform", "mobile")
        instance.launchId?.let { url.appendQueryParameter("launch_id", it) }
        instance.guildId?.let { url.appendQueryParameter("guild_id", it.toString()) }
        return url.build().toString()
    }

    private fun page(src: String): String {
        val quoted = src.replace("&", "&amp;").replace("\"", "&quot;")
        return "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}" +
            "iframe{border:0;width:100%;height:100%;display:block}</style></head><body>" +
            "<iframe id=\"f\" src=\"$quoted\" allow=\"autoplay; encrypted-media; fullscreen; clipboard-write\"></iframe>" +
            "<script>var f=document.getElementById('f');" +
            "window.addEventListener('message',function(e){if(e.source!==f.contentWindow)return;" +
            "try{FixesActivity.receive(JSON.stringify(e.data))}catch(x){}});" +
            "window.fixesSend=function(m){if(f.contentWindow)f.contentWindow.postMessage(JSON.parse(m),'*')};" +
            "</script></body></html>"
    }

    @Suppress("DEPRECATION") // systemWindowInset*: the same on every version this runs on.
    private fun buildViews(screen: Activity, app: ActivityApp) {
        val context: Context = screen
        val webView = web ?: return
        val box = FrameLayout(context)
        box.addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Minimized, the activity is only looked at: a tap brings it back, a drag moves it.
        val touch = View(context).apply { visibility = View.GONE }
        touch.setOnTouchListener(MiniDrag())
        box.addView(touch, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val size = ThemeUi.dp(context, 28)
        val smallX = icon(context, "ic_close_white_24dp", Color.WHITE, ThemeUi.dp(context, 4)).apply {
            visibility = View.GONE
            setBackgroundColor(0x99000000.toInt())
            contentDescription = "Leave ${app.name}"
            setOnClickListener { close(leave = true) }
        }
        box.addView(smallX, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END))

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val top = topBar(context, app)
        column.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 52)))
        column.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val frame = FrameLayout(context)
        frame.addView(column)
        frame.setOnApplyWindowInsetsListener { _, insets ->
            fitBars(insets)
            insets
        }
        // Discord's own views come first in the screen and usually take the insets before they reach this frame, so
        // they're also read from the window whenever the frame is laid out (rotation, the keyboard, a new screen).
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitBars(null) }
        root = frame
        panel = column
        bar = top
        cover = touch
        miniClose = smallX
        layout()
    }

    /** The full-size bar: Minimize, the activity's name, Leave (red, like Discord's other ways out). */
    private fun topBar(context: Context, app: ActivityApp): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ThemeUi.color(context, "colorBackgroundTertiary", Color.DKGRAY))
            val side = ThemeUi.dp(context, 8)
            setPadding(side, 0, side, 0)
        }
        val tint = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        val pad = ThemeUi.dp(context, 10)
        val size = ThemeUi.dp(context, 44)
        row.addView(
            icon(context, "ic_arrow_down_24dp", tint, pad).apply {
                contentDescription = "Minimize"
                setOnClickListener { minimize() }
            },
            LinearLayout.LayoutParams(size, size),
        )
        val title = TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
            text = app.name
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(ThemeUi.dp(context, 8), 0, ThemeUi.dp(context, 8), 0)
        }
        row.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val players = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        playersRow = players
        row.addView(players, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(
            icon(context, "ic_close_white_24dp", 0xFFED4245.toInt(), pad).apply {
                contentDescription = "Leave ${app.name}"
                setOnClickListener { close(leave = true) }
            },
            LinearLayout.LayoutParams(size, size),
        )
        return row
    }

    /**
     * Who's playing, as small overlapping round avatars (Discord's own, from its user summary pile), like the players
     * newer Discord shows on an activity: at most [MAX_AVATARS], then "+N" for the rest. Main thread.
     */
    private fun showPlayers(userIds: List<Long>) {
        val row = playersRow ?: return
        val context = row.context
        row.removeAllViews()
        val users = StoreStream.getUsers().users
        val size = ThemeUi.dp(context, 24)
        val cellSize = size * 6 / 5
        val overlap = ThemeUi.dp(context, 6)
        val ring = ThemeUi.color(context, "colorBackgroundTertiary", Color.DKGRAY)
        for ((index, userId) in userIds.take(MAX_AVATARS).withIndex()) {
            val copy = android.view.LayoutInflater.from(context)
                .inflate(Utils.getResId("view_user_summary_item", "layout"), FrameLayout(context), false)
            val avatar = copy.findViewById<com.facebook.drawee.view.SimpleDraweeView>(Utils.getResId("avatar", "id")) ?: continue
            (avatar.parent as ViewGroup).removeView(avatar)
            val user = users[userId]
            val url = if (user != null) {
                com.discord.utilities.icon.IconUtils.getForUser(user, false, ThemeUi.dp(context, 48))
            } else {
                "https://cdn.discordapp.com/embed/avatars/${(userId shr 22) % 6}.png"
            }
            com.discord.utilities.images.MGImages.setImage(avatar, url)
            // Fresco's circle only rounds plain bitmaps, and its border is drawn on that circle, so an avatar it didn't
            // round showed square with blank edges and half a ring. Clip the view itself to a circle instead, and draw
            // the ring (in the bar's color, keeping overlapping avatars apart) as a circle behind it.
            avatar.outlineProvider = OvalOutline
            avatar.clipToOutline = true
            AvatarShape.apply(avatar, AvatarPlace.CALLS)
            val holder = FrameLayout(context).apply {
                val circle = GradientDrawable()
                circle.shape = GradientDrawable.OVAL
                circle.setColor(ring)
                background = AvatarShape.follow(circle, AvatarPlace.CALLS)
                val border = ThemeUi.dp(context, 2)
                setPadding(border, border, border, border)
                addView(avatar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
            // Each cell leaves room for an avatar decoration, which Discord draws 1.2 times the avatar's size.
            val cell = FrameLayout(context).apply {
                contentDescription = user?.username
                addView(holder, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            }
            AvatarDecorations.asset(user)?.let { asset ->
                val decoration = com.facebook.drawee.view.SimpleDraweeView(context)
                com.discord.utilities.images.MGImages.setImage(decoration, AvatarDecorations.imageUrl(asset, 64))
                cell.addView(decoration, FrameLayout.LayoutParams(cellSize, cellSize))
            }
            row.addView(
                cell,
                LinearLayout.LayoutParams(cellSize, cellSize).apply { if (index > 0) marginStart = -overlap - (cellSize - size) },
            )
        }
        val rest = userIds.size - MAX_AVATARS
        if (rest > 0) {
            row.addView(
                TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
                    text = "+$rest"
                    setPadding(ThemeUi.dp(context, 6), 0, 0, 0)
                },
            )
        }
        row.contentDescription = if (userIds.size == 1) "1 player" else "${userIds.size} players"
        row.visibility = if (userIds.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun icon(context: Context, name: String, color: Int, padding: Int): ImageView = ImageView(context).apply {
        val id = Utils.getResId(name, "drawable")
        if (id != 0) setImageDrawable(ContextCompat.getDrawable(context, id)?.mutate()?.apply { setTint(color) })
        setPadding(padding, padding, padding, padding)
        isClickable = true
        isFocusable = true
        val ripple = Utils.getResId("selectableItemBackgroundBorderless", "attr")
        if (ripple != 0) {
            val value = android.util.TypedValue()
            if (context.theme.resolveAttribute(ripple, value, true) && value.resourceId != 0) {
                background = ContextCompat.getDrawable(context, value.resourceId)
            }
        }
    }

    /**
     * Keeps the activity clear of the status bar, the navigation bar (at the side in landscape) and cutouts: full
     * size as padding, minimized as the small window's distance from the edges. [given] is null when they're read
     * from the window itself.
     */
    private fun fitBars(given: WindowInsets?) {
        val frame = root ?: return
        val column = panel ?: return
        val insets = given ?: (if (Build.VERSION.SDK_INT >= 23) frame.rootWindowInsets else null)
        val context = frame.context
        val left: Int
        val top: Int
        val right: Int
        val bottom: Int
        if (insets != null) {
            left = insets.systemWindowInsetLeft
            top = insets.systemWindowInsetTop
            right = insets.systemWindowInsetRight
            bottom = insets.systemWindowInsetBottom
        } else {
            // Android 5: the bars' usual sizes.
            left = 0
            right = 0
            top = systemSize(context, "status_bar_height")
            bottom = systemSize(context, "navigation_bar_height")
        }
        if (minimized) {
            if (frame.paddingLeft != 0 || frame.paddingTop != 0 || frame.paddingRight != 0 || frame.paddingBottom != 0) {
                frame.setPadding(0, 0, 0, 0)
            }
            val place = column.layoutParams as? FrameLayout.LayoutParams ?: return
            val margin = ThemeUi.dp(context, 12)
            val wanted = intArrayOf(margin + left, margin + top, margin + right, ThemeUi.dp(context, 96) + bottom)
            if (place.leftMargin != wanted[0] || place.topMargin != wanted[1] || place.rightMargin != wanted[2] || place.bottomMargin != wanted[3]) {
                place.setMargins(wanted[0], wanted[1], wanted[2], wanted[3])
                frame.post { column.layoutParams = place }
            }
        } else if (frame.paddingLeft != left || frame.paddingTop != top || frame.paddingRight != right || frame.paddingBottom != bottom) {
            // Posted: padding set during a layout pass only takes effect on the next one.
            frame.post { if (!minimized) frame.setPadding(left, top, right, bottom) }
        }
    }

    private fun systemSize(context: Context, name: String): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id == 0) 0 else context.resources.getDimensionPixelSize(id)
    }

    /** Lays the views out for full size or minimized. */
    private fun layout() {
        val frame = root ?: return
        val column = panel ?: return
        val context = frame.context
        bar?.visibility = if (minimized) View.GONE else View.VISIBLE
        cover?.visibility = if (minimized) View.VISIBLE else View.GONE
        miniClose?.visibility = if (minimized) View.VISIBLE else View.GONE
        if (minimized) {
            // Touches outside the small window reach the app under it.
            frame.isClickable = false
            frame.background = null
            frame.setPadding(0, 0, 0, 0)
            val margin = ThemeUi.dp(context, 12)
            column.layoutParams = FrameLayout.LayoutParams(ThemeUi.dp(context, 200), ThemeUi.dp(context, 128), Gravity.BOTTOM or Gravity.END)
                .apply { setMargins(margin, margin, margin, ThemeUi.dp(context, 96)) }
            val corner = ThemeUi.dp(context, 8).toFloat()
            column.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, corner)
            }
            column.clipToOutline = true
            column.elevation = ThemeUi.dp(context, 8).toFloat()
        } else {
            frame.isClickable = true
            frame.setBackgroundColor(Color.BLACK)
            column.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            column.translationX = 0f
            column.translationY = 0f
            column.clipToOutline = false
            column.elevation = 0f
            frame.requestApplyInsets()
        }
        fitBars(null)
    }

    fun minimize() {
        if (web == null || minimized) return
        minimized = true
        restoreOrientation()
        layout()
        bridge?.layoutChanged()
    }

    fun expand() {
        if (web == null || !minimized) return
        minimized = false
        layout()
        applyOrientation()
        bridge?.layoutChanged()
    }

    /** Tap: back to full size. Drag: moves the small window, kept on screen. */
    private class MiniDrag : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0f
        private var startY = 0f
        private var dragging = false

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            val column = panel ?: return false
            val frame = root ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = column.translationX
                    startY = column.translationY
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && Math.hypot(dx.toDouble(), dy.toDouble()) > ThemeUi.dp(view.context, 8)) dragging = true
                    if (dragging) {
                        // Within the screen: the window's resting place is its bottom-right corner.
                        val left = column.left.toFloat()
                        val topEdge = column.top.toFloat()
                        column.translationX = Math.max(-left, Math.min(frame.width - column.right.toFloat(), startX + dx))
                        column.translationY = Math.max(-topEdge, Math.min(frame.height - column.bottom.toFloat(), startY + dy))
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragging) expand()
            }
            return true
        }
    }

    // endregion

    // region following the screens

    private fun attach(screen: Activity) {
        val frame = root ?: return
        val content = screen.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (frame.parent === content) return
        (frame.parent as? ViewGroup)?.removeView(frame)
        webContext?.baseContext = screen
        content.addView(frame, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        host = WeakReference(screen)
        if (!minimized) applyOrientation()
    }

    private fun startFollowing(screen: Activity) {
        if (callbacksOn) return
        screen.application.registerActivityLifecycleCallbacks(this)
        callbacksOn = true
    }

    private fun stopFollowing() {
        if (!callbacksOn) return
        try {
            (Utils.appContext.applicationContext as Application).unregisterActivityLifecycleCallbacks(this)
        } catch (_: Throwable) {
        }
        callbacksOn = false
    }

    override fun onActivityResumed(activity: Activity) {
        if (web != null && activity is FragmentActivity && host.get() !== activity) attach(activity)
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (host.get() !== activity) return
        (root?.parent as? ViewGroup)?.removeView(root)
        host = WeakReference(null)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

    override fun onActivityStarted(activity: Activity) {}

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivityStopped(activity: Activity) {}

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    // endregion

    private fun applyOrientation() {
        val screen = host.get() ?: return
        val wanted = when (lockState) {
            2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            3 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> null
        }
        if (wanted == null) {
            restoreOrientation()
            return
        }
        if (savedOrientation == null) savedOrientation = screen.requestedOrientation
        if (screen.requestedOrientation != wanted) screen.requestedOrientation = wanted
    }

    private fun restoreOrientation() {
        val saved = savedOrientation ?: return
        savedOrientation = null
        host.get()?.let { if (it.requestedOrientation != saved) it.requestedOrientation = saved }
    }

    /** Someone joined or left; if it was you (like leaving the call), the activity closes. */
    private fun onInstanceChanged(changed: ActivityInstance) {
        val current = bridge ?: return
        if (changed.compositeId != current.instance.compositeId) return
        val me = StoreStream.getUsers().me?.id ?: return
        if (!changed.userIds.contains(me)) {
            logger.info("No longer in ${changed.compositeId}, closing it")
            close(leave = false)
            return
        }
        current.participantsChanged(changed)
        showPlayers(changed.userIds)
    }
}
