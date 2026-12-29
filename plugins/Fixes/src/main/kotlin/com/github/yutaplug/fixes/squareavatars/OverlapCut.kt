package com.github.yutaplug.fixes.squareavatars

import android.content.Context
import android.graphics.Path
import android.view.View
import com.discord.views.CutoutView

/**
 * The bit cut out of an avatar where the next one lies over it, in small rows of avatars. Discord's own ([round])
 * follows a circle.
 */
internal class OverlapCut(private val round: CutoutView.a.b) : CutoutView.a {
    override fun a(context: Context, width: Int, height: Int): Path {
        val corner = AvatarShape.cornerAt(AvatarPlace.ELSEWHERE) ?: return round.a(context, width, height)
        // Discord's has the next avatar's radius with the gap around it, and how far that reaches into this one.
        val gap = Math.max(0f, round.a - height / 2f)
        val reach = round.b.toFloat()
        val side = height + 2 * gap
        val left = if (context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) reach - side else width - reach
        val radius = if (corner == 0f) 0f else height * corner + gap
        val next = Path()
        next.addRoundRect(left, -gap, left + side, height + gap, radius, radius, Path.Direction.CW)
        val rest = Path()
        rest.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        rest.op(next, Path.Op.DIFFERENCE)
        return rest
    }

    companion object {
        fun on(view: CutoutView) {
            val style = view.style
            if (style is CutoutView.a.b) view.setStyle(OverlapCut(style))
        }
    }
}
