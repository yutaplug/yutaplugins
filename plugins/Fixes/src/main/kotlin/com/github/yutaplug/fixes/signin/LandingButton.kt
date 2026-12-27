package com.github.yutaplug.fixes.signin

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import com.aliucord.Utils

/** Adds buttons to the login screen (`WidgetAuthLanding`), under its own ones. */
internal object LandingButton {
    /** Adds a copy of [root]'s Log In button right under it, unless one with this [id] is there already. */
    fun add(root: View, id: Int, label: String, click: () -> Unit) {
        if (root.findViewById<View>(id) != null) return
        val loginId = Utils.getResId("auth_landing_login", "id")
        val login = root.findViewById<View>(loginId) ?: return
        val container = login.parent as? ViewGroup ?: return
        val template = LayoutInflater.from(root.context)
            .inflate(Utils.getResId("widget_auth_landing", "layout"), null) as ViewGroup
        val button = template.findViewById<Button>(loginId) ?: return
        (button.parent as ViewGroup).removeView(button)
        button.id = id
        button.text = label
        button.setOnClickListener { click() }
        container.addView(button, container.indexOfChild(login) + 1, login.layoutParams)
    }
}
