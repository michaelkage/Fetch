package com.junkfood.seal

import com.junkfood.seal.util.PlaylistEntry
import com.junkfood.seal.util.Thumbnail
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistEntryTest {
    @Test
    fun identifiesPhotoAudioAndVideoEntries() {
        assertEquals("Photo", PlaylistEntry(type = "image").mediaKind())
        assertEquals("Photo", PlaylistEntry(mediaType = "photo").mediaKind())
        assertEquals("Video", PlaylistEntry(mediaType = "video").mediaKind())
        assertEquals("Audio", PlaylistEntry(type = "audio").mediaKind())
        assertEquals("Video", PlaylistEntry(duration = 12.0).mediaKind())
        assertEquals("Photo", PlaylistEntry(ext = "webp").mediaKind())
        assertEquals("Photo", PlaylistEntry(ext = "JPG").mediaKind())
        assertEquals("Video", PlaylistEntry(videoExt = "mp4").mediaKind())
        assertEquals("Media", PlaylistEntry(audioExt = "none", videoExt = "none").mediaKind())
        assertEquals(false, PlaylistEntry(audioExt = "none").hasSoundtrack())
        assertEquals(false, PlaylistEntry(formats = listOf(com.junkfood.seal.util.Format(acodec = ""))).hasSoundtrack())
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
    @Test
    fun identifiesVideoSoundtrackAvailability() {
        val videoWithAudio =
            PlaylistEntry(videoCodec = "avc1", audioCodec = "aac")
        assertEquals(true, videoWithAudio.hasSoundtrack())
        assertEquals("Video · soundtrack", videoWithAudio.mediaLabel())

        val silentVideo =
            PlaylistEntry(videoCodec = "avc1", audioCodec = "none")
        assertEquals(false, silentVideo.hasSoundtrack())
        assertEquals("Video", silentVideo.mediaLabel())

        val photoWithAudio =
            PlaylistEntry(mediaType = "image", audioCodec = "aac")
        assertEquals("Photo · soundtrack", photoWithAudio.mediaLabel())
        assertEquals(
            true,
            PlaylistEntry(formats = listOf(com.junkfood.seal.util.Format(acodec = "aac"))).hasSoundtrack(),
        )
        assertEquals(
            "Video · soundtrack",
            PlaylistEntry(
                formats = listOf(com.junkfood.seal.util.Format(vcodec = "avc1", acodec = "aac")),
            ).mediaLabel(),
        )
        assertEquals(
            true,
            PlaylistEntry(formats = listOf(com.junkfood.seal.util.Format(audioExt = "m4a"))).hasSoundtrack(),
        )
        assertEquals(
            "Video",
            PlaylistEntry(formats = listOf(com.junkfood.seal.util.Format(videoExt = "mp4"))).mediaKind(),
        )
    }

    @Test
    fun choosesLargestUsableIndividualThumbnail() {
        val entry =
            PlaylistEntry(
                thumbnails =
                    listOf(
                        Thumbnail("https://cdn.example/small.jpg", width = 120.0, height = 120.0),
                        Thumbnail("https://cdn.example/large.jpg", width = 1080.0, height = 1080.0),
                        Thumbnail("file:///private/cache.jpg", width = 4000.0, height = 4000.0),
                    ),
            )
        assertEquals("https://cdn.example/large.jpg", entry.thumbnailUrl())
    }

}
