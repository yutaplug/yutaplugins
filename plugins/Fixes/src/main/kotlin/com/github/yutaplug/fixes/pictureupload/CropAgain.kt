package com.github.yutaplug.fixes.pictureupload

import android.net.Uri
import b.a.y.c0
import com.aliucord.Logger
import com.aliucord.patcher.PreHook
import com.discord.app.AppFragment
import com.discord.utilities.images.MGImages
import com.discord.widgets.guilds.profile.WidgetChangeGuildIdentity
import com.discord.widgets.guilds.profile.WidgetChangeGuildIdentityViewModel
import com.discord.widgets.settings.profile.SettingsUserProfileViewModel
import com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile
import com.github.yutaplug.fixes.FixPatcher
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference
import java.lang.reflect.Method

/**
 * "Crop Again" in the menu of the profile picture that's being changed, which opens the crop screen with the picture
 * that was picked last. It's there as long as the page is open and still has that picture: not after picking another
 * one, or removing it.
 *
 * The page's view model tells which page a picture is from, since it's the only thing that stays when the phone is
 * turned. Android lets the app read a picked file for just as long. Everything runs on the main thread.
 */
internal class CropAgain(private val patcher: FixPatcher, private val logger: Logger) {
    private class Picture(val file: Uri, model: Any) {
        val model = WeakReference(model)
    }

    /** One of the pages where a profile picture is changed: its menu's opener and the listener for its options. */
    private class Page(val type: Class<out AppFragment>, val model: Class<*>, val opener: String, val opens: (Method) -> Boolean) {
        val getModel: Method = type.getDeclaredMethod("access\$getViewModel\$p", type)
        val getAvatarResult: Method = type.getDeclaredMethod("access\$getAvatarSelectedResult\$p", type)
        val setResult: Method = type.declaredMethods.first { it.name == "access\$setImageSelectedResult\$p" }
    }

    private val pages = listOf(
        Page(
            WidgetEditUserOrGuildMemberProfile::class.java,
            SettingsUserProfileViewModel::class.java,
            "${WidgetEditUserOrGuildMemberProfile::class.java.name}\$configureAvatarSelect\$2",
        ) { it.name == "invoke" && it.returnType != Void.TYPE },
        Page(
            WidgetChangeGuildIdentity::class.java,
            WidgetChangeGuildIdentityViewModel::class.java,
            "${WidgetChangeGuildIdentity::class.java.name}\$configureAvatar\$2",
        ) { it.name == "onClick" },
    )

    /** What the crop screen was opened with, and what the page's picture was cropped from. */
    private var opened: Picture? = null
    private var cropped: Picture? = null

    /** The cropped picture is being given to its page. */
    private var isGiving = false

    /** The option in the menu that was opened last. */
    private var option: c0? = null

    fun start() {
        for (page in pages) patch(page)
    }

    /** The crop screen opens with [file], for a profile picture when [isAvatar]. */
    fun onOpened(from: Any?, file: Uri, isAvatar: Boolean) {
        opened = null
        if (!isAvatar) return
        val page = pages.firstOrNull { it.type.isInstance(from) } ?: return
        opened = Picture(file, page.getModel.invoke(null, from) ?: return)
    }

    private fun patch(page: Page) {
        patcher.patch(
            page.type.getDeclaredMethod("onImageCropped", Uri::class.java, String::class.java),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    isGiving = true
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    isGiving = false
                    val picture = opened ?: return
                    opened = null
                    if (picture.model.get() === page.getModel.invoke(null, param.thisObject)) cropped = picture
                }
            },
        )
        // Another picture, or none.
        patcher.patch(
            page.model.getDeclaredMethod("updateAvatar", String::class.java),
            PreHook { call -> if (!isGiving && cropped?.model?.get() === call.thisObject) cropped = null },
        )

        val opener = Class.forName(page.opener)
        val fragment = opener.getDeclaredField("this\$0").apply { isAccessible = true }
        val options = opener.getDeclaredField("\$avatarSheetOptions").apply { isAccessible = true }
        patcher.patch(
            opener.declaredMethods.first(page.opens),
            PreHook { call ->
                @Suppress("UNCHECKED_CAST")
                val list = options.get(call.thisObject) as MutableList<c0>
                // The list is used again when the menu is opened again. It's always the last one there.
                if (option != null && list.isNotEmpty() && list[list.size - 1] === option) list.removeAt(list.size - 1)
                option = null
                val picture = cropped ?: return@PreHook
                if (picture.model.get() !== page.getModel.invoke(null, fragment.get(call.thisObject))) return@PreHook
                option = c0("Crop Again", null, null, null, null, null, null, ONLY_TITLE).also { list.add(it) }
            },
        )

        val listener = Class.forName("${page.opener}\$1")
        val owner = listener.getDeclaredField("this\$0").apply { isAccessible = true }
        patcher.patch(
            // The one Discord's menu calls, which passes it on.
            listener.getDeclaredMethod("invoke", Any::class.java),
            PreHook { call ->
                val menu = owner.get(call.thisObject)
                val picked = (options.get(menu) as List<*>).getOrNull(call.args[0] as Int)
                if (picked == null || picked !== option) return@PreHook
                // Discord would take it for removing the picture.
                call.result = null
                try {
                    open(page, fragment.get(menu) as AppFragment)
                } catch (e: Throwable) {
                    logger.error("Couldn't crop the picture again", e)
                }
            },
        )
    }

    private fun open(page: Page, fragment: AppFragment) {
        val picture = cropped ?: return
        // What's cropped is the profile picture, also when a banner was picked in between.
        page.setResult.invoke(null, fragment, page.getAvatarResult.invoke(null, fragment))
        MGImages.requestImageCrop(fragment.requireContext(), fragment, picture.file, 1f, 1f, AVATAR_SIZE)
    }

    private companion object {
        /** Which of an option's values are left out: all but its title. */
        const val ONLY_TITLE = 126

        /** Discord's own limit for profile pictures. */
        const val AVATAR_SIZE = 1024
    }
}
