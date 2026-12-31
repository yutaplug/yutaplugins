package com.github.yutaplug.fixes.downloadnames

import android.content.Context
import android.net.Uri
import com.aliucord.Utils
import com.discord.utilities.io.NetworkUtils
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook
import java.lang.reflect.Method
import java.net.HttpURLConnection
import java.net.URL

/**
 * Discord names a download after the embed's title, or without one after the last part of the link. Neither has to have
 * an extension (a title never does, and links like `pbs.twimg.com/media/<id>?format=jpg` don't), and then other apps
 * can't tell what the file is. The extension is taken from the link, or from what the server says the file is.
 */
internal class DownloadNamesFix :
    Fix(
        "DownloadNames",
        "Downloads without an extension",
        "Images and videos downloaded from embeds always get their file extension, like .png or .jpg, so other apps can open them.",
    ) {
    /** While a download that waited for its name is started. Only used on the main thread, where downloads start. */
    private var starting = false

    override fun start(context: Context) {
        patcher.patch(
            NetworkUtils::class.java.getDeclaredMethod(
                "downloadFile",
                Context::class.java,
                Uri::class.java,
                String::class.java,
                String::class.java,
                kotlin.jvm.functions.Function1::class.java,
                kotlin.jvm.functions.Function1::class.java,
            ),
            // After GIF downloads, which takes over the GIFs it saves itself.
            object : XC_MethodHook(PRIORITY_LOWEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    if (!starting) nameIt(call)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun nameIt(call: XC_MethodHook.MethodHookParam) {
        val uri = call.args[1] as? Uri ?: return
        val last = uri.lastPathSegment
        val name = (call.args[2] as String?)?.takeIf { it.trim().isNotEmpty() } ?: last ?: return
        if (MediaExtension.isIn(name)) return
        val extension = MediaExtension.ofLink(Uri.decode(uri.toString()), last)
        if (extension != null) {
            call.args[2] = "$name.$extension"
            return
        }
        // A file someone sent has the name it should have, also when that's without an extension.
        if (uri.pathSegments.firstOrNull()?.endsWith("attachments") == true) return
        if (uri.scheme != "https" && uri.scheme != "http") return

        val method = call.method as Method
        val args = call.args.clone()
        args[0] = (args[0] as? Context)?.applicationContext ?: return
        call.result = null
        Utils.threadPool.execute {
            val found = askServer(uri.toString())
            if (found != null) args[2] = "$name.$found"
            Utils.mainThread.post {
                starting = true
                try {
                    method.invoke(null, *args)
                } catch (failure: Throwable) {
                    logger.error("Could not start a download", failure)
                } finally {
                    starting = false
                }
            }
        }
    }

    /** Reads only the answer's headers, not the file. */
    private fun askServer(url: String): String? {
        var http: HttpURLConnection? = null
        return try {
            http = URL(url).openConnection() as HttpURLConnection
            http.connectTimeout = TIMEOUT_MS
            http.readTimeout = TIMEOUT_MS
            if (http.responseCode / 100 == 2) MediaExtension.ofType(http.contentType) else null
        } catch (failure: Exception) {
            logger.info("Could not ask what a download is: ${failure.message}")
            null
        } finally {
            http?.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 8_000
    }
}
