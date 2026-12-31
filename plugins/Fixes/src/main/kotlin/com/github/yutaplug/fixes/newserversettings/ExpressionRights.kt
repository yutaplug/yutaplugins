package com.github.yutaplug.fixes.newserversettings

import com.discord.stores.StoreStream

/**
 * What you may do with a server's emojis, stickers and sounds. Discord split its old permission in two: Create Expressions
 * (which 126.21 doesn't know) adds new ones and changes your own, Manage Expressions changes everyone's.
 */
internal class ExpressionRights(permissions: Long?, private val me: Long) {
    private val given = permissions ?: 0L

    /** An admin's permissions here are only the ones 126.21 knows, so they have to be told by Administrator. */
    private val isAdmin = given and ADMINISTRATOR != 0L
    val canCreate = isAdmin || given and CREATE != 0L
    val canManage = isAdmin || given and MANAGE != 0L

    /** 126.21, and Discord's server for apps as old as it, take these people for ones without any permission. */
    val onlyOwn = canCreate && !canManage

    fun canChange(authorId: Long) = canManage || (canCreate && authorId == me)

    companion object {
        private const val ADMINISTRATOR = 1L shl 3
        private const val MANAGE = 1L shl 30
        private const val CREATE = 1L shl 43

        fun of(guildId: Long) =
            ExpressionRights(StoreStream.getPermissions().guildPermissions[guildId], StoreStream.getUsers().me.id)
    }
}
