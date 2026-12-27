package com.github.yutaplug.fixes

import android.app.Activity
import android.util.Base64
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
 * The first answer always tells older clients to update the app; it's no error, only Discord asking for the captcha.
 */
internal object CaptchaRequests {
    /** Discord answered with a captcha challenge instead of doing the request. */
    class Challenged(val challenge: JSONObject) : Exception("Captcha required")

    /** Discord refused the request. [code] is its own error code (0 without one), and the message what it says. */
    private class Refused(val code: Int, message: String) : Exception(message)

    /** How one attempt went: the response, an error message, or a challenge to solve. */
    private class Outcome(val response: String? = null, val error: String? = null, val challenge: JSONObject? = null)

    /** A solved challenge, sent along with the retried request. */
    class Solution(val key: String, val rqtoken: String?, val sessionId: String?)

    /** How many captchas one request may take. Discord can refuse a right answer that looks like a bot's, and ask again. */
    private const val MAX_CAPTCHAS = 2

    /**
     * Sends [body] to [path] in the background, solving a captcha if Discord asks for one, and one more if it refuses
     * the answer. [done] runs on the main thread, once, with the response text or with an error message.
     * [location] is where in the app it's sent from, which Discord wants with some requests. [explainCode] can give
     * a better text for one of Discord's error codes than Discord's own message, in the background.
     */
    fun send(
        activity: () -> Activity?,
        logger: Logger,
        path: String,
        method: String,
        body: JSONObject,
        location: String? = null,
        explainCode: ((code: Int) -> String?)? = null,
        done: (response: String?, error: String?) -> Unit,
    ) {
        fun attempt(solution: Solution?, solved: Int) {
            Utils.threadPool.execute {
                val outcome = try {
                    Outcome(response = request(path, method, body, location, solution, logger))
                } catch (e: Challenged) {
                    if (solved < MAX_CAPTCHAS) {
                        Outcome(challenge = e.challenge)
                    } else {
                        Outcome(error = "Discord didn't accept the captcha. Try again later.")
                    }
                } catch (e: Refused) {
                    Outcome(error = explainCode?.invoke(e.code) ?: e.message)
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
                        if (answer == null) done(null, "The captcha wasn't completed.") else attempt(answer, solved + 1)
                    }
                }
            }
        }
        attempt(null, 0)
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
            // Main thread only, like the posts below.
            var finished = false
            CaptchaHelper.INSTANCE.tryShowCaptcha(request).subscribe(
                RxUtils.createActionSubscriber(
                    { key: String ->
                        Utils.mainThread.post {
                            finished = true
                            logger.info("Captcha solved")
                            then(Solution(key, rqtoken, session))
                        }
                    },
                    { error: Throwable ->
                        Utils.mainThread.post {
                            finished = true
                            logger.warn("Captcha not solved: $error")
                            then(null)
                        }
                    },
                    {
                        // Closing the captcha completes it without an answer or an error.
                        Utils.mainThread.post {
                            if (!finished) {
                                logger.info("Captcha closed")
                                then(null)
                            }
                        }
                    },
                ),
            )
        } catch (error: Throwable) {
            logger.error("Could not show the captcha", error)
            then(null)
        }
    }

    /** One blocking request. Throws [Challenged] for a captcha, or an exception with Discord's error message. */
    private fun request(
        path: String,
        method: String,
        body: JSONObject,
        location: String?,
        solution: Solution?,
        logger: Logger,
    ): String {
        Http.Request.newDiscordRNRequest(path, method).use { request ->
            request.setRequestTimeout(20_000).setHeader("Content-Type", "application/json")
            if (location != null) {
                val properties = JSONObject().put("location", location).toString().toByteArray(Charsets.UTF_8)
                request.setHeader("X-Context-Properties", Base64.encodeToString(properties, Base64.NO_WRAP))
            }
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
                val json = try {
                    JSONObject(raw ?: "")
                } catch (_: Throwable) {
                    null
                }
                if (json != null && json.optString("captcha_sitekey").isNotEmpty()) {
                    val what = if (solution == null) "Discord asks for a captcha" else "Discord refused the captcha's answer"
                    logger.info("$method $path: $what ${json.optJSONArray("captcha_key") ?: ""}")
                    throw Challenged(json)
                }
                logger.warn("$method $path: HTTP ${response.statusCode} $raw")
                throw Refused(
                    json?.optInt("code") ?: 0,
                    json?.let { explain(it) } ?: "Discord refused it (HTTP ${response.statusCode}).",
                )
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
