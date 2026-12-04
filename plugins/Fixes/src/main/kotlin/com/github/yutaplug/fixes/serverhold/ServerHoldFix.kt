package com.github.yutaplug.fixes.serverhold

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.discord.utilities.view.extensions.RecyclerViewExtensionsKt
import com.discord.widgets.guilds.contextmenu.WidgetFolderContextMenu
import com.discord.widgets.guilds.contextmenu.WidgetGuildContextMenu
import com.discord.widgets.guilds.list.GuildsDragAndDropCallback
import com.discord.widgets.guilds.list.WidgetGuildListAdapter
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.channellist.ChannelListParts
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference
import kotlin.math.abs

/**
 * Holding a server or folder opens its menu, and moving the finger then should drag it, like newer Discord.
 * Aliucord's CoreFixes (2.10.0+) does this by keeping the touch alive when the menu opens and starting the drag on
 * the first movement, but:
 * - it closes the menu on any movement, and screens that report tiny movements while a finger rests closed it by
 *   themselves;
 * - nothing kept the screen's sliding panels from taking the touch before the drag started, so a sideways move slid
 *   the server list instead of dragging the server, with the menu still open;
 * - it needs the server row's context to be the activity itself.
 *
 * This does the whole hold-then-drag itself, ahead of Aliucord's hooks (and on older Aliucord too): the touch is kept
 * and the panels are told to leave it alone while a server is held, movements under Android's touch slop are ignored,
 * and the first real movement closes the menu and picks the server up under the finger.
 */
internal class ServerHoldFix :
    Fix(
        "ServerHoldFix",
        "Server long press",
        "Fixes holding a server or folder: its menu no longer closes by itself, and moving your finger after the " +
            "menu opens drags it (it could slide the server list instead).",
    ) {
    /** The view whose long-press is running right now. */
    private var longPressed: View? = null

    /** The server or folder held in this touch, while its menu is open and the drag hasn't started. */
    private var held: WeakReference<RecyclerView.ViewHolder>? = null

    override fun start(context: Context) {
        watchLongPress()
        keepHeldTouch()
        forgetOnNewTouch()
        blockDragOnHold()
        startDragOnMove()
    }

    override fun stop(context: Context) {
        longPressed = null
        held = null
    }

    private val ItemTouchHelper.isServerList get() = mCallback is GuildsDragAndDropCallback

    /** Discord's long-press listener for list rows: it opens the menu, then cancels the list's touch. */
    private fun watchLongPress() {
        val listener = Class.forName("com.discord.utilities.view.extensions.ViewExtensions\$setOnLongClickListenerConsumeClick\$1")
        patcher.patch(
            listener.getDeclaredMethod("onLongClick", View::class.java),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    longPressed = param.args[0] as? View
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    longPressed = null
                }
            },
        )
    }

    /** Instead of cancelling the touch, a draggable server keeps it, so moving the finger can still drag it. */
    private fun keepHeldTouch() {
        patcher.patch(
            RecyclerViewExtensionsKt::class.java.getDeclaredMethod("ignoreCurrentTouch", RecyclerView::class.java),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val list = param.args[0] as? RecyclerView ?: return
                    val row = longPressed ?: return
                    if (list.adapter !is WidgetGuildListAdapter) return
                    val holder = list.findContainingViewHolder(row) ?: return
                    val draggable = holder as? GuildsDragAndDropCallback.DraggableViewHolder ?: return
                    if (!draggable.canDrag() || holder.itemView.parent !== list) return
                    held = WeakReference(holder)
                    // The sliding panels would otherwise take a sideways move before the drag starts.
                    list.parent?.requestDisallowInterceptTouchEvent(true)
                    param.result = null
                }
            },
        )
    }

    /** A new touch, or the end of one, forgets the held server. */
    private fun forgetOnNewTouch() {
        patcher.patch(
            ItemTouchHelper::class.java.getDeclaredMethod("findAnimation", MotionEvent::class.java),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if ((param.thisObject as ItemTouchHelper).isServerList) held = null
                }
            },
        )
        patcher.patch(
            ItemTouchHelper::class.java.getDeclaredMethod("select", RecyclerView.ViewHolder::class.java, Int::class.javaPrimitiveType),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args[0] == null && (param.thisObject as ItemTouchHelper).isServerList) held = null
                }
            },
        )
    }

    /**
     * Holding alone only opens the menu: the drag helper's own long-press drag, which would start a drag under the
     * menu, is turned off for the server list.
     */
    private fun blockDragOnHold() {
        try {
            val gestures = Class.forName("androidx.recyclerview.widget.ItemTouchHelper\$ItemTouchHelperGestureListener")
            val outer = gestures.getDeclaredField("this\$0").apply { isAccessible = true }
            patcher.patch(
                gestures.getDeclaredMethod("onLongPress", MotionEvent::class.java),
                object : XC_MethodHook(PRIORITY_HIGHEST) {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val helper = outer.get(param.thisObject) as? ItemTouchHelper ?: return
                        if (helper.isServerList) param.result = null
                    }
                },
            )
        } catch (e: Throwable) {
            logger.warn("Couldn't turn off dragging on hold: $e")
        }
    }

    private fun startDragOnMove() {
        patcher.patch(
            ItemTouchHelper::class.java.getDeclaredMethod(
                "checkSelectForSwipe",
                Int::class.javaPrimitiveType,
                MotionEvent::class.java,
                Int::class.javaPrimitiveType,
            ),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val helper = param.thisObject as ItemTouchHelper
                    if (!helper.isServerList) return
                    // Already dragging: Discord's method returns at once too, and Aliucord's hook would start again.
                    if (helper.mSelected != null) {
                        param.result = null
                        return
                    }
                    if (param.args[0] as Int != MotionEvent.ACTION_MOVE) return
                    val event = param.args[1] as MotionEvent
                    val index = param.args[2] as Int
                    if (index < 0 || index >= event.pointerCount) return
                    val list = helper.mRecyclerView ?: return
                    val x = event.getX(index)
                    val y = event.getY(index)
                    val slop = ViewConfiguration.get(list.context).scaledTouchSlop
                    // A finger resting on the screen: not a drag yet.
                    if (abs(x - helper.mInitialTouchX) < slop && abs(y - helper.mInitialTouchY) < slop) {
                        param.result = null
                        return
                    }
                    val holder = held?.get() ?: return
                    held = null
                    param.result = null
                    val draggable = holder as? GuildsDragAndDropCallback.DraggableViewHolder ?: return
                    if (holder.itemView.parent !== list || !draggable.canDrag()) return
                    closeMenus(list.context)
                    // Picked up where the finger is now, so the server doesn't jump by the distance already moved.
                    helper.mInitialTouchX = x
                    helper.mInitialTouchY = y
                    helper.mDx = 0f
                    helper.mDy = 0f
                    helper.select(holder, ItemTouchHelper.ACTION_STATE_DRAG)
                }
            },
        )
    }

    /** Closes the server and folder menus at once, without their closing animation. */
    private fun closeMenus(context: Context) {
        val screen: FragmentActivity = ChannelListParts.activityOf(context) ?: return
        for (menu in arrayOf(WidgetGuildContextMenu::class.java, WidgetFolderContextMenu::class.java)) {
            try {
                // From Kotlin, `.Companion` names the nested class, not the static field holding the instance.
                val companion = menu.getDeclaredField("Companion").get(null) ?: continue
                companion.javaClass.getDeclaredMethod("hide", FragmentActivity::class.java, Boolean::class.javaPrimitiveType)
                    .invoke(companion, screen, false)
            } catch (e: Throwable) {
                logger.warn("Couldn't close ${menu.simpleName}: $e")
            }
        }
    }
}
