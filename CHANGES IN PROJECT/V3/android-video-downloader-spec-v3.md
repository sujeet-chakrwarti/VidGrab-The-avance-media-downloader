# Android Video Downloader — App Specification (v3)

**Platform:** Android · Kotlin · Jetpack Compose · Material 3 · minSdk 26 · targetSdk 34 · arm64-v8a
**Theme:** Light by default, manual toggle to Dark in Settings
**Engines:** NewPipe Extractor (fast extraction: YouTube, SoundCloud, PeerTube, Bandcamp, media.ccc.de) · yt-dlp (all other sites + progressive downloads) · N_m3u8DL-RE (HLS `.m3u8` / DASH `.mpd`) · FFmpeg (remux/mux only — no re-encode)
**Browser:** Android System WebView through `androidx.webkit`, hosted inside the app. It replaces Background Fetching.
**Project:** VidGrab (`com.videodownloader.app`) — v3 changes v2 (v2 matched commit `3eafb86`)
**Updated:** 23 Nov 2026 (v3.0, see §0)

---

## 0. What Changed in v3

1. **Removed: Background Fetching, the certificate system and the VPN/MITM system.** Gone: the Enable switch, the Apps to Monitor picker, `VpnService`, the TUN relay, TLS interception, CA generation and install steps, learned-bypass and pinned-app logic, playback signals, the watchdog, v2 rules P1–P13, the Video Detected notification, the `vpn_service` and `video_detected` channels, and every permission that only they needed (§6).
2. **Added: in-app browser (§3, §4.9).** One WebView inside the app. Because the app is the client, it sees every request before the request is sent, so HTTPS needs no certificate and no VPN. Monitoring is continuous while the browser is open and stops when it closes.
3. **Share (§4.4).** A shared link first shows two options: **Quick Download** and **Open in Internal Browser**. Quick Download is the v2 popup, unchanged.
4. **Home (§4.1).** New **Open in Browser** button directly below **Fetch**.
5. **Browser download icon (§4.9).** A small download icon with a count in the browser's top bar. Tapping it lists the videos found on the current page.
6. **Detected (§4.5).** Shows only videos captured by the internal browser, grouped by site.
7. **Router (§2.1) is unchanged.** The three v2 calls stay: one fallback attempt with no retries, retries only for transient errors, and a Cookie or Authorization header skips NewPipe. §3.5 says what a browser capture hands to the router.
8. **Security flag — still applies after the removal.** `current_vd_ca.p12` (CA private key) and `download_VidGrab_CA.crt` are still in your repo and its history, and the CA is still trusted on every phone where you installed it. Delete both files, purge history with `git filter-repo`, add `*.p12` and `*.crt` to `.gitignore`, and uninstall the CA from every test phone (§3.11).
9. **Where your message was silent, I made these calls — change any:**
   - The browser is a single tab. No tabs, bookmarks, history or private mode (§10).
   - The share chooser fetches nothing until the user picks an option.
   - **Open in Browser** ignores Advanced Options. Text in the field that is not a URL is searched; the engine is a new Settings row, default Google.
   - For pages that NewPipe treats as a stream (YouTube watch pages), the capture is the page URL, not the signed `googlevideo.com` links. It is sent without cookies so NewPipe stays eligible. A sign-in error offers **Retry with browser cookies** (§3.5).
   - A shared link that is itself a manifest or media file cannot open in the browser. Only Quick Download is offered (§4.4).
   - Removed with the feature: the Video Detected notification (the browser icon replaces it), the accessibility-service permission, `SYSTEM_ALERT_WINDOW`, the battery-optimization exemption and the boot receiver (§6). If you use any of them for something else, keep it and tell me.
   - New Settings rows **Search engine** and **Clear browsing data**. About also shows the WebView version (§4.7).
10. **Kept from v2:** symmetric Mix vs. Video/Audio rule, virtual mix, multi-audio-track MKV rule, Download Manager, Updates (§4.8, §8), notification channels for downloads and updates, license notes.

---

## 1. Overview

A multi-source Android video downloader. Three ways in: paste a URL on Home, share a link to the app from another app, or open a page in the in-app browser, which catches the videos it plays. Every path ends at the same router (§2.1), the same stream-selection logic and the same download engines.

---

## 2. Engine Architecture

### 2.1 Download Router (from your flowchart)

```
Detected / Shared / Pasted URL
        │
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
| Contains `.m3u8` or `.mpd`? | Case-insensitive substring test on the full URL string, including the query. `https://cdn.x.com/a/master.M3U8?token=1` matches. `.ism`, `.f4m` and content-type sniffing are **not** part of this test. |
| Domain supported by NewPipe? | `NewPipe.getServiceByUrl(url)` returns a service. Services: YouTube (`youtube.com`, `m.youtube.com`, `music.youtube.com`, `youtu.be`), SoundCloud, media.ccc.de, Bandcamp, and PeerTube instances NewPipe knows. A thrown `ExtractionException` means "not supported". |
| Skip NewPipe | Advanced Options holds a Cookie or an Authorization header → treat as "No" and go to yt-dlp (kept from v2; browser captures follow §3.5). |

**Parse outcomes**

| Engine | Success = | Failed = | On failure |
|---|---|---|---|
| N_m3u8DL-RE | Manifest parsed, ≥ 1 stream listed | Non-zero exit, parse error, 0 streams, 30 s timeout | Fallback to yt-dlp, one attempt, no retry |
| NewPipe Extractor | `StreamInfo` returned with ≥ 1 stream | Any `ExtractionException`, `ReCaptchaException`, `IOException`, 0 streams, 20 s timeout | Fallback to yt-dlp, one attempt, no retry |
| yt-dlp (primary path) | `--dump-single-json` returns ≥ 1 format | Non-zero exit, 0 formats, 60 s timeout | Retry with Backoff |
| yt-dlp (fallback path) | Same as above | Same as above | **Terminal** — Extractor Error (no retry, no third engine) |

**Retry with Backoff (max 2 retries = 3 attempts in total)**

| Attempt | Wait before it | Condition |
|---|---|---|
| 1 | none | — |
| 2 | 2 s + 0–500 ms jitter | previous failure was transient |
| 3 | 5 s + 0–500 ms jitter | previous failure was transient |

- **Transient (retry):** socket/read timeout, DNS failure, connection reset, HTTP 429, HTTP 5xx, yt-dlp "Unable to download webpage".
- **Permanent (stop immediately, skip remaining retries):** private video, sign-in required, age gate without cookies, geo-blocked, removed/unavailable, unsupported URL, DRM-protected. These go straight to the terminal state with the underlying message.
- The UI shows the retry count while waiting (§9 in the design spec: `Retrying (1 of 2)...`).

**Terminal state "No Fallback (Stop / Extractor Error)"**

- Stop all parsing for this URL. No other engine is tried.
- Surface the engine's own message (do not paraphrase it).
- Offer two actions: **Retry** and **Check for updates** (opens Settings → Updates, because extractor breakage is usually fixed by a newer yt-dlp or NewPipe).

**Download phase — who downloads what was parsed**

| Parsed by | Downloaded by | Notes |
|---|---|---|
| N_m3u8DL-RE | N_m3u8DL-RE (`--thread-count`) | Adaptive manifests only |
| yt-dlp | yt-dlp (`-N` threads) | Format IDs from the parse |
| NewPipe Extractor | yt-dlp's direct-URL downloader with `--http-chunk-size 10M` | NewPipe only extracts. Your file list has no separate HTTP downloader, so this adds no new component. Pass the same headers. |
| Any, when video-only + audio-only were selected | FFmpeg remux, stream copy | MP4 if compatible, else MKV |

**Shared by every entry point.** Home Fetch, the share Quick Download, Detected cards, the browser's download-icon sheet and **Fetch this page** all call this one router. Headers captured by the in-app browser (§3.5) are passed to whichever engine runs (`N_m3u8DL-RE -H "Name: value"`, yt-dlp `--add-header "Name:value"`).

### 2.2 Library Integration

| Component | Recommendation | Notes |
|---|---|---|
| yt-dlp | `io.github.junkfood02.youtubedl-android:library` (pinned at 0.17.3 in your build) | Bundles yt-dlp + a Python runtime. Needs `android:extractNativeLibs="true"` in the manifest. Optional `:ffmpeg` and `:aria2c` modules. Runtime update: `YoutubeDL.getInstance().updateYoutubeDL(context, UpdateChannel.STABLE)`. Unlicense. |
| NewPipe Extractor | JitPack `com.github.TeamNewPipe:NewPipeExtractor:<tag>` | Pure JVM. GPL-3.0. Needs your `NewPipeDownloader` (OkHttp) implementation, already in the project. |
| N_m3u8DL-RE | Official Android (Bionic) arm64 release asset. Match the asset by the substring `bionic-arm64` (v1 called it `android-bionic-arm64.tar.gz`) | Rename to `libnm3u8dlre.so`, place in `app/src/main/jniLibs/arm64-v8a/`. With `android:extractNativeLibs="true"` it is extracted with exec permission. Run with `ProcessBuilder` from a coroutine; parse stdout for progress. MIT. |
| FFmpeg | `libffmpeg.so` in `jniLibs` (LGPL, no external codecs) | Mux only. FFmpegKit was retired in Jan 2025 — keep your current build and re-check the maintained fork at each release. Updates with the app. |
| In-app browser | Android System WebView + `androidx.webkit:webkit` (latest stable) | Not bundled: the WebView is a system component. The page observer needs `WebViewFeature.DOCUMENT_START_SCRIPT` and `WEB_MESSAGE_LISTENER` (§3.9). Apache-2.0 for `androidx.webkit`. |

Bundled versions are written to `assets/engines.json` by `scripts/download_binaries.ps1` at build time. That file is the "current version" source for NewPipe Extractor and N_m3u8DL-RE until a payload update replaces it (§8).

### 2.3 Licensing Notes

*Not legal advice — flagging what to check with someone who can give it.*

- `youtubedl-android` and NewPipe Extractor are both GPL-3.0. Bundling them means the app should be distributed under GPL-3.0-compatible terms, including source availability.
- FFmpeg (min, no external codecs) is LGPL-3.0.
- yt-dlp is Unlicense. N_m3u8DL-RE is MIT.
- `androidx.webkit` is Apache-2.0. Android System WebView is a system component and is not bundled.
- Self-update (§8) downloads GPL/MIT components from their upstream releases. Keep upstream license files with any payload you mirror.

---

## 3. In-App Browser & Network Monitoring

### 3.1 How It Works

1. The user opens a page in the in-app browser (§4.9): Home → **Open in Browser**, or a shared link → **Open in Internal Browser** (§4.4).
2. The browser is one `WebView` that the app owns. Every request the page makes passes through the app's own `WebViewClient` **before** it is sent. The app is the client, so HTTPS needs no certificate, no VPN and no proxy.
3. Two observers feed one detector:
   - **Network observer.** `WebViewClient.shouldInterceptRequest` (main frame, iframes, XHR/fetch, media) and `ServiceWorkerClient.shouldInterceptRequest` (service-worker fetches). Gives URL, method and request headers.
   - **Page observer.** A script injected at document start in every frame (`WebViewCompat.addDocumentStartJavaScript`, `assets/detect_hook.js`) reports the response `Content-Type` of fetch/XHR calls, `<video>`/`<audio>` playback, DRM use and page metadata through `WebViewCompat.addWebMessageListener`.
4. The detector applies §3.3 and §3.4 and writes a **capture** to Room (`detected_videos`). The browser's download-icon count (§4.9) and the Detected tab (§4.5) both read that table.
5. A capture carries URL, method, Cookie, Origin, Referer, User-Agent and any other request headers, plus page URL, page title, poster and duration when known. Tapping a capture sends it to the router (§2.1) with those headers (§3.5).

**Monitoring is continuous while the browser is open.** There is no switch. From the first request of the first page until the browser closes, every request is classified. Nothing runs when the browser is closed (§3.6).

### 3.2 Browser Configuration

| Setting | Value |
|---|---|
| Component | One `WebView` per browser session, held in `BrowserSession`, created with a `MutableContextWrapper` so it survives opening Fetch Results and coming back (rule B12) |
| JavaScript, DOM storage | On |
| Cookies | `CookieManager` accepts cookies, third-party cookies on for this WebView. Stored in the WebView's own store, separate from Chrome |
| Autoplay | `mediaPlaybackRequiresUserGesture = true`: the user taps play, as in a normal browser |
| Safe Browsing | `settings.safeBrowsingEnabled = true` |
| Mixed content | `MIXED_CONTENT_COMPATIBILITY_MODE` |
| File access | `allowFileAccess = false`, `allowContentAccess = false`, `allowFileAccessFromFileURLs = false`, `allowUniversalAccessFromFileURLs = false` |
| New windows | `setSupportMultipleWindows(true)`; `onCreateWindow` decides (rule B9) |
| User-Agent | The system WebView UA with the `; wv` marker and the `Version/x.y` token removed, so sites serve the normal mobile page. **Desktop site** (menu) swaps in a desktop UA and turns on `useWideViewPort` |
| Fullscreen video | `WebChromeClient.onShowCustomView` / `onHideCustomView` (rule B13) |
| Downloads from a page | `setDownloadListener`; the WebView never saves a file itself (rule B14) |
| Permissions a page asks for | Camera, microphone, location, notifications, file chooser: denied (rule B9) |
| Search | Text that is not a URL is searched with the engine chosen in Settings (§4.7), default Google |
| Data | Cache, cookies and storage live in the WebView's data folder inside the app, excluded from backup. **Clear browsing data** (§4.7) wipes them |

### 3.3 What Counts as a Video

**Network observer.** For each request, test in this order and stop at the first match.

| # | Test | Result |
|---|---|---|
| 1 | Scheme is not `http` or `https` (`blob:`, `data:`, `file:`, `content:`, `intent:`) | Ignore |
| 2 | Host is on the **ignore list** (`assets/detect_policy.json` → `ignoreHosts`: ad, analytics and tracker hosts, for example `*.doubleclick.net`, `*.googlesyndication.com`, `*.imasdk.googleapis.com`, `*.google-analytics.com`, `*.adnxs.com`, `*.moatads.com`) | Ignore |
| 3 | The page URL is a **NewPipe stream page** (below) | Ignore. The page's PAGE capture is the only capture (rule B4) |
| 4 | Host is `*.googlevideo.com`, or the URL is a **segment**: path ends in `.ts`, `.m4s`, `.cmfv`, `.cmfa`, `.vtt`, `.webvtt`, `.srt`, `.key`, or the URL contains `/seg-`, `/segment` or `videoplayback` | Ignore (rule B3) |
| 5 | Case-insensitive substring `.m3u8` or `.mpd` in the full URL, the same test as the router (§2.1) | **HLS** or **DASH** capture |
| 6 | Path (before `?`) ends in `.mp4 .m4v .webm .mkv .mov .flv .3gp` | **FILE** capture (video) |
| 7 | Path ends in `.mp3 .m4a .aac .ogg .opus .wav .flac` | **AUDIO** capture |
| 8 | GET with a `Range: bytes=N-` header, no known non-media extension (`.js .css .html .json .png .jpg .jpeg .gif .webp .svg .ico .woff .woff2 .ttf`) | **Probe** (rule B2). Response type `video/*` → FILE capture, `audio/*` → AUDIO capture, anything else → dropped |
| 9 | Anything else | Ignore |

A FILE or AUDIO capture with a known size below 300 KB (`Content-Length`, or the total in `Content-Range`) is dropped (rule B6).

**Page observer.** These signals add to the table above.

| Signal | Result |
|---|---|
| fetch/XHR response `Content-Type` is `application/vnd.apple.mpegurl`, `application/x-mpegurl` or `application/dash+xml` | HLS / DASH capture of the response URL. Catches manifests with no extension. Rules 1–4 still apply |
| fetch/XHR response `Content-Type` is `video/*` or `audio/*` | FILE / AUDIO capture. Rules 1–4 and the size filter still apply |
| `DownloadListener` fires with a `video/*`, `audio/*` or manifest MIME type | Capture of that URL. The WebView does not save it |
| `<video>` or `<audio>` fires `playing` and the page group has no HLS, DASH, FILE or AUDIO capture after 5 s | **PAGE** capture (fallback) |
| `navigator.requestMediaKeySystemAccess` is called | The page's captures are marked **Protected** (DRM) |

**NewPipe stream page.** `NewPipe.getServiceByUrl(pageUrl)` returns a service **and** `service.getLinkTypeByUrl(pageUrl)` is `LinkType.STREAM` (YouTube watch pages, Shorts and `youtu.be` links). Channel, playlist and home pages are not stream pages.

**PAGE capture.** URL = page URL without the fragment.

- On a NewPipe stream page it is created as soon as the page URL is known, with no need to press play. Title and poster are filled in when the page metadata arrives.
- Anywhere else it is a **fallback**, created by the `playing` signal above. A later HLS, DASH, FILE or AUDIO capture on the same page group deletes the fallback.

### 3.4 Capture Data, Dedupe, Count

**Row in `detected_videos`:** `id`, `key`, `pageUrl`, `pageTitle`, `host`, `kind` (`HLS`, `DASH`, `FILE`, `AUDIO`, `PAGE`), `url`, `headersEnc`, `posterUrl`, `durationMs`, `sizeBytes`, `drm`, `seen`, `firstSeen`, `lastSeen`.

| Item | Rule |
|---|---|
| Key (HLS, DASH, FILE, AUDIO) | `origin + path + query`, with these volatile parameters removed and the rest sorted: `token`, `expires`, `expire`, `exp`, `sig`, `signature`, `hmac`, `hdnts`, `policy`, `key-pair-id`, `x-amz-*`, `_`, `t`, `ts` |
| Key (PAGE) | Page URL without the fragment |
| Same key again | Update `headersEnc` and `lastSeen`, move to the top. No new capture, count unchanged (rule B5) |
| Page group | The top-frame URL without the fragment. Updated on `onPageStarted` **and** on `doUpdateVisitedHistory`, because single-page sites change the URL without a page load |
| Browser icon count | Number of captures whose page group equals the current page group. Capped in the UI at **9+** |
| Detected tab | All captures, 7 days |
| Title | `og:title`, else `document.title`, else the media element's `title` / `aria-label`, else **Video from {host}** |
| Poster | `og:image`, else `<video poster>`. None → gradient tile |
| Duration | `<video>.duration` when finite |
| Limits | 30 captures per page group, 200 in total. The oldest are removed first. Captures older than 7 days are removed on app start and once a day while the app runs |

### 3.5 What the Router Receives from a Capture

| Capture kind | URL passed to the router | Headers passed | Route (§2.1) |
|---|---|---|---|
| HLS / DASH | Manifest URL | All captured headers | N_m3u8DL-RE |
| FILE / AUDIO | File URL | All captured headers | Not a NewPipe domain → yt-dlp |
| PAGE on a NewPipe stream page | Page URL | **None**, so NewPipe stays eligible | NewPipe |
| PAGE elsewhere | Page URL | Cookie, User-Agent, Referer | yt-dlp |

**Headers recorded for a request:** `WebResourceRequest.requestHeaders` as given, plus `Cookie` from `CookieManager.getCookie(url)` (it is not in `requestHeaders`), plus `User-Agent` from the WebView settings, plus `Referer` (the page URL when the request has none), plus `Origin` (the page origin when the request is cross-origin and has none). Engines receive them as in §2.1: `N_m3u8DL-RE -H "Name: value"`, yt-dlp `--add-header "Name:value"`.

**Retry with browser cookies.** A NewPipe-page capture goes out without cookies. If the router stops on a permanent sign-in or age-gate error, the error card (§7) gets a third button, **Retry with browser cookies**. It re-runs the router with the page's Cookie, User-Agent and Referer attached; the Cookie rule in §2.1 then sends the URL straight to yt-dlp.

### 3.6 Lifecycle and Performance

| Event | Behavior |
|---|---|
| Browser opens | `WebView` created, clients and the page observer attached, monitoring starts |
| Browser closes (× or Back at the first page) | `WebView.destroy()`, clients and listeners removed, probe jobs cancelled. No service, thread, notification or wake lock remains (rule B11) |
| App goes to the background | `WebView.onPause()` and `pauseTimers()`. The page stops loading and playing; monitoring is idle. It resumes when the app returns. No foreground service is used for the browser |
| Fetch Results, Downloads or Settings opened from the browser | The page stays in memory, paused. Back restores it with no reload (rule B12) |
| Rotation | The activity handles `orientation\|screenSize\|smallestScreenSize\|screenLayout\|keyboardHidden` itself. No reload |
| Process death | The browser URL is kept in `SavedStateHandle` and reloaded if the user returns. Captures are in Room and survive |
| Budget | `shouldInterceptRequest` averages ≤ 1 ms CPU per call with no I/O and no per-request logging. A page loads within 5% of the time it takes with the monitor off |

### 3.7 Browser and Detection Rules — Hard Requirements

Treat B1–B14 as acceptance criteria.

| # | Rule | Symptom if broken |
|---|---|---|
| B1 | **Observe, never interfere.** The monitor never blocks, delays, rewrites or replays a request. `shouldInterceptRequest` classifies and returns `null`. No I/O on that thread. | Slow or broken pages |
| B2 | **Probes are off-thread and bounded.** A probe is one `GET` with `Range: bytes=0-0`, the same headers and Cookie, 5 s timeout, body discarded. At most 3 run at once and 20 per page group. Never for ignore-list hosts. | Request floods, jank, extra data use |
| B3 | **Segments never become captures** (§3.3 rule 4). | Hundreds of cards for one video |
| B4 | **The page URL wins on NewPipe stream pages.** One PAGE capture, nothing else from that page. | Cards with signed links that expire in minutes |
| B5 | **Dedupe by key** (§3.4). | Duplicate cards, inflated count |
| B6 | **Ads are not videos.** The ignore list is tested before every other rule. Files below 300 KB are dropped. | Pre-roll ads listed as videos |
| B7 | **The page hook is passive.** It calls the original `fetch`, XHR and EME functions unchanged, wraps its own code in try/catch, never changes a request, a response or the DOM, and never throws into the page. | Broken sites, player errors |
| B8 | **Page messages are untrusted.** Accept JSON up to 8 KB, `http(s)` URLs only, at most 20 messages per second per page. The app never runs, opens or trusts anything because a message says so. A page can forge a message; a forged capture is handled like a pasted URL. | Bogus cards, UI freeze |
| B9 | **Safe navigation.** Never call `SslErrorHandler.proceed()`. Block navigation to `intent:`, `market:`, `tel:`, `mailto:`, `file:` and `content:`. Deny camera, microphone, location, notification and file-chooser requests. `window.open` loads in the same view only after a user gesture, otherwise it is dropped. | Hijacked navigation, silent permission grants |
| B10 | **Credentials stay on the device, encrypted** (§3.8). | Leaked cookies |
| B11 | **Stop means stop.** Closing the browser destroys the WebView and cancels all work (§3.6). | Battery drain, phantom monitoring |
| B12 | **State survives navigation and rotation.** `BrowserSession` holds the WebView. | Page reloads, lost place in the video |
| B13 | **Fullscreen works.** `onShowCustomView` shows the video above the app UI, system bars hidden, landscape allowed. Back exits. Monitoring continues. The download icon returns on exit. | Black screen, stuck fullscreen |
| B14 | **The WebView never writes files.** A page download becomes a capture (video, audio or manifest MIME) or is blocked with **VidGrab only downloads video and audio**. | Files saved outside the download engine |

### 3.8 Privacy and Security

- `Cookie` and `Authorization` values in `headersEnc` are encrypted at rest with an AndroidKeyStore AES-256-GCM key (alias `vidgrab_headers`, non-exportable). They are shown nowhere, never logged, and deleted with the capture. The database is excluded from backup (`allowBackup="false"` or data-extraction rules).
- The app only sees the browser's own pages. No other app's traffic is visible.
- Counters to log (no URLs beyond the host): `captures.created`, `captures.deduped`, `probe.run`, `probe.timeout`, `hook.unsupported`, `nav.blocked.scheme`, `nav.blocked.ssl`, `download.blocked`.
- Release builds do not trust user-installed CAs for the app's own traffic. `network_security_config.xml` keeps `<certificates src="user"/>` in the debug config only, and only if you debug through a proxy.

### 3.9 Known Constraints

- **Only the browser's own pages.** Other apps are not watched.
- **DRM streams** (Widevine/EME) are flagged **Protected** and cannot be downloaded.
- **`blob:` video** cannot be downloaded. The requests behind it are used instead. If none qualify, the fallback PAGE capture is created.
- **WebRTC, WebSocket and other non-HTTP streams** are not detected.
- **Signed links expire.** A capture opened hours later can fail with HTTP 403 or 410. The error card offers **Open page in browser** to capture a fresh link (§7).
- **Old WebView.** If `WebViewFeature.DOCUMENT_START_SCRIPT` or `WebViewFeature.WEB_MESSAGE_LISTENER` is not supported, the page observer is off and only the network observer runs. `hook.unsupported` is counted. No error is shown.
- **Sites that refuse embedded browsers** cannot be fixed here. The menu has **Open in other browser**.

### 3.10 Acceptance Test Matrix

| Test | Pass when |
|---|---|
| Open a plain HLS test page and tap play | Count shows 1 within 2 s of the manifest request. Kind is HLS. Download runs through N_m3u8DL-RE |
| Open a YouTube watch page | Count shows 1 as soon as the URL loads. Kind is Page. No `googlevideo.com` capture. Download runs through NewPipe |
| Page with a pre-roll ad, then the video | The ad is ignored. Only the main video is counted |
| Same video played twice, or its token refreshes | Count stays 1 |
| Single-page site, three videos opened with no page load | Count follows each URL change. Detected shows 3 captures |
| Share a link from Chrome → Open in Internal Browser | Browser opens at the link in ≤ 1 s. Back returns to Chrome |
| Share a `.m3u8` link | Chooser shows Open in Internal Browser disabled |
| Page asks for camera or location | Denied, no prompt |
| Site with an invalid certificate | Error view with no way to continue |
| `intent://` or `market://` redirect | Blocked, snackbar shown |
| Rotate during playback | No reload. Count kept |
| Open Fetch Results from the icon sheet, press Back | The page returns paused, same place |
| Fullscreen a video, press Back | Leaves fullscreen. Icon visible again |
| Close the browser, wait 60 s | No VidGrab service or notification except for downloads. CPU idle |
| Inspect the release APK | No `BIND_VPN_SERVICE`, no accessibility service, no CA code, no `*.p12` or `*.crt` asset |
| Page load time, monitor on vs. off | ≤ 5% slower |

### 3.11 Removed in v3 — Checklist and Migration

**Delete from the code**

| Area | Remove |
|---|---|
| Classes named in v2 | `SniffVpnService`, `TunPacketRelay`, `TcpSessionHandler`, `LocalProxyServer`, `MediaDetectionAccessibilityService`, the CA generator/store class (`CertificateManager` in the project you received) |
| Assets | `assets/mitm_policy.json`. New file: `assets/detect_policy.json` (ignore hosts) and `assets/detect_hook.js` |
| Room | `mitm_bypass` table. `detected_videos` is rebuilt for §3.4 |
| Manifest | The `SniffVpnService` entry, the accessibility service entry, the permissions in §6 marked removed, the `<queries>` entries |
| Settings | Enable Background Fetching, Apps to Monitor, status chip and banners |
| Storage and keys | `noBackupFilesDir/ca/`, Keystore alias `vidgrab_ca_wrap`, exported `VidGrab_CA.crt` |
| Repo | `current_vd_ca.p12`, `download_VidGrab_CA.crt` (§0 item 8) |

**One-time migration on the first launch after updating from v2**

1. Delete notification channels `video_detected` and `vpn_service`.
2. Delete `noBackupFilesDir/ca/`, the Keystore key `vidgrab_ca_wrap`, the `mitm_bypass` table and the old `detected_videos` rows. Delete `VidGrab_CA.crt` from Downloads (the app owns that file).
3. Run the v2 verification once (`AndroidCAStore`, aliases starting `user:`). If the old CA is still installed, show the one-time Settings card in the design spec §7. The app cannot remove a user CA; the user does it in Android Settings.

---

## 4. Screens

### 4.1 Home Screen

- Top app bar: **"Video Downloader"**
- URL field: full-width text field, placeholder **"Paste video or page URL"**, paste-icon affordance
- Primary button below it: **"Fetch"**
- **Secondary button directly below Fetch: "Open in Browser"** *(new)*. Outlined, same width and height as Fetch, leading globe icon.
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
| a. Mix (Audio + Video) | Server-provided combined streams **and** app-synthesized best-video + best-audio pairs | Single-select, default = highest quality |
| b. Video | Video-only streams | Single-select |
| c. Audio | Audio-only streams | Single-select by default. Multi-select is allowed only when Settings → Multiple Audio Tracks is on |
| d. Subtitles | Tracks by language, with an auto-generated flag | Multi-select |
| e. Include Chapters | — | Checkbox, default unchecked |
| f. Include Thumbnail | — | Checkbox, default unchecked |

**Selection rule.** Selecting anything in (a) clears and dims (b) and (c). Selecting anything in (b) or (c) clears and dims (a). Video and Audio are not mutually exclusive with each other: pick one of each to remux them, or one alone for silent video or audio extraction. Exact copy is in the design spec §4.

**Virtual mix.** Block (a) includes real combined streams and synthesized pairs, labeled `1080p` vs `1080p (auto-merged)`, sorted by effective resolution.

**Multi-audio tracks.** With the setting on, several audio streams can be bundled into one MKV (`yt-dlp -f VIDEO+AUDIO1+AUDIO2 --audio-multistreams --merge-output-format mkv`, FFmpeg stream copy). With it off, Audio is single-select (selecting a second audio stream replaces the first) and only the primary track is offered.

**Container default.** MP4 when compatible (H.264/AAC), otherwise MKV.

The stream list comes from `Return Streams` in §2.1, whichever engine produced it. Bottom bar: **"Download"**, enabled once a valid selection exists.

### 4.4 Share-Intent Flow: Chooser, then Quick Download or Browser

Triggered from another app's share sheet. It always opens the **chooser** first.

**Input.** The first `http` or `https` URL found in `EXTRA_TEXT` (or `EXTRA_STREAM` text). No URL found → the sheet shows the error card **No link found in what you shared** with one button, **Close**.

**Chooser**

- Translucent activity over the source app, bottom sheet. It shows the shared link (host and full URL, one line) and two options:

| Option | Title | Supporting text | Result |
|---|---|---|---|
| 1 | **Quick Download** | Choose quality and save now | The same sheet changes to the Quick Download view below. The router starts (§2.1) |
| 2 | **Open in Internal Browser** | Play the page and catch the video | Opens the in-app browser at the shared URL (§4.9) |

- Nothing is fetched before the user picks an option.
- If the shared URL is itself a manifest or media file (the §3.3 tests 5, 6 or 7 on the URL), option 2 is disabled and its supporting text becomes **This link is a video file. Use Quick Download.**
- Dismiss by swiping down, tapping the scrim or the × button. Dismissing creates no download and opens no browser.

**Open in Internal Browser**

- The activity starts `MainActivity` with `FLAG_ACTIVITY_NEW_TASK` and the extra `browser_url`, then finishes. Home is not shown.
- The browser (§4.9) loads the URL and monitoring starts at once (§3).
- Back or × at the first page closes the app and returns to the source app.

**Quick Download view** (v2 popup, unchanged apart from how it opens)

- Title **"Quick Download"**, with Video and Audio tabs (design spec §5).
- Video tab: Mix streams only, highest pre-selected. Audio tab: audio-only streams.
- Buttons **"Download"** and **"More Options"** (opens Fetch Results with the fetched list carried over, no re-fetch).
- No Mix stream: best video-only stream labeled **"Video only — no audio available"**.
- Parsing runs through §2.1. While it retries the sheet shows **Retrying (1 of 2)...** in place of the shimmer caption.
- System Back returns to the chooser. A second Back dismisses.

The same Quick Download view opens inside the browser for a capture (§4.9). There its source caption reads **from {host}**.

### 4.5 Detected Screen

Second tab in the bottom bar. It lists **only videos captured by the internal browser** (§3). Nothing from other apps. Nothing to turn on, so the screen has no banners and no permission prompts.

- Subtitle: **Videos caught by the internal browser**.
- Grouped by site: favicon (or letter tile), host, count chip such as **2 videos**. Most recently active site first, newest capture first inside a group.
- Card: thumbnail (poster, else gradient tile with a play icon), title, URL line without the scheme, kind chip, duration chip when known, **Protected** chip when DRM was seen.
- Kind chip text: **HLS**, **DASH**, the file type for FILE and AUDIO captures (**MP4**, **WEBM**, **M4A**, **MP3**…), **Page** for PAGE captures.
- Tap a card → Fetch Results through the router with the capture's headers (§3.5). Back returns to Detected at the same scroll position.
- Three-dot menu: **Copy URL** (snackbar **Link copied**), **Share link**, **Open page in browser**, **Remove from list** (snackbar **Removed** with **Undo** for 5 s).
- Tab badge: count of captures not yet seen. It clears when the tab opens. Hidden at 0, capped at **9+**.

| Situation | Behavior |
|---|---|
| Same capture key again (§3.4) | Moves to the top of its group, headers refreshed, no duplicate card |
| Age | Cards older than 7 days are removed automatically |
| Group has no cards left | Group disappears |
| Nothing captured yet | Empty state: **No videos detected yet** / **Open a page in the browser and play a video. It will show up here.** Button **Open in Browser** |
| Fetch from a card fails with HTTP 403 or 410 (signed link expired) | Error card with **Open page in browser**, which reopens the capture's page so a fresh link is captured. The card stays in the list |
| Fetch from a card fails for any other reason | Error card per §7. The card stays in the list |
| **Open page in browser** | Opens the browser (§4.9) at the capture's page URL |

### 4.6 Download Manager / Queue Screen

Filter chips **All / Active / Completed / Failed**. Status lines:

- Active: `Downloading… 45% · 12.4 MB/s · ETA 1:32`
- Completed: `Completed · 245 MB`
- Failed: `Failed · Tap to retry`
- Paused: `Paused · 45%`

Actions: Pause/Resume, Cancel, Retry, Delete, Open, Share.

### 4.7 Settings Screen

| Section | Contents |
|---|---|
| Multiple Audio Tracks | Toggle |
| Theme | Light (default) / Dark |
| Number of Threads | 1–32, default 4. Feeds yt-dlp `-N` and N_m3u8DL-RE `--thread-count`. |
| Storage Location | Folder picker (SAF). Default: public Downloads. |
| **Browser** *(new)* | **Search engine**: Google (default), DuckDuckGo, Bing. **Clear browsing data**: cookies, cache and site data of the in-app browser (confirm dialog in the design spec §7). Detected and Downloads are not affected. |
| **Updates** | Opens §4.8. Supporting text: **Check for engine and app updates**, or **{n} updates available**, or **Restart to apply updates**. Trailing count chip when n > 0. |
| Contact Us | Subject **"App Feedback — v{versionName}"**, body placeholder **"Describe the issue or suggestion…"**, **"Send"** opens mailto with app, Android and device info appended. |
| About | App version, engine versions (yt-dlp, NewPipe Extractor, N_m3u8DL-RE, FFmpeg build), **WebView version** *(new, from `WebView.getCurrentWebViewPackage()`)*, open-source licenses |
| **Old certificate card** *(one-time, only after updating from v2 while the v2 CA is still installed, §3.11)* | Top of Settings, with **Open security settings** and **Dismiss** |

### 4.8 Updates Screen

Reached from Settings → Updates. Four components: three engines and the app. Full layout, copy and states are in the design spec §7a. Behavior in short:

| Item | Behavior |
|---|---|
| **Check for updates** | Checks all four in parallel (§8.2). Each row shows its own spinner and result. |
| Engine row (yt-dlp, NewPipe Extractor, N_m3u8DL-RE) | Shows `installed → latest`, size, **Update**. After download and verification the row says **Restart to apply**. |
| App row | Shows `installed → latest`, size, **Download**. After verification the row says **Ready to install** with **Install**, which hands off to Android's installer. |
| **Restart app** bar | Appears when at least one engine is staged. Restarting applies every staged engine (§8.4). |
| Auto-check | Opening the screen checks if the last check was > 12 h ago. Pull-to-refresh forces a check. |

### 4.9 Browser Screen *(new)*

Full screen, no bottom bar. Opened from Home (**Open in Browser**), from the share chooser (**Open in Internal Browser**), or from Detected (**Open page in browser**). Monitoring is on from the first request (§3).

| Part | Behavior |
|---|---|
| Top bar | **×** (Close browser) · address field · **download icon with count** · overflow ⋮ |
| Address field | Placeholder **Search or enter link**. Shows lock icon + host while idle; tap shows the full URL, selected, with the keyboard. Go loads a URL or searches text (§3.2) |
| Page load line | 2 dp line under the top bar while a page loads |
| Start page | No page loaded: title **Open any video page**, body **Type a link or search above. Play a video and VidGrab will catch it.** Address field focused |
| Download icon | Count = captures on the current page group (§3.4), hidden at 0, capped at **9+**. Content description **{n} videos found on this page**, or **No videos found yet** at 0 |
| New capture | Icon scales 1 → 1.2 → 1 (300 ms) with a light haptic tick. The first capture of a browser session also shows the tip **Video found. Tap to download.** for 3 s |
| Tap the icon, 0 captures | Sheet **Nothing found yet** / **Play the video on this page. Videos VidGrab catches show up here.** Buttons **Fetch this page** (runs the router on the page URL) and **Close** |
| Tap the icon, 1 capture | The Quick Download view opens at once for that capture |
| Tap the icon, 2 or more | Sheet **Found on this page** with a count chip (**{n} videos**). Each row: thumbnail, title, kind chip, duration. Tap a row → the Quick Download view for it. Back returns to the list |
| Quick Download view in the browser | Same as §4.4 with the source caption **from {host}**. **Download** → sheet closes, snackbar **Added to downloads** with **View** (opens Downloads). **More Options** → Fetch Results over the browser; Back returns to the paused page |
| Overflow menu | Row of two icon buttons **Forward**, **Reload**; then **Fetch this page**, **Desktop site** (switch), **Copy link** (snackbar **Link copied**), **Share link**, **Open in other browser** (`ACTION_VIEW`) |
| Back | Goes back in page history. At the first page it closes the browser. Opened from a share: it also closes the app and returns to the source app. Otherwise it returns to the screen the browser was opened from |
| Fullscreen video | Rule B13. Top bar hidden while fullscreen |
| Offline | Error view: **No internet connection** / **Check your connection and try again.** Button **Retry** |
| Page error | Error view: **Couldn't open this page** / the WebView's error description. Button **Retry** |
| Invalid certificate | Error view: **This connection isn't private** / **The site's security certificate can't be trusted, so VidGrab won't open it.** Button **Go back**. There is no way to continue (rule B9) |
| Blocked navigation | Snackbar **Blocked a link that tries to open another app** |
| Blocked file download | Snackbar **VidGrab only downloads video and audio** |

---

## 5. Notification Channels

| Channel ID | Name | Importance | Used for |
|---|---|---|---|
| `download_progress` | Download Progress | Low (silent, ongoing) | Foreground-service progress while a download runs |
| `download_complete` | Download Complete | Default | Success/failure per finished download |
| `updates` | Updates | Low | **Update ready to install** (app), **Restart to apply** (engines), **VidGrab updated** after an install |

Removed in v3: `video_detected` and `vpn_service` (deleted on first launch, §3.11). The browser raises no notification: detection shows on the browser's download icon and in Detected.

---

## 6. Permissions

| Permission | Why |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Downloading, the browser, offline checks |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_DATA_SYNC` | Download service (`dataSync`). On Android 15 it has a 6-hour limit per 24 h; `onTimeout()` pauses downloads (§7) |
| `POST_NOTIFICATIONS` (Android 13+) | Every notification in §5 |
| `REQUEST_INSTALL_PACKAGES` | Install app updates. The user must also allow **Install unknown apps** for VidGrab (§8.5) |
| Scoped storage | Write through `MediaStore` / SAF. **`MANAGE_EXTERNAL_STORAGE` in your manifest contradicts this** — remove it unless a feature really needs all-files access; if kept, add a grant screen to first run |

The browser needs no permission beyond `INTERNET`. Pages cannot request camera, microphone, location or notifications (rule B9).

**Removed in v3**

| Permission or entry | Why it is gone |
|---|---|
| `BIND_VPN_SERVICE`, the VPN service entry | No VPN |
| `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` | It only served the VPN service |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | It only kept the VPN service alive through Doze |
| `RECEIVE_BOOT_COMPLETED` | It only restarted the VPN service |
| `BIND_ACCESSIBILITY_SERVICE`, `MediaDetectionAccessibilityService` | It served background detection. Keep it only if you use it for something else |
| `SYSTEM_ALERT_WINDOW` | It served the floating detection heads-up. The share chooser is a translucent activity and needs no overlay |
| `<queries>` entries | They served the Apps to Monitor picker |

---

## 7. Edge Cases & Error States

**Router and parsing**

| Scenario | Behavior |
|---|---|
| Final failure in §2.1 ("No Fallback") | Error card title **Couldn't read this video**, body = the engine's message, buttons **Retry** and **Check for updates** |
| Permanent error (private, sign-in, geo-blocked, removed, DRM) | No retries. Title **Can't download this video** + the engine's message verbatim |
| Transient error | Retries per §2.1, with the visible retry label |
| URL matches nothing and is not a direct media/manifest link | **"Couldn't recognize this link"** + **Try anyway as direct download** |
| Extraction succeeds with 0 formats | **"No downloadable streams found"** |
| NewPipe succeeds but cookies were supplied | NewPipe was skipped (§2.1), so this cannot happen. If cookies were added after parsing, re-parse. |
| Resume after the app was killed and the stream URL expired (HTTP 403/410 on resume) | Re-run the router, match the same format class, continue from the last byte/segment |
| N_m3u8DL-RE parse fails on a DRM manifest | Falls to yt-dlp; if that also fails: Extractor Error with the DRM message |

**Router and parsing: additions**

| Scenario | Behavior |
|---|---|
| Permanent sign-in or age-gate error on a capture from a NewPipe stream page | Error card as above plus a third button **Retry with browser cookies** (§3.5) |
| HTTP 403 or 410 on a capture from the browser (signed link expired) | Error card plus **Open page in browser** (§4.5) |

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
| Page starts a video or audio download | Becomes a capture (§3.3). Nothing is saved by the WebView |
| Video plays from a `blob:` source and no network capture qualifies | Fallback PAGE capture (§3.3) |
| DRM detected | Captures get the **Protected** chip. Fetch still runs; DRM errors follow §7 |
| Same video detected again, token refreshed | One capture, count unchanged (§3.4) |
| More than 30 captures on one page group, or 200 in total | The oldest are removed first |
| Browser closed while a probe is running | Probe cancelled, result dropped |
| App sent to the background while a page plays | Page pauses (§3.6) |
| Old WebView without the page-observer features | Network observer only, no error shown (§3.9) |
| Share received with no link in it | **No link found in what you shared** (§4.4) |
| Shared link is a manifest or media file | Open in Internal Browser disabled (§4.4) |
| Fetch from a Detected card with an expired link | **Open page in browser** (§4.5) |

**Downloads**

| Scenario | Behavior |
|---|---|
| Network drops mid-download | Auto-retry with backoff (3 attempts); then **Failed · Tap to retry** |
| Incompatible codecs for MP4 | Switch to MKV silently |
| Storage full | Block before start: **"Not enough storage space"** with size needed |
| Duplicate filename | `Title (1).mp4` — never overwrite |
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

---

## 8. Update System

### 8.1 What Updates and How

| Component | Version source (check) | How it is delivered | Takes effect | Fallback |
|---|---|---|---|---|
| **yt-dlp** | GitHub `yt-dlp/yt-dlp` releases/latest (stable tag, e.g. `2026.10.26`). Installed: `YoutubeDL.getInstance().version(context)` | The library's own updater: `updateYoutubeDL(context, UpdateChannel.STABLE)`. Check the returned status (`DONE` / `ALREADY_UP_TO_DATE`) in your pinned library version. | After **app restart** | Library keeps the bundled copy; roll back by deleting the updated folder |
| **NewPipe Extractor** | GitHub `TeamNewPipe/NewPipeExtractor` releases/latest (tag like `v0.26.5`). Installed: `engines.json` or the payload manifest | The extractor is compiled into the APK, so a runtime update needs a **dex payload**: your CI builds `newpipe-extractor-<tag>.dex.jar` + digest from each upstream tag and attaches it to **your** release. The app loads it with `DexClassLoader` (child-first), file set read-only (Android 14 requires dynamically loaded code to be read-only). | After **app restart** | Bundled extractor. If no payload exists for the new tag, the row shows **Updates with the app** |
| **N_m3u8DL-RE** | GitHub `nilaoda/N_m3u8DL-RE` releases/latest. Installed: `engines.json` or the payload manifest | Download the asset whose name contains `bionic-arm64`, extract, verify. **Exec probe** (below) decides if it can run. | After **app restart** | If the probe fails: **Updates with the app** |
| **App (VidGrab)** | Your app repo's GitHub releases/latest (`{owner}/{repo}`); compare `versionCode` | APK asset downloaded, verified, then installed by Android's `PackageInstaller` | After the user confirms the Android installer | — |
| FFmpeg | — | Ships with the app; no row | With app updates | — |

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
- No background checks and no automatic downloads in this version.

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

- **Restart app** (the bar): stop `DownloadForegroundService` and close the browser, start `MainActivity` with `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK`, then kill the process. If downloads are active, confirm first (design spec §7a). They return as Paused and resume.
- If the user kills the app instead of tapping Restart, the next launch applies the staged updates anyway.
- After a restart the browser is closed and Detected is kept.
- After the first launch with an Applied or RolledBack record: a snackbar, then the record is cleared.
- **yt-dlp has no staging folder** (the library installs it itself, §8.3). For yt-dlp the loop runs only the smoke test (`yt-dlp --version`). If it fails, delete the library's updated yt-dlp folder so the bundled copy is used, and record RolledBack.

### 8.5 App Update (installation needed)

```
Download APK → verify → check install permission → PackageInstaller session → system confirm → app replaced
```

1. **Verify before installing:** SHA-256 (§8.3); `versionCode` > installed; package name equals `com.videodownloader.app`; the APK's signing certificate equals the installed app's (`PackageManager.getPackageArchiveInfo(path, GET_SIGNING_CERTIFICATES)` vs. own `signingInfo`). Any mismatch: delete and show **Can't verify this update**.
2. **Permission:** if `packageManager.canRequestPackageInstalls()` is false, show the permission dialog (design spec §7a) and open `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` with `package:<our package>`. On return, re-check; if still false, snackbar **Permission not granted. Updates can't be installed.**
3. **Install:** `PackageInstaller` session, `MODE_FULL_INSTALL`, write the APK, `commit()` with an `IntentSender` to `InstallResultReceiver`. On `STATUS_PENDING_USER_ACTION` start the confirm intent (Android's dialog). This spec does not attempt silent installs.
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
- Firebase Crashlytics/Analytics remain optional.
- With no VPN, certificate or accessibility service in the app, users no longer see the certificate install steps or Android's "Network may be monitored" notice.

---

## 10. Out of Scope for This Version

- Clipboard auto-detection
- Playlist / batch download from one URL
- Subtitle embedding (sidecar only)
- Scheduled / Wi-Fi-only downloads
- Background (WorkManager) update checks and automatic update downloads
- Update channels (nightly/master) for yt-dlp
- Silent app updates
- Detection outside the in-app browser (other apps, VPN, certificates, accessibility)
- Browser tabs, bookmarks, history, private mode, ad blocking, downloads of non-media files
- A setting to skip the share chooser
- A **Clear all** action on Detected
