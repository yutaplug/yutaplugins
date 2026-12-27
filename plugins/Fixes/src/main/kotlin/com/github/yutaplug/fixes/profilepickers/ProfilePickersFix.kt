package com.github.yutaplug.fixes.profilepickers

import android.app.Activity
import android.content.Context
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.stores.StoreStream
import com.discord.stores.StoreUser
import com.discord.widgets.settings.profile.SettingsUserProfileViewModel
import com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.profilestyles.NameLooks
import org.json.JSONObject
import java.lang.ref.WeakReference
import com.discord.api.user.User as ApiUser

/**
 * Newer Discord's Avatar Decoration, Nameplate, Display Name Style and Server Tag rows in the User Profile settings,
 * each opening a sheet to pick one ([ProfileRows]). Only for your own profile, not for your profile in a server.
 */
internal class ProfilePickersFix :
    Fix(
        "ProfilePickers",
        "Profile decorations and server tag",
        "Change your avatar decoration, nameplate, display name style and server tag from the User Profile settings, or take them off, like on newer Discord.",
    ) {
    /** What you wear, read again each time the page is opened. */
    var worn: Worn? = null
        private set

    /** What you own, once it was needed. Main thread only, like everything here. */
    var owned: OwnedItems? = null
        private set
    private val waitingForOwned = ArrayList<(OwnedItems?) -> Unit>()

    /** Bumped when the page opens, so answers for an older one (maybe another account's) are dropped. */
    private var visit = 0

    /** The open page's rows, which their own click listeners keep alive. */
    private var rows: WeakReference<ProfileRows>? = null

    override fun start(context: Context) {
        ServerTags.start(patcher, logger)
        // Each state of the page, right after Discord drew it.
        val stateClass = Class.forName("com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile\$onViewBoundOrOnResume\$1")
        val stateScreen = stateClass.getDeclaredField("this\$0").apply { isAccessible = true }
        patcher.patch(
            stateClass.getDeclaredMethod("invoke", SettingsUserProfileViewModel.ViewState::class.java),
            Hook { call ->
                val loaded = call.args[0] as? SettingsUserProfileViewModel.ViewState.Loaded ?: return@Hook
                if (loaded.guild != null) return@Hook
                try {
                    addRows(stateScreen.get(call.thisObject) as WidgetEditUserOrGuildMemberProfile)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the rows", e)
                }
            },
        )
        active = this
    }

    override fun stop(context: Context) {
        active = null
        ServerTags.stop()
        rows?.get()?.remove()
        rows = null
        worn = null
        owned = null
        waitingForOwned.clear()
        visit++
    }

    private fun addRows(screen: WidgetEditUserOrGuildMemberProfile) {
        val made = ProfileRows.addTo(screen) ?: return
        val me = StoreStream.getUsers().me ?: return
        rows = WeakReference(made)
        val now = Worn.of(me)
        worn = now
        owned = null
        waitingForOwned.clear()
        val mine = ++visit
        made.show(now, null)
        Utils.threadPool.execute {
            val user = try {
                JSONObject(Http.Request.newDiscordRNRequest("/users/@me", "GET").use { it.setRequestTimeout(15_000).execute().text() })
            } catch (e: Throwable) {
                logger.warn("Couldn't load your profile: ${e.message}")
                null
            }
            Utils.mainThread.post {
                if (mine != visit) return@post
                if (user != null) worn = worn?.with(user)
                showRows()
                // Only their names are needed for the rows; the sheets ask for the rest when they're opened.
                if (worn?.decoration != null || worn?.nameplate != null) loadOwned { showRows() }
            }
        }
    }

    private fun showRows() {
        rows?.get()?.show(worn ?: return, owned)
    }

    /** What you own, loaded once per visit to the page; [then] gets null when that failed, and asking again retries. */
    fun loadOwned(then: (OwnedItems?) -> Unit) {
        owned?.let { return then(it) }
        val wearing = worn ?: return then(null)
        waitingForOwned.add(then)
        if (waitingForOwned.size > 1) return
        val mine = visit
        Utils.threadPool.execute {
            val loaded = try {
                OwnedItems.load(wearing, logger)
            } catch (e: Throwable) {
                logger.error("Couldn't load what you own", e)
                null
            }
            Utils.mainThread.post {
                if (mine != visit) return@post
                owned = loaded
                val waiting = ArrayList(waitingForOwned)
                waitingForOwned.clear()
                for (each in waiting) each(loaded)
            }
        }
    }

    /**
     * Changes your profile, like Discord's web app does; both requests answer with your account. [done] gets an error
     * message, or null when it was saved.
     */
    fun save(activity: () -> Activity?, method: String, route: String, change: JSONObject, done: (String?) -> Unit) {
        val mine = visit
        CaptchaRequests.send(activity, logger, route, method, change) { response, error ->
            var problem = error
            if (response != null) {
                try {
                    val user = JSONObject(response)
                    if (!tookOver(change, user)) {
                        logger.warn("$method $route: Discord accepted $change, but your account didn't change")
                        problem = "Discord accepted the change, but didn't make it."
                    }
                    if (mine == visit) {
                        worn = worn?.with(user)
                        showRows()
                    }
                    showEverywhere(response, user)
                } catch (e: Throwable) {
                    // It's saved all the same; Discord sends the change again by itself.
                    logger.error("Couldn't show what was saved", e)
                }
            }
            done(problem)
        }
    }

    /** Whether [user], Discord's answer, has what [change] asked for. Discord leaves fields it doesn't take out silently. */
    private fun tookOver(change: JSONObject, user: JSONObject): Boolean {
        val now = Worn(null, null, null, null).with(user)
        val style = "display_name_font_id"
        if (change.has(style) && user.has(Worn.STYLE) && change.isNull(style) != (now.style == null)) return false
        val picks = listOf(
            Triple(ItemKind.DECORATION.saveAs, Worn.DECORATION, now.decoration?.sku),
            Triple(ItemKind.NAMEPLATE.saveAs, Worn.COLLECTIBLES, now.nameplate?.sku),
            Triple("identity_guild_id", Worn.SERVER, now.tag?.serverId),
        )
        return picks.none { (asked, answer, id) -> change.has(asked) && user.has(answer) && change.text(asked) != id?.toString() }
    }

    /**
     * Gives Discord's stores your changed account. Aliucord's Decorations plugin keeps what an update leaves out or
     * has as null, so something you took off stayed on until a restart: the fields are set here, also to null.
     */
    private fun showEverywhere(response: String, user: JSONObject) {
        val api = GsonUtils.gsonRestApi.fromJson(response, ApiUser::class.java)
        val id = user.optString("id").toLong()
        if (user.has(Worn.STYLE) && user.isNull(Worn.STYLE)) NameLooks.forgetProfile(id)
        StoreStream.getDispatcherYesThisIsIntentional().schedule {
            try {
                val store = StoreStream.getUsers()
                if (store.me?.id != id) return@schedule
                store.handleUserUpdated(api)
                val listed = (USERS.get(store) as Map<*, *>)[id]
                for ((key, name) in FIELDS) {
                    if (!user.has(key)) continue
                    val value = ApiUser::class.java.getField(name).get(api)
                    for (each in arrayOf(store.me, listed)) each?.javaClass?.getField(name)?.set(each, value)
                }
            } catch (_: NoSuchFieldException) {
                // An Aliucord whose installer didn't add them: Discord shows none of these then.
            } catch (e: Throwable) {
                logger.error("Couldn't update your account", e)
            }
        }
    }

    companion object {
        /** The running fix, for the sheets, which Android may make again by itself. */
        var active: ProfilePickersFix? = null
            private set

        private val USERS by lazy { StoreUser::class.java.getDeclaredField("users").apply { isAccessible = true } }

        /** The API's names of what's changed here, and Aliucord's in Discord's users. */
        private val FIELDS = listOf(
            Pair(Worn.DECORATION, "avatarDecorationData"),
            Pair(Worn.COLLECTIBLES, "collectibles"),
            Pair(Worn.STYLE, "displayNameStyles"),
            Pair(Worn.SERVER, "primaryGuild"),
        )
    }
}
