package com.github.yutaplug.fixes.profilepickers

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.api.rn.user.RNUserProfile
import com.discord.app.AppBottomSheet
import com.discord.stores.StoreStream
import com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.utilities.icon.IconUtils
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.identity.IdentityEditor
import com.github.yutaplug.fixes.profilestyles.NamePainter
import com.discord.widgets.settings.profile.SettingsUserProfileViewModel.ViewState.Loaded as PageState
import com.discord.widgets.user.profile.UserProfileHeaderViewModel.ViewState.Loaded as HeaderState

/** Asks for something a sheet needs, and says whether it's there. */
private typealias Load = (ProfilePickersFix, (Boolean) -> Unit) -> Unit

/**
 * The rows in the User Profile settings: what you wear now, and a sheet to change each. All are under "About me", but
 * the display name's style, which is under the display name, and the badges, right above "About me".
 */
internal class ProfileRows private constructor(private val screen: WidgetEditUserOrGuildMemberProfile, list: LinearLayout) {
    private val context: Context = list.context
    private val box = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        tag = TAG
        // Room to scroll the last row above the page's round Save button.
        setPadding(0, 0, 0, ThemeUi.dp(context, 80))
    }

    private val portrait = PickerViews.Portrait(context, 40, animated = false)
    private val decorationName = PickerViews.line(context, "")
    private val effectPicture = PickerViews.EffectPicture(context)
    private val effectName = PickerViews.line(context, "")
    private val framePicture = PickerViews.FramedCard(context, 32, 16)
    private val frameName = PickerViews.line(context, "")
    private val nameplateName = PickerViews.line(context, "")
    private val name = PickerViews.line(context, "")
    private val serverPicture = PickerViews.serverPicture(context)
    private val serverName = PickerViews.line(context, "")
    private val chip = PickerViews.Chip(context)
    private val plate: PickerViews.Plate

    /** The Display Name Style row, which goes under the display name instead of with the others. */
    private val styleBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        tag = IdentityEditor.STYLE_TAG
    }

    /** The Badges row, right above "About me". */
    private val badgesBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val badgeIcons = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private var shownBadges: BadgeList? = null

    /** The crossed-out circles shown instead of a picture while there's nothing to show. */
    private val noDecoration = PickerViews.noneIcon(context)
    private val noEffect = PickerViews.noneIcon(context)
    private val noFrame = PickerViews.noneIcon(context)
    private val noNameplate = PickerViews.noneIcon(context)

    // In the order newer Discord has them.
    init {
        section("Display Name Style", row(name), into = styleBox, nitro = true) { NameStyleSheet() }
        for (picture in listOf(portrait, effectPicture, framePicture)) picture.layoutParams = place(48)
        for (icon in listOf(noDecoration, noEffect, noFrame, noNameplate)) icon.layoutParams = place(32)
        val profile = { fix: ProfilePickersFix, then: (Boolean) -> Unit -> fix.loadProfile(then) }
        section("Badges", row(badgeIcons), into = badgesBox, load = { fix, then -> fix.loadBadges(then) }) { BadgeSheet() }
        section("Avatar Decoration", row(noDecoration, portrait, decorationName)) { ItemSheet(ItemKind.DECORATION) }
        section("Profile Effect", row(noEffect, effectPicture, effectName), load = profile) { ItemSheet(ItemKind.EFFECT) }
        section("Profile Frame", row(noFrame, framePicture, frameName), load = profile) { ItemSheet(ItemKind.FRAME) }
        plate = PickerViews.Plate(context, HEIGHT, row(noNameplate, nameplateName))
        section("Nameplate", plate) { ItemSheet(ItemKind.NAMEPLATE) }
        serverPicture.layoutParams = place(40)
        chip.layoutParams = LinearLayout.LayoutParams(PickerViews.WRAP, PickerViews.WRAP).apply {
            val side = ThemeUi.dp(context, 8)
            setMargins(side, 0, side, 0)
        }
        section("Server Tag", row(serverPicture, serverName, chip)) { ServerTagSheet() }

        // Under the display name when Display name and pronouns is on, which may add it only after this.
        val above = list.findViewWithTag<View>(IdentityEditor.NAME_TAG) ?: list.findViewById(Utils.getResId("nick_container", "id"))
        list.addView(styleBox, list.indexOfChild(above) + 1, LinearLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP))
        val bio = list.findViewById<View>(Utils.getResId("bio_header", "id"))
        list.addView(badgesBox, list.indexOfChild(bio), LinearLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP))
        list.addView(box, LinearLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP))
    }

    /**
     * Shows [profile]'s badges at the top of the page. Discord compares profiles without their badges, which it doesn't
     * know, so it drops a profile with nothing else changed. The page goes on using the old one, which gets them here.
     */
    fun showInHeader(profile: RNUserProfile) {
        val header = screen.view?.findViewById<UserProfileHeaderView>(Utils.getResId("user_settings_profile_header_view", "id")) ?: return
        val page = WidgetEditUserOrGuildMemberProfile.`access$getViewModel$p`(screen).viewState as? PageState ?: return
        val used = page.userProfile as? RNUserProfile ?: return
        RNUserProfile::class.java.getDeclaredField("badges").apply { isAccessible = true }.set(used, profile.badges)
        // Discord's own function that makes the header's state from the page's.
        val maker = Class.forName("com.discord.widgets.settings.profile.SettingsUserProfileViewModel\$observeHeaderViewState\$1")
        val state = maker.getMethod("call", Any::class.java).invoke(maker.getField("INSTANCE").get(null), page)
        header.updateViewState(state as? HeaderState ?: return)
    }

    /** The badges others see, and how many more there are when they don't all fit. */
    private fun showBadges(badges: BadgeList?) {
        if (badges === shownBadges) return
        shownBadges = badges
        badgeIcons.removeAllViews()
        val shown = badges?.shown ?: return
        if (shown.isEmpty()) {
            badgeIcons.addView(PickerViews.line(context, "None"))
            return
        }
        val size = ThemeUi.dp(context, 28)
        for (badge in shown.take(MAX_BADGES)) {
            val icon = SimpleDraweeView(context)
            icon.contentDescription = badge.name
            badge.picture?.let { IconUtils.setIcon(icon, it) }
            badgeIcons.addView(icon, LinearLayout.LayoutParams(size, size).apply { marginEnd = ThemeUi.dp(context, 8) })
        }
        if (shown.size > MAX_BADGES) badgeIcons.addView(PickerViews.line(context, "+${shown.size - MAX_BADGES}"))
    }

    /** Shows [picture], or [none] when there's nothing worn. Neither while that isn't known yet. */
    private fun showEither(picture: View?, none: View, item: LookItem?, known: Boolean = true) {
        picture?.visibility = if (item == null) View.GONE else View.VISIBLE
        none.visibility = if (item == null && known) View.VISIBLE else View.GONE
    }

    /** A picture's place at the start of a row, [size]dp wide and high. */
    private fun place(size: Int) = LinearLayout.LayoutParams(ThemeUi.dp(context, size), ThemeUi.dp(context, size)).apply {
        marginEnd = ThemeUi.dp(context, 16)
    }

    fun show(worn: Worn, owned: OwnedItems?, badges: BadgeList?) {
        showBadges(badges)
        showEither(portrait, noDecoration, worn.decoration)
        portrait.wear(worn.decoration)
        decorationName.text = nameOf(ItemKind.DECORATION, worn, owned)
        val effect = known(ItemKind.EFFECT, worn, owned)
        showEither(effectPicture, noEffect, effect, worn.profile != null)
        effectPicture.wear(effect)
        effectName.text = nameOf(ItemKind.EFFECT, worn, owned)
        val frame = known(ItemKind.FRAME, worn, owned)
        showEither(framePicture, noFrame, frame, worn.profile != null)
        framePicture.wear(frame)
        frameName.text = nameOf(ItemKind.FRAME, worn, owned)
        showEither(null, noNameplate, worn.nameplate)
        plate.wear(worn.nameplate)
        nameplateName.text = nameOf(ItemKind.NAMEPLATE, worn, owned)
        StoreStream.getUsers().me?.let { name.text = PickerViews.displayName(it) }
        NamePainter.paint(name, worn.style?.look())
        val server = worn.tag?.let { StoreStream.getGuilds().getGuild(it.serverId) }
        serverPicture.visibility = if (server == null) View.GONE else View.VISIBLE
        if (server != null) PickerViews.showServer(serverPicture, server)
        serverName.text = if (worn.tag == null) "Select a Server Tag" else server?.name
        chip.show(worn.tag)
    }

    private fun known(kind: ItemKind, worn: Worn, owned: OwnedItems?): LookItem? {
        val item = kind.of(worn) ?: return null
        return owned?.known(kind, item) ?: item
    }

    private fun nameOf(kind: ItemKind, worn: Worn, owned: OwnedItems?): String {
        // Not known yet, rather than none.
        if (kind.onProfile && worn.profile == null) return ""
        val item = known(kind, worn, owned) ?: return "None"
        return item.name ?: if (owned == null) "" else OwnedItems.UNKNOWN
    }

    fun remove() {
        for (each in listOf(box, styleBox, badgesBox)) (each.parent as? ViewGroup)?.removeView(each)
    }

    /** Opens a sheet once what it changes has loaded. */
    private fun openLoaded(fix: ProfilePickersFix, load: Load, sheet: () -> AppBottomSheet) = load(fix) { known ->
        when {
            !screen.isAdded || screen.parentFragmentManager.isStateSaved -> {}
            known -> sheet().show(screen.parentFragmentManager, SHEET)
            else -> Utils.showToast("Couldn't load your profile")
        }
    }

    private fun section(
        title: String,
        content: View,
        into: LinearLayout = box,
        nitro: Boolean = false,
        load: Load? = null,
        sheet: () -> AppBottomSheet,
    ) {
        into.addView(PickerViews.header(context, title).also { if (nitro) addNitroWheel(it) })
        val card = PickerViews.card(context)
        val tap = View(context).apply {
            background = PickerViews.ripple(context)
            contentDescription = title
            setOnClickListener {
                val manager = screen.parentFragmentManager
                val fix = ProfilePickersFix.active
                when {
                    // Until Discord said who you are there's nothing to change.
                    fix?.worn == null -> {}
                    load != null -> openLoaded(fix, load, sheet)
                    nitro && !StyleNitro.isThere() -> StyleNitro.offer(manager)
                    else -> sheet().show(manager, SHEET)
                }
            }
        }
        card.addView(content, ViewGroup.LayoutParams(PickerViews.MATCH, ThemeUi.dp(context, HEIGHT)))
        card.addView(tap, ViewGroup.LayoutParams(PickerViews.MATCH, ThemeUi.dp(context, HEIGHT)))
        into.addView(card)
    }

    /** [parts] next to each other, then the arrow at the end. A name takes the room that's left, cut off when it's longer. */
    private fun row(vararg parts: View): LinearLayout {
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            val side = ThemeUi.dp(context, 16)
            setPadding(side, 0, side, 0)
        }
        for (part in parts) row.addView(part, part.layoutParams ?: LinearLayout.LayoutParams(0, PickerViews.WRAP, 1f))
        val arrow = ImageView(context)
        val icon = Utils.getResId("ic_arrow_right_24dp", "drawable")
        if (icon != 0) arrow.setImageDrawable(ContextCompat.getDrawable(context, icon)?.mutate())
        arrow.setColorFilter(ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
        row.addView(arrow, LinearLayout.LayoutParams(ThemeUi.dp(context, 24), ThemeUi.dp(context, 24)))
        return row
    }

    /** The Nitro mark Discord puts after such headers. */
    private fun addNitroWheel(header: TextView) {
        val icon = Utils.getResId("ic_nitro_wheel_16dp", "drawable")
        if (icon == 0) return
        val wheel = ContextCompat.getDrawable(context, icon)?.mutate() ?: return
        wheel.setTint(ThemeUi.color(context, "colorTextNormal", Color.LTGRAY))
        header.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, wheel, null)
        header.compoundDrawablePadding = ThemeUi.dp(context, 4)
    }

    companion object {
        private const val TAG = "FixesProfilePickers"
        private const val SHEET = "FixesProfilePicker"

        /** Each card's height, in dp. */
        private const val HEIGHT = 64

        /** How many badges fit in their row, also on narrow phones. */
        private const val MAX_BADGES = 6

        /** Adds the rows to the page, or returns null when it has them already. */
        fun addTo(screen: WidgetEditUserOrGuildMemberProfile): ProfileRows? {
            val list = screen.view?.findViewById<LinearLayout>(Utils.getResId("profile_container", "id")) ?: return null
            if (list.findViewWithTag<View>(TAG) != null) return null
            return ProfileRows(screen, list)
        }
    }
}
