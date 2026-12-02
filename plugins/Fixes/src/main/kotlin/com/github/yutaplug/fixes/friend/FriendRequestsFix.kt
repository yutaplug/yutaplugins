package com.github.yutaplug.fixes.friend

import android.content.Context
import com.aliucord.patcher.InsteadHook
import com.aliucord.patcher.PreHook
import com.discord.restapi.RestAPIParams
import com.discord.utilities.captcha.CaptchaHelper
import com.discord.utilities.user.UserUtils
import com.discord.utilities.view.extensions.ViewExtensions
import com.discord.widgets.friends.WidgetFriendsAddById
import com.github.yutaplug.fixes.Fix
import okhttp3.RequestBody
import org.json.JSONObject
import java.util.Locale
import java.util.regex.Pattern

/**
 * Friend requests on accounts with newer Discord's usernames:
 *  - Add Friend takes a username without a `#1234` tag (126.21 refuses it with "needs a tag"). Like newer
 *    Discord, it's sent as `{username, discriminator: null}`; 126.21's own sending, captcha and error handling
 *    still run, with [NO_TAG] standing in for the missing tag until the body is written.
 *  - Accepting a request (and adding a friend by profile) sends `confirm_stranger_request: true`, which Discord
 *    now wants for people you share nothing with; newer Discord sends it once you confirm.
 *
 * Both bodies are written by this fix where Retrofit turns them into JSON.
 */
internal class FriendRequestsFix :
    Fix(
        "FriendFix",
        "Friend requests",
        "Fixes sending friend requests by username (without a #tag) and accepting friend requests.",
    ) {
    override val alsoReplaces get() = listOf("FriendRequestFix")

    override fun start(context: Context) {
        val send = InsteadHook { call -> sendFromAddFriend(call.thisObject as WidgetFriendsAddById, call.args[0] as? CaptchaHelper.CaptchaPayload) }
        // The method and both small wrappers that call it: ART may have copied it into either.
        patcher.patch(
            WidgetFriendsAddById::class.java,
            "extractTargetAndSendFriendRequest",
            arrayOf(CaptchaHelper.CaptchaPayload::class.java),
            send,
        )
        for (wrapper in arrayOf("extractTargetAndSendFriendRequest\$default", "access\$extractTargetAndSendFriendRequest")) {
            WidgetFriendsAddById::class.java.declaredMethods.filter { it.name == wrapper }.forEach { method ->
                patcher.patch(
                    method,
                    InsteadHook { call ->
                        val screen = call.args[0] as WidgetFriendsAddById
                        val captcha = call.args.getOrNull(1) as? CaptchaHelper.CaptchaPayload
                        sendFromAddFriend(screen, captcha)
                    },
                )
            }
        }

        // 126.21's error messages add the tag; without one, add nothing.
        patcher.patch(
            UserUtils::class.java,
            "padDiscriminator",
            arrayOf(Int::class.javaPrimitiveType!!),
            PreHook { call -> if (call.args[0] == NO_TAG) call.result = "" },
        )

        // Both request bodies are written where Retrofit turns them into JSON, once per request: Gson builds
        // their adapters when the REST API is set up, before Fixes starts, so changing the adapters did nothing.
        patcher.patch(
            i0.e0.a.b::class.java.getDeclaredMethod("convert", Any::class.java),
            PreHook { call ->
                try {
                    val json = requestJson(call.args[0]) ?: return@PreHook
                    call.result = RequestBody.create(i0.e0.a.b.a, json.toString().toByteArray(Charsets.UTF_8))
                } catch (e: Throwable) {
                    logger.error("Couldn't write the friend request", e)
                }
            },
        )

        // Discord's answer to a refused request, in the log: 126.21 only shows its own text for the error's code
        // under the box, and the HTTP log has no body, so a failure couldn't be told apart.
        patcher.patch(
            Class.forName("com.discord.widgets.friends.WidgetFriendsAddById\$sendFriendRequest\$2")
                .getDeclaredMethod("call", com.discord.utilities.error.Error::class.java),
            PreHook { call ->
                try {
                    val error = call.args[0] as com.discord.utilities.error.Error
                    val response = error.response
                    logger.warn(
                        "Discord refused the friend request: code ${response?.code}, ${response?.message}, " +
                            "fields ${response?.messages}, body ${error.bodyText}",
                    )
                } catch (e: Throwable) {
                    logger.warn("Couldn't read why the friend request was refused: $e")
                }
            },
        )
    }

    override fun stop(context: Context) {
        patcher.unpatchAll()
    }

    /**
     * The JSON for a body this fix changes, or null to let Gson write it as usual:
     *  - Add Friend without a tag ([NO_TAG]): `discriminator: null`, as newer Discord sends it.
     *  - A relationship request that makes you friends: `confirm_stranger_request: true`.
     */
    private fun requestJson(body: Any?): JSONObject? {
        val json = JSONObject()
        when (body) {
            is RestAPIParams.UserRelationship.Add -> {
                if (ADD_TAG.getInt(body) != NO_TAG) return null
                json.put("username", ADD_NAME.get(body))
                json.put("discriminator", JSONObject.NULL)
                putCaptcha(json, ADD_CAPTCHA_KEY.get(body), ADD_CAPTCHA_TOKEN.get(body))
            }
            is RestAPIParams.UserRelationship -> {
                // Accepting a request and Add Friend on a profile send no type (Discord's default, a friend);
                // only other types (blocking) are left alone.
                val type = REL_TYPE.get(body) as Int?
                if (type != null && type != FRIEND) return null
                if (type != null) json.put("type", type)
                REL_FRIEND_TOKEN.get(body)?.let { json.put("friend_token", it) }
                json.put("confirm_stranger_request", true)
                putCaptcha(json, REL_CAPTCHA_KEY.get(body), REL_CAPTCHA_TOKEN.get(body))
            }
            else -> return null
        }
        return json
    }

    private fun putCaptcha(json: JSONObject, key: Any?, token: Any?) {
        if (key != null) json.put("captcha_key", key)
        if (token != null) json.put("captcha_rqtoken", token)
    }

    /** What Add Friend's Send button does, also for usernames without a tag. */
    private fun sendFromAddFriend(screen: WidgetFriendsAddById, captcha: CaptchaHelper.CaptchaPayload?): Any? {
        val binding = WidgetFriendsAddById.`access$getBinding$p`(screen)
        val text = ViewExtensions.getTextOrEmpty(binding.e).trim()
        val tagged = TAGGED.matcher(text)
        val (name, tag) = if (tagged.matches() && tagged.group(2) != "0000") {
            tagged.group(1)!! to tagged.group(2)!!.toInt()
        } else {
            // Newer usernames are lowercase; people often type a leading @.
            text.removePrefix("@").toLowerCase(Locale.ROOT) to NO_TAG
        }
        if (name.isEmpty()) return null
        SEND.invoke(screen, name, tag, captcha)
        return null
    }

    private companion object {
        /** Stands in for "no tag": never a real one (tags are 1 to 9999). */
        const val NO_TAG = -1
        const val FRIEND = 1

        val TAGGED: Pattern = Pattern.compile("^(.+)#(\\d{4})$")

        val SEND = WidgetFriendsAddById::class.java.getDeclaredMethod(
            "sendFriendRequest",
            String::class.java,
            Int::class.javaPrimitiveType,
            CaptchaHelper.CaptchaPayload::class.java,
        ).apply { isAccessible = true }

        private fun field(cls: Class<*>, name: String) = cls.getDeclaredField(name).apply { isAccessible = true }

        val ADD_NAME = field(RestAPIParams.UserRelationship.Add::class.java, "username")
        val ADD_TAG = field(RestAPIParams.UserRelationship.Add::class.java, "discriminator")
        val ADD_CAPTCHA_KEY = field(RestAPIParams.UserRelationship.Add::class.java, "captchaKey")
        val ADD_CAPTCHA_TOKEN = field(RestAPIParams.UserRelationship.Add::class.java, "captchaRqtoken")
        val REL_TYPE = field(RestAPIParams.UserRelationship::class.java, "type")
        val REL_FRIEND_TOKEN = field(RestAPIParams.UserRelationship::class.java, "friendToken")
        val REL_CAPTCHA_KEY = field(RestAPIParams.UserRelationship::class.java, "captchaKey")
        val REL_CAPTCHA_TOKEN = field(RestAPIParams.UserRelationship::class.java, "captchaRqtoken")
    }
}
