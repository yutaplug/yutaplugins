package com.github.yutaplug.fixes.datasaver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PictureKindTest {
    private fun cdn(path: String) = PictureKind.of("cdn.discordapp.com", path)

    @Test
    fun tellsPicturesApartByTheirAddress() {
        assertEquals(PictureKind.AVATAR, cdn("/avatars/1/a.webp"))
        assertEquals(PictureKind.AVATAR, cdn("/embed/avatars/0.png"))
        assertEquals(PictureKind.AVATAR, cdn("/guilds/1/users/2/avatars/a.webp"))
        assertEquals(PictureKind.AVATAR, cdn("/channel-icons/1/a.webp"))
        assertEquals(PictureKind.SERVER_ICON, cdn("/icons/1/a.webp"))
        assertEquals(PictureKind.EXPRESSION, cdn("/emojis/1.webp"))
        assertEquals(PictureKind.EXPRESSION, cdn("/stickers/1.png"))
        assertEquals(PictureKind.OTHER, cdn("/banners/1/a.webp"))
        assertEquals(PictureKind.OTHER, cdn("/guilds/1/users/2/banners/a.webp"))
    }

    @Test
    fun knowsWhatIsInMessages() {
        assertEquals(PictureKind.CHAT, cdn("/attachments/1/2/a.png"))
        assertEquals(PictureKind.CHAT, PictureKind.of("media.discordapp.net", "/attachments/1/2/a.png"))
        assertEquals(PictureKind.CHAT, PictureKind.of("images-ext-1.discordapp.net", "/external/x/https/a.com/b.png"))
    }

    @Test
    fun leavesOtherSitesAlone() {
        assertNull(PictureKind.of("media.tenor.co", "/attachments/a.gif"))
        assertNull(PictureKind.of("images-ext-1.example.com", "/external/a.png"))
        assertNull(PictureKind.of(null, null))
    }
}
