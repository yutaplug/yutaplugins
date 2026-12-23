package com.github.yutaplug.fixes.messagemenu

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.aliucord.Logger
import com.github.yutaplug.fixes.Fixes
import com.github.yutaplug.fixes.ThemeUi
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * The icons of rows a menu has shown, for its page. The ones of rows only other plugins have are also saved, as nothing
 * else knows them until the menu is opened again after a restart.
 */
internal class MenuIcons(private val plugin: Fixes, private val menu: MenuRows) {
    private val savedIcons = menu.settingsKey + "Icons"

    /** Only their shared state, which holds no screen. */
    private val seen = HashMap<String, Drawable.ConstantState>()

    /** Pictures as text, by the row's key. */
    private val saved = HashMap<String, String>()

    init {
        try {
            val all = JSONObject(plugin.settings.getString(savedIcons, "{}"))
            for (key in all.keys()) saved[key] = all.getString(key)
        } catch (e: Throwable) {
            logger.error("Couldn't read the saved icons of ${menu.settingsKey}", e)
        }
    }

    fun note(key: String, row: View) {
        val icon = shownBy(row) ?: return
        icon.constantState?.let { seen[key] = it }
        if (menu.row(key) != null || saved.containsKey(key)) return
        try {
            saved[key] = pack(icon, row.context)
            save()
        } catch (e: Throwable) {
            logger.error("Couldn't save the icon of $key", e)
        }
    }

    /** Forgets the icons of rows that aren't [known] anymore. */
    fun keepOnly(known: Set<String>) {
        seen.keys.retainAll(known)
        if (saved.keys.retainAll(known)) save()
    }

    fun of(key: String, context: Context): Drawable? {
        seen[key]?.let { return it.newDrawable(context.resources).mutate() }
        val picture = Base64.decode(saved[key] ?: return null, Base64.DEFAULT)
        return BitmapDrawable(context.resources, BitmapFactory.decodeByteArray(picture, 0, picture.size) ?: return null)
    }

    private fun save() = plugin.settings.setString(savedIcons, JSONObject(saved as Map<*, *>).toString())

    /** [icon] as a small picture. A copy of it is drawn, as the row's own keeps its size. */
    private fun pack(icon: Drawable, context: Context): String {
        val copy = icon.constantState?.newDrawable(context.resources)?.mutate() ?: throw IllegalStateException("It can't be copied")
        val size = ThemeUi.dp(context, 24)
        val picture = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        copy.setBounds(0, 0, size, size)
        copy.draw(Canvas(picture))
        val bytes = ByteArrayOutputStream()
        picture.compress(Bitmap.CompressFormat.PNG, 100, bytes)
        return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
    }

    companion object {
        private val logger = Logger("Fixes")

        /** The icon [row] starts with: plugins set it as the start or the left one, or have a view for it. */
        private fun shownBy(row: View): Drawable? {
            if (row is ImageView) return row.drawable
            if (row is TextView) return row.compoundDrawablesRelative[0] ?: row.compoundDrawables[0]
            if (row !is ViewGroup) return null
            var i = 0
            while (i < row.childCount) shownBy(row.getChildAt(i++))?.let { return it }
            return null
        }

        /**
         * [icon] without the see-through look many of Discord's have (60%), for places that tint it: it would come out
         * fainter than the others there.
         */
        fun solid(icon: Drawable, context: Context): Drawable {
            val width = icon.intrinsicWidth
            val height = icon.intrinsicHeight
            if (width <= 0 || height <= 0) return icon
            val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            icon.setBounds(0, 0, width, height)
            icon.draw(Canvas(picture))
            val pixels = IntArray(width * height)
            picture.getPixels(pixels, 0, width, 0, 0, width, height)
            var most = 0
            for (pixel in pixels) most = Math.max(most, pixel ushr 24)
            if (most == 0 || most == 255) return icon
            var i = 0
            while (i < pixels.size) {
                val pixel = pixels[i]
                pixels[i++] = ((pixel ushr 24) * 255 / most shl 24) or (pixel and 0xFFFFFF)
            }
            picture.setPixels(pixels, 0, width, 0, 0, width, height)
            return BitmapDrawable(context.resources, picture)
        }
    }
}
