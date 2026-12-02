package com.github.yutaplug.fixes.superreactions

import android.graphics.Color
import com.github.yutaplug.fixes.parsedExtras
import org.json.JSONArray

/** One emoji's super reactions on a message: how many, whether one is yours, and the colors to draw them with. */
internal class BurstTally(val count: Int, val mine: Boolean, val colors: IntArray)

/**
 * The super ("burst") reactions of the messages seen, which 126.21 doesn't know: its `MessageReaction` only has the
 * total count and whether you reacted normally. Keyed by message id, then by the emoji's key (a custom emoji's id, or
 * the unicode emoji itself, like `MessageReactionEmoji.c()`). Only messages with super reactions are kept.
 */
internal object BurstCounts {
    private val byMessage: MutableMap<Long, Map<String, BurstTally>> = parsedExtras(4000)

    fun of(messageId: Long): Map<String, BurstTally>? = byMessage[messageId]

    fun clear() = byMessage.clear()

    /** Sets (or, when empty, forgets) a message's super reactions, and saves them soon. */
    private fun put(messageId: Long, tallies: Map<String, BurstTally>) {
        val had = byMessage.containsKey(messageId)
        if (tallies.isEmpty()) byMessage.remove(messageId) else byMessage[messageId] = tallies
        if (had || tallies.isNotEmpty()) saveSoon()
    }

    // region saving

    /**
     * Kept on disk too: 126.21 shows the last messages of recent channels from its own saved copy after a restart,
     * which only has the total counts, and doesn't always load those messages again from Discord.
     */
    @Volatile private var file: java.io.File? = null

    @Volatile private var savePending = false

    private val saveLater = Runnable {
        savePending = false
        com.aliucord.Utils.threadPool.execute { save() }
    }

    /** Loads what was saved and keeps saving to [into]. */
    fun startSaving(into: java.io.File) {
        file = into
        try {
            if (!into.exists()) return
            val saved = org.json.JSONObject(into.readText())
            val ids = saved.keys()
            while (ids.hasNext()) {
                val id = ids.next()
                val messageId = id.toLongOrNull() ?: continue
                if (byMessage.containsKey(messageId)) continue
                val emojis = saved.optJSONObject(id) ?: continue
                val tallies = HashMap<String, BurstTally>()
                val keys = emojis.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = emojis.optJSONObject(key) ?: continue
                    val count = item.optInt("count")
                    if (count > 0) tallies[key] = BurstTally(count, item.optBoolean("mine"), colors(item.optJSONArray("colors")))
                }
                if (tallies.isNotEmpty()) byMessage[messageId] = tallies
            }
        } catch (e: Throwable) {
            com.aliucord.Logger("Fixes/SuperReactions").warn("Couldn't load the saved super reactions: $e")
        }
    }

    fun stopSaving() {
        com.aliucord.Utils.mainThread.removeCallbacks(saveLater)
        if (savePending) com.aliucord.Utils.threadPool.execute { save() }
        savePending = false
        file = null
    }

    private fun saveSoon() {
        if (file == null || savePending) return
        savePending = true
        com.aliucord.Utils.mainThread.postDelayed(saveLater, 3000L)
    }

    private fun save() {
        val into = file ?: return
        try {
            val out = org.json.JSONObject()
            val copy = synchronized(byMessage) { LinkedHashMap(byMessage) }
            for ((messageId, tallies) in copy) {
                val emojis = org.json.JSONObject()
                for ((key, tally) in tallies) {
                    val shades = JSONArray()
                    for (color in tally.colors) shades.put(String.format("#%06x", color and 0xFFFFFF))
                    emojis.put(key, org.json.JSONObject().put("count", tally.count).put("mine", tally.mine).put("colors", shades))
                }
                out.put(messageId.toString(), emojis)
            }
            into.parentFile?.mkdirs()
            val temp = java.io.File(into.path + ".tmp")
            temp.writeText(out.toString())
            if (!temp.renameTo(into)) into.writeText(out.toString())
        } catch (e: Throwable) {
            com.aliucord.Logger("Fixes/SuperReactions").warn("Couldn't save super reactions: $e")
        }
    }

    // endregion

    /** A message's reactions as the API sent them (its `reactions` JSON array): they replace what was known. */
    fun readMessage(messageId: Long, reactionsJson: String) {
        val array = try {
            JSONArray(reactionsJson)
        } catch (_: Throwable) {
            return
        }
        val found = HashMap<String, BurstTally>()
        var i = 0
        while (i < array.length()) {
            val reaction = array.optJSONObject(i++) ?: continue
            val emoji = reaction.optJSONObject("emoji") ?: continue
            val key = emojiKey(emoji.optString("id").takeIf { !emoji.isNull("id") && it.isNotEmpty() }, emoji.optString("name"))
            val burst = reaction.optJSONObject("count_details")?.optInt("burst") ?: 0
            if (burst <= 0 || key.isEmpty()) continue
            val mine = reaction.optBoolean("me_burst") || reaction.optBoolean("burst_me")
            found[key] = BurstTally(burst, mine, colors(reaction.optJSONArray("burst_colors")))
        }
        put(messageId, found)
    }

    /** A super reaction added or removed (gateway event); [mine] when it's your own. */
    fun change(messageId: Long, key: String, adding: Boolean, mine: Boolean, colors: IntArray?) {
        synchronized(byMessage) {
            val tallies = HashMap(byMessage[messageId] ?: emptyMap())
            val old = tallies[key]
            val count = (old?.count ?: 0) + if (adding) 1 else -1
            if (count <= 0) {
                tallies.remove(key)
            } else {
                val nowMine = if (mine) adding else old?.mine == true
                val shades = colors?.takeIf { it.isNotEmpty() } ?: old?.colors ?: IntArray(0)
                tallies[key] = BurstTally(count, nowMine, shades)
            }
            put(messageId, tallies)
        }
    }

    fun removeEmoji(messageId: Long, key: String) {
        synchronized(byMessage) {
            val tallies = byMessage[messageId] ?: return
            if (!tallies.containsKey(key)) return
            val left = HashMap(tallies).apply { remove(key) }
            put(messageId, left)
        }
    }

    fun removeAll(messageId: Long) {
        put(messageId, emptyMap())
    }

    fun emojiKey(id: String?, name: String?): String = id ?: name ?: ""

    /** `#rrggbb` strings, as Discord sends them. */
    fun colors(array: JSONArray?): IntArray {
        array ?: return IntArray(0)
        val out = ArrayList<Int>()
        var i = 0
        while (i < array.length()) {
            val text = array.optString(i++)
            try {
                out.add(Color.parseColor(if (text.startsWith("#")) text else "#$text"))
            } catch (_: Throwable) {
            }
        }
        return out.toIntArray()
    }
}
