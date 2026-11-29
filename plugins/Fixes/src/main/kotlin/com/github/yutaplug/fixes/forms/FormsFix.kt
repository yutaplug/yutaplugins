package com.github.yutaplug.fixes.forms

import android.content.Context
import android.view.View
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.InsteadHook
import com.discord.api.interaction.InteractionModalCreate
import com.discord.stores.StoreApplicationInteractions
import com.discord.stores.StoreStream
import com.discord.widgets.botuikit.ModalComponent
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.componentsv2.RawComponents
import com.github.yutaplug.fixes.componentsv2.V2Component
import de.robv.android.xposed.XposedBridge
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Forms (the modals bots open, e.g. after a button): 126.21 only knows forms made of text boxes in action rows. Current
 * forms wrap each field in a label, with a description, and add selects, radio buttons, checkboxes and text, so
 * 126.21 showed an empty form, or none of the new fields.
 * - The new parts are kept when the form arrives ([RawComponents]).
 * - The form screen is filled with [FormFields] instead (126.21's own form field and settings rows).
 * - The answers are sent in the current shape (each field inside its label), through Discord's own sending step,
 *   so the form still closes when the bot answers and shows Discord's error when it doesn't.
 */
internal class FormsFix :
    Fix(
        "Forms",
        "Forms",
        "Shows the forms bots open in the current format: fields with labels and descriptions, choices, " +
            "radio buttons, checkboxes and text, like newer Discord.",
    ) {
    /** The answers of forms being sent, by form, for the sending step to pick up. */
    private val pending: MutableMap<InteractionModalCreate, JSONArray> = Collections.synchronizedMap(IdentityHashMap())

    override fun start(context: Context) {
        RawComponents.use(this)
        patchScreen()
        patchSending()
    }

    override fun stop(context: Context) {
        RawComponents.release(this)
        pending.clear()
    }

    private fun patchScreen() {
        patcher.patch(
            ModalComponent::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val screen = call.thisObject as ModalComponent
                val modal = screen.args.modal
                // Restored from the stand-ins they were saved as when the screen was opened.
                val components = (modal.b() ?: return@Hook).map { V2Component.restore(it) }
                // A form only 126.21 knows (text boxes in action rows) stays Discord's own.
                if (components.none { it is V2Component }) return@Hook
                try {
                    fill(screen, modal, components)
                } catch (e: Throwable) {
                    logger.error("Could not show a form", e)
                }
            },
        )
    }

    private fun fill(screen: ModalComponent, modal: InteractionModalCreate, components: List<com.discord.api.botuikit.Component>) {
        val binding = ModalComponent.`access$getBinding$p`(screen)
        val container = binding.c
        container.removeAllViews()
        val form = FormFields(screen.requireContext(), container)
        for (component in components) form.add(component)

        binding.f.setOnClickListener {
            val problem = form.problem()
            if (problem != null) {
                Utils.showToast(problem)
                return@setOnClickListener
            }
            pending[modal] = form.answers()
            binding.d.visibility = View.GONE
            binding.f.isEnabled = false
            StoreStream.getInteractions().sendModalInteraction(
                modal,
                emptyList(),
                // Discord's screen closes once the interaction with this nonce succeeds.
                { nonce: String -> ModalComponent.`access$setSentNonce$p`(screen, nonce) },
                {
                    screen.view?.post {
                        ModalComponent.`access$setSentNonce$p`(screen, null)
                        binding.d.visibility = View.VISIBLE
                        binding.f.isEnabled = true
                    }
                },
            )
        }
    }

    /** Discord's sending step for forms: for our forms, it sends their answers in the current shape. */
    private fun patchSending() {
        val step = Class.forName("com.discord.stores.StoreApplicationInteractions\$sendModalInteraction\$1")
        val invoke = step.declaredMethods.first { it.name == "invoke" && it.parameterTypes.isEmpty() && it.returnType == Void.TYPE }
        // Its captured values, found by type (R8 may rename them on the device).
        val fields = step.declaredFields.onEach { it.isAccessible = true }
        fun field(type: Class<*>) = fields.first { type.isAssignableFrom(it.type) }
        val modalField = field(InteractionModalCreate::class.java)
        val sentField = field(StoreApplicationInteractions.SentInteraction::class.java)
        val nonceField = fields.first { it.type == java.lang.Long.TYPE }
        val nextField = field(kotlin.jvm.functions.Function1::class.java)
        val errorField = field(kotlin.jvm.functions.Function0::class.java)
        val storeField = field(StoreApplicationInteractions::class.java)
        patcher.patch(
            invoke,
            InsteadHook { call ->
                val modal = modalField.get(call.thisObject) as InteractionModalCreate
                val answers = pending.remove(modal)
                    ?: return@InsteadHook XposedBridge.invokeOriginalMethod(call.method, call.thisObject, call.args)
                val sent = sentField.get(call.thisObject) as StoreApplicationInteractions.SentInteraction
                val nonce = nonceField.getLong(call.thisObject)
                val store = storeField.get(call.thisObject) as StoreApplicationInteractions
                val body = JSONObject()
                    .put("type", MODAL_SUBMIT)
                    .put("application_id", modal.a().id.toString())
                    .put("channel_id", sent.channelId.toString())
                    .put("session_id", StoreApplicationInteractions.`access$getSessionId$p`(store))
                    .put("nonce", nonce.toString())
                    .put(
                        "data",
                        JSONObject().put("id", modal.id.toString()).put("custom_id", modal.c()).put("components", answers),
                    )
                sent.guildId?.let { body.put("guild_id", it.toString()) }
                val onNext = nextField.get(call.thisObject)
                val onError = errorField.get(call.thisObject)
                Utils.threadPool.execute { send(body, nonce, onNext, onError) }
                null
            },
        )
    }

    private fun send(body: JSONObject, nonce: Long, onNext: Any, onError: Any) {
        val ok = try {
            val request = Http.Request.newDiscordRNRequest("/interactions", "POST")
            try {
                request.setRequestTimeout(15_000)
                request.setHeader("Content-Type", "application/json")
                request.executeWithBody(body.toString())
                val status = request.conn.responseCode
                if (status / 100 != 2) logger.warn("Form not sent: HTTP $status")
                status / 100 == 2
            } finally {
                request.close()
            }
        } catch (e: Throwable) {
            logger.warn("Could not send a form: $e")
            false
        }
        // By reflection: a Kotlin cast to a function type fails on Discord's renamed Kotlin runtime.
        if (ok) {
            onNext.javaClass.getMethod("invoke", Any::class.java).invoke(onNext, nonce.toString())
        } else {
            onError.javaClass.getMethod("invoke").invoke(onError)
        }
    }

    private companion object {
        const val MODAL_SUBMIT = 5
    }
}
