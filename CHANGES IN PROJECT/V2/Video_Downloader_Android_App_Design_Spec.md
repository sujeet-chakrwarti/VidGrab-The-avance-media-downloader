# Video Downloader — Android App Design Spec

Nov 17, 2026 · @golu kumar · v2.1

Visual and interaction design for the app in your spec (Kotlin, Jetpack Compose, Material 3; light by default with a Dark toggle). The share popup has Video and Audio tabs. **v2 adds:** Settings → Updates (§7a), router retry states (§3, §5, §9), certificate setup copy and banners (§2a, §8), and pinned-app notifications (§8). Sections that did not change are kept as they were. **v2.1 (17 Nov):** the Update row layout is fixed (status chip on the header line, action button on its own row), and the Video Detected example now says Chrome, because the YouTube app is never decrypted.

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

**Chip pairs (v2, used by update status chips).** All pass 4.5:1 on their fill.

| Chip | Light fill / text | Dark fill / text |
| --- | --- | --- |
| Neutral | #EFEDF7 / #5E5A72 | #1F1C2D / #A39FB8 |
| Primary | #E6E1FF / #4A35E8 | #2B2370 / #C9C1FF |
| Success | #DDF5EA / #127A52 | #12382A / #3DDC97 |
| Warning | #FDF1DC / #8A5A00 | #3A2A0C / #FFB84D |
| Error | #FDECEC / #CF3036 | #3A1618 / #FF6B6B |

Rules: all text and icon pairs meet 4.5:1 contrast. The gradient appears only on the primary button of a screen (Fetch, Download, Check for updates, Restart app) and the progress bar of active downloads and update downloads. Never use it for text.

### Typography

Font: Plus Jakarta Sans (bundle the variable font; fall back to system sans). Use tabular numerals for sizes, speeds, percentages, ETA and version numbers so values do not jitter.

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
- Update row state changes cross-fade in 150 ms.
- Haptics: light tick on selection and when an update starts, medium confirm when Download, Restart app or Install starts, no haptic on errors.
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
- The bar hides (slides down 200 ms) on Fetch Results and inside Settings sub-screens (Apps to Monitor, Updates, Contact Us, About). It returns on back.
- Back from Home exits the app. Back from Downloads or Settings returns to Home. Back from Updates returns to Settings.
- Opening a share intent starts the popup as a translucent activity over the source app. The Home screen is not shown unless the user taps More Options.

## 2a. Detected screen

Shows videos found by Background Fetching, grouped by the app they came from. It is the second tab in the bottom bar.

### Layout, top to bottom

1. **Top bar**: title **Detected** (Title large).
2. **Banner area** (only when a banner applies, see Rules and states).
3. **App group**, one per source app, most recently active app first.
4. **App header** (40 dp): 32 dp app icon (10 dp radius), app name in Body bold, count chip such as **2 videos** or **1 video**.
5. **Video card** under each header, newest first. Surface, 20 dp radius, 12 dp padding, 12 dp gap, 1 dp outline.

### Video card

| Part | Detail |
| --- | --- |
| Thumbnail | 88 × 56 dp, 14 dp radius, centered play badge. No thumbnail: gradient tile with a play icon |
| Title | Body bold, 2 lines, ellipsis. No title: Video from {app name} |
| URL | One line under the title, 11 sp, secondary color, small link icon in front, no https:// prefix, ellipsis at the end |
| Three-dot button | 32 dp circle on the right, opens the menu below |

**Playback-signal card (v2, pinned apps such as YouTube).** There is no link, because the app's traffic is not decrypted. Same card, with these changes: title **Playing in {app name}**; the URL line is replaced by **Share → VidGrab to download** with a share icon; the three-dot menu has only **Remove from list**.

### Three-dot menu

Popover, 200 dp wide, 16 dp radius, Surface with outline and shadow, opens under the button and aligns to its right edge. Rows are 44 dp: 20 dp icon, 12 dp gap, Label text. Tapping outside closes it.

| Row | Icon | Action |
| --- | --- | --- |
| Copy URL | copy | Copies the full URL including https://. Snackbar: Link copied |
| Share link | share | Opens the system share sheet with the URL |
| Remove from list | trash (Error color) | Removes the card. Snackbar: Removed with an Undo action for 5 s |

### Tap behavior

- Tapping a card opens Fetch Results for that video. The headers captured during detection (Cookie, Referer, Origin, User-Agent) are passed along, so the download works as in the source app. Back returns to Detected at the same scroll position.
- Tapping a **playback-signal card** opens a bottom sheet (28 dp top corners): title **Download from {app name}**, body **Open the video in {app name}, tap Share, then choose VidGrab.**, button **Got it** (gradient, 52 dp).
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
| **Certificate missing (v2)** | Warning banner: **Certificate missing — detection is limited**. Button: **Install certificate** (opens setup step 2 in §8). Playback-signal cards still appear; link cards do not |
| **Detection paused (v2)** | Banner: **Detection paused to keep playback smooth**. Button: **Resume** |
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
- **Helper line (v2)** under the Cookie field, Caption style: **A cookie makes the app use yt-dlp.** (NewPipe cannot send cookies.)

### States and rules

| State | Behavior |
| --- | --- |
| Field empty | Fetch is disabled: Surface variant fill, label at 38% opacity |
| URL typed | Fetch becomes the gradient button. Trim spaces. If no scheme, add https:// |
| Invalid URL (contains spaces inside, or no dot) | Field outline turns Error, helper text **Enter a valid link** below, field shakes 8 dp twice (150 ms). Fetch stays tappable but does not run |
| Fetching | Button label becomes **Fetching...** with a 20 dp spinner. Button not tappable. Field read-only |
| **Fetching, retry (v2)** | Button label becomes **Retrying (1 of 2)...**, then **Retrying (2 of 2)...**, spinner stays. Shown only while the router waits for a transient-error retry |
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
- Left: radio or checkbox. Middle: quality in Body semibold (1080p, or 128 kbps for audio), under it codec and container in Caption (MP4 · H.264 · AAC). Right: estimated size in tabular numerals (~245 MB).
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
- Summary line (Caption): for example 1080p · MP4 · ~245 MB. For separate streams: Video 1080p + Audio 128 kbps · MP4 · ~290 MB. With nothing valid selected: Select a stream to continue.
- Button **Download**: full width, 56 dp, action gradient. Disabled until a valid selection exists. Tapping it fires the confirm haptic, returns to Downloads, and shows a snackbar: Added to downloads.
- Container shown in the summary follows your rule: MP4 when streams are compatible, otherwise MKV.

## 5. Share popup: Quick Download

Opens when a link is shared to the app from YouTube or any other app. It offers both video and audio, switched by a two-option control at the top.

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

- Lists Mix streams only: real combined streams and Auto-merged pairs, sorted by resolution, highest pre-selected.
- Row: radio, quality (1080p), codec line (MP4 · H.264 · AAC), size on the right. **Best** and **Auto-merged** chips as in §4.
- No Mix stream at all: show the best video-only stream labeled **Video only — no audio available**.

### Audio tab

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
| **Loading, retry (v2)** | The text changes to **Retrying (1 of 2)...** then **Retrying (2 of 2)...**. Shimmer stays |
| Error | List is replaced by the error text from §9 and two buttons: Close and the error's action (Try anyway as direct download, Retry, or Check for updates) |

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

Top bar title **Settings**. Grouped cards: each row is 64 dp with a 40 dp icon circle, title, supporting text and a trailing control. About is at the bottom because it is used least. **v2 adds the Updates row** in the last card, between Storage Location and Contact Us.

| Row | Icon | Control | Details (exact copy) |
| --- | --- | --- | --- |
| Enable Background Fetching | radar | Switch | When on, an Apps to Monitor row appears below with the count (3 apps) and a status chip. First enable starts the setup flow in §8 |
| Apps to Monitor | apps | Chevron | Full-screen picker, see below |
| Multiple Audio Tracks | graphic\_eq | Switch | Allow more than one audio track in Fetch Results and Mix |
| Theme | contrast | Segmented: Light / Dark | Light is the default. Changes with a 250 ms cross-fade |
| Number of Threads | speed | Slider 1 to 32, step 1, default 4 | Value bubble above the thumb. Helper text: Higher values may speed up downloads but use more bandwidth and CPU. Recommended: 4. |
| Storage Location | folder | Chevron | Shows the folder name. Opens the system folder picker. Default: Downloads |
| **Updates** | system\_update | Chevron + count chip | Opens §7a. Supporting text, one of: **Check for engine and app updates** (never checked or all up to date) · **{n} updates available** (n ≥ 1, singular **1 update available**) · **Restart to apply updates** (engines staged). Trailing: Primary chip with the count when n > 0; Warning chip **Restart** when engines are staged. |
| Contact Us | mail | Chevron | Opens the form below |
| About | info | Chevron | Opens the About screen below |

### Apps to Monitor picker

- Full screen. Search field at the top, placeholder **Search apps**.
- Rows: 40 dp app icon, app name, checkbox. Multi-select. Selected apps float to the top of the list after leaving the screen.
- Only apps with the INTERNET permission are listed. Apps known to use certificate pinning (and apps the app has learned to be pinned) get a caption: May not work with detection.
- Status chip on the Settings row: **Active** (success color), **Paused** (Warning color) when detection is paused or the certificate is missing. If another VPN is active the row shows: Background Fetching is off — another VPN connection is active.

### Contact Us form

- Subject field prefilled **App Feedback — v{versionName}**, editable.
- Message field, placeholder **Describe the issue or suggestion...**, 6 lines minimum.
- Caption: App version, Android version and device model are added automatically.
- Button **Send** (gradient, full width) opens the email app. Disabled while the message is empty.

### About screen

- App version, then engine versions as four rows: yt-dlp, NewPipe Extractor, N\_m3u8DL-RE, FFmpeg build. Each shows its version in tabular numerals.
- Row **Open-source licenses** opens a plain scrollable list.

## 7a. Updates screen (new)

Reached from Settings → Updates. Full screen, no bottom bar. Four components: three engines (yt-dlp, NewPipe Extractor, N_m3u8DL-RE) and the app (VidGrab). Engines apply after the app restarts. The app itself is installed by Android.

### Layout, top to bottom

1. **Top bar**: back arrow (48 dp touch target, content description Back) and title **Updates** (Title large).
2. **Summary card**: Surface, 20 dp radius, 16 dp padding, 1 dp outline. Row: 40 dp icon circle (system\_update), then headline (Title style) and caption (Caption, On-surface variant). Below, 16 dp gap, the **Check for updates** button, full width, 56 dp.
3. **Section label** **Engines** (Label style, On-surface variant, 4 dp left inset, 8 dp above the card).
4. **Engines card**: Surface, 20 dp radius, 1 dp outline, three update rows separated by 1 dp dividers inset 16 dp. Order: yt-dlp, NewPipe Extractor, N\_m3u8DL-RE.
5. **Section label** **App**.
6. **App card**: same style, one update row (VidGrab).
7. **Footer** (Caption, On-surface variant, 4 dp inset): **Engine updates apply when you restart the app. App updates are installed by Android.** and, on the next line, **FFmpeg updates arrive with app updates.**
8. **Restart bar** (sticky, only while at least one engine is staged): Surface at 94%, 1 dp top outline, 16 dp padding, above the gesture area. Summary (Caption): **{n} engine updates ready** (singular **1 engine update ready**). Button **Restart app**, full width, 56 dp, action gradient.

Side padding 16 dp, 12 dp between cards. The page scrolls; the Restart bar stays fixed and the list gets 112 dp bottom padding while it is shown.

### Summary card

| State | Headline (exact) | Caption (exact) |
| --- | --- | --- |
| Never checked | Check for updates | Never checked |
| Checking | Checking... | Looking for engine and app updates |
| All up to date | You're up to date | Last checked {today, 5:32 PM} |
| Updates available | {n} updates available (singular: 1 update available) | Last checked {today, 5:32 PM} |
| Engines staged | Restart to finish updating | {n} engine updates are ready |
| Offline | No internet connection | Connect and try again |
| Rate limited | Couldn't check right now | Try again later |

Date format: **today, 5:32 PM** / **yesterday, 5:32 PM** / **Nov 14, 5:32 PM**.

**Check for updates button**

- Idle: label **Check for updates**, leading refresh icon. Gradient when no engine is staged. When engines are staged it becomes the outlined secondary button (1 dp outline, Primary text), because **Restart app** is then the primary action of the screen.
- Checking: label **Checking...** with a 20 dp spinner, not tappable. All four rows switch to **Checking...** at once.
- Pull-to-refresh also starts a check.
- Opening the screen starts a check automatically when the last check was more than 12 hours ago. Otherwise the cached results show.

### Update row

Minimum height 72 dp, 16 dp padding, grows with content. Parts, top to bottom:

1. **Header line**: 40 dp icon circle (yt-dlp: terminal, NewPipe Extractor: play\_circle, N\_m3u8DL-RE: stacks, VidGrab: smartphone), 12 dp gap, name (Body semibold), then on the right the **status chip** (states that have one) or, while downloading, the **× button**.
2. **Version line** (Caption, On-surface variant, tabular numerals): `installed → latest · size` when an update exists, otherwise the installed version. 4 dp below the header, aligned with the name (52 dp left inset).
3. **Progress bar** (only while downloading or verifying): 6 dp, 52 dp left inset, action gradient.
4. **Action row** (only when the state has a text action or release notes): 44 dp high, 52 dp left inset. **Release notes** text button on the left (Label style, Primary text, 44 dp touch height; shown when an update is available, ready or staged; opens the release-notes sheet). The **action button** on the right (Update, Download, Install or Retry).

**Status chip:** 24 dp high, 8 dp horizontal padding, Label size 11 sp, fully rounded, colors from the chip pairs in §1.

**Action button:** 44 dp high, minimum 88 dp wide, fully rounded, tonal (Primary container fill, Primary text, Label style).

### Row states (exact copy)

| State | Chip | Version / status line | Bar | Action |
| --- | --- | --- | --- | --- |
| Not checked | Not checked (Neutral) | {installed} | — | — |
| Checking | spinner + Checking... (Neutral) | {installed} | — | — |
| Up to date | Up to date (Success) | {installed} | — | — |
| Update available | Update available (Primary) | {installed} → {latest} · {size} | — | **Update** (engines), **Download** (app) |
| Downloading | — | Downloading... 45% · 3.2 MB/s | Gradient, determinate | × icon button (40 dp circle, content description Cancel update) |
| Verifying | — | Verifying... | Gradient, indeterminate | — |
| Restart to apply (engines) | Restart to apply (Warning) | {installed} → {latest} ready | — | — (the Restart bar handles it) |
| Ready to install (app) | Ready to install (Primary) | {installed} → {latest} · {size} | — | **Install** |
| Installing (app) | — | Waiting for Android to install... | Gradient, indeterminate | — |
| Couldn't check | Couldn't check (Error) | Tap to retry | — | **Retry** |
| Download failed | Download failed (Error) | Download failed · Tap to retry | — | **Retry** |
| Can't verify | Can't verify (Error) | Can't verify this update | — | **Retry** |
| Not enough space | Not enough space (Error) | Not enough storage space. Need {size} free. | — | **Retry** |
| Update failed (rolled back) | Update failed (Error) | Rolled back to {previous}. Your downloads are not affected. | — | **Retry** |
| Bundled only | Updates with the app (Neutral) | {installed} · This engine updates when a new app version is released. | — | — |

Example values for the layout: yt-dlp `2026.10.21 → 2026.10.26 · 3.2 MB`, NewPipe Extractor `v0.26.4 → v0.26.5 · 1.1 MB`, VidGrab `v1.4.0 → v1.5.0 · 38 MB`.

Tapping a failed row's chip, status line or **Retry** retries that component only. Tapping **Update** on an engine starts its download at once; several engines can download at the same time.

### Behavior rules

| Situation | Behavior |
| --- | --- |
| Tap **Update** on an engine | Light haptic. Row goes Downloading → Verifying → Restart to apply. The Restart bar appears when the first engine reaches Restart to apply |
| Tap **Cancel update** (×) | Stops the download, deletes the partial file, row returns to Update available. Snackbar: **Update cancelled** |
| Tap **Restart app**, no downloads active | Confirm haptic, app restarts at once, staged engines are applied during start-up |
| Tap **Restart app**, downloads active | Restart dialog (below) |
| App killed before restart | Staged engines are applied on the next launch. The Restart bar disappears by itself |
| First launch after an apply | Snackbar: **yt-dlp updated to {version}**. Several engines: **{n} engines updated**. On a rollback: **Update failed — rolled back to {previous}** |
| Tap **Download** on the app | Row goes Downloading → Verifying → Ready to install. The row stays; no system dialog yet |
| Tap **Install** | Permission check, then the Android installer (below). The app closes when the installation succeeds |
| Leaving the screen during a download | Downloads continue. A notification (channel Updates) announces **Update ready to install** or **Restart to apply updates** when they finish |
| Offline | Summary shows **No internet connection**. Rows keep their last known state and show **Couldn't check** only for rows that had never been checked |
| Same component, newer version appears during a download | Finish the current one. The next check offers the newer one |

### Dialogs and sheets (exact copy)

| Name | Title | Body | Buttons |
| --- | --- | --- | --- |
| Restart (downloads active) | Restart now? | {n} downloads are running. They'll pause and continue after the restart. | **Cancel**, **Restart** |
| Install (downloads active) | Install update? | Downloads in progress will pause and continue after the update. | **Cancel**, **Install** |
| Allow installing | Allow installing updates | Android needs your permission before VidGrab can install its own updates. | **Not now**, **Open settings** |
| Release notes (sheet, 28 dp top corners, max height 60%) | {name} {version} | The release notes text, scrollable | **Close** |

After **Open settings** the user returns from Android's "Install unknown apps" screen. If the permission is still off: snackbar **Permission not granted. Updates can't be installed.** and the row stays Ready to install.

### Installer outcomes

| Outcome | UI |
| --- | --- |
| Installed | The app closes and reopens through the notification **VidGrab updated — tap to open** |
| User cancelled in Android's dialog | Row back to Ready to install, no message |
| Signed with a different key | Inline error on the row: **Update couldn't be installed. It's signed differently — uninstall and reinstall the app.** |
| Other failure | Snackbar: **Couldn't install the update. Try again.** |

### Accessibility

- Each row reads as one item: "yt-dlp, installed 2026.10.21, update available 2026.10.26, 3.2 megabytes". Buttons inside keep their own focus.
- Progress announces every 10%.
- Status is never color alone: every chip has text.
- Touch targets at least 48 × 48 dp, including Retry, Release notes and the × button.
- Font scale up to 200%: rows grow in height; the chip moves below the name when it no longer fits on the header line.
- Landscape: summary card on the left, rows on the right (two columns).

## 8. Notifications and first-run flows

### Notifications

Small icon: monochrome app glyph. Accent color: Primary (#5B47FF). Large icon: video thumbnail when known.

| Notification | Title | Body | Actions (max 3) |
| --- | --- | --- | --- |
| Video detected | Video Detected | Playing in Chrome — tap to preview (adds the video title when known) | Quality: 1080p ▾ (each tap cycles Mix qualities and updates in place), Download, More Options |
| **Video playing (pinned app)** | Video playing | Playing in YouTube — tap Share → VidGrab to download | How to |
| Progress (ongoing, silent) | File title | 45% · 12.4 MB/s | Pause, Cancel |
| Complete | Download complete | File title | Open, Share |
| Failed | Download failed | File title | Retry |
| Downloads paused (Android 15 time limit) | Downloads paused | Tap to resume | Resume |
| Background Fetching (ongoing, silent) | Background Fetching is on | Watching 3 apps | Turn off |
| Detection paused | Detection paused to keep playback smooth | Tap Resume to turn detection back on. | Resume |
| Background Fetching stopped | Background Fetching stopped | Another VPN took over. | — |
| **Update ready (app)** | Update ready to install | VidGrab {version} · tap to install | Install |
| **Engines ready** | Restart to apply updates | {n} engine updates are ready | Restart app |
| **App updated** | VidGrab updated | Tap to open | — |

Channels follow your engine-spec §5 table (v2 adds Updates). Swipe to dismiss replaces a dismiss button. **How to** opens the Detected tab and the playback-signal sheet from §2a.

### Permission timing

- Notification permission (Android 13+) is requested the first time the user taps **Download**, not at launch. Show a bottom sheet first: title **Stay updated**, body Allow notifications to see download progress and finished files., buttons **Allow** and **Not now**. If refused, downloads still run and the Downloads screen is the only progress view.
- Storage: no permission prompt. The system folder picker is used only if the user changes the Storage Location.
- Install unknown apps: asked only when the user taps **Install** on an app update (§7a).

### Background Fetching setup (first enable)

Three full-screen steps with a 3-dot step indicator and a Back text button. Primary action is the gradient button.

| Step | Title | Body | Button |
| --- | --- | --- | --- |
| 1 | Choose apps to watch | Pick the apps where you want videos detected. | Continue (disabled until one app is chosen) |
| 2 | Install the certificate | Android needs this certificate to read video links from your chosen apps. It stays on this device. | Install certificate (opens the instruction sheet below; on return the app checks that it is installed) |
| 3 | Keep it running | Allow the app to run in the background so detection keeps working. | Allow (opens battery settings) |

The system VPN consent dialog appears after step 3. If the user refuses any step, the switch returns to Off with the snackbar: Background Fetching was not enabled.

**Step 2 detail (v2)**

- **Instruction sheet** (28 dp top corners), opened by **Install certificate** after the app saved `VidGrab_CA.crt` to Downloads. Title **Install the certificate**. Numbered steps, exact copy:
  1. Open Settings, then Security & privacy.
  2. Tap More security & privacy, then Encryption & credentials.
  3. Tap Install a certificate, then CA certificate.
  4. Tap Install anyway and choose VidGrab\_CA.crt from Downloads.

  Note under the steps (Caption): **Menu names vary by phone. Android will then show a notice that your network may be monitored. That's expected.** Buttons: **Open Settings** (gradient, 52 dp) and **Cancel** (text).
- **No screen lock:** before the sheet, an inline Warning card in step 2: title **Set a screen lock first**, body **Android only installs certificates on phones with a PIN, pattern or password.**, button **Open security settings**. The sheet does not open until a lock exists.
- **On return, installed:** the step shows a check mark, snackbar **Certificate installed**, and the flow moves to step 3.
- **On return, not found:** inline card in step 2: title **Certificate not found**, body **Choose VidGrab\_CA.crt in the Install a certificate screen.**, button **Try again** (reopens the sheet).
- **Certificate removed later:** the app switches to Passthrough and shows the Detected banner **Certificate missing — detection is limited** (§2a).

## 9. Errors and edge cases (UI copy)

Errors never use full-screen dialogs. Home and the popup show an inline error card (Error container, 20 dp radius, warning icon, message, optional button). Downloads show errors in the status line. Updates show errors on the row (§7a).

| Situation | Where | Copy and behavior |
| --- | --- | --- |
| Link not recognized | Home, popup | Couldn't recognize this link. Button: Try anyway as direct download |
| No formats found | Home, popup | No downloadable streams found |
| Private, login-required or geo-blocked (permanent, no retries) | Home, popup | Show the engine message as it is, under the title Can't download this video |
| **Router failed after retries** | Home, popup | Title **Couldn't read this video**, body = the engine's message, buttons **Retry** and **Check for updates** (opens §7a) |
| **Router retrying** | Home, popup | Button or caption **Retrying (1 of 2)...** then **Retrying (2 of 2)...** |
| No internet | Home, popup | No internet connection. Button: Retry |
| Network drops mid-download | Downloads | Retry 3 times with backoff, then Failed · Tap to retry |
| Storage full | Before download starts | Snackbar: Not enough storage space. Need {size} free. |
| File name exists | Downloads | Auto-number: Title (1).mp4, Title (2).mp4. Never overwrite |
| Incompatible codecs for MP4 | Fetch Results summary | Container switches to MKV automatically and the summary shows it |
| Another VPN is active | Settings, Detected | Background Fetching is off — another VPN connection is active |
| **Certificate missing** | Settings, Detected | Certificate missing — detection is limited. Button: Install certificate |
| **Detection paused** | Detected, notification | Detection paused to keep playback smooth. Button: Resume |
| Share received while a Fetch is running | Popup | Opens independently. Both become separate items in Downloads |
| Share link has no audio-only stream | Popup | Audio option disabled. No audio-only stream available for this link |
| App killed by the system | Downloads | Item appears as Paused and resumes |
| **Update checks offline** | Updates | Summary: No internet connection. Rows keep their last state |
| **Update download or verification failed** | Updates | Row error chip and status line per §7a, with Retry |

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
| **Update row** | Row in a Surface card with a status-chip slot, action-button slot and optional progress bar | States in §7a. State lives in `UpdatesViewModel` |
| **Status chip** | Surface, 24 dp, fully rounded | Five color pairs in §1 |
| **Restart bar** | Custom Surface pinned to the bottom of the Updates screen | Same style as the Fetch Results Download bar |
| **Release-notes sheet** | ModalBottomSheet | Max height 60%, scrollable body |
| Snackbar | SnackbarHost above the bottom bar | 5 s, Undo only where stated |

### Accessibility

- Touch targets at least 48 × 48 dp, including the × and ⋮ buttons.
- Every icon-only button has a content description (Paste from clipboard, Clear, Remove header, Pause, Resume, More options, Back, Cancel update).
- Stream rows read as one item: 1080p, MP4, H.264, 245 megabytes, selected. Disabled blocks announce the helper text.
- Progress bars announce percent every 10% only, to avoid constant speech.
- Color is never the only signal: Failed has text and an icon, Auto-merged has a text chip, every update chip has text.
- Support font scale up to 200%. Rows grow in height; text does not truncate except titles at 2 lines.
- Light and Dark themes both pass 4.5:1 contrast for text, 3:1 for outlines and icons.
- Landscape: Fetch Results, the popup and Updates use a two-column layout (preview or summary left, list right).
