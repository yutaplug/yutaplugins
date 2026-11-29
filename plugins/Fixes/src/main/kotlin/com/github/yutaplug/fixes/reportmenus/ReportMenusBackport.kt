package com.github.yutaplug.fixes.reportmenus

import android.content.Context
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.InsteadHook
import com.aliucord.patcher.PreHook
import com.discord.api.report.NodeElementResult
import com.discord.api.report.ReportNodeBottomButton
import com.discord.api.report.ReportNodeChild
import com.discord.api.report.ReportSubmissionBody
import com.discord.utilities.rest.RestAPI
import com.discord.views.LoadingButton
import com.discord.widgets.mobile_reports.MobileReportsViewModel
import com.discord.widgets.mobile_reports.ReportsFeatureFlag
import com.discord.widgets.mobile_reports.ReportsMenuNode
import com.github.yutaplug.fixes.Fix
import rx.Observable
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * 126.21 reports messages with the old "Report Message" form. Its in-app report screen (behind an experiment, and used
 * for stages, events and directory servers) can't load Discord's current menus. This turns that screen on for
 * messages, loads the current menus ([CurrentReportMenu]), shows the questions 126.21 doesn't know
 * ([ReportQuestions]) and sends their answers with the report, as newer Discord does.
 */
internal class ReportMenusBackport :
    Fix(
        "ReportForm",
        "Report menus",
        "Reports messages with Discord's current report categories and questions instead of the old report form.",
    ) {
    /** Screens showing [ReportQuestions] (kept on the view as a tag, so nothing here holds the screen). */
    private val screens = WeakHashMap<ReportsMenuNode, Boolean>()

    /** What the Submit being handled adds to the report. */
    private var extra: Map<String, Any>? = null

    private val selections = MobileReportsViewModel.CheckboxElement::class.java.getDeclaredField("selections").apply { isAccessible = true }
    private val bodyElements = ReportSubmissionBody::class.java.getDeclaredField("elements").apply { isAccessible = true }

    override fun start(context: Context) {
        patcher.patch(ReportsFeatureFlag.Companion::class.java.getDeclaredMethod("isEnabled"), PreHook { it.result = true })
        patcher.patch(
            RestAPI::class.java.getDeclaredMethod("getReportMenu", String::class.java),
            // The screen subscribes to it on a background thread.
            InsteadHook { call -> Observable.D { CurrentReportMenu.load(call.args[0] as String) } },
        )
        val setup = ReportsMenuNode::class.java.getDeclaredMethod("setup", MobileReportsViewModel.NodeState::class.java)
        patcher.patch(setup, PreHook { call -> shareTicks(call.thisObject as ReportsMenuNode, call.args[0] as MobileReportsViewModel.NodeState) })
        patcher.patch(setup, Hook { call -> afterSetup(call.thisObject as ReportsMenuNode, call.args[0] as MobileReportsViewModel.NodeState) })

        // A checkbox was ticked or unticked: going on may be allowed now. The listener's screen is found by type.
        val ticked = Class.forName("com.discord.widgets.mobile_reports.ReportsMenuNode\$setupCheckbox\$\$inlined\$forEach\$lambda\$1")
        val screenField = ticked.declaredFields.first { it.type == ReportsMenuNode::class.java }.apply { isAccessible = true }
        for (method in ticked.declaredMethods) {
            if (method.name == "call" && !method.isBridge) {
                patcher.patch(method, Hook { call -> updateButton(screenField.get(call.thisObject) as ReportsMenuNode) })
            }
        }

        patcher.patch(
            MobileReportsViewModel::class.java.getDeclaredMethod("handleNext", ReportNodeChild::class.java, NodeElementResult::class.java),
            PreHook { call ->
                val state = menu(call.thisObject as MobileReportsViewModel)?.let { CurrentReportMenu.stateOf(it.menu) } ?: return@PreHook
                // An auto-submit node's report goes in the background: newer Discord stays on that node.
                if (state.autoSending && (call.args[0] as ReportNodeChild).b() == state.successNode) {
                    state.autoSending = false
                    call.result = null
                }
            },
        )
        val submit = MobileReportsViewModel::class.java.getDeclaredMethod("handleSubmit")
        patcher.patch(submit, PreHook { call -> extra = answers(call.thisObject as MobileReportsViewModel) })
        patcher.patch(submit, Hook { extra = null })
        patcher.patch(
            RestAPI::class.java.getDeclaredMethod("submitReport", String::class.java, ReportSubmissionBody::class.java),
            PreHook { call -> addAnswers(call.args[1] as ReportSubmissionBody) },
        )
    }

    override fun stop(context: Context) {
        val open = ArrayList(screens.keys)
        screens.clear()
        Utils.mainThread.post {
            for (screen in open) {
                questions(screen)?.remove()
                screen.setTag(tagKey(), null)
            }
        }
        CurrentReportMenu.forget()
        extra = null
    }

    private fun tagKey() = Utils.getResId("mobile_reports_node_child_list", "id")

    private fun questions(screen: ReportsMenuNode) = screen.getTag(tagKey()) as? ReportQuestions

    /**
     * 126.21 starts a new, empty checkbox selection each time a node is set up again (as when submitting), while the
     * checkboxes still write to the old one. Each node keeps one selection instead, starting with the boxes newer
     * Discord ticks at first.
     */
    private fun shareTicks(screen: ReportsMenuNode, next: MobileReportsViewModel.NodeState) {
        val box = next.checkboxElement ?: return
        val before = screen.viewState
        val beforeBox = before?.checkboxElement
        if (beforeBox != null && before.node.e() == next.node.e()) {
            if (beforeBox.selections !== box.selections) selections.set(box, beforeBox.selections)
            return
        }
        val rows = CurrentReportMenu.stateOf(next.node)?.question(next.node.e(), "checkbox")?.optJSONArray("data") ?: return
        var index = 0
        while (index < rows.length()) {
            val row = rows.optJSONArray(index++) ?: continue
            if (!row.optBoolean(3)) continue
            val key = row.optString(0)
            box.data.firstOrNull { it.a() == key }?.let { box.selections.add(it) }
        }
    }

    private fun afterSetup(screen: ReportsMenuNode, node: MobileReportsViewModel.NodeState) {
        val state = CurrentReportMenu.stateOf(node.node) ?: return
        val id = node.node.e()
        state.onScreen = WeakReference(screen)
        val shown = questions(screen)
        if (shown?.nodeId != id) {
            shown?.remove()
            screen.setTag(tagKey(), ReportQuestions(screen, state, id) { updateButton(screen) })
            screens[screen] = true
        }
        updateButton(screen)
        // Newer Discord sends an auto-submit node's report as soon as it's shown, once.
        val auto = state.node(id)?.optBoolean("is_auto_submit") == true
        if (auto && node.submitState is MobileReportsViewModel.SubmitState.None && state.autoSent.add(id)) {
            screen.post {
                state.autoPressing = true
                try {
                    screen.handleSubmit?.let { it.javaClass.getMethod("invoke").invoke(it) }
                } catch (e: Throwable) {
                    logger.error("Could not send an automatic report", e)
                } finally {
                    state.autoPressing = false
                }
            }
        }
    }

    /** Newer Discord greys out Next and Submit until the node's questions are answered. */
    private fun updateButton(screen: ReportsMenuNode) {
        val node = screen.viewState ?: return
        val type = node.bottomButton
        if (type !is ReportNodeBottomButton.Next && type !is ReportNodeBottomButton.Submit) return
        val shown = questions(screen) ?: return
        val ticked = node.checkboxElement?.selections?.map { it.a() }
        val loading = node.submitState is MobileReportsViewModel.SubmitState.Loading
        screen.findViewById<LoadingButton>(Utils.getResId("report_node_bottom_button", "id"))?.isEnabled = !loading && shown.answered(ticked)
    }

    /**
     * 126.21 sends the checkboxes of the nodes it went through. Newer Discord also sends the checkboxes of the node
     * Submit is pressed on, and the other answers, all under `elements` by question name.
     */
    private fun answers(model: MobileReportsViewModel): Map<String, Any>? {
        val menu = menu(model) ?: return null
        if (menu.submitState is MobileReportsViewModel.SubmitState.Loading) return null
        val state = CurrentReportMenu.stateOf(menu.menu) ?: return null
        state.autoSending = state.autoPressing
        state.autoPressing = false
        val out = LinkedHashMap<String, Any>()
        for (step in menu.history) state.answers[step.c().e()]?.let { out.putAll(it) }
        val here = menu.nodeNavigationType.node.e()
        state.answers[here]?.let { out.putAll(it) }
        val node = state.onScreen?.get()?.viewState
        val box = node?.checkboxElement
        if (box != null && node.node.e() == here) out[box.name] = box.selections.map { it.a() }
        return out
    }

    /** A radio group's answer goes as one value, as newer Discord sends it; checkboxes as lists of keys. */
    private fun addAnswers(body: ReportSubmissionBody) {
        val more = extra
        if (more.isNullOrEmpty()) return
        val all = LinkedHashMap<String, Any?>()
        (bodyElements.get(body) as? Map<*, *>)?.forEach { (key, value) -> if (key is String) all[key] = value }
        all.putAll(more)
        bodyElements.set(body, all)
    }

    private fun menu(model: MobileReportsViewModel): MobileReportsViewModel.ViewState.Menu? = try {
        MobileReportsViewModel.`access$getViewState$p`(model) as? MobileReportsViewModel.ViewState.Menu
    } catch (e: Throwable) {
        logger.error("Could not read the report screen", e)
        null
    }
}
