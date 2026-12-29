package com.junkfood.seal

import com.junkfood.seal.util.PlaylistEntry
import com.junkfood.seal.util.Thumbnail
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistEntryTest {
    @Test
    fun identifiesPhotoAudioAndVideoEntries() {
        assertEquals("Photo", PlaylistEntry(type = "image").mediaKind())
        assertEquals("Audio", PlaylistEntry(type = "audio").mediaKind())
        assertEquals("Video", PlaylistEntry(duration = 12.0).mediaKind())
        assertEquals("Photo", PlaylistEntry(ext = "webp").mediaKind())
        assertEquals(
            "Video",
            PlaylistEntry(videoCodec = "avc1", audioCodec = "none").mediaKind(),
        )
        assertEquals(
            "Audio",
            PlaylistEntry(videoCodec = "none", audioCodec = "aac").mediaKind(),
        )
    }

    @Test
    fun choosesUsableThumbnailAndKeepsFallback() {
        val entry =
            PlaylistEntry(
                thumbnail = "https://cdn.example/fallback.jpg",
                thumbnails =
                    listOf(
                        Thumbnail(""),
                        Thumbnail("https://cdn.example/preview.jpg"),
                    ),
            )
        assertEquals("https://cdn.example/preview.jpg", entry.thumbnailUrl())
        assertEquals(
            "https://cdn.example/fallback.jpg",
            PlaylistEntry(thumbnail = "https://cdn.example/fallback.jpg").thumbnailUrl(),
        )
    }
}
