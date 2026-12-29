package com.github.yutaplug.fixes.modernprofile

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Region
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.discord.api.user.UserProfile
import com.discord.stores.StoreStream
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.discord.utilities.resources.StringResourceUtilsKt
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.RoundPicture
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.squareavatars.AvatarPlace
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import com.lytefast.flexinput.R

/** Discord's own texts for how many friends and servers you have in common. */
internal object MutualTexts {
    fun friends(context: Context, count: Int): CharSequence =
        if (count == 0) "No Mutual Friends" else text(context, "user_profile_mutual_friends_count", count)

    fun servers(context: Context, count: Int): CharSequence =
        if (count == 0) "No Mutual Servers" else text(context, "user_profile_mutual_guilds_count", count)

    /** The count twice: which form of the text to use, and what's shown in it. */
    private fun text(context: Context, plural: String, count: Int): CharSequence =
        StringResourceUtilsKt.getI18nPluralString(context, ThemeUi.resourceId(plural, "plurals"), count, count)
}

/**
 * "5 Mutual Friends • 3 Mutual Servers" under the name, after the pictures of a few of them. In two lines, the servers
 * are below the friends and have pictures too.
 */
@SuppressLint("ViewConstructor")
internal class MutualsRow(context: Context, twoLines: Boolean) : LinearLayout(context) {
    /** Called with true for the servers. */
    var open: (Boolean) -> Unit = {}

    private val pictures = PicturePile(context)

    /** Only when the servers have a line of their own, below the friends'. */
    private val serverPictures = if (twoLines) PicturePile(context) else null

    private val textEnds = ThemeUi.dp(context, if (twoLines) 4 else 6)
    private val friendsText = text()
    private val dot = text()
    private val serversText = text()

    private var shownFriends: LongArray? = null
    private var shownServers: List<UserProfile.GuildReference>? = null

    init {
        if (serverPictures != null) {
            orientation = VERTICAL
            addView(line(pictures, friendsText).apply { setOnClickListener { open(false) } })
            addView(line(serverPictures, serversText).apply { setOnClickListener { open(true) } })
        } else {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(pictures, beforeText())
            addView(friendsText)
            dot.text = "  •  "
            addView(dot)
            addView(serversText)
            friendsText.setOnClickListener { open(false) }
            serversText.setOnClickListener { open(true) }
            // The pictures are of whichever comes first.
            setOnClickListener { open(friendsText.visibility != View.VISIBLE) }
        }
        visibility = View.GONE
    }

    private fun line(pile: PicturePile, text: TextView) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(pile, beforeText())
        addView(text)
    }

    private fun beforeText() =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = ThemeUi.dp(context, 6) }

    /** Runs each time the profile is set up, mostly with nothing new. */
    fun show(friends: LongArray, servers: List<UserProfile.GuildReference>) {
        visibility = if (friends.isEmpty() && servers.isEmpty()) View.GONE else View.VISIBLE
        if (friends === shownFriends && servers === shownServers) return
        shownFriends = friends
        shownServers = servers
        friendsText.text = MutualTexts.friends(context, friends.size)
        serversText.text = MutualTexts.servers(context, servers.size)
        friendsText.visibility = if (friends.isEmpty()) View.GONE else View.VISIBLE
        serversText.visibility = if (servers.isEmpty()) View.GONE else View.VISIBLE
        dot.visibility = if (friends.isEmpty() || servers.isEmpty()) View.GONE else View.VISIBLE
        if (serverPictures == null) {
            pictures.show(if (friends.isEmpty()) iconsOf(servers) else avatarsOf(friends))
            return
        }
        val avatars = avatarsOf(friends)
        val icons = iconsOf(servers)
        pictures.show(avatars)
        serverPictures.show(icons)
        // Both texts start at the same place, also with fewer pictures before one of them.
        val width = if (avatars.isEmpty() || icons.isEmpty()) 0 else pictures.widthOf(Math.max(avatars.size, icons.size))
        pictures.minimumWidth = width
        serverPictures.minimumWidth = width
    }

    private fun avatarsOf(friends: LongArray): List<String> {
        val users = StoreStream.getUsers().users
        val found = ArrayList<String>()
        for (id in friends) {
            if (found.size == PicturePile.MOST) break
            IconUtils.getForUser(users[id] ?: continue, false, pictures.size)?.let { found.add(it) }
        }
        return found
    }

    private fun iconsOf(servers: List<UserProfile.GuildReference>): List<String> {
        val guilds = StoreStream.getGuilds().guilds
        val found = ArrayList<String>()
        for (server in servers) {
            if (found.size == PicturePile.MOST) break
            val guild = guilds[server.a()] ?: continue
            if (guild.icon == null) continue
            IconUtils.getForGuild(guild, null, false, pictures.size)?.let { found.add(it) }
        }
        return found
    }

    private fun text() = TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
        textSize = 14f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(ThemeUi.color(context, "colorTextNormal", currentTextColor))
        // Room to tap it.
        setPadding(0, textEnds, 0, textEnds)
    }
}

/** Small round pictures over each other, each with a bit cut out around the next one, on any background. */
@SuppressLint("ViewConstructor")
internal class PicturePile(context: Context) : LinearLayout(context) {
    val size = ThemeUi.dp(context, 16)
    private val overlap = ThemeUi.dp(context, 4)
    private val ring = ThemeUi.dp(context, 2)
    private val hole = Path()

    init {
        orientation = HORIZONTAL
    }

    fun widthOf(pictures: Int) = pictures * size - (pictures - 1) * overlap

    fun show(links: List<String>) {
        removeAllViews()
        visibility = if (links.isEmpty()) View.GONE else View.VISIBLE
        for (link in links) {
            val picture = SimpleDraweeView(context)
            if (AvatarShape.isAvatar(link)) AvatarShape.applyOrRound(picture, AvatarPlace.PROFILES) else RoundPicture.apply(picture)
            MGImages.setImage(picture, link)
            addView(picture, LayoutParams(size, size).apply { if (childCount > 0) marginStart = -overlap })
        }
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        val next = getChildAt(indexOfChild(child) + 1) ?: return super.drawChild(canvas, child, drawingTime)
        hole.reset()
        val corner = if (AvatarShape.isOn(next)) AvatarShape.corner ?: 0.5f else 0.5f
        val radius = if (corner == 0f) 0f else size * corner + ring
        hole.addRoundRect(
            (next.left - ring).toFloat(),
            (next.top - ring).toFloat(),
            (next.right + ring).toFloat(),
            (next.bottom + ring).toFloat(),
            radius,
            radius,
            Path.Direction.CW,
        )
        val saved = canvas.save()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            canvas.clipOutPath(hole)
        } else {
            @Suppress("DEPRECATION")
            canvas.clipPath(hole, Region.Op.DIFFERENCE)
        }
        val more = super.drawChild(canvas, child, drawingTime)
        canvas.restoreToCount(saved)
        return more
    }

    companion object {
        const val MOST = 3
    }
}
