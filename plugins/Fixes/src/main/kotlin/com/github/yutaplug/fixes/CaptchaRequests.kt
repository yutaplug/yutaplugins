package com.github.yutaplug.fixes

import android.app.Activity
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.utils.RxUtils
import com.aliucord.utils.RxUtils.subscribe
import com.discord.utilities.captcha.CaptchaHelper
import org.json.JSONObject

/**
 * Discord API requests that may be answered with a captcha challenge (profile changes, for example). The challenge
 * is solved with Discord's own hCaptcha screen ([CaptchaHelper]) and the request is sent once more with the answer.
 */
internal object CaptchaRequests {
    /** Discord answered with a captcha challenge instead of doing the request. */
    class Challenged(val challenge: JSONObject) : Exception("Captcha required")

    /** How one attempt went: the response, an error message, or a challenge to solve. */
    private class Outcome(val response: String? = null, val error: String? = null, val challenge: JSONObject? = null)

    /** A solved challenge, sent along with the retried request. */
    class Solution(val key: String, val rqtoken: String?, val sessionId: String?)

    /**
     * Sends [body] to [path] in the background, solving a captcha if Discord asks for one (once: a second challenge
     * means the answer was refused). [done] runs on the main thread with the response text, or with an error message.
     */
    fun send(
        activity: () -> Activity?,
        logger: Logger,
        path: String,
        method: String,
        body: JSONObject,
        done: (response: String?, error: String?) -> Unit,
    ) {
        fun attempt(solution: Solution?) {
            Utils.threadPool.execute {
                val outcome = try {
                    Outcome(response = request(path, method, JSONObject(body.toString()), solution, logger))
                } catch (e: Challenged) {
                    if (solution == null) {
                        Outcome(challenge = e.challenge)
                    } else {
                        Outcome(error = "Discord didn't accept the captcha. Try again later.")
                    }
                } catch (e: Throwable) {
                    logger.error("$method $path failed", e)
                    Outcome(error = e.message ?: "Something went wrong.")
                }
                Utils.mainThread.post {
                    val challenge = outcome.challenge
                    if (challenge == null) {
                        done(outcome.response, outcome.error)
                        return@post
                    }
                    val host = activity()
                    if (host == null) {
                        done(null, "Discord asked for a captcha, but there was no screen to show it on.")
                        return@post
                    }
                    solve(host, challenge, logger) { answer ->
                        if (answer == null) done(null, "The captcha wasn't completed, so nothing was saved.") else attempt(answer)
                    }
                }
            }
        }
        attempt(null)
    }

    /** Shows Discord's captcha for [challenge]; [then] gets the answer, or null if it was closed or failed. */
    fun solve(activity: Activity, challenge: JSONObject, logger: Logger, then: (Solution?) -> Unit) {
        val rqtoken = challenge.optString("captcha_rqtoken").takeIf { it.isNotEmpty() }
        val session = challenge.optString("captcha_session_id").takeIf { it.isNotEmpty() }
        try {
            // Discord's helper sends the rqtoken with hCaptcha's answer when it has one.
            CaptchaHelper.INSTANCE.captchaRqtoken = rqtoken
            val request = CaptchaHelper.CaptchaRequest.HCaptcha(
                challenge.optString("captcha_sitekey"),
                activity,
                challenge.optString("captcha_rqdata").takeIf { it.isNotEmpty() },
            )
            CaptchaHelper.INSTANCE.tryShowCaptcha(request).subscribe(
                RxUtils.createActionSubscriber(
                    { key: String -> Utils.mainThread.post { then(Solution(key, rqtoken, session)) } },
                    { error: Throwable ->
                        logger.warn("Captcha not solved: ${error.message}")
                        Utils.mainThread.post { then(null) }
                    },
                ),
            )
        } catch (error: Throwable) {
            logger.error("Could not show the captcha", error)
            then(null)
        }
    }

    /** One blocking request. Throws [Challenged] for a captcha, or an exception with Discord's error message. */
    private fun request(path: String, method: String, body: JSONObject, solution: Solution?, logger: Logger): String {
        if (solution != null) {
            body.put("captcha_key", solution.key)
            solution.rqtoken?.let { body.put("captcha_rqtoken", it) }
        }
        Http.Request.newDiscordRNRequest(path, method).use { request ->
            request.setRequestTimeout(20_000).setHeader("Content-Type", "application/json")
            if (solution != null) {
                request.setHeader("X-Captcha-Key", solution.key)
                solution.rqtoken?.let { request.setHeader("X-Captcha-Rqtoken", it) }
                solution.sessionId?.let { request.setHeader("X-Captcha-Session-Id", it) }
            }
            request.executeWithBody(body.toString()).use { response ->
                if (response.ok()) return if (response.statusCode == 204) "" else response.text()
                // Http's text() only reads successful responses; Discord's explanation is in the error stream.
                val raw = try {
                    request.conn.errorStream?.bufferedReader()?.use { it.readText() }
                } catch (_: Throwable) {
                    null
                }
                logger.warn("$method $path: HTTP ${response.statusCode} $raw")
                val json = try {
                    JSONObject(raw ?: "")
                } catch (_: Throwable) {
                    null
                }
                if (json != null && json.optString("captcha_sitekey").isNotEmpty()) throw Challenged(json)
                throw IllegalStateException(json?.let { explain(it) } ?: "Discord refused it (HTTP ${response.statusCode}).")
            }
        }
    }

    /** The most specific message in Discord's error body: a field's own error, else the general one. */
    private fun explain(error: JSONObject): String? =
        firstFieldError(error.optJSONObject("errors")) ?: error.optString("message").takeIf { it.isNotEmpty() }

    private fun firstFieldError(errors: JSONObject?): String? {
        errors ?: return null
        val own = errors.optJSONArray("_errors")?.optJSONObject(0)?.optString("message")
        if (own != null && own.isNotEmpty()) return own
        val names = errors.keys()
        while (names.hasNext()) {
            firstFieldError(errors.optJSONObject(names.next()))?.let { return it }
        }
        return null
    }
}
