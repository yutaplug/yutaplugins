package com.github.yutaplug.fixes.mediapermission

import android.content.Context
import com.github.yutaplug.fixes.Fix

/**
 * Picking a file or picture (attachments, avatar, banner, server icon) asks for Discord's "media" permission
 * group, which also includes the camera, so with the camera permission denied it always failed with "Media access
 * denied - Discord requires access to storage to post attachments", even with storage allowed. The group is reduced
 * to storage. The camera in the attachment picker still asks for the camera permission itself when it opens.
 */
internal class MediaPermissionFix :
    Fix(
        "MediaPermissionFix",
        "Media access",
        "Fixes \"Media access denied\" when picking a file or picture (like a new profile picture) while the camera " +
            "permission is off. Only storage is needed now; the camera asks for its own permission when you open it.",
    ) {
    private var original: Array<String>? = null

    override fun start(context: Context) {
        val groups = b.a.d.h.j
        val media = groups[MEDIA] ?: return
        original = media
        groups[MEDIA] = media.filter { it != CAMERA }.toTypedArray()
    }

    override fun stop(context: Context) {
        original?.let { b.a.d.h.j[MEDIA] = it }
        original = null
    }

    private companion object {
        /** Discord's request code for the media permission group (AppPermissions). */
        const val MEDIA = 222
        const val CAMERA = "android.permission.CAMERA"
    }
}
