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
    fun recoversIndividualStreamsFromRequestedDownloadMetadataWhenFormatsAreMissing() {
        val entry =
            PlaylistEntry(
                type = "video",
                requestedDownloads =
                    listOf(
                        com.junkfood.seal.util.RequestedDownload(
                            formatId = "selected-1080",
                            formatNote = "1080p",
                            ext = "mp4",
                            url = "https://cdn.example/selected.mp4",
                            vcodec = "avc1",
                            acodec = "aac",
                            width = 1920.0,
                            height = 1080.0,
                            tbr = 3600.0,
                        ),
                    ),
            )
        val candidate = entry.mediaCandidates().single()
        assertEquals("selected-1080", candidate.formatId)
        assertEquals(1080.0, candidate.height)
        assertEquals(true, candidate.hasAudio)
    }

    @Test
    fun mergesRequestedFormatsAndDeduplicatesRepeatedStreamUrls() {
        val entry =
            PlaylistEntry(
                type = "video",
                formats = listOf(
                    com.junkfood.seal.util.Format(
                        formatId = "base",
                        url = "https://cdn.example/shared.mp4",
                        vcodec = "avc1",
                    ),
                ),
                requestedFormats = listOf(
                    com.junkfood.seal.util.Format(
                        formatId = "requested",
                        url = "https://cdn.example/shared.mp4",
                        vcodec = "avc1",
                        acodec = "aac",
                        width = 1920.0,
                        height = 1080.0,
                        tbr = 3200.0,
                    ),
                    com.junkfood.seal.util.Format(
                        formatId = "audio",
                        url = "https://cdn.example/audio.m4a",
                        acodec = "aac",
                    ),
                ),
            )
        assertEquals(2, entry.mediaCandidates().size)
        val merged = entry.mediaCandidates().first()
        assertEquals("requested", merged.formatId)
        assertEquals(1920.0, merged.width)
        assertEquals(1080.0, merged.height)
        assertEquals(true, merged.hasAudio)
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

    @Test
    fun exposesDirectMediaStreamsAndPreservesStreamMetadata() {
        val entry =
            PlaylistEntry(
                type = "video",
                url = "https://www.instagram.com/p/example/",
                formats =
                    listOf(
                        com.junkfood.seal.util.Format(
                            formatId = "video-720",
                            ext = "mp4",
                            url = "https://cdn.example/video.mp4?token=secret",
                            vcodec = "avc1",
                            acodec = "aac",
                            width = 1280.0,
                            height = 720.0,
                            tbr = 1800.0,
                        ),
                        com.junkfood.seal.util.Format(
                            formatId = "audio-only",
                            ext = "m4a",
                            url = "https://cdn.example/audio.m4a",
                            vcodec = "none",
                            acodec = "aac",
                            abr = 128.0,
                        ),
                    ),
            )
        val candidates = entry.mediaCandidates()
        assertEquals(2, candidates.size)
        assertEquals("Video", candidates[0].mediaKind)
        assertEquals(true, candidates[0].hasAudio)
        assertEquals(1280.0, candidates[0].width)
        assertEquals("Audio", candidates[1].mediaKind)
        assertEquals("audio-only", candidates[1].formatId)
        assertEquals("Video · soundtrack · 720p · 2 direct streams", entry.mediaLabel())
    }

    @Test
    fun keepsDirectEntryDimensionsAndFileMetadataForThePicker() {
        val entry =
            PlaylistEntry(
                type = "video",
                url = "https://cdn.example/reel.mp4",
                ext = "mp4",
                formatId = "reel-1080",
                formatNote = "1080p",
                width = 1920.0,
                height = 1080.0,
                tbr = 4200.0,
                fileSizeApprox = 8_000_000.0,
            )
        val candidate = entry.mediaCandidates().single()
        assertEquals("reel-1080", candidate.formatId)
        assertEquals("1080p", candidate.formatNote)
        assertEquals(1920.0, candidate.width)
        assertEquals(1080.0, candidate.height)
        assertEquals(8_000_000.0, candidate.fileSizeBytes)
        assertEquals("Video · 1080p", entry.mediaLabel())
    }

    @Test
    fun rejectsCredentialBearingAndNonHttpDirectStreamUrls() {
        val entry =
            PlaylistEntry(
                type = "image",
                url = "https://user:pass@cdn.example/photo.jpg",
                formats = listOf(
                    com.junkfood.seal.util.Format(
                        url = "file:///private/photo.jpg",
                        ext = "jpg",
                    ),
                ),
            )
        assertEquals(0, entry.mediaCandidates().size)
    }

    @Test
    fun recognizesDirectPhotoEntriesButNotPostPageUrls() {
        val photo =
            PlaylistEntry(
                type = "image",
                url = "https://cdn.example/photo.webp?width=1080",
                ext = "webp",
            )
        assertEquals(1, photo.mediaCandidates().size)
        assertEquals("Photo", photo.mediaCandidates().single().mediaKind)

        val post =
            PlaylistEntry(
                type = "video",
                url = "https://www.facebook.com/reel/123456/",
            )
        assertEquals(0, post.mediaCandidates().size)
    }

}
