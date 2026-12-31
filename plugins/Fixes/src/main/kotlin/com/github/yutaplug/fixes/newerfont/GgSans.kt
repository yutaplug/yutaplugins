package com.github.yutaplug.fixes.newerfont

import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle
import android.os.Build
import androidx.annotation.RequiresApi
import com.aliucord.Logger
import com.aliucord.Utils
import java.io.File

/**
 * gg sans from Fixes' resources (`raw/gg_sans_*.ttf`, from Discord's Android app), each weight made once.
 *
 * Since Android 10 the weights and their italics are one family, so bold and italic text gets the font's own shapes.
 * Before that a font is a single file, and Android thickens or slants it, as it does with Whitney.
 */
internal class GgSans(private val resources: Resources?, private val logger: Logger) {
    /**
     * Whitney's "medium" is Discord's normal text. In Discord's Rust app that's gg sans Medium, in chat, the channel
     * list and small texts alike (measured from screenshots): Normal looked thin and dim next to it.
     */
    enum class Weight(val replaces: String, val file: String, val value: Int) {
        MEDIUM("whitney_medium", "gg_sans_medium", 500),
        SEMIBOLD("whitney_semibold", "gg_sans_semibold", 600),
        BOLD("whitney_bold", "gg_sans_bold", 700),
    }

    private val made = arrayOfNulls<Typeface>(Weight.values().size)
    private var family: FontFamily? = null
    private var failed = false

    /** Null when it can't be made: Whitney stays then. */
    @Synchronized
    fun get(weight: Weight): Typeface? {
        made[weight.ordinal]?.let { return it }
        if (failed) return null
        return try {
            val font = if (Build.VERSION.SDK_INT >= 29) fromFamily(weight) else Typeface.createFromFile(fileOf(weight))
            made[weight.ordinal] = font
            font
        } catch (e: Throwable) {
            failed = true
            logger.error("Couldn't load gg sans", e)
            null
        }
    }

    @RequiresApi(29)
    private fun fromFamily(weight: Weight): Typeface {
        val all = family ?: makeFamily().also { family = it }
        return Typeface.CustomFallbackBuilder(all)
            .setStyle(FontStyle(weight.value, FontStyle.FONT_SLANT_UPRIGHT))
            .setSystemFallback("sans-serif")
            .build()
    }

    @RequiresApi(29)
    private fun makeFamily(): FontFamily {
        val builder = FontFamily.Builder(fontOf(Weight.MEDIUM, false))
        builder.addFont(fontOf(Weight.MEDIUM, true))
        for (weight in arrayOf(Weight.SEMIBOLD, Weight.BOLD)) {
            builder.addFont(fontOf(weight, false))
            builder.addFont(fontOf(weight, true))
        }
        return builder.build()
    }

    @RequiresApi(29)
    private fun fontOf(weight: Weight, italic: Boolean): Font =
        Font.Builder(resources!!, idOf(if (italic) weight.file + "_italic" else weight.file))
            .setWeight(weight.value)
            .setSlant(if (italic) FontStyle.FONT_SLANT_ITALIC else FontStyle.FONT_SLANT_UPRIGHT)
            .build()

    /** Older Android only makes fonts from files, so it's copied out of the resources once. */
    private fun fileOf(weight: Weight): File {
        val file = File(Utils.appContext.filesDir, "fixes-fonts/${weight.file}.ttf")
        if (file.isFile && file.length() > 0L) return file
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        resources!!.openRawResource(idOf(weight.file)).use { input -> part.outputStream().use { input.copyTo(it) } }
        if (!part.renameTo(file)) throw IllegalStateException("Couldn't save ${file.name}")
        return file
    }

    private fun idOf(name: String): Int {
        val id = resources?.getIdentifier(name, "raw", "com.github.yutaplug.fixes") ?: 0
        if (id == 0) throw IllegalStateException("$name isn't in Fixes' resources")
        return id
    }
}
