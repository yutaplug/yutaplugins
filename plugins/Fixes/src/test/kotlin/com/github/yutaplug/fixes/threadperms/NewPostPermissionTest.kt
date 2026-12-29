package com.github.yutaplug.fixes.threadperms

import org.junit.Assert.assertEquals
import org.junit.Test

class NewPostPermissionTest {
    private val view = 1L shl 10
    private val send = 1L shl 11
    private val attach = 1L shl 15
    private val inThreads = 1L shl 38

    @Test
    fun `a post can be made where answers aren't allowed`() {
        assertEquals(view or send or attach or inThreads, NewPostPermission.forPost(view or send or attach))
    }

    @Test
    fun `no post can be made where only answers are allowed`() {
        assertEquals(view or attach, NewPostPermission.forPost(view or attach or inThreads))
    }

    @Test
    fun `nothing changes when both or neither are allowed`() {
        assertEquals(view or send or inThreads, NewPostPermission.forPost(view or send or inThreads))
        assertEquals(view, NewPostPermission.forPost(view))
    }
}
