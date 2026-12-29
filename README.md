# Fetch

Fetch is an Android media downloader built around **yt-dlp** and the youtubedl-android runtime. Paste a link or share it to Fetch; it inspects the media and uses the formats and download options the source makes available.

## What it does

- Downloads supported video and audio sources through yt-dlp's extractor engine.
- Uses yt-dlp for YouTube, TikTok, Instagram, Facebook, Pinterest and its wider supported-site catalogue. Public Snapchat Spotlight and shared `/t/` links also have a native page-data fallback, with yt-dlp as a fallback when Snapchat changes its page format. Site support can change when services change their pages.
- Detects TikTok photo-mode links (`/@user/photo/<id>`), resolves the ordered photos and available background soundtrack, and opens a selectable list. Selected photos are saved in a `Photos` folder under the configured video directory; soundtrack audio is saved in the configured audio directory.
- Expands TikTok `vm.tiktok.com`, `vt.tiktok.com` and `/t/` share links before checking whether the destination is a photo carousel.
- Inspects Instagram, Facebook and Pinterest links through the playlist-aware path, exposing multi-item posts in the selection screen and queueing detected entries individually in preset mode. Collection rows use the best available thumbnail, identify photos/audio/video when extractor metadata provides enough information, and preserve the source order regardless of selection tap order. Single-video results reuse their fetched metadata; failed inspection falls back to the normal queue.
- Supports format selection, audio extraction, playlists, subtitles, metadata, thumbnails, SponsorBlock, aria2c and concurrent fragments where the source supports them.
- Keeps yt-dlp and native direct-media partial downloads resumable when the source supports HTTP Range requests, retries transient file and fragment failures, and uses exact download-archive entries to avoid duplicate downloads when archive tracking is enabled. It performs one automatic yt-dlp refresh plus one retry when an error looks like an outdated extractor.
- Shows download progress, speed, thumbnails, queue state and cancellation controls. Notifications remain available while Fetch downloads in the background.
- Keeps a download queue and restores unfinished tasks after process recreation.

## Platform coverage

Fetch does not maintain a short, hardcoded allow-list. A small platform router recognizes common social hosts so the app can apply the right extra handling, while normal media URLs—including unknown hosts—still go to yt-dlp's supported-site catalogue or generic web extractor.

Known upstream extractors include YouTube, TikTok, Instagram, Facebook, Pinterest and Snapchat Spotlight. Snapchat Spotlight has had recent upstream extraction regressions, so Fetch includes a native fallback for public Spotlight and shared Snap links. Snapchat Stories, private Snaps, private accounts and friends-only content are not supported. No extractor can guarantee access to content that is DRM-protected, login-gated, region-restricted, expired or otherwise inaccessible to the account/device.

For login-protected posts, use the cookie settings in Fetch only for accounts and content you are authorized to access. Never share exported cookies.

## TikTok photo posts

TikTok photo-mode posts are not ordinary video downloads. Fetch resolves the public post page's embedded post data, then exposes each image and the soundtrack (when TikTok provides one) as separate selectable items. Image and audio downloads use the same queue, progress notification and cancellation flow as other tasks.

If TikTok changes the page data format, blocks the request, or requires a session that Fetch does not have, the picker reports the problem rather than returning an empty or misleading download.

## Build

The project is an Android/Kotlin application using Jetpack Compose.

```bash
./gradlew testGenericReleaseUnitTest buildGenericRelease
```

GitHub Actions runs unit tests and builds the generic release APKs on pushes to `main`. To publish an installable update, push a version tag such as `v2.0.0`; the release workflow signs the APKs and publishes them with SHA-256 checksums to GitHub Releases. Manual runs build downloadable workflow artifacts but do not publish a release.

Configure these repository Actions secrets before creating a release tag:

- `SIGNING_KEY`: Base64-encoded Android release keystore file.
- `ALIAS`: Key alias inside that keystore.
- `KEY_STORE_PASSWORD`: Keystore password.
- `KEY_PASSWORD`: Key password.

Keep the same keystore for every release. Changing signing keys prevents Android from installing an update over an existing Fetch installation. The in-app updater reads the latest published GitHub Release, selects a matching ABI APK with a universal fallback, resumes interrupted APK downloads when the server supports HTTP Range requests, and checks package ID, version and signing certificate before opening Android's installer. Tag-based publishing is required for update delivery.

## Engine references

- [yt-dlp supported sites](https://github.com/yt-dlp/yt-dlp/blob/master/supportedsites.md)
- [yt-dlp project](https://github.com/yt-dlp/yt-dlp)
- [youtubedl-android](https://github.com/yausername/youtubedl_android)

## License

Fetch is distributed under the repository's GPL-3.0 license. See [LICENSE](LICENSE) for the full terms and retained upstream notices.
