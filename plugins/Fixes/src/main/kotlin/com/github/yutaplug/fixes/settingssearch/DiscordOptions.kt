package com.github.yutaplug.fixes.settingssearch

import android.content.Context
import org.xmlpull.v1.XmlPullParser

/** An option on one of Discord's settings pages, whose row in User Settings has the id named [row]. */
internal class DiscordOption(val row: String, val title: String, val details: String)

/**
 * The options on Discord's own settings pages, read from the pages' layouts: their texts are all in there, so no page
 * has to be opened or built. Read at the first search, and again only when Discord's language changed.
 */
internal class DiscordOptions {
    private var language = ""
    private var options: List<DiscordOption> = emptyList()

    fun all(context: Context): List<DiscordOption> {
        @Suppress("DEPRECATION")
        val now = context.resources.configuration.locale.toString()
        if (now != language) {
            val found = ArrayList<DiscordOption>()
            for ((row, layout) in PAGES) read(context, row, layout, found)
            options = found
            language = now
        }
        return options
    }

    fun forget() {
        language = ""
        options = emptyList()
    }

    private fun read(context: Context, row: String, layout: String, into: ArrayList<DiscordOption>) {
        val resources = context.resources
        val layoutId = idOf(context, layout, "layout")
        if (layoutId == 0) return
        val checkedTitle = idOf(context, "cs_text", "attr")
        val checkedDetails = idOf(context, "cs_subtext", "attr")
        val titles = HashSet<String>()
        val parser = resources.getLayout(layoutId)
        try {
            var event = parser.next()
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    var title = 0
                    var details = 0
                    var i = 0
                    while (i < parser.attributeCount) {
                        val attribute = parser.getAttributeNameResource(i)
                        // Text that isn't one of Discord's strings (0) is a sample or a leftover of its developers.
                        if (attribute == android.R.attr.text || attribute == checkedTitle) {
                            title = parser.getAttributeResourceValue(i, 0)
                        } else if (attribute == checkedDetails) {
                            details = parser.getAttributeResourceValue(i, 0)
                        }
                        i++
                    }
                    if (title != 0 && !isSkipped(context, parser.getIdAttributeResourceValue(0))) {
                        val text = resources.getString(title)
                        // Longer ones are explanations, not names of options.
                        if (text.length <= LONGEST_TITLE && titles.add(text)) {
                            into.add(DiscordOption(row, text, if (details == 0) "" else resources.getString(details)))
                        }
                    }
                }
                event = parser.next()
            }
        } finally {
            parser.close()
        }
    }

    private fun isSkipped(context: Context, id: Int): Boolean {
        if (id == 0) return false
        val name = context.resources.getResourceEntryName(id)
        return name in SKIPPED || name.contains("contact_sync")
    }

    companion object {
        private const val LONGEST_TITLE = 70

        /** Rows of User Settings by id, with the layout of the page each opens. */
        private val PAGES = listOf(
            "account" to "widget_settings_account",
            "privacy" to "widget_settings_privacy",
            "voice" to "widget_settings_voice",
            "notifications" to "widget_settings_notifications",
            "text_images_settings" to "widget_settings_media",
            "appearance" to "widget_settings_appearance",
            "accessibility" to "widget_settings_accessibility",
            "behavior" to "widget_settings_behavior",
            "language" to "widget_settings_language",
            "activity_status" to "widget_settings_activity_status",
        )

        /** Texts that are only there sometimes, or say nothing on their own. */
        private val SKIPPED = setOf(
            "settings_account_verification_title",
            "settings_account_verification_button",
            "settings_account_mfa_enabled_header",
            "settings_voice_krisp_info",
            "settings_appearance_font_scaling_reset",
        )

        /** Not [com.aliucord.Utils.getResId], which mixes up the ids and strings with the same names, like "account". */
        fun idOf(context: Context, name: String, type: String): Int = context.resources.getIdentifier(name, type, "com.discord")
    }
}
