# Android Video Downloader — App Specification (v2)

**Platform:** Android · Kotlin · Jetpack Compose · Material 3 · minSdk 26 · targetSdk 34 · arm64-v8a
**Theme:** Light by default, manual toggle to Dark in Settings
**Engines:** NewPipe Extractor (fast extraction: YouTube, SoundCloud, PeerTube, Bandcamp, media.ccc.de) · yt-dlp (all other sites + progressive downloads) · N_m3u8DL-RE (HLS `.m3u8` / DASH `.mpd`) · FFmpeg (remux/mux only — no re-encode)
**Project:** VidGrab (`com.videodownloader.app`) — v2 of this document matches the structure at commit `3eafb86`
**Updated:** 17 Nov 2026 (v2.1, see §0 item 8)

---

## 0. What Changed in v2

1. **Router rebuilt from your flowchart (§2.1).** Node labels are kept exactly as drawn. Three differences from v1: NewPipe Extractor is now an engine; `.ism` is no longer routed to N_m3u8DL-RE (your flowchart lists only `.m3u8` and `.mpd`); yt-dlp is no longer the first stop for YouTube.
2. **Updates added (§4.8 screen, §8 system).** Settings → Updates checks yt-dlp, NewPipe Extractor, N_m3u8DL-RE and the app. Engines apply after an app restart. The app itself needs Android's installer.
3. **CA certificate + VPN rewritten as hard requirements (§3.4–§3.10).** The "VPN blocks the network while YouTube plays" failure has a short list of root causes. Each one is now a numbered rule (P1–P14) with the symptom it prevents, a per-connection decision table, and a test matrix.
4. **Security flag — fix before release.** `current_vd_ca.p12` (CA private key) and `download_VidGrab_CA.crt` are committed at the repo root. Anyone holding that key can impersonate any website to every device that installed that CA. See §3.4 "Never ship a CA".
5. **Three feasibility flags, each with a fallback written into the spec:**
   - NewPipe Extractor is compiled into the APK. A runtime update needs a dex payload built by your CI (§8.1).
   - Android 10+ blocks `exec` from app-writable folders for targetSdk ≥ 29. N_m3u8DL-RE hot-update needs an exec probe, with "updates with the app" as the fallback (§8.1).
   - The manifest in `PROJECT_STRUCTURE.md` declares `MANAGE_EXTERNAL_STORAGE` and `SYSTEM_ALERT_WINDOW`. v1 specified scoped storage only. Both are now listed in §6 with the reason or the removal advice.
6. **Where your flowchart is silent, I made three calls — change any of them:**
   - Both "Fallback to yt-dlp" boxes are a single attempt with no retries. If that attempt fails, the result is the same terminal Extractor Error as "No Fallback".
   - Retries apply only to transient errors. Permanent errors (private, login-required, geo-blocked, removed, DRM) stop at once.
   - If Advanced Options contains a Cookie or Authorization header, NewPipe is skipped and the URL goes straight to yt-dlp, because NewPipe cannot send them. This rule is **not** in your flowchart.
7. **Kept from v1:** symmetric Mix vs. Video/Audio rule, virtual mix, multi-audio-track MKV rule, Download Manager, notification channels, license notes.
8. **v2.1 consistency fixes (17 Nov 2026).** (a) The §4.5 example now says Chrome, not YouTube, because the YouTube app is never inspected (§3.8). (b) The §3.6 learning table now includes alert `no_application_protocol (120)`, which an h2-only client sends when we offer `http/1.1` only. (c) A cross-reference in §3.3 pointed to §8 instead of §7. (d) §8.4 now says how yt-dlp, which has no staging folder, is smoke-tested and rolled back. The design spec v2.1 also fixes the Update row layout (status chip on the header line, action button on its own row).

---

## 1. Overview

A multi-source Android video downloader. Three ways in: paste a URL on Home, share a link to the app from another app, or let the app detect video traffic from apps you chose to monitor. Every path ends at the same router (§2.1), the same stream-selection logic and the same download engines.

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
| Skip NewPipe | Advanced Options holds a Cookie or an Authorization header → treat as "No" and go to yt-dlp (§0 item 6). |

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

**Shared by every entry point.** Home Fetch, the share popup, Detected cards and the notification "More Options" all call this one router. Headers captured by background detection are passed to whichever engine runs (`N_m3u8DL-RE -H "Name: value"`, yt-dlp `--add-header "Name:value"`).

### 2.2 Library Integration

| Component | Recommendation | Notes |
|---|---|---|
| yt-dlp | `io.github.junkfood02.youtubedl-android:library` (pinned at 0.17.3 in your build) | Bundles yt-dlp + a Python runtime. Needs `android:extractNativeLibs="true"` in the manifest. Optional `:ffmpeg` and `:aria2c` modules. Runtime update: `YoutubeDL.getInstance().updateYoutubeDL(context, UpdateChannel.STABLE)`. Unlicense. |
| NewPipe Extractor | JitPack `com.github.TeamNewPipe:NewPipeExtractor:<tag>` | Pure JVM. GPL-3.0. Needs your `NewPipeDownloader` (OkHttp) implementation, already in the project. |
| N_m3u8DL-RE | Official Android (Bionic) arm64 release asset. Match the asset by the substring `bionic-arm64` (v1 called it `android-bionic-arm64.tar.gz`) | Rename to `libnm3u8dlre.so`, place in `app/src/main/jniLibs/arm64-v8a/`. With `android:extractNativeLibs="true"` it is extracted with exec permission. Run with `ProcessBuilder` from a coroutine; parse stdout for progress. MIT. |
| FFmpeg | `libffmpeg.so` in `jniLibs` (LGPL, no external codecs) | Mux only. FFmpegKit was retired in Jan 2025 — keep your current build and re-check the maintained fork at each release. Updates with the app. |

Bundled versions are written to `assets/engines.json` by `scripts/download_binaries.ps1` at build time. That file is the "current version" source for NewPipe Extractor and N_m3u8DL-RE until a payload update replaces it (§8).

### 2.3 Licensing Notes

*Not legal advice — flagging what to check with someone who can give it.*

- `youtubedl-android` and NewPipe Extractor are both GPL-3.0. Bundling them means the app should be distributed under GPL-3.0-compatible terms, including source availability.
- FFmpeg (min, no external codecs) is LGPL-3.0.
- yt-dlp is Unlicense. N_m3u8DL-RE is MIT.
- Self-update (§8) downloads GPL/MIT components from their upstream releases. Keep upstream license files with any payload you mirror.

---

## 3. Background Fetching, CA Certificate & VPN Playback Safety

### 3.1 How It Works

1. A local `VpnService` creates a TUN interface and routes **only** the traffic of the apps chosen in §4.7 through it (`Builder.addAllowedApplication()`).
2. Routed packets go to a userspace relay (`TunPacketRelay` → `TcpSessionHandler` → `LocalProxyServer`).
3. For each TCP connection the relay decides **per connection** whether to *inspect* (terminate TLS locally with a forged certificate and read headers) or to *splice* (copy bytes untouched). §3.6 is the decision table. **Inspecting is the exception, not the default.**
4. On a media match (`.m3u8`, `.mpd`, video/audio content-type, known API endpoints) the proxy captures URL, method, Cookie, Origin, Referer, User-Agent and any other headers, emits a "video detected" event, and passes the headers to the engines (§2.1).
5. Only request line + headers are parsed. Bodies are piped through untouched.

**Operating modes**

| Mode | Meaning | Entered when |
|---|---|---|
| Off | No VPN. | Switch is off, consent revoked, another VPN is active, no monitored apps chosen |
| Inspect | VPN up, inspection allowed on eligible hosts. | Switch on **and** VPN consent granted **and** CA verified installed (§3.4) **and** watchdog clear |
| Passthrough | VPN up, nothing is decrypted. Everything is spliced/relayed. Detection limited to SNI "playback signals" (§3.8). | CA missing or removed, no screen lock, or watchdog tripped (auto-returns to Inspect after 10 min) |

### 3.2 Apps-to-Monitor Picker

Settings → Background Fetching → "Apps to Monitor" opens a full-screen list of installed apps (icon, name, checkbox, multi-select, search box). Only apps holding `INTERNET` are listed. Apps on the learned-pinned list (§3.6 rule 7) get the caption **May not work with detection**.

### 3.3 Known Constraints

- **Most big apps ignore user-installed CAs.** Since Android 7 (API 24) an app trusts a user CA only if its developer opted in. In practice YouTube, Instagram, Facebook, X and TikTok do not trust it, and several also pin certificates. Chrome does trust user CAs. Test your actual target apps early — this is the largest feasibility risk in the feature.
- **Certificate pinning** is a second wall on top of that. No network-layer workaround exists. For these apps the Share and Fetch flows remain the real download path (§3.8).
- **DRM streams** (Widevine) stay encrypted even if the manifest is captured.
- **One VPN at a time.** If another VPN is active, Background Fetching cannot run (§4.7, §7).
- **Foreground service required** with an ongoing notification. Request the battery-optimization exemption on first enable.
- **Rooted devices** can place the CA in the system store; that path is unsupported and not tested here.

### 3.4 CA Certificate — Generation, Install, Verification

**Generation**

| Item | Rule |
|---|---|
| When | First time Background Fetching is enabled, on the device. Never at build time. |
| Never ship a CA | The CA private key must never be in the APK, `assets/`, `BuildConfig` or Git. **`current_vd_ca.p12` and `download_VidGrab_CA.crt` at your repo root are a development CA: remove them from the repo (and purge history with `git filter-repo`), add `*.p12` and `*.crt` to `.gitignore`, and uninstall that CA from every test phone.** Release builds must refuse to start Inspect mode if the CA was loaded from anywhere except the on-device generated store. |
| CA key | ECDSA P-256, `SHA256withECDSA`. |
| CA subject | `CN=VidGrab Local CA <8 random hex>, O=VidGrab`. Random suffix so a re-install never collides with an old one. |
| CA extensions | `BasicConstraints CA:TRUE, pathLen:0` (critical) · `KeyUsage keyCertSign, cRLSign` (critical) · `SubjectKeyIdentifier`. Validity 5 years. |
| Leaf certificate | One shared P-256 key pair for all leaves (key generation per host is too slow on a phone). SAN `dNSName` = the SNI host (or `iPAddress` for IP literals); the CN is ignored by modern clients. `ExtendedKeyUsage serverAuth` · `KeyUsage digitalSignature` · `AuthorityKeyIdentifier` · random positive 128-bit serial · `notBefore` = now − 1 day · `notAfter` = now + 90 days. LRU cache of 512 leaves. |
| Storage | PKCS#12 at `noBackupFilesDir/ca/ca.p12`. Its password is a random 32-byte value wrapped by an AndroidKeyStore AES-256-GCM key (alias `vidgrab_ca_wrap`, non-exportable). Exclude from backup (`allowBackup="false"` or data-extraction rules). |
| Public file | Export `VidGrab_CA.crt` (PEM) to Downloads through `MediaStore` for installation. |

**Installation (Android 11 and newer — cannot be automated)**

`KeyChain.createInstallIntent()` and similar intents cannot install a CA on Android 11+. The user must install it from Settings. The app does this:

1. Check `KeyguardManager.isDeviceSecure()`. If false, show **Set a screen lock first** (Android refuses CA installs without a PIN, pattern or password) and stop.
2. Write `VidGrab_CA.crt` to Downloads.
3. Show the instruction sheet (exact copy in the design spec §8) and open `Settings.ACTION_SECURITY_SETTINGS`.
4. The user follows: Settings → Security & privacy → More security & privacy → Encryption & credentials → Install a certificate → CA certificate → **Install anyway** → pick `VidGrab_CA.crt`. Wording varies by phone (Samsung: Security and privacy → More security settings → Install from device storage → CA certificate).
5. Android then shows a standing "Network may be monitored" notice. That is expected; the instruction sheet says so.

**Verification (the app must not guess)**

```
KeyStore ks = KeyStore.getInstance("AndroidCAStore"); ks.load(null)
for alias in ks.aliases() where alias.startsWith("user:"):
    if sha256(cert.encoded) == ourFingerprint → installed
```

Run on every return to the app from Settings, on every VPN start, and every 24 h while Inspect is on. Result `installed` → Inspect allowed. `missing` → Passthrough + banner **Certificate missing — detection is limited** (§4.7).

**Your own app's trust**

Release builds must not trust user CAs for the app's own traffic (`network_security_config.xml` keeps `<certificates src="user"/>` in the debug config only). The engines' downloads are unaffected: VidGrab's own package is never in the allowed-apps list, so its traffic does not enter the TUN.

### 3.5 VPN Service Configuration

| Setting | Value / rule |
|---|---|
| Manifest | `<service android:name=".data.vpn.SniffVpnService" android:permission="android.permission.BIND_VPN_SERVICE" android:foregroundServiceType="systemExempted" android:exported="false">` with intent filter `android.net.VpnService`. Android lists VPN apps as a valid `systemExempted` use (needs `FOREGROUND_SERVICE_SYSTEM_EXEMPTED`). |
| Addresses | IPv4 `10.215.0.2/32` **and** IPv6 `fd00:215::2/128` |
| Routes | `0.0.0.0/0` and `::/0`. **Only add a route family the relay really handles** (rule P10). |
| Allowed apps | `addAllowedApplication(pkg)` for each monitored app. **If the list is empty, do not call `establish()`** — a VPN with no allowed apps routes the whole device through the TUN. Never mix `addAllowedApplication` and `addDisallowedApplication` (the builder throws). |
| MTU / MSS | MTU 1500. The relay advertises MSS 1400 on every SYN-ACK it generates. |
| DNS | `addDnsServer("10.215.0.1")` and `addDnsServer("fd00:215::1")` (virtual resolver). Relay answers by forwarding to the real DNS (rule P6). |
| Underlying network | `setUnderlyingNetworks(arrayOf(activeNetwork))`, refreshed from a `ConnectivityManager.NetworkCallback` on every change (rule P11). |
| Bypass | Leave `allowBypass` at its default (true). |
| Sockets | Every upstream socket: `protect(socket)` **before** `connect()`, plus `network.bindSocket(socket)` (rule P5). |
| Lifecycle | `onRevoke()` → close TUN, stop service, flip the switch to Off, post the notice **Background Fetching stopped — another VPN took over**. `onDestroy()` → close TUN and all sessions. `ACTION_MY_PACKAGE_REPLACED` → restart the service if the switch is On. Boot: restart if the switch is On and consent still exists. |
| Notification | Ongoing, silent, channel `vpn_service`. Title **Background Fetching is on**, body **Watching 3 apps**, action **Turn off**. The action is the user's kill switch. |

### 3.6 Per-Connection Decision Table (the core of "never break playback")

For each new TCP connection from the TUN, evaluate in this order and stop at the first match.

| # | Check | Result |
|---|---|---|
| 1 | Mode is Passthrough, or CA not verified | **SPLICE** |
| 2 | Destination port ≠ 443 and ≠ 80 (DoT 853, push 5228, MQTT, custom) | **SPLICE** |
| 3 | Port 80 | Parse request line + headers, forward unchanged (sniff only) |
| 4 | Port 443: accept the client side at TCP level, **peek** the ClientHello (up to 16 KB, do not answer). Read SNI, ALPN and whether ECH is used. | continue |
| 5 | Host unknown: no SNI, or ECH hides it, and the destination IP is not in the DNS cache | **SPLICE** |
| 6 | Host matches the **Never-inspect list** (§3.8 starter list) | **SPLICE** |
| 7 | Host is in the **learned-bypass cache**, or the owning app is a **learned-pinned app** (see below) | **SPLICE** |
| 8 | Otherwise | **INSPECT** |

**INSPECT procedure**

1. Open the upstream connection (`protect()`ed). Run the real TLS handshake with the system trust store. **Never disable upstream certificate validation.**
2. If upstream validation fails: close the client connection (send a fatal alert). Never present a valid forged certificate for a site whose real certificate failed.
3. Offer ALPN `http/1.1` only on both sides (no h2 framing to parse). A host that needs h2 (gRPC) fails the client handshake and is auto-learned into the bypass cache.
4. Present the forged leaf. Client handshake timeout: 5 s.
5. Read request headers; pipe bodies. After the first media match on a connection, switch that connection to **PIPE** (still TLS-terminated, no more HTTP parsing).

**Learning (self-healing)**

| Event within 3 s of our ServerHello | Action |
|---|---|
| Client alert `unknown_ca (48)`, `bad_certificate (42)`, `certificate_unknown (46)`, `handshake_failure (40)` or `no_application_protocol (120)` | Add the **exact host** to `mitm_bypass` (Room table: `host, reason, firstSeen, expiresAt`), TTL 7 days |
| Client closes or resets with no application data | Same |
| 3 different hosts of one registrable domain fail | Promote the whole registrable domain |
| ≥ 3 failed handshakes from one app in 10 min with zero successes | Mark the app **learned-pinned** for 24 h: whole app SPLICE; show the picker caption |

The client app retries on a fresh connection, and the retry is spliced, so playback recovers within one retry. The built-in list (§3.8) makes the first failure avoidable for known hosts.

### 3.7 Playback-Safety Rules — Hard Requirements

Each rule lists the symptom you see when it is broken. Treat P1–P14 as acceptance criteria.

| # | Rule | Symptom if broken |
|---|---|---|
| P1 | **Fail open.** No path may leave a connection hanging. Any exception in a session closes both sockets (RST). 3 session crashes in 10 s → Passthrough. | Spinner forever |
| P2 | **CA gate.** Inspect only when the CA is verified installed (§3.4). Otherwise Passthrough. | Every HTTPS request in the monitored app fails; app looks "offline" |
| P3 | **Peek before deciding.** Read SNI first. No SNI and no DNS-cache host → SPLICE. | Handshake failures on ECH / IP-literal connections |
| P4 | **Never-inspect list + learned bypass + learned-pinned apps** (§3.6). YouTube and Google hosts are never inspected. | "Something went wrong" / no playback in YouTube |
| P5 | **Protect and bind every upstream socket.** The TUN read loop and the upstream write path run on separate coroutines. | Routing loop, 100% CPU, dead network, battery drain |
| P6 | **DNS.** Forward UDP/53 and TCP/53 from the virtual resolver to the underlying network's DNS through a protected socket. Reply within 3 s. On failure reply SERVFAIL — never drop. Retry over TCP if the TC bit is set. Cache answers (honour TTL, cap 5 min) and keep an IP → host map for rule P3. | App shows offline instantly |
| P7 | **UDP and QUIC.** For hosts in the Never-inspect list or the bypass cache, relay UDP 443 end-to-end (NAT table, idle timeout 30 s, DNS 5 s) so QUIC works. For hosts that will be inspected, answer UDP 443 at once with ICMP Destination Unreachable (IPv4 type 3 code 3, IPv6 type 1 code 4) so the app falls back to TCP immediately. **Never drop QUIC silently.** | 3–10 s stall at the start of every video; repeated buffering |
| P8 | **TCP stack correctness.** Window scaling on; per-session buffers ≥ 256 KB with backpressure (pause reading that session, not the whole TUN); handle FIN, RST and half-close; established idle timeout 120 s; SYN timeout 10 s; max 1024 sessions with LRU eviction of the oldest idle; MSS clamp 1400. | Buffering on a fast network; stalls under load |
| P9 | **Throughput budget.** A spliced flow must sustain ≥ 30 Mbps on a mid-range arm64 phone using ≤ 15% of one core. Use pooled direct ByteBuffers; no per-packet allocation; no per-packet logging. | Video drops to low quality; phone heats up |
| P10 | **Route only what you relay.** The relay must handle IPv4 **and** IPv6 (most Indian mobile networks are IPv6-first). If IPv6 is not implemented, do not add the `::/0` route; accept that detection is blind for IPv6 traffic. | IPv6 black hole, or detection works on Wi-Fi but never on mobile data |
| P11 | **Network changes.** On Wi-Fi ↔ mobile change: `setUnderlyingNetworks`, rebind sockets, reset affected sessions (RST), clear the DNS cache. | Video freezes after leaving Wi-Fi until the app restarts |
| P12 | **Lifecycle.** Foreground service with a persistent notification and a **Turn off** action. `onRevoke`, `onDestroy` and process death close the TUN, which returns the apps to normal routing automatically. | Phone "stuck on VPN" |
| P13 | **Watchdog.** Every 2 s compare packets read from the TUN with packets written back. Sessions > 0, ≥ 20 packets out, 0 packets back for 8 s → switch to Passthrough for 10 min and post **Detection paused to keep playback smooth** with a **Resume** action. | A silent total stall |
| P14 | **Foreground-service types.** VPN: `systemExempted`. Downloads: `dataSync`. On Android 15 a `dataSync` service has a 6-hour limit per 24 h: implement `onTimeout()` to pause downloads and post **Downloads paused — tap to resume**. | Downloads killed after 6 h |

### 3.8 YouTube and Other Pinned Apps

- **The YouTube app is never inspected.** Its TCP is spliced and its UDP/QUIC is relayed, so playback behaves exactly as without the VPN.
- **Detection for pinned apps does not need decryption.** A *playback signal* is raised when ≥ 2 MB flows from a media-CDN host of that app within 10 s (for YouTube: `*.googlevideo.com`). The event carries the app name but **no URL**.
- **What the user sees:** a Detected card and a notification that say the video is playing and point to Share → VidGrab (copy in the design spec §8). The share path uses the router (§2.1), which gets the real URL from the app itself.
- **Starter Never-inspect list** (ships in `assets/mitm_policy.json`; verify per app on a device):
  `*.googlevideo.com`, `*.youtube.com`, `youtu.be`, `*.youtube-nocookie.com`, `*.ytimg.com`, `*.ggpht.com`, `*.googleapis.com`, `*.gstatic.com`, `*.google.com`, `*.googleusercontent.com`, `*.gvt1.com`, `*.gvt2.com`, `*.googlesyndication.com`, `*.doubleclick.net`.
- **Media-CDN bypass (your commit `3eafb86`)** stays. A CDN host may be bypassed only if the detection for that video is produced from a different host (API or manifest host). Because the proxy pipes bodies after a match (§3.6), most CDN hosts do not need bypassing for throughput.

### 3.9 Troubleshooting — Symptom → Cause → Rule

| Symptom | Likely cause | Check |
|---|---|---|
| All HTTPS fails in a monitored app right after enabling | CA not installed, or removed later | P2, §3.4 verification |
| YouTube shows an error or spins, only with Background Fetching on | Google host inspected, or QUIC dropped | P4, P7 |
| Videos start after a 5–10 s delay | UDP 443 dropped silently | P7 |
| Monitored app shows "offline" at once | DNS not forwarded or answered | P6 |
| **Whole phone** loses internet | VPN started with no allowed apps | §3.5 Allowed apps |
| CPU at 100%, phone hot, no network | Unprotected upstream socket (loop) | P5 |
| Buffering on fast Wi-Fi | Window or backpressure problem; per-packet allocation | P8, P9 |
| Works on Wi-Fi, not on mobile data | IPv6 not relayed | P10 |
| Freezes after Wi-Fi ↔ mobile switch | Underlying network not updated | P11 |
| VPN gone after an app update | Service not restarted | §3.5 Lifecycle |
| "Detection paused" notification appears | Watchdog tripped | P13 — read the counters below |

Counters to log (no per-packet logs, no URLs beyond host): `sessions.active`, `inspect.ok`, `inspect.fail.<alert>`, `splice.count`, `quic.relayed`, `quic.icmp`, `dns.timeouts`, `watchdog.trips`, `mode.changes`.

### 3.10 Acceptance Test Matrix

| Test | Pass when |
|---|---|
| YouTube app, 1080p, Background Fetching **on**, YouTube monitored | Playback starts in ≤ 2 s, no stalls in 10 min, a playback signal appears |
| Same, with the CA **uninstalled** | Playback unaffected; Detected shows the certificate banner |
| Same, with QUIC allowed vs. blocked on the router | Equal start time (relay works) |
| Chrome playing an HLS page, CA installed | Video Detected fires; page plays normally |
| Wi-Fi → mobile data switch mid-video | Video recovers in ≤ 5 s |
| IPv6-only mobile network (Jio) | Playback fine; detection works if P10 implemented |
| Another VPN already active | Switch returns to Off with the exact banner, no crash |
| Force-stop VidGrab while a video plays | Video keeps playing; routing returns to normal |
| App update installed with the switch On | Service restarts; detection resumes without user action |
| 30-minute soak with 3 monitored apps | CPU < 15% average, no memory growth, 0 watchdog trips |

---

## 4. Screens

### 4.1 Home Screen

- Top app bar: **"Video Downloader"**
- URL field: full-width text field, placeholder **"Paste video or page URL"**, paste-icon affordance
- Primary button below it: **"Fetch"**
- Expandable row: **"Advanced Options"** with a chevron that flips on expand/collapse
- While the router retries (§2.1) the button label shows **"Retrying (1 of 2)..."** then **"Retrying (2 of 2)..."**

### 4.2 Advanced Options (expanded)

| Field | Placeholder |
|---|---|
| Origin | `https://example.com` |
| Referer | `https://example.com/page` |
| User-Agent | `Mozilla/5.0 …` |
| Cookie | `name=value; name2=value2` (multi-line) |
| Custom Headers | Repeatable Key / Value row pairs, **"+ Add Header"** under the list, **×** per row |

These feed the same **Fetch** button. A Cookie or Authorization header makes the router skip NewPipe (§2.1).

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

### 4.4 Share-Intent Quick Popup

Triggered from another app's share sheet.

- Title **"Quick Download"**, with Video and Audio tabs (design spec §5).
- Video tab: Mix streams only, highest pre-selected. Audio tab: audio-only streams.
- Buttons **"Download"** and **"More Options"** (opens Fetch Results with the fetched list carried over, no re-fetch).
- No Mix stream: best video-only stream labeled **"Video only — no audio available"**.
- Parsing runs through §2.1. While it retries the popup shows **Retrying (1 of 2)...** in place of the shimmer caption.

### 4.5 Background-Detection Notification

- Title **"Video Detected"**. Body: source app + title when known, e.g. *"Playing in Chrome — tap to preview"*. The YouTube app never produces this notification, because its traffic is not decrypted (§3.8).
- Quality control: tap-to-cycle chip **"Quality: 1080p ▾"** through available Mix qualities.
- Actions: **"Download"**, **"More Options"**. Swipe dismisses.
- **Pinned-app variant** (§3.8): title **Video playing**, body **Playing in YouTube — tap Share → VidGrab to download**, one action **How to**. No quality chip, because there is no URL.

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
| Background Fetching | Master toggle **"Enable Background Fetching"**. When on: **"Apps to Monitor"** and the first-enable setup (design spec §8: apps → certificate → battery → VPN consent). Status chip **Active** / **Paused**. Banners: **Certificate missing — detection is limited**; **Background Fetching is off — another VPN connection is active**. |
| Multiple Audio Tracks | Toggle |
| Theme | Light (default) / Dark |
| Number of Threads | 1–32, default 4. Feeds yt-dlp `-N` and N_m3u8DL-RE `--thread-count`. |
| Storage Location | Folder picker (SAF). Default: public Downloads. |
| **Updates** *(new)* | Opens §4.8. Supporting text: **Check for engine and app updates**, or **{n} updates available**, or **Restart to apply updates**. Trailing count chip when n > 0. |
| Contact Us | Subject **"App Feedback — v{versionName}"**, body placeholder **"Describe the issue or suggestion…"**, **"Send"** opens mailto with app, Android and device info appended. |
| About | App version, engine versions (yt-dlp, NewPipe Extractor, N_m3u8DL-RE, FFmpeg build), open-source licenses |

### 4.8 Updates Screen *(new)*

Reached from Settings → Updates. Four components: three engines and the app. Full layout, copy and states are in the design spec §7a. Behavior in short:

| Item | Behavior |
|---|---|
| **Check for updates** | Checks all four in parallel (§8.2). Each row shows its own spinner and result. |
| Engine row (yt-dlp, NewPipe Extractor, N_m3u8DL-RE) | Shows `installed → latest`, size, **Update**. After download and verification the row says **Restart to apply**. |
| App row | Shows `installed → latest`, size, **Download**. After verification the row says **Ready to install** with **Install**, which hands off to Android's installer. |
| **Restart app** bar | Appears when at least one engine is staged. Restarting applies every staged engine (§8.4). |
| Auto-check | Opening the screen checks if the last check was > 12 h ago. Pull-to-refresh forces a check. |

---

## 5. Notification Channels

| Channel ID | Name | Importance | Used for |
|---|---|---|---|
| `download_progress` | Download Progress | Low (silent, ongoing) | Foreground-service progress while a download runs |
| `video_detected` | Video Detected | Default | §4.5 prompts |
| `download_complete` | Download Complete | Default | Success/failure per finished download |
| `vpn_service` | Background Fetching Active | Low | Ongoing VPN service notification; "Detection paused" and "stopped" notices |
| `updates` *(new)* | Updates | Low | **Update ready to install** (app), **Restart to apply** (engines), **VidGrab updated** after an install |

---

## 6. Permissions

| Permission | Why |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Downloading; `setUnderlyingNetworks` and network callbacks (P11) |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_DATA_SYNC` | Download service (`dataSync`) |
| `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` | VPN service (`systemExempted`, §3.5) |
| `POST_NOTIFICATIONS` (Android 13+) | Every notification in §5 |
| `BIND_VPN_SERVICE` (system-granted) | Background Fetching |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Keep the VPN service alive through Doze |
| `RECEIVE_BOOT_COMPLETED` | Restart the VPN service after reboot if the switch is On |
| `REQUEST_INSTALL_PACKAGES` *(new)* | Install app updates. The user must also allow **Install unknown apps** for VidGrab (§8.5). |
| `BIND_ACCESSIBILITY_SERVICE` (system-granted) | `MediaDetectionAccessibilityService` (already in your project) |
| `SYSTEM_ALERT_WINDOW` | Used by `QuickDownloadPopup` (top floating heads-up). Needs the user to grant **Display over other apps**. If not granted, fall back to the §4.5 notification. |
| `<queries>` entries | Apps-to-Monitor picker without `QUERY_ALL_PACKAGES` where possible |
| Scoped storage | Write through `MediaStore` / SAF. **`MANAGE_EXTERNAL_STORAGE` in your manifest contradicts this** — remove it unless a feature really needs all-files access; if kept, add a grant screen to first run. |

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

**Background Fetching, certificate and VPN**

| Scenario | Behavior |
|---|---|
| Another VPN active | Settings state **Background Fetching is off — another VPN connection is active** |
| CA not installed or later removed | Passthrough mode + banner **Certificate missing — detection is limited** |
| No screen lock on the phone | Setup step 2 blocked with **Set a screen lock first** |
| User denies VPN consent | Switch returns to Off; snackbar **Background Fetching was not enabled** |
| Monitored app is pinned or ignores user CAs | Learned-pinned (§3.6): spliced; picker caption **May not work with detection** |
| Watchdog trips | Passthrough 10 min; notice **Detection paused to keep playback smooth** with **Resume** |
| Phone reboots with the switch On | Service restarts; if consent is gone the switch returns to Off |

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

- **Restart app** (the bar): stop `DownloadForegroundService` and `SniffVpnService`, start `MainActivity` with `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK`, then kill the process. If downloads are active, confirm first (design spec §7a). They return as Paused and resume.
- If the user kills the app instead of tapping Restart, the next launch applies the staged updates anyway.
- After a restart: if Background Fetching was On, the VPN service starts again automatically.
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
| `STATUS_SUCCESS` | The system replaces and kills the app. On `ACTION_MY_PACKAGE_REPLACED` post **VidGrab updated — tap to open** (channel `updates`) and restart the VPN service if the switch was On |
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

---

## 10. Out of Scope for This Version

- Clipboard auto-detection
- Playlist / batch download from one URL
- Subtitle embedding (sidecar only)
- Scheduled / Wi-Fi-only downloads
- Background (WorkManager) update checks and automatic update downloads
- Update channels (nightly/master) for yt-dlp
- Silent app updates
- Inspecting QUIC/HTTP-3 traffic
- Detection of pinned apps by URL (only playback signals, §3.8)
