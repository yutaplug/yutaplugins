package com.github.yutaplug.fixes

import com.aliucord.Logger
import com.aliucord.api.PatcherAPI
import com.aliucord.patcher.PreHook
import com.discord.widgets.guilds.list.GuildListItem
import com.discord.widgets.guilds.list.WidgetGuildListAdapter
import com.discord.widgets.guilds.list.WidgetGuildsList
import com.discord.widgets.guilds.list.WidgetGuildsListViewModel
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Dragging in the server list, with rows Discord's list doesn't have. Discord's adapter reports a drag as positions in
 * its own item list, and `WidgetGuildsList.onOperation` hands them to the view model, which looks them up in *its*
 * list. Fixes adds rows to the adapter only (the Favorites star, the Discover button), and other plugins can too, so
 * the two lists differ and a position can point at the wrong row: Discord then throws "invalid target" from
 * `moveBelow`/`moveAbove` and the app crashes.
 *
 * Each operation's rows are found in the view model's list by item id instead. An operation involving a row the view
 * model doesn't have is dropped (those rows can't be dragged or dropped on). Always on, whichever fixes add rows, and
 * patched once, so positions are never translated twice.
 */
internal object GuildListDrag {
    private val logger = Logger("Fixes/ServerListDrag")

    private val viewModelOf: Method by lazy {
        WidgetGuildsList::class.java.getDeclaredMethod("getViewModel").apply { isAccessible = true }
    }


    private val itemsField: Field by lazy {
        WidgetGuildListAdapter::class.java.getDeclaredField("items").apply { isAccessible = true }
    }

    fun patch(patcher: PatcherAPI) {
        patcher.patch(
            WidgetGuildsList::class.java.getDeclaredMethod("onOperation", WidgetGuildListAdapter.Operation::class.java),
            PreHook { call ->
                try {
                    val screen = call.thisObject as WidgetGuildsList
                    when (val mapped = translate(screen, call.args[0] as WidgetGuildListAdapter.Operation)) {
                        null -> call.result = null
                        else -> call.args[0] = mapped
                    }
                } catch (error: Throwable) {
                    // Unsure where it would land: better to not move than to crash.
                    logger.error("Couldn't place a server list drag", error)
                    call.result = null
                }
            },
        )
    }

    /** [operation] with the view model's positions, or null when one of its rows isn't in the view model's list. */
    @Suppress("UNCHECKED_CAST")
    private fun translate(screen: WidgetGuildsList, operation: WidgetGuildListAdapter.Operation): WidgetGuildListAdapter.Operation? {
        val adapter = WidgetGuildsList.`access$getAdapter$p`(screen) ?: return operation
        val shown = itemsField.get(adapter) as? List<GuildListItem> ?: return operation
        val state = (viewModelOf.invoke(screen) as WidgetGuildsListViewModel).viewState
        val real = (state as? WidgetGuildsListViewModel.ViewState.Loaded)?.items ?: return operation

        fun place(position: Int): Int {
            if (position < 0 || position >= shown.size) return -1
            val id = shown[position].itemId
            // Usually the same place: only made-up rows before it shift it.
            if (position < real.size && real[position].itemId == id) return position
            var i = 0
            while (i < real.size) {
                if (real[i].itemId == id) return i
                i++
            }
            return -1
        }

        return when (operation) {
            is WidgetGuildListAdapter.Operation.MoveAbove -> {
                val from = place(operation.fromPosition)
                val target = place(operation.targetPosition)
                if (from < 0 || target < 0) null else WidgetGuildListAdapter.Operation.MoveAbove(from, target)
            }
            is WidgetGuildListAdapter.Operation.MoveBelow -> {
                val from = place(operation.fromPosition)
                val target = place(operation.targetPosition)
                if (from < 0 || target < 0) null else WidgetGuildListAdapter.Operation.MoveBelow(from, target)
            }
            is WidgetGuildListAdapter.Operation.TargetOperation -> {
                val from = place(operation.fromPosition)
                val target = place(operation.targetPosition)
                if (from < 0 || target < 0) null else WidgetGuildListAdapter.Operation.TargetOperation(from, target)
            }
            else -> operation
        }
    }
}
