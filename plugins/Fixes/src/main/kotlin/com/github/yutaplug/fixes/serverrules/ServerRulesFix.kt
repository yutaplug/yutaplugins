package com.github.yutaplug.fixes.serverrules

import android.content.Context
import android.net.Uri
import androidx.fragment.app.FragmentActivity
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.api.guildjoinrequest.ApplicationStatus
import com.discord.models.domain.Model
import com.discord.models.domain.ModelInvite
import com.discord.models.domain.ModelMemberVerificationForm
import com.discord.models.domain.ModelMemberVerificationFormResponse
import com.discord.restapi.RestAPIParams
import com.discord.stores.StoreStream
import com.discord.utilities.rest.RestAPI
import com.discord.widgets.chat.input.ChatInputViewModel
import com.discord.widgets.chat.input.WidgetChatInput
import com.discord.widgets.guilds.invite.WidgetGuildInvite
import com.discord.widgets.servers.member_verification.WidgetMemberVerification
import com.discord.widgets.tabs.WidgetTabsHost
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import org.json.JSONArray
import org.json.JSONObject
import rx.Observable
import java.io.StringReader
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Joining a server that makes you agree to its rules first. 126.21 opens the rules screen before it joins, and loads
 * the rules with `GET /guilds/{id}/member-verification` alone. For someone who isn't in the server yet, Discord now
 * answers that with 403 unless the server is in Discovery, so the screen showed "Oops! Looks like that didn't work",
 * closed, and the join never happened. The endpoint takes the invite the rules are read through as `invite_code`,
 * which newer clients send: this adds it. The answer also leaves out field keys 126.21's reader requires, which are
 * filled in before it reads them (`completeFields`).
 *
 * The rules screen is opened with the invite (`WidgetMemberVerification.Companion.create`), so its code is noted
 * there by server, and the rules request for that server (`RestAPI.getGuildMemberVerificationForm`, once per screen)
 * is swapped for one with the code. Without a noted invite, Discord's own request runs.
 *
 * 126.21 also sends the answer (`PUT /guilds/{id}/requests/@me`) without ever accepting the invite, as the rules came
 * before joining then. Discord now takes it only from someone who accepted the invite (a pending member, or a join
 * request in servers that can't be previewed), and answered 403: "Failed to update your settings". Complete now
 * accepts the invite first, then sends 126.21's own request, and once it's approved closes the invite page and opens
 * the server ([openServer]).
 *
 * In such servers, the chat box was also replaced by "You must complete a few more steps before you can talk" for a
 * moment at each start: 126.21 saves your servers, but not your membership in them, and takes that it's not there yet
 * for not having agreed ([patchChatBox]).
 */
internal class ServerRulesFix :
    Fix(
        "ServerRules",
        "Joining servers with rules",
        "Fixes \"Oops! Looks like that didn't work\" when joining a server that asks you to agree to its rules first. " +
            "In servers you're in, the chat box no longer turns into a notice about that while the app starts.",
    ) {
    /** Invite code per server id, from the last rules screens opened through an invite. Small and bounded. */
    private val inviteCodes = object : LinkedHashMap<Long, String>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String>?) = size > 8
    }

    /** The chat box's state is made when something about its channel changes, not while typing. */
    private fun patchChatBox() {
        val state = ChatInputViewModel.ViewState.Loaded::class.java.declaredConstructors.first { it.parameterTypes.size == 26 }
        patcher.patch(
            state,
            PreHook { call ->
                val args = call.args
                // Your membership (3) isn't known, but the notice about the rules (22) would show.
                if (args[3] != null || args[22] != true) return@PreHook
                args[22] = false
                // Whether the chat box shows (15): not with another notice, for a preview (7), Discord's own DM (8), an
                // announcement channel (11), the server's verification level (16) or a timeout (19).
                args[15] = args[7] != true && args[8] != true && args[11] != true && args[16] != true && args[19] != true
            },
        )
        Utils.mainThread.post {
            try {
                freeOpenChatBox()
            } catch (e: Throwable) {
                logger.error("Couldn't bring the open chat box back", e)
            }
        }
    }

    /** The same for the chat that's open already: Discord often sets it up before Fixes starts. */
    private fun freeOpenChatBox() {
        val homeId = Utils.getResId("widget_tabs_host_home", "id")
        val boxId = Utils.getResId("widget_chat_input", "id")
        for (screen in OpenActivities.all()) {
            for (host in (screen as? FragmentActivity)?.supportFragmentManager?.fragments ?: continue) {
                if (host !is WidgetTabsHost || host.view == null) continue
                val home = host.childFragmentManager.findFragmentById(homeId) ?: continue
                if (home.view == null) continue
                val box = home.childFragmentManager.findFragmentById(boxId) as? WidgetChatInput ?: continue
                if (box.view == null) continue
                val state = WidgetChatInput.`access$getViewModel$p`(box).viewState as? ChatInputViewModel.ViewState.Loaded
                if (state == null || state.meGuildMember != null || !state.shouldShowVerificationGate) continue
                val shows = !state.isLurking && !state.isSystemDM && !state.shouldShowFollow &&
                    !state.isVerificationLevelTriggered && !state.isCommunicationDisabled
                fieldOf("shouldShowVerificationGate").setBoolean(state, false)
                fieldOf("isInputShowing").setBoolean(state, shows)
                WidgetChatInput.`access$configureUI`(box, state)
            }
        }
    }

    private fun fieldOf(name: String) =
        ChatInputViewModel.ViewState.Loaded::class.java.getDeclaredField(name).apply { isAccessible = true }

    override fun start(context: Context) {
        patchChatBox()
        patcher.patch(
            WidgetMemberVerification.Companion::class.java.getDeclaredMethod(
                "create",
                Context::class.java,
                java.lang.Long.TYPE,
                String::class.java,
                ModelInvite::class.java,
            ),
            PreHook { call ->
                val guildId = call.args[1] as Long
                val code = (call.args[3] as ModelInvite?)?.code
                synchronized(inviteCodes) {
                    if (code != null && code.isNotEmpty()) inviteCodes[guildId] = code else inviteCodes.remove(guildId)
                }
            },
        )

        patcher.patch(
            RestAPI::class.java.getDeclaredMethod("getGuildMemberVerificationForm", java.lang.Long.TYPE),
            PreHook { call ->
                val guildId = call.args[0] as Long
                val code = synchronized(inviteCodes) { inviteCodes[guildId] } ?: return@PreHook
                call.result = Observable.D(Callable { loadRules(guildId, code) })
            },
        )

        // Complete: the invite is accepted first, then 126.21's own answer to the rules is sent.
        patcher.patch(
            RestAPI::class.java.getDeclaredMethod(
                "createGuildJoinRequest",
                java.lang.Long.TYPE,
                RestAPIParams.MemberVerificationForm::class.java,
            ),
            PreHook { call ->
                if (resending.get() == true) return@PreHook
                val guildId = call.args[0] as Long
                val code = synchronized(inviteCodes) { inviteCodes[guildId] } ?: return@PreHook
                val api = call.thisObject as RestAPI
                val form = call.args[1] as RestAPIParams.MemberVerificationForm
                call.result = Observable.D(Callable { acceptInvite(code) }).A(
                    j0.k.b<Boolean, Observable<ModelMemberVerificationFormResponse>> {
                        resending.set(true)
                        try {
                            api.createGuildJoinRequest(guildId, form)
                        } finally {
                            resending.set(false)
                        }
                    },
                ).G(
                    j0.k.b<ModelMemberVerificationFormResponse, ModelMemberVerificationFormResponse> { response ->
                        // Joined (not waiting for a moderator): into the server, like a join without rules.
                        if (response.applicationStatus == ApplicationStatus.APPROVED) {
                            Utils.mainThread.post { openServer(guildId) }
                        }
                        response
                    },
                )
            },
        )
    }

    /**
     * The invite page (`WidgetGuildInvite`) closes itself when 126.21's join flow finishes, but that flow stopped at the
     * rules screen, so the page was left offering Accept Invite for a server already joined. It's closed here, and the
     * server is opened, as the flow does when a join needs no rules.
     */
    private fun openServer(guildId: Long) {
        val screens = ArrayList(OpenActivities.inBackground())
        OpenActivities.front()?.let { if (!screens.contains(it)) screens.add(it) }
        for (screen in screens) {
            val fragments = (screen as? FragmentActivity)?.supportFragmentManager?.fragments ?: continue
            if (fragments.any { it is WidgetGuildInvite }) screen.finish()
        }
        StoreStream.getGuildSelected().set(guildId)
    }

    /** Set while the form is sent again after the invite, so that call goes through as Discord made it. */
    private val resending = ThreadLocal<Boolean>()

    /**
     * Accepts [code] (`POST /invites/{code}`), which makes you a pending member of the server or files your join
     * request: only then does Discord take the answer to its rules. A captcha, if Discord asks for one, is shown on the
     * screen in front. Blocking: runs on Discord's network thread when it subscribes. A failure shows why and fails
     * Complete the way Discord's own failure does.
     */
    private fun acceptInvite(code: String): Boolean {
        val done = CountDownLatch(1)
        var failure: String? = null
        CaptchaRequests.send({ OpenActivities.front() }, logger, "/invites/" + Uri.encode(code), "POST", JSONObject()) { _, error ->
            failure = error
            done.countDown()
        }
        if (!done.await(INVITE_WAIT_MINUTES, TimeUnit.MINUTES)) failure = "Joining the server took too long."
        failure?.let {
            logger.warn("Couldn't accept the invite: $it")
            Utils.mainThread.post { Utils.showToast(it, true) }
            throw IllegalStateException(it)
        }
        return true
    }

    override fun stop(context: Context) {
        synchronized(inviteCodes) { inviteCodes.clear() }
    }

    /** Runs when Discord subscribes, on its network thread. A failure fails the screen the way Discord's does. */
    private fun loadRules(guildId: Long, code: String): ModelMemberVerificationForm {
        val path = "/guilds/$guildId/member-verification?invite_code=" + URLEncoder.encode(code, "UTF-8")
        val body = Http.Request.newDiscordRNRequest(path, "GET").use { request ->
            request.execute().use { response ->
                val text = response.text()
                if (!response.ok()) {
                    logger.warn("Rules for server $guildId: HTTP ${response.statusCode} $text")
                    throw IllegalStateException("Couldn't load the server's rules (HTTP ${response.statusCode})")
                }
                text
            }
        }
        val json = completeFields(JSONObject(body)).toString()
        return Model.JsonReader(StringReader(json)).use { ModelMemberVerificationForm.Parser.INSTANCE.parse(it) }
    }

    /**
     * 126.21's field reader requires every key it knows (it throws on a missing one) and reads `response` by
     * `field_type`, so that must come first. Discord now leaves out what doesn't apply (`choices` outside multiple
     * choice, `response` always), so each field is rebuilt in that order, with the reader's own defaults for null.
     */
    private fun completeFields(form: JSONObject): JSONObject {
        val fields = form.optJSONArray("form_fields") ?: return form.put("form_fields", JSONArray())
        val complete = JSONArray()
        var i = 0
        while (i < fields.length()) {
            val field = fields.optJSONObject(i)
            i++
            if (field == null) continue
            val type = field.optString("field_type")
            val rebuilt = JSONObject()
                .put("field_type", type)
                .put("label", field.optString("label"))
                .put("required", field.optBoolean("required"))
                .put("values", field.optJSONArray("values") ?: JSONArray())
                .put("choices", field.optJSONArray("choices") ?: JSONArray())
            val response = field.opt("response")
            rebuilt.put(
                "response",
                when {
                    response != null && response != JSONObject.NULL -> response
                    type == "MULTIPLE_CHOICE" -> -1
                    else -> ""
                },
            )
            complete.put(rebuilt)
        }
        return form.put("form_fields", complete)
    }

    private companion object {
        /** How long Complete waits for the invite, a captcha included. */
        const val INVITE_WAIT_MINUTES = 3L
    }
}
