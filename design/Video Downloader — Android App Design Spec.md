# Video Downloader — Android App Design Spec

Nov 9, 2026 · @golu kumar

Visual and interaction design for the app in your spec (Kotlin, Jetpack Compose, Material 3; light by default with a Dark toggle). The share popup now has Video and Audio tabs.

## 1. Visual system

Direction: clean, soft and slightly glassy. Lavender-tinted neutrals, one electric-indigo accent, and a gradient used only on the main action of each screen. Depth comes from tonal surfaces, not heavy shadows.

### Color tokens

| Token | Light (default) | Dark |
| --- | --- | --- |
| Background | #F7F6FB | #0D0C14 |
| Surface (cards, sheets) | #FFFFFF | #161420 |
| Surface variant (fields, rows) | #EFEDF7 | #1F1C2D |
| Outline | #DCD9EA | #2E2A42 |
| On-surface | #14121F | #F2F0FA |
| On-surface variant | #5E5A72 | #A39FB8 |
| Primary | #5B47FF | #9A8CFF |
| Primary container | #E6E1FF | #2B2370 |
| Action gradient (135°) | #6A4DFF to #2B6FE0 | #8B7BFF to #5BA8FF |
| Label on gradient | #FFFFFF | #0D0C14 |
| Success | #1FB57A | #3DDC97 |
| Warning | #F2A12E | #FFB84D |
| Error | #E5484D | #FF6B6B |

Rules: all text and icon pairs meet 4.5:1 contrast. The gradient appears only on the primary button of a screen (Fetch, Download) and the progress bar of active downloads. Never use it for text.

### Typography

Font: Plus Jakarta Sans (bundle the variable font; fall back to system sans). Use tabular numerals for sizes, speeds, percentages and ETA so values do not jitter.

| Style | Size / line | Weight | Used for |
| --- | --- | --- | --- |
| Title large | 24 / 30 | 700 | Screen titles |
| Title | 18 / 24 | 600 | Section headers, sheet titles |
| Body | 15 / 22 | 400 | Row titles, field text |
| Label | 13 / 18 | 600 | Buttons, chips, tabs |
| Caption | 12 / 16 | 500 | Status lines, helper text |

### Shape, spacing, elevation

- Spacing grid: 4 dp. Screen side padding 16 dp. Gap between cards 12 dp. Inside cards 16 dp.
- Corner radius: cards 20 dp, text fields 16 dp, chips 12 dp, thumbnails 14 dp, bottom sheets 28 dp (top corners), buttons and segmented controls fully rounded.
- Elevation: tonal. Cards use 1 dp outline. In light theme add a soft shadow (0 8 24, primary at 8%). In dark theme no shadow, outline only.
- Home background: a radial glow of primary at 10% opacity (light) or 18% (dark), 320 dp radius, centered behind the top bar. Static, never animated.

### Motion and haptics

- Enter: 250 ms, cubic-bezier(0.05, 0.7, 0.1, 1). Exit: 200 ms, cubic-bezier(0.3, 0, 0.8, 0.15).
- Selecting a stream row: background fills in 150 ms, check mark draws in 180 ms, row scales 0.98 to 1.
- Progress bars animate between values over 300 ms linear. Never jump.
- Haptics: light tick on selection, medium confirm when Download starts, no haptic on errors.
- Respect the system setting Remove animations: replace all motion with a 100 ms fade.

### Icons

Material Symbols Rounded, 24 dp, weight 400. Selected or active icons use the filled variant. Icons that sit in a circle use a 40 dp circle filled with Primary container and icon in Primary.

## 2. Navigation

Four destinations in a floating bottom bar: Home, Detected, Downloads, Settings. Fetch Results and the share popup sit on top of them, not inside the bar.

| Destination | Icon | Label | Screen |
| --- | --- | --- | --- |
| 1 | home | Home | URL field, Fetch, Advanced Options |
| 2 | radar | Detected | Videos found in your monitored apps, grouped by app (see 2a) |
| 3 | download | Downloads | Download Manager |
| 4 | settings | Settings | Settings |

- Bar: floating pill, 64 dp high, 16 dp side margin, 12 dp above the system gesture area, fully rounded. Surface at 92% opacity with 20 dp background blur (Android 12+). On older versions use solid Surface. 1 dp outline.
- Selected item: Primary container pill behind a filled icon, with the label shown beside it. Unselected items show the icon only, in On-surface variant.
- Downloads shows a badge with the count of active downloads. Detected shows a badge with the count of videos not yet seen; it clears when the tab is opened. Unselected items are 48 dp wide, icon only. Hide the badge at 0. Cap at 9+.
- The bar hides (slides down 200 ms) on Fetch Results and inside Settings sub-screens. It returns on back.
- Back from Home exits the app. Back from Downloads or Settings returns to Home.
- Opening a share intent starts the popup as a translucent activity over the source app. The Home screen is not shown unless the user taps More Options.

## 2a. Detected screen

Shows videos found by Background Fetching, grouped by the app they came from. It is the second tab in the bottom bar.

### Layout, top to bottom

1. **Top bar**: title **Detected** (Title large).
2. **App group**, one per source app, most recently active app first.
3. **App header** (40 dp): 32 dp app icon (10 dp radius), app name in Body bold, count chip such as **2 videos** or **1 video**.
4. **Video card** under each header, newest first. Surface, 20 dp radius, 12 dp padding, 12 dp gap, 1 dp outline.

### Video card

| Part | Detail |
| --- | --- |
| Thumbnail | 88 × 56 dp, 14 dp radius, centered play badge. No thumbnail: gradient tile with a play icon |
| Title | Body bold, 2 lines, ellipsis. No title: Video from {app name} |
| URL | One line under the title, 11 sp, secondary color, small link icon in front, no https:// prefix, ellipsis at the end |
| Three-dot button | 32 dp circle on the right, opens the menu below |

### Three-dot menu

Popover, 200 dp wide, 16 dp radius, Surface with outline and shadow, opens under the button and aligns to its right edge. Rows are 44 dp: 20 dp icon, 12 dp gap, Label text. Tapping outside closes it.

| Row | Icon | Action |
| --- | --- | --- |
| Copy URL | copy | Copies the full URL including https://. Snackbar: Link copied |
| Share link | share | Opens the system share sheet with the URL |
| Remove from list | trash (Error color) | Removes the card. Snackbar: Removed with an Undo action for 5 s |

### Tap behavior

- Tapping a card opens Fetch Results for that video. The headers captured during detection (Cookie, Referer, Origin, User-Agent) are passed along, so the download works as in the source app. Back returns to Detected at the same scroll position.
- Tapping the notification Video Detected opens this screen and scrolls to that card.

### Rules and states

| Situation | Behavior |
| --- | --- |
| Same URL detected again | Moves to the top of its group, no duplicate card |
| Age | Cards older than 7 days are removed automatically |
| App group with no cards left | Group disappears |
| Nothing detected yet (Background Fetching on) | Empty state: No videos detected yet / Play a video in one of your monitored apps and it will show up here. |
| Background Fetching off | Banner at the top: Background Fetching is off. Button: Turn on (opens the setup flow in §8). Existing cards stay visible |
| Another VPN active | Banner: Background Fetching is off — another VPN connection is active |
| No apps chosen | Empty state: No apps selected / Choose the apps you want to watch. Button: Choose apps (opens Apps to Monitor) |
| Fetch from a card fails | Error card on Fetch Results per §9. The card stays in the list |

## 3. Home screen

One focused card: paste, fetch, optional headers. Lots of empty space on purpose.

### Layout, top to bottom

1. **Top bar** (56 dp, left aligned). 32 dp app icon (gradient rounded square), 12 dp gap, title **Video Downloader** in Title large. No actions.
2. **URL field**: 64 dp high, 20 dp radius, Surface variant fill, no border until focused (then 2 dp Primary). Leading link icon. Placeholder **Paste video or page URL**. Trailing icon: paste (content description Paste from clipboard) when empty, clear (×) when it has text.
3. **Fetch button**: full width, 56 dp, action gradient, label **Fetch** with a leading search icon. 16 dp below the field.
4. **Advanced Options row**: 48 dp, text **Advanced Options** in Label style, chevron on the right. Chevron rotates 180° over 200 ms.
5. **Caption** under the row (Caption style, On-surface variant): Works with YouTube, Instagram, X, TikTok, Facebook, Reddit, Vimeo and more. This line is an addition to your spec; remove it if you prefer a cleaner screen.

### Advanced Options (expanded)

Expands in place inside a Surface card (20 dp radius, 16 dp padding), 250 ms height animation, fields staggered 40 ms. Outlined fields, 16 dp radius, floating label.

| Field | Label | Placeholder |
| --- | --- | --- |
| Origin | Origin | https://example.com |
| Referer | Referer | https://example.com/page |
| User-Agent | User-Agent | Mozilla/5.0 ... |
| Cookie | Cookie | name=value; name2=value2 |
| Custom Headers | Custom Headers | Key / Value row pairs |

- Cookie is multi-line: 3 lines minimum, grows to 6, then scrolls inside.
- Custom Headers: each row is two fields side by side (Key, Value, 50/50) and a 40 dp × icon button (content description Remove header). Under the list, a text button **+ Add Header**. Empty list shows one blank row.
- There is no submit button inside the card. The Fetch button above is the only action.

### States and rules

| State | Behavior |
| --- | --- |
| Field empty | Fetch is disabled: Surface variant fill, label at 38% opacity |
| URL typed | Fetch becomes the gradient button. Trim spaces. If no scheme, add https:// |
| Invalid URL (contains spaces inside, or no dot) | Field outline turns Error, helper text **Enter a valid link** below, field shakes 8 dp twice (150 ms). Fetch stays tappable but does not run |
| Fetching | Button label becomes **Fetching...** with a 20 dp spinner. Button not tappable. Field read-only |
| Fetch succeeded | Navigate to Fetch Results (slide in from right) |
| Fetch failed | Error card appears under the button with the message from §9. Field stays editable |
| Advanced values | Kept until the app process closes. The expanded or collapsed state is not kept |

## 4. Fetch Results screen

Full screen, no bottom bar. A preview header, then six collapsible blocks in the order of your spec, then a sticky Download bar.

### Header

- Top bar: back arrow only, transparent over the header.
- Preview card: 16:9 thumbnail (20 dp radius) with a duration chip at the bottom right (Surface at 80%, Caption style). If there is no thumbnail, show a gradient tile with a play icon.
- Under it: video title (Title style, 2 lines max, ellipsis) and a source chip, for example YouTube.

### Collapsible blocks

Each block is a Surface card. Header row 56 dp: 36 dp icon circle, block title, count badge, then on the right a summary of the current choice (Caption, only while collapsed) and a chevron. Only Mix is expanded when the screen opens.

| Block | Title (exact) | Control | Default |
| --- | --- | --- | --- |
| a | Mix (Audio + Video) | Radio, single choice | Highest quality selected |
| b | Video | Radio, single choice | None |
| c | Audio | Radio, or checkboxes if Multiple Audio Tracks is on | None |
| d | Subtitles | Checkboxes | None |
| e | Include Chapters | Checkbox | Unchecked |
| f | Include Thumbnail | Checkbox | Unchecked |

### Stream row

- Height 64 dp, 16 dp radius, 12 dp horizontal padding.
- Left: radio or checkbox. Middle: quality in Body semibold (1080p, or 128 kbps for audio), under it codec and container in Caption (MP4 · H.264 · AAC). Right: estimated size in tabular numerals (\~245 MB).
- Tags as small chips beside the quality: **Best** on the top row of a block, **Auto-merged** on app-generated pairs (Primary container fill).
- Selected: Primary container background, 1.5 dp Primary border, check animation as in §1.
- Rows are sorted by effective resolution (video) or bitrate (audio), highest first.
- Subtitles rows show the language name and an **Auto-generated** chip where it applies.

### Selection rules (exact copy)

| Action | Result |
| --- | --- |
| Select anything in Mix | Video and Audio blocks clear and dim to 40%, but stay tappable. Helper text under their header: Mixed stream selected — choosing here replaces it. |
| Select anything in Video or Audio | Mix clears and dims to 40%, but stays tappable. Helper text: Separate streams selected — choosing Mix replaces them. |
| Select one Video and one Audio | Allowed. They are remuxed after download |
| Select only Video, or only Audio | Allowed. Silent video, or audio extraction |
| Deselect everything in Video and Audio | Mix returns to full opacity with the highest quality pre-selected again |

With Multiple Audio Tracks on, the summary line shows the container and track count, for example MKV · 3 audio tracks. Multiple audio tracks are never part of Mix. The user picks one Video stream and several Audio streams, the app downloads them with yt-dlp using a command of this shape: yt-dlp -f VIDEO\_ID+AUDIO\_ID1+AUDIO\_ID2 --audio-multistreams --merge-output-format mkv, and FFmpeg merges them into one MKV by stream copy. The container is always MKV when more than one audio track is selected.

### Sticky bottom bar

- Surface at 94% with 1 dp top outline, 16 dp padding, above the gesture area.
- Summary line (Caption): for example 1080p · MP4 · \~245 MB. For separate streams: Video 1080p + Audio 128 kbps · MP4 · \~290 MB. With nothing valid selected: Select a stream to continue.
- Button **Download**: full width, 56 dp, action gradient. Disabled until a valid selection exists. Tapping it fires the confirm haptic, returns to Downloads, and shows a snackbar: Added to downloads.
- Container shown in the summary follows your rule: MP4 when streams are compatible, otherwise MKV.

## 5. Share popup: Quick Download

Opens when a link is shared to the app from YouTube or any other app. It now offers both video and audio, switched by a two-option control at the top.

### Container

- Translucent activity over the source app. Scrim black at 40%. The sheet slides up in 250 ms.
- Bottom sheet, 28 dp top corners, Surface fill, max height 75% of the screen, drag handle 36 × 4 dp.
- Dismiss by swiping down, tapping the scrim, or the × in the header. Dismissing creates no download.

### Layout, top to bottom

1. **Label**: Quick Download (Caption style, Primary color, above the header).
2. **Header row**: 56 dp thumbnail (14 dp radius), title (Body semibold, 2 lines), source caption such as from YouTube, 40 dp × button on the right.
3. **Segmented control**: two options, full width, 44 dp high, fully rounded. **Video** (movie icon) and **Audio** (music note icon). The selected side is Primary container with a filled icon, and the pill slides between sides in 200 ms.
4. **Stream list** (changes with the tab, see below). Shows 4 rows, scrolls after that. Cross-fade 150 ms when switching tabs.
5. **Caption line** under the list (Audio tab only, see below).
6. **Button row**, 16 dp above the gesture area: **More Options** (outlined, 52 dp, 40% width) and **Download** (action gradient, 52 dp, 60% width).

### Video tab

- Lists Mix streams only: real combined streams and Auto-merged pairs, sorted by resolution, highest pre-selected (your §4.4 rule, unchanged).
- Row: radio, quality (1080p), codec line (MP4 · H.264 · AAC), size on the right. **Best** and **Auto-merged** chips as in §4.
- No Mix stream at all: show the best video-only stream labeled **Video only — no audio available**.

### Audio tab (new)

- Lists audio-only streams, highest bitrate first, best pre-selected.
- Row: radio, bitrate (128 kbps), codec line (M4A · AAC or OPUS · WebM), size on the right. **Best** chip on the top row.
- Caption under the list names the output file type, for example: Saved as M4A — original quality, no conversion. It updates with the selected row.
- With Multiple Audio Tracks on and several languages available, a language chip row appears above the list (single choice in the popup). Multi-select stays in More Options.
- No audio-only stream exists: the Audio option stays visible but disabled at 38%, and the list area shows No audio-only stream available for this link. The popup stays on the Video tab.

### Rules

| Rule | Behavior |
| --- | --- |
| Default tab | Video the first time. After that, the tab last used |
| Selection per tab | Each tab keeps its own selection while the popup is open |
| Download | Starts the selected stream of the active tab. Popup slides down in 200 ms, then a toast shows Added to downloads |
| More Options, Video tab | Opens Fetch Results with the list already loaded and the chosen Mix stream selected |
| More Options, Audio tab | Opens Fetch Results with the Audio block expanded and that stream selected. Mix shows its disabled state per §4 |
| Audio output | Stream copy only. File keeps its original type (M4A or OPUS). MP3 is not offered because your spec limits FFmpeg to mux, no re-encode |
| Loading | Header shows at once. Three shimmer rows in place of the list, text Fetching formats..., both buttons disabled |
| Error | List is replaced by the error text from §9 and two buttons: Close and Try anyway as direct download (only for unrecognized links) |

The background-detection notification (§8) is unchanged. If you want the same Video / Audio choice there, it can be added as a fourth action, but notifications allow only three.

## 6. Download Manager

### Layout

- Top bar: title **Downloads** (Title large).
- Filter chips, horizontally scrollable, 40 dp high: **All**, **Active**, **Completed**, **Failed**. The selected chip is Primary container. Active and Failed show a count when above 0.
- List of cards, 12 dp gap. Card: Surface, 20 dp radius, 12 dp padding.

### Download card

- Left: thumbnail 88 × 56 dp (14 dp radius) with a duration chip. Audio-only downloads show a gradient tile with a music note instead.
- Middle: title (Body semibold, 2 lines), status line (Caption), and for active items a 6 dp progress bar with the action gradient.
- Right: 40 dp tonal circle button (pause or play when relevant) and an overflow ⋮ button.
- A small type chip (MP4, MKV, M4A) sits beside the status line.

### States

| State | Status line (exact) | Bar | Primary button |
| --- | --- | --- | --- |
| Queued | Queued | None | None |
| Active | Downloading... 45% · 12.4 MB/s · ETA 1:32 | Gradient, determinate | Pause |
| Merging | Merging audio and video... | Gradient, indeterminate | None |
| Paused | Paused · 45% | Outline color, determinate | Resume |
| Completed | Completed · 245 MB | None | None |
| Failed | Failed · Tap to retry | None, status in Error color | Retry |

### Actions

| State | Overflow menu |
| --- | --- |
| Active | Pause, Cancel |
| Paused | Resume, Cancel |
| Completed | Open, Share, Delete |
| Failed | Retry, Delete |

- Tap a completed card to Open it in the default player or music app. Tap a failed card to Retry.
- Swipe right on an active or paused card: Pause or Resume (Primary container reveal). Swipe left on any card: Delete (Error container reveal).
- Delete shows a dialog. Title **Delete this download?**, body The file will be removed from your device., buttons **Cancel** and **Delete**. Cancel on an active download needs no dialog and shows a snackbar: Download cancelled.
- Newest first. Active items always stay above finished ones in the All filter.
- Empty state (centered, gradient circle with download icon): **No downloads yet** and Paste a link on Home to get started. Under the Failed filter the title is **No failed downloads**.
- If the app was killed mid-download, the item reappears as Paused and resumes from the last completed segment or byte.

## 7. Settings

Top bar title **Settings**. Grouped cards: each row is 64 dp with a 40 dp icon circle, title, supporting text and a trailing control. I moved About to the bottom because it is used least; all contents are as in your spec.

| Row | Icon | Control | Details (exact copy) |
| --- | --- | --- | --- |
| Enable Background Fetching | radar | Switch | When on, an Apps to Monitor row appears below with the count (3 apps) and a status chip. First enable starts the setup flow in §8 |
| Apps to Monitor | apps | Chevron | Full-screen picker, see below |
| Multiple Audio Tracks | graphic\_eq | Switch | Allow more than one audio track in Fetch Results and Mix |
| Theme | contrast | Segmented: Light / Dark | Light is the default. Changes with a 250 ms cross-fade |
| Number of Threads | speed | Slider 1 to 32, step 1, default 4 | Value bubble above the thumb. Helper text: Higher values may speed up downloads but use more bandwidth and CPU. Recommended: 4. |
| Storage Location | folder | Chevron | Shows the folder name. Opens the system folder picker. Default: Downloads |
| Contact Us | mail | Chevron | Opens the form below |
| About | info | Chevron | Opens the About screen below |

### Apps to Monitor picker

- Full screen. Search field at the top, placeholder **Search apps**.
- Rows: 40 dp app icon, app name, checkbox. Multi-select. Selected apps float to the top of the list after leaving the screen.
- Only apps with the INTERNET permission are listed. Apps known to use certificate pinning get a caption: May not work with detection.
- Status chip on the Settings row: **Active** (success color) or **Paused** (Warning color). If another VPN is active the row shows: Background Fetching is off — another VPN connection is active.

### Contact Us form

- Subject field prefilled **App Feedback — v{versionName}**, editable.
- Message field, placeholder **Describe the issue or suggestion...**, 6 lines minimum.
- Caption: App version, Android version and device model are added automatically.
- Button **Send** (gradient, full width) opens the email app. Disabled while the message is empty.

### About screen

- App version, then engine versions as three rows: yt-dlp, N\_m3u8DL-RE, FFmpeg build. Each shows its version in tabular numerals.
- Row **Open-source licenses** opens a plain scrollable list.

## 8. Notifications and first-run flows

### Notifications

Small icon: monochrome app glyph. Accent color: Primary (#5B47FF). Large icon: video thumbnail when known.

| Notification | Title | Body | Actions (max 3) |
| --- | --- | --- | --- |
| Video detected | Video Detected | Playing in YouTube — tap to preview (adds the video title when known) | Quality: 1080p ▾ (each tap cycles Mix qualities and updates in place), Download, More Options |
| Progress (ongoing, silent) | File title | 45% · 12.4 MB/s | Pause, Cancel |
| Complete | Download complete | File title | Open, Share |
| Failed | Download failed | File title | Retry |
| Background Fetching (ongoing, silent) | Background Fetching is on | Watching 3 apps | Turn off |

Channels follow your §5 table. Swipe to dismiss replaces a dismiss button.

### Permission timing

- Notification permission (Android 13+) is requested the first time the user taps **Download**, not at launch. Show a bottom sheet first: title **Stay updated**, body Allow notifications to see download progress and finished files., buttons **Allow** and **Not now**. If refused, downloads still run and the Downloads screen is the only progress view.
- Storage: no permission prompt. The system folder picker is used only if the user changes the Storage Location.

### Background Fetching setup (first enable)

Three full-screen steps with a 3-dot step indicator and a Back text button. Primary action is the gradient button.

| Step | Title | Body | Button |
| --- | --- | --- | --- |
| 1 | Choose apps to watch | Pick the apps where you want videos detected. | Continue (disabled until one app is chosen) |
| 2 | Install the certificate | Android needs this certificate to read video links from your chosen apps. It stays on this device. | Install certificate (opens system settings; on return the app checks it is installed) |
| 3 | Keep it running | Allow the app to run in the background so detection keeps working. | Allow (opens battery settings) |

The system VPN consent dialog appears after step 3. If the user refuses any step, the switch returns to Off with the snackbar: Background Fetching was not enabled.

## 9. Errors and edge cases (UI copy)

Errors never use full-screen dialogs. Home and the popup show an inline error card (Error container, 20 dp radius, warning icon, message, optional button). Downloads show errors in the status line.

| Situation | Where | Copy and behavior |
| --- | --- | --- |
| Link not recognized | Home, popup | Couldn't recognize this link. Button: Try anyway as direct download |
| No formats found | Home, popup | No downloadable streams found |
| Private, login-required or geo-blocked | Home, popup | Show the yt-dlp message as it is, under the title Can't download this video |
| No internet | Home, popup | No internet connection. Button: Retry |
| Network drops mid-download | Downloads | Retry 3 times with backoff, then Failed · Tap to retry |
| Storage full | Before download starts | Snackbar: Not enough storage space. Need {size} free. |
| File name exists | Downloads | Auto-number: Title (1).mp4, Title (2).mp4. Never overwrite |
| Incompatible codecs for MP4 | Fetch Results summary | Container switches to MKV automatically and the summary shows it |
| Another VPN is active | Settings | Background Fetching is off — another VPN connection is active |
| Share received while a Fetch is running | Popup | Opens independently. Both become separate items in Downloads |
| Share link has no audio-only stream | Popup | Audio option disabled. No audio-only stream available for this link |
| App killed by the system | Downloads | Item appears as Paused and resumes |

## 10. Components and accessibility

### Component inventory (Compose)

| Component | Built from | Notes |
| --- | --- | --- |
| Primary button | Custom Box with Brush.linearGradient, 135° | 56 dp (52 dp in sheets), fully rounded, pressed state darkens 8% |
| Secondary button | OutlinedButton | 1 dp outline, Primary text |
| URL and form fields | OutlinedTextField / filled variant on Home | 16 to 20 dp radius |
| Segmented control | SingleChoiceSegmentedButtonRow | Video / Audio and Light / Dark |
| Stream row | Row with RadioButton or Checkbox | Selected and disabled states as in §4 |
| Collapsible block | AnimatedVisibility in a Surface card | Header toggles, state saved across rotation |
| Bottom bar | Custom floating Surface | Blur on Android 12+ via RenderEffect |
| Share popup | Translucent ComponentActivity with ModalBottomSheet | Edge to edge, theme follows app setting |
| Download card | Card with LinearProgressIndicator | Custom gradient track |
| Snackbar | SnackbarHost above the bottom bar | 5 s, Undo only where stated |

### Accessibility

- Touch targets at least 48 × 48 dp, including the × and ⋮ buttons.
- Every icon-only button has a content description (Paste from clipboard, Clear, Remove header, Pause, Resume, More options).
- Stream rows read as one item: 1080p, MP4, H.264, 245 megabytes, selected. Disabled blocks announce the helper text.
- Progress bars announce percent every 10% only, to avoid constant speech.
- Color is never the only signal: Failed has text and an icon, Auto-merged has a text chip.
- Support font scale up to 200%. Rows grow in height; text does not truncate except titles at 2 lines.
- Light and Dark themes both pass 4.5:1 contrast for text, 3:1 for outlines and icons.
- Landscape: Fetch Results and the popup use a two-column layout (preview left, list right).
