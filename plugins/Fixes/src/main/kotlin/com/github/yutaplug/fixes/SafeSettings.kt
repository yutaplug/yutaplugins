package com.github.yutaplug.fixes

import com.aliucord.Constants
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.aliucord.utils.GsonUtils.toJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.reflect.Type
import java.util.concurrent.ConcurrentHashMap

/**
 * A plugin's settings, in Aliucord's own file and format, but saved with [SafeFile]. Aliucord empties the file and then
 * writes it again for each saved setting: when the app crashed or restarted in between, every setting was lost.
 */
internal class SafeSettings(private val name: String) : SettingsAPI(name) {
    private val logger = Logger("Fixes/Settings")
    private val file = SafeFile(File(Constants.SETTINGS_PATH, "$name.json"))
    private val values: MutableMap<String, Any> by lazy { load() }
    private val lock = Any()
    private var unsaved = false
    private var held = 0

    private fun load(): MutableMap<String, Any> {
        val all = ConcurrentHashMap<String, Any>()
        val saved = file.read(::JSONObject) { logger.error("$name's settings file is damaged", it) } ?: return all
        for (key in saved.keys()) if (!saved.isNull(key)) all[key] = saved.get(key)
        val text = saved.toString(4)
        Utils.threadPool.execute {
            try {
                file.keepCopy(text)
            } catch (e: Exception) {
                logger.error("Couldn't keep a copy of $name's settings", e)
            }
        }
        return all
    }

    /** Saves everything [change] sets at once, instead of one by one. */
    fun together(change: () -> Unit) {
        synchronized(lock) { held++ }
        try {
            change()
        } finally {
            synchronized(lock) {
                held--
                save()
            }
        }
    }

    private fun put(key: String, value: Any?) {
        val all = values
        synchronized(lock) {
            val before = if (value == null) all.remove(key) else all.put(key, value)
            if (before != value) unsaved = true
            save()
        }
    }

    private fun save() {
        if (!unsaved || held > 0) return
        try {
            file.write(JSONObject(values as Map<*, *>).toString(4))
            unsaved = false
        } catch (e: Exception) {
            logger.error("Couldn't save $name's settings", e)
        }
    }

    override fun resetSettings(): Boolean {
        val all = values
        synchronized(lock) {
            all.clear()
            unsaved = true
            save()
            return !unsaved
        }
    }

    override fun remove(key: String): Boolean {
        val had = exists(key)
        put(key, null)
        return had
    }

    override fun getAllKeys(): List<String> = ArrayList(values.keys)

    override fun exists(key: String): Boolean = values.containsKey(key)

    override fun toggleBool(key: String, defValue: Boolean): Boolean {
        val now = !getBool(key, !defValue)
        setBool(key, now)
        return now
    }

    override fun getBool(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

    override fun setBool(key: String, value: Boolean) = put(key, value)

    override fun getInt(key: String, defValue: Int): Int = (values[key] as? Number)?.toInt() ?: defValue

    override fun setInt(key: String, value: Int) = put(key, value)

    override fun getLong(key: String, defValue: Long): Long = (values[key] as? Number)?.toLong() ?: defValue

    override fun setLong(key: String, value: Long) = put(key, value)

    override fun getFloat(key: String, defValue: Float): Float = (values[key] as? Number)?.toFloat() ?: defValue

    override fun setFloat(key: String, value: Float) = put(key, value)

    override fun getString(key: String, defValue: String?): String? = values[key]?.toString() ?: defValue

    override fun setString(key: String, value: String?) = put(key, value)

    override fun <T : Any?> getObject(key: String, defValue: T): T = getObject(key, defValue, (defValue as Any).javaClass)

    override fun <T : Any?> getObject(key: String, defValue: T, type: Type): T {
        val text = values[key]?.toString() ?: return defValue
        return GsonUtils.gson.fromJson<T>(text, type) ?: defValue
    }

    override fun setObject(key: String, value: Any) {
        val text = GsonUtils.gson.toJson(value)
        put(key, if (text.startsWith("{")) JSONObject(text) else JSONArray(text))
    }
}
