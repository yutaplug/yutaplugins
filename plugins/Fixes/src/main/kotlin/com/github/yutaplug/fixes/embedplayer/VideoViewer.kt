package com.github.yutaplug.fixes.embedplayer

import android.content.Context
import com.discord.player.MediaType
import com.discord.widgets.media.WidgetMedia

/**
 * Opens a video in Discord's media viewer. Discord's own ways in go by the embed's type or the file's name, and show a
 * picture for videos those don't tell: the name of OGInstagram's has no `.mp4`.
 */
internal object VideoViewer {
    private val companion by lazy { WidgetMedia::class.java.getField("Companion").get(null) }

    private val launch by lazy {
        WidgetMedia.Companion::class.java.getDeclaredMethod(
            "launch",
            Context::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            Int::class.javaObjectType,
            Int::class.javaObjectType,
            MediaType::class.java,
        ).apply { isAccessible = true }
    }

    /** [link] is what the viewer shares and downloads, [video] what it plays, and [still] what it shows before that. */
    fun open(context: Context, title: String?, link: String, video: String, still: String, width: Int?, height: Int?) {
        show(context, title, link, video, still, width, height, MediaType.VIDEO)
    }

    /** Any media: a picture has no [video] and no [type]. A [MediaType.GIFV] plays over and over, without a sound. */
    fun show(context: Context, title: String?, link: String, video: String?, still: String, width: Int?, height: Int?, type: MediaType?) {
        launch.invoke(companion, context, title, link, video, still, width, height, type)
    }

    /** A frame of [video] from Discord's media proxy, as Discord's own previews load it. */
    fun stillOf(video: String): String = video + (if (video.contains('?')) "&" else "?") + "format=webp"
}
