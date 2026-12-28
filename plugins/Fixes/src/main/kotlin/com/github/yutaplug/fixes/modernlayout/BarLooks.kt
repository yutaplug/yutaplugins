package com.github.yutaplug.fixes.modernlayout

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.view.View
import com.aliucord.api.SettingsAPI
import com.facebook.drawee.view.SimpleDraweeView

/**
 * What someone wears on the bar: their avatar decoration, nameplate and server tag. Aliucord adds them to Discord's
 * users, and its Decorations plugin keeps them up to date, so with that off there are none. They're read by
 * reflection: the Discord this is compiled against doesn't have them, and an older Aliucord on the phone may not.
 */
internal class BarLooks private constructor(
    val decoration: String?,
    val nameplate: String?,
    /** The color under the nameplate, or 0. */
    val nameplateColor: Int,
    val tag: String?,
    val tagIcon: String?,
) {
    /** Which of them to show: what's turned off in Aliucord's Decorations plugin is off here too. */
    class Allowed(val decoration: Boolean, val nameplate: Boolean, val tag: Boolean) {
        companion object {
            fun read(nameplates: Boolean): Allowed {
                val theirs = SettingsAPI("Decorations")
                return Allowed(
                    theirs.getBool("enableAvatarDecorations", true),
                    nameplates && theirs.getBool("enableNameplates", true),
                    theirs.getBool("enableGuildTags", true),
                )
            }
        }
    }

    companion object {
        private const val CDN = "https://cdn.discordapp.com"

        // The same pictures as Aliucord's in the lists, so they're loaded only once.
        fun of(user: Any, allowed: Allowed, lightTheme: Boolean): BarLooks {
            val decoration = if (allowed.decoration) read(read(user, "avatarDecorationData"), "asset") else null
            val nameplate = if (allowed.nameplate) read(read(user, "collectibles"), "nameplate") else null
            val plateAsset = read(nameplate, "asset")
            val server = (if (allowed.tag) read(user, "primaryGuild") else null)
                ?.takeIf { read(it, "identityEnabled") == true }
            val tag = read(server, "tag") as? String
            val badge = read(server, "badge")
            val serverId = read(server, "identityGuildId")
            return BarLooks(
                decoration?.let { "$CDN/avatar-decoration-presets/$it.png?size=256&passthrough=true" },
                plateAsset?.let { "$CDN/assets/collectibles/${it}img.png?passthrough=true" },
                if (plateAsset == null) 0 else colorOf(read(nameplate, "palette") as? String, lightTheme),
                tag?.takeIf { it.isNotEmpty() },
                if (badge == null || serverId == null) null else "$CDN/guild-tag-badges/$serverId/$badge.png",
            )
        }

        /** One of those fields, by its getter or by itself; null when [from] doesn't have it. */
        fun read(from: Any?, name: String): Any? {
            val type = (from ?: return null).javaClass
            return try {
                type.getMethod("get" + name.substring(0, 1).uppercase() + name.substring(1)).invoke(from)
            } catch (_: NoSuchMethodException) {
                try {
                    type.getField(name).get(from)
                } catch (_: NoSuchFieldException) {
                    null
                }
            }
        }

        /** Discord's nameplate palettes (docs.discord.food, Nameplate Palette). */
        fun colorOf(palette: String?, light: Boolean): Int {
            val color = when (palette) {
                "crimson" -> if (light) 0xE7040F else 0x900007
                "berry" -> if (light) 0xB11FCF else 0x893A99
                "sky" -> if (light) 0x56CCFF else 0x0080B7
                "teal" -> if (light) 0x7DEED7 else 0x086460
                "forest" -> if (light) 0x6AA624 else 0x2D5401
                "bubble_gum" -> if (light) 0xF957B3 else 0xDC3E97
                "violet" -> if (light) 0x972FED else 0x730BC8
                "cobalt" -> if (light) 0x4278FF else 0x0131C2
                "clover" -> if (light) 0x63CD5A else 0x047B20
                "lemon" -> if (light) 0xFED400 else 0xF6CD12
                "white" -> 0xFFFFFF
                // Not in the docs yet, but in the web client.
                "black" -> 0x000000
                else -> return 0
            }
            return color or (0xFF shl 24)
        }
    }
}

/** A nameplate, fainter toward the name, so that stays easy to read on any of them. */
@SuppressLint("ViewConstructor")
internal class PlateView(context: Context) : SimpleDraweeView(context) {
    private val fade = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }

    init {
        // On a layer of its own, or the fade would erase the card under it too.
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fade.shader = LinearGradient(
            w * 0.4f,
            0f,
            w * 0.65f,
            0f,
            Color.argb(90, 0, 0, 0),
            Color.BLACK,
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fade)
    }
}
