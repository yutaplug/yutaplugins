package com.github.yutaplug.fixes.channelmenu

import androidx.fragment.app.FragmentActivity
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.utils.RxUtils.await
import com.discord.api.channel.Channel
import com.discord.restapi.RestAPIParams
import com.discord.stores.StoreChannels
import com.discord.stores.StoreStream
import com.discord.utilities.rest.RestAPI
import org.json.JSONObject
import rx.Observable

/** What the added rows of a post's or thread's menu do. Discord's lists follow from the gateway's events. */
internal class PostActions(private val logger: Logger) {
    fun join(thread: Channel, post: Boolean) = run(if (post) "follow the post" else "join the thread") {
        send(RestAPI.getApi().joinThread(thread.k(), LOCATION, RestAPIParams.EmptyBody()))
        if (post) "Following the post" else "Joined the thread"
    }

    fun close(thread: Channel, noun: String) = run("close the ${noun.lowercase()}") {
        send(RestAPI.getApi().editThread(thread.k(), RestAPIParams.ThreadSettings(true, null, null)))
        "$noun closed"
    }

    /** A forum has one pinned post at a time: Discord asks before another one takes its place. */
    fun pin(post: Channel, activity: FragmentActivity?) {
        // The store's own copy, which it replaces instead of changing: safe to read from any thread.
        val threads = StoreChannels.`access$getThreadsByIdSnapshot$p`(StoreStream.getChannels()) as Map<*, *>
        val other = threads.values
            .firstOrNull { it is Channel && it.u() == post.u() && it.k() != post.k() && isPinned(it) } as Channel?
        if (other == null) {
            pin(post, null as Channel?)
            return
        }
        val dialog = ConfirmDialog()
            .setTitle(activity?.getString(Utils.getResId("forum_pin_confirm_title", "string")) ?: return)
            .setDescription(activity.getString(Utils.getResId("forum_pin_confirm_body", "string")))
        dialog.setOnOkListener {
            dialog.dismiss()
            pin(post, other)
        }
        dialog.show(activity.supportFragmentManager, "FixesPinPost")
    }

    private fun pin(post: Channel, instead: Channel?) = run("pin the post") {
        if (instead != null) setPinned(instead, false)
        setPinned(post, true)
        "Post pinned"
    }

    fun unpin(post: Channel) = run("unpin the post") {
        setPinned(post, false)
        "Post unpinned"
    }

    /** 126.21's own request for changing a thread has no flags. */
    private fun setPinned(post: Channel, pinned: Boolean) {
        val old = post.g() ?: 0L
        val change = JSONObject().put("flags", if (pinned) old or Channel.FLAG_PINNED else old and Channel.FLAG_PINNED.inv())
        // Discord only changes an archived one when the same request opens it.
        val archived = post.B()?.b() == true
        if (archived) change.put("archived", false)
        patch(post.k(), change)
        if (archived && !pinned) patch(post.k(), JSONObject().put("archived", true))
    }

    /**
     * Deletes a thread or a post, after asking. The author of a post can only delete all of it while it has no replies,
     * and otherwise their message in it. How many it has is asked for first: the count the app has can be old.
     */
    fun delete(thread: Channel, noun: String, moderator: Boolean, activity: FragmentActivity?) {
        if (activity == null) return
        if (moderator) {
            confirmDelete(thread, noun, true, noun == "Post", activity)
            return
        }
        Utils.threadPool.execute {
            val (now, error) = RestAPI.getApi().getChannel(thread.k()).await()
            Utils.mainThread.post {
                if (now == null) {
                    logger.warn("Couldn't check post ${thread.k()} before deleting it: $error")
                    Utils.showToast("Couldn't delete the post")
                } else {
                    confirmDelete(thread, noun, now.o() == 0, false, activity)
                }
            }
        }
    }

    private fun confirmDelete(thread: Channel, noun: String, whole: Boolean, withReplies: Boolean, activity: FragmentActivity) {
        if (activity.isFinishing || activity.supportFragmentManager.isStateSaved) return
        val dialog = ConfirmDialog()
            .setIsDangerous(true)
            .setTitle(if (whole) "Delete $noun" else "Delete Message")
            .setDescription(
                when {
                    !whole ->
                        "Are you sure you want to delete your message? Since other members have replied to your post, only " +
                            "your original message will be deleted. This cannot be undone."
                    withReplies ->
                        "Are you sure you want to delete ${thread.p()}? All message replies will also be deleted. This cannot " +
                            "be undone."
                    else -> "Are you sure you want to delete ${thread.p()}? This cannot be undone."
                },
            )
        dialog.setOnOkListener {
            dialog.dismiss()
            run(if (whole) "delete the ${noun.lowercase()}" else "delete the message") {
                // A post's first message has the post's own id.
                if (whole) send(RestAPI.getApi().deleteChannel(thread.k())) else send(RestAPI.getApi().deleteMessage(thread.k(), thread.k()))
                if (whole) "$noun deleted" else "Message deleted"
            }
        }
        dialog.show(activity.supportFragmentManager, "FixesDeletePost")
    }

    /** Runs [work] in the background, and shows the text it returns or that it couldn't do [what]. */
    private fun run(what: String, work: () -> String) = Utils.threadPool.execute {
        val text = try {
            work()
        } catch (e: Throwable) {
            logger.error("Couldn't $what", e)
            "Couldn't $what"
        }
        Utils.showToast(text)
    }

    private fun send(request: Observable<*>) {
        request.await().second?.let { throw it }
    }

    private fun patch(id: Long, change: JSONObject) {
        Http.Request.newDiscordRNRequest("/channels/$id", "PATCH").use { request ->
            request.setRequestTimeout(TIMEOUT_MS).setHeader("Content-Type", "application/json")
            request.executeWithBody(change.toString()).use { it.assertOk() }
        }
    }

    companion object {
        /** Where a thread was joined from, as Discord's own menu says when leaving one. */
        private const val LOCATION = "Context Menu"
        private const val TIMEOUT_MS = 15_000

        fun isPinned(post: Channel): Boolean = (post.g() ?: 0L) and Channel.FLAG_PINNED != 0L
    }
}
