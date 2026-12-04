package com.github.yutaplug.fixes.profileboard

import org.json.JSONObject
import java.text.NumberFormat

/**
 * Fills an app widget's layout with a person's data, the way Discord's client does. A layout field says where its
 * value comes from (`value_type`: the person's `data`, a `custom_string`, or an `application_asset`) and how it's
 * shown (`presentation_type`: text, number, image or duration); a value that doesn't fit falls back to the field's
 * `fallback`. Components are the layout's named parts (title, subtitle_1, stat_1, ...) with their fields.
 */
internal class WidgetFill(private val data: Map<String, WidgetValue>, private val assets: Map<String, String>) {
    private val numbers = NumberFormat.getInstance()

    /** A resolved value, with how it's shown. */
    private class Resolved(val value: WidgetValue, val presentation: String)

    private fun resolve(field: JSONObject?): Resolved? {
        if (field == null) return null
        val presentation = field.optString("presentation_type")
        val found: Resolved? = when (field.optString("value_type")) {
            "data" -> {
                val value = data[field.optString("value")]
                val fits = when (value) {
                    is WidgetValue.Text -> presentation == "text"
                    is WidgetValue.Number -> presentation == "number" || presentation == "duration"
                    is WidgetValue.Image -> presentation == "image"
                    null -> false
                }
                if (fits) {
                    // Playtime is sent in hours; a duration is shown from milliseconds.
                    if (value is WidgetValue.Number && presentation == "duration" && field.optString("value") == "playtime_hours") {
                        Resolved(WidgetValue.Number(Math.floor(value.number * HOUR_MS)), presentation)
                    } else {
                        Resolved(value!!, presentation)
                    }
                } else {
                    null
                }
            }
            "custom_string" -> if (presentation == "text") Resolved(WidgetValue.Text(field.optString("value")), presentation) else null
            "application_asset" -> assets[field.optString("value")]?.let { Resolved(WidgetValue.Image(it), "image") }
            else -> null
        }
        return found ?: field.optJSONObject("fallback")?.let { resolve(it) }
    }

    private fun fields(component: JSONObject?): JSONObject? = component?.optJSONObject("fields")

    private fun text(resolved: Resolved?): String? = when (val value = resolved?.value) {
        is WidgetValue.Text -> value.text
        is WidgetValue.Number -> if (resolved.presentation == "duration") duration(value.number) else numbers.format(value.number)
        else -> null
    }

    /** A text line (title or subtitle): "label: text", or null when it has neither. */
    fun line(component: JSONObject?): String? {
        val fields = fields(component) ?: return null
        val value = text(resolve(fields.optJSONObject("text")))
        val label = text(resolve(fields.optJSONObject("label")))
        if (value == null && label == null) return null
        val prefix = if (label == null || label.isEmpty()) "" else "$label: "
        return prefix + (if (value == null || value.isEmpty()) "–" else value)
    }

    fun image(component: JSONObject?): String? =
        (resolve(fields(component)?.optJSONObject("image"))?.value as? WidgetValue.Image)?.url

    /** Up to six stats, each its value and label. */
    fun stats(components: JSONObject): List<Pair<String, String?>> {
        val stats = ArrayList<Pair<String, String?>>()
        var n = 1
        while (n <= 6) {
            val fields = fields(components.optJSONObject("stat_${n++}")) ?: continue
            val value = text(resolve(fields.optJSONObject("value"))) ?: continue
            stats.add(value to text(resolve(fields.optJSONObject("label"))))
        }
        return stats
    }

    /** The goal's name and description, then how far along it is ("current/max", or a percentage). */
    fun progress(components: JSONObject): List<Pair<String, String?>> {
        val rows = ArrayList<Pair<String, String?>>()
        val objective = fields(components.optJSONObject("objective"))
        val name = text(resolve(objective?.optJSONObject("name")))
        if (name != null) rows.add(name to text(resolve(objective?.optJSONObject("description"))))
        val progress = fields(components.optJSONObject("progress"))
        val current = (resolve(progress?.optJSONObject("current"))?.value as? WidgetValue.Number)?.number
        val max = (resolve(progress?.optJSONObject("max"))?.value as? WidgetValue.Number)?.number
        if (current != null) {
            val shown = if (max != null) "${numbers.format(current)}/${numbers.format(max)}" else "${Math.round(current * 100)}%"
            rows.add(shown to null)
        }
        return rows
    }

    /** Up to four items, each its name and description. */
    fun collection(components: JSONObject): List<Pair<String, String?>> {
        val items = ArrayList<Pair<String, String?>>()
        var n = 1
        while (n <= 4) {
            val fields = fields(components.optJSONObject("item_${n++}")) ?: continue
            val name = text(resolve(fields.optJSONObject("name"))) ?: continue
            items.add(name to text(resolve(fields.optJSONObject("description"))))
        }
        return items
    }

    /** Like Discord's narrow duration: "4,785h 48m", "12m", "30s". */
    private fun duration(millis: Double): String {
        val total = Math.max(0L, millis.toLong())
        val hours = total / HOUR_MS.toLong()
        val minutes = total / 60_000 % 60
        val seconds = total / 1000 % 60
        return when {
            hours > 0 -> if (minutes > 0) "${numbers.format(hours)}h ${minutes}m" else "${numbers.format(hours)}h"
            minutes > 0 -> "${minutes}m"
            else -> "${seconds}s"
        }
    }

    private companion object {
        const val HOUR_MS = 3_600_000.0
    }
}
