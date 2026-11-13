# Android Video Downloader — App Specification

**Platform:** Android · Kotlin · Jetpack Compose · Material 3
**Theme:** Light by default, manual toggle to Dark in Settings
**Engines:** yt-dlp (direct/HTTP + site extraction, incl. YouTube, Instagram, X/Twitter, TikTok, Facebook, Reddit, Vimeo, etc.) · N_m3u8DL-RE (DASH `.mpd` / HLS `.m3u8`) · FFmpeg (remux/mux only — no re-encode)

---

## 0. What Changed From Your Original Prompt

1. **Fixed the stream-selection rule (§4.3).** Your point 4 said choosing Mix *allows* choosing Video, but choosing Video *blocks* Mix — that's one-directional and can't both be true as written. Rewritten as a symmetric rule: Mix vs. (Video/Audio) are mutually exclusive either way. Flagging this since it changes the logic, not just the wording.
2. **Added the "virtual mix" rule (§4.3).** Very few sites — YouTube included — actually serve one real high-quality combined audio+video stream; past ~480p, YouTube only has separate video-only and audio-only streams. Taken literally, your "Mix" block would cap out low. Fixed by having Mix also auto-pair best-video + best-audio and label it as such.
3. **Named the real blocker for background sniffing (§3.4).** Since Android 7, apps don't trust a user-installed certificate by default — this isn't about certificate pinning specifically, it affects *most* apps out of the box. This caps how well point 1 can work and is worth knowing before you build it.
4. **Added a Download Manager screen (§4.6).** Not in your list, but no downloader app ships without one — queue, progress, pause/resume, retry.
5. **Folded in decisions from earlier sessions:** Kotlin/Compose/Material 3, light-default theme with manual dark toggle, a multi-audio-track setting, and "minimal ffmpeg, mixing only."
6. **Checked current library status instead of assuming.** FFmpegKit — the usual pick for this — was retired in Jan 2025. Named a maintained replacement and the exact Android integration path for N_m3u8DL-RE and yt-dlp below.
7. **Added:** permissions list, notification-channel design, storage/filename rules, licensing notes, and a full edge-case table.

---

## 1. Overview

A multi-source Android video downloader. Three ways in: paste a URL on the homepage, share a link to the app from another app, or let the app detect video traffic in the background from apps you've chosen to monitor. Every path ends at the same stream-selection logic and the same download engine.

---

## 2. Engine Architecture

### 2.1 Download Router

```
Input URL or sniffed request
        │
        ▼
Is it a direct media URL, or a page URL needing extraction?
        │
        ├── Page URL (youtube.com/watch?…, instagram.com/reel/…, etc.)
        │        → yt-dlp extractor resolves it to a format list
        │
        └── Direct URL
                 ├── .m3u8 / .mpd / any adaptive manifest → N_m3u8DL-RE
                 └── Direct progressive file (.mp4, .webm, …) → yt-dlp's own downloader
        │
        ▼
Selected format(s) downloaded
        │
        ▼
If video-only + audio-only were selected separately → FFmpeg remux (stream copy, no re-encode)
        │
        ▼
File written to output directory
```

**Rule:** N_m3u8DL-RE handles anything that is an adaptive manifest (`.m3u8`, `.mpd`, `.ism`), regardless of which extractor found it. yt-dlp handles extraction (turning a page URL into a format list) and downloading anything that isn't an adaptive manifest.

### 2.2 Library Integration

| Component | Recommendation | Notes |
|---|---|---|
| yt-dlp | `io.github.junkfood02.youtubedl-android:library` (Maven Central) | Wraps yt-dlp + bundles its own Python runtime — no separate Python setup needed. GPL-3.0 licensed. Has an optional `:aria2c` module for multi-connection downloads. |
| N_m3u8DL-RE | Official Android(Bionic) release asset — `android-bionic-arm64.tar.gz` (+ `android-bionic-x64.tar.gz` for x86_64 emulators/devices) | Bionic-linked, so it runs directly in your app's process without Termux. Extract the binary, rename it `libnm3u8dlre.so`-style, and place it under `app/src/main/jniLibs/<abi>/` so the APK build system extracts it with exec permission automatically at install time. Invoke via `ProcessBuilder` from a background coroutine; parse stdout for progress. |
| FFmpeg | A maintained continuation of FFmpegKit's `ffmpeg-kit-min` package (LGPL-3.0, no external codecs — exactly what "mixing only" needs) | The original `com.arthenica:ffmpeg-kit-*` was retired in Jan 2025 and its binaries pulled from Maven Central. Confirm you're on an actively-maintained fork before wiring this up — check what's current at build time, since this landscape is still shifting. Prebuilt `.aar` is arm64-v8a only; other ABIs need building from source. |

Before adding a second FFmpeg dependency, check whether `youtubedl-android`'s own optional `:ffmpeg` module already covers your mux needs — one less integration to maintain.

### 2.3 Licensing Notes

*Not legal advice — flagging what to check with someone who can give it.*

- `youtubedl-android` is GPL-3.0. Bundling a GPL-licensed library into your app has implications for how you can distribute the app, especially if it's closed-source or commercial.
- The FFmpeg wrapper is LGPL-3.0 (as long as you stay on the "min," no-external-codec package) — generally easier to combine with a closed-source app than GPL, but confirm your specific usage.
- yt-dlp itself is Unlicense (public domain–equivalent). N_m3u8DL-RE is MIT.

---

## 3. Background Fetching & Network Sniffing

### 3.1 How It Works

1. A local `VpnService` creates a TUN interface and routes only the traffic of the apps selected in §4.7 through it (per-app VPN scoping via `Builder.addAllowedApplication()`).
2. Routed traffic passes through an in-process local HTTPS proxy that terminates TLS locally so headers are readable, then re-encrypts and forwards to the real destination unmodified.
3. On first enabling Background Fetching, the app generates a local root CA certificate and walks the user through installing it (Settings → Encryption & Credentials → Install a certificate) — required for step 2 to see anything on HTTPS traffic.
4. The proxy matches requests against known media patterns (`.m3u8`, `.mpd`, direct video/audio content-types, known per-site API endpoints) and, on a match, captures the full request: URL, method, Cookie, Origin, Referer, User-Agent, and any other headers present.
5. A matched request becomes a "video detected" event (§4.5). Its captured headers are stored and passed straight through to yt-dlp / N_m3u8DL-RE as header arguments, so the download authenticates exactly as the source app's request did.

### 3.2 Apps-to-Monitor Picker

Settings → Background Fetching → "Apps to Monitor" opens a full-screen list of installed apps (icon + name + checkbox, multi-select, search box at top). Only apps holding the `INTERNET` permission are listed.

### 3.3 Known Constraints

- **Certificate trust is the real limiting factor, not just pinning.** Since Android 7 (API 24), apps don't trust a user-installed CA by default unless their developer explicitly opted in via network security config — most haven't. Practically, background sniffing works reliably only for: apps still sending any cleartext HTTP, the uncommon app that opts into user-trusted certs, or a rooted device where the cert goes into the system store instead. Test against your actual target apps early — this is the single biggest feasibility risk in the feature.
- **Certificate pinning** (hardcoding expected certs, ignoring the trust store entirely) is a second, stricter wall on top of the above. YouTube's app is one of the apps that does this. There's no network-layer workaround — for pinned apps, the Fetch/Share flows (which use yt-dlp's own extractors, not sniffing) remain the only path.
- **DRM-protected streams** (Widevine, etc.) stay encrypted at the container level even if the manifest itself is captured. Sniffing can find the manifest URL; it can't get you a playable file.
- **One VPN at a time.** Android allows only one active `VpnService` connection system-wide. If the user already has a real VPN app active, Background Fetching can't also run — detect this state and show it clearly rather than failing silently.
- **Foreground service required.** A persistent VPN + monitoring service needs a foreground service with an ongoing notification (Android requirement, also keeps it alive through Doze). Request battery-optimization exemption the first time Background Fetching is enabled, or the OS will kill it.

---

## 4. Screens

### 4.1 Home Screen

- Top app bar: **"Video Downloader"**
- URL field: full-width text field, placeholder **"Paste video or page URL"**, paste-icon affordance
- Primary button below it: **"Fetch"**
- Expandable row: **"Advanced Options"** with a chevron that flips on expand/collapse

### 4.2 Advanced Options (expanded)

Revealed fields, each its own labeled text box:

| Field | Placeholder |
|---|---|
| Origin | `https://example.com` |
| Referer | `https://example.com/page` |
| User-Agent | `Mozilla/5.0 …` |
| Cookie | `name=value; name2=value2` (multi-line) |
| Custom Headers | Repeatable Key / Value row pairs, with a **"+ Add Header"** button under the list and a **×** remove icon per row |

These feed the same **Fetch** button on the home screen — there's no separate submit inside Advanced Options.

### 4.3 Fetch Results Screen

Vertical list of collapsible blocks, in this order:

| Block | Contents | Selection type |
|---|---|---|
| a. Mix (Audio + Video) | Server-provided combined streams **and** app-synthesized best-video+best-audio pairs (see below) | Single-select, default = highest quality |
| b. Video | Video-only streams | Single-select |
| c. Audio | Audio-only streams (see multi-track note below) | Single-select, or multi-select if Multi-Audio-Track setting is on |
| d. Subtitles | Available subtitle tracks by language, incl. auto-generated flag where applicable | Multi-select (checkboxes) |
| e. Include Chapters | — | Checkbox, default **unchecked** |
| f. Include Thumbnail | — | Checkbox, default **unchecked** |

Each stream row shows: quality/resolution or bitrate label, codec/container, and estimated file size.

**Selection rule (corrected from your draft, see §0.1):** Selecting anything in block (a) clears and disables blocks (b) and (c), with helper text under each: *"Disabled — a mixed stream already includes audio and video."* Selecting anything in block (b) or (c) clears and disables block (a), with helper text: *"Disabled — you've selected separate video and audio streams."* Video and Audio (b/c) are **not** mutually exclusive with each other — pick one of each to have them remuxed together, or pick just one for a silent video or audio-only extraction.

**"Virtual mix" rule:** Most sites don't serve one real combined stream at high quality. Block (a) therefore includes both real combined streams and app-generated video+audio pairings, labeled distinctly — e.g. `1080p` for a genuine combined stream vs. `1080p (auto-merged)` for a synthesized pairing that will be remuxed via FFmpeg after both parts download. Sort the whole block by effective resolution regardless of origin, so "highest quality" picks the best one either way.

**Multi-audio-track handling:** When the Multi-Audio-Track setting (§4.7) is on, block (c) allows selecting more than one audio track (e.g., multiple dub languages) and a synthesized Mix option can bundle all selected tracks as separate audio streams in one file (output container: MKV, since it supports multiple audio streams cleanly across players; MP4 doesn't always). When the setting is off, only the default/primary audio track is offered anywhere.

**Output container default:** MP4 when the selected streams are MP4-compatible (H.264/AAC); otherwise fall back to MKV so the remux never fails for lack of a compatible container.

Bottom action bar: single **"Download"** button, enabled once at least one valid selection exists.

### 4.4 Share-Intent Quick Popup

Triggered when the user shares a link to the app from another app's share sheet.

- Popup title: **"Quick Download"**
- Body: compact list of **Mix streams only** (real + virtual, same rule as §4.3), highest quality pre-selected/highlighted, tap to change
- Two buttons: **"Download"** (primary — starts immediately at the selected quality) and **"More Options"** (secondary — opens the full Fetch Results screen from §4.3 with the already-fetched format list carried over, no re-fetch)
- If no Mix streams exist at all (rare, but possible on unusual sources): show the best available Video-only stream instead, labeled **"Video only — no audio available"**, with the same two buttons.

### 4.5 Background-Detection Notification

Shown when Background Fetching is on and a monitored app is confirmed playing video (§3.1).

- Title: **"Video Detected"**
- Body: source app name, plus video title if the captured metadata includes one — e.g. *"Playing in YouTube — tap to preview"*
- Quality control: true inline dropdowns aren't reliably supported in Android notifications. Use a tap-to-cycle chip instead — **"Quality: 1080p ▾"** — that cycles through available Mix qualities on each tap, updating in place.
- Action buttons: **"Download"** (starts at currently selected quality) and **"More Options"** (opens the app directly to Fetch Results with the format list already loaded). No explicit dismiss button needed — standard swipe-to-dismiss covers it.

### 4.6 Download Manager / Queue Screen *(new — not in your original list)*

Needed because none of the flows above are useful without somewhere to track them.

- Filter chips at top: **All / Active / Completed / Failed**
- Each row: thumbnail (if available), title, and status line:
  - Active: `Downloading… 45% · 12.4 MB/s · ETA 1:32`
  - Completed: `Completed · 245 MB`
  - Failed: `Failed · Tap to retry`
  - Paused: `Paused · 45%`
- Row actions (swipe or overflow ⋮): Pause/Resume, Cancel, Retry, Delete, Open, Share

### 4.7 Settings Screen

| Section | Contents |
|---|---|
| About | App version, engine versions (yt-dlp, N_m3u8DL-RE, FFmpeg build), open-source licenses |
| Background Fetching | Master toggle **"Enable Background Fetching"**; when on, reveals **"Apps to Monitor"** (§3.2) and triggers the battery-optimization exemption prompt (§3.4) on first enable |
| Multiple Audio Tracks | Toggle — governs block (c) and Mix behavior per §4.3 |
| Theme | Toggle — Light (default) / Dark |
| Number of Threads | Stepper or slider, range **1–32**, default **4**, helper text: *"Higher values may speed up downloads but use more bandwidth and CPU. Recommended: 4."* Feeds both engines' concurrency flags (yt-dlp `-N`, N_m3u8DL-RE `--thread-count`). |
| Storage Location | Folder picker (Storage Access Framework — required on Android 10+ scoped storage); default: public Downloads folder |
| Contact Us | Subject pre-filled **"App Feedback — v{versionName}"**, body placeholder **"Describe the issue or suggestion…"**, **"Send"** button opens the device's email client via a mailto intent addressed to your support inbox, with app version / Android version / device model appended below the message automatically |

---

## 5. Notification Channels

| Channel ID | Name | Importance | Used for |
|---|---|---|---|
| `download_progress` | Download Progress | Low (silent, ongoing) | Foreground-service progress notification while a download runs |
| `video_detected` | Video Detected | Default | §4.5 background-detection prompts |
| `download_complete` | Download Complete | Default | Success/failure notification per finished download |
| `vpn_service` | Background Fetching Active | Low | Required ongoing notification for the VPN foreground service itself |

---

## 6. Permissions

| Permission | Why |
|---|---|
| `INTERNET` | All downloading |
| `FOREGROUND_SERVICE` + a valid foreground service type | Long-running downloads and the VPN service |
| `POST_NOTIFICATIONS` (Android 13+) | Every notification in §5 |
| `BIND_VPN_SERVICE` (system-granted on `VpnService` use) | Background Fetching |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Keep the VPN/monitoring service alive through Doze |
| `<queries>` manifest entries (Android 11+ package visibility) | Populating the Apps-to-Monitor picker — declare specific intent categories (e.g. video/media) rather than requesting the broad `QUERY_ALL_PACKAGES` permission, which Google Play restricts and requires a justification form for. Only fall back to `QUERY_ALL_PACKAGES` if you genuinely need to list every installed app regardless of category. |
| Scoped storage (no broad storage permission on API 29+) | Use `MediaStore` / SAF for writing to the chosen output folder instead of legacy `WRITE_EXTERNAL_STORAGE` |

---

## 7. Edge Cases & Error States

| Scenario | Behavior |
|---|---|
| URL doesn't match any yt-dlp extractor and isn't a direct media/manifest link | Show **"Couldn't recognize this link"** with a "Try anyway as direct download" fallback |
| Extraction succeeds but the format list is empty | Show **"No downloadable streams found"** |
| Video is private / login-required / geo-blocked | Surface the underlying yt-dlp error message directly, don't paraphrase it into something vaguer |
| Network drops mid-download | Auto-retry with backoff (e.g. 3 attempts); on final failure, mark **Failed · Tap to retry** in the Download Manager |
| User selects Video + Audio with incompatible codecs for the target container | Silently fall back to MKV (§4.3) rather than failing the remux |
| Storage full | Block the download before it starts, show **"Not enough storage space"** with the required size |
| Duplicate filename in the destination folder | Auto-suffix — `Title (1).mp4`, `Title (2).mp4` — never silently overwrite |
| Background Fetching enabled but another VPN app is already active | Show a persistent state in Settings: **"Background Fetching is off — another VPN connection is active"**, don't fail silently |
| Monitored app uses certificate pinning or doesn't trust user certs (§3.3) | No notification will ever fire for that app; nothing to "fail" — consider a one-time note in the app picker for apps known to be unreliable this way |
| App killed mid-download by the OS | On relaunch, Download Manager shows the item as **Paused**, resumable from the last completed segment/byte offset (both engines support resuming) |
| Share-intent received while a Fetch is already in progress from the homepage | Quick popup (§4.4) still opens independently; both can proceed as separate queue items |

---

## 8. Distribution Notes *(new)*

- Google Play's policy generally prohibits apps that facilitate downloading from platforms like YouTube; most yt-dlp-based downloader apps (NewPipe, Seal, and others) distribute via direct APK, F-Droid, or GitHub Releases instead of the Play Store. Plan your update mechanism accordingly.
- Since sideloaded APKs don't get Play Store auto-updates, add a lightweight in-app update checker against your GitHub Releases feed (or wherever you publish) — a standard pattern for this class of app.
- Firebase is already in your toolchain — Crashlytics and Analytics are a reasonable, low-effort addition given that, though nothing in this spec strictly requires them.

---

## 9. Out of Scope for This Version

Ideas worth logging but not required by anything above — don't build unless separately requested:

- Clipboard auto-detection (floating suggestion when a video link is copied)
- Playlist / batch download from a single URL
- Subtitle embedding into the container vs. sidecar file (current spec: sidecar file only)
- Scheduled/queued downloads (e.g. Wi-Fi-only, overnight)
