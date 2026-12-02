package com.github.yutaplug.fixes.accounts

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.screenrefresh.RefreshLog
import org.json.JSONArray
import org.json.JSONObject

/**
 * Moving the account switcher's accounts to another device or install: export writes them (with their login
 * tokens) to a file in Downloads, import reads such a file back. Imported accounts are checked with Discord first,
 * so only ones that still log in are added, with their current names and avatars.
 */
internal object AccountsTransfer {
    private val logger = Logger("Fixes/AccountSwitcher")

    private const val FORMAT = "FixesAccounts"
    private const val FORMAT_VERSION = 1
    private const val PICK_KEY = "Fixes.AccountSwitcher.Import"

    private var picker: ActivityResultLauncher<String>? = null

    fun export(context: Context) {
        val activity = activityOf(context) ?: return
        val accounts = SavedAccounts.all()
        if (accounts.isEmpty()) {
            Utils.showToast("There are no saved accounts to export")
            return
        }
        val count = if (accounts.size == 1) "your saved account" else "your ${accounts.size} saved accounts"
        val dialog = ConfirmDialog()
        dialog.setTitle("Export accounts?")
            .setDescription(
                "The file holds the login tokens of $count. Anyone who gets it can log in to them, without a " +
                    "password or 2FA. Don't send it to anyone, and delete it once you've imported it. It's saved " +
                    "to Downloads.",
            )
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                write(context.applicationContext, accounts)
            }
            .show(activity.supportFragmentManager, "FixesExportAccounts")
    }

    private fun write(context: Context, accounts: List<SavedAccount>) {
        Utils.threadPool.execute {
            val list = JSONArray()
            for (account in accounts) list.put(account.toJson())
            val file = JSONObject()
                .put("format", FORMAT)
                .put("version", FORMAT_VERSION)
                .put("accounts", list)
            val message = try {
                val name = RefreshLog.saveToDownloads(context, file.toString(2), "discord-accounts", "json", "application/json")
                "Saved to Downloads/$name"
            } catch (e: Throwable) {
                logger.error("Couldn't export the accounts", e)
                "Couldn't save the file: ${e.message ?: e.javaClass.simpleName}"
            }
            Utils.mainThread.post { Utils.showToast(message, true) }
        }
    }

    /** Opens the system's file picker through the activity's result registry, then imports the picked file. */
    fun import(context: Context) {
        val activity = activityOf(context) ?: return
        picker?.unregister()
        val registry = activity.activityResultRegistry
        var self: ActivityResultLauncher<String>? = null
        val launcher = registry.register(PICK_KEY, ActivityResultContracts.GetContent()) { uri ->
            self?.unregister()
            if (uri != null) read(activity.applicationContext, uri)
        }
        self = launcher
        picker = launcher
        try {
            launcher.launch("*/*")
        } catch (_: ActivityNotFoundException) {
            launcher.unregister()
            Utils.showToast("No files app available")
        }
    }

    private fun read(context: Context, uri: Uri) {
        Utils.showToast("Importing accounts...")
        Utils.threadPool.execute {
            val message = try {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: throw IllegalStateException("the file couldn't be opened")
                importTokens(tokensIn(text))
            } catch (e: Throwable) {
                logger.error("Couldn't import the accounts", e)
                "Couldn't import the accounts: ${e.message ?: e.javaClass.simpleName}"
            }
            Utils.mainThread.post { Utils.showToast(message, true) }
        }
    }

    /** The tokens in an export: `{"accounts": [{"token": ...}, ...]}`, or just the list. */
    private fun tokensIn(text: String): List<String> {
        val trimmed = text.trim()
        val list = if (trimmed.startsWith("[")) {
            JSONArray(trimmed)
        } else {
            JSONObject(trimmed).optJSONArray("accounts") ?: throw IllegalArgumentException("it isn't an accounts file")
        }
        val tokens = ArrayList<String>()
        var i = 0
        while (i < list.length()) {
            val token = list.optJSONObject(i++)?.optString("token") ?: continue
            if (token.isNotEmpty() && token !in tokens) tokens.add(token)
        }
        if (tokens.isEmpty()) throw IllegalArgumentException("it has no accounts in it")
        return tokens
    }

    /** Saves each token's account, as Discord says it is now. Blocking. Returns what to tell the user. */
    private fun importTokens(tokens: List<String>): String {
        var added = 0
        var failed = 0
        for (token in tokens) {
            val user = SavedAccounts.me(token)
            val id = user?.optString("id")?.toLongOrNull()
            if (user == null || id == null) {
                failed++
                continue
            }
            SavedAccounts.save(
                SavedAccount(
                    id,
                    user.optString("username"),
                    user.optString("global_name").takeIf { !user.isNull("global_name") },
                    user.optString("avatar").takeIf { !user.isNull("avatar") },
                    token,
                ),
            )
            added++
        }
        val imported = if (added == 1) "Imported 1 account" else "Imported $added accounts"
        return when {
            failed == 0 -> imported
            added == 0 -> "None of the accounts could log in: they were logged out, or there's no connection"
            else -> "$imported. $failed couldn't log in: they were logged out, or there's no connection"
        }
    }

    private fun activityOf(context: Context): FragmentActivity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is FragmentActivity) return current
            current = current.baseContext
        }
        val front = OpenActivities.front() as? FragmentActivity
        if (front == null) Utils.showToast("Couldn't open that here")
        return front
    }
}
