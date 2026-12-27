package com.github.yutaplug.fixes.addfriend

import org.json.JSONObject
import java.util.Locale
import java.util.regex.Pattern

/** Who a friend request goes to. [tag] is only for the few accounts that still have an old `name#1234` one. */
internal class FriendTarget private constructor(val name: String, val tag: String?) {
    /** The name as shown in messages about the request. */
    val shown: String get() = if (tag == null) name else "$name#$tag"

    /** The body of the request, with [note] unless it's empty. Discord wants an explicit null for no tag. */
    fun request(note: String): JSONObject {
        val body = JSONObject().put("username", name).put("discriminator", tag ?: JSONObject.NULL)
        if (note.isNotEmpty()) body.put("note", note)
        return body
    }

    companion object {
        private val WITH_TAG = Pattern.compile("^(.+)#(\\d{4}|0)$")
        private val NO_TAG = Pattern.compile("0+")

        /** Reads what was typed: a username, also with an @ before it, or an old name and tag. Null for nothing. */
        fun of(typed: String): FriendTarget? {
            val text = typed.trim()
            val parts = WITH_TAG.matcher(text)
            val hasTag = parts.matches()
            if (hasTag && !NO_TAG.matcher(parts.group(2)!!).matches()) {
                // Old names have capitals and spaces of their own.
                return FriendTarget(parts.group(1)!!, parts.group(2)!!)
            }
            val name = (if (hasTag) parts.group(1)!! else text).removePrefix("@").trim()
            return if (name.isEmpty()) null else FriendTarget(name.toLowerCase(Locale.ROOT), null)
        }
    }
}
