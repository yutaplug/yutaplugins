package com.github.yutaplug.fixes.modernprofile

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.wrappers.users.globalName
import com.discord.models.presence.Presence
import com.discord.models.user.User
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.discord.utilities.presence.PresenceUtils
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.discord.views.StatusView
import com.discord.widgets.user.WidgetUserMutualGuilds
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.CardPiece
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.modernlayout.ModernShapes
import com.github.yutaplug.fixes.profilestyles.ProfileStylesFix
import com.github.yutaplug.fixes.squareavatars.AvatarShape

/** Rows of one of Discord's layouts, all on one card. */
internal abstract class CardRows<T>(private val layout: String, private val items: List<T>) :
    RecyclerView.Adapter<CardRows.Row>() {
    internal class Row(view: View) : RecyclerView.ViewHolder(view)

    /** Once for each view, before anything is shown in it. */
    protected abstract fun prepare(row: View)

    protected abstract fun fill(row: View, item: T)

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Row {
        val row = LayoutInflater.from(parent.context).inflate(Utils.getResId(layout, "layout"), parent, false)
        val side = ThemeUi.dp(row.context, SIDE)
        val ends = ThemeUi.dp(row.context, 12)
        row.setPadding(side, ends, side, ends)
        prepare(row)
        return Row(row)
    }

    override fun onBindViewHolder(holder: Row, position: Int) {
        val row = holder.itemView
        val context = row.context
        val first = position == 0
        val last = position == items.size - 1
        val radius = ThemeUi.dp(context, 16).toFloat()
        row.background = ModernShapes.pressable(
            context,
            CardPiece(
                ModernColors.card(context),
                radius,
                first,
                last,
                ModernColors.line(context),
                ThemeUi.dp(context, SIDE + PICTURE + SIDE),
                Math.max(1, ThemeUi.dp(context, 1) / 2),
            ),
            CardPiece(-1, radius, first, last),
        )
        fill(row, items[position])
    }

    protected fun <V : View> View.part(name: String): V = findViewById(Utils.getResId(name, "id"))

    protected fun resize(view: View, dp: Int) {
        val size = ThemeUi.dp(view.context, dp)
        view.layoutParams = view.layoutParams.apply {
            width = size
            height = size
        }
    }

    protected companion object {
        const val SIDE = 16
        const val PICTURE = 32
    }
}

internal class FriendRows(
    friends: List<User>,
    private val presences: Map<*, *>,
    /** The sheet's color. */
    private val behind: Int,
    private val open: (Long) -> Unit,
) : CardRows<User>("widget_user_profile_adapter_item_friend", friends) {
    override fun prepare(row: View) {
        resize(row.part("user_profile_adapter_item_friend_avatar"), PICTURE)
        // The servers they're in too, which newer Discord doesn't show here.
        row.part<View>("user_profile_adapter_item_friend_mutual").visibility = View.GONE
        // The ring around it, in the card's color.
        row.part<StatusView>("user_profile_adapter_item_friend_status")
            .setBackgroundColor(ColorUtils.compositeColors(ModernColors.card(row.context), behind or (0xFF shl 24)))
    }

    override fun fill(row: View, item: User) {
        val avatar = row.part<SimpleDraweeView>("user_profile_adapter_item_friend_avatar")
        AvatarShape.apply(avatar)
        MGImages.setImage(avatar, IconUtils.getForUser(item, false, ThemeUi.dp(row.context, PICTURE)))
        val name = row.part<TextView>("user_profile_adapter_item_friend_user_name")
        name.text = item.globalName?.takeIf { it.trim().isNotEmpty() } ?: item.username
        ProfileStylesFix.paintName(name, item, item.id, 0L)
        val presence = presences[item.id] as? Presence
        row.part<StatusView>("user_profile_adapter_item_friend_status").setPresence(presence)
        val status = row.part<SimpleDraweeSpanTextView>("user_profile_adapter_item_friend_user_game")
        PresenceUtils.setPresenceText(presence, false, status, true, false)
        row.setOnClickListener { open(item.id) }
    }
}

internal class ServerRows(servers: List<WidgetUserMutualGuilds.Model.Item>, private val open: (Long) -> Unit) :
    CardRows<WidgetUserMutualGuilds.Model.Item>("widget_user_profile_adapter_item_server", servers) {
    override fun prepare(row: View) {
        resize(row.part("user_profile_adapter_item_server_wrap"), PICTURE)
        resize(row.part("user_profile_adapter_item_server_image"), PICTURE)
    }

    override fun fill(row: View, item: WidgetUserMutualGuilds.Model.Item) {
        val guild = item.guild ?: return
        val picture = ThemeUi.dp(row.context, PICTURE)
        val icon = row.part<SimpleDraweeView>("user_profile_adapter_item_server_image")
        val letters = row.part<TextView>("user_profile_adapter_item_server_text")
        icon.visibility = if (guild.icon == null) View.GONE else View.VISIBLE
        letters.visibility = if (guild.icon == null) View.VISIBLE else View.GONE
        if (guild.icon == null) letters.text = guild.shortName else MGImages.setImage(icon, IconUtils.getForGuild(guild, null, false, picture))
        row.part<TextView>("user_profile_adapter_item_server_name").text = guild.name

        // Who they are there, when that's different.
        val member = item.guildMember?.takeIf { it.hasAvatar() }
        val nickname = row.part<TextView>("user_profile_adapter_item_user_display_name")
        nickname.text = item.nick ?: item.user?.let { it.globalName ?: it.username }
        nickname.visibility = if (item.nick != null || member != null) View.VISIBLE else View.GONE
        val avatar = row.part<SimpleDraweeView>("guild_member_avatar")
        avatar.visibility = if (member == null) View.GONE else View.VISIBLE
        if (member != null) {
            AvatarShape.apply(avatar)
            MGImages.setImage(avatar, IconUtils.INSTANCE.getForGuildMember(member, ThemeUi.dp(row.context, 16), false))
        }
        row.setOnClickListener { open(guild.id) }
    }
}
