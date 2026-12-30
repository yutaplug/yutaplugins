package com.github.yutaplug.fixes.newserversettings.roles

import android.content.Context
import com.github.yutaplug.fixes.ThemeUi

/** Texts newer Discord uses on its role pages that 126.21 already has, in the app's language. */
internal object StoredWords {
    fun of(context: Context, name: String, fallback: String): String {
        val id = ThemeUi.resourceId(name, "string")
        return if (id == 0) fallback else context.getString(id)
    }
}
