package com.github.yutaplug.fixes.fakenitro

import android.app.Activity
import android.content.Context
import android.net.Uri
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.CaptchaRequests
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference

/** One of Decor's decorations: [hash] is its file's name, with "a_" before it for the moving version. */
internal class Decoration(val hash: String, val animated: Boolean, val name: String, val waiting: Boolean) {
    val asset get() = if (animated) "a_$hash" else hash
}

internal class DecorationSet(val name: String, val description: String, val decorations: List<Decoration>)

/**
 * Your account on Decor (decor.fieryflames.dev/api), to pick your own decoration. Signing in authorizes Decor's app
 * for your Discord account with only `identify` (your id and username), and Decor answers with a token of its own.
 */
internal object DecorAccount {
    private val logger = Logger("Fixes/Decor")

    /** Decor no longer accepts the saved token. It's been forgotten. */
    class SignedOut : Exception("Sign in to Decor again")

    /** In the app's private storage, unlike Aliucord's settings, and by account. */
    private val tokens get() = Utils.appContext.getSharedPreferences("fixes-decor", Context.MODE_PRIVATE)
    private val me get() = StoreStream.getUsers().me.id.toString()

    val signedIn: Boolean get() = tokens.getString(me, null) != null

    fun signOut() = tokens.edit().remove(me).apply()

    /** [done] runs on the main thread, with what went wrong or null. */
    fun signIn(activity: Activity, done: (error: String?) -> Unit) {
        val account = me
        val screen = WeakReference(activity)
        val query = "client_id=$APP&response_type=code&scope=identify&redirect_uri=${Uri.encode(RETURN)}"
        val body = JSONObject().put("authorize", true).put("permissions", "0")
        CaptchaRequests.send({ screen.get() }, logger, "/oauth2/authorize?$query", "POST", body) { response, error ->
            if (response == null) {
                done(error ?: "Couldn't sign in")
                return@send
            }
            Utils.threadPool.execute {
                val failure = try {
                    val address = JSONObject(response).getString("location")
                    // Only Decor may get the code.
                    if (!address.startsWith("$RETURN?")) throw IllegalStateException("Discord didn't allow it")
                    // Asks for the token as plain text, in the way Decor has for client mods, instead of a web page.
                    val token = Http.Request("$address&client=vencord").use { request ->
                        val answer = request.setRequestTimeout(TIMEOUT).execute()
                        if (!answer.ok()) throw IllegalStateException("Decor answered ${answer.statusCode}")
                        answer.text().trim()
                    }
                    if (token.isEmpty() || token.length > 4000 || token.startsWith("<")) throw IllegalStateException("Decor didn't sign you in")
                    tokens.edit().putString(account, token).apply()
                    null
                } catch (e: Throwable) {
                    // Without the exception: its address has the code.
                    logger.warn("Couldn't sign in to Decor: ${e.javaClass.simpleName}")
                    if (e is IllegalStateException) e.message else "Couldn't reach Decor"
                }
                Utils.mainThread.post { done(failure) }
            }
        }
    }

    // region requests, all blocking

    fun sets(): List<DecorationSet> {
        val out = ArrayList<DecorationSet>()
        val sets = JSONArray(call("/decorations/presets", "GET", signed = false))
        var i = 0
        while (i < sets.length()) {
            val set = sets.getJSONObject(i++)
            out.add(DecorationSet(text(set, "name"), text(set, "description"), decorations(set.getJSONArray("decorations"))))
        }
        return out
    }

    /** The ones you sent in yourself, also those Decor hasn't looked at yet. */
    fun yours(): List<Decoration> = decorations(JSONArray(call("/users/@me/decorations", "GET")))

    /** Wears [decoration], or none. */
    fun wear(decoration: Decoration?) {
        call("/users/@me/decoration", "PUT", mapOf("hash" to (decoration?.hash ?: "null")))
    }

    private fun decorations(from: JSONArray): List<Decoration> {
        val out = ArrayList<Decoration>()
        var i = 0
        while (i < from.length()) {
            val json = from.getJSONObject(i++)
            val hash = text(json, "hash")
            if (!DecorFix.ASSET.matcher(hash).matches()) continue
            out.add(Decoration(hash, json.optBoolean("animated"), text(json, "alt"), !json.isNull("reviewed") && !json.optBoolean("reviewed")))
        }
        return out
    }

    /** optString gives "null" for a null. */
    private fun text(json: JSONObject, name: String) = if (json.isNull(name)) "" else json.optString(name)

    private fun call(path: String, method: String, form: Map<String, Any>? = null, signed: Boolean = true): String {
        val account = me
        return Http.Request("${DecorFix.SITE}/api$path", method).use { request ->
            request.setRequestTimeout(TIMEOUT)
            if (signed) request.setHeader("Authorization", "Bearer ${tokens.getString(account, null) ?: throw SignedOut()}")
            val response = if (form == null) request.execute() else request.executeWithMultipartForm(form)
            if (signed && response.statusCode == 401) {
                tokens.edit().remove(account).apply()
                throw SignedOut()
            }
            if (!response.ok()) throw IllegalStateException("Decor answered ${response.statusCode}")
            response.text()
        }
    }

    // endregion

    private const val APP = "1096966363416899624"
    private const val RETURN = "https://decor.fieryflames.dev/api/authorize"
    private const val TIMEOUT = 20_000
}
