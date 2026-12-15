package com.github.yutaplug.replacetext

import android.content.Context
import com.aliucord.Utils
import com.aliucord.annotations.AliucordPlugin
import com.aliucord.entities.Plugin
import com.aliucord.patcher.PreHook
import com.aliucord.utils.ReflectUtils
import com.discord.api.message.embed.MessageEmbed
import com.discord.utilities.textprocessing.DiscordParser
import com.discord.utilities.textprocessing.MessagePreprocessor
import com.discord.utilities.textprocessing.MessageRenderContext
import com.discord.widgets.chat.MessageContent
import com.discord.widgets.chat.input.ChatInputViewModel
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.adapter.WidgetChatListItem
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.EmbedEntry
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/**
 * Only large methods are hooked here, never the getters that return the text (`Message.getContent`, `MessageEmbed.c`):
 * ART copies such one-line methods into their compiled callers, and a hook on them then stops running.
 */
@AliucordPlugin
class ReplaceText : Plugin() {
    private var adapterRef: WeakReference<WidgetChatListAdapter>? = null

    // Chat rows are only bound on the main thread, so a plain counter is enough.
    private var bindingMessage = 0

    /** The entry of the embed row being bound, while Discord is given a changed copy of it. */
    private var originalEntry: EmbedEntry? = null

    private var unsentRules: List<Rule> = emptyList()
    private var sentRules: List<Rule> = emptyList()
    private var embedRules: List<Rule> = emptyList()

    init {
        settingsTab = SettingsTab(ReplaceTextSettings::class.java, SettingsTab.Type.PAGE).withArgs(this)
    }

    var rules: List<Rule> = emptyList()
        private set(value) {
            field = value
            unsentRules = value.filter { it.unsent }
            sentRules = value.filter { it.sent }
            embedRules = value.filter { it.embeds }
        }

    fun saveRules(newRules: List<Rule>) {
        rules = newRules.map { it.copy() }
        settings.setString(KEY_RULES, Rule.listToJson(rules))
        refreshChat()
    }

    private fun replace(text: String, rules: List<Rule>): String {
        var result = text
        for (rule in rules) result = rule.apply(result)
        return result
    }

    override fun start(context: Context) {
        rules = Rule.listFromJson(settings.getString(KEY_RULES, "[]"))
        patchOutgoing()
        patchMessages()
        patchEmbeds()
    }

    /** Replaces text typed in the chat box before it is sent or saved as an edit. */
    private fun patchOutgoing() {
        patcher.patch(
            ChatInputViewModel::class.java.getDeclaredMethod(
                "sendMessage",
                Context::class.java,
                com.discord.widgets.chat.MessageManager::class.java,
                MessageContent::class.java,
                List::class.java,
                Boolean::class.javaPrimitiveType,
                Class.forName("kotlin.jvm.functions.Function1"),
            ),
            PreHook { call ->
                // Sent again with compressed images (the "true"): the text was already replaced the first time.
                if (unsentRules.isEmpty() || call.args[4] == true) return@PreHook
                val content = call.args[2] as MessageContent
                val text = content.textContent ?: return@PreHook
                val replaced = replace(text, unsentRules)
                if (replaced != text) ReflectUtils.setField(content, "textContent", replaced)
            },
        )
    }

    /** Shows replacements in chat messages; the stored message is left as is. */
    private fun patchMessages() {
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod("onConfigure", *ON_CONFIGURE),
            // Closest to Discord's own code, so text other plugins add to the row from their hooks is left alone.
            object : XC_MethodHook(PRIORITY_LOWEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    rememberAdapter(call.thisObject)
                    bindingMessage++
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    bindingMessage--
                }
            },
        )
        patcher.patch(
            DiscordParser::class.java.getDeclaredMethod(
                "parseChannelMessage",
                Context::class.java,
                String::class.java,
                MessageRenderContext::class.java,
                MessagePreprocessor::class.java,
                DiscordParser.ParserOptions::class.java,
                Boolean::class.javaPrimitiveType,
            ),
            // Before plugins that draw the text themselves (Fixes' Markdown), which skip the hooks after theirs.
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    if (bindingMessage == 0 || sentRules.isEmpty()) return
                    if (call.args[4] == DiscordParser.ParserOptions.REPLY) return
                    val text = call.args[1] as? String ?: return
                    call.args[1] = replace(text, sentRules)
                }
            },
        )
    }

    /** Shows replacements in embeds by having Discord draw a changed copy; the stored embed is left as is. */
    private fun patchEmbeds() {
        patcher.patch(
            WidgetChatListAdapterItemEmbed::class.java.getDeclaredMethod("onConfigure", *ON_CONFIGURE),
            // Last before and first after Discord's code, so other plugins' hooks only see the original embed.
            object : XC_MethodHook(PRIORITY_LOWEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    rememberAdapter(call.thisObject)
                    if (embedRules.isEmpty()) return
                    val entry = call.args[1] as? EmbedEntry ?: return
                    try {
                        val embed = replaceIn(entry.embed)
                        if (embed === entry.embed) return
                        call.args[1] = copyWith(entry, mapOf("embed" to embed))
                        originalEntry = entry
                    } catch (e: Throwable) {
                        logger.error("Could not replace text in an embed", e)
                    }
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    originalEntry?.let { call.args[1] = it }
                    originalEntry = null
                }
            },
        )
    }

    /** [embed] with its texts replaced, or [embed] itself when no rule matches. */
    private fun replaceIn(embed: MessageEmbed): MessageEmbed {
        val changes = HashMap<String, Any?>()
        fun <T : Any> change(name: String, old: T?, new: T?) {
            if (new !== old) changes[name] = new
        }
        change("title", embed.j(), embed.j()?.let { replaced(it) })
        change("description", embed.c(), embed.c()?.let { replaced(it) })
        change("author", embed.a(), embed.a()?.let { withText(it, "name", it.a()) })
        change("provider", embed.g(), embed.g()?.let { withText(it, "name", it.a()) })
        change("footer", embed.e(), embed.e()?.let { withText(it, "text", it.b()) })
        val fields = embed.d()
        if (fields != null) {
            var changed = false
            val newFields = fields.map { field ->
                val new = withText(withText(field, "name", field.a()), "value", field.b())
                if (new !== field) changed = true
                new
            }
            if (changed) changes["fields"] = newFields
        }
        return if (changes.isEmpty()) embed else copyWith(embed, changes)
    }

    /** [text] itself (the same object) when no rule changes it. */
    private fun replaced(text: String): String = replace(text, embedRules).let { if (it == text) text else it }

    private fun <T : Any> withText(part: T, field: String, text: String?): T {
        val new = replaced(text ?: return part)
        return if (new === text) part else copyWith(part, mapOf(field to new))
    }

    private val copiedFields = HashMap<Class<*>, List<Field>>()

    /** A copy of [source] with [changes] by field name. Copies every field, also those Aliucord adds to the class. */
    private fun <T : Any> copyWith(source: T, changes: Map<String, Any?>): T {
        val type = source.javaClass
        val copy = ReflectUtils.allocateInstance(type)!!
        val fields = copiedFields.getOrPut(type) {
            val found = ArrayList<Field>()
            var owner: Class<*>? = type
            while (owner != null && owner != Any::class.java) {
                owner.declaredFields.filterTo(found) { !Modifier.isStatic(it.modifiers) }
                owner = owner.superclass
            }
            found.onEach { it.isAccessible = true }
        }
        for (field in fields) {
            field.set(copy, if (changes.containsKey(field.name)) changes[field.name] else field.get(source))
        }
        return copy
    }

    private fun rememberAdapter(row: Any) {
        val adapter = (row as WidgetChatListItem).adapter as? WidgetChatListAdapter ?: return
        if (adapterRef?.get() !== adapter) adapterRef = WeakReference(adapter)
    }

    override fun stop(context: Context) {
        patcher.unpatchAll()
        bindingMessage = 0
        refreshChat()
        adapterRef = null
    }

    private fun refreshChat() {
        Utils.mainThread.post { adapterRef?.get()?.notifyDataSetChanged() }
    }

    companion object {
        private const val KEY_RULES = "rules"
        private val ON_CONFIGURE = arrayOf(Int::class.javaPrimitiveType, ChatListEntry::class.java)
    }
}
