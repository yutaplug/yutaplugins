package com.github.yutaplug.fixes.signin

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.models.domain.auth.ModelLoginResult
import com.discord.stores.StoreAuthentication
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.lytefast.flexinput.R
import org.json.JSONObject

/**
 * "Log in with QR code" on the login screen: shows a code to scan with the official Discord app, or opens it in the one
 * on this phone, then logs in once it's approved there. The login goes on while the user is in the other app.
 */
internal class QrLoginSheet : BottomSheet() {
    private val logger = Logger("Fixes/SafeLogin")
    private var attempt: RemoteAuthSocket? = null
    private var link: String? = null

    /** How many codes got too old in a row. A new one is made by itself a few times, not forever. */
    private var expired = 0

    private var status: TextView? = null
    private var code: ImageView? = null
    private var openHere: View? = null
    private var again: View? = null

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val context = requireContext()
        setBottomSheetCollapsedStateDisabled()
        setBottomSheetState(BottomSheetBehavior.STATE_EXPANDED)

        addView(TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply { text = "Log in with QR code" })
        addView(
            words(context).apply {
                text = "In the official Discord app on another phone, open your settings, tap Scan QR Code and scan this. " +
                    "If the app is on this phone, open it with the button instead. Then approve the login there and come back."
            },
        )
        code = codeView(context).also { addView(it) }
        status = words(context).also {
            it.gravity = Gravity.CENTER
            addView(it)
        }
        openHere = button(context, "Open in the Discord app", UpdaterUi.Kind.PRIMARY) { openInDiscord() }
        again = button(context, "Try again", UpdaterUi.Kind.SECONDARY) {
            expired = 0
            begin()
        }
        begin()
    }

    override fun onDestroyView() {
        attempt?.close()
        attempt = null
        status = null
        code = null
        openHere = null
        again = null
        super.onDestroyView()
    }

    // region the views

    private fun words(context: Context) = TextView(context, null, 0, R.i.UiKit_TextView).apply {
        val side = ThemeUi.dp(context, 16)
        setPadding(side, ThemeUi.dp(context, 8), side, ThemeUi.dp(context, 8))
        setTextColor(ThemeUi.color(context, "colorTextNormal", Color.LTGRAY))
    }

    /** White in every theme, since cameras need dark on light, with the border of 4 squares a code must have. */
    private fun codeView(context: Context): ImageView {
        val square = Math.max(1, ThemeUi.dp(context, 246) / (QrCode.SIZE + 2 * BORDER))
        val side = square * (QrCode.SIZE + 2 * BORDER)
        return ImageView(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = ThemeUi.dp(context, 8).toFloat()
                setColor(Color.WHITE)
            }
            scaleType = ImageView.ScaleType.FIT_XY
            setPadding(square * BORDER, square * BORDER, square * BORDER, square * BORDER)
            contentDescription = "QR code"
            layoutParams = LinearLayout.LayoutParams(side, side).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = ThemeUi.dp(context, 8)
                bottomMargin = ThemeUi.dp(context, 8)
            }
        }
    }

    private fun button(context: Context, label: String, kind: UpdaterUi.Kind, click: () -> Unit): View {
        val button = UpdaterUi.button(context, label, kind) { click() }
        val side = ThemeUi.dp(context, 16)
        button.layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(context, 48)).apply {
            setMargins(side, ThemeUi.dp(context, 8), side, side)
        }
        addView(button)
        return button
    }

    /** One pixel for each square; the view makes them bigger without blurring them. */
    private fun picture(text: String): BitmapDrawable {
        val rows = QrCode.encode(text)
        val bitmap = Bitmap.createBitmap(QrCode.SIZE, QrCode.SIZE, Bitmap.Config.ARGB_8888)
        repeat(QrCode.SIZE) { y ->
            repeat(QrCode.SIZE) { x -> bitmap.setPixel(x, y, if (rows[y][x]) Color.BLACK else Color.WHITE) }
        }
        return BitmapDrawable(resources, bitmap).apply {
            isFilterBitmap = false
            setAntiAlias(false)
        }
    }

    private fun show(message: String, codeVisibility: Int, canOpen: Boolean = false, canRetry: Boolean = false) {
        status?.text = message
        code?.visibility = codeVisibility
        openHere?.visibility = if (canOpen) View.VISIBLE else View.GONE
        again?.visibility = if (canRetry) View.VISIBLE else View.GONE
    }

    // endregion

    // region the login

    private fun begin() {
        attempt?.close()
        link = null
        show("Making a code…", View.INVISIBLE)
        lateinit var mine: RemoteAuthSocket
        fun tell(event: RemoteAuthSocket.Event) {
            Utils.mainThread.post { if (attempt === mine) handle(event) }
        }
        mine = RemoteAuthSocket { tell(it) }
        attempt = mine
        Utils.threadPool.execute {
            try {
                mine.open()
            } catch (e: Throwable) {
                logger.error("Couldn't connect for a QR login", e)
                tell(RemoteAuthSocket.Event.Failed("Couldn't connect to Discord."))
            }
        }
    }

    private fun handle(event: RemoteAuthSocket.Event) {
        when (event) {
            is RemoteAuthSocket.Event.Code -> {
                link = event.link
                code?.setImageDrawable(picture(event.link))
                show("Waiting for you to approve it…", View.VISIBLE, canOpen = true)
            }
            is RemoteAuthSocket.Event.Scanned -> {
                expired = 0
                val who = event.username?.let { " to log in as $it" } ?: ""
                show("Approve it in the Discord app$who.", View.GONE)
            }
            is RemoteAuthSocket.Event.Approved -> exchange(event)
            RemoteAuthSocket.Event.Declined -> stopped("The login was cancelled in the Discord app.")
            RemoteAuthSocket.Event.Expired ->
                if (++expired < MOST_CODES) begin() else stopped("The code got too old.")
            is RemoteAuthSocket.Event.Failed -> {
                logger.warn("QR login failed: ${event.reason}")
                stopped(event.reason)
            }
        }
    }

    private fun stopped(why: String) {
        attempt?.close()
        attempt = null
        isCancelable = true
        show(why, View.GONE, canRetry = true)
    }

    /** Trades the ticket for the token. Not to be closed halfway: Discord counts the device as logged in by then. */
    private fun exchange(approved: RemoteAuthSocket.Event.Approved) {
        attempt = null
        isCancelable = false
        show("Logging in…", View.GONE)
        val host: Activity? = activity
        CaptchaRequests.send(
            { host?.takeIf { !it.isFinishing && !it.isDestroyed } },
            logger,
            "/users/@me/remote-auth/login",
            "POST",
            JSONObject().put("ticket", approved.ticket),
        ) { response, error ->
            val token = response?.let { tokenIn(it, approved.keys) }
            if (token != null) {
                if (isAdded) dismissAllowingStateLoss()
                StoreAuthentication.`access$dispatchLogin`(
                    StoreStream.getAuthentication(),
                    ModelLoginResult(token.startsWith("mfa."), null, token, null, emptyList()),
                )
            } else if (status != null) {
                stopped("Discord didn't finish the login: ${error ?: "its answer couldn't be read."}")
            }
        }
    }

    private fun tokenIn(response: String, keys: RemoteAuthKeys): String? = try {
        keys.decryptText(JSONObject(response).getString("encrypted_token")).takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        // Only the kind of error, never the answer itself.
        logger.warn("Couldn't read the QR login's answer: ${e.javaClass.name}")
        null
    }

    private fun openInDiscord() {
        val link = link ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage("com.discord"))
        } catch (_: ActivityNotFoundException) {
            Utils.showToast("The official Discord app isn't on this phone. Scan the code with another one.")
        }
    }

    // endregion

    companion object {
        private const val TAG = "FixesQrLogin"
        private const val BORDER = 4
        private const val MOST_CODES = 5

        fun show(manager: FragmentManager) {
            if (manager.findFragmentByTag(TAG) == null) QrLoginSheet().show(manager, TAG)
        }
    }
}
