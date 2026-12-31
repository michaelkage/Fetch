# Fetch

Fetch is an Android media downloader built around **yt-dlp** and the youtubedl-android runtime. Paste a link or share it to Fetch; it inspects the media and uses the formats and download options the source makes available.

## What it does

- Downloads supported video and audio sources through yt-dlp's extractor engine.
- Uses yt-dlp for YouTube, TikTok, Instagram, Facebook, Pinterest and its wider supported-site catalogue. Public Snapchat Spotlight and shared `/t/` links also have a native page-data fallback, with yt-dlp as a fallback when Snapchat changes its page format. Site support can change when services change their pages.
- Detects TikTok photo-mode links (`/@user/photo/<id>`), resolves the ordered photos and available background soundtrack, and opens a selectable list. Selected photos are saved in a `Photos` folder under the configured video directory; soundtrack audio is saved in the configured audio directory.
- Expands TikTok `vm.tiktok.com`, `vt.tiktok.com` and `/t/` share links before checking whether the destination is a photo carousel.
- Inspects Instagram, Facebook and Pinterest collections with full per-entry extraction instead of yt-dlp's flat playlist mode, exposing richer individual thumbnails and photo/audio/video metadata in the picker. Stream discovery merges ordinary formats, requested formats and requested-download metadata, so individual items remain selectable when an extractor returns partial format data. Candidates retain format ID, resolution, bitrate, file-size and format-note details where provided, and duplicate stream URLs are removed. The picker identifies HTTP(S) streams and audio-only alternatives, rejects credential-bearing and non-HTTP stream URLs, shows stream counts without exposing signed URLs, and choosing the Audio preset extracts a selected video's soundtrack. Selected entries preserve source order regardless of tap order. Single-video results reuse fetched metadata; failed inspection falls back to the normal queue. Actual item coverage and soundtrack metadata still depend on each platform's extractor.
- Runs up to three queued download tasks concurrently, while bounding native direct-media transfers separately. Supports format selection, audio extraction, playlists, subtitles, metadata, thumbnails, SponsorBlock, aria2c and concurrent fragments where the source supports them.
- Keeps yt-dlp and native direct-media partial downloads resumable when the source supports HTTP Range requests, validates resume offsets, byte-range bounds, partial response lengths and the server-reported full file size, verifies server-provided SHA-512, SHA-256 or MD5 digests on complete native-media responses, and reports whether interrupted files are empty, resumable, complete, oversized or missing a known total; it stores strong ETag or Last-Modified validators beside native partials and sends If-Range when resuming (servers without validators retain byte-range-only protection), limits native transfers to four at a time, retries transient network failures automatically, and restarts stale partials when a server rejects a range. Direct-media files use stable source-derived identities to prevent repeat downloads and can recover partials created by earlier Fetch versions. yt-dlp uses exact download-archive entries to avoid duplicates when archive tracking is enabled. It performs one automatic yt-dlp refresh plus one retry when an error looks like an outdated extractor.
- Shows download progress, speed, thumbnails, queue state and cancellation controls. Notifications remain available while Fetch downloads in the background.
- Includes a dedicated Recovery filter with a recovery history, attempt counts, live retry progress and analytics for retry attempts, recovered downloads, failures and integrity warnings. Retry all includes only failures identified as temporary network/server interruptions; login, unsupported-link and unavailable-content failures are held for manual attention. Individual retries remain available. Recent recovery events and the last 25 completed tasks with recovery history survive queue backup restoration.
- Keeps a download queue and restores unfinished tasks after process recreation.

## Platform coverage

Fetch does not maintain a short, hardcoded allow-list. A small platform router recognizes common social hosts so the app can apply the right extra handling, while normal media URLs—including unknown hosts—still go to yt-dlp's supported-site catalogue or generic web extractor.

Known upstream extractors include YouTube, TikTok, Instagram, Facebook, Pinterest and Snapchat Spotlight. Snapchat Spotlight has had recent upstream extraction regressions, so Fetch includes a native fallback for public Spotlight and shared Snap links. Snapchat Stories, private Snaps, private accounts and friends-only content are not supported. No extractor can guarantee access to content that is DRM-protected, login-gated, region-restricted, expired or otherwise inaccessible to the account/device.

For login-protected posts, use the cookie settings in Fetch only for accounts and content you are authorized to access. Fetch checks cookie expiry and recognised platform login-cookie markers without exposing values, and can send a short authenticated-page probe for one platform or all platforms at once. It identifies which platforms need a cookie refresh, distinguishes likely valid sessions, login redirects/forms, verification challenges, missing cookies and inconclusive responses, automatically probes all recognised platform sessions when cookie data loads, highlights only sessions that actually require sign-in, and provides a direct refresh action for each affected platform. Rate limits and server errors are not misreported as expired logins. Challenge responses advise completing verification in the normal site before regenerating cookies. A recognised marker or successful probe is not a guarantee that every post is accessible. Never share exported cookies.

## TikTok photo posts

TikTok photo-mode posts are not ordinary video downloads. Fetch resolves the public post page's embedded post data, then exposes each image and the soundtrack (when TikTok provides one) as separate selectable items. Image and audio downloads use the same queue, progress notification and cancellation flow as other tasks.

If TikTok changes the page data format, blocks the request, or requires a session that Fetch does not have, the picker reports the problem rather than returning an empty or misleading download.

## Build

The project is an Android/Kotlin application using Jetpack Compose.

```bash
./gradlew testGenericReleaseUnitTest assembleGenericRelease
```

The main GitHub Actions workflow runs `testGenericReleaseUnitTest` and `assembleGenericRelease` on every push to `main`, and can also be started manually from the Actions tab. The separate CI workflow runs those same tasks for pull requests. Each run checks that generated APKs have the Fetch application ID and a version name, then uploads the APKs and SHA-256 checksums as a downloadable workflow artifact.

To build without publishing, run **Build and publish Fetch** from the Actions tab and leave `release_tag` blank. To publish from the same verified run, select `main` and enter the exact version tag in `release_tag` (for the current source version, `v2.0.0-alpha.5`). The workflow signs the APK, checks that the tag matches the APK version, verifies the APK signatures, creates the GitHub Release at the exact workflow commit, and attaches the APKs plus `SHA256SUMS.txt`. A pushed `v*` tag follows the same signed-release path.

Configure these repository Actions secrets before running a release (GitHub Actions cannot write repository secrets using the workflow's standard `GITHUB_TOKEN`):

- `SIGNING_KEY`: Base64-encoded Android release keystore file (`base64 -w0 fetch-release.jks` on Linux/macOS environments that support `-w0`; otherwise use `base64 fetch-release.jks | tr -d '\\n'`).
- `ALIAS`: Key alias inside that keystore.
- `KEY_STORE_PASSWORD`: Keystore password.
- `KEY_PASSWORD`: Key password.

Add them under **Settings → Secrets and variables → Actions → New repository secret**. Keep the keystore and credentials private, and keep the same keystore for every release. Changing signing keys prevents Android from installing an update over an existing Fetch installation. The in-app updater reads the latest published GitHub Release, selects a matching ABI APK with a universal fallback, resumes interrupted APK downloads when the server supports HTTP Range requests, retries recoverable failures, validates Content-Range bounds, the exact resumed response body length and the expected full file size, uses saved ETag/Last-Modified validators with If-Range for APK resumes, and checks package ID, version and signing certificate before opening Android's installer. GitHub Actions validates the package name and version in every generated APK, verifies release APK signatures, and publishes SHA-256 checksums with tagged releases. Tag-based publishing is required for update delivery.

## Engine references

- [yt-dlp supported sites](https://github.com/yt-dlp/yt-dlp/blob/master/supportedsites.md)
- [yt-dlp project](https://github.com/yt-dlp/yt-dlp)
- [youtubedl-android](https://github.com/yausername/youtubedl_android)

## License

Fetch is distributed under the repository's GPL-3.0 license. See [LICENSE](LICENSE) for the full terms and retained upstream notices.
