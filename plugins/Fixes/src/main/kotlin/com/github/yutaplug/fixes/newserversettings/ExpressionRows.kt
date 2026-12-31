package com.github.yutaplug.fixes.newserversettings

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Logger
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.models.user.CoreUser
import com.discord.models.user.User
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import com.lytefast.flexinput.R
import org.json.JSONObject

/** What the rows of a server's stickers and sounds share. */
internal object ExpressionRows {
    private const val AVATAR = 16
    private const val AVATAR_PIXELS = 64

    /** A title over a smaller text. */
    fun texts(context: Context, title: String, about: String): LinearLayout {
        val texts = LinearLayout(context)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
                text = title
                textSize = 16f
            },
        )
        texts.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
                text = about
                setPadding(0, ThemeUi.dp(context, 2), 0, 0)
            },
        )
        return texts
    }

    /** A title over its uploader's picture and name, or alone without one. */
    fun texts(context: Context, title: String, author: User?, nameOf: (User) -> String): LinearLayout {
        val texts = texts(context, title, author?.let(nameOf) ?: "")
        if (author != null) addAvatar(texts, author) else texts.getChildAt(1).visibility = View.GONE
        return texts
    }

    /** Puts the uploader's name in a row with their picture. */
    private fun addAvatar(texts: LinearLayout, author: User) {
        val context = texts.context
        val name = texts.getChildAt(1) as TextView
        texts.removeView(name)
        name.setPadding(0, 0, 0, 0)
        name.maxLines = 1
        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, ThemeUi.dp(context, 4), 0, 0)
        val size = ThemeUi.dp(context, AVATAR)
        val avatar = SimpleDraweeView(context)
        AvatarShape.applyOrRound(avatar)
        MGImages.setImage(avatar, IconUtils.getForUser(author, false, AVATAR_PIXELS))
        row.addView(avatar, LinearLayout.LayoutParams(size, size).apply { marginEnd = ThemeUi.dp(context, 6) })
        row.addView(name)
        texts.addView(row)
    }

    /** The uploader with [id], from what's loaded or else from [sent], which Discord sent along. */
    fun authorOf(id: Long, sent: JSONObject?, logger: Logger): User? {
        val users = StoreStream.getUsers()
        if (id == 0L) return null
        if (id == users.me.id) return users.me
        return users.users[id] ?: try {
            CoreUser(GsonUtils.gsonRestApi.fromJson(sent.toString(), com.discord.api.user.User::class.java))
        } catch (e: Throwable) {
            logger.warn("Couldn't read who uploaded something", e)
            null
        }
    }

    /** Makes [row] open something: an arrow at its end, and it lights up when it's touched. */
    fun makeOpen(row: LinearLayout, open: () -> Unit) {
        val context = row.context
        drawableOf(context, ThemeUi.resourceId("ic_navigate_next", "attr"))?.let { arrow ->
            row.addView(
                ImageView(context).apply { setImageDrawable(arrow) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { marginStart = ThemeUi.dp(context, 8) },
            )
        }
        row.background = drawableOf(context, android.R.attr.selectableItemBackground)
        row.setOnClickListener { open() }
    }

    fun drawableOf(context: Context, attribute: Int): Drawable? {
        val value = TypedValue()
        if (attribute == 0 || !context.theme.resolveAttribute(attribute, value, true) || value.resourceId == 0) return null
        return ContextCompat.getDrawable(context, value.resourceId)
    }

    /** A line between rows, [start]dp from the edge. */
    fun line(context: Context, start: Int) = View(context, null, 0, R.i.UiKit_Divider).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ThemeUi.dp(context, 1)))
            .apply { marginStart = ThemeUi.dp(context, start) }
        if (background == null) setBackgroundColor(ThemeUi.faint(context))
    }
}
