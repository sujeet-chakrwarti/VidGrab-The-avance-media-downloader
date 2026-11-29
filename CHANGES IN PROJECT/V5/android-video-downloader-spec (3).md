# VidGrab — Android Video Downloader: App Specification

**Platform:** Android · Kotlin · Jetpack Compose · Material 3 · minSdk 26 · targetSdk 34 · arm64-v8a
**Package:** `com.videodownloader.app`
**Theme:** Light by default, manual toggle to Dark in Settings
**Engines:** NewPipe Extractor (fast extraction: YouTube, SoundCloud, PeerTube, Bandcamp, media.ccc.de) · yt-dlp (all other sites and progressive downloads) · N_m3u8DL-RE (HLS `.m3u8` and DASH `.mpd`) · FFmpeg (remux, mux and stream-copy cuts only, no re-encode)
**Browser:** Android System WebView through `androidx.webkit`, hosted inside the app
**Updated:** 28 Nov 2026
**Companion document:** *Video Downloader — Android App Design Spec* (visuals, exact UI copy, component detail). Section numbers written as "design spec §n" refer to it.

---

## 1. Overview

A multi-source Android video downloader with three ways in:

1. **Paste** a URL on Home and tap **Fetch**.
2. **Share** a link to the app from any other app. The **Quick Download** sheet opens at once. If no stream can be found for the link, the sheet offers **Open in Internal Browser**.
3. **Browse** inside the app. The in-app browser watches the page's network traffic the whole time it is open and lists every video it finds, one row per video, behind a small download icon with a count.

Every path ends at the same router (§2.1), the same stream-selection logic (§4.3) and the same download engines. A playlist link takes the playlist path (§2.5). The in-app browser has tabs (§3.11) and an ad blocker (§3.12). YouTube downloads can cut sponsor segments with SponsorBlock (§4.11).

---

## 2. Engine Architecture

### 2.1 Download Router

```
Pasted / Shared / Browser-captured URL
        │
        ▼
 Playlist URL? (§2.5)
   ├─ Yes ─► Playlist path: yt-dlp only (§2.5)
   │
   └─ No
        ▼
 Contains .m3u8 or .mpd?
   ├─ Yes ─► Parse with N_m3u8DL-RE ──┬─ Success ──────────────► Return Streams
   │                                  └─ Failed ─► Fallback to yt-dlp ─► Return Streams
   │
   └─ No
        ▼
 Domain supported by NewPipe?
   ├─ Yes ─► Parse with NewPipe Extractor ──┬─ Success ────────► Return Streams
   │                                        └─ Failed ─► Fallback to yt-dlp ─► Return Streams
   │
   └─ No ─► Parse with yt-dlp ──┬─ Success ────────────────────► Return Streams
                                └─ Failed ─► Retry with Backoff (max 2 retries)
                                               ├─ Success ───────────► Return Streams
                                               └─ Failed after retries ─► No Fallback (Stop / Extractor Error)
```

**Rules for each decision**

| Decision | Exact rule |
|---|---|
| Playlist URL? | The URL test and the result test in §2.5. Yes → the playlist path, which uses yt-dlp only. |
| Contains `.m3u8` or `.mpd`? | Case-insensitive substring test on the full URL string, including the query. `https://cdn.x.com/a/master.M3U8?token=1` matches. `.ism`, `.f4m` and content-type sniffing are **not** part of this test. |
| Domain supported by NewPipe? | `NewPipe.getServiceByUrl(url)` returns a service. Services: YouTube (`youtube.com`, `m.youtube.com`, `music.youtube.com`, `youtu.be`), SoundCloud, media.ccc.de, Bandcamp, and the PeerTube instances NewPipe knows. A thrown `ExtractionException` means "not supported". |
| Skip NewPipe | The request carries a Cookie or Authorization header (Advanced Options on Home, or **Retry with browser cookies**, §3.5) → treat as "No" and go to yt-dlp. The same applies when SponsorBlock is on and the link is a YouTube video (§4.11). |

**Parse outcomes**

| Engine | Success = | Failed = | On failure |
|---|---|---|---|
| N_m3u8DL-RE | Manifest parsed, ≥ 1 stream listed | Non-zero exit, parse error, 0 streams, 30 s timeout | Fallback to yt-dlp, one attempt, no retry |
| NewPipe Extractor | `StreamInfo` returned with ≥ 1 stream | Any `ExtractionException`, `ReCaptchaException`, `IOException`, 0 streams, 20 s timeout | Fallback to yt-dlp, one attempt, no retry |
| yt-dlp (primary path) | `--dump-single-json` returns ≥ 1 format | Non-zero exit, 0 formats, 60 s timeout | Retry with Backoff |
| yt-dlp (fallback path) | Same as above | Same as above | **Terminal**: Extractor Error (no retry, no third engine) |

**Retry with Backoff (max 2 retries = 3 attempts in total)**

| Attempt | Wait before it | Condition |
|---|---|---|
| 1 | none | none |
| 2 | 2 s + 0–500 ms jitter | previous failure was transient |
| 3 | 5 s + 0–500 ms jitter | previous failure was transient |

- **Transient (retry):** socket/read timeout, DNS failure, connection reset, HTTP 429, HTTP 5xx, yt-dlp "Unable to download webpage".
- **Permanent (stop immediately, skip remaining retries):** private video, sign-in required, age gate without cookies, geo-blocked, removed/unavailable, unsupported URL, DRM-protected. These go straight to the terminal state with the underlying message.
- The UI shows the retry count while waiting: **Retrying (1 of 2)...** (design spec §12).
- The router takes a `maxRetries` argument. Every user-started call uses 2. Background stream resolution in the browser uses 0 (§3.5).

**Terminal state "No Fallback (Stop / Extractor Error)"**

- Stop all parsing for this URL. No other engine is tried.
- Surface the engine's own message (do not paraphrase it).
- Offer **Retry** and **Check for updates** (opens Settings → Updates, because extractor breakage is usually fixed by a newer yt-dlp or NewPipe).

**Return Streams**

The router returns a `StreamList` with four groups, exactly as the engine reports them:

| Group | Contents |
|---|---|
| Mix | Streams that carry video and audio together (for example a 720p HLS variant with audio) |
| Video | Video-only streams |
| Audio | Audio-only streams (bitrate, codec, language) |
| Subtitles | Subtitle tracks (language, auto-generated flag) |

The **stream count** shown in the browser sheet and on Detected cards is `Mix + Video + Audio + Subtitles` as reported. Pairs the app synthesizes (§4.3) are not counted.

**Download phase: who downloads what was parsed**

| Parsed by | Downloaded by | Notes |
|---|---|---|
| N_m3u8DL-RE | N_m3u8DL-RE (`--thread-count`) | Adaptive manifests only |
| yt-dlp | yt-dlp (`-N` threads) | Format IDs from the parse |
| NewPipe Extractor | yt-dlp's direct-URL downloader with `--http-chunk-size 10M` | NewPipe only extracts. There is no separate HTTP downloader component, so this adds none. Pass the same headers. |
| Any, when video-only + audio-only were selected | FFmpeg remux, stream copy | MP4 if compatible, else MKV |

Every engine and FFmpeg write only to the staging folder. Finished files are then published to the user's storage (§2.4).

**Shared by every entry point.** Home Fetch, the share Quick Download sheet, the browser's Videos-found list, Detected cards and **Fetch this page** all call this one router. Headers captured by the in-app browser (§3.5) are passed to whichever engine runs (`N_m3u8DL-RE -H "Name: value"`, yt-dlp `--add-header "Name:value"`).

### 2.2 Library Integration

| Component | Recommendation | Notes |
|---|---|---|
| yt-dlp | `io.github.junkfood02.youtubedl-android:library` (pin 0.17.3) | Bundles yt-dlp + a Python runtime. Needs `android:extractNativeLibs="true"` in the manifest. Optional `:ffmpeg` and `:aria2c` modules. Runtime update: `YoutubeDL.getInstance().updateYoutubeDL(context, UpdateChannel.STABLE)`. Unlicense. |
| NewPipe Extractor | JitPack `com.github.TeamNewPipe:NewPipeExtractor:<tag>` | Pure JVM. GPL-3.0. Needs a `NewPipeDownloader` implementation on OkHttp. |
| N_m3u8DL-RE | Official Android (Bionic) arm64 release asset. Match the asset by the substring `bionic-arm64` | Rename to `libnm3u8dlre.so`, place in `app/src/main/jniLibs/arm64-v8a/`. With `android:extractNativeLibs="true"` it is extracted with exec permission. Run with `ProcessBuilder` from a coroutine; parse stdout for progress. MIT. |
| FFmpeg | `libffmpeg.so` in `jniLibs` (LGPL, no external codecs) | Mux and stream-copy cuts only (§4.11). FFmpegKit was retired in Jan 2025: choose a maintained build and re-check it at each release. Updates with the app. |
| In-app browser | Android System WebView + `androidx.webkit:webkit` (latest stable) | The WebView is a system component and is not bundled. The page observer needs `WebViewFeature.DOCUMENT_START_SCRIPT` and `WEB_MESSAGE_LISTENER` (§3.9). Apache-2.0 for `androidx.webkit`. |

Bundled versions are written to `assets/engines.json` by the build script (`scripts/download_binaries.ps1`). That file is the "current version" source for NewPipe Extractor and N_m3u8DL-RE until a payload update replaces it (§8).

### 2.3 Licensing Notes

*Not legal advice. These are points to check with someone who can give it.*

- `youtubedl-android` and NewPipe Extractor are both GPL-3.0. Bundling them means the app should be distributed under GPL-3.0-compatible terms, including source availability.
- FFmpeg (minimal build, no external codecs) is LGPL-3.0.
- yt-dlp is Unlicense. N_m3u8DL-RE is MIT.
- `androidx.webkit` is Apache-2.0. Android System WebView is a system component and is not bundled.
- Self-update (§8) downloads GPL/MIT components from their upstream releases. Keep upstream license files with any payload you mirror.
- The bundled ad filter lists (§3.12) are built from EasyList and EasyPrivacy. Check the lists' current licenses and keep their notices in **Open-source licenses**.
- SponsorBlock segment data is published under CC BY-NC-SA 4.0 (non-commercial, attribution required). Show the attribution on the SponsorBlock screen and in **Open-source licenses**, and check the terms before any paid distribution.

### 2.4 Saving Files

Every finished file must appear in the system Files app on Android 8 to 16 (API 26 to 36), and must play and share from VidGrab without an extra permission.

**Why.** From Android 10 an app cannot write to a shared folder through a plain file path and expect other apps to see it. The Files app and Gallery list only files registered with `MediaStore` or created through SAF. yt-dlp, N_m3u8DL-RE and FFmpeg need real file paths, so they never write to the final location.

**Pipeline (every entry point, every engine).**

1. **Stage.** Engines and FFmpeg write only to `getExternalFilesDir("staging")/{downloadId}/`, or `filesDir/staging/{downloadId}/` when the first is null. Never `cacheDir`: the system can clear it mid-download, and resume needs the partial files.
2. **Verify.** Engine exit code 0 (FFmpeg exit 0 for a remux) and a size above 0 bytes. Otherwise the item is **Failed** and staging is kept for Retry.
3. **Publish.** Copy each finished file (the media file, subtitle files, thumbnail) to the destination below with a 1 MB buffer. The status line reads `Saving... {n}%` (design spec §8). Subtitles and thumbnail keep the media file's base name: `Title.mp4`, `Title.en.srt`, `Title.jpg`.
4. **Record.** Store the destination `content://` URI, display name, MIME type and size in the download record. Never store a file path. Open, Share, Delete and in-app playback use only this URI.
5. **Clean up.** Delete the staging folder after step 4, on Cancel and on Delete. At app start, delete staging folders that belong to no download, and the app's own `MediaStore` entries with `IS_PENDING = 1` that no active download owns.

**Destination.**

| Storage Location | Android | How |
|---|---|---|
| Downloads (default) | 10 to 16 (API 29 to 36) | `ContentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)` with `DISPLAY_NAME`, `MIME_TYPE`, `RELATIVE_PATH = "Download/VidGrab"` and `IS_PENDING = 1`. Write through `openOutputStream(uri)`, then update `IS_PENDING = 0`. If the copy fails, `delete(uri)`. No storage permission |
| Downloads (default) | 8 to 9 (API 26 to 28) | Copy to `Environment.getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS)/VidGrab/`, then `MediaScannerConnection.scanFile()` and store the URI that `onScanCompleted` returns. Needs `WRITE_EXTERNAL_STORAGE` (§6) |
| A folder the user picked | 8 to 16 | `ACTION_OPEN_DOCUMENT_TREE`, then `takePersistableUriPermission(READ or WRITE)`. Create with `DocumentFile.fromTreeUri(...).createFile(mime, name)` and write through `openOutputStream`. Store the document URI |

**Rules.**

- Use `MediaStore.Downloads` for every file type, including video and audio. The Video and Audio collections reject `Download/` paths (they accept only media folders such as `Movies/` and `Music/`) and throw `IllegalArgumentException`.
- Number names before inserting: query the existing `DISPLAY_NAME` values in the target folder and use `Title (1).mp4`, `Title (2).mp4`. Never overwrite and never rely on MediaStore's own renaming.
- Sanitize the display name: replace `/ \ : * ? " < > |` and control characters with `_`, drop leading dots, cut to 120 characters and keep the extension.
- Picked folder on Android 11 and later: the system refuses the storage root, the `Download` folder itself, `Android/data` and `Android/obb`. The user must pick a subfolder. Settings shows the folder name.
- Picked folder whose grant is gone (missing from `contentResolver.persistedUriPermissions`, or the folder was deleted): at the start of the next download, fall back to Downloads, reset Storage Location to Downloads and show the snackbar **Your chosen folder isn't available. Saving to Downloads instead.**
- Open: `ACTION_VIEW` with the stored URI, its MIME type and `FLAG_GRANT_READ_URI_PERMISSION`. Share: `ACTION_SEND` with `EXTRA_STREAM` = the URI and the same flag. No `FileProvider` and no `file://` URIs.
- Delete: `ContentResolver.delete(uri)` (`DocumentFile.delete()` for a picked folder), then remove the record. If it throws `SecurityException` (a file whose ownership was lost, for example after a backup restore): on Android 10 launch the `userAction` of the `RecoverableSecurityException`; on Android 11 and later launch `MediaStore.createDeleteRequest()`. Remove the record only after the user agrees. If the file is already gone, remove the record without a message.
- Free space: before starting, require 2 × the estimated size free (staging and the published copy exist together until step 5). If the size is unknown, skip the check and treat `ENOSPC` as **Not enough storage space**.
- Killed while saving: the item reappears **Paused · 100%**. On Resume, delete the half-written destination entry and repeat step 3 from the staged file.
- Never request `MANAGE_EXTERNAL_STORAGE`, `READ_MEDIA_*` or `READ_EXTERNAL_STORAGE`, and never set `requestLegacyExternalStorage`. The app reads only files it created. The flow is identical on Android 10 to 16.

**Acceptance.**

| Device | Action | Expected |
|---|---|---|
| Android 10 | Download an MP4, open Files > Downloads | `VidGrab/Title.mp4` is listed and plays |
| Android 13 | Download a Video + Audio pair (remux) | One file in `Downloads/VidGrab`. No `.part`, `.temp` or `.pending` file |
| Android 16 | Download with a subtitle and the thumbnail | `Title.mp4`, `Title.en.srt`, `Title.jpg` are listed |
| Android 9 | First Download | System storage permission dialog, then the file is listed in `Downloads/VidGrab` straight away |
| Any | Pick a subfolder in Settings, then download | Files appear in that folder |
| Any | Kill the app while the status reads `Saving...` | Item is Paused. Resume finishes it with one file and no duplicate |
| Any | Delete a completed item | The file disappears from the Files app |

### 2.5 Playlists

A playlist link must open fast and must not fail because one video is slow or broken. So the app first reads only the **list** of videos and checks that the link works. It analyzes qualities video by video only when the user asks for exact ones (**More Options**).

**Is it a playlist?**

1. **URL test**, run before the router (§2.1). The URL is a playlist when any of these holds: the host is `youtube.com`, `m.youtube.com` or `music.youtube.com` and the path is `/playlist`; the path contains `/playlist/`, `/playlists/`, `/sets/`, `/album/` or `/showcase/`; the query has `list=` and no `v=`.
2. **A video link inside a playlist is one video.** `watch?v=ID&list=...` and `youtu.be/ID?list=...` are single videos (`--no-playlist`).
3. **Result test.** If the router falls through to yt-dlp and yt-dlp reports `_type` = `playlist` or `multi_video`, the link is a playlist whatever it looked like.

A playlist uses **yt-dlp only**, for the list, the check, the analysis and every download. NewPipe Extractor is never used for playlists.

**Reading the list.** `yt-dlp -J --flat-playlist --playlist-end 500 {url}`. Each entry gives `id`, `title`, `url`, `duration`, `thumbnails`. An entry titled `[Private video]` or `[Deleted video]`, or whose availability is not public, is **unavailable**: it is left out of the video count `n` and counted as `u`. Only the first 500 entries are read. When the list was cut, the sheet says so (design spec §14).

**Check (the only work done before the sheet shows its choices).**

1. The list was read and has at least 1 playable entry.
2. The first playable entry resolves to at least 1 stream (one full yt-dlp parse, retries per §2.1).

No other video is parsed and no quality is analyzed. While this runs, the sheet shows **Checking playlist...** (design spec §14).

| Check result | Card (design spec §14) |
|---|---|
| The list cannot be read | The router's card from §4.4 for that failure (no internet, permanent error, extractor error, link not recognized) |
| 0 entries | **This playlist is empty** |
| Every entry unavailable | **No videos can be downloaded** |
| First playable entry has 0 streams | **No downloadable streams found** (§4.4) |
| Passed | The Playlist sheet with its default qualities (§4.10) |

**Default qualities (no analysis).**

| Tab | Options | Pre-selected |
|---|---|---|
| Video | 4K, 1080p, 720p, 480p, 360p | 1080p |
| Audio | 160 kbps, 128 kbps, 60 kbps, 48 kbps | 128 kbps |

**Matching a chosen quality to a video.** Each queued video is parsed when its turn comes (yt-dlp, retries per §2.1) and matched like this:

- **Video quality `T`** (`T` = 2160 for 4K, otherwise the number): a stream whose `height` equals `T`, or whose `format_note` starts with `{T}p`. A real combined (Mix) stream wins over a pair. Among video-only streams the codec order is AVC, HEVC, VP9, AV1, then the highest bitrate. The video is paired with the audio-only stream of highest bitrate and muxed (MP4 for AVC + AAC, otherwise MKV, §2.1).
- **Audio quality `A`**: the audio-only stream whose bitrate is within 12 kbps of `A`. The closest wins; a tie goes to the higher bitrate. Stream copy, original format (§4.3).
- **No match** → the video is **skipped**. Nothing is downloaded for it and no other quality is used in its place. Its item shows `Skipped · {quality} not available` (§4.6).

**Analysis (More Options only).**

| Item | Rule |
|---|---|
| Scope | Every playable entry, parsed with yt-dlp only |
| Concurrency | 3 videos at once |
| Per video | 30 s timeout, 1 retry. A failure marks the video **Couldn't read** and leaves it out of the common list |
| Cache | Each stream list is kept 10 minutes (§3.5). Reopening More Options inside that time reuses it |
| Cancel | Back or **Cancel** stops the work and returns to the sheet. Finished lists stay cached |
| Process death | Not kept. Opening More Options again starts over, reusing cached lists |
| Progress | **Analyzing {done} of {n} videos...** |

**Common qualities (the list Playlist Fetch Results shows).**

- A **video row** is kept only when **every** analyzed video has a stream at that height (real height, not only the five default qualities) **and** the same codec family (AVC, HEVC, VP9 or AV1). Label `{height}p · {codec}`; 2160 reads `4K`.
- An **audio row** is kept only when every analyzed video has an audio-only stream of the same codec family (AAC or Opus) within 8 kbps of the row's bitrate. The row takes its bitrate, rounded, from the first analyzed video.
- Rows sort by height (bitrate for audio), highest first; for equal height AVC, HEVC, VP9, AV1.
- Example: video A has 1080p AVC and 4K AV1, video B has 1080p AVC only, video C has 1080p AVC and 4K AV1. The list shows only `1080p · AVC`.
- Videos that are **Couldn't read** are not part of the test and are skipped at download time.
- Nothing in common → the block says so (design spec §14) and the user can use **Video-wise quality**.

**Plan and queue.** The screens build one plan: `quality` for the whole playlist (or none), `perVideo` overrides (a full stream selection per video, saved from that video's Fetch Results), and the Include Chapters and Include Thumbnail flags. **Start download** and **Download** queue **one item per video**, in playlist order, with the same limits as any other download. A video with no quality in the plan is skipped (`Skipped · No quality chosen`). A video that turns private or is removed meanwhile is skipped (`Skipped · Video unavailable`). Playlist items post no per-video completion notification; one summary is posted when the last item ends (§5).

**Acceptance.**

| Test | Pass when |
|---|---|
| Share a 24-video playlist from the YouTube app | The sheet shows **Checking playlist...** and then the default qualities in ≤ 8 s. Only the list and the first video were requested |
| Share `watch?v=ID&list=...` | The normal Quick Download sheet for that one video |
| Choose 1080p and tap **Download**, 3 of 24 videos have no 1080p | 21 items download. 3 items read `Skipped · 1080p not available` |
| More Options on that playlist | Progress reads **Analyzing {done} of 24 videos...**. Then only qualities present in all videos are listed |
| Open **Video-wise quality**, tap a video, tap **Save** | Back on the list, that row shows its saved quality |
| Playlist of 600 videos | The first 500 are listed and the sheet says only the first 500 are included |
| Playlist with 2 private videos | They are not counted in `n`. The sheet says `2 unavailable` |

---

## 3. In-App Browser & Network Monitoring

### 3.1 How It Works

1. The user opens a page in the in-app browser (§4.9): Home → **Open in Browser**, a shared link whose Quick Download found no stream → **Open in Internal Browser** (§4.4), or a Detected card → **Open page in browser** (§4.5).
2. Each tab (§3.11) is one `WebView` that the app owns. Every request the page makes passes through the app's own `WebViewClient` **before** it is sent, including HTTPS requests, because the app is the client.
3. Two observers feed one detector:
   - **Network observer.** `WebViewClient.shouldInterceptRequest` (main frame, iframes, XHR/fetch, media) and `ServiceWorkerClient.shouldInterceptRequest` (service-worker fetches). Gives URL, method and request headers.
   - **Page observer.** A script injected at document start in every frame (`WebViewCompat.addDocumentStartJavaScript`, `assets/detect_hook.js`) reports the response `Content-Type` of fetch/XHR calls, `<video>`/`<audio>` playback, DRM use and page metadata through `WebViewCompat.addWebMessageListener`.
4. The detector applies §3.3 and §3.4 and writes a **video entry** to Room (`detected_videos`). One entry is one video, not one stream.
5. Each new entry is **resolved** in the background (§3.5): the router lists the streams the video contains. The entry stores the stream list, the stream count and the highest resolution.
6. The browser's download icon (§4.9) and the Detected tab (§4.5) both read the `detected_videos` table. The icon lists one row per video. Tapping a row opens the Quick Download sheet (§4.4) for that video, from the stored stream list.

**Monitoring is continuous while the browser is open.** There is no switch. From the first request of the first page until the browser closes, every request is classified. Nothing runs when the browser is closed (§3.6).

### 3.2 Browser Configuration

| Setting | Value |
|---|---|
| Component | One `WebView` per live tab (§3.11), all held in `BrowserSession` (which also holds a random `sessionId`), each created with a `MutableContextWrapper` so it survives opening Fetch Results and coming back (rule B12) |
| JavaScript, DOM storage | On |
| Cookies | `CookieManager` accepts cookies, third-party cookies on for this WebView. Stored in the WebView's own store, separate from Chrome |
| Autoplay | `mediaPlaybackRequiresUserGesture = true`: the user taps play, as in a normal browser |
| Safe Browsing | `settings.safeBrowsingEnabled = true` |
| Mixed content | `MIXED_CONTENT_COMPATIBILITY_MODE` |
| File access | `allowFileAccess = false`, `allowContentAccess = false`, `allowFileAccessFromFileURLs = false`, `allowUniversalAccessFromFileURLs = false` |
| New windows | `setSupportMultipleWindows(true)`; `onCreateWindow` decides (rule B9). An allowed window opens as a new tab (§3.11) |
| User-Agent | The system WebView UA with the `; wv` marker and the `Version/x.y` token removed, so sites serve the normal mobile page. **Desktop site** (menu) swaps in a desktop UA and turns on `useWideViewPort` |
| Fullscreen video | `WebChromeClient.onShowCustomView` / `onHideCustomView` (rule B13) |
| Downloads from a page | `setDownloadListener`; the WebView never saves a file itself (rule B14) |
| Permissions a page asks for | Camera, microphone, location, notifications, file chooser: denied (rule B9) |
| Search | Text that is not a URL is searched with the engine chosen in Settings (§4.7), default Google |
| Tabs | Up to 10 (§3.11), with a tab switcher. No bookmarks, history screen or private mode |
| Ad blocker | **Block ads** switch in the overflow menu, on by default (§3.12) |
| Data | Cache, cookies and storage live in the WebView's data folder inside the app, excluded from backup. **Clear browsing data** (§4.7) wipes them |

### 3.3 What Counts as a Video

**Network observer.** For each request, test in this order and stop at the first match.

| # | Test | Result |
|---|---|---|
| 1 | Scheme is not `http` or `https` (`blob:`, `data:`, `file:`, `content:`, `intent:`) | Ignore |
| 2 | Host is on the **ignore list** (`assets/detect_policy.json` → `ignoreHosts`: ad, analytics and tracker hosts, for example `*.doubleclick.net`, `*.googlesyndication.com`, `*.imasdk.googleapis.com`, `*.google-analytics.com`, `*.adnxs.com`, `*.moatads.com`) | Ignore |
| 3 | The page URL is a **NewPipe stream page** (below) | Ignore. The page's PAGE entry is the only entry (rule B4) |
| 4 | Host is `*.googlevideo.com`, or the URL is a **segment**: path ends in `.ts`, `.m4s`, `.cmfv`, `.cmfa`, `.vtt`, `.webvtt`, `.srt`, `.key`, or the URL contains `/seg-`, `/segment` or `videoplayback` | Ignore (rule B3) |
| 5 | The URL is a known **child** of a manifest already resolved in this browser session (a variant or rendition listed inside a master manifest, §3.5) | Ignore. It is one of that video's streams |
| 6 | Case-insensitive substring `.m3u8` or `.mpd` in the full URL, the same test as the router (§2.1) | **HLS** or **DASH** entry |
| 7 | Path (before `?`) ends in `.mp4 .m4v .webm .mkv .mov .flv .3gp` | **FILE** entry (video) |
| 8 | Path ends in `.mp3 .m4a .aac .ogg .opus .wav .flac` | **AUDIO** entry |
| 9 | GET with a `Range: bytes=N-` header, no known non-media extension (`.js .css .html .json .png .jpg .jpeg .gif .webp .svg .ico .woff .woff2 .ttf`) | **Probe** (rule B2). Response type `video/*` → FILE entry, `audio/*` → AUDIO entry, anything else → dropped |
| 10 | Anything else | Ignore |

A FILE or AUDIO entry with a known size below 300 KB (`Content-Length`, or the total in `Content-Range`) is dropped (rule B6).

**Page observer.** These signals add to the table above.

| Signal | Result |
|---|---|
| fetch/XHR response `Content-Type` is `application/vnd.apple.mpegurl`, `application/x-mpegurl` or `application/dash+xml` | HLS / DASH entry for the response URL. Catches manifests with no extension. Rules 1–5 still apply |
| fetch/XHR response `Content-Type` is `video/*` or `audio/*` | FILE / AUDIO entry. Rules 1–5 and the size filter still apply |
| `DownloadListener` fires with a `video/*`, `audio/*` or manifest MIME type | Entry for that URL. The WebView does not save it |
| `<video>` or `<audio>` fires `playing` and the page group has no HLS, DASH, FILE or AUDIO entry after 5 s | **PAGE** entry (fallback) |
| `navigator.requestMediaKeySystemAccess` is called | The page's entries are marked **Protected** (DRM) |

**NewPipe stream page.** `NewPipe.getServiceByUrl(pageUrl)` returns a service **and** `service.getLinkTypeByUrl(pageUrl)` is `LinkType.STREAM` (YouTube watch pages, Shorts and `youtu.be` links). Channel, playlist and home pages are not stream pages.

**PAGE entry.** URL = page URL without the fragment.

- On a NewPipe stream page it is created as soon as the page URL is known, with no need to press play. Title and poster are filled in when the page metadata arrives.
- Anywhere else it is a **fallback**, created by the `playing` signal above. A later HLS, DASH, FILE or AUDIO entry on the same page group deletes the fallback.

### 3.4 Video Entries, Dedupe, Count

**Row in `detected_videos`:** `id`, `key`, `sessionId`, `pageUrl`, `pageTitle`, `title`, `host`, `kind` (`HLS`, `DASH`, `FILE`, `AUDIO`, `PAGE`), `url`, `headersEnc`, `posterUrl`, `durationMs`, `sizeBytes`, `drm`, `resolveState` (`PENDING`, `OK`, `FAILED`), `streamCount`, `maxHeight`, `audioOnly`, `streamsJson`, `childKeys`, `resolvedAt`, `seen`, `firstSeen`, `lastSeen`.

`streamsJson` holds the `StreamList` (§2.1) without header values. It is deleted with the entry.

| Item | Rule |
|---|---|
| Key (HLS, DASH, FILE, AUDIO) | `origin + path + query`, with these volatile parameters removed and the rest sorted: `token`, `expires`, `expire`, `exp`, `sig`, `signature`, `hmac`, `hdnts`, `policy`, `key-pair-id`, `x-amz-*`, `_`, `t`, `ts` |
| Key (PAGE) | Page URL without the fragment |
| Same key again | Update `headersEnc`, `sessionId` and `lastSeen`, move to the top. No new entry, count unchanged (rule B5). A stream list that is still fresh (§3.5) is kept |
| Page group | The top-frame URL without the fragment. Updated on `onPageStarted` **and** on `doUpdateVisitedHistory`, because single-page sites change the URL without a page load. Used for the PAGE-fallback rule, the per-page limit and the probe budget |
| Browser session | Created when the browser opens, ended when it closes. Every entry created or seen again carries the current `sessionId` |
| **Browser icon count** | Number of entries whose `sessionId` is the current session. This is the number of **videos**, never of streams, and it spans every page opened in the session. Capped in the UI at **9+** |
| Videos-found list | The same entries, newest first, at most 30. Videos found on page A stay listed after the user opens page B |
| Detected tab | All entries, 7 days (§4.5) |
| Title | `og:title`, else `document.title`, else the media element's `title` / `aria-label`, else **Video from {host}** |
| Poster | `og:image`, else `<video poster>`. None → gradient tile |
| Duration | `<video>.duration` when finite |
| Limits | 30 entries per page group, 200 in total. The oldest are removed first. Entries older than 7 days are removed on app start and once a day while the app runs |

### 3.5 Stream Resolution and Router Handoff

**Resolution.** Every new entry starts as `PENDING` and is resolved in the background by one router call (§2.1) with the root URL and headers in the handoff table below.

| Item | Rule |
|---|---|
| Retries | Off (`maxRetries = 0`). A failure ends in `FAILED`; there is no Retry with Backoff |
| Concurrency | At most 2 at once, at most 30 per page group, oldest entry first |
| Cancel | Closing the browser cancels every pending and running resolution |
| Success | `resolveState = OK`. Store `streamsJson`, `streamCount`, `maxHeight` (highest height among Mix and Video streams, 0 if none), `audioOnly` (no Mix or Video stream), `resolvedAt` |
| Master manifest | When the resolved root lists variants or renditions, store their URL keys in `childKeys` and delete entries of the same session whose key is in that set (§3.3 rule 5) |
| 0 streams (No downloadable streams found) | The entry is deleted and the count drops, unless `drm = true`: then it stays with the **Protected** chip |
| Any other failure | `resolveState = FAILED`. The entry stays. Its row shows **Tap to load streams** |
| Freshness | A stream list is valid for 10 minutes (signed links expire). Opening an older entry, a `PENDING` one or a `FAILED` one re-runs the router with `maxRetries = 2`; the Quick Download sheet shows its loading state meanwhile (design spec §7) |

**Row summary line (browser list and Detected):** `{streamCount} streams · up to {res}`; singular `1 stream`. `{res}` is `{maxHeight}p`, except `4K` from 2160 and `8K` from 4320. Audio-only entries read `{streamCount} streams · audio only`. While `PENDING`: **Reading streams...**.

**Handoff table (root URL and headers)**

| Entry kind | URL passed to the router | Headers passed | Route (§2.1) |
|---|---|---|---|
| HLS / DASH | Manifest URL | All recorded headers | N_m3u8DL-RE |
| FILE / AUDIO | File URL | All recorded headers | Not a NewPipe domain → yt-dlp |
| PAGE on a NewPipe stream page | Page URL | **None**, so NewPipe stays eligible | NewPipe |
| PAGE elsewhere | Page URL | Cookie, User-Agent, Referer | yt-dlp |

**Headers recorded for a request:** `WebResourceRequest.requestHeaders` as given, plus `Cookie` from `CookieManager.getCookie(url)` (it is not in `requestHeaders`), plus `User-Agent` from the WebView settings, plus `Referer` (the page URL when the request has none), plus `Origin` (the page origin when the request is cross-origin and has none). Engines receive them as in §2.1.

**Retry with browser cookies.** An entry from a NewPipe stream page is resolved without cookies. If the router stops on a permanent sign-in or age-gate error, the error card (§4.4) gets a **Retry with browser cookies** button. It re-runs the router with the page's Cookie, User-Agent and Referer attached; the Cookie rule in §2.1 then sends the URL straight to yt-dlp.

**Example (what the user sees).** In one browser session the user plays a video titled *Abcd* and then a video titled *xyz*. Both are HLS masters.

| Video | Streams the engine reports | Count |
|---|---|---|
| Abcd | 720p Mix · 1080p Video · 256 kbps Audio · English subtitle | 4 |
| xyz | 1080p Mix · 1080p Video · 4K Video · 128 kbps Audio · 256 kbps Audio · English subtitle · Hindi subtitle | 7 |

The download icon shows **2** (videos), not 11. The list has two rows, each saying `4 streams · up to 1080p` and `7 streams · up to 4K`. Tapping a row opens the Quick Download sheet for that video; **More Options** opens Fetch Results (§4.9).

### 3.6 Lifecycle and Performance

| Event | Behavior |
|---|---|
| Browser opens | One tab with its `WebView` created, clients and the page observer attached, new `sessionId`, monitoring starts |
| Browser closes (× or Back at the first page of the last tab) | Every tab's `WebView.destroy()`, tabs dropped, clients and listeners removed, probe jobs and resolutions cancelled, session ends (list and count reset). Entries stay in Detected. No service, thread, notification or wake lock remains (rule B11) |
| App goes to the background | The active tab's `WebView.onPause()` and `pauseTimers()`. The page stops loading and playing; monitoring is idle. It resumes when the app returns. No foreground service is used for the browser |
| Fetch Results, Downloads or Settings opened from the browser | The tabs stay in memory, paused. Back restores the active tab with no reload (rule B12) |
| Rotation | The activity handles `orientation\|screenSize\|smallestScreenSize\|screenLayout\|keyboardHidden` itself. No reload |
| Process death | The tab list is kept in `SavedStateHandle` (§3.11) and the active tab reloads if the user returns. Entries are in Room and survive |
| Budget | `shouldInterceptRequest` averages ≤ 1 ms CPU per call with no I/O and no per-request logging. A page loads within 5% of the time it takes with the monitor off |

### 3.7 Browser and Detection Rules: Hard Requirements

Treat B1–B17 as acceptance criteria.

| # | Rule | Symptom if broken |
|---|---|---|
| B1 | **Observe, never interfere.** The monitor never blocks, delays, rewrites or replays a request. `shouldInterceptRequest` classifies and returns `null`. Only the ad blocker (§3.12, rule B16) may answer a request itself, and it does so before the monitor. No I/O on that thread. | Slow or broken pages |
| B2 | **Probes are off-thread and bounded.** A probe is one `GET` with `Range: bytes=0-0`, the same headers and Cookie, 5 s timeout, body discarded. At most 3 run at once and 20 per page group. Never for ignore-list hosts. | Request floods, jank, extra data use |
| B3 | **Segments never become entries** (§3.3 rule 4). | Hundreds of rows for one video |
| B4 | **The page URL wins on NewPipe stream pages.** One PAGE entry, nothing else from that page. | Rows with signed links that expire in minutes |
| B5 | **Dedupe by key** (§3.4). | Duplicate rows, inflated count |
| B6 | **Ads are not videos.** The ignore list is tested before every other rule. Files below 300 KB are dropped. | Pre-roll ads listed as videos |
| B7 | **The page hook is passive.** It calls the original `fetch`, XHR and EME functions unchanged, wraps its own code in try/catch, never changes a request, a response or the DOM, and never throws into the page. | Broken sites, player errors |
| B8 | **Page messages are untrusted.** Accept JSON up to 8 KB, `http(s)` URLs only, at most 20 messages per second per page. The app never runs, opens or trusts anything because a message says so. A page can forge a message; a forged entry is handled like a pasted URL. | Bogus rows, UI freeze |
| B9 | **Safe navigation.** Never call `SslErrorHandler.proceed()`. Block navigation to `intent:`, `market:`, `tel:`, `mailto:`, `file:` and `content:`. Deny camera, microphone, location, notification and file-chooser requests. A new window (`window.open`, `target=_blank`) opens as a new tab (§3.11) only after a user gesture, otherwise it is dropped. | Hijacked navigation, silent permission grants |
| B10 | **Credentials stay on the device, encrypted** (§3.8). | Leaked cookies |
| B11 | **Stop means stop.** Closing the browser destroys every tab's WebView and cancels all work (§3.6). | Battery drain, phantom monitoring |
| B12 | **State survives navigation and rotation.** `BrowserSession` holds the tabs and their WebViews. | Page reloads, lost place in the video |
| B13 | **Fullscreen works.** `onShowCustomView` shows the video above the app UI, system bars hidden, landscape allowed. Back exits. Monitoring continues. The download icon returns on exit. | Black screen, stuck fullscreen |
| B14 | **The WebView never writes files.** A page download becomes an entry (video, audio or manifest MIME) or is blocked with **VidGrab only downloads video and audio**. | Files saved outside the download engine |
| B15 | **Resolution is bounded** (§3.5): at most 2 at once, retries off, cancelled when the browser closes, never for ignore-list hosts. | Background data use, CPU, battery |
| B16 | **The ad blocker touches only third-party ad requests.** Never the main frame, the page's own domain, `googlevideo.com`, `youtube.com` or `ytimg.com` (§3.12). A blocked request never reaches the detector. | Broken pages, missing videos |
| B17 | **Tabs are bounded.** At most 10 tabs and 3 live WebViews. A tab that is not active has its media paused (§3.11). | Out-of-memory kills, sound from hidden tabs |

### 3.8 Privacy and Security

- `Cookie` and `Authorization` values in `headersEnc` are encrypted at rest with an AndroidKeyStore AES-256-GCM key (alias `vidgrab_headers`, non-exportable). They are shown nowhere, never logged, and deleted with the entry. The database is excluded from backup (`allowBackup="false"` or data-extraction rules).
- The app only sees the browser's own pages.
- Counters to log (no URLs beyond the host): `entries.created`, `entries.deduped`, `resolve.ok`, `resolve.failed`, `probe.run`, `probe.timeout`, `hook.unsupported`, `nav.blocked.scheme`, `nav.blocked.ssl`, `download.blocked`.
- Release builds trust the system certificate store only. `network_security_config.xml` has no `<certificates src="user"/>` entry in release.

### 3.9 Known Constraints

- **Only the browser's own pages** are watched.
- **DRM streams** (Widevine/EME) are flagged **Protected** and cannot be downloaded.
- **`blob:` video** cannot be downloaded. The requests behind it are used instead. If none qualify, the fallback PAGE entry is created.
- **WebRTC, WebSocket and other non-HTTP streams** are not detected.
- **Signed links expire.** A stream list older than 10 minutes is fetched again when the entry is opened. A link that has expired by then fails with HTTP 403 or 410 and the error card offers a way to reload the page (§4.5, §4.9).
- **Separate video and audio files.** A site that serves video and audio as separate plain files produces separate entries. **Fetch this page** (§4.9) can list them together through yt-dlp.
- **Old WebView.** If `WebViewFeature.DOCUMENT_START_SCRIPT` or `WebViewFeature.WEB_MESSAGE_LISTENER` is not supported, the page observer is off and only the network observer runs. `hook.unsupported` is counted. No error is shown.
- **Sites that refuse embedded browsers** cannot be fixed here. The menu has **Open in other browser**.
- **Tabs.** A tab that is not live restores its history, not the page's script state or a video's position. Only 3 tabs stay live (§3.11).
- **Ad blocker.** Network and cosmetic rules cannot remove ads that YouTube inserts into the video stream or that a site serves from its own domain. The filter lists change only with an app release (§3.12).

### 3.10 Acceptance Test Matrix

| Test | Pass when |
|---|---|
| Open a plain HLS test page and tap play | Count shows 1 within 2 s of the manifest request. The row shows its stream summary within 5 s. Download runs through N_m3u8DL-RE |
| Play video *Abcd* (HLS master, 4 streams), then video *xyz* (HLS master, 7 streams) in one session | Icon shows 2. The list has 2 rows: `4 streams · up to 1080p` and `7 streams · up to 4K`. Variant playlists and segments add no rows |
| Play only *Abcd*, then tap the icon | The Quick Download sheet for *Abcd* opens at once, with no list. Back returns to the page |
| Tap *Abcd* in the list | Quick Download sheet opens in ≤ 300 ms from the stored list. Video tab: 1080p (auto-merged) pre-selected, then 720p. Audio tab: 256 kbps |
| Tap **More Options** in that sheet | Fetch Results opens with the list carried over (Mix, Video, Audio, Subtitles with English). Back returns to the sheet |
| Open a YouTube watch page | Count shows 1 as soon as the URL loads. Kind is Page. No `googlevideo.com` entry. Download runs through NewPipe |
| Page with a pre-roll ad, then the video | The ad is ignored. Only the main video is counted |
| Same video played twice, or its token refreshes | Count stays 1 |
| Single-page site, three videos opened with no page load | Count follows each new video. Detected shows 3 entries |
| Open page A with a video, then page B with a video | Icon shows 2. The list shows both |
| Close the browser and reopen it | Count resets to 0. Detected still lists the entries |
| Share a YouTube link from the YouTube app | Quick Download sheet opens at once with **from YouTube**. |
| Share a page that has no downloadable stream | Error card with **Open in Internal Browser**. Tapping it opens the browser at the link in ≤ 1 s. Back returns to the source app |
| Share a `.m3u8` or `.mp4` link that fails | Error card without **Open in Internal Browser** |
| Page asks for camera or location | Denied, no prompt |
| Site with an invalid certificate | Error view with no way to continue |
| `intent://` or `market://` redirect | Blocked, snackbar shown |
| Rotate during playback | No reload. Count kept |
| Open Fetch Results from the sheet, press Back | The sheet returns, then the page returns paused, same place |
| Fullscreen a video, press Back | Leaves fullscreen. Icon visible again |
| Close the browser, wait 60 s | No VidGrab service or notification except for downloads. CPU idle |
| Inspect the release manifest | Only the permissions in §6 |
| Page load time, monitor on vs. off | ≤ 5% slower |
| Open 3 pages in 3 tabs and play a video in each | Icon shows 3 (session-wide). Switching tabs keeps each page's place |
| Tap a `target=_blank` link | A new foreground tab opens. Back at its first page closes it and shows the opener |
| Try to open an 11th tab | Refused with **Tab limit reached. Close a tab to open another.** |
| Play audio in tab A, then switch to tab B | The audio stops |
| Open a 4th tab, then return to the 1st | The 1st restores at its page in ≤ 1 s |
| Close a tab, tap **Undo** within 5 s | The tab returns at its page |
| Block ads on, open a page with banners | Banners are gone. The menu reads **{n} blocked on this page** with n > 0. The page's own video is still detected |
| Switch Block ads off | The page reloads with its ads. The menu row has no caption |
| Click on a page that tries a pop-under | No tab opens. The blocked-popup count rises |
| Page load time, Block ads on vs. off | Not more than 5% slower with it on |

### 3.11 Tabs

The browser has tabs, like any mobile browser. Layout and exact copy are in design spec §4.

**Model.** `BrowserSession` holds `tabs` (1 to 10) and `activeTabId`. A tab is: `tabId` (random), `url`, `title`, `openerTabId` (nullable), `desktopSite`, `adBlockGeneration`, `thumbnail` (memory only), and either a live `WebView` or a `savedState` bundle (`WebView.saveState`). Tabs exist only for the browser session. Closing the browser drops them all.

| Item | Rule |
|---|---|
| Opening the browser | One tab. It loads `browser_url`, or shows the Start page (§4.9) |
| Limit | 10 tabs. **New tab** at 10 creates nothing and shows the snackbar **Tab limit reached. Close a tab to open another.** A page that asks for a new window at 10 loads in the current tab instead, with no message |
| New tab | Overflow menu row **New tab**, or **+** in the tab switcher. Adds a tab at the end showing the Start page, in the foreground, with the address field focused |
| Page opens a new window | `onCreateWindow` with a user gesture creates a foreground tab (`openerTabId` = the asking tab) and hands its `WebView` to `WebViewTransport`. Without a user gesture the request is dropped (rule B9). A target that matches the ad list is dropped too (§3.12) |
| Live WebViews | At most 3: the active tab and the 2 most recently used. When a 4th is needed, the least recently used live tab saves its state and its `WebView` is destroyed. Opening that tab later restores the state; if the restore fails it loads `url` |
| Leaving a tab | Capture its thumbnail (draw the `WebView` into a 360 × 270 bitmap, memory only), pause its media with `document.querySelectorAll('video,audio').forEach(m=>m.pause())`, then `WebView.onPause()` |
| Entering a tab | `WebView.onResume()`. If its `adBlockGeneration` differs from the current one (§3.12), reload it |
| Detection | Every live tab's `WebView` has its own clients (§3.1) and feeds the same session. The icon count and the **Videos found** list are **session-wide**, never per tab. Closing a tab does not remove its videos |
| Tab title | Page title, else the host. The Start page tab reads **New tab** |
| Closing a tab | **×** on its card, or Back (below). Its `WebView` is destroyed and its thumbnail dropped. Snackbar **Tab closed** with **Undo** for 5 s; the saved state is kept until then |
| Closing the last tab | From the switcher: a new Start-page tab replaces it, the browser stays open. By Back at its first page: the browser closes (§3.6) |
| Close all tabs | Switcher menu. Leaves one Start-page tab. Snackbar **All tabs closed** with **Undo** for 5 s |
| Back | In this order: leave fullscreen, close a sheet or the switcher; go back in the tab's history; at the tab's first page with other tabs open, close this tab and activate its opener (else the most recently used tab); with one tab left, close the browser |
| Desktop site | Per tab. The menu switch shows the active tab's value |
| Process death | Tab URLs, titles, openers, `desktopSite` and `activeTabId` are saved in `SavedStateHandle` on every navigation and in `onStop`. On return only the active tab loads; the others load when opened |
| Fetch Results, Downloads or Settings opened from the browser | Every tab stays as it is. Back restores the active tab with no reload (rule B12) |

**Limits that follow from this.** A tab that was not live restores its history but not the page's script state or the playback position of a video.

### 3.12 Ad Blocker

A switch in the browser's overflow menu, **Block ads**, next to **Desktop site**. It is global (all tabs), **on by default**, and kept in DataStore (`browser_block_ads`). Each change increments `adBlockGeneration`. The active tab reloads at once; other tabs reload when they are opened (§3.11).

**What it does**

| Layer | Behavior |
|---|---|
| Requests | In `shouldInterceptRequest` and the service-worker equivalent, **before** the detector: a request that is eligible (below) and matches the filter list gets an empty response (`WebResourceResponse`, status 204, `text/plain`, empty body) and is counted. The detector never sees it |
| Popups | `onCreateWindow` drops a window whose target matches the list, even after a user gesture (§3.11) |
| Cosmetic | `assets/adblock/cosmetic.css` is injected at document start in every frame through `addDocumentStartJavaScript` (one `<style>` element). It hides common ad containers such as `.adsbygoogle`, `[id^="google_ads"]` and `iframe[src*="doubleclick"]` |

**Eligible request (rule B16).** All of these hold: the switch is on; `isForMainFrame` is false; the request is third-party (its registrable domain differs from the top-frame page's); its host is not the page's own domain, `googlevideo.com`, `youtube.com` or `ytimg.com`.

**Matching.** A host set (a request host matches when it or any parent domain is in the set) plus a short list of third-party path rules (substring tests). Built into hash sets once, on a background thread at app start. Until it is ready nothing is blocked. Average cost per request ≤ 0.2 ms, no I/O, no per-request logging.

**Lists.** `assets/adblock/hosts.txt`, `rules.txt` and `cosmetic.css`, built at release time from EasyList and EasyPrivacy: host rules and third-party URL rules only, no scriptlets, no per-site exceptions. They change only with an app release. There is no in-app list update and no per-site allow list.

**Counter.** `blockedOnPage` per tab, reset when the tab's page group changes (§3.4). The menu row shows it (design spec §4). No URLs are logged. Counters to log: `ads.blocked`, `ads.popup.blocked`.

**What it does not do.** It cannot remove ads that YouTube serves inside the video stream, ads served from the page's own domain, or anti-ad-blocker walls. A site that breaks with the blocker on is fixed by switching **Block ads** off; the page reloads.

---

## 4. Screens

### 4.1 Home Screen

- Top app bar: **"Video Downloader"**
- URL field: full-width text field, placeholder **"Paste video or page URL"**, paste-icon affordance
- Primary button below it: **"Fetch"**
- Secondary button directly below Fetch: **"Open in Browser"**. Outlined, same width and height as Fetch, leading globe icon.
- Expandable row: **"Advanced Options"** with a chevron that flips on expand/collapse
- While the router retries (§2.1) the Fetch label shows **"Retrying (1 of 2)..."** then **"Retrying (2 of 2)..."**

**Open in Browser**

| URL field | Result |
|---|---|
| Empty | Opens the browser (§4.9) on its start page with the address bar focused |
| A valid URL (trimmed; `https://` added when there is no scheme) | Opens the browser and loads that URL |
| Text that is not a URL | Opens the browser and searches the text with the engine chosen in Settings |
| A Fetch is running | Button disabled |

Open in Browser stays enabled when the field is empty. It ignores Advanced Options; they apply to Fetch only.

**Fetch on a playlist link.** The playlist test (§2.5) runs first. A playlist opens the Playlist sheet (§4.10) over Home instead of Fetch Results. The button reads **Fetching...** until the check ends, and the Advanced Options headers go with every yt-dlp call for that playlist.

### 4.2 Advanced Options (expanded)

| Field | Placeholder |
|---|---|
| Origin | `https://example.com` |
| Referer | `https://example.com/page` |
| User-Agent | `Mozilla/5.0 …` |
| Cookie | `name=value; name2=value2` (multi-line) |
| Custom Headers | Repeatable Key / Value row pairs, **"+ Add Header"** under the list, **×** per row |

These feed the same **Fetch** button. A Cookie or Authorization header makes the router skip NewPipe (§2.1).

The expanded card starts with the caption **Advanced options apply to Fetch only. Open in Browser ignores them.**

### 4.3 Fetch Results Screen

| Block | Contents | Selection type |
|---|---|---|
| a. Mix (Audio + Video) | Server-provided combined streams **and** app-synthesized pairs of best video + best audio | Single-select, default = highest quality |
| b. Video | Video-only streams | Single-select |
| c. Audio | Audio-only streams | Single-select by default. Multi-select is allowed only when Settings → Multiple Audio Tracks is on |
| d. Subtitles | Tracks by language, with an auto-generated flag | Multi-select |
| e. Include Chapters | none | Checkbox, default unchecked |
| f. Include Thumbnail | none | Checkbox, default unchecked |

**Selection rule.** Selecting anything in (a) clears and dims (b) and (c). Selecting anything in (b) or (c) clears and dims (a). Video and Audio are not mutually exclusive with each other: pick one of each to remux them, or one alone for silent video or audio extraction. Exact copy is in design spec §6.

**Virtual mix (exact rule).**

- A pair is synthesized for a video-only stream only when no real Mix stream exists at that resolution. A resolution that already has a real Mix stream shows that stream only; no auto-merged pair is added for it. The pair uses the best audio-only stream. Best audio = highest bitrate; with Multiple Audio Tracks off, the default-language track.
- One pair per resolution. If several video-only streams share a resolution, pair the one that fits MP4 (H.264) when there is one, otherwise the one with the highest bitrate.
- Pairs are labeled `{res} (auto-merged)`. Real combined streams keep the plain label (`1080p`).
- Block (a) holds real and synthesized entries, sorted by effective resolution, highest first. Each resolution appears once.
- Example: Mix 720p, Video 1080p, Audio 256 kbps → block (a) lists `1080p (auto-merged)` then `720p`.
- Example: Mix 1080p, Video 1080p, Video 4K, Audio 128 kbps, Audio 256 kbps → block (a) lists `4K (auto-merged)` then `1080p`. The Video 1080p stream gets no pair because Mix 1080p exists.

**Multi-audio tracks.** With the setting on, several audio streams can be bundled into one MKV (`yt-dlp -f VIDEO+AUDIO1+AUDIO2 --audio-multistreams --merge-output-format mkv`, FFmpeg stream copy). With it off, Audio is single-select (selecting a second audio stream replaces the first) and only the primary track is offered.

**Container default.** MP4 when compatible (H.264/AAC), otherwise MKV.

The stream list comes from `Return Streams` in §2.1, whichever engine produced it. Bottom bar: **"Download"**, enabled once a valid selection exists.

### 4.4 Share-Intent Flow

Triggered from another app's share sheet. There is **one option**: the **Quick Download** sheet opens at once as a translucent activity over the source app, and the router starts (§2.1). When the router finds no stream, the sheet offers **Open in Internal Browser**.

**Input.** The first `http` or `https` URL found in `EXTRA_TEXT` (or `EXTRA_STREAM` text). No URL found → the sheet shows the error card **No link found in what you shared** with one button, **Close**.

**Playlist link.** When the shared URL is a playlist (§2.5) the sheet is the Playlist sheet (§4.10), with the caption **from {name}** and the video count. Source name, dismissing and the error cards below apply to it as well.

**Source name.** Read `Activity.getReferrer()`. When it is `android-app://{package}` and the package is not VidGrab, the name is that app's label from `PackageManager`. Otherwise the name is the host of the shared URL. The sheet caption is **from {name}**, for example **from YouTube**.

**Quick Download view**

- Title **"Quick Download"**, with **Video** and **Audio** tabs (design spec §7).
- Video tab: Mix entries only (real and auto-merged, §4.3), highest pre-selected. Audio tab: audio-only streams.
- Buttons **"Download"** and **"More Options"** (opens Fetch Results with the fetched list carried over, no re-fetch).
- Subtitles, chapters and thumbnail are chosen in More Options only.
- No Mix entry: best video-only stream labeled **"Video only — no audio available"**.
- While the router retries the sheet shows **Retrying (1 of 2)...** in place of the shimmer caption.
- System Back, a swipe down, the scrim and **×** dismiss the sheet. Dismissing creates no download.
- Back from Fetch Results (opened with More Options) returns to this sheet with the tab and selection kept.

**When no stream is found.** The stream list is replaced by an error card. The router result decides the card:

| Router result | Card title | Body | Buttons |
|---|---|---|---|
| 0 formats | **No downloadable streams found** | **Open the page in the browser and play the video. VidGrab will catch it.** | **Open in Internal Browser** (primary), **Close** |
| Extractor Error after the last fallback | **Couldn't read this video** | The engine's message, then **Open the page in the browser and play the video. VidGrab will catch it.** | **Open in Internal Browser** (primary), **Retry**, **Check for updates** |
| Permanent error (private, sign-in, age gate, geo-blocked, removed, DRM) | **Can't download this video** | The engine's message verbatim, then **Open the page in the browser and play the video. VidGrab will catch it.** | **Open in Internal Browser** (primary), **Close** |
| URL not recognized | **Couldn't recognize this link** | **Open the page in the browser and play the video. VidGrab will catch it.** | **Open in Internal Browser** (primary), **Try anyway as direct download**, **Close** |
| No internet | **No internet connection** | **Check your connection and try again.** | **Retry**, **Close** (no browser button: the browser needs the network too) |

- **Open in Internal Browser** is left out of every row above when the shared URL is itself a manifest or media file (§3.3 tests 6, 7 or 8 applied to the shared URL). A file link cannot be played as a page.
- Tapping **Open in Internal Browser** starts `MainActivity` with `FLAG_ACTIVITY_NEW_TASK` and the extra `browser_url`, then finishes the share activity. Home is not shown. The browser (§4.9) loads the shared URL and monitoring starts at once (§3).
- Back or × at the browser's first page closes the app and returns to the source app.

### 4.5 Detected Screen

Second tab in the bottom bar. It lists **only videos captured by the internal browser** (§3). Nothing from other apps. Nothing to turn on, so the screen has no banners and no permission prompts.

- Subtitle: **Videos caught by the internal browser**.
- Grouped by site: favicon (or letter tile), host, count chip such as **2 videos**. Most recently active site first, newest entry first inside a group.
- Card: thumbnail (poster, else gradient tile with a play icon), title, URL line without the scheme, kind chip, stream chip (`{n} streams`, shown once resolved, §3.5), duration chip when known, **Protected** chip when DRM was seen.
- Kind chip text: **HLS**, **DASH**, the file type for FILE and AUDIO entries (**MP4**, **WEBM**, **M4A**, **MP3**…), **Page** for PAGE entries.
- **Tap a card** → the Quick Download sheet (§4.4 view) opens over Detected for that video, from its stored stream list (§3.5), with the source caption **from {host}**. **More Options** opens Fetch Results; Back returns to the sheet, and Back from the sheet returns to Detected at the same scroll position. The entry's recorded headers (§3.5) are passed to the router and to the download.
- Three-dot menu: **Copy URL** (snackbar **Link copied**), **Share link**, **Open page in browser**, **Remove from list** (snackbar **Removed** with **Undo** for 5 s).
- Tab badge: count of entries not yet seen. It clears when the tab opens. Hidden at 0, capped at **9+**.

| Situation | Behavior |
|---|---|
| Same entry key again (§3.4) | Moves to the top of its group, headers refreshed, no duplicate card |
| Age | Cards older than 7 days are removed automatically |
| Group has no cards left | Group disappears |
| Nothing captured yet | Empty state: **No videos detected yet** / **Open a page in the browser and play a video. It will show up here.** Button **Open in Browser** |
| Opening the sheet fails with HTTP 403 or 410 (signed link expired) | The sheet's error card has **Open page in browser** as its primary button. It reopens the entry's page so a fresh link is caught. The card stays in the list |
| Opening the sheet fails for any other reason | Error card per §7 with **Open page in browser** as the primary button. The card stays in the list |
| **Open page in browser** | Opens the browser (§4.9) at the entry's page URL |

### 4.6 Download Manager / Queue Screen

Filter chips **All / Active / Completed / Failed**. Status lines:

- Active: `Downloading… 45% · 12.4 MB/s · ETA 1:32`
- Saving: `Saving... 80%`
- Completed: `Completed · 245 MB`
- Skipped: `Skipped · 1080p not available` (audio: `Skipped · 128 kbps not available`), `Skipped · No quality chosen`, `Skipped · Video unavailable`
- Failed: `Failed · Tap to retry`
- Paused: `Paused · 45%`

Actions: Pause/Resume, Cancel, Retry, Delete, Open, Share. Open, Share and Delete work on the stored URI (§2.4). A skipped item (§2.5) is listed under **Failed**; its actions are **Choose quality** (opens that video's Fetch Results with the normal **Download** button) and **Delete**. A finished YouTube item can carry the chip **SponsorBlock unavailable** or **SponsorBlock failed** (§4.11).

### 4.7 Settings Screen

| Section | Contents |
|---|---|
| **Browser** | **Search engine**: Google (default), DuckDuckGo, Bing. **Clear browsing data**: cookies, cache and site data of the in-app browser (confirm dialog in design spec §9). Detected and Downloads are not affected. |
| Multiple Audio Tracks | Toggle |
| SponsorBlock | Opens §4.11. Supporting text: **Off**, **All**, **Sponsor only**, **Recommended** or **Custom**. |
| Theme | Light (default) / Dark |
| Number of Threads | 1–32, default 4. Feeds yt-dlp `-N` and N_m3u8DL-RE `--thread-count`. |
| Storage Location | Default **Downloads** (saved to `Download/VidGrab`, listed in the Files app). Opens the system folder picker (SAF) for another folder. Rules in §2.4. |
| **Updates** | Opens §4.8. Supporting text: **Check for engine and app updates**, or **{n} updates available**, or **Restart to apply updates**. Trailing count chip when n > 0. |
| Contact Us | Subject **"App Feedback — v{versionName}"**, body placeholder **"Describe the issue or suggestion…"**, **"Send"** opens mailto with app, Android and device info appended. |
| About | App version, engine versions (yt-dlp, NewPipe Extractor, N_m3u8DL-RE, FFmpeg build), **WebView version** (from `WebView.getCurrentWebViewPackage()`), open-source licenses |

### 4.8 Updates Screen

Reached from Settings → Updates. Four components: three engines and the app. Full layout, copy and states are in design spec §10. Behavior in short:

| Item | Behavior |
|---|---|
| **Check for updates** | Checks all four in parallel (§8.2). Each row shows its own spinner and result. |
| Engine row (yt-dlp, NewPipe Extractor, N_m3u8DL-RE) | Shows `installed → latest`, size, **Update**. After download and verification the row says **Restart to apply**. |
| App row | Shows `installed → latest`, size, **Download**. After verification the row says **Ready to install** with **Install**, which hands off to Android's installer. |
| **Restart app** bar | Appears when at least one engine is staged. Restarting applies every staged engine (§8.4). |
| Auto-check | Opening the screen checks if the last check was > 12 h ago. Pull-to-refresh forces a check. |

### 4.9 Browser Screen

Full screen, no bottom bar. Opened from Home (**Open in Browser**), from the Quick Download sheet's error card (**Open in Internal Browser**, §4.4) or from Detected (**Open page in browser**). Monitoring is on from the first request (§3).

| Part | Behavior |
|---|---|
| Top bar | **×** (Close browser) · address field · **download icon with count** · **tabs button** · overflow ⋮ |
| Address field | Placeholder **Search or enter link**. Shows lock icon + host while idle; tap shows the full URL, selected, with the keyboard. Go loads a URL or searches text (§3.2) |
| Page load line | 2 dp line under the top bar while a page loads |
| Tabs button | A rounded-square outline holding the number of open tabs (1 to 10), between the download icon and ⋮. Opens the tab switcher (§3.11). Content description **{n} tabs** |
| Tab switcher | A full-screen grid of tab cards. Tap a card to open that tab, **+** adds a tab, **×** on a card closes it, ⋮ → **Close all tabs**. Rules in §3.11, layout in design spec §4 |
| Start page | No page loaded: title **Open any video page**, body **Type a link or search above. Play a video and VidGrab will catch it.** Address field focused |
| Download icon | Count = **videos** found in this browser session (§3.4), hidden at 0, capped at **9+**. Content description **{n} videos found**, or **No videos found yet** at 0 |
| New video found | Icon scales 1 → 1.2 → 1 (300 ms) with a light haptic tick. The first video of a browser session also shows the tip **Video found. Tap to download.** for 3 s |
| Tap the icon, 0 videos | Sheet **Nothing found yet** / **Play the video on this page. Videos VidGrab catches show up here.** Buttons **Fetch this page** (runs the router on the page URL and opens its Quick Download sheet; the entry is added to the list) and **Close** |
| Tap the icon, 1 video | The Quick Download sheet opens at once for that video (no list in between) |
| Tap the icon, 2 or more videos | Sheet **Videos found** with a count chip (**{n} videos**). **One row per video, never per stream.** Row: thumbnail with duration chip, the video's title, then `{host} · {n} streams · up to {res}` (§3.5). Rows that are still resolving read **Reading streams...**; failed ones read **Tap to load streams** |
| Tap a row (several videos: icon → list → choose a video → Quick Download sheet) | The Quick Download sheet for that video (§4.4 view, source caption **from {host}**, built from the stored stream list). Back from the sheet returns to the list |
| Quick Download sheet in the browser | **Download** → sheet closes, snackbar **Added to downloads** with **View** (opens Downloads). **More Options** → Fetch Results over the browser with the list carried over; Back returns to the sheet with its tab and selection kept; Back again returns to the list (or to the page when the sheet was opened for a single video) |
| Overflow menu | Row of two icon buttons **Forward**, **Reload**; then **New tab**, **Fetch this page**, **Desktop site** (switch, per tab), **Block ads** (switch, all tabs, §3.12; caption **{n} blocked on this page**, or **Nothing blocked yet** at 0, none while off), **Copy link** (snackbar **Link copied**), **Share link**, **Open in other browser** (`ACTION_VIEW`) |
| Back | Rules in §3.11: leaves fullscreen or closes a sheet or the switcher; goes back in the tab's history; at a tab's first page closes that tab when others are open; with one tab left it closes the browser. When the browser closes after a share's error card, the app closes too and returns to the source app. Otherwise it returns to the screen the browser was opened from |
| Fullscreen video | Rule B13. Top bar hidden while fullscreen |
| Offline | Error view: **No internet connection** / **Check your connection and try again.** Button **Retry** |
| Page error | Error view: **Couldn't open this page** / the WebView's error description. Button **Retry** |
| Invalid certificate | Error view: **This connection isn't private** / **The site's security certificate can't be trusted, so VidGrab won't open it.** Button **Go back**. There is no way to continue (rule B9) |
| Blocked navigation | Snackbar **Blocked a link that tries to open another app** |
| Blocked file download | Snackbar **VidGrab only downloads video and audio** |

**What the Quick Download sheet lists for the example in §3.5**

| Video | Video tab | Audio tab | Fetch Results (More Options) |
|---|---|---|---|
| Abcd (4 streams) | `1080p (auto-merged)` Best, pre-selected · `720p` | `256 kbps` | Mix: 1080p (auto-merged), 720p · Video: 1080p · Audio: 256 kbps · Subtitles: English |
| xyz (7 streams) | `4K (auto-merged)` Best, pre-selected · `1080p` | `256 kbps` Best, pre-selected · `128 kbps` | Mix: 4K (auto-merged), 1080p · Video: 4K, 1080p · Audio: 256 kbps, 128 kbps · Subtitles: English, Hindi |

In the browser the Quick Download sheet's error card (§7) shows **Reload page** instead of a browser button when a link has expired (HTTP 403 or 410): it reloads the page so a fresh link is caught.

### 4.10 Playlist Screens

One sheet and three screens. Logic is in §2.5; exact copy and layout are in design spec §14.

| Screen | Opens from | Shows | Leads to |
|---|---|---|---|
| Playlist sheet | A playlist link from Share, Home **Fetch**, or **Fetch this page** | The default qualities (§2.5), no analysis. Buttons **More Options** and **Download** | **Download** queues every video. **More Options** opens Playlist Fetch Results |
| Playlist Fetch Results | **More Options** | Runs the analysis (§2.5), then lists the qualities common to all videos. Buttons **Video-wise quality** and **Download** | **Download** queues every video at the chosen quality. **Video-wise quality** opens the video list |
| Video-wise quality | **Video-wise quality** | One row per video with its quality. Button **Start download** | A row opens that video's Fetch Results. **Start download** queues the videos |
| Fetch Results for one video | A row in the list | The screen of §4.3 for that video, parsed with yt-dlp only. Bottom button **Save** | **Save** returns to the list with the row updated |

**Rules**

- **Back chain.** Fetch Results for one video → Video-wise quality → Playlist Fetch Results → Playlist sheet → the screen it came from. Every step keeps its selections. Back from the sheet dismisses it and creates no download.
- **Starting values.** Playlist Fetch Results pre-selects the sheet's choice when it is in the common list, otherwise the highest common video quality. In Video-wise quality every row starts with the playlist-wide choice.
- **One selection.** In Playlist Fetch Results a row in **Video** clears **Audio** and the other way round.
- **No subtitles in the playlist-wide screen.** Subtitles are chosen per video, in that video's Fetch Results. Include Chapters and Include Thumbnail are shown in both.
- **Start download** needs at least 1 row with a quality. Rows with none are skipped (`Skipped · No quality chosen`) and the screen says how many.
- **Save** stores the video's full selection (streams, subtitles, chapters, thumbnail) as an override for that video only.
- **Download from a sheet or screen** returns to Downloads when it was opened from Home or the browser, or finishes the share activity, and shows the snackbar **{n} videos added to downloads** with **View** (in a share: a toast of the same text).
- A video row that is **Couldn't read** retries the analysis when tapped, then opens its Fetch Results.

### 4.11 SponsorBlock

Removes or marks community-submitted segments (sponsors, intros, reminders) in **YouTube** downloads. Exact copy and layout are in design spec §15.

**Settings.** DataStore keys `sponsorblock_enabled` (default `false`), `sponsorblock_mode` (`ALL`, `SPONSOR`, `RECOMMENDED`, `CUSTOM`; default `RECOMMENDED`, used once the switch is on) and `sponsorblock_custom` (category → `OFF`, `REMOVE`, `CHAPTER`). The first time **More options** opens, `sponsorblock_custom` is a copy of Recommended. Choosing a preset never changes it.

**Categories**

| Name (exact) | yt-dlp id | Remove | Add as chapter |
|---|---|---|---|
| Sponsor | `sponsor` | yes | yes |
| Unpaid/Self promotion | `selfpromo` | yes | yes |
| Interaction reminder | `interaction` | yes | yes |
| Intermission/Intro animation | `intro` | yes | yes |
| Endcards/Credits | `outro` | yes | yes |
| Preview/Recap | `preview` | yes | yes |
| Filler tangent/Jokes | `filler` | yes | yes |
| Non-music section | `music_offtopic` | yes | yes |
| Highlight | `poi_highlight` | no (it marks a point, not a segment) | yes |

**Presets** (explicit lists, never yt-dlp aliases, so a yt-dlp update cannot change them)

| Option | Remove | Add as chapter |
|---|---|---|
| All | sponsor, selfpromo, interaction, intro, outro, preview, filler, music_offtopic | none |
| Sponsor only | sponsor | none |
| Recommended | every removable type except filler | none |
| More options (`CUSTOM`) | categories set to **Remove** | categories set to **Add as chapter** |

**What a download does**

- **When it applies.** The switch is on, the link is a YouTube video (`youtube.com`, `m.youtube.com`, `music.youtube.com`, `youtu.be`) and a video ID was found. Any other link ignores the setting. It covers video and audio-only downloads and every item of a playlist.
- **Engine.** The router skips NewPipe (§2.1), and the parse and the download both use yt-dlp, so one engine knows the video ID and the format IDs. Flags: `--sponsorblock-remove {list}` when the remove list is not empty; `--sponsorblock-mark {list}` when the chapter list is not empty; `--embed-chapters` when the chapter list is not empty or Include Chapters is checked (the video's own chapters are embedded too).
- **Cutting.** yt-dlp's post-processor cuts with FFmpeg **stream copy**, no re-encode (§2.2). Cuts land on keyframes, so a cut can start or end a few seconds early or late. The SponsorBlock screen says so.
- **Network.** yt-dlp asks `https://sponsor.ajay.app` for segments using the first 4 hex characters of the SHA-256 of the video ID and filters the answer locally. No cookie, no account. Nothing is sent unless the rule above applies.
- **Fails soft.** API unreachable → the download completes uncut and the card gets the chip **SponsorBlock unavailable**. No segments for the video → nothing changes, no chip. The cut step fails → one retry without SponsorBlock flags, and the chip **SponsorBlock failed**.
- **Sizes.** Sizes and durations in the Quick Download sheet and Fetch Results are those of the uncut video.
- **FFmpeg build.** yt-dlp's post-processor expects `ffmpeg` and `ffprobe`. Check on a device that the chosen build provides both (device-dependent, like §8.4).
- **Attribution.** The SponsorBlock screen footer and **Open-source licenses** state: SponsorBlock data, sponsor.ajay.app, CC BY-NC-SA 4.0.

**Acceptance**

| Test | Pass when |
|---|---|
| Switch on, Recommended, download a YouTube video that has sponsor segments | The saved file is shorter by the segment length (± a few seconds) |
| Set Sponsor to **Add as chapter** (More options) | The file has chapters named after the segment, nothing is cut |
| Download a Vimeo link with the switch on | Normal download, no SponsorBlock request |
| Airplane mode after the parse, SponsorBlock on | The file completes uncut and shows **SponsorBlock unavailable** |
| Open **More options**, change one dropdown | The screen stays in More options. Settings reads **Custom** |

---

## 5. Notification Channels

| Channel ID | Name | Importance | Used for |
|---|---|---|---|
| `download_progress` | Download Progress | Low (silent, ongoing) | Foreground-service progress while a download runs |
| `download_complete` | Download Complete | Default | Success/failure per finished download |
| `updates` | Updates | Low | **Update ready to install** (app), **Restart to apply** (engines), **VidGrab updated** after an install |

**Playlist downloads.** Playlist items post no per-video completion notification. When the last item ends, one notification on `download_complete` reads **Playlist finished** with the text `{playlist title} · {saved} saved, {skipped} skipped, {failed} failed` (zero parts left out, except saved). Tapping it opens Downloads.

The browser raises no notification: detection shows on the browser's download icon and in Detected.

---

## 6. Permissions

| Permission | Why |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Downloading, the browser, offline checks |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_DATA_SYNC` | Download service (`dataSync`). On Android 15 it has a 6-hour limit per 24 h; `onTimeout()` pauses downloads (§7) |
| `POST_NOTIFICATIONS` (Android 13+) | Every notification in §5 |
| `WRITE_EXTERNAL_STORAGE` with `android:maxSdkVersion="28"` | Saving to Downloads on Android 8 and 9 only (§2.4). Requested at the first Download on those versions |
| `REQUEST_INSTALL_PACKAGES` | Install app updates. The user must also allow **Install unknown apps** for VidGrab (§8.5) |

Storage follows §2.4: `MediaStore` on Android 10 to 16, SAF for a picked folder. Do not request `MANAGE_EXTERNAL_STORAGE`, `READ_MEDIA_*` or `READ_EXTERNAL_STORAGE`. Tabs, the ad blocker, playlists and SponsorBlock add no permission.

The browser needs no permission beyond `INTERNET`. Pages cannot request camera, microphone, location or notifications (rule B9). The share sheet is a translucent activity and needs no overlay permission.

---

## 7. Edge Cases & Error States

**Router and parsing**

| Scenario | Behavior |
|---|---|
| Final failure in §2.1 ("No Fallback") | Error card title **Couldn't read this video**, body = the engine's message, buttons **Retry** and **Check for updates** (plus the origin button below) |
| Permanent error (private, sign-in, geo-blocked, removed, DRM) | No retries. Title **Can't download this video** + the engine's message verbatim |
| Transient error | Retries per §2.1, with the visible retry label |
| URL matches nothing and is not a direct media/manifest link | **"Couldn't recognize this link"** + **Try anyway as direct download** |
| Extraction succeeds with 0 formats | **"No downloadable streams found"** |
| Resume after the app was killed and the stream URL expired (HTTP 403/410 on resume) | Re-run the router, match the same format class, continue from the last byte/segment |
| N_m3u8DL-RE parse fails on a DRM manifest | Falls to yt-dlp; if that also fails: Extractor Error with the DRM message |
| Permanent sign-in or age-gate error on an entry from a NewPipe stream page | Error card gets **Retry with browser cookies** (§3.5) |

**Which extra button the Quick Download sheet's error card carries, by where it was opened**

| Opened from | No-stream outcomes (§4.4 table) | HTTP 403 or 410 (link expired) |
|---|---|---|
| Share | **Open in Internal Browser** | Not applicable (a fresh share resolves fresh links) |
| Detected | **Open page in browser** | **Open page in browser** |
| Browser | None (the user is already on the page) | **Reload page** |

**In-app browser and detection**

| Scenario | Behavior |
|---|---|
| Offline when a page loads | Error view **No internet connection** (§4.9) |
| Page fails to load | Error view **Couldn't open this page** with Retry |
| Invalid or untrusted certificate | Error view **This connection isn't private**, no way to continue (rule B9) |
| Page redirects to `intent:`, `market:`, `tel:`, `mailto:`, `file:` or `content:` | Blocked, snackbar **Blocked a link that tries to open another app** |
| Page opens a pop-up window | Loaded in the same view when a user gesture caused it, otherwise dropped |
| Page asks for camera, microphone, location or notifications | Denied silently |
| Page starts a download that is not video, audio or a manifest | Blocked, snackbar **VidGrab only downloads video and audio** |
| Page starts a video or audio download | Becomes an entry (§3.3). Nothing is saved by the WebView |
| Video plays from a `blob:` source and no network request qualifies | Fallback PAGE entry (§3.3) |
| DRM detected | Entries get the **Protected** chip. Opening one runs the router; DRM errors follow the table above |
| Same video detected again, token refreshed | One entry, count unchanged (§3.4) |
| A master manifest turns out to list the variants already captured | The variant entries are deleted, the count drops (§3.5) |
| Resolution finds 0 streams | The entry is deleted and the count drops (§3.5) |
| More than 30 entries on one page group, or 200 in total | The oldest are removed first |
| Browser closed while a probe or a resolution is running | Cancelled, result dropped |
| App sent to the background while a page plays | Page pauses (§3.6) |
| Old WebView without the page-observer features | Network observer only, no error shown (§3.9) |
| Share received with no link in it | **No link found in what you shared** (§4.4) |
| Shared link is a manifest or media file and Quick Download fails | Error card without **Open in Internal Browser** (§4.4) |

**Playlists (§2.5)**

| Scenario | Behavior |
|---|---|
| The list cannot be read | The router's card for that failure (§4.4) |
| 0 entries | **This playlist is empty** / **There are no videos to download.** |
| Every entry unavailable | **No videos can be downloaded** / **Every video in this playlist is private, removed or blocked in your region.** |
| First playable video has 0 streams | **No downloadable streams found** (§4.4) |
| More than 500 videos | The first 500 only. Caption **Only the first 500 videos are included.** |
| Analysis: a video fails or times out | The video is **Couldn't read**, left out of the common list, and a banner offers **Retry** |
| Analysis: the user presses Back | The work stops and the sheet returns. Finished lists stay cached |
| No quality is common to all videos | The blocks say so. **Video-wise quality** stays available |
| The chosen quality is missing for a video | That video is skipped. No other quality is downloaded in its place |
| A video turns private or is removed after the list was read | `Skipped · Video unavailable` |
| A playlist link is shared while another playlist downloads | Its own sheet opens. Both queues run |

**SponsorBlock (§4.11)**

| Scenario | Behavior |
|---|---|
| API unreachable | The download completes uncut. Chip **SponsorBlock unavailable** |
| The video has no segments | Nothing changes, no chip |
| The cut step fails | One retry without SponsorBlock flags. Chip **SponsorBlock failed** |
| The link is not YouTube | The setting is ignored |
| Switch on and every category set to Off in More options | Downloads are not changed. The screen says so (design spec §15) |

**Tabs and ad blocker (§3.11, §3.12)**

| Scenario | Behavior |
|---|---|
| New tab at 10 tabs | Snackbar **Tab limit reached. Close a tab to open another.** |
| A page asks for a new window at 10 tabs | It loads in the current tab, no message |
| `onTrimMemory` reports `TRIM_MEMORY_RUNNING_LOW` or worse | Every live tab except the active one saves its state and is destroyed |
| The ad blocker breaks a page | Switch **Block ads** off in the menu. The page reloads |
| **Block ads** is switched while a sheet is open | The sheet stays. The page reloads behind it |

**Downloads**

| Scenario | Behavior |
|---|---|
| Network drops mid-download | Auto-retry with backoff (3 attempts); then **Failed · Tap to retry** |
| Incompatible codecs for MP4 | Switch to MKV silently |
| Storage full | Block before start: **"Not enough storage space"** with size needed (2 × the estimated size, §2.4) |
| Duplicate filename | `Title (1).mp4`; never overwrite |
| Picked folder no longer available | Save to Downloads, reset the setting, snackbar **Your chosen folder isn't available. Saving to Downloads instead.** (§2.4) |
| Storage permission denied (Android 8 and 9) | The download does not start. Snackbar **Storage permission is needed to save files.** with **Allow** |
| Killed while saving | Item reappears **Paused · 100%**; Resume repeats the save from the staged file (§2.4) |
| App killed mid-download | Item reappears **Paused**, resumes from last segment/byte |
| Android 15 `dataSync` 6-hour limit | `onTimeout()` pauses downloads, notification **Downloads paused — tap to resume** |
| Share intent while a Fetch is in progress | Both proceed as separate items |

**Updates (see §8)**

| Scenario | Behavior |
|---|---|
| Offline when checking | Rows show **Couldn't check**; summary **No internet connection** |
| GitHub rate limit (HTTP 403, `X-RateLimit-Remaining: 0`) | **Couldn't check right now. Try again later.** Honour `X-RateLimit-Reset` for the next auto-check |
| Download interrupted | Resume with HTTP Range; after 3 failures row shows **Download failed · Tap to retry** |
| SHA-256 mismatch | Delete the file; row shows **Can't verify this update**; never apply |
| Asset has no checksum available | Same: refuse to apply |
| Staged update + app killed before restart | Applied automatically on the next launch (§8.4) |
| New engine fails its smoke test | Roll back to the previous version; row **Update failed**, helper **Rolled back to {previous}** |
| Downgrade offered (latest < installed) | Ignore; row shows **Up to date** |
| Less than 2× payload size free | **Not enough storage space** on that row |
| App update signed with a different key | Installer fails: **Update couldn't be installed. It's signed differently — uninstall and reinstall the app.** |
| User cancels the Android installer | Row returns to **Ready to install** |

---

## 8. Update System

### 8.1 What Updates and How

| Component | Version source (check) | How it is delivered | Takes effect | Fallback |
|---|---|---|---|---|
| **yt-dlp** | GitHub `yt-dlp/yt-dlp` releases/latest (stable tag, e.g. `2026.10.26`). Installed: `YoutubeDL.getInstance().version(context)` | The library's own updater: `updateYoutubeDL(context, UpdateChannel.STABLE)`. Check the returned status (`DONE` / `ALREADY_UP_TO_DATE`) in the pinned library version. | After **app restart** | The library keeps the bundled copy; roll back by deleting the updated folder |
| **NewPipe Extractor** | GitHub `TeamNewPipe/NewPipeExtractor` releases/latest (tag like `v0.26.5`). Installed: `engines.json` or the payload manifest | The extractor is compiled into the APK, so a runtime update needs a **dex payload**: CI builds `newpipe-extractor-<tag>.dex.jar` + digest from each upstream tag and attaches it to the app's own release. The app loads it with `DexClassLoader` (child-first), file set read-only (Android 14 requires dynamically loaded code to be read-only). | After **app restart** | Bundled extractor. If no payload exists for the new tag, the row shows **Updates with the app** |
| **N_m3u8DL-RE** | GitHub `nilaoda/N_m3u8DL-RE` releases/latest. Installed: `engines.json` or the payload manifest | Download the asset whose name contains `bionic-arm64`, extract, verify. The **exec probe** (below) decides if it can run. | After **app restart** | If the probe fails: **Updates with the app** |
| **App (VidGrab)** | The app repo's GitHub releases/latest (`{owner}/{repo}`); compare `versionCode` | APK asset downloaded, verified, then installed by Android's `PackageInstaller` | After the user confirms the Android installer | none |
| FFmpeg | none | Ships with the app; no row | With app updates | none |

**Exec probe for N_m3u8DL-RE.** Targeting API 29+ blocks `execve` on files in the app's data folder. After a download, test in this order and cache the winner per `SDK_INT + Build.FINGERPRINT`:

1. Run `<file> --version` directly.
2. Run `/system/bin/linker64 <file> --version`.
3. Neither works → mark the engine **bundled-only** and delete the payload.

The probe must run before the row can say **Restart to apply**. This is a device-dependent behavior; test it on at least one Android 13, 14 and 15 phone.

### 8.2 Check Flow

```
User taps Check for updates (or screen opens and last check > 12 h)
  → 4 checks in parallel, 10 s timeout each, ETag cached
  → each row: Checking... → Up to date | Update available | Couldn't check
  → store lastCheckedAt, results, ETags
```

- Unauthenticated GitHub API allows 60 requests per hour per IP. Use `If-None-Match` with the stored ETag and a minimum 12 h gap for automatic checks. A manual check ignores the gap but still sends the ETag.
- Version compare: yt-dlp by numeric parts of `YYYY.MM.DD`; others by semantic version. Never offer a lower version than installed.
- Updates are checked only when the user taps **Check for updates** or opens the screen after 12 h. There are no background checks and no automatic downloads.

### 8.3 Download, Verify, Stage

1. Free space ≥ 2 × payload size, else stop with **Not enough storage space**.
2. Download over HTTPS with Range resume into `cacheDir/updates/<component>/<version>/`. Progress feeds the row's bar.
3. Verify size and **SHA-256**. Source of the hash, in order: the release asset's `digest` field (`sha256:…`), then a `SHA256SUMS`-style asset. If neither exists: refuse to apply.
4. Move to `filesDir/updates/staging/<component>/<version>/` and write `staged.json` (`version`, `sha256`, `stagedAt`, `probe`).
5. Row state becomes **Restart to apply** (engines) or **Ready to install** (app).

yt-dlp is the exception: the library downloads and installs it itself (§8.1), so the row goes `Downloading → Restart to apply` without steps 3–4.

### 8.4 Apply Engines on Restart

On every process start, `EngineBootstrap` runs **before any engine initializes** (in `VideoDownloaderApp.onCreate`):

```
for each staged component:
    verify sha256 again
    atomically rename staging/<v> → engines/<c>/current   (keep old as engines/<c>/previous)
    run smoke test: yt-dlp --version | n3u8dl --version | load extractor class + parse a fixed offline sample
    pass  → delete previous after 7 days, record Applied(version)
    fail  → rename previous back to current, record RolledBack(version, reason)
```

- **Restart app** (the bar): stop `DownloadForegroundService` and close the browser, start `MainActivity` with `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK`, then kill the process. If downloads are active, confirm first (design spec §10). They return as Paused and resume.
- If the user kills the app instead of tapping Restart, the next launch applies the staged updates anyway.
- After a restart the browser is closed and Detected is kept.
- After the first launch with an Applied or RolledBack record: a snackbar, then the record is cleared.
- **yt-dlp has no staging folder** (the library installs it itself, §8.3). For yt-dlp the loop runs only the smoke test (`yt-dlp --version`). If it fails, delete the library's updated yt-dlp folder so the bundled copy is used, and record RolledBack.

### 8.5 App Update (installation needed)

```
Download APK → verify → check install permission → PackageInstaller session → system confirm → app replaced
```

1. **Verify before installing:** SHA-256 (§8.3); `versionCode` > installed; package name equals `com.videodownloader.app`; the APK's signing certificate equals the installed app's (`PackageManager.getPackageArchiveInfo(path, GET_SIGNING_CERTIFICATES)` vs. own `signingInfo`). Any mismatch: delete and show **Can't verify this update**.
2. **Permission:** if `packageManager.canRequestPackageInstalls()` is false, show the permission dialog (design spec §10) and open `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` with `package:<our package>`. On return, re-check; if still false, snackbar **Permission not granted. Updates can't be installed.**
3. **Install:** `PackageInstaller` session, `MODE_FULL_INSTALL`, write the APK, `commit()` with an `IntentSender` to `InstallResultReceiver`. On `STATUS_PENDING_USER_ACTION` start the confirm intent (Android's dialog). Silent installs are not attempted.
4. **Result handling**

| Status | Behavior |
|---|---|
| `STATUS_SUCCESS` | The system replaces and kills the app. On `ACTION_MY_PACKAGE_REPLACED` post **VidGrab updated — tap to open** (channel `updates`) |
| `STATUS_FAILURE_ABORTED` | User cancelled → row back to **Ready to install** |
| `STATUS_FAILURE_CONFLICT` / `STATUS_FAILURE_INCOMPATIBLE` | Signature or version problem → copy in §7 |
| `STATUS_FAILURE_STORAGE` | **Not enough storage space** |
| Other | **Couldn't install the update. Try again.** + Retry |

5. Delete the APK from `cacheDir` after success, or after 7 days.

### 8.6 State Machine (per component)

```
Idle → Checking → UpToDate
                → UpdateAvailable → Downloading → Verifying → ReadyToApply   (engines)  → [restart] → Applied | RolledBack
                                                            → ReadyToInstall (app)      → Installing  → [replaced]
                → CheckFailed
Downloading/Verifying → Failed (tap to retry)
UpdateAvailable (no payload / exec probe failed) → BundledOnly
```

---

## 9. Distribution Notes

- Google Play policy generally prohibits apps that facilitate downloading from platforms like YouTube. Distribute by direct APK, F-Droid or GitHub Releases. Plan for self-update (§8) accordingly.
- Keep one release signing key forever. A changed key makes every in-app update fail (§7).
- Publish a `SHA256SUMS` file (or rely on the GitHub `digest` field) with every release asset.
- Firebase Crashlytics/Analytics are optional.

---

## 10. Out of Scope

- Clipboard auto-detection
- Subfolders or numbering for playlist downloads
- SponsorBlock for sites other than YouTube; frame-exact cuts (they would need re-encoding)
- Subtitle embedding (sidecar only)
- Scheduled / Wi-Fi-only downloads
- Background (WorkManager) update checks and automatic update downloads
- Update channels (nightly/master) for yt-dlp
- Silent app updates
- Watching other apps' traffic: videos are detected only inside the in-app browser
- Bookmarks, history, private mode, per-site ad-blocker exceptions, in-app filter-list updates, downloads of non-media files
- A **Clear all** action on Detected
