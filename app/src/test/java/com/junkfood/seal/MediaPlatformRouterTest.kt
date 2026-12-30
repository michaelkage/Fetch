package com.junkfood.seal

import com.junkfood.seal.util.MediaPlatformRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPlatformRouterTest {
    @Test
    fun identifiesSupportedSocialHostsAndShortLinks() {
        assertEquals(MediaPlatformRouter.Platform.YOUTUBE, MediaPlatformRouter.identify("https://youtu.be/abc123"))
        assertEquals(MediaPlatformRouter.Platform.TIKTOK, MediaPlatformRouter.identify("https://vm.tiktok.com/ZM123/"))
        assertEquals(MediaPlatformRouter.Platform.SNAPCHAT, MediaPlatformRouter.identify("https://www.snapchat.com/spotlight/abc"))
        assertEquals(MediaPlatformRouter.Platform.INSTAGRAM, MediaPlatformRouter.identify("https://m.instagram.com/p/abc/"))
        assertEquals(MediaPlatformRouter.Platform.FACEBOOK, MediaPlatformRouter.identify("https://fb.watch/abc/"))
        assertEquals(MediaPlatformRouter.Platform.PINTEREST, MediaPlatformRouter.identify("https://pin.it/abc"))
        assertEquals(MediaPlatformRouter.Platform.OTHER, MediaPlatformRouter.identify("https://example.com/video"))
        assertEquals(MediaPlatformRouter.Platform.OTHER, MediaPlatformRouter.identify("https://instagram.com.evil.example/p/abc"))
        assertEquals(MediaPlatformRouter.Platform.OTHER, MediaPlatformRouter.identify("https://facebook.com.attacker.invalid/reel/123"))
    }

    @Test
    fun onlyCollectionCapableSocialPlatformsUseCollectionInspection() {
        assertTrue(MediaPlatformRouter.shouldInspectCollections("https://www.instagram.com/p/abc/"))
        assertTrue(MediaPlatformRouter.shouldInspectCollections("https://www.facebook.com/share/v/abc/"))
        assertTrue(MediaPlatformRouter.shouldInspectCollections("https://www.pinterest.com/pin/123/"))
        assertFalse(MediaPlatformRouter.shouldInspectCollections("https://youtu.be/abc123"))
        assertFalse(MediaPlatformRouter.shouldInspectCollections("https://vm.tiktok.com/ZM123/"))
        assertFalse(MediaPlatformRouter.shouldInspectCollections("https://www.snapchat.com/spotlight/abc"))
        assertFalse(MediaPlatformRouter.shouldInspectCollections("https://example.com/video"))
        assertFalse(MediaPlatformRouter.shouldInspectCollections("https://instagram.com.evil.example/p/abc"))
    }
}
