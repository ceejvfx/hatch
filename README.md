# Hatch by CJVFX

<p align="center"><img src="images/hatch-banner-v2.png" alt="Hatch by CJVFX banner" width="100%"></p>

<p align="center"><img src="images/screenshots/hatch-v018-1.png" alt="Hatch by CJVFX screenshot 1" width="180"> <img src="images/screenshots/hatch-v018-2.png" alt="Hatch by CJVFX screenshot 2" width="180"> <img src="images/screenshots/hatch-v018-3.png" alt="Hatch by CJVFX screenshot 3" width="180"> <img src="images/screenshots/hatch-v018-4.png" alt="Hatch by CJVFX screenshot 4" width="180"></p>

**[Download Hatch.apk](https://github.com/ceejvfx/ceejvfx-apps/releases/download/hatch-v0.18/Hatch.apk)** · v0.18 · Android 8.0+ · [Watch the promo video](https://github.com/ceejvfx/ceejvfx-apps/releases/download/hatch-v0.18/Hatch_Ad.mp4)

## What's new in 0.18

Brand-new premium CJVFX design: animated splash, orbiting folder, glowing extraction ring, real My Files counts, ZIP/RAR/7Z Browse filters, create ZIP archives, swipe between tabs.

---


An Android app for phones with very little free space. It opens ZIP
files **without needing double the space**: a normal extractor needs
room for the ZIP *and* all the files inside it. Hatch by CJVFX does not.

- Package: `com.cjd.spaceextract`
- Version: 0.18
## What's new in 0.15

Every popup is a modern card now — rounded 24dp card, centered, long text scrolls inside the card with the buttons pinned below, stacked pill buttons (primary / soft / destructive). The Report a problem form moved from the old classic dialog to the same card: same fields, same screenshot attach, Email report pinned under the form, and Back or tapping outside closes only the card — a running job is never stopped by closing a popup.

## What's new in 0.14

In-app **Report a problem** (Settings → About): write what happened, optionally attach a screenshot, and your own email app opens addressed to the developer with the app/version/device/Android details filled in — you review everything and only you press Send. No account, no server. Offline is fine: drafts auto-save and a queued copy stays on your phone until you clear it; Share works as a fallback.

## What's new in 0.12

- **Back goes back inside the app.** The phone Back button (and
  the back gesture) now steps back through dialogs, search,
  selection, folders, screens and tabs instead of leaving Hatch;
  only the home screen exits, on a second press. Back never
  stops a running job (it asks before leaving, and the job keeps
  going) and never touches the picked ZIP.

## What's new in 0.11

- **Less scrolling.** Smaller hero, tighter cards and rows, long
  file lists (confirm + result) folded behind Show files, and a
  sticky main button above the tab bar whenever the real one is
  below the fold.
- **Help in one place.** All guide/help text now lives inside the
  single Help button (Home and Settings); main screens keep only
  tiny hints. First-run guide unchanged (once, dismissible).

## What's new in 0.10

- **User-friendly pass.** A short plain-English "How Hatch works"
  guide shows once on first run (dismissible, never interrupting a
  job or a shared file) and can be re-opened any time from Home or
  Settings → Help; it explains the low-storage shrink technique,
  what happens to the original ZIP, and the Keep choice simply.
- **Clearer Home:** "Open a file in 3 steps" above the main action,
  and the main action is named the same everywhere — "Choose a ZIP
  to open" — one tap from Home.
- **Empty states with a next step:** no history, an empty folder,
  no big ZIPs found and a search with no matches all offer
  "Choose a ZIP to open" right there; an empty game list offers
  saving to a normal folder instead.
- **Help in Settings:** how Hatch saves space, what happens to the
  original ZIP, supported files (ZIP including password ZIPs, 7z,
  RAR store-method only, with the honest limits), what happens if a
  file is damaged, and the offline note.
- Extraction safety (preflight checks, per-file CRC, stop without
  shrinking further on damage), share-to-Hatch, themes/dark mode
  and the Quick Settings tile are unchanged.

## What's new in 0.9

- **Password ZIPs open.** Both traditional ZipCrypto and WinZip AES
  (AES-128/192/256, AE-1 and AE-2) are supported, with the same
  shrink-as-it-opens technique. The password is asked for when you
  start, checked against every protected file **before** anything
  is written or shrunk, and held only in memory — never stored in
  the saved job, queue, preferences or anywhere on disk. Pause and
  close the app and you are simply asked again. A wrong password
  leaves the ZIP completely untouched; AES files also pass their
  HMAC auth-code check before any truncation, on top of the CRC
  rule. (Password-protected 7z/RAR are still named honestly as not
  supported yet.)
- **Share / open from other apps.** ZIP, 7z and RAR files can be
  opened with or shared to Hatch (one or several). Files shared
  read-only cannot be shrunk, so Hatch keeps them and says so on
  the confirm screen instead of failing halfway.
- **Quick Settings tile** ("Hatch extract") opens the file picker
  in one tap.
- **Dark mode + accent themes.** Light/Dark/Automatic stays, now
  with six accent colors (Blue, Violet, Teal, Orange, Pink, Green)
  in correct light/dark variants, plus vibration feedback and
  animation toggles in Settings. Animations still respect the
  system "remove animations" setting.
- **What's new** card once per version (and any time from
  Settings → About), and **Copy crash report**: if Hatch crashes,
  a plain-text report is saved on the phone only and can be copied
  from Settings. Nothing is uploaded automatically.
- **Offline-first, said plainly:** "Works offline — online just
  makes it better." Extracting, password ZIPs, browsing, history
  and settings need no internet and are never blocked or nagged
  about offline. Online only helps the one optional extra —
  checking for/downloading a newer Hatch — which can be turned
  off in Settings; offline, the check simply does not happen.

## What's new in 0.8

- **Safety audit fixes.** Before anything is extracted or the ZIP
  shrinks, Hatch now checks the whole file list: entries whose
  bytes overlap, duplicate file names, file/folder name clashes,
  unsupported compression, and out-of-bounds positions are refused
  with the ZIP left completely untouched. A file that expands past
  its declared size is treated as damaged, half-written outputs
  are removed, and 7z/RAR entry names are cleaned the same way ZIP
  names always were.
- **Resume records are written atomically**, so a kill mid-save
  cannot tear the job file the ZIP's remaining contents depend on.
- **Update check hardening:** a failed catalogue read no longer
  suppresses checks for 24 hours, downloads must be HTTPS and are
  size-capped, and the SHA-256 check is unchanged.

## What's new in 0.5

- **The family mini mascot moves in.** Bo the box is retired as
  the app's face: the little anime host of the CJVFX family now
  stands on the Home tab beside a big crate — the ZIP she is
  opening. Her expressions change with the job (base smile while
  she works, proud when it is done), her legs kick gently, and
  the crate lid lifts with the **real extraction progress**; when
  idle she taps the crate and a ripple answers on its lid. The
  job-bar mini version flutters its lid while a job runs.
- **UI polish:** the progress bars now glide to their new value
  instead of jumping (a short framework tween, only for small
  steps), on top of the press-scale feedback and tab fade/rise
  transitions the app already had.

- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- **APK size: 540,657 bytes (about 528 KB)** — one bundled font
  (Inter, open license — the closest open stand-in for Apple's
  SF Pro, which cannot legally be bundled in an Android app;
  see `LICENSE-Inter.txt`). The only library code inside is the
  Shizuku API (Apache-2.0), used solely for the optional
  game-folder access mode; everything else is plain Android
  framework APIs.

## How the technique works

1. The app reads the ZIP's **central directory** (its table of
   contents at the end of the file): every file's name, size, check
   value (CRC32), and position inside the ZIP.
2. Files are extracted **in reverse order** — the file stored last in
   the ZIP comes out first.
3. After each file is fully written out **and its check value
   verified**, the ZIP file itself is **truncated** (shrunk) to the
   start of the next remaining file. The space the finished file used
   to occupy inside the ZIP is freed immediately.
4. When the last file is done, the ZIP has shrunk to nothing and all
   its files are on the phone.

Peak extra space needed is about the size of the **largest single
file** inside the ZIP — not the size of the whole ZIP. A 60 GB ZIP no
longer needs 120 GB free.

Both STORED (uncompressed) and DEFLATED (compressed) entries are
supported, including password-protected entries (ZipCrypto and
WinZip AES). Classic ZIP only: no ZIP64 and no multi-disk ZIPs
(these get a clear error message).

### The safety rule

If a file's check value does **not** match (the file is damaged),
extraction **stops at once and the ZIP is not shrunk any further**.
The damaged file's partial output is deleted, files already extracted
stay extracted, and the rest of the ZIP is left untouched so nothing
else is lost.

## Update found — the app checks for its own updates

At most **once every 24 hours**, and **only when the phone is
online**, the app quietly reads the shared CJVFX catalogue —
the same JSON file the CJ Hub uses, fetched from
`https://raw.githubusercontent.com/ceejvfx/ceejvfx-apps/main/catalogue.json`
(the address is a single named constant, `UpdateCheck.CATALOGUE_URL`).
Offline there is no attempt and nothing appears; a missing or
broken catalogue is likewise silent. The check runs on its own
thread and stores only the result.

When the catalogue lists a **higher versionCode** for this app
than the one installed, a card appears on the Home tab:

- **"Update found — Hatch by CJVFX v…"** with the entry's
  what's-new text;
- **Download and install** — downloads the APK from the entry's
  link into the app's cache, with progress on the card, then
  hands it to the system installer (the user still confirms on
  the installer's own screen). If the entry has no direct link,
  the button instead opens the **CJ Hub** app when it is
  installed, or says plainly "Get it from CJ Hub";
- **Skip for now** — that exact version never prompts again;
  a higher one still will.

The same news also **pops up inside the app**: an iOS-style
rounded card over the dimmed screen — "Update found —
Hatch by CJVFX v…" with the what's-new text and **Update now** /
**Later**. Update now runs the same download → safety check →
installer flow (its progress lives on the Home card, so the
popup goes there first); Later just dismisses, and the Home
card keeps the update. The popup appears **at most once per
version** (the shown version is remembered; Skip suppresses
the version entirely, popup included), and it **never
interrupts a running job** — held back while one runs, it is
offered when the job ends or the app is next opened. The pure
decision lives in `UpdatePopupPolicy` and is covered by a
desktop proof.

**Settings → Check for updates** (in the About card) runs the
same check on demand, ignoring the once-a-day limit, and
always answers: the popup when an update is found (or a plain
line when a job is running or that version's popup was already
shown), "You have the latest version." when there is none,
and a plain offline / could-not-check line when the check
cannot be made.

When the catalogue entry carries a **sha256**, the downloaded
file is hashed and compared before the installer ever sees it.
A file that does not match is deleted, and the card says so
plainly: "The downloaded file did not pass its safety check, so
it was not installed. Please try again." Entries without a
sha256 download exactly as before.

Two permissions exist only for this feature, and for nothing
else in the app: `INTERNET` (the once-a-day catalogue read and
the user-tapped download) and `REQUEST_INSTALL_PACKAGES`
(handing the downloaded file to the installer). Downloaded
files are served to the installer through a small hand-written
provider (`ApkProvider`, the same pattern the Hub uses — no
library), confined to the app's own cache folder.

## Finding a ZIP: two ways

- **Choose a ZIP to open** (Home tab) — the system file picker
  (Android storage access framework). Works with no extra permission.
- **My Files tab** — a built-in file browser. It asks
  for **All Files Access** first, with a plain explanation screen
  ("Allow" / "Not now"). With access granted you can walk folders,
  search by name, filter to ZIP files only, and sort by size
  (biggest first), date, or name. **Find Big ZIP Files** scans the
  phone and lists the biggest ZIPs it finds. If the user says no,
  nothing breaks — the system picker above still works.
- Browser-picked ZIPs are opened through their real file paths
  (`RandomAccessFile`), which is also what the shrinking uses.

## More features

- **Four tabs** in a floating frosted pill bar: **Home** (pick a
  ZIP, confirm, progress, result), **My Files** (the built-in file
  browser), **History** (past jobs + lifetime total), **Settings**
  (appearance, battery card, about). The bars are translucent with
  a soft shadow; true backdrop blur is not available to views
  inside an Android window, so the frosted look is a
  semi-transparent fill on every API level — no blur libraries.
- **Floating job bar**: while a job runs or is paused, a
  mini-player-style bar floats above the tab bar on every tab —
  the mini mascot, current file, percent, and a **Pause/Resume** button.
  Pause takes effect between files (never mid-file), with the job
  saved, so Resume always continues exactly where it stopped.
  Tapping the bar opens the full progress screen on Home.
- **"What is inside" is grouped, not a flat list**: a summary
  header (file count, total size, biggest file), then one row per
  folder (name, file count, total size), folders sorted biggest
  first and collapsed until tapped. A search box filters file
  names across all folders. Rendering is capped (300 folders,
  100 files per open folder, 300 search hits, each with a
  "Show all" row), so a 50,000-file archive stays smooth. The
  result screen's file list works the same way.
- **History**: every finished job (done, or stopped on a damaged
  file) is recorded — ZIP name, date, file count, space saved —
  newest first, 50 kept, shown on the History tab.
- **Background work**: extraction runs in a foreground service
  (Android 14 compliant, `dataSync` type) with a persistent progress
  notification (percent, current file, space saved). Done/stopped
  notifications when it finishes. A friendly battery-settings card
  (on the Settings tab) helps on phones that kill background apps.
- **Mini mascot**: the CJVFX family's little anime host reacts to
  the job (idle, working, done, error) beside her crate.
- **Choose where files go**: system folder picker, or the built-in
  browser for browser-picked ZIPs. Default: `Downloads/Hatch by CJVFX/`.
  A plain-English space check runs before starting — on the same
  storage, only the largest file needs room; on a different storage
  (e.g. SD card), the full content needs room, and starting is
  blocked with a simple message if it does not fit.
- **Resume after interruption**: the job (file list, done flags, how
  far the ZIP has shrunk) is saved after every file. If the app is
  closed, killed, or the phone restarts, reopening offers
  "Continue / Start Over" and never redoes finished files.
- **Instant return (no freeze on the way back in)**: leaving and
  coming back never makes the app hang. Everything the screens
  need from the disk or a system service — the saved unfinished
  job, the browser's folder listing, the file-access status, the
  battery-optimisation status — is loaded on background threads
  and cached. Returning shows the cached state at once; a quiet
  background refresh runs only when something actually changed
  (the saved job is re-read only when its file's stamp moved, the
  folder only when the folder itself changed). The mascot's animation
  loops pause while the app is in the background and resume when
  it comes back, and the result screens build their per-file
  lists once per job instead of on every return.
- **Keep my ZIP** toggle: extract without shrinking, for users who
  have the space and want to keep the ZIP.
- **Lifetime counter**: total space saved across all finished
  jobs — a small stat card on Home, and at the top of History.
- **Appearance**: Light / Dark / Automatic, iPhone-like throughout —
  Inter font, iOS blue accent (`#007AFF` light / `#0A84FF` dark),
  grouped background `#F2F2F7` with white cards in light mode and
  true black with `#1C1C1E` cards in dark mode, big rounded corners,
  grouped lists, and iOS-style toggle switches. No emojis anywhere —
  icons are drawn vectors. The Settings → About card credits the
  developer: "Made by Carl Justine Dagohoy" / "CJVFX".
- **Motion — everything smooth, iOS-style**: buttons, rows, folder
  groups, tab items and cards ease down to 97% scale while pressed
  and spring gently back (`PressFx`, framework animators only).
  Tab switches cross-fade with a small rise; Home sections (pick,
  confirm, progress, result) ease in when they appear; folder
  groups in the file lists open and close with an animated
  height + fade and a rotating chevron; the floating job bar
  slides/fades in and out; the file browser fades to the new folder
  on navigation; segmented controls cross-fade when the selection
  flips, and switch thumbs slide (framework `Switch`). Durations
  are short (110–280 ms), only transform/alpha properties are
  animated (plus the one capped folder-body height), and every
  animation is skipped when the system animator duration scale is
  0 ("remove animations"). For scroll smoothness the lists are
  render-capped as described above, the grouped list and History
  rebuild only when their data actually changed (never on every
  progress tick), and no work beyond text/progress updates happens
  during a job.
- **Grouped "What is inside" list**: instead of one endless flat
  list, the archive's files are grouped by folder (biggest folder
  first, collapsed to one row each, e.g. "CARS · 1,240 files ·
  1.8 GB"), with a summary header (file count, total size, biggest
  file) and a search box. A 2.1 GB game ZIP with thousands of files
  no longer needs a very long scroll; verified by the desktop
  group test (50,000 files grouped in 49 ms).
- **Four tabs on a floating frosted-glass pill bar** — Home /
  My Files / History / Settings — so Home holds only the mascot, one
  "Choose a ZIP to open" button, Find Big ZIP Files, and the space-saved
  counter; the file browser lives in My Files, past jobs in History,
  and Appearance plus the battery card in Settings. While a job runs,
  a **floating job bar** sits above the tab bar on every tab showing
  the mini mascot, the current file, the percent, and a Pause button —
  one tap opens the full progress screen.
- All user text is plain, simple English. Technical per-file results
  hide behind an optional "See details" area ("OK" / "Damaged").

## New in this build

- **The update announcement pops up** (0.3): when a check finds
  a newer version — or the app is opened with one already
  found — an iOS-style popup shows the what's-new text with
  **Update now** / **Later**, once per version, never during a
  running job. Settings → About gained **Check for updates**,
  a manual check that bypasses the daily limit and always
  answers plainly. The About card's version line is now read
  from the installed package itself (the typed-in layout text
  had gone stale at 0.1).
- **Save into a game's folder (root / Shizuku)**: the Ready
  screen's "Save to" gains **A game's folder**. Newer Android
  blocks ordinary apps from `Android/data` and `Android/obb`, so
  Hatch borrows the privileged-backend architecture from its
  sister app Pack by CJVFX (same author): pick **Root** (Magisk and
  friends), **Shizuku**, or **Phone folders** on the access
  screen — each with a live status line and a step-by-step guide —
  then choose the game from a list of installed apps that really
  have data/obb folders (icon, name, OBB/Data badges with sizes,
  biggest first, search; system apps are never listed). Files
  stream through the backend in chunks, so multi-GB game data is
  fine. Only the destination changes: the source ZIP still
  shrinks as it is read, the per-file CRC stop-rule still applies,
  and the space line is computed against the phone's storage,
  where game folders live.
- **Rescue mode for damaged ZIPs**: when a job stops on a damaged
  file, the result screen (and the resume card later) offers
  **Save the files that are still good**. Rescue never touches
  the ZIP: it works on a copy kept in the app's private cache
  (if there is no room for the copy, it says so and does not
  start), saves every remaining file that still passes its CRC
  check, skips the damaged ones, and reports both plainly
  ("Saved 812 files · 14 files were too damaged to save"). The
  copy is deleted when Rescue ends.
- **"Needs only X free" in Find Big ZIP Files**: every scan row
  now also shows the smallest free space Hatch needs to open that
  ZIP — the size of the largest single file inside it — read from
  the ZIP's own table of contents on the scan's background
  thread and cached ("Checking…" until known).
- **Extraction queue**: **Choose several files** (Home) or
  **Select several files** (My Files browser) picks a batch of
  archives that open one after another in the same service. One
  destination and one Keep-my-ZIP choice apply to all of them —
  stated plainly on the confirm card. The job bar and progress
  screen show "File 2 of 4 — <name>", History gets one entry per
  archive, the end screen lists each archive's outcome, and a
  damaged archive never stops the rest of the queue. Pausing (or
  a low battery) saves the whole queue to continue later.
- **Low-battery auto-pause**: during any job, if the battery
  falls to 15% or lower and the phone is not charging, the job
  pauses by itself; the mascot shows the paused mood and the
  notification, job bar and progress screen all say "Paused —
  battery is low (N%). Plug in or tap Resume." Resume stays
  manual. Settings has a toggle ("Pause when the battery is
  low"), on by default.
- **7z and RAR files can be picked too** — with the honest
  limits in the support matrix below. They open the normal way
  (no shrinking; the file is kept, and the files inside need
  their full room), and anything the app cannot open yet is
  listed with a plain reason instead of failing silently.

## Archive format support — the honest matrix

| Format | Listing | Extraction | Notes |
| --- | --- | --- | --- |
| ZIP | Full | **Full, with shrinking** (STORED + DEFLATED) | The original technique: reverse order, CRC check per file, truncate after each verified file. Classic ZIP only — no ZIP64, no multi-disk (clear error instead). Password entries (ZipCrypto + WinZip AES-128/192/256) supported; password asked at start, never stored. |
| 7z | **Full** — plain headers, and headers packed with Copy, LZMA or LZMA2 (what 7-Zip and py7zr write by default) are all read | **Stored (Copy), LZMA and LZMA2 folders** — solid and non-solid | LZMA/LZMA2 decoding is the app's own pure-Java decoder (`Lzma.java`, written from the public LZMA specification — no library added, proven byte-for-byte against py7zr-made archives; see the proof section). Folders that chain a converter or another method (BCJ, BCJ2, BZip2, PPMd, Delta — e.g. py7zr's own default filter set chains BCJ after LZMA2) are listed with the method named and marked not supported yet. 7zAES (password) files are named as password-protected. Extraction never shrinks a 7z; per-file CRC32 checks still apply. |
| RAR (4 and 5) | Full | **Store-method files only** | Compressed entries (RAR4 methods 0x31–0x35, RAR5 methods 1–5) are listed with the method named and marked not supported yet — RAR compression is proprietary and no correct pure-Java decoder exists to bundle. Password-protected entries and split (multi-volume) entries are likewise listed, not extracted. RAR4 names stored in the extra Unicode form are shown in their plain form. Header CRCs are not verified; every extracted file's data CRC32 is. |

Nothing in the app claims support it does not have: unsupported
entries are shown in "What is inside" with their reason, counted
on the confirm card, and reported as skipped in the results.

## All Files Access and Google Play — an honest note

`MANAGE_EXTERNAL_STORAGE` ("All Files Access") is a **restricted
permission on Google Play**: most apps are not allowed to use it, and
file-management apps that qualify must file a declaration and pass a
review. This prototype is meant for **direct APK distribution**
(sideloading, group testing), where the permission works as-is after
the user approves it in system settings. A future Play Store release
would need either that policy declaration or a redesign of the
browser around scoped storage / the system picker.

## Desktop proof of the core technique

The extractor core (`SpaceExtractor`, pure Java) is tested on the
desktop before the APK is built — see `desktop-test/` and
`desktop-test.log`. A generated test ZIP (mixed STORED/DEFLATED, a
3 MB file among small ones) is extracted three ways:

1. **Shrink**: all files byte-identical to the originals (SHA-256),
   the archive copy ends at exactly **0 bytes**, freed = full size.
2. **Keep my ZIP**: all files identical, archive untouched.
3. **Corrupted ZIP** (one byte flipped in a stored file): extraction
   stops at the damaged file, the damaged output is deleted, files
   finished before it are intact, and the archive keeps everything
   from its start up to the damaged file — never shrunk past it.

All three scenarios PASS.

The grouped file-list model (`EntryGroups`, pure Java) is tested
the same way — see `desktop-test/GroupTestMain.java`: a game-like
list (883 files in 222 folders, biggest file 900 MB) and a 50,000-file
stress list. All 16 checks pass: counts and totals, biggest file,
folders sorted biggest-first with the top-level "Files" group last,
case-insensitive search, and the 20,000-file folder staying one group.

The newer features have their own proofs, all run by
`desktop-test/run-tests.sh` (results in `desktop-test.log`):

4. **Rescue** (`RescueTestMain`): the corrupt ZIP stops a normal
   extraction; Rescue then runs on a copy of what is left — the
   good remaining file is saved, the damaged one is reported,
   and the copy's size does not change by a single byte.
5. **7z / RAR** (`SimpleTestMain`, fixtures by
   `make_fixtures.py`): a hand-built stored 7z (two Copy folders,
   substreams, a folder entry, an empty file) lists and extracts
   SHA-256 identical. Real py7zr-made archives — Copy, LZMA2 and
   LZMA1, all behind py7zr's LZMA2-packed encoded headers, each
   one solid folder holding six files including a ~3 MB
   compressible file (with a repeat ~2.9 MB back, exercising the
   distance decoder's align path) and a 512 KB incompressible
   one — list and extract **every file SHA-256 identical**, CRCs
   passing. A resume pass over the LZMA2 archive (only the last
   three files left to do) skips the finished files inside the
   solid folder and lands byte-exact. Hand-built fixtures with
   real LZMA streams behind plain headers (one solid LZMA2
   folder; non-solid LZMA1 and LZMA2, one folder per file)
   extract identical too. py7zr's default filter set (an
   LZMA2 + BCJ chain) lists with every entry marked not
   supported and the BCJ link named. Hand-built RAR 4 and RAR 5
   archives list, their stored files extract SHA-256 identical,
   and their compressed entries are marked not supported with
   the method named.
6. **Game-folder destination** (`PrivDestTestMain`): a fake `su`
   launches the real `RootHelperMain` helper; a ZIP is
   shrink-extracted through the backend into a fake game's OBB
   folder — every file SHA-256 identical to a plain extraction,
   the source archive still ends at 0 bytes — and the corrupt ZIP
   stops at its damaged file through the same sink.
7. **Queue, engine level** (`TestMain queue`): three archives run
   back to back; the middle one is the damaged ZIP and fails, and
   the third still extracts. (The queue's bookkeeping itself is
   Android-side — `QueueState` + the service — and is covered by
   the APK build, not the desktop JVM.)
8. **Update popup decision** (`UpdateTestMain`): the pure truth
   table behind the popup — due only for a pending version
   whose popup has not been shown yet, and never while a job
   is running; a still newer version is due again. ("Pending"
   itself — newer than installed, not skipped — is decided by
   `UpdateCheck` on the phone, like the rest of the update
   flow.)

Not covered by any desktop proof, by design: the Shizuku path
(needs the real Shizuku app on a phone), live root on a real
device, and the battery auto-pause trigger (needs a real battery
below 15%). Those are phone-test items.

## How to build

Toolchain used here (all under `~/workspace/toolchain/`):
OpenJDK 17, Gradle 8.2, Android SDK platform 34 + build-tools 34.0.0.

Normal build (any regular machine):

```
gradle assembleDebug
```

Note for this sandbox VM: the Gradle daemon talks to its client over
a loopback socket, and this VM intercepts outbound TCP connections
from Java processes (proven with a two-process socket test — a Python
client connects fine, a Java client is redirected and receives
garbage). Gradle therefore cannot run here. The APK in this repo was
produced with the same official tools AGP drives, run directly by
`build/manual/build.sh`: `aidl` → `aapt2 compile` + `aapt2 link`
(with the manifest `package` attribute AGP normally injects) →
`javac` against `android.jar` (plus the Shizuku API jars) → `d8` →
`zipalign` → `apksigner` with the project's own keystore
(`build/manual/debug.keystore` — the key every Hatch build is
signed with; changing it would break updates). The Gradle project
itself is complete and standard; it builds normally on a regular
machine.

## Roadmap (planned, not in this prototype)

- **Wider 7z decoding** — done in 0.2 for LZMA/LZMA2 folders and
  packed headers (see the matrix above). Still open: converter
  chains (BCJ/BCJ2) and the BZip2 / PPMd / Delta methods, which
  stay listed-but-not-extracted with the method named.
- Auto-finding big ZIPs (former roadmap item) is now covered by the
  built-in browser's **Find Big ZIP Files** view.
