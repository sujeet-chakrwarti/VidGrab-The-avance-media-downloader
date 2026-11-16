# VidGrab (VideoDownloader) — Project File Structure & Architectural Documentation

> Generated from Git Commit: `3eafb869ec9dc6ad7ff1b2792ffd535bc7f917f7`  
> **Commit Message:** `fix(detection, vpn, updates): match detected top popup design, bypass vpn mitm for cdn playback, and download/restart/install update flows`  
> **Author:** VidGrab Developer  
> **Date:** Sat Nov 14 07:51:57 2026 +0530  

---

## 1. Project Overview

**VidGrab** is a high-performance, multi-source Android video downloading application built with **Kotlin**, **Jetpack Compose (Material 3)**, and a modular multi-engine architecture. It provides three primary intake methods for downloading online video and audio:
1. **Direct Ingestion:** Pasting a URL into the Home screen.
2. **System Share Sheet Integration:** Sharing a link from any app (YouTube, Instagram, TikTok, Twitter/X, browsers) directly into VidGrab's quick download popup.
3. **Background Media Sniffing:** Passively detecting media streams in real-time from monitored apps using a local VPN proxy and TLS interception.

The application leverages three specialized media processing backends:
- **`yt-dlp` (`youtubedl-android`):** Extraction and progressive downloading across hundreds of web platforms.
- **`NewPipeExtractor`:** Ultra-fast, lightweight native YouTube and SoundCloud format extraction without browser or Python overhead.
- **`N_m3u8DL-RE`:** Native C++/Rust CLI binary for high-speed multi-threaded downloading and decryption of adaptive streaming manifests (HLS `.m3u8` and MPEG-DASH `.mpd`).
- **`FFmpeg`:** Native binary integration for lossless container multiplexing (`-c copy`) when combining separate video-only and audio-only streams into single MP4/MKV files.

---

## 2. Latest Git Commit Changes Summary (`3eafb86`)

The latest commit focused on stabilizing real-device background detection, refining user experience overlays, and implementing a complete end-to-end update system.

| Modified File | Summary of Changes | Why This File Was Modified |
| :--- | :--- | :--- |
| [`BackgroundFetchListener.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/engine/BackgroundFetchListener.kt) | Added detection deduplication, refined background format resolution, and improved notification dispatching. | Ensures background media sniffed from other apps triggers timely interactive notifications without duplicate alerts. |
| [`LocalProxyServer.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/vpn/LocalProxyServer.kt) | Added direct CDN bypass for media segment playback requests. | Prevents local MITM TLS proxying from breaking or throttling video playback inside monitored apps (e.g., YouTube/Instagram). |
| [`QuickDownloadPopup.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/quickpopup/QuickDownloadPopup.kt) | Aligned top floating popup layout, animations, and typography with Figma/design specs. | Delivers a non-intrusive floating heads-up UI when videos are detected while using other apps. |
| [`ShareReceiverActivity.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/quickpopup/ShareReceiverActivity.kt) | Refactored translucent activity lifecycle, window focus, and quick download dialog presentation. | Ensures sharing links from external apps opens the bottom-sheet dialog instantly without launching the heavy main app. |
| [`UpdatesScreen.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/settings/UpdatesScreen.kt) | Built full UI for checking, downloading, progress tracking, restarting, and installing engine/app updates. | Allows users to view current vs. latest versions of `yt-dlp`, `NewPipe`, `N_m3u8DL-RE`, and the app itself, and update them on demand. |
| [`UpdatesViewModel.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/settings/UpdatesViewModel.kt) | Implemented GitHub release fetching, direct asset downloading, checksum verification, and Android package installer intent dispatching. | Manages the business logic for downloading binaries/APKs and invoking Android's `PackageInstaller` or hot-reloading native modules. |

---

## 3. Complete Project File Tree (Tracked at HEAD)

```
f:\VidGrab\
├── .gitignore
├── android-video-downloader-spec.md
├── current_vd_ca.p12
├── download_VidGrab_CA.crt
├── popup_test.png
├── ui.xml
├── ui_cert.xml
├── VideoDownloader/
│   └── VideoDownloader/
│       ├── README.md
│       ├── build.gradle.kts
│       ├── export.py
│       ├── gradle.properties
│       ├── gradlew.bat
│       ├── myconversation.md
│       ├── settings.gradle.kts
│       ├── gradle/
│       │   └── wrapper/
│       │       ├── gradle-wrapper.jar
│       │       └── gradle-wrapper.properties
│       ├── scripts/
│       │   └── download_binaries.ps1
│       └── app/
│           ├── build.gradle.kts
│           ├── proguard-rules.pro
│           └── src/
│               └── main/
│                   ├── AndroidManifest.xml
│                   ├── jniLibs/
│                   │   └── arm64-v8a/
│                   │       ├── libffmpeg.so
│                   │       └── libnm3u8dlre.so
│                   ├── java/
│                   │   └── com/
│                   │       └── videodownloader/
│                   │           └── app/
│                   │               ├── MainActivity.kt
│                   │               ├── VideoDownloaderApp.kt
│                   │               ├── data/
│                   │               │   ├── engine/
│                   │               │   │   ├── BackgroundFetchListener.kt
│                   │               │   │   ├── BackgroundMediaRouter.kt
│                   │               │   │   ├── DownloadRouter.kt
│                   │               │   │   ├── FfmpegRemuxer.kt
│                   │               │   │   ├── N3u8DlEngine.kt
│                   │               │   │   ├── NewPipeDownloader.kt
│                   │               │   │   ├── NewPipeEngine.kt
│                   │               │   │   └── YtDlpEngine.kt
│                   │               │   ├── local/
│                   │               │   │   └── DownloadDatabase.kt
│                   │               │   ├── model/
│                   │               │   │   ├── AppSettings.kt
│                   │               │   │   ├── DownloadItem.kt
│                   │               │   │   └── StreamFormat.kt
│                   │               │   ├── notification/
│                   │               │   │   ├── DownloadNotificationManager.kt
│                   │               │   │   ├── NotificationActionReceiver.kt
│                   │               │   │   ├── NotificationChannels.kt
│                   │               │   │   └── VideoDetectedNotification.kt
│                   │               │   ├── repository/
│                   │               │   │   ├── DownloadRepository.kt
│                   │               │   │   └── SettingsRepository.kt
│                   │               │   ├── sniffer/
│                   │               │   │   ├── MediaDetectionAccessibilityService.kt
│                   │               │   │   └── MediaSniffer.kt
│                   │               │   └── vpn/
│                   │               │       ├── CertificateManager.kt
│                   │               │       ├── LocalProxyServer.kt
│                   │               │       ├── SniffVpnService.kt
│                   │               │       ├── TcpSessionHandler.kt
│                   │               │       └── TunPacketRelay.kt
│                   │               ├── service/
│                   │               │   └── DownloadForegroundService.kt
│                   │               ├── ui/
│                   │               │   ├── components/
│                   │               │   │   └── CommonComponents.kt
│                   │               │   ├── detected/
│                   │               │   │   └── DetectedVideosScreen.kt
│                   │               │   ├── downloadmanager/
│                   │               │   │   ├── DownloadManagerScreen.kt
│                   │               │   │   └── DownloadManagerViewModel.kt
│                   │               │   ├── fetchresults/
│                   │               │   │   ├── FetchResultsScreen.kt
│                   │               │   │   └── FetchResultsViewModel.kt
│                   │               │   ├── home/
│                   │               │   │   ├── HomeScreen.kt
│                   │               │   │   └── HomeViewModel.kt
│                   │               │   ├── navigation/
│                   │               │   │   └── NavGraph.kt
│                   │               │   ├── quickpopup/
│                   │               │   │   ├── QuickDownloadDialog.kt
│                   │               │   │   ├── QuickDownloadPopup.kt
│                   │               │   │   └── ShareReceiverActivity.kt
│                   │               │   ├── settings/
│                   │               │   │   ├── AppsToMonitorScreen.kt
│                   │               │   │   ├── AppsToMonitorViewModel.kt
│                   │               │   │   ├── SettingsScreen.kt
│                   │               │   │   ├── SettingsViewModel.kt
│                   │               │   │   ├── UpdatesScreen.kt
│                   │               │   │   └── UpdatesViewModel.kt
│                   │               │   └── theme/
│                   │               │       ├── Color.kt
│                   │               │       ├── Theme.kt
│                   │               │       └── Type.kt
│                   │               └── util/
│                   │                   └── ViewModelFactory.kt
│                   └── res/
│                       ├── drawable/
│                       │   ├── bg_btn_download_gradient.xml
│                       │   ├── bg_btn_more_options.xml
│                       │   ├── bg_dismiss_circle.xml
│                       │   ├── bg_notif_thumbnail_rounded.xml
│                       │   ├── bg_notification_card.xml
│                       │   ├── bg_quality_pill.xml
│                       │   ├── dot_purple.xml
│                       │   ├── ic_chevron_down.xml
│                       │   ├── ic_close_gray.xml
│                       │   ├── ic_download_white.xml
│                       │   ├── ic_launcher_foreground.xml
│                       │   ├── ic_play_badge.xml
│                       │   └── ic_video_purple.xml
│                       ├── layout/
│                       │   ├── notification_video_detected.xml
│                       │   └── notification_video_detected_expanded.xml
│                       ├── mipmap-anydpi-v26/
│                       │   ├── ic_launcher.xml
│                       │   └── ic_launcher_round.xml
│                       ├── mipmap-hdpi/
│                       │   ├── ic_launcher.png
│                       │   └── ic_launcher_round.png
│                       ├── mipmap-mdpi/
│                       │   ├── ic_launcher.png
│                       │   └── ic_launcher_round.png
│                       ├── mipmap-xhdpi/
│                       │   ├── ic_launcher.png
│                       │   └── ic_launcher_round.png
│                       ├── mipmap-xxhdpi/
│                       │   ├── ic_launcher.png
│                       │   └── ic_launcher_round.png
│                       ├── mipmap-xxxhdpi/
│                       │   ├── ic_launcher.png
│                       │   └── ic_launcher_round.png
│                       ├── values/
│                       │   ├── colors.xml
│                       │   ├── strings.xml
│                       │   └── themes.xml
│                       └── xml/
│                           ├── accessibility_service_config.xml
│                           ├── file_paths.xml
│                           └── network_security_config.xml
├── chat with claude/
│   ├── claude_conversation_data.json
│   ├── claude_conversation_reader.html
│   ├── claude_main_container.json
│   ├── claude_share_expanded.html
│   ├── claude_share_full.png
│   ├── claude_share_raw.html
│   ├── claude_share_raw.json
│   └── claude_stylesheets.json
└── design/
    ├── Video Downloader — Android App Design Spec.md
    ├── design.html
    ├── unpack_inner.py
    ├── unpack_notif.py
    ├── unpack_open.py
    ├── unpacked_design.html
    ├── image/
    │   ├── Detected notification, quality open.png
    │   ├── Detected notification.png
    │   ├── Detected, menu open.png
    │   ├── Detected.png
    │   ├── Downloads.png
    │   ├── Fetch Results, Audio.png
    │   ├── Fetch Results, Video.png
    │   ├── Fetch Results.png
    │   ├── Home, Advanced Options.png
    │   ├── Home.png
    │   ├── Settings.png
    │   ├── Share popup, Audio tab.png
    │   └── Share popup, Video tab.png
    └── unpacked_frames/
        ├── Detected_notification.html
        ├── Detected_notification_quality_open.html
        ├── Detected_notification_quality_open_template.html
        ├── Detected_notification_template.html
        ├── FetchResultsSections.html
        ├── FetchResultsSections_inner.html
        ├── Fetch_Results.html
        ├── Fetch_Results_Audio.html
        ├── Fetch_Results_Audio_inner.html
        ├── Fetch_Results_Video.html
        ├── Fetch_Results_inner.html
        ├── Share_popup_Audio_tab.html
        ├── Share_popup_Audio_tab_inner.html
        ├── Share_popup_Video_tab.html
        ├── notif_asset_7f68c8d7-a0d8-4dd7-a561-76ff48c54cb3.txt
        ├── notif_asset_b7576cc9-6289-4b2e-93ca-f0f32be53a25.txt
        ├── notif_asset_d985daad-01cd-4618-8645-f242d3dd119a.txt
        └── sections_body.html
```

---

## 4. File Details & Purpose ("Why Use That File")

### 4.1 Root & Project Configuration Files

- [`.gitignore`](file:///f:/VidGrab/.gitignore):  
  **Why use that file:** Prevents build artifacts (`build/`, `.gradle/`, `*.apk`, `*.aab`), local environment configs (`local.properties`), IDE project files (`.idea/`, `*.iml`), and operating system caches from polluting the Git repository.

- [`android-video-downloader-spec.md`](file:///f:/VidGrab/android-video-downloader-spec.md):  
  **Why use that file:** Serves as the single source of truth for the entire application architecture. Documents the download routing decision tree, mutual exclusion rules for stream formats, virtual mix pairing logic, VPN and TLS interception mechanics, notification channel specifications, and edge-case handling.

- [`current_vd_ca.p12`](file:///f:/VidGrab/current_vd_ca.p12):  
  **Why use that file:** A PKCS#12 encrypted keystore holding the VidGrab local Root Certificate Authority (CA) private key and certificate. Used by the VPN proxy during local development and testing to generate dynamic TLS certificates on the fly for MITM HTTPS stream interception.

- [`download_VidGrab_CA.crt`](file:///f:/VidGrab/download_VidGrab_CA.crt):  
  **Why use that file:** The public X.509 Root CA certificate exported in PEM/CRT format. Users install this into Android's system user certificate store (`Settings > Security > Install a certificate > CA certificate`) so that monitored apps trust the local proxy for background HTTPS media detection.

- [`popup_test.png`](file:///f:/VidGrab/popup_test.png):  
  **Why use that file:** A visual regression and layout verification screenshot captured on an Android device to validate that the floating Quick Download Popup matches the target UI design.

- [`ui.xml`](file:///f:/VidGrab/ui.xml):  
  **Why use that file:** Raw XML layout hierarchy dump generated via Android's `uiautomator dump`. Used for inspecting runtime accessibility nodes, node bounds, and view hierarchies when testing the Compose UI on physical devices.

- [`ui_cert.xml`](file:///f:/VidGrab/ui_cert.xml):  
  **Why use that file:** UI automator hierarchy dump captured during the system certificate installer screen. Used to verify and automate the certificate installation workflow on Android devices.

---

### 4.2 Gradle Build System & Developer Tooling

- [`VideoDownloader/VideoDownloader/build.gradle.kts`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/build.gradle.kts):  
  **Why use that file:** The root project build configuration. Configures top-level Gradle plugins (Android Gradle Plugin `8.5.2` and Kotlin `1.9.24`) applied across the workspace.

- [`VideoDownloader/VideoDownloader/settings.gradle.kts`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/settings.gradle.kts):  
  **Why use that file:** Configures plugin repositories, maven repositories (`google()`, `mavenCentral()`, and `jitpack.io` for `youtubedl-android`), and declares the `:app` subproject module.

- [`VideoDownloader/VideoDownloader/gradle.properties`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/gradle.properties):  
  **Why use that file:** Tunes the Gradle build environment: assigns JVM heap size (`-Xmx2048m`), enables AndroidX (`android.useAndroidX=true`), and activates non-transitive R classes for optimized build speeds.

- [`VideoDownloader/VideoDownloader/gradlew.bat`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/gradlew.bat):  
  **Why use that file:** Windows batch command-line wrapper that allows executing Gradle tasks (e.g. `gradlew.bat assembleDebug`) consistently without requiring a pre-installed Gradle instance on the host machine.

- [`VideoDownloader/VideoDownloader/gradle/wrapper/gradle-wrapper.properties`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/gradle/wrapper/gradle-wrapper.properties):  
  **Why use that file:** Specifies the pinned Gradle distribution version (`8.7-bin`) and download URL used by the Gradle wrapper.

- [`VideoDownloader/VideoDownloader/gradle/wrapper/gradle-wrapper.jar`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/gradle/wrapper/gradle-wrapper.jar):  
  **Why use that file:** The compiled Java bytecode executable responsible for downloading and bootstrapping the Gradle runtime specified in `gradle-wrapper.properties`.

- [`VideoDownloader/VideoDownloader/export.py`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/export.py):  
  **Why use that file:** Python build utility used for packing, exporting, or archiving the Android project structure and compiled artifacts for distribution.

- [`VideoDownloader/VideoDownloader/myconversation.md`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/myconversation.md):  
  **Why use that file:** Internal developer log maintaining records of architecture discussions, feature roadmaps, and requirements traceability.

- [`VideoDownloader/VideoDownloader/scripts/download_binaries.ps1`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/scripts/download_binaries.ps1):  
  **Why use that file:** PowerShell script that automates downloading precompiled native binaries (`libffmpeg.so`, `libnm3u8dlre.so`) for target architectures (arm64-v8a) and placing them directly into `jniLibs`.

- [`VideoDownloader/VideoDownloader/README.md`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/README.md):  
  **Why use that file:** Quick-start guide for developers detailing prerequisites, Android Studio setup steps, implemented feature modules, stubbed components, and dependency version manifests.

---

### 4.3 App Module Configuration & Manifest

- [`VideoDownloader/VideoDownloader/app/build.gradle.kts`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/build.gradle.kts):  
  **Why use that file:** The core application build script. Configures `compileSdk 34`, `minSdk 26`, `targetSdk 34`, Compose BOM (`2024.06.00`), Material 3, Room database (`2.6.1`), DataStore, OkHttp (`4.12.0`), `youtubedl-android` (`0.17.3`), `NewPipeExtractor`, coroutines, and ABI filter rules restricting native builds to `arm64-v8a`.

- [`VideoDownloader/VideoDownloader/app/proguard-rules.pro`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/proguard-rules.pro):  
  **Why use that file:** Protects classes, methods, and JNI entry points from being stripped or obfuscated by R8/ProGuard during release builds (essential for `youtubedl-android` Python reflection, Room DAOs, and native libraries).

- [`VideoDownloader/VideoDownloader/app/src/main/AndroidManifest.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/AndroidManifest.xml):  
  **Why use that file:** Defines Android system contracts: registers permissions (`INTERNET`, `FOREGROUND_SERVICE`, `BIND_VPN_SERVICE`, `POST_NOTIFICATIONS`, `MANAGE_EXTERNAL_STORAGE`, `SYSTEM_ALERT_WINDOW`, `REQUEST_INSTALL_PACKAGES`), registers `MainActivity` and `ShareReceiverActivity`, services (`SniffVpnService`, `DownloadForegroundService`, `MediaDetectionAccessibilityService`), broadcast receivers, and `androidx.core.content.FileProvider`.

---

### 4.4 Native Shared Libraries (`jniLibs`)

- [`libffmpeg.so`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/jniLibs/arm64-v8a/libffmpeg.so):  
  **Why use that file:** Precompiled 64-bit ARM shared library of FFmpeg. Enables fast, lossless container multiplexing (`-c copy`) to merge separate video-only and audio-only streams into single MP4/MKV files without CPU-heavy transcoding.

- [`libnm3u8dlre.so`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/jniLibs/arm64-v8a/libnm3u8dlre.so):  
  **Why use that file:** Precompiled 64-bit ARM binary of `N_m3u8DL-RE` (packaged as a `.so` file so the Android APK package manager gives it executable permissions in the app's native library directory). Handles high-speed multi-threaded downloading and decryption of HLS (`.m3u8`) and DASH (`.mpd`) video streams.

---

### 4.5 Application Core & Lifecycle

- [`MainActivity.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/MainActivity.kt):  
  **Why use that file:** The single-activity host for the Jetpack Compose user interface. Manages the Compose navigation stack, bottom navigation bar visibility, floating bottom bar interactions, runtime permission requests, and deep-link routing.

- [`VideoDownloaderApp.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/VideoDownloaderApp.kt):  
  **Why use that file:** The `Application` entry point. Initializes global singletons: the Room database, repositories, `DownloadRouter`, notification channels, `BackgroundMediaRouter`, and application-wide coroutine scopes.

---

### 4.6 Media Engines & Routing (`data/engine`)

- [`BackgroundFetchListener.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/engine/BackgroundFetchListener.kt):  
  **Why use that file:** Listens for raw media detection events emitted on `VideoDetectionBus` by the VPN proxy or accessibility service, resolves metadata via `BackgroundMediaRouter`, and triggers interactive detected video notifications and floating popup overlays.

- [`BackgroundMediaRouter.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/engine/BackgroundMediaRouter.kt):  
  **Why use that file:** Intelligent format resolver designed for background operations. Decides whether to parse a detected URL using NewPipe or yt-dlp, auto-selects the optimal quality preset (e.g. 1080p, 720p), and constructs ready-to-download format packages without blocking the main UI thread.

- [`DownloadRouter.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/engine/DownloadRouter.kt):  
  **Why use that file:** The central download orchestrator. Inspects input URLs to determine the appropriate processing strategy:
  - Direct video/audio files (`.mp4`, `.mp3`) -> `YtDlpEngine` progressive downloader.
  - Adaptive streaming manifests (`.m3u8`, `.mpd`) -> `N3u8DlEngine`.
  - Platform URLs (`youtube.com`, `instagram.com`, `x.com`) -> `YtDlpEngine` or `NewPipeEngine` extractor.
  - Video + Audio separate streams -> chains `FfmpegRemuxer` upon download completion.

- [`FfmpegRemuxer.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/engine/FfmpegRemuxer.kt):  
  **Why use that file:** Invokes the native `libffmpeg.so` binary using stream copy mode (`-c:v copy -c:a copy`) to rapidly combine separate video-only and audio-only streams into a single synchronized media container.

- [`N3u8DlEngine.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/engine/N3u8DlEngine.kt):  
  **Why use that file:** Manages execution of the native `libnm3u8dlre.so` process, passing arguments for concurrent segment downloads, decrypting protected chunks, and parsing stdout to stream real-time progress percentages to the database.

- [`NewPipeDownloader.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/engine/NewPipeDownloader.kt):  
  **Why use that file:** Implements `NewPipeExtractor`'s custom `Downloader` interface using OkHttp, configuring headers, cookies, and network timeouts for extraction requests.

- [`NewPipeEngine.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/engine/NewPipeEngine.kt):  
  **Why use that file:** Provides zero-overhead, pure-Kotlin stream extraction for supported platforms (YouTube, SoundCloud, PeerTube) without spinning up Python runtimes.

- [`YtDlpEngine.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/engine/YtDlpEngine.kt):  
  **Why use that file:** Interfaces with `youtubedl-android` to execute yt-dlp commands, extracting video metadata, available resolutions, codecs, and executing progressive HTTP downloads across hundreds of web domains.

---

### 4.7 Local Storage, Entities & Models (`data/local`, `data/model`)

- [`DownloadDatabase.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/local/DownloadDatabase.kt):  
  **Why use that file:** The Room SQLite database (`downloads.db`). Defines the schema and data access object (`DownloadDao`) providing reactive Kotlin Flows for tracking downloads and persisting queue states across process death.

- [`AppSettings.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/model/AppSettings.kt):  
  **Why use that file:** Immutable data models and preference keys defining application configuration (default download folder, theme mode, concurrent download limits, network constraints, monitored package names).

- [`DownloadItem.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/model/DownloadItem.kt):  
  **Why use that file:** Core Room entity and domain model representing an individual download task (ID, title, source URL, target file path, thumbnail, progress percentage, bytes transferred, speed, state, and error logs).

- [`StreamFormat.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/model/StreamFormat.kt):  
  **Why use that file:** Strongly-typed data models representing video streams, audio streams, and combined muxed formats (including resolution, bitrate, container extension, audio language tracks, and format IDs).

---

### 4.8 Notification System (`data/notification`)

- [`DownloadNotificationManager.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/notification/DownloadNotificationManager.kt):  
  **Why use that file:** Handles posting and updating system status bar notifications for active downloads (progress bar, download speed, ETA, pause/cancel actions) and completed downloads.

- [`NotificationActionReceiver.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/notification/NotificationActionReceiver.kt):  
  **Why use that file:** Android `BroadcastReceiver` that captures intent actions from notification action buttons (Pause, Resume, Cancel, or Immediate Download) and forwards them to `DownloadForegroundService`.

- [`NotificationChannels.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/notification/NotificationChannels.kt):  
  **Why use that file:** Creates and registers Android Notification Channels required for Android 8.0+ (`ongoing_downloads`, `completed_downloads`, and `detected_videos` with high importance).

- [`VideoDetectedNotification.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/notification/VideoDetectedNotification.kt):  
  **Why use that file:** Builds custom `RemoteViews` notifications for detected media streams, providing an interactive quality cycle button and a 1-tap download action directly inside the system shade.

---

### 4.9 Repositories (`data/repository`)

- [`DownloadRepository.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/repository/DownloadRepository.kt):  
  **Why use that file:** Repository layer abstracting database operations: managing download queue priorities, updating progress and status, resuming interrupted downloads on app start, and deleting completed files.

- [`SettingsRepository.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/repository/SettingsRepository.kt):  
  **Why use that file:** Repository managing app preferences using Jetpack DataStore Preferences, exposing reactive flows for instant UI updates when settings change.

---

### 4.10 Sniffer & VPN Traffic Interception (`data/sniffer`, `data/vpn`)

- [`MediaDetectionAccessibilityService.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/sniffer/MediaDetectionAccessibilityService.kt):  
  **Why use that file:** Android `AccessibilityService` that monitors foreground active apps and UI window content, capturing media URLs from browser address bars and social feeds without requiring VPN traffic interception.

- [`MediaSniffer.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/sniffer/MediaSniffer.kt):  
  **Why use that file:** Pattern-matching engine that inspects intercepted HTTP request URLs, headers, and MIME types to identify video stream manifests (`.m3u8`, `.mpd`, `.mp4`, `video/*`, `audio/*`).

- [`CertificateManager.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/vpn/CertificateManager.kt):  
  **Why use that file:** Generates and manages the local Root CA certificate and creates dynamic SSL/TLS server certificates for intercepted domain names during HTTPS proxy inspection.

- [`LocalProxyServer.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/vpn/LocalProxyServer.kt):  
  **Why use that file:** Embedded local HTTP/HTTPS proxy server running on `localhost`. Terminates TLS with dynamic certificates, sniffs media requests, and features CDN bypass logic so video playback remains uninterrupted.

- [`SniffVpnService.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/vpn/SniffVpnService.kt):  
  **Why use that file:** Android `VpnService` implementation establishing a virtual TUN interface that routes network traffic from selected apps to `LocalProxyServer` for media detection.

- [`TcpSessionHandler.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/vpn/TcpSessionHandler.kt):  
  **Why use that file:** Handles TCP connection tracking, handshakes, packet parsing, and reassembly between raw TUN IP packets and local socket proxies.

- [`TunPacketRelay.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/data/vpn/TunPacketRelay.kt):  
  **Why use that file:** High-performance coroutine packet pump that reads IP packets from the Android TUN file descriptor and forwards them to TCP/UDP session handlers.

---

### 4.11 Foreground Background Service (`service`)

- [`DownloadForegroundService.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/service/DownloadForegroundService.kt):  
  **Why use that file:** Android Foreground Service that keeps the app process alive and network sockets open during long-running downloads, acquiring partial wake-locks and updating the ongoing notification.

---

### 4.12 Presentation & Jetpack Compose UI (`ui/*`)

#### Common Components & Navigation
- [`CommonComponents.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/components/CommonComponents.kt):  
  **Why use that file:** Reusable Material 3 design system components (custom top app bars, floating bottom navigation bars, video preview cards, quality chips, progress rings, animated empty states).

- [`NavGraph.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/navigation/NavGraph.kt):  
  **Why use that file:** Defines the Jetpack Compose Navigation destinations (`Home`, `FetchResults`, `DownloadManager`, `DetectedVideos`, `Settings`, `AppsToMonitor`, `Updates`) and manages screen transitions.

- [`ViewModelFactory.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/util/ViewModelFactory.kt):  
  **Why use that file:** Factory class responsible for instantiating ViewModels with required constructor parameters (repositories, database DAOs, engines).

#### Theme & Styling
- [`Color.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/theme/Color.kt):  
  **Why use that file:** Color palette constants defining royal purple primary accents, slate dark backgrounds, light surfaces, and semantic colors.

- [`Theme.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/theme/Theme.kt):  
  **Why use that file:** Jetpack Compose `MaterialTheme` configuration implementing light-by-default styling with manual dark theme switching.

- [`Type.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/theme/Type.kt):  
  **Why use that file:** Material 3 typography definitions setting up font weights, letter spacing, and line heights.

#### Home Screen
- [`HomeScreen.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/home/HomeScreen.kt):  
  **Why use that file:** Main landing screen where users paste video links, toggle background sniffing, view recent downloads, and access advanced format extraction options.

- [`HomeViewModel.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/home/HomeViewModel.kt):  
  **Why use that file:** ViewModel for `HomeScreen`. Manages URL input state, checks system clipboard for copied links, initiates format resolution via `DownloadRouter`, and navigates to `FetchResultsScreen`.

#### Fetch Results Screen
- [`FetchResultsScreen.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/fetchresults/FetchResultsScreen.kt):  
  **Why use that file:** Format resolution screen displaying extracted video and audio streams, enforcing symmetric mutual-exclusion selection rules (Mix vs. Video/Audio) and offering virtual mix auto-pairing.

- [`FetchResultsViewModel.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/fetchresults/FetchResultsViewModel.kt):  
  **Why use that file:** Coordinates format selection logic, calculates total download sizes, pairs separate video and audio streams, and dispatches new download jobs to `DownloadRepository`.

#### Download Manager Screen
- [`DownloadManagerScreen.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/downloadmanager/DownloadManagerScreen.kt):  
  **Why use that file:** Screen displaying active, queued, and completed downloads, providing controls to pause, resume, cancel, delete, or open downloaded media with system players.

- [`DownloadManagerViewModel.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/downloadmanager/DownloadManagerViewModel.kt):  
  **Why use that file:** ViewModel observing the reactive download list from `DownloadRepository`, filtering items by status, and executing user actions (pause, resume, retry, file deletion).

#### Detected Videos Screen
- [`DetectedVideosScreen.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/detected/DetectedVideosScreen.kt):  
  **Why use that file:** Screen presenting all video streams passively captured by the VPN sniffer or accessibility service, allowing users to browse detected items, review source apps, and download formats.

#### Quick Download Popups & Share Sheet
- [`QuickDownloadDialog.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/quickpopup/QuickDownloadDialog.kt):  
  **Why use that file:** Bottom-sheet dialog for quick quality selection and instant download dispatching when URLs are shared or clicked from notifications.

- [`QuickDownloadPopup.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/quickpopup/QuickDownloadPopup.kt):  
  **Why use that file:** Floating top-screen overlay window that appears when a video is detected while using other apps, enabling one-tap downloads without switching apps.

- [`ShareReceiverActivity.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/quickpopup/ShareReceiverActivity.kt):  
  **Why use that file:** Lightweight transparent Activity handling incoming `android.intent.action.SEND` intents from external apps, immediately presenting the `QuickDownloadDialog`.

#### Settings, Monitored Apps & Updates
- [`SettingsScreen.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/settings/SettingsScreen.kt):  
  **Why use that file:** Preferences screen for configuring storage directories, concurrent download counts, network constraints (Wi-Fi only), theme selection, and CA certificate installation.

- [`SettingsViewModel.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/settings/SettingsViewModel.kt):  
  **Why use that file:** ViewModel binding user settings to `SettingsRepository` and handling CA certificate file export.

- [`AppsToMonitorScreen.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/settings/AppsToMonitorScreen.kt):  
  **Why use that file:** Allows users to select which installed applications should have their network traffic routed through the VPN sniffer.

- [`AppsToMonitorViewModel.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/settings/AppsToMonitorViewModel.kt):  
  **Why use that file:** Queries installed packages via Android's `PackageManager`, manages search/filter states, and saves selected packages to `SettingsRepository`.

- [`UpdatesScreen.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/settings/UpdatesScreen.kt):  
  **Why use that file:** Screen allowing users to check for updates, view release notes, track download progress, and install new versions of `yt-dlp`, `NewPipeExtractor`, `N_m3u8DL-RE`, or the VidGrab APK.

- [`UpdatesViewModel.kt`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/java/com/videodownloader/app/ui/settings/UpdatesViewModel.kt):  
  **Why use that file:** ViewModel responsible for querying the GitHub API for releases, downloading update binaries/APKs, validating checksums, and launching package installation intents.

---

### 4.13 Android Resources (`res/*`)

#### Drawables & Icons (`res/drawable/`)
- [`bg_btn_download_gradient.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/bg_btn_download_gradient.xml): Gradient background shape for primary download action buttons.
- [`bg_btn_more_options.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/bg_btn_more_options.xml): Border and background drawable for secondary option buttons.
- [`bg_dismiss_circle.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/bg_dismiss_circle.xml): Circular background shape for dismiss buttons in popups and notification cards.
- [`bg_notif_thumbnail_rounded.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/bg_notif_thumbnail_rounded.xml): Rounded corner clipping mask for video thumbnails in custom notifications.
- [`bg_notification_card.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/bg_notification_card.xml): Card container background for custom system notifications.
- [`bg_quality_pill.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/bg_quality_pill.xml): Capsule-shaped background for video resolution and audio quality pills.
- [`dot_purple.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/dot_purple.xml): Small purple dot indicating active/selected status.
- [`ic_chevron_down.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/ic_chevron_down.xml): Vector icon representing an expandable dropdown arrow.
- [`ic_close_gray.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/ic_close_gray.xml): Vector icon representing a close/dismiss 'X'.
- [`ic_download_white.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/ic_download_white.xml): Vector download icon for buttons and notification actions.
- [`ic_launcher_foreground.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/ic_launcher_foreground.xml): Vector asset for the adaptive app launcher icon foreground.
- [`ic_play_badge.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/ic_play_badge.xml): Video play badge overlaid onto video thumbnails.
- [`ic_video_purple.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/drawable/ic_video_purple.xml): Video camera icon in purple accent.

#### Notification Layouts (`res/layout/`)
- [`notification_video_detected.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/layout/notification_video_detected.xml): XML `RemoteViews` layout defining the collapsed custom notification view when a video is detected in the background.
- [`notification_video_detected_expanded.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/layout/notification_video_detected_expanded.xml): XML `RemoteViews` layout defining the expanded custom notification view with title, thumbnail, quality cycle button, and download trigger.

#### Values & XML Configurations (`res/values/`, `res/xml/`)
- [`colors.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/values/colors.xml): Base XML color values used across layouts and styles.
- [`strings.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/values/strings.xml): Application string resources, channel titles, button labels, and user-facing dialog messages.
- [`themes.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/values/themes.xml): Android styles defining window flags, status bar appearance, and transparent themes for `ShareReceiverActivity`.
- [`accessibility_service_config.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/xml/accessibility_service_config.xml): Configuration descriptor for `MediaDetectionAccessibilityService`, defining event types (`TYPE_WINDOW_STATE_CHANGED`, `TYPE_VIEW_CLICKED`) and capabilities.
- [`file_paths.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/xml/file_paths.xml): Configures `FileProvider` paths to allow secure file sharing with external players and APK installation providers.
- [`network_security_config.xml`](file:///f:/VidGrab/VideoDownloader/VideoDownloader/app/src/main/res/xml/network_security_config.xml): Configures Android network security parameters, allowing cleartext traffic on localhost and trusting user-installed CA certificates in debug builds.

#### App Launcher Mipmaps (`res/mipmap-*/`)
- Raster PNG and vector XML icons (`ic_launcher.png`, `ic_launcher_round.png`, `ic_launcher.xml`) scaled across `mdpi`, `hdpi`, `xhdpi`, `xxhdpi`, `xxxhdpi`, and `anydpi-v26` densities to display sharp icons on all device displays.

---

### 4.14 Claude Planning & Research Archive (`chat with claude/`)

- [`claude_conversation_data.json`](file:///f:/VidGrab/chat%20with%20claude/claude_conversation_data.json): Structured JSON dump of the architecture planning session with Claude.
- [`claude_conversation_reader.html`](file:///f:/VidGrab/chat%20with%20claude/claude_conversation_reader.html): Standalone HTML web reader providing a formatted interface to browse the planning conversation.
- [`claude_main_container.json`](file:///f:/VidGrab/chat%20with%20claude/claude_main_container.json): Raw DOM container data from the Claude discussion export.
- [`claude_share_expanded.html`](file:///f:/VidGrab/chat%20with%20claude/claude_share_expanded.html): Full expanded HTML transcript of the shared discussion.
- [`claude_share_full.png`](file:///f:/VidGrab/chat%20with%20claude/claude_share_full.png): High-resolution full-page screenshot of the planning dialogue and design artifacts.
- [`claude_share_raw.html`](file:///f:/VidGrab/chat%20with%20claude/claude_share_raw.html): Raw HTML export of the shared conversation.
- [`claude_share_raw.json`](file:///f:/VidGrab/chat%20with%20claude/claude_share_raw.json): Raw JSON export of the conversation dialogue and code blocks.
- [`claude_stylesheets.json`](file:///f:/VidGrab/chat%20with%20claude/claude_stylesheets.json): CSS styles associated with the conversation web reader export.

---

### 4.15 Design Specs, Screen Mocks & HTML Prototypes (`design/`)

- [`Video Downloader — Android App Design Spec.md`](file:///f:/VidGrab/design/Video%20Downloader%20%E2%80%94%20Android%20App%20Design%20Spec.md): Complete UI/UX design specification defining color palettes, typography, spacing grids, card styling, and component behaviors.
- [`design.html`](file:///f:/VidGrab/design/design.html): Interactive master HTML prototype showcasing all app screens and dialog states.
- [`unpacked_design.html`](file:///f:/VidGrab/design/unpacked_design.html): Formatted and unpacked version of the master HTML prototype.
- [`unpack_inner.py`](file:///f:/VidGrab/design/unpack_inner.py): Python utility script to parse and extract nested HTML sub-frames from the master design mockup.
- [`unpack_notif.py`](file:///f:/VidGrab/design/unpack_notif.py): Python utility script to extract notification card templates from the HTML prototype.
- [`unpack_open.py`](file:///f:/VidGrab/design/unpack_open.py): Python utility script extracting dropdown menus and active state frames.
- **Reference UI Screenshots (`design/image/*.png`):** High-resolution visual design mockups for reference during Compose implementation:
  - `Home.png`, `Home, Advanced Options.png`: Home screen layouts and advanced format parsing settings.
  - `Fetch Results.png`, `Fetch Results, Video.png`, `Fetch Results, Audio.png`: Stream resolution results and format tab selections.
  - `Detected.png`, `Detected, menu open.png`: Detected media screens and format selection menus.
  - `Detected notification.png`, `Detected notification, quality open.png`: Custom system notification states.
  - `Share popup, Video tab.png`, `Share popup, Audio tab.png`: Share sheet receiver popup views.
  - `Downloads.png`: Download manager screen showing active downloads.
  - `Settings.png`: Application settings screen mockups.
- **Unpacked HTML Components & Templates (`design/unpacked_frames/*`):** Modular HTML snippets and text assets representing individual extracted UI frames used during UI implementation.

---

## 5. Architectural Flow & File Interactions

```
1. Intake Layer:
   [HomeScreen] (Paste URL)           [ShareReceiverActivity] (Share Intent)       [SniffVpnService / MediaDetectionAccessibilityService]
            │                                         │                                                     │
            │                                         │                                            [LocalProxyServer]
            │                                         │                                                     │
            │                                         │                                        [BackgroundFetchListener]
            ▼                                         ▼                                                     ▼
     [HomeViewModel]                        [QuickDownloadDialog]                                [QuickDownloadPopup]
            │                                         │                                                     │
            └─────────────────────────────────────────┼─────────────────────────────────────────────────────┘
                                                      │
2. Resolution & Routing Layer:                        ▼
                                              [DownloadRouter]
                                                      │
                       ┌──────────────────────────────┼──────────────────────────────┐
                       ▼                              ▼                              ▼
               [YtDlpEngine]                  [NewPipeEngine]                  [N3u8DlEngine]
            (yt-dlp extract / HTTP)         (Fast YouTube extract)           (HLS/DASH Manifests)
                       │                              │                              │
                       └──────────────────────────────┼──────────────────────────────┘
                                                      │
3. Presentation & Selection Layer:                    ▼
                                            [FetchResultsScreen]
                                            [FetchResultsViewModel]
                                       (Enforces Mix vs Video/Audio)
                                                      │
4. Execution & Persistence Layer:                     ▼
                                            [DownloadRepository]
                                                      │
                       ┌──────────────────────────────┴──────────────────────────────┐
                       ▼                                                             ▼
             [DownloadDatabase] (Room)                                  [DownloadForegroundService]
              (Persists queue & state)                                   (Executes download tasks)
                                                                                     │
                                                                       ┌─────────────┴─────────────┐
                                                                       ▼                           ▼
                                                                Progress Updates             Muxing Required?
                                                                       │                           │
                                                                       ▼                           ▼
                                                         [DownloadNotificationManager]      [FfmpegRemuxer]
                                                                                            (libffmpeg.so)
```
