package com.github.yutaplug.fixes.profilestyles

import com.aliucord.patcher.Hook
import com.discord.models.user.CoreUser
import com.discord.models.user.MeUser
import com.github.yutaplug.fixes.FixPatcher
import java.lang.reflect.Field
import com.discord.api.user.User as ApiUser

/**
 * Gives Discord's own users their display name style. Aliucord adds a `displayNameStyles` field to the API user (read
 * from the gateway and API by Gson) and to the user models Discord keeps (`CoreUser`, `MeUser`), but only its
 * Decorations core plugin copies the style from one into the other. With Decorations off, the users in chat, the
 * member list and DMs had none, and a name was only styled after its profile was opened.
 *
 * So when a model is made from an API user, or merged with an update, and it has no style, the API user's is copied
 * in: the same reference, nothing parsed. With Decorations on it has already done this, and nothing changes.
 */
internal object StyleCopies {
    private var apiField: Field? = null
    private var coreField: Field? = null
    private var meField: Field? = null

    fun start(patcher: FixPatcher, logger: com.aliucord.Logger) {
        try {
            apiField = ApiUser::class.java.getField("displayNameStyles")
            coreField = CoreUser::class.java.getField("displayNameStyles")
            meField = MeUser::class.java.getField("displayNameStyles")
        } catch (_: Throwable) {
            // An Aliucord without the fields: the styles can only come from opened profiles.
            logger.info("Aliucord's users have no display name styles; styles come only from opened profiles")
            return
        }
        patcher.patch(CoreUser::class.java.getConstructor(ApiUser::class.java), Hook { call -> copy(call.thisObject, call.args[0], coreField) })
        patcher.patch(MeUser::class.java.getConstructor(ApiUser::class.java), Hook { call -> copy(call.thisObject, call.args[0], meField) })
        patcher.patch(
            CoreUser.Companion::class.java.getDeclaredMethod("merge", CoreUser::class.java, ApiUser::class.java),
            Hook { call -> copy(call.result, call.args[1], coreField) },
        )
        patcher.patch(
            MeUser.Companion::class.java.getDeclaredMethod("merge", MeUser::class.java, ApiUser::class.java),
            Hook { call -> copy(call.result, call.args[1], meField) },
        )
    }

    /** Puts [api]'s style into [model] when the model has none (an update without a style keeps the old one). */
    private fun copy(model: Any?, api: Any?, field: Field?) {
        if (model == null || api == null || field == null) return
        try {
            if (field.get(model) != null) return
            val style = apiField?.get(api) ?: return
            field.set(model, style)
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        apiField = null
        coreField = null
        meField = null
    }
}
