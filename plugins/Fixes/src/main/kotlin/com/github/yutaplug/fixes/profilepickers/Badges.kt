package com.github.yutaplug.fixes.profilepickers

import org.json.JSONArray
import org.json.JSONObject

/** A badge you have. [picture] is a PNG or null: Android can't read the SVGs the web app shows. */
internal class ProfileBadge(val id: Int, val name: String, val picture: String?, val hidden: Boolean) {
    /** Discord's staff badge is always the first one. */
    val fixed get() = id == STAFF

    val alwaysShown get() = id == STAFF || id == NITRO

    fun with(hidden: Boolean) = ProfileBadge(id, name, picture, hidden)

    companion object {
        const val NITRO = 1
        const val STAFF = 22
    }
}

/**
 * The badges you have (`GET /users/@me/badges`), saved with `PATCH /users/@me/badges/settings`. docs.discord.food has
 * neither: both are from the web app's code. As there, the ones you hid come last, and only Nitro can change the order.
 */
internal class BadgeList private constructor(val all: List<ProfileBadge>) {
    val shown get() = all.filter { !it.hidden }

    /** The ones that can change places, in their order. */
    private val order get() = shown.filter { !it.fixed }.map { it.id }
    private val hidden get() = all.filter { it.hidden }.map { it.id }

    fun hide(badge: ProfileBadge, hide: Boolean): BadgeList = sorted(all.filter { it.id != badge.id } + badge.with(hide))

    /** Whether [badge] can go [steps] places on (back when negative). */
    fun canMove(badge: ProfileBadge, steps: Int): Boolean {
        val at = order.indexOf(badge.id)
        return at >= 0 && at + steps >= 0 && at + steps < order.size
    }

    fun move(badge: ProfileBadge, steps: Int): BadgeList {
        if (!canMove(badge, steps)) return this
        val ids = ArrayList(order)
        val to = ids.indexOf(badge.id) + steps
        ids.remove(badge.id)
        ids.add(to, badge.id)
        return sorted(all.sortedBy { ids.indexOf(it.id) })
    }

    fun sameHidden(other: BadgeList) = hidden.toSet() == other.hidden.toSet()

    private fun sameOrder(other: BadgeList) = order == other.order

    fun same(other: BadgeList) = sameHidden(other) && sameOrder(other)

    /** What to send to make [before] this. Without Nitro there's no order to send. */
    fun changesFrom(before: BadgeList, canReorder: Boolean): JSONObject {
        val body = JSONObject()
        if (!sameHidden(before)) body.put("hidden_badges", JSONArray(hidden))
        if (canReorder && !sameOrder(before)) body.put("display_order", JSONArray(order))
        return body
    }

    companion object {
        private fun sorted(badges: List<ProfileBadge>) =
            BadgeList(badges.sortedBy { if (it.fixed) 0 else if (it.hidden) 2 else 1 })

        fun of(answer: JSONObject): BadgeList {
            val list = answer.getJSONArray("badges")
            val found = ArrayList<ProfileBadge>()
            var i = 0
            while (i < list.length()) {
                val badge = list.optJSONObject(i++) ?: continue
                if (!badge.optBoolean("owned")) continue
                val id = badge.optInt("badge_id")
                val name = if (id == ProfileBadge.NITRO) "Nitro" else badge.text("name") ?: ""
                found.add(ProfileBadge(id, name, picture(badge), badge.optBoolean("hidden")))
            }
            return sorted(found)
        }

        /** The one of the level you're at, for badges with levels. */
        private fun picture(badge: JSONObject): String? {
            val level = badge.text("current_tier")
            val levels = badge.optJSONArray("tiers")
            var tier: JSONObject? = null
            var i = 0
            while (level != null && levels != null && i < levels.length()) {
                val each = levels.optJSONObject(i++) ?: continue
                if (each.text("key") == level) tier = each
            }
            for (key in PICTURES) {
                for (from in listOf(tier, badge)) {
                    val link = from?.text(key) ?: continue
                    if (!link.substringBefore('?').endsWith(".svg")) return link
                }
            }
            return null
        }

        private val PICTURES = listOf("simple_icon_raster_url", "complex_icon_static_url", "simple_icon_url")
    }
}
