package com.github.yutaplug.fixes.messagemenu

import android.content.Context
import com.github.yutaplug.fixes.SortedRowsPage

/** The message menu's rows under three headers, one per [Place]. */
internal class MessageMenuPage(private val layout: MenuLayout) :
    SortedRowsPage(
        "Message menu",
        "Drag an option to move it, or tap it to pick where it goes. Message and Mention start hidden. An option you " +
            "don't see here is added by a plugin: open the menu once on a message that has it.",
        Place.values().map { Section(it.title, it.action) },
    ) {
    override val resetTitle get() = "Reset the message menu?"
    override val resetText get() = "The options go back to their usual places, and Message and Mention are hidden again."

    override fun allRows() = layout.allRows()

    override fun sectionOf(key: String) = layout.placeOf(key).ordinal

    override fun labelOf(key: String, context: Context) = layout.labelOf(key, context)

    override fun iconOf(key: String, context: Context) = layout.iconOf(key, context)

    override fun save(rows: List<Pair<String, Int>>) {
        val places = Place.values()
        layout.save(rows.map { Pair(it.first, places[it.second]) })
    }

    override fun reset() = layout.reset()
}
