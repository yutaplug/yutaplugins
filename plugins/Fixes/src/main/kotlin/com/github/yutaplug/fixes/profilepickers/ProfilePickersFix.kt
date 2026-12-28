package com.github.yutaplug.fixes.profilepickers

import android.app.Activity
import android.content.Context
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.api.rn.user.RNUserProfile
import com.aliucord.patcher.Hook
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.api.user.UserProfile
import com.discord.stores.StoreStream
import com.discord.stores.StoreUser
import com.discord.widgets.settings.profile.SettingsUserProfileViewModel
import com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.profilestyles.NameLooks
import com.github.yutaplug.fixes.profilestyles.ProfileLooks
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import com.discord.api.user.User as ApiUser

/**
 * Newer Discord's Display Name Style, Badges, Avatar Decoration, Profile Effect, Profile Frame, Nameplate and Server Tag rows
 * in the User Profile settings, each opening a sheet to pick one ([ProfileRows]). Only for your own profile, not for your profile in a server.
 */
internal class ProfilePickersFix :
    Fix(
        "ProfilePickers",
        "Profile decorations and server tag",
        "Change your display name style, avatar decoration, profile effect, profile frame, nameplate and server tag from the User Profile settings, or take them off, and hide badges, like on newer Discord.",
    ) {
    /** What you wear, read again each time the page is opened. */
    var worn: Worn? = null
        private set

    /** What you own, once it was needed. Main thread only, like everything here. */
    var owned: OwnedItems? = null
        private set
    private val waitingForOwned = ArrayList<(OwnedItems?) -> Unit>()
    private val waitingForProfile = ArrayList<(Boolean) -> Unit>()

    /** Your badges, once they've loaded. */
    var badges: BadgeList? = null
        private set
    private val waitingForBadges = ArrayList<(Boolean) -> Unit>()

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
        waitingForProfile.clear()
        badges = null
        waitingForBadges.clear()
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
        waitingForProfile.clear()
        badges = null
        waitingForBadges.clear()
        val mine = ++visit
        made.show(now, null, null)
        loadBadges {}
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
                loadProfile {
                    // Only their names and pictures are needed for the rows; the sheets ask for the rest when they're opened.
                    val wearing = worn
                    if (wearing != null && ItemKind.values().any { it.of(wearing) != null }) loadOwned { showRows() }
                }
            }
        }
    }

    /** Asks for your badges, once per visit to the page. [then] gets whether they're known now. */
    fun loadBadges(then: (Boolean) -> Unit) {
        if (badges != null) return then(true)
        waitingForBadges.add(then)
        if (waitingForBadges.size > 1) return
        val mine = visit
        Utils.threadPool.execute {
            val loaded = try {
                val answer = Http.Request.newDiscordRNRequest("/users/@me/badges", "GET")
                    .use { it.setRequestTimeout(15_000).execute().text() }
                BadgeList.of(JSONObject(answer))
            } catch (e: Throwable) {
                logger.warn("Couldn't load your badges: ${e.message}")
                null
            }
            Utils.mainThread.post {
                if (mine != visit) return@post
                badges = loaded
                showRows()
                val waiting = ArrayList(waitingForBadges)
                waitingForBadges.clear()
                for (each in waiting) each(loaded != null)
            }
        }
    }

    /** Hides and sorts your badges like in [next]. They're asked for again afterwards, as the web app does. */
    fun saveBadges(activity: () -> Activity?, next: BadgeList, done: (String?) -> Unit) {
        val before = badges ?: return done("Couldn't load your badges.")
        val mine = visit
        val id = StoreStream.getUsers().me?.id
        val change = next.changesFrom(before, StyleNitro.isThere())
        if (change.length() == 0) return done(null)
        CaptchaRequests.send(activity, logger, "/users/@me/badges/settings", "PATCH", change) { response, error ->
            if (response == null) return@send done(error)
            // Your profile, with the badges it shows now.
            if (id != null) {
                StoreStream.getUserProfile().fetchProfile(id, null, false) { profile ->
                    Utils.mainThread.post { if (mine == visit) showInHeader(profile) }
                }
            }
            if (mine != visit) return@send done(null)
            badges = null
            loadBadges { loaded ->
                if (!loaded) {
                    badges = next
                    showRows()
                }
                val took = badges?.sameHidden(next) != false
                if (!took) logger.warn("Discord accepted $change, but your badges didn't change")
                done(if (took) null else "Discord accepted the change, but didn't make it.")
            }
        }
    }

    private fun showInHeader(profile: UserProfile?) {
        try {
            rows?.get()?.showInHeader(profile as? RNUserProfile ?: return)
        } catch (e: Throwable) {
            logger.error("Couldn't show your badges at the top of the page", e)
        }
    }

    /** Asks for your profile's effect and frame, once per visit to the page. [then] gets whether they're known now. */
    fun loadProfile(then: (Boolean) -> Unit) {
        val me = StoreStream.getUsers().me
        if (worn == null || me == null) return then(false)
        if (worn?.profile != null) return then(true)
        waitingForProfile.add(then)
        if (waitingForProfile.size > 1) return
        val mine = visit
        val id = me.id
        Utils.threadPool.execute {
            val profile = try {
                val answer = Http.Request.newDiscordRNRequest("/users/$id/profile?with_mutual_guilds=false", "GET")
                    .use { it.setRequestTimeout(15_000).execute().text() }
                WornProfile.of(JSONObject(answer).getJSONObject("user_profile"))
            } catch (e: Throwable) {
                logger.warn("Couldn't load your profile's effect and frame: ${e.message}")
                null
            }
            Utils.mainThread.post {
                if (mine != visit) return@post
                if (profile != null) {
                    worn = worn?.with(profile)
                    // Loaded by a sheet before this: it lacks one you wear without having bought it.
                    if (worn?.let { owned?.hasAll(it) } == false) owned = null
                    showRows()
                }
                val waiting = ArrayList(waitingForProfile)
                waitingForProfile.clear()
                for (each in waiting) each(profile != null)
            }
        }
    }

    private fun showRows() {
        rows?.get()?.show(worn ?: return, owned, badges)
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

    /** Changes what your profile wears to [next]. Discord answers with the profile, not with your account. */
    fun saveProfile(activity: () -> Activity?, next: WornProfile, done: (String?) -> Unit) {
        val mine = visit
        val id = StoreStream.getUsers().me?.id ?: return done("Couldn't find your account.")
        val change = JSONObject().put(WornProfile.SAVE_AS, JSONArray(next.skus().map { it.toString() }))
        CaptchaRequests.send(activity, logger, "/users/@me/profile", "PATCH", change) { response, error ->
            var problem = error
            if (response != null) {
                try {
                    val answer = JSONObject(response)
                    val now = if (answer.has(WornProfile.LIST)) WornProfile.of(answer) else next
                    if (now.skus().toSet() != next.skus().toSet()) {
                        logger.warn("Discord accepted $change, but your profile has ${now.skus()}")
                        problem = "Discord accepted the change, but didn't make it."
                    }
                    if (mine == visit) {
                        worn = worn?.with(now)
                        showRows()
                    }
                    ProfileLooks.wear(id, now.of(ItemKind.EFFECT)?.sku ?: 0L, now.of(ItemKind.FRAME)?.sku ?: 0L)
                } catch (e: Throwable) {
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
