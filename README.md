# SxS Overlay

A floating bubble for **Sword x Staff** on Android. Tap it in game to open [SxS Tools](https://sxs.lmthings.com/)
(Loadouts, Level Timer, Cart Upgrade Timer and the rest) in a panel over the game, without leaving it. The panel's
header has buttons for the three used most: Loadouts, Level and Cart (0.4.2). The timers bar and the Follow along
strip start below the camera cut-out, so a camera hole at the top of the screen doesn't cover them (0.4.2).

Unofficial fan tool by LM Things. Not made by or affiliated with the game's developers.

**[Download the latest APK](https://github.com/Lillymara/sxs-overlay/releases/latest)**

## What it does

- **Bubble** that sits where the game draws nothing: on phones, in the empty strip along the top of the screen; on the
  Galaxy Fold (open), on the right edge. Both spots were checked against screenshots of the game's main screens
  (Character, Bed, Cart, Item, Season, events), so the bubble never covers numbers or buttons. Drag it anywhere; drag
  it to the ✕ at the bottom to close it.
- **Panel** showing sxs.lmthings.com. It opens between the game's header and its bottom bar, so your currencies, Back
  and the tabs stay usable. Drag the panel's top bar to move it.
- **Follow along** (0.4.0): on a loadout in the Loadouts page, *Follow along in game* shrinks the panel to a strip
  across the top of the screen, over the game's name and power bar, and shows one slot at a time (which technique or
  charm, which column and which tab), so you can put the loadout together on the game's Skill screen without closing
  the panel. ⤢ brings the full panel back.
- **Timers bar** (0.4.0): *Keep timers on screen* on the Level Timer or the Cart Upgrade Timer shrinks the panel to a
  slim bar with your level-up and Cart upgrade countdowns. Drag its ⠿ handle up or down to wherever it covers nothing
  you need; it stays there. ↻ reads the game screen behind it and updates the timer that screen feeds.
- **Reminders and badge** (0.4.0): the Calendar can set a reminder before every daily reset that repeats each day,
  and a dot appears on the bubble when an alarm has rung, until you next open the panel.
- **Update note** (0.4.0): the app tells the site its version, so the panel shows a note when a newer release is out.
- **Sleepy bubble** (0.4.1): the bubble is a face with its eyes closed. Its eyes open when an alarm has rung or a newer
  version is out (checked at most every 12 hours), until you next open the panel. The bubble's red dot is gone.
- **Fill from screenshots**: the Level Timer and Season Planner can read your game screens.
  - *Choose screenshots* opens your phone's photo picker.
  - *Read the game screen* (only in this app) reads the screen behind the panel directly, so you don't need to save
    screenshots. The panel hides for a moment while it reads.
  - **Faster loadout reading** (0.4.4): on the Loadouts page and Follow along's ↻, the app reads the Skill screen's
    words with Android's own text reader (Google's ML Kit, part of Google Play services) and sends them with the
    picture. That finds the Skill screen's tabs in a fraction of a second instead of the page's slower reader; the
    skill icons are still matched by the page. Without Google Play services the page reads the screen as before. Don't
    want Google's reader? Untick *Use Android's faster text reader (Google)* under *Read the game screen* on the
    Loadouts page: the app then never runs it, and the page reads the screen itself.
- **Alarms**: the Cart Upgrade Timer and the Level Timer can set a phone alarm (for when you'll have the materials for
  your next Cart upgrade, or reach your next level). It rings as a notification even when the bubble is stopped or the
  phone is asleep, and tapping it opens the game. Alarms survive a restart. Pick from 8 sounds: six made for this app
  (synthesised by [`tools/make-sounds.py`](tools/make-sounds.py), no outside sound files), your phone's notification
  sound, or your phone's alarm sound, which rings even on silent.

## What 0.4.0 looks like

Previews made from real game screenshots and the site's real screens (not yet captured on a phone running 0.4.0).

<p>
<img src="docs/screens/0.4.0-1-follow-along.jpg" alt="Follow along: the panel as a strip at the top of the game's Skill screen, showing one slot at a time" width="240">
<img src="docs/screens/0.4.0-3-timers-bar.jpg" alt="Timers bar: level-up and Cart countdowns in a slim bar over the Cart" width="240">
<img src="docs/screens/0.4.0-4-reminders.jpg" alt="Reset reminders on the Calendar, in the panel" width="240">
</p>
<p>
<img src="docs/screens/0.4.0-2-read-loadout.jpg" alt="Reading a loadout: the game's Skill screen fills in the site's loadout" width="480">
<img src="docs/screens/0.4.0-5-update-and-dot.jpg" alt="The update note in the panel and the ready dot on the bubble" width="240">
</p>

## Install

1. Download `SxS-Overlay-x.y.z.apk` from [Releases](https://github.com/Lillymara/sxs-overlay/releases/latest) on your phone
   and open it. Android asks you to allow installs from your browser or Files app; that's normal for apps from outside
   the Play Store.
2. Open **SxS Overlay**, tap **Allow display over other apps**, and turn it on.
3. Tap **Start bubble**, then open Sword x Staff.

Android 8 or newer. Updates install over the previous version.

## Is it safe?

You don't have to take our word for it. Here's how to check.

### VirusTotal scan

The 0.4.0 APK was scanned by [VirusTotal](https://www.virustotal.com/), which runs it through
dozens of antivirus engines.

| | |
|---|---|
| Result | **No security vendor flagged it as malicious: 0 of 66 engines** (6 more gave no verdict: they don't handle this file type) |
| Full report | [virustotal.com/gui/file/5be10580…497b](https://www.virustotal.com/gui/file/5be10580764be704350f1fdd1a5a8ac7675c91d75106a1cb0e42e2aa5581497b/detection) |
| Scanned | 29 November 2026 |

<img src="docs/virustotal-0.4.0.jpg" alt="VirusTotal report for SxS Overlay 0.4.0: no security vendors flagged this file as malicious" width="320">

Earlier releases: [0.3.0](https://www.virustotal.com/gui/file/b4b30e6124f639c0024e43cb3b96d4a6455073a7ced246b9516364e5adc7ea17/detection) (0 of 66 engines, 29 November 2026),
[0.2.1](https://www.virustotal.com/gui/file/7ac0ba2137fcc934e09e63cabc56637082d5420e4a9fb906c342c662dfeae9e4/detection)
(scanned 29 November 2026) and
[0.2.0](https://www.virustotal.com/gui/file/13bc7684c8c9efb156f4d55b510abea4530dff2bdc2987d1e64c636cf18b2131/detection)
(0 of 65 engines, 23 November 2026).

Each release's notes link its own VirusTotal report and give its SHA-256 fingerprint.

### Built on GitHub, from this code

From 0.4.8, release APKs are built by GitHub from the public code (the [Release APK](.github/workflows/release.yml)
workflow), not on anyone's PC. GitHub signs a record of which code and build made each APK. To check yours, install
the [GitHub CLI](https://cli.github.com/) and run:

```
gh attestation verify SxS-Overlay-0.4.8.apk --repo Lillymara/sxs-overlay
```

It names the exact commit the APK was built from. If anyone changed the file, it fails.

### Check that your download is the scanned file

The report above is for one exact file. Its SHA-256 fingerprint is:

```
5be10580764be704350f1fdd1a5a8ac7675c91d75106a1cb0e42e2aa5581497b
```

To check your copy, upload it to [virustotal.com](https://www.virustotal.com/gui/home/upload). If it's the same file,
VirusTotal opens the same report. On a computer you can also run `sha256sum SxS-Overlay-0.4.0.apk` (Linux),
`shasum -a 256 SxS-Overlay-0.4.0.apk` (Mac) or `certutil -hashfile SxS-Overlay-0.4.0.apk SHA256` (Windows).

Every release is signed with the same key. Its certificate SHA-256 is
`3d72ba387a5b2bbc5a715846a78f7e692d24765c7e24c92357535ce69bc724f7`. Android refuses to install an update signed with
any other key over this app.

### What it can access, and why

| Permission | Why |
|---|---|
| Display over other apps | To show the bubble and panel over the game. You turn this on yourself. |
| Internet | To load sxs.lmthings.com in the panel. |
| Foreground service and notifications | Android requires an "is running" notification to keep the bubble alive. Its Stop button closes the bubble. Alarms you set show as notifications too. |
| Alarms and reminders, run at startup | So an alarm you set on the site rings on time, and is set again after the phone restarts. |
| See the apps on your home screen | Only to find Sword x Staff by its name, so tapping an alarm opens the game. Nothing about your apps is stored or sent anywhere. |
| Screen capture (asked only when you tap *Read the game screen*) | To read the game screen. Android asks first, every bubble session, and shows a screen-sharing indicator while it's on. |
| Network state (added by Google's text reader, 0.4.4) | Google Play services' text reader uses it to send its usage statistics only when you're online. The app itself doesn't use it. |

It does **not** ask for contacts, location, microphone, camera, storage, accessibility, or your game account. Photos
you pick are only those you choose in Android's photo picker.

**Your screenshots stay on your phone.** Screens are read on your phone by the web page's built-in text reader and,
for the Skill screen (0.4.4), by Android's text reader (Google's ML Kit in Google Play services), which also runs on
the phone. They aren't uploaded anywhere. ML Kit does send Google usage statistics (like your device model, the app's
name and version, and how long reading took), never the picture or its text. You can turn it off on the Loadouts
page (see *Faster loadout reading* above). The panel only loads sxs.lmthings.com; other links open in your normal browser.

### Read or build the code yourself

It's all here, under the [MIT licence](LICENSE): about 2,000 lines of plain Java. Its one library (0.4.4) is Google's ML Kit text recognition, through
Google Play services, for reading the Skill screen; everything else is plain Android. The interesting parts are
[`OverlayService.java`](app/src/main/java/com/lmthings/sxsoverlay/OverlayService.java) (bubble, panel, screen reading)
and the [manifest](app/src/main/AndroidManifest.xml) (every permission it asks for).

To build it, install JDK 17+ and the Android SDK (platform 35, build tools 35.0.0), then run `gradle assembleRelease`
with Gradle 8.9. That builds two versions:

- `app/build/outputs/apk/full/release/`: the normal app.
- `app/build/outputs/apk/foss/release/`: the same app with no Google code at all (no ML Kit). The page reads the
  Skill screen itself, a little slower, and the app doesn't check GitHub for updates. Each release has it as
  `SxS-Overlay-x.y.z-foss.apk`, and it installs over the normal app (and back).

`gradle assembleFullRelease` or `gradle assembleFossRelease` builds just one. A build from source is signed with *your*
key, so it won't match the fingerprints above and can't update the released app.

## Making a release

Bump `versionCode` and `versionName` in `app/build.gradle`, commit, then push a tag like `v0.4.8`. The Release APK
workflow builds and signs the APK, checks it's signed with the release key, and makes a draft release with its
fingerprints. Write *What's new*, upload the APK to VirusTotal, then publish the draft.

The workflow needs the signing key once, as the `SIGNING_KEYSTORE_B64` repository secret. Set it yourself; never
paste it anywhere else:

```
base64 -w0 ~/.android/debug.keystore | gh secret set SIGNING_KEYSTORE_B64 --repo Lillymara/sxs-overlay
```
