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
import com.github.yutaplug.fixes.GsonFields
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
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
 * Both are done where 126.21 writes those request bodies, Gson's reflective adapter.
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

        addBody.start(patcher)
        acceptBody.start(patcher)
    }

    override fun stop(context: Context) {
        addBody.stop()
        acceptBody.stop()
        patcher.unpatchAll()
    }

    // region request bodies
    // Changed through the fields of Gson's adapters for the two bodies (see GsonFields), not by hooking Gson's write.

    /** Add Friend's body: its `discriminator` is written as null for [NO_TAG]. */
    private val addBody by lazy {
        GsonFields(logger, { names -> names.size <= 4 && names.contains("discriminator") && names.contains("username") }) { fields ->
            val tag = fields["discriminator"] ?: return@GsonFields
            fields["discriminator"] = NoTagField(tag)
        }
    }

    /** Accepting a request (or adding by profile): `confirm_stranger_request: true` when it makes you friends. */
    private val acceptBody by lazy {
        GsonFields(logger, { names -> names.size <= 4 && names.contains("type") && names.any { it == "friend_token" || it == "friendToken" } }) { fields ->
            fields["confirm_stranger_request"] = ConfirmStrangerField()
        }
    }

    private class NoTagField(private val tag: ReflectiveTypeAdapterFactory.a) : ReflectiveTypeAdapterFactory.a("discriminator", true, true) {
        override fun a(reader: JsonReader, value: Any) = tag.a(reader, value)

        override fun b(writer: JsonWriter, value: Any) {
            // s() is JsonWriter.nullValue() in Discord's renamed Gson.
            if (value is RestAPIParams.UserRelationship.Add && DISCRIMINATOR.getInt(value) == NO_TAG) writer.s() else tag.b(writer, value)
        }

        override fun c(value: Any) = tag.c(value)
    }

    private class ConfirmStrangerField : ReflectiveTypeAdapterFactory.a("confirm_stranger_request", true, false) {
        override fun a(reader: JsonReader, value: Any) {}

        override fun b(writer: JsonWriter, value: Any) {
            // I() is JsonWriter.value(boolean) in Discord's renamed Gson.
            writer.I(true)
        }

        override fun c(value: Any) = value is RestAPIParams.UserRelationship && RELATIONSHIP_TYPE.get(value) == FRIEND
    }

    // endregion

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

        val DISCRIMINATOR = RestAPIParams.UserRelationship.Add::class.java.getDeclaredField("discriminator").apply { isAccessible = true }
        val RELATIONSHIP_TYPE = RestAPIParams.UserRelationship::class.java.getDeclaredField("type").apply { isAccessible = true }
    }
}
