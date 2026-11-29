# Video Downloader — Android App Design Spec

Nov 28, 2026 · Golu Kumar

Visual and interaction design for the VidGrab Android app described in the engine spec (Kotlin, Jetpack Compose, Material 3; light by default with a Dark toggle). Section numbers written as "engine spec §n" refer to that document. The app has three ways in: paste a link on Home, share a link from another app (Quick Download sheet), or browse inside the app, where a small download icon with a count lists the videos the browser has found.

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

**Chip pairs** (used by status, kind and stream chips). All pass 4.5:1 on their fill.

| Chip | Light fill / text | Dark fill / text |
| --- | --- | --- |
| Neutral | #EFEDF7 / #5E5A72 | #1F1C2D / #A39FB8 |
| Primary | #E6E1FF / #4A35E8 | #2B2370 / #C9C1FF |
| Success | #DDF5EA / #127A52 | #12382A / #3DDC97 |
| Warning | #FDF1DC / #8A5A00 | #3A2A0C / #FFB84D |
| Error | #FDECEC / #CF3036 | #3A1618 / #FF6B6B |

Rules: all text and icon pairs meet 4.5:1 contrast. The gradient appears only on the primary button of a screen or sheet (Fetch, Download, Check for updates, Restart app, Fetch this page, Open in Internal Browser in the Quick Download error card, and Open in Browser on the empty Detected screen) and on the progress bars of active downloads and update downloads. Never use it for text.

### Typography

Font: Plus Jakarta Sans (bundle the variable font; fall back to system sans). Use tabular numerals for sizes, speeds, percentages, ETA, stream counts and version numbers so values do not jitter.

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
- Haptics: light tick on selection, when an update starts and when the browser finds a video; medium confirm when Download, Restart app or Install starts; no haptic on errors.
- Respect the system setting Remove animations: replace all motion with a 100 ms fade.

### Icons

Material Symbols Rounded, 24 dp, weight 400. Selected or active icons use the filled variant. Icons that sit in a circle use a 40 dp circle filled with Primary container and icon in Primary.

## 2. Navigation

Four destinations in a floating bottom bar: Home, Detected, Downloads, Settings. Fetch Results, the Quick Download sheet and the Browser sit on top of them, not inside the bar.

| Destination | Icon | Label | Screen |
| --- | --- | --- | --- |
| 1 | home | Home | URL field, Fetch, Open in Browser, Advanced Options |
| 2 | radar | Detected | Videos caught by the internal browser, grouped by site (§5) |
| 3 | download | Downloads | Download Manager (§8) |
| 4 | settings | Settings | Settings (§9) |

- Bar: floating pill, 64 dp high, 16 dp side margin, 12 dp above the system gesture area, fully rounded. Surface at 92% opacity with 20 dp background blur (Android 12+). On older versions use solid Surface. 1 dp outline.
- Selected item: Primary container pill behind a filled icon, with the label shown beside it. Unselected items show the icon only, in On-surface variant.
- Downloads shows a badge with the count of active downloads. Detected shows a badge with the count of videos not yet seen; it clears when the tab is opened. Unselected items are 48 dp wide, icon only. Hide the badge at 0. Cap at 9+.
- The bar hides (slides down 200 ms) on Fetch Results, the Browser screen and inside Settings sub-screens (Updates, Contact Us, About). It returns on back.
- Back from Home exits the app. Back from Downloads or Settings returns to Home. Back from Updates returns to Settings. Back inside the Browser goes back one page; at the first page it closes the Browser (§4).
- Opening a share intent starts the Quick Download sheet (§7) as a translucent activity over the source app. The Home screen is not shown unless the user taps More Options. When no stream is found the sheet offers **Open in Internal Browser**, which opens the Browser screen full screen; Back at its first page returns to the source app.

## 3. Home screen

One focused card: paste, fetch, open the browser, optional headers. Lots of empty space on purpose.

### Layout, top to bottom

1. **Top bar** (56 dp, left aligned). 32 dp app icon (gradient rounded square), 12 dp gap, title **Video Downloader** in Title large. No actions.
2. **URL field**: 64 dp high, 20 dp radius, Surface variant fill, no border until focused (then 2 dp Primary). Leading link icon. Placeholder **Paste video or page URL**. Trailing icon: paste (content description Paste from clipboard) when empty, clear (×) when it has text.
3. **Fetch button**: full width, 56 dp, action gradient, label **Fetch** with a leading search icon. 16 dp below the field.
4. **Open in Browser button**: full width, 56 dp, fully rounded, 12 dp below Fetch. Secondary style: Surface fill, 1 dp Outline border, Primary text (light #4A35E8, dark #C9C1FF). Leading globe icon (public, 20 dp, same color), 8 dp gap, label **Open in Browser** (16 / 22, 600). Content description **Open in Browser**. Pressed: Primary container fill. The gradient stays on Fetch, the one primary action of the screen.
5. **Advanced Options row**: 48 dp, text **Advanced Options** in Label style, chevron on the right. Chevron rotates 180° over 200 ms.
6. **Caption** under the row (Caption style, On-surface variant): Works with YouTube, Instagram, X, TikTok, Facebook, Reddit, Vimeo and more. Optional; drop it for a cleaner screen.

### Advanced Options (expanded)

Expands in place inside a Surface card (20 dp radius, 16 dp padding), 250 ms height animation, fields staggered 40 ms. Outlined fields, 16 dp radius, floating label.

| Field | Label | Placeholder |
| --- | --- | --- |
| Origin | Origin | https://example.com |
| Referer | Referer | https://example.com/page |
| User-Agent | User-Agent | Mozilla/5.0 ... |
| Cookie | Cookie | name=value; name2=value2 |
| Custom Headers | Custom Headers | Key / Value row pairs |

- Caption at the top of the card, Caption style: **Advanced options apply to Fetch only. Open in Browser ignores them.**
- Cookie is multi-line: 3 lines minimum, grows to 6, then scrolls inside.
- Custom Headers: each row is two fields side by side (Key, Value, 50/50) and a 40 dp × icon button (content description Remove header). Under the list, a text button **+ Add Header**. Empty list shows one blank row.
- There is no submit button inside the card. The Fetch button above is the only action.
- Helper line under the Cookie field, Caption style: **A cookie makes the app use yt-dlp.** (NewPipe cannot send cookies.)

### States and rules

| State | Behavior |
| --- | --- |
| Field empty | Fetch is disabled: Surface variant fill, label at 38% opacity. **Open in Browser stays enabled.** |
| URL typed | Fetch becomes the gradient button. Trim spaces. If no scheme, add https:// |
| Invalid URL (contains spaces inside, or no dot) | Field outline turns Error, helper text **Enter a valid link** below, field shakes 8 dp twice (150 ms). Fetch stays tappable but does not run. Open in Browser does not show this error (see below) |
| Fetching | Button label becomes **Fetching...** with a 20 dp spinner. Button not tappable. Field read-only. **Open in Browser is disabled (38%)** |
| Fetching, retry | Button label becomes **Retrying (1 of 2)...**, then **Retrying (2 of 2)...**, spinner stays. Shown only while the router waits for a transient-error retry |
| Fetch succeeded | Navigate to Fetch Results (slide in from right) |
| Fetch succeeded, link is a playlist | The Playlist sheet (§14) opens over Home. The button returns to **Fetch**. No navigation |
| Fetch failed | Error card appears under the button with the message from §12. Field stays editable |
| Open in Browser, field empty | Opens the Browser screen on its start page, address bar focused, keyboard up |
| Open in Browser, valid URL | Opens the Browser screen and loads the link (same trimming and https:// rule as Fetch) |
| Open in Browser, text that is not a URL | Opens the Browser screen and searches the text with the search engine chosen in Settings. No error |
| Advanced values | Kept until the app process closes. The expanded or collapsed state is not kept |

## 4. Browser screen

A full-screen in-app browser with tabs. It opens from Home (**Open in Browser**), from the Quick Download sheet's error card (**Open in Internal Browser**, §7) and from Detected (**Open page in browser**, §5). While it is open the app watches the page's network traffic all the time and lists every video it finds, **one row per video**, behind the download icon (engine spec §3). The bottom bar is hidden.

### Layout, top to bottom

1. **Top bar**, 56 dp, Surface, 1 dp bottom outline. Left to right:
   - **Close**: 48 dp touch target, × icon, content description Close browser.
   - **Address field**: fills the remaining width, 44 dp high, fully rounded, Surface variant fill, 12 dp side padding. Idle: lock icon (16 dp; Success color on https, `lock_open` in Warning color on http) and the host in Body, one line, ellipsis. Tapped: 2 dp Primary border, full URL selected, keyboard action **Go**, trailing clear (×). Placeholder **Search or enter link**.
   - **Download icon** (below).
   - **Tabs button**: 48 dp touch target, a 24 dp rounded square (6 dp radius, 2 dp outline in On-surface variant) with the number of open tabs inside (Label 12 sp bold, tabular numerals). Content description **{n} tabs** (singular **1 tab**). Tap opens the tab switcher (below).
   - **Overflow**: 48 dp touch target, ⋮ icon, content description More options.
2. **Page load line**: 2 dp, solid Primary (not the gradient), directly under the top bar. Determinate while loading, fades out in 150 ms at 100%.
3. **Page area**: the web page, from under the top bar to the bottom of the screen, edge to edge. Sheets, snackbars and error views sit on top of it.

### Download icon with count

48 dp touch target, 40 dp visible circle, `download` icon 24 dp. The number is the count of **videos** found in this browser session (engine spec §3.4), not of streams, and it covers every page opened since the browser opened. It resets when the browser closes.

| State | Appearance |
| --- | --- |
| 0 found | Outline icon in On-surface variant, no circle fill, no badge. Content description **No videos found yet** |
| 1 or more found | Filled icon in Primary on a Primary container circle. Badge: pill 18 dp high, minimum 18 dp wide, Primary fill, label in white (light) or #0D0C14 (dark), Label 11 sp bold, top right of the circle, 2 dp outside it. Counts above 9 show **9+**. Content description **{n} videos found** (singular **1 video found**) |
| New video found | Icon scales 1 → 1.2 → 1 over 300 ms and a light haptic tick fires. The count announces to screen readers (polite). With Remove animations on: 100 ms fade |
| First video in this browser session | Tip bubble under the icon: **Video found. Tap to download.** Inverse surface fill (#14121F light, #F2F0FA dark), 12 dp radius, Caption text, small arrow to the icon. Hides after 3 s or on any tap. Shown once per session |
| Fullscreen video | Whole top bar hidden. The icon returns when fullscreen ends |

Both badge colors pass 4.5:1 (white on #5B47FF 5.5:1; #0D0C14 on #9A8CFF 7:1).

**Tap behavior**

| Videos found | Result |
| --- | --- |
| 0 | Sheet **Nothing found yet** (below) |
| 1 | The Quick Download sheet opens at once for that video (below) |
| 2 or more | Sheet **Videos found** (below). It shows **2 rows for 2 videos**, however many streams each video contains |

**The two flows**

- One video: download icon → Quick Download sheet.
- Several videos: download icon → Videos found → choose a video → Quick Download sheet.

The count can change while a sheet is closed. A single video found earlier and a second one found later turns the one-video flow into the several-videos flow from the next tap on. A Videos found list that is open when a new video arrives adds its row at the top without moving the rows the user is reading.

### Sheets

All sheets: 28 dp top corners, Surface, drag handle 36 × 4 dp, scrim black at 40%, enter 250 ms. Dismiss by swiping down, tapping the scrim or Back.

**Videos found**

- Header: title **Videos found** (Title) and a count chip on the right (**2 videos**, singular **1 video**).
- List, max height 75% of the screen, scrolls, newest video first (at most 30). **One row per video.** Row: 80 dp, Surface variant fill, 16 dp radius, 12 dp padding, 8 dp gap between rows.
  - Left: thumbnail 72 × 46 dp, 12 dp radius (gradient tile with a play icon when there is no poster), duration chip at its bottom right when known.
  - Middle: the video's title (Body semibold, 2 lines, ellipsis; **Video from {host}** when the page gave none). Under it, one Caption line: `{host} · {n} streams · up to {res}`, for example **videohost.com · 4 streams · up to 1080p**. Audio-only videos read **· audio only**. A **Protected** chip (Warning pair) follows the line when DRM was seen.
  - Right: chevron, 20 dp, On-surface variant.
- Caption line states: **Reading streams...** with a 14 dp spinner while the app is still listing the streams; **Tap to load streams** when listing failed (tapping the row tries again inside the Quick Download sheet).
- The list never shows individual streams. Video, audio and subtitle choices live in the Quick Download sheet and in Fetch Results.
- Tap a row → the Quick Download sheet for that video. Back from the sheet returns to this list.

**Quick Download sheet in the browser.** Same content and rules as §7 (Quick Download view): header with the video's thumbnail and title and the caption **from {host}**, Video / Audio tabs, stream list from the video's stored streams, **More Options** and **Download**.

- **Download**: the sheet slides down in 200 ms and the browser snackbar **Added to downloads** appears with the action **View** (opens Downloads).
- **More Options**: opens Fetch Results (§6) over the browser with the list already loaded. Back returns to the Quick Download sheet with its tab and selection kept. Back again returns to the Videos found list, or to the page when the sheet was opened for a single video.
- Error: the list is replaced by the error card (§7). An expired link (HTTP 403 or 410) shows the button **Reload page**, which closes the sheet and reloads the page so a fresh link is found. Other outcomes follow §12.

**Nothing found yet**

- 48 dp circle (Primary container) with the `search_off` icon, title **Nothing found yet** (Title), body **Play the video on this page. Videos VidGrab catches show up here.** (Body, On-surface variant).
- Buttons: **Fetch this page** (gradient, 52 dp; runs the router on the page URL, then shows the Quick Download sheet; the video is added to the list) and **Close** (text button, 48 dp).

### Example: two videos in one session

The user plays a video named **Abcd** and then a video named **xyz**.

| Video | Streams it contains | Videos found row |
| --- | --- | --- |
| Abcd | 720p Mix · 1080p Video only · 256 kbps Audio only · English subtitle (4) | **Abcd** / videohost.com · 4 streams · up to 1080p |
| xyz | 1080p Mix · 1080p Video only · 4K Video only · 128 kbps Audio only · 256 kbps Audio only · English subtitle · Hindi subtitle (7) | **xyz** / videohost.com · 7 streams · up to 4K |

The icon badge reads **2**. Tapping the icon shows the two rows only (not 11). Tapping **Abcd** or **xyz** opens the Quick Download sheet:

| Video | Video tab | Audio tab | More Options → Fetch Results |
| --- | --- | --- | --- |
| Abcd | **1080p (auto-merged)** Best, pre-selected · **720p** | **256 kbps** Best, pre-selected | Mix: 1080p (auto-merged), 720p · Video: 1080p · Audio: 256 kbps · Subtitles: English |
| xyz | **4K (auto-merged)** Best, pre-selected · **1080p** | **256 kbps** Best, pre-selected · **128 kbps** | Mix: 4K (auto-merged), 1080p · Video: 4K, 1080p · Audio: 256 kbps, 128 kbps · Subtitles: English, Hindi |


### Tab switcher

Opens from the tabs button. Full screen under the status bar, Surface fill; it replaces the top bar and the page area while it is open. Before it opens, the active tab's thumbnail is captured. Opening and closing use a 200 ms cross-fade.

- **Top bar**, 56 dp: back arrow (48 dp, content description Back to page), title **{n} tabs** (Title; singular **1 tab**), **New tab** icon button (`add`, 48 dp, content description New tab), overflow ⋮ with one item, **Close all tabs**.
- **Grid**: 2 columns, 16 dp side padding, 12 dp gap, scrolls. Newest tab last.
- **Tab card**: Surface variant fill, 16 dp radius, 8 dp padding.
  - Header row, 32 dp: favicon tile 20 dp (the host's first letter on a Primary container circle; a gradient circle with the globe icon for the Start page), title (Label, one line, ellipsis; **New tab** for the Start page), **×** button 32 dp (content description Close tab).
  - Preview: 4:3, 12 dp radius, the page's thumbnail cropped from the top. Start page tab: gradient tile with the globe icon. No thumbnail yet: gradient tile with the host's first letter.
  - Active tab: 2 dp Primary border.
- Tap a card: the switcher closes and that tab shows. **×**: the card shrinks and fades in 150 ms and the others reflow. System Back closes the switcher.
- **New tab** creates a tab on the Start page, closes the switcher and focuses the address field. At 10 tabs it shows the snackbar **Tab limit reached. Close a tab to open another.**
- **Close all tabs** leaves one Start-page tab. Snackbars **Tab closed** and **All tabs closed** carry **Undo** for 5 s.

### Block ads

A row in the overflow menu (below), global for every tab, **on by default**.

- Switch on: the page reloads and the row's caption reads **{n} blocked on this page** (singular **1 blocked on this page**), or **Nothing blocked yet** while the count is 0.
- Switch off: the page reloads and the caption is gone.
- The count belongs to the page in the active tab and resets when that tab opens another page.
- No icon or badge in the top bar: the switch lives in the menu, like Desktop site.

### Overflow menu

Popover, 220 dp wide, 16 dp radius, Surface with outline and shadow, opens under the ⋮ button and aligns to its right edge.

| Row | Icon | Action |
| --- | --- | --- |
| Icon row: **Forward**, **Reload** | arrow_forward, refresh | Two 44 dp icon buttons, each half the width. Forward is disabled (38%) when there is no page ahead |
| New tab | add | Opens a new tab on the Start page (up to 10) |
| Fetch this page | search | Runs the router on the page URL and shows the Quick Download sheet |
| Desktop site | desktop_windows | Switch, per tab. Reloads the page with a desktop User-Agent |
| Block ads | shield | Switch, all tabs, on by default. Caption under the label: **{n} blocked on this page** or **Nothing blocked yet**; no caption while off. Reloads the page |
| Copy link | copy | Copies the page URL. Snackbar: Link copied |
| Share link | share | Opens the system share sheet with the page URL |
| Open in other browser | open_in_new | Opens the page URL in the phone's default browser |

Rows are 44 dp: 20 dp icon, 12 dp gap, Label text. The **Block ads** row is 56 dp because it has a caption line. The popover is at most 80% of the page area high and scrolls when the screen is shorter.

### Start page

Shown when no page is loaded. Centered in the page area: 64 dp gradient circle with the globe icon, title **Open any video page** (Title), body **Type a link or search above. Play a video and VidGrab will catch it.** (Body, On-surface variant). The address field is focused and the keyboard is up.

### Back, close and fullscreen

| Action | Result |
| --- | --- |
| Back | In this order: leaves fullscreen; closes a sheet or the tab switcher; goes back one page in the tab's history; at a tab's first page, closes that tab when other tabs are open and shows its opener (else the tab used last) |
| Back at the first page of the last tab, or **×** | Closes the browser and ends the session (every tab closes, the count resets; the videos stay in Detected). Opened from a share's error card: the app closes and the source app returns. Opened from Home or Detected: returns to that screen |
| Fullscreen video | The video fills the screen, system bars hidden, landscape allowed. Back exits fullscreen. The page keeps playing and monitoring continues |
| App goes to the background | The page pauses. It resumes when the app returns |
| Rotation | No reload. The count and open sheets stay |

### Error views and snackbars

Error views are centered in the page area: 64 dp circle (Error container) with an icon, title (Title), body (Body, On-surface variant), one 48 dp secondary button.

| Situation | Icon | Title | Body | Button |
| --- | --- | --- | --- | --- |
| Offline | cloud_off | **No internet connection** | **Check your connection and try again.** | **Retry** |
| Page fails to load | error | **Couldn't open this page** | The WebView's error description | **Retry** |
| Invalid certificate | gpp_bad | **This connection isn't private** | **The site's security certificate can't be trusted, so VidGrab won't open it.** | **Go back** (no way to continue) |

| Snackbar | When |
| --- | --- |
| Blocked a link that tries to open another app | The page tried to open `intent:`, `market:`, `tel:`, `mailto:`, `file:` or `content:` |
| VidGrab only downloads video and audio | The page started a download that is not video or audio |
| Link copied | Copy link |
| Added to downloads (action **View**) | Download started from the Quick Download sheet |
| Tab limit reached. Close a tab to open another. | **New tab** while 10 tabs are open |
| Tab closed (action **Undo**) | A tab was closed |
| All tabs closed (action **Undo**) | **Close all tabs** |

Snackbars sit 16 dp above the gesture area, 5 s.

## 5. Detected screen

Shows the videos caught by the internal browser, grouped by the site they came from. It is the second tab in the bottom bar. Nothing else appears here: no videos from other apps, no banners, no setup.

### Layout, top to bottom

1. **Top bar**: title **Detected** (Title large) and under it **Videos caught by the internal browser** (Caption, On-surface variant).
2. **Site group**, one per site, most recently active site first.
3. **Site header** (40 dp): 32 dp site icon (10 dp radius; the site's favicon, else a letter tile in a stable color), the host in Body bold, count chip such as **2 videos** or **1 video**.
4. **Video card** under each header, newest first. Surface, 20 dp radius, 12 dp padding, 12 dp gap, 1 dp outline.

### Video card

One card is one video, however many streams it contains.

| Part | Detail |
| --- | --- |
| Thumbnail | 88 × 56 dp, 14 dp radius, centered play badge. The page's poster when known, otherwise a gradient tile with a play icon. Duration chip at the bottom right when known (Surface at 80%, Caption style) |
| Title | Body bold, 2 lines, ellipsis. No title: Video from {host} |
| URL | One line under the title, 11 sp, secondary color, small link icon in front, no https:// prefix, ellipsis at the end |
| Chips | Under the URL, 4 dp gap. **Kind chip**: 20 dp high, Neutral pair, Label 11 sp, text **HLS**, **DASH**, the file type (**MP4**, **WEBM**, **M4A**, **MP3**) or **Page**. **Stream chip**: Neutral pair, **{n} streams** (singular **1 stream**), shown once the streams are listed. **Protected** chip (Warning pair) when DRM was seen |
| Three-dot button | 32 dp circle on the right, opens the menu below |

### Three-dot menu

Popover, 200 dp wide, 16 dp radius, Surface with outline and shadow, opens under the button and aligns to its right edge. Rows are 44 dp: 20 dp icon, 12 dp gap, Label text. Tapping outside closes it.

| Row | Icon | Action |
| --- | --- | --- |
| Copy URL | copy | Copies the full URL including https://. Snackbar: Link copied |
| Share link | share | Opens the system share sheet with the URL |
| Open page in browser | public | Opens the Browser screen (§4) at the page where the video was found |
| Remove from list | trash (Error color) | Removes the card. Snackbar: Removed with an Undo action for 5 s |

### Tap behavior

- Tapping a card opens the **Quick Download sheet** (§7) over Detected for that video, with the caption **from {host}** and the stream list stored for it. **More Options** opens Fetch Results (§6); Back returns to the sheet, and Back from the sheet returns to Detected at the same scroll position. The headers recorded by the browser (Cookie, Referer, Origin, User-Agent) are passed along, so the download works as it did in the browser. A **Page** card for a site that NewPipe supports sends no headers.
- Tapping **Open page in browser** leaves Detected and opens the Browser screen. Back from the browser returns to Detected.

### Rules and states

| Situation | Behavior |
| --- | --- |
| Same video found again | Moves to the top of its group, no duplicate card |
| Age | Cards older than 7 days are removed automatically |
| Site group with no cards left | Group disappears |
| Nothing found yet | Empty state, centered: 64 dp gradient circle with the radar icon, **No videos detected yet**, **Open a page in the browser and play a video. It will show up here.**, button **Open in Browser** (gradient, 52 dp) |
| The sheet cannot load the streams | Error card inside the sheet (§7) with **Open page in browser** as the primary button, which reopens the page so a fresh link is found. The card stays in the list |

## 6. Fetch Results screen

Full screen, no bottom bar. A preview header, then six collapsible blocks, then a sticky Download bar.

### Header

- Top bar: back arrow only, transparent over the header. Back returns to where Fetch Results was opened from: Home, the Quick Download sheet (from a share, from Detected or from the Browser).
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
- Rows are sorted by effective resolution (video) or bitrate (audio), highest first. Each resolution appears once: an Auto-merged pair is added only for a resolution that has no real combined stream.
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
- Container shown in the summary: MP4 when streams are compatible, otherwise MKV.

## 7. Share and Quick Download

**Quick Download** is the one sheet used everywhere a video can be downloaded quickly. It opens in three places:

| Opened from | How | Container | Source caption |
| --- | --- | --- | --- |
| A link shared from another app | At once. The router starts as the sheet opens (engine spec §2.1) | Translucent activity over the source app | **from {source app name}**, for example **from YouTube**. Falls back to **from {host}** when Android does not name the sharing app |
| A row of the Videos found list, or the only video found (§4) | Tap | Bottom sheet over the Browser | **from {host}** |
| A Detected card (§5) | Tap | Bottom sheet over Detected | **from {host}** |

From the browser and from Detected the stream list is already stored, so the sheet shows it immediately. From a share the sheet shows the loading state first.

### Container

- Translucent activity (share) or bottom sheet (browser, Detected). Scrim black at 40%. The sheet slides up in 250 ms.
- Bottom sheet, 28 dp top corners, Surface fill, max height 75% of the screen, drag handle 36 × 4 dp.
- Dismiss by swiping down, tapping the scrim, the × in the header or system Back. Dismissing creates no download.

### Layout, top to bottom

1. **Label**: Quick Download (Caption style, Primary color, above the header).
2. **Header row**: 56 dp thumbnail (14 dp radius), title (Body semibold, 2 lines), source caption (see the table above), 40 dp × button on the right.
3. **Segmented control**: two options, full width, 44 dp high, fully rounded. **Video** (movie icon) and **Audio** (music note icon). The selected side is Primary container with a filled icon, and the pill slides between sides in 200 ms.
4. **Stream list** (changes with the tab, see below). Shows 4 rows, scrolls after that. Cross-fade 150 ms when switching tabs.
5. **Caption line** under the list (Audio tab only, see below).
6. **Button row**, 16 dp above the gesture area: **More Options** (outlined, 52 dp, 40% width) and **Download** (action gradient, 52 dp, 60% width).

### Video tab

- Lists Mix entries only: real combined streams and Auto-merged pairs, sorted by resolution (each resolution once; an Auto-merged pair appears only where no real combined stream exists), highest pre-selected.
- Row: radio, quality (1080p), codec line (MP4 · H.264 · AAC), size on the right. **Best** and **Auto-merged** chips as in §6.
- No Mix entry at all: show the best video-only stream labeled **Video only — no audio available**.
- Subtitles, chapters and the thumbnail are chosen in More Options.

### Audio tab

- Lists audio-only streams, highest bitrate first, best pre-selected.
- Row: radio, bitrate (128 kbps), codec line (M4A · AAC or OPUS · WebM), size on the right. **Best** chip on the top row.
- Caption under the list names the output file type, for example: Saved as M4A — original quality, no conversion. It updates with the selected row.
- With Multiple Audio Tracks on and several languages available, a language chip row appears above the list (single choice in the sheet). Multi-select stays in More Options.
- No audio-only stream exists: the Audio option stays visible but disabled at 38%, and the list area shows No audio-only stream available for this link. The sheet stays on the Video tab.

### Rules

| Rule | Behavior |
| --- | --- |
| Default tab | Video the first time. After that, the tab last used |
| Selection per tab | Each tab keeps its own selection while the sheet is open |
| Download | Starts the selected stream of the active tab. The sheet slides down in 200 ms, then a snackbar shows Added to downloads (with **View** in the browser) |
| More Options, Video tab | Opens Fetch Results with the list already loaded and the chosen Mix stream selected |
| More Options, Audio tab | Opens Fetch Results with the Audio block expanded and that stream selected. Mix shows its disabled state per §6 |
| Back from Fetch Results | Returns to this sheet with the tab and selection kept |
| Audio output | Stream copy only. The file keeps its original type (M4A or OPUS). MP3 is not offered because FFmpeg is used for mux only, with no re-encode |
| Loading | Header shows at once: gradient tile, the shared link (one line) as the title, and the source caption. Three shimmer rows in place of the list, text Fetching formats..., both buttons disabled. The real title and thumbnail replace the placeholders when they arrive |
| Loading, retry | The text changes to **Retrying (1 of 2)...** then **Retrying (2 of 2)...**. Shimmer stays |
| Source name | Share only. The app reads the sharing app's label from Android; if Android does not provide it, the caption shows the host of the link |
| No link in the shared text | The sheet shows the error card (below) **No link found in what you shared** with one button, **Close** |
| Link is a playlist | The sheet becomes the Playlist sheet (§14). Source caption: **from {source} · {n} videos** |
| Link is a video file (`.m3u8`, `.mpd`, or a direct media file) | Works like any other link. If it fails, the error card has no browser button, because a file cannot be opened as a page |

### When no stream is found

The sheet keeps its header (label, thumbnail or placeholder, title, caption, ×). The segmented control, stream list and buttons are replaced by an **error card** and its buttons.

- **Card**: Error container fill, 20 dp radius, 16 dp padding. 48 dp circle with the warning icon in Error color, title (Body bold), body (Body, On-surface variant).
- **Buttons**, 16 dp below the card, 12 dp apart. The primary button is full width, 52 dp, action gradient, leading globe icon, label **Open in Internal Browser**. Secondary buttons are outlined, 48 dp; one secondary button is full width, two sit side by side at equal width.
- Pressing **Open in Internal Browser**: the sheet slides down in 200 ms and the app opens the Browser screen (§4) at the shared link. Home is not shown. The browser starts watching at once. Back at its first page closes the app and returns to the source app.

| Router result | Title | Body | Primary | Secondary |
| --- | --- | --- | --- | --- |
| 0 formats | **No downloadable streams found** | **Open the page in the browser and play the video. VidGrab will catch it.** | **Open in Internal Browser** | **Close** |
| Failed after retries | **Couldn't read this video** | The engine's message, then **Open the page in the browser and play the video. VidGrab will catch it.** | **Open in Internal Browser** | **Retry**, **Check for updates** |
| Permanent error (private, sign-in, age gate, geo-blocked, removed, DRM) | **Can't download this video** | The engine's message as it is, then **Open the page in the browser and play the video. VidGrab will catch it.** | **Open in Internal Browser** | **Close** |
| Link not recognized | **Couldn't recognize this link** | **Open the page in the browser and play the video. VidGrab will catch it.** | **Open in Internal Browser** | **Try anyway as direct download**, **Close** |
| No internet | **No internet connection** | **Check your connection and try again.** | **Retry** (primary position, gradient) | **Close** |
| No link in the shared text | **No link found in what you shared** | none | none | **Close** |

When the sheet was opened from Detected, the primary button reads **Open page in browser** instead (it reopens the video's page). When it was opened from the Browser there is no browser button; an expired link shows **Reload page** (§4).

## 8. Download Manager

### Layout

- Top bar: title **Downloads** (Title large).
- Filter chips, horizontally scrollable, 40 dp high: **All**, **Active**, **Completed**, **Failed**. The selected chip is Primary container. Active and Failed show a count when above 0.
- List of cards, 12 dp gap. Card: Surface, 20 dp radius, 12 dp padding.

### Download card

- Left: thumbnail 88 × 56 dp (14 dp radius) with a duration chip. Audio-only downloads show a gradient tile with a music note instead.
- Middle: title (Body semibold, 2 lines), status line (Caption), and for active items a 6 dp progress bar with the action gradient.
- Right: 40 dp tonal circle button (pause or play when relevant) and an overflow ⋮ button.
- A small type chip (MP4, MKV, M4A) sits beside the status line.
- A finished YouTube card can carry a Warning chip, **SponsorBlock unavailable** or **SponsorBlock failed** (engine spec §4.11), beside the type chip.

### States

| State | Status line (exact) | Bar | Primary button |
| --- | --- | --- | --- |
| Queued | Queued | None | None |
| Active | Downloading... 45% · 12.4 MB/s · ETA 1:32 | Gradient, determinate | Pause |
| Merging | Merging audio and video... | Gradient, indeterminate | None |
| Saving | Saving... 80% | Gradient, determinate | None |
| Paused | Paused · 45% | Outline color, determinate | Resume |
| Completed | Completed · 245 MB | None | None |
| Failed | Failed · Tap to retry | None, status in Error color | Retry |
| Skipped | Skipped · 1080p not available (audio: Skipped · 128 kbps not available; also Skipped · No quality chosen and Skipped · Video unavailable) | None, status in Warning color | None |

### Actions

| State | Overflow menu |
| --- | --- |
| Active | Pause, Cancel |
| Paused | Resume, Cancel |
| Completed | Open, Share, Delete |
| Failed | Retry, Delete |
| Skipped | Choose quality, Delete |

- Tap a completed card to Open it in the default player or music app. Tap a failed card to Retry. Tap a skipped card to Choose quality: it opens that video's Fetch Results with the normal **Download** button. Skipped cards show under the Failed filter, which counts them.
- Swipe right on an active or paused card: Pause or Resume (Primary container reveal). Swipe left on any card: Delete (Error container reveal).
- Delete shows a dialog. Title **Delete this download?**, body The file will be removed from your device., buttons **Cancel** and **Delete**. Cancel on an active download needs no dialog and shows a snackbar: Download cancelled.
- Newest first. Active items always stay above finished ones in the All filter.
- Empty state (centered, gradient circle with download icon): **No downloads yet** and Paste a link on Home to get started. Under the Failed filter the title is **No failed downloads**.
- If the app was killed mid-download, the item reappears as Paused and resumes from the last completed segment or byte.

## 9. Settings

Top bar title **Settings**. Grouped cards: each row is 64 dp with a 40 dp icon circle, title, supporting text and a trailing control. About is at the bottom because it is used least.

| Row | Icon | Control | Details (exact copy) |
| --- | --- | --- | --- |
| Search engine | search | Chevron | Supporting text: the current engine, for example **Google**. Opens the dialog below |
| Clear browsing data | delete_sweep | Chevron | Supporting text: **Cookies, cache and site data**. Opens the dialog below |
| Multiple Audio Tracks | graphic\_eq | Switch | Allow more than one audio track in Fetch Results and Mix |
| SponsorBlock | content\_cut | Chevron | Opens §15. Supporting text, one of: **Off** · **All** · **Sponsor only** · **Recommended** · **Custom** |
| Theme | contrast | Segmented: Light / Dark | Light is the default. Changes with a 250 ms cross-fade |
| Number of Threads | speed | Slider 1 to 32, step 1, default 4 | Value bubble above the thumb. Helper text: Higher values may speed up downloads but use more bandwidth and CPU. Recommended: 4. |
| Storage Location | folder | Chevron | Shows the folder name. Default: **Downloads**; files are saved to `Download/VidGrab` and listed in the Files app. Opens the system folder picker. On Android 11 and later the picker refuses the storage root and the Download folder itself, so choose a subfolder |
| Updates | system\_update | Chevron + count chip | Opens §10. Supporting text, one of: **Check for engine and app updates** (never checked or all up to date) · **{n} updates available** (n ≥ 1, singular **1 update available**) · **Restart to apply updates** (engines staged). Trailing: Primary chip with the count when n > 0; Warning chip **Restart** when engines are staged. |
| Contact Us | mail | Chevron | Opens the form below |
| About | info | Chevron | Opens the About screen below |

Card order: **Browser** (Search engine, Clear browsing data), **Preferences** (Multiple Audio Tracks, SponsorBlock, Theme, Number of Threads), **Storage and support** (Storage Location, Updates, Contact Us, About).

### Browser dialogs (exact copy)

| Name | Title | Content | Buttons |
| --- | --- | --- | --- |
| Search engine | Search engine | Radio list: **Google** (default), **DuckDuckGo**, **Bing**. Tapping an option selects it and closes the dialog | none |
| Clear browsing data | Clear browsing data? | You'll be signed out of sites in the browser. Your Detected list and downloads aren't affected. | **Cancel**, **Clear** (Error color text). After Clear: snackbar **Browsing data cleared** |

### Contact Us form

- Subject field prefilled **App Feedback — v{versionName}**, editable.
- Message field, placeholder **Describe the issue or suggestion...**, 6 lines minimum.
- Caption: App version, Android version and device model are added automatically.
- Button **Send** (gradient, full width) opens the email app. Disabled while the message is empty.

### About screen

- App version, then engine versions as five rows: yt-dlp, NewPipe Extractor, N\_m3u8DL-RE, FFmpeg build, **WebView**. Each shows its version in tabular numerals.
- Row **Open-source licenses** opens a plain scrollable list.

## 10. Updates screen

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
| Not checked | Not checked (Neutral) | {installed} | none | none |
| Checking | spinner + Checking... (Neutral) | {installed} | none | none |
| Up to date | Up to date (Success) | {installed} | none | none |
| Update available | Update available (Primary) | {installed} → {latest} · {size} | none | **Update** (engines), **Download** (app) |
| Downloading | none | Downloading... 45% · 3.2 MB/s | Gradient, determinate | × icon button (40 dp circle, content description Cancel update) |
| Verifying | none | Verifying... | Gradient, indeterminate | none |
| Restart to apply (engines) | Restart to apply (Warning) | {installed} → {latest} ready | none | none (the Restart bar handles it) |
| Ready to install (app) | Ready to install (Primary) | {installed} → {latest} · {size} | none | **Install** |
| Installing (app) | none | Waiting for Android to install... | Gradient, indeterminate | none |
| Couldn't check | Couldn't check (Error) | Tap to retry | none | **Retry** |
| Download failed | Download failed (Error) | Download failed · Tap to retry | none | **Retry** |
| Can't verify | Can't verify (Error) | Can't verify this update | none | **Retry** |
| Not enough space | Not enough space (Error) | Not enough storage space. Need {size} free. | none | **Retry** |
| Update failed (rolled back) | Update failed (Error) | Rolled back to {previous}. Your downloads are not affected. | none | **Retry** |
| Bundled only | Updates with the app (Neutral) | {installed} · This engine updates when a new app version is released. | none | none |

Example values for the layout: yt-dlp `2026.10.21 → 2026.10.26 · 3.2 MB`, NewPipe Extractor `v0.26.4 → v0.26.5 · 1.1 MB`, N_m3u8DL-RE `v0.5.1` (up to date), VidGrab `v1.4.0 → v1.5.0 · 38 MB`.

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

## 11. Notifications and first run

### Notifications

Small icon: monochrome app glyph. Accent color: Primary (#5B47FF). Large icon: video thumbnail when known.

| Notification | Title | Body | Actions (max 3) |
| --- | --- | --- | --- |
| Progress (ongoing, silent) | File title | 45% · 12.4 MB/s | Pause, Cancel |
| Complete | Download complete | File title | Open, Share |
| Failed | Download failed | File title | Retry |
| Playlist finished | Playlist finished | {playlist title} · {saved} saved, {skipped} skipped, {failed} failed (zero parts left out, except saved) | none |
| Downloads paused (Android 15 time limit) | Downloads paused | Tap to resume | Resume |
| Update ready (app) | Update ready to install | VidGrab {version} · tap to install | Install |
| Engines ready | Restart to apply updates | {n} engine updates are ready | Restart app |
| App updated | VidGrab updated | Tap to open | none |

Playlist items post no Complete or Failed notification of their own; the Playlist finished notification replaces them. Channels: see engine spec §5. Swipe to dismiss replaces a dismiss button. The browser raises no notification: detection shows on its download icon (§4) and in Detected (§5).

### Permission timing

- Notification permission (Android 13+) is requested the first time the user taps **Download**, not at launch. Show a bottom sheet first: title **Stay updated**, body Allow notifications to see download progress and finished files., buttons **Allow** and **Not now**. If refused, downloads still run and the Downloads screen is the only progress view.
- Storage on Android 10 and later: no permission prompt. The system folder picker is used only if the user changes the Storage Location.
- Storage on Android 8 and 9: the system storage permission dialog appears at the first **Download**. If the user refuses, the download does not start and a snackbar shows **Storage permission is needed to save files.** with the action **Allow**.
- Install unknown apps: asked only when the user taps **Install** on an app update (§10).

### First run

There is no setup flow. Home opens directly. The browser needs no permission. Notification permission is requested the first time the user taps **Download**, including a Download started from the Quick Download sheet in the browser or from a share.

## 12. Errors and edge cases (UI copy)

Errors never use full-screen dialogs. Home shows an inline error card (Error container, 20 dp radius, warning icon, message, optional button). The Quick Download sheet shows its own error card (§7). Downloads show errors in the status line. Updates show errors on the row (§10). The browser shows its own error views (§4).

| Situation | Where | Copy and behavior |
| --- | --- | --- |
| Link not recognized | Home | Couldn't recognize this link. Button: Try anyway as direct download |
| Link not recognized | Quick Download sheet | Card per §7, with **Open in Internal Browser** |
| No formats found | Home | No downloadable streams found |
| No formats found | Quick Download sheet | Card per §7, with **Open in Internal Browser** (share) or **Open page in browser** (Detected) |
| Private, login-required or geo-blocked (permanent, no retries) | Home | Show the engine message as it is, under the title Can't download this video |
| Private, login-required or geo-blocked (permanent, no retries) | Quick Download sheet | Same title and message, plus the browser button per §7 |
| Router failed after retries | Home | Title **Couldn't read this video**, body = the engine's message, buttons **Retry** and **Check for updates** (opens §10) |
| Router failed after retries | Quick Download sheet | Card per §7: **Open in Internal Browser**, **Retry**, **Check for updates** |
| Router retrying | Home, sheet | Button or caption **Retrying (1 of 2)...** then **Retrying (2 of 2)...** |
| No internet | Home, sheet | No internet connection. Button: Retry |
| Network drops mid-download | Downloads | Retry 3 times with backoff, then Failed · Tap to retry |
| Storage full | Before download starts | Snackbar: Not enough storage space. Need {size} free. ({size} is twice the file size, because the file is saved from a temporary copy) |
| Chosen folder no longer available | Start of a download | Snackbar: Your chosen folder isn't available. Saving to Downloads instead. Storage Location resets to Downloads |
| Storage permission refused (Android 8 and 9) | First Download | Snackbar: Storage permission is needed to save files. Action: Allow |
| File name exists | Downloads | Auto-number: Title (1).mp4, Title (2).mp4. Never overwrite |
| Incompatible codecs for MP4 | Fetch Results summary | Container switches to MKV automatically and the summary shows it |
| Share received while a Fetch is running | Quick Download sheet | Opens independently. Both become separate items in Downloads |
| Link has no audio-only stream | Quick Download sheet | Audio option disabled. No audio-only stream available for this link |
| App killed by the system | Downloads | Item appears as Paused and resumes |
| Update checks offline | Updates | Summary: No internet connection. Rows keep their last state |
| Update download or verification failed | Updates | Row error chip and status line per §10, with Retry |
| Share received with no link in it | Quick Download sheet | **No link found in what you shared**. Button: Close |
| Shared link is a video file and fails | Quick Download sheet | Error card without a browser button |
| Browser offline | Browser | **No internet connection** / **Check your connection and try again.** Button: Retry |
| Page can't open | Browser | **Couldn't open this page** and the error description. Button: Retry |
| Invalid certificate | Browser | **This connection isn't private** / **The site's security certificate can't be trusted, so VidGrab won't open it.** Button: Go back |
| Blocked link to another app | Browser | Snackbar **Blocked a link that tries to open another app** |
| Blocked file download | Browser | Snackbar **VidGrab only downloads video and audio** |
| Nothing found on the page | Browser | Sheet **Nothing found yet** (§4) |
| Streams still being listed | Videos found list | Row line **Reading streams...** |
| Listing the streams failed | Videos found list, Detected card | Row line **Tap to load streams**; the Quick Download sheet loads them when opened |
| Signed link expired (HTTP 403 or 410) | Quick Download sheet | Detected: primary **Open page in browser**. Browser: primary **Reload page** |
| Sign-in or age-gate error on a browser video | Quick Download sheet | Error card gets a third button **Retry with browser cookies** |

## 13. Components and accessibility

### Component inventory (Compose)

| Component | Built from | Notes |
| --- | --- | --- |
| Primary button | Custom Box with Brush.linearGradient, 135° | 56 dp (52 dp in sheets), fully rounded, pressed state darkens 8% |
| Secondary button | OutlinedButton | 1 dp outline, Primary text |
| URL and form fields | OutlinedTextField / filled variant on Home | 16 to 20 dp radius |
| Segmented control | SingleChoiceSegmentedButtonRow | Video / Audio and Light / Dark |
| Stream row | Row with RadioButton or Checkbox | Selected and disabled states as in §6 |
| Collapsible block | AnimatedVisibility in a Surface card | Header toggles, state saved across rotation |
| Bottom bar | Custom floating Surface | Blur on Android 12+ via RenderEffect |
| Quick Download sheet | ModalBottomSheet; in a translucent ComponentActivity for shares | Edge to edge, theme follows app setting. One composable shared by the share activity, the Browser and Detected |
| Quick Download error card | Column in a Surface (Error container) with a button stack | Variants and buttons in §7 |
| Download card | Card with LinearProgressIndicator | Custom gradient track |
| Update row | Row in a Surface card with a status-chip slot, action-button slot and optional progress bar | States in §10. State lives in `UpdatesViewModel` |
| Status chip | Surface, 24 dp, fully rounded | Five color pairs in §1 |
| Restart bar | Custom Surface pinned to the bottom of the Updates screen | Same style as the Fetch Results Download bar |
| Release-notes sheet | ModalBottomSheet | Max height 60%, scrollable body |
| Browser top bar | Row in a Surface bar | Close, address field, download icon, tabs button, overflow. 56 dp. §4 |
| Tabs button | IconButton with a custom rounded-square badge | Shows the tab count. §4 |
| Tab switcher | Full-screen LazyVerticalGrid, 2 columns | Top bar, tab cards, Undo snackbars. §4 |
| Tab card | Card, Surface variant | Favicon tile, title, close button, 4:3 preview. Active state has a Primary border |
| Block ads row | Menu row with Switch and caption | 56 dp. §4 |
| Playlist sheet | The Quick Download sheet with a different header and static lists | §14 |
| Playlist analysis card | Surface card with a determinate bar | §14 |
| Video-wise row | Row, Surface variant, 72 dp | Thumbnail, title, quality chip. §14 |
| SponsorBlock dropdown | ExposedDropdownMenuBox, outlined, 140 dp | Off, Remove, Add as chapter. §15 |
| Address field | Custom pill built on BasicTextField | Idle and edit states. §4 |
| Download icon with count | IconButton in a BadgedBox | Five states in §4. Count = videos of the current browser session from `detected_videos` |
| Videos-found sheet | ModalBottomSheet | Max height 75%, rows 80 dp, one row per video |
| Video row | Row, Surface variant, 80 dp | Thumbnail, title, host · stream summary, chevron. States: reading, ready, failed |
| Browser error view | Centered Column | Icon circle, title, body, one button. Three variants in §4 |
| Site header, kind chip, stream chip | Row, Surface | Detected screen. §5 |
| Browser WebView host | AndroidView, `BrowserSession` holder | Survives rotation and navigation to Fetch Results |
| Snackbar | SnackbarHost above the bottom bar, or 16 dp above the gesture area in the Browser | 5 s, Undo only where stated |

### Accessibility

- Touch targets at least 48 × 48 dp, including the × and ⋮ buttons.
- Every icon-only button has a content description (Paste from clipboard, Clear, Remove header, Pause, Resume, More options, Back, Cancel update).
- Stream rows read as one item: 1080p, MP4, H.264, 245 megabytes, selected. Disabled blocks announce the helper text.
- Videos-found rows read as one item: "Abcd, videohost.com, 4 streams, up to 1080p". The tap opens the Quick Download sheet.
- Progress bars announce percent every 10% only, to avoid constant speech.
- Color is never the only signal: Failed has text and an icon, Auto-merged has a text chip, every update chip has text.
- Support font scale up to 200%. Rows grow in height; text does not truncate except titles at 2 lines.
- Light and Dark themes both pass 4.5:1 contrast for text, 3:1 for outlines and icons.
- Landscape: Fetch Results, the Quick Download sheet and Updates use a two-column layout (preview or summary left, list right).
- Tabs: the tabs button reads "3 tabs". A tab card reads as one item: "Page title, active" (or "inactive"), with a separate Close tab button. The Block ads switch reads "Block ads, on, 12 blocked on this page".
- Playlist rows read as one item: "Title, 1080p AVC chosen" or "Title, no quality chosen". The analysis card announces progress every 10 videos.
- SponsorBlock dropdowns read "Sponsor, Remove" and keep their own focus order.
- Browser: every top-bar button has a content description (Close browser, Address, More options, the download icon's count). The count announces politely when it rises. Error views read title, body, then the button. Fullscreen video keeps the system's own controls.

## 14. Playlist screens

A link to a playlist opens the **Playlist sheet**. When the user wants exact qualities, three screens follow. Logic and rules: engine spec §2.5 and §4.10.

### Playlist sheet

The container, label, segmented control and button row of the Quick Download sheet (§7), with these differences.

- **Header row**: 56 dp thumbnail (the first video's thumbnail) with a 20 dp `playlist_play` badge at its bottom right (Surface at 80%), the playlist title (Body semibold, 2 lines) and the caption **from {source} · {n} videos**, for example **from YouTube · 24 videos**. With unavailable videos: **from YouTube · 24 videos · 2 unavailable**. × on the right.
- **Video tab**: 5 rows, 52 dp, nothing analyzed so there are no sizes, codecs or chips: **4K**, **1080p** (pre-selected), **720p**, **480p**, **360p**. Radio on the left, quality in Body semibold.
- **Audio tab**: 4 rows: **160 kbps**, **128 kbps** (pre-selected), **60 kbps**, **48 kbps**. Caption under the list: **Saved in the original audio format, no conversion.**
- **Star note**, under the list on both tabs (Caption, On-surface variant, the star is the first character): **\* If your chosen quality isn't available for a video, that video is skipped. For accurate quality, tap More Options.**
- When the list was cut at 500: one more Caption line, **Only the first 500 videos are included.**
- **Buttons**: **More Options** (outlined, 52 dp, 40%) and **Download** (gradient, 52 dp, 60%).

| State | Behavior |
| --- | --- |
| Checking | Header shows a gradient tile with `playlist_play`, the link as title and **from {source}**. Three shimmer rows, text **Checking playlist...**, both buttons disabled. A retry reads **Retrying (1 of 2)...**, then **Retrying (2 of 2)...** |
| Ready | The two tabs above |
| Download | The sheet slides down in 200 ms. Snackbar **{n} videos added to downloads** with **View** (in a share: a toast of the same text) |
| More Options | Opens Playlist Fetch Results. Back returns with the tab and selection kept |

| Check result | Title | Body | Button |
| --- | --- | --- | --- |
| 0 entries | **This playlist is empty** | **There are no videos to download.** | **Close** |
| Every entry unavailable | **No videos can be downloaded** | **Every video in this playlist is private, removed or blocked in your region.** | **Close** |
| Anything else | As the table in §7 | As §7 | As §7 |

### Playlist Fetch Results

Full screen, no bottom bar of the app. Layout as §6 with these parts.

- **Header**: back arrow, 16:9 preview card (the first video's thumbnail, a `playlist_play` badge, no duration chip), the playlist title (Title, 2 lines), a source chip and a Neutral chip **{n} videos**.
- **Analysis card** (while it runs; the blocks stay hidden): Surface, 20 dp radius, 16 dp padding. Title **Analyzing {done} of {n} videos...** (Body semibold), Caption **Qualities available in every video will be listed here.**, a 6 dp determinate bar with the action gradient, and a text button **Cancel** at the right. **Cancel** and Back return to the sheet. The bottom bar is visible with both buttons disabled.
- **Banner** (after the analysis, only when some videos failed): Warning container card, 20 dp radius, warning icon, **{k} videos couldn't be read and will be skipped.** (singular **1 video couldn't be read and will be skipped.**), text button **Retry**.
- **Blocks** (collapsible, §6): **Video** (expanded) and **Audio**, each with a count badge. Rows are stream rows (§6) without a size: **1080p · AVC** with the Caption **MP4 · H.264 · In all {n} videos**; audio **128 kbps** with **M4A · AAC · In all {n} videos**. **Best** chip on the top row. Choosing a row in one block clears the other block (no dimming).
- **Empty blocks**: Video: **No video quality is available in every video.** Audio: **No audio quality is available in every video.** Under either, Caption **Use Video-wise quality to choose for each video.**
- **Include Chapters** and **Include Thumbnail** blocks as in §6. There is no Subtitles block.
- **Sticky bottom bar** (as §6): Caption summary, for example **1080p · AVC · MP4 · 24 videos** or **128 kbps · M4A · 24 videos**; nothing selected: **Select a quality to continue**. Two buttons side by side, 56 dp: **Video-wise quality** (outlined, 40%) and **Download** (gradient, 60%). **Video-wise quality** is enabled when the analysis has ended. **Download** needs a selection. Download shows the snackbar **{n} videos added to downloads** on the Downloads screen.

### Video-wise quality

- **Top bar**: back arrow, title **Video-wise quality** (Title) and the Caption **{n} videos**.
- **List**: rows 72 dp, Surface variant fill, 16 dp radius, 12 dp padding, 8 dp gap. Left: thumbnail 72 × 46 dp with a duration chip. Middle: the video's title (Body semibold, 2 lines). Right: a quality chip and a chevron.
  - **Chip**: Primary pair with the quality, for example **1080p · AVC** (a check icon leads it once the user saved that video); Warning pair **Choose** when the video has no quality yet; Error pair **Couldn't read** with a refresh icon (tap analyzes it again, then opens its Fetch Results).
  - Unavailable videos are not listed.
- **Tap a row**: that video's Fetch Results (below).
- **Sticky bottom bar**: when some rows have no quality, a Caption line in Warning color, **{m} videos have no quality and will be skipped.** (singular **1 video has no quality and will be skipped.**). Button **Start download** (gradient, full width, 56 dp), disabled while no row has a quality. It queues the videos, returns to Downloads and shows **{n} videos added to downloads** with **View**.
- Back returns to Playlist Fetch Results with its selection kept.

### Fetch Results for one video

The screen of §6 for the tapped video, with these differences.

- Streams come from yt-dlp only. While they load: the shimmer and **Fetching formats...** of §7. A failure shows the error card of §7 with **Retry** and **Close**.
- The sticky bar's button is **Save** (gradient, full width, 56 dp), disabled until a valid selection exists. It fires the confirm haptic, returns to the list, and the row's chip updates with a 200 ms check animation. No snackbar.
- Back returns to the list and saves nothing.
- Subtitles, Include Chapters and Include Thumbnail apply to this video only.

## 15. SponsorBlock screens

SponsorBlock cuts or marks community-submitted segments in YouTube downloads. Rules: engine spec §4.11. Entry: Settings → **SponsorBlock** (§9).

### SponsorBlock screen

Full screen, top bar with back arrow and the title **SponsorBlock**.

- **Switch card** (Surface, 20 dp radius): row 64 dp. Title **Use SponsorBlock** (Body semibold), supporting text **Cuts sponsors and other segments out of YouTube downloads.** (Caption), Switch at the right. Off by default.
- **Options card** (Surface, 20 dp radius), under a Label caption **What to do with segments**. Radio rows, 64 dp:

| Row | Supporting text |
| --- | --- |
| **All** | **Removes all 8 segment types.** |
| **Sponsor only** | **Removes paid promotions only.** |
| **Recommended** | **Removes everything except Filler tangent/Jokes.** Selected the first time the switch is turned on |
| **More options** | **Choose what happens to each type.** Chevron at the right. Tapping selects it and opens the More options screen |

- While the switch is off, the options card is at 38% and cannot be tapped.
- **Footer** (Caption, On-surface variant): **Works for YouTube downloads only. Cuts land on the nearest keyframe, so a cut can be a few seconds off.** Then **Segments by the SponsorBlock community (sponsor.ajay.app), CC BY-NC-SA 4.0.**
- The Settings row shows **Off**, **All**, **Sponsor only**, **Recommended**, or **Custom** when More options is selected.

### More options screen

- **Top bar**: back arrow, title **More options**. Under it, a Caption: **Remove cuts a segment out. Add as chapter keeps it and marks it in the chapter list.**
- **List**: 9 rows in this order, each a Surface row, 72 dp minimum. Left: the name (Body semibold) and a Caption description (2 lines). Right: an outlined dropdown, 140 dp wide, 44 dp high, 12 dp radius, showing the current value and an arrow. Its menu is single choice with a check on the current item: **Off**, **Remove**, **Add as chapter**. Highlight offers only **Off** and **Add as chapter**.

| Name | Description (exact) |
| --- | --- |
| Sponsor | Paid promotion, paid referrals and direct advertisements. |
| Unpaid/Self promotion | Like a sponsor, but for the creator's own things such as merch, donations or collabs. |
| Interaction reminder | Reminders to like, subscribe, comment or follow. |
| Intermission/Intro animation | A pause or an animation with no real content. |
| Endcards/Credits | Credits or end cards with no real content. |
| Preview/Recap | Clips from this or other videos in the series, or a recap. |
| Filler tangent/Jokes | Tangents or jokes that aren't needed to follow the video. |
| Non-music section | Parts of a music video that aren't music. |
| Highlight | The part most people come for. It can't be removed, only marked. |

- **First open**: the dropdowns show the Recommended values (every type **Remove** except Filler tangent/Jokes and Highlight, which are **Off**). Later opens show what the user saved.
- **Changing a dropdown** selects **More options** on the SponsorBlock screen and the Settings row reads **Custom**.
- **Everything Off**: a Caption in Warning color under the list, **Nothing is selected. Downloads are not changed.**
- At 200% font scale the dropdown moves under the text and takes the full width.
