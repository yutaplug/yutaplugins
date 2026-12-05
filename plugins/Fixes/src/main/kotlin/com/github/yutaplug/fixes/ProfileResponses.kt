package com.github.yutaplug.fixes

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.api.PatcherAPI
import com.aliucord.patcher.PreHook
import com.google.gson.Gson
import com.google.gson.TypeAdapter
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import de.robv.android.xposed.XC_MethodHook
import okhttp3.ResponseBody
import java.io.StringReader
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Hands every user profile response (`GET /users/{id}/profile`) to the fixes that need parts of it 126.21 drops,
 * as Discord's parsed `UserProfile` and the response's text.
 *
 * Several fixes read profiles, but only one hook can take over Retrofit's reader: a before-hook that sets the
 * result makes the hooks after it at the same priority skip. So there's one hook, here, made when the first fix
 * listens and removed when the last one stops. It's Retrofit's Gson reader (`i0.e0.a.c.convert`, once per API
 * response), never Gson's per-object reader, which runs for every JSON object the app reads (see CLAUDE.md).
 */
internal object ProfileResponses {
    /** Told on Retrofit's thread, never the main thread. [profile] is what Discord read; [text] the raw JSON. */
    fun interface Listener {
        fun onProfile(profile: Any?, text: String)
    }

    private val logger = Logger("Fixes/ProfileResponses")
    private val listeners = CopyOnWriteArrayList<Listener>()
    private var unpatch: Runnable? = null

    /** Which response readers read profiles (true) or something else (false). */
    private val readers: MutableMap<Any, Boolean> = Collections.synchronizedMap(WeakHashMap())

    /** By the JSON names a profile has; only a profile's reader has all of them. */
    private val PROFILE_NAMES = setOf("user", "connected_accounts", "mutual_guilds")

    private var unpatchAliucord: Runnable? = null

    /** Aliucord's own profile class, which its profile request is read into. */
    private const val ALIUCORD_PROFILE = "com.aliucord.api.rn.user.RNUserProfile"

    private var unpatchText: Runnable? = null

    /** Set while this file's own hook reads a profile's text, so the text hook doesn't tell about it twice. */
    private val readingHere = ThreadLocal<Boolean>()

    /** `Http.Response`'s private request, to see which URL a response is for. */
    private val responseRequest by lazy {
        Http.Response::class.java.getDeclaredField("req").apply { isAccessible = true }
    }

    /** A profile's path: `/api/v9/users/{id}/profile`. */
    private val PROFILE_PATH = java.util.regex.Pattern.compile("/users/\\d+/profile$")

    @Synchronized
    fun listen(api: PatcherAPI, listener: Listener) {
        if (!listeners.contains(listener)) listeners.add(listener)
        if (unpatch == null) unpatch = install(api)
        if (unpatchAliucord == null) unpatchAliucord = installAliucord(api)
        if (unpatchText == null) unpatchText = installText(api)
    }

    @Synchronized
    fun forget(listener: Listener) {
        listeners.remove(listener)
        if (listeners.isNotEmpty()) return
        unpatch?.run()
        unpatch = null
        unpatchAliucord?.run()
        unpatchAliucord = null
        unpatchText?.run()
        unpatchText = null
        readers.clear()
    }

    private fun tell(profile: Any?, text: String) {
        for (listener in listeners) {
            try {
                listener.onProfile(profile, text)
            } catch (e: Throwable) {
                logger.error("A profile listener failed", e)
            }
        }
    }

    /**
     * Aliucord's core plugin replaces 126.21's profile request (`RestAPI.userProfileGet`) with its own, through its
     * `Http` and not Retrofit, and reads it with `Http.Response.json(Gson, Class)` into its `RNUserProfile`. That
     * read is taken over here for that class only, once per opened profile.
     */
    private fun installAliucord(api: PatcherAPI): Runnable? = try {
        val json = Http.Response::class.java.getDeclaredMethod("json", Gson::class.java, Class::class.java)
        api.patch(
            json,
            PreHook { call ->
                val type = call.args[1] as? Class<*> ?: return@PreHook
                if (type.name != ALIUCORD_PROFILE) return@PreHook
                val response = call.thisObject as Http.Response
                val text = try {
                    readingHere.set(true)
                    response.text()
                } catch (e: Throwable) {
                    call.throwable = e
                    return@PreHook
                } finally {
                    readingHere.remove()
                }
                val profile = try {
                    // Gson.fromJson(String, Class), renamed in Discord's Gson.
                    (call.args[0] as Gson).f(text, type)
                } catch (e: Throwable) {
                    call.throwable = e
                    return@PreHook
                }
                call.result = profile
                tell(profile, text)
            },
        )
    } catch (e: Throwable) {
        logger.error("Couldn't hook Aliucord's profile request", e)
        null
    }

    /**
     * The profile's text however it's read through Aliucord's `Http`, for when the hook above never sees it: another
     * plugin may replace Aliucord's profile request or its reading (then, at the same priority, the hook above is
     * skipped), or read it into a class of its own. Only looks, at the highest priority so it always runs, and only
     * at profile URLs; `text()` runs once per Aliucord request, never per JSON object. The parsed profile isn't
     * known here, so listeners get null for it.
     */
    private fun installText(api: PatcherAPI): Runnable? = try {
        val text = Http.Response::class.java.getDeclaredMethod("text")
        api.patch(
            text,
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (readingHere.get() == true || param.hasThrowable()) return
                    val body = param.result as? String ?: return
                    try {
                        val request = responseRequest.get(param.thisObject) as? Http.Request ?: return
                        if (!PROFILE_PATH.matcher(request.conn.url.path).find()) return
                    } catch (e: Throwable) {
                        return
                    }
                    tell(null, body)
                }
            },
        )
    } catch (e: Throwable) {
        logger.error("Couldn't hook Aliucord's responses", e)
        null
    }

    private fun install(api: PatcherAPI): Runnable? = try {
        val converter = Class.forName("i0.e0.a.c")
        val convert = converter.declaredMethods.firstOrNull {
            it.name == "convert" && it.parameterTypes.size == 1 && it.parameterTypes[0] == ResponseBody::class.java
        } ?: converter.getDeclaredMethod("convert", Any::class.java)
        val adapterField = converter.declaredFields.firstOrNull { TypeAdapter::class.java.isAssignableFrom(it.type) }
            ?.apply { isAccessible = true }
        api.patch(
            convert,
            PreHook { call ->
                val adapter = adapterField?.get(call.thisObject) as? TypeAdapter<*> ?: return@PreHook
                if (!isProfileReader(adapter)) return@PreHook
                val body = call.args[0] as? ResponseBody ?: return@PreHook
                val text = try {
                    body.d() // the whole response; this also closes it
                } catch (e: Throwable) {
                    call.throwable = e
                    return@PreHook
                }
                val profile = try {
                    adapter.read(JsonReader(StringReader(text)))
                } catch (e: Throwable) {
                    // The body is used up: fail like Discord's own reader would, so the request reports an error.
                    call.throwable = e
                    return@PreHook
                }
                call.result = profile
                tell(profile, text)
            },
        )
    } catch (e: Throwable) {
        logger.error("Couldn't hook profile responses", e)
        null
    }

    private fun isProfileReader(adapter: Any): Boolean {
        readers[adapter]?.let { return it }
        val names = if (adapter is ReflectiveTypeAdapterFactory.Adapter<*>) {
            try {
                (GsonFields.BOUND_FIELDS.get(adapter) as? Map<*, *>)?.keys
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }
        val profile = names != null && names.containsAll(PROFILE_NAMES)
        readers[adapter] = profile
        return profile
    }
}
