package com.github.yutaplug.fixes.devicestatus

import com.discord.api.activity.ActivityPlatform
import com.discord.api.presence.ClientStatus
import com.discord.models.presence.Presence
import com.discord.utilities.presence.ActivityUtilsKt

/**
 * The devices someone is on, each with its status, in one number (two bits per kind), so that rows can compare them
 * without making objects. 0 is no device at all: offline, invisible, or not known.
 *
 * Discord counts Xbox and PlayStation as one device (`embedded`). Only a game's own platform tells which one it is,
 * and a game from a linked console account may come without any device, so games are looked at too.
 */
internal object Devices {
    const val COMPUTER = 0
    const val BROWSER = 1
    const val PHONE = 2
    const val XBOX = 3
    const val PLAYSTATION = 4

    /** A console without a game that says which one. */
    const val CONSOLE = 5
    const val VR = 6
    const val KINDS = 7

    const val NONE = 0
    const val ONLINE = 1
    const val IDLE = 2
    const val DND = 3

    /** The status on one kind of device, [NONE] when they aren't on it. */
    fun statusOn(devices: Int, kind: Int): Int = (devices ushr (kind * 2)) and 3

    fun with(devices: Int, kind: Int, status: Int): Int = devices or (status shl (kind * 2))

    fun codeOf(status: ClientStatus?): Int = when (status) {
        ClientStatus.ONLINE -> ONLINE
        ClientStatus.IDLE -> IDLE
        ClientStatus.DND -> DND
        else -> NONE
    }

    fun of(presence: Presence?, consoles: ConsoleStatuses): Int {
        val shown = codeOf(presence?.status)
        if (presence == null || shown == NONE) return 0
        val statuses = presence.clientStatuses
        var devices = 0
        var console = NONE
        if (statuses != null) {
            // ClientStatuses' getters: a() desktop, b() mobile, c() web.
            devices = with(devices, COMPUTER, codeOf(statuses.a()))
            devices = with(devices, BROWSER, codeOf(statuses.c()))
            devices = with(devices, PHONE, codeOf(statuses.b()))
            consoles.of(statuses)?.let {
                console = it.console
                devices = with(devices, VR, it.vr)
            }
        }
        val playedOn = consoleOf(presence)
        if (playedOn >= 0) {
            devices = with(devices, playedOn, if (console == NONE) shown else console)
        } else {
            devices = with(devices, CONSOLE, console)
        }
        return onlyOneAs(devices, shown)
    }

    /** With one device, its status is the person's own (your own one isn't kept per device). */
    fun onlyOneAs(devices: Int, shown: Int): Int {
        var only = -1
        var kind = 0
        while (kind < KINDS) {
            if (statusOn(devices, kind) != NONE) {
                if (only >= 0) return devices
                only = kind
            }
            kind++
        }
        return if (only < 0) 0 else with(0, only, shown)
    }

    /** The one device a status dot shows: the first with the status that's shown, or else the first. -1 for none. */
    fun main(devices: Int, shown: Int): Int {
        var first = -1
        var kind = 0
        while (kind < KINDS) {
            val status = statusOn(devices, kind)
            if (status == shown) return kind
            if (status != NONE && first < 0) first = kind
            kind++
        }
        return first
    }

    /** The console a game is played on, or -1. */
    private fun consoleOf(presence: Presence): Int {
        val activities = presence.activities ?: return -1
        var index = 0
        while (index < activities.size) {
            val activity = activities[index++] ?: continue
            if (ActivityUtilsKt.isXboxActivity(activity)) return XBOX
            val platform = activity.j()
            if (platform == ActivityPlatform.PS4 || platform == ActivityPlatform.PS5) return PLAYSTATION
        }
        return -1
    }
}
