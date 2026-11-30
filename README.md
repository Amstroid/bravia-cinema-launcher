# Cinema: a home screen for the Sony BRAVIA

A custom Android TV launcher for the BRAVIA 4K UR3 (Android TV 10), built from mockup A "Cinema":

- **Continue watching** from your Plex server (or from Netflix, or a row for each), with the focused show's artwork filling the screen
- **Following**: the series you follow from the TV guide, as one of those rows: each one's latest episode, opening its page in VTM GO, VRT MAX or Play
- **Your media apps in two rows of seven** (more rows scroll down; one row that scrolls sideways when there are two Continue watching rows): Plex, Netflix, YouTube, Disney+, TV Vlaanderen, VTM GO, VRT MAX, Play, Telenet TV, DAZN, Apple TV, Red Bull TV, YouTube Music and Live TV.
  The focused app fills the screen with its own artwork: what you were last watching in it, or the top of the rows
  it publishes for the TV home screen. Plex shows what you'd resume. Apps that publish no artwork (YouTube, DAZN,
  VRT MAX, Play, YouTube Music) show their own banner, large and dimmed, on a wall of its background colour.
  An app you installed whose tile banner is only a logo on a see-through or plain grey background (SmartTube's is) gets a plain
  white tile instead (black behind a light logo), with its icon if the banner was grey, so it matches the others.
  With SmartTube and YouTube both installed, SmartTube takes YouTube's place in the home row, on a tile made from
  YouTube's own banner with a small "smart" under the logo. Without SmartTube, YouTube is back in its place.
  YouTube itself can be put on the row next to it (the pencil, or hold OK on it in All apps).
- **Inputs, All apps, Edit the home row and Settings** in the top bar, so nothing from the old home screen is out of reach

## Using it

| Remote | What happens |
|---|---|
| OK on a Continue watching tile | Resumes it in Plex |
| OK on an app | Opens the app |
| Hold OK on an app | Move it, remove it from the home screen, or **Assign a remote button** to it (see below) |
| Hold OK on Netflix or Plex | Also: **Use for Continue watching**, to fill that row from Netflix instead of Plex, or back (Plex is the default) |
| | Or **Add a second Continue watching row**: Plex and Netflix each get a row (slightly smaller tiles), and the apps move into one row that scrolls sideways. **Remove its Continue watching row** goes back to one; **Show its row on top** swaps them |
| Move | The app lifts (larger, orange ring); the arrows carry it through the grid, OK puts it down, Back cancels |
| TV guide (top right) | The guide for the Flemish channels and the Pro League (see below) |
| Guide button on the remote | Opens the guide anywhere, and closes it again (once switched on, see below) |
| Program +/− on the remote | While watching a channel opened from the guide: the next or previous channel |
| All apps (top right) | Every app; hold OK on one to add it to the row or remove it |
| Pencil (top right) | Edit the home row: every installed app, those on the row first with an orange tick, the others dimmed. OK on an app puts it on the row (at the end) or takes it off; Back when done |
| Home or Back | Back to the start of Continue watching |
| Google Play button on the remote | Opens Plex, until you assign it to another app (once switched on, see below) |
| A button you assigned | Opens its app |
| Hold OK on a programme in the guide | **Follow this series** (or stop): its latest episode shows up in the Following row (see below) |
| OK on a Following card | Opens the series' page in VTM GO, VRT MAX or Play, its continue button selected |
| Hold OK on a Following card | **Seen** hides it until the next episode; or stop following the series |
| Hold OK on the guide button (top bar) | Also: **Add the Following row**, move it on top, or remove it |

The first time, the Continue watching row shows **Link Plex**. Press OK and enter the 4-character code at
**plex.tv/link** on your phone or computer. The TV never sees your Plex password; the token it gets back
stays in the launcher's private storage on the TV.

Apps you install later join the row automatically, unless they're utilities (store, help, timers…).

## Install and make it the home screen

Download the newest `cinema-launcher-<version>.apk` from the [Releases page](https://github.com/PieterLingier/bravia-cinema-launcher/releases)
(or build it, see below). Switch on developer mode on the TV (Settings > Device Preferences > About, press OK on
"Build" seven times) and USB or network debugging in Developer options, connect with `adb connect <TV-IP>:5555`, then:

```powershell
adb install -r cinema-launcher-1.15.apk
```

A newer version installs the same way, over the old one; your Plex link and app order stay.

Let Cinema send Plex the episode link while Plex is on screen. Android files this under "display over other apps",
but Cinema never draws over other apps:

```powershell
adb shell appops set local.cinema.launcher SYSTEM_ALERT_WINDOW allow
```

Let Cinema read the artwork other apps publish for the TV home screen (their Watch Next items and rows), for the
app backdrops and for Continue watching from Netflix. Android calls this "read TV listings"; without it, every app
gets its banner backdrop instead:

```powershell
adb shell pm grant local.cinema.launcher android.permission.READ_TV_LISTINGS
```

Android TV gives the Home button to Google's home screen for as long as it's enabled: its Home entry outranks any
downloaded launcher, so the "default home app" setting is ignored. Disable it and Cinema takes over:

```powershell
adb shell pm disable-user --user 0 com.google.android.tvlauncher
```

Google's home screen stays installed. Without it you lose its Home/Shop/Apps tabs, its sponsored and recommendation
rows and its notification panel; voice search, the Assistant, Sony's settings and every app keep working.

## TV guide

The guide button in the top bar, or the remote's Guide button, opens a programme guide for VRT 1, VRT Canvas, VTM,
VTM 2, Play, DAZN JPL 1 and 2 (the Jupiler Pro League, only when the DAZN app is installed), VTM 3, VTM 4, Ketnet,
Ketnet Junior, Play Fictie, Play Actie, Play Crime, Play Reality, VTM Gold and VTM Xmas: two and a half hours across the screen, with a line at the current time.

- **Up/Down** change channel, **Left/Right** step through its programmes (and further in time), **Channel +/−** jump a
  screen of channels. The programme in focus is shown large on top.
- **A week back and a week ahead**, any time of day: **⏪ ⏩** (or ⏮ ⏭) jump a day, **⏯** back to now. The heading says
  which day you're on, and the time axis shows the day at midnight. The guide is loaded in 6-hour pieces as you browse
  ("Loading the guide…" until a piece is in).
- Programmes of a series you follow have an orange dot, also next week; hold OK on any programme, also a future one,
  to follow its series.
- **OK** opens that channel's livestream in the broadcaster's app: **VRT MAX**, **VTM GO** or **Play**, which have to be
  installed (and signed in, where the app asks for it). Without the app, the link opens in the browser.
- **Program +/−** while you watch a channel opened from the guide: the next or previous channel in the guide's order
  opens (in its own app), with its name and current programme shown briefly. This stops once you go back to Cinema or
  press a button that leaves the app (Netflix, Input, the mic...); Program +/− then do what they did before. Needs
  Cinema's accessibility service (see below), which for this also notes which app a window belongs to for VRT MAX,
  VTM GO, Play and DAZN: VTM GO, when already running, restarts itself on a link and can drop behind the previous
  screen, and Cinema then brings it back.
- **Pro League:** the two DAZN rows show each match with its teams. DAZN has no links to its channels, so OK opens
  the **DAZN** app on its Jupiler Pro League page, where the live match is on top: press **Kijk nu** there.
- The Guide button works through Cinema's accessibility service (see below). To use another button for the guide,
  hold OK on the guide button in the top bar and pick **Assign a remote button**.
- The programmes come from Telenet's online TV guide, which needs no account; it covers from 6 hours back to about
  18 hours ahead. It isn't an official interface, so it may stop working one day; the channels still open then.
  Ketnet Junior isn't in it.

The channel list and its order are in `Channels.kt`.

## Following series

Hold OK on a programme in the guide and pick **Follow this series**. The first series you follow adds a
**Following** row to the home screen, below Continue watching (when two rows are already there, hold OK on the guide
button in the top bar to put it in place of the second one).

- One card per series: its latest episode, on Telenet's still of it, with season and episode (S2 · E5), channel and
  day. It stays until you mark it seen or a newer episode airs.
- **OK opens the series' page in its app** (VTM GO, VRT MAX or Play), where the app's own "continue" button
  ("Kijk verder", "KIJK") is already selected: one more OK and you're back where you were. Cinema can't show
  that progress itself: these apps don't share it with Android (no Watch Next, unlike Netflix or Plex). VTM GO's link
  to a series comes from its own rows on the TV home screen (remembered once seen); without one, VTM GO opens at its
  start. Play and VRT MAX take the series' web address.
- **VTM GO keeps it up to date by itself:** VTM GO says what it plays in its media session (the series, the episode
  and where it is), so Cinema sees it. Stop partway and the card shows that episode with its progress bar and time
  left, as Plex does; watch it to the end and it counts as seen. Play has no media session, so for Play series (and
  VRT MAX, unless it has one) hold OK on a card for **Seen** (hidden until the next episode). That menu also stops
  following.
- This needs Cinema's "notification access", which Android requires to see other apps' media sessions (Cinema
  reads no notifications). Switch it on once:

  ```
  adb shell cmd notification allow_listener local.cinema.launcher/local.cinema.launcher.SessionWatch
  ```
- **Reruns stay out:** an airing counts when Telenet's guide marks it as a premiere. For a series Telenet never marks
  premieres for, an episode number higher than any seen so far counts instead.
- Same source as the guide (Telenet's online guide), which keeps at least the past week: Cinema searches that week once,
  then only what aired since, at most every half hour, so episodes that aired while the TV was off for a few days still
  show up. Only the guide's channels are searched, so a series of the same name on a Dutch channel doesn't count.
- Only what is broadcast: a series that's only on streaming (VTM GO exclusives, Streamz) never shows up.

## Remote buttons that open an app

Cinema's accessibility service sees the remote's buttons before the TV's own software does, so a button can open an
app of your choice instead of what it did before:

- **Assign one:** hold OK on an app in the home row, pick **Assign a remote button**, and press the button. Any button
  works except the arrows, OK, Back, Home, volume and power, which keep their own job. A button opens one app; assigning
  it again moves it to the new app. An app can have several buttons.
- **Take one back:** hold OK on the app and pick **Remove the button "…"**. The button then does what it did before.
- **Out of the box,** the Google Play button opens Plex. On this BRAVIA it sends key code 195 (`KEYCODE_BUTTON_8`),
  which Sony's software turns into "open Google TV". The Guide button (`KEYCODE_GUIDE`) opens Cinema's TV guide.
- **The TV guide** can have buttons too: hold OK on the guide button in the top bar.

Some buttons may never reach the service, if the TV handles them before Android passes keys on. Then pressing it while
Cinema asks for a button does nothing.

Every other key passes through unchanged, and the service reads nothing from the screen. It also notices when Plex has
finished loading (from the type of Plex's window events only), so a resume link goes out as soon as Plex can take it.

Switch it on with the remote: **Settings > Device Preferences > Accessibility > Cinema: remote buttons**, then confirm
Android's warning. Switch it off there to get the original behaviour back.

## Keeping Google's home screen (Google TV)

On Google TV, Google's home screen (`com.google.android.apps.tv.launcherx`) also runs the settings panel, so
disabling it can break the remote's Settings button. Instead, leave it on and switch on Cinema's accessibility
service (above). While another app is the default home screen, the service:

- makes **Home open Cinema**;
- **opens Cinema at start-up**: when the TV starts or wakes from standby, Android shows its own home screen
  without any button press. For the first minute after that, until you press a button on the remote, the service
  replaces it by Cinema as soon as it appears. After your first button press it stops, so whatever you open on
  purpose (such as Google TV's settings panel) stays. Google's home screen may show for a moment first (longer
  after a cold start, while Android starts Cinema's service). The service
  only notices which app a window belongs to.

When Cinema is the home screen itself, as after the `pm disable-user` step, the service leaves both alone.

Holding Home then no longer reaches Google's home screen. Untested on Google TV so far, including the start-up switch; the rest of Cinema should
work there, but Inputs needs a TV with inputs, and the Google Play button may not exist on that remote (assign another button
instead). On
Android 13 and newer the accessibility switch can be greyed out for apps installed outside the Play Store: allow it
under the app's info ("Allow restricted settings"), or switch it on over adb (this replaces the list of enabled
accessibility services, so only use it when no others are on):

```powershell
adb shell settings put secure enabled_accessibility_services local.cinema.launcher/local.cinema.launcher.ButtonService
```

## Go back to the Google home screen

```powershell
adb shell pm enable com.google.android.tvlauncher
```

To remove Cinema completely, go back first, then run `adb uninstall local.cinema.launcher`.

## Build

Needs JDK 17 and the Android SDK with platform 35 and build-tools 35.0.0. Set `JAVA_HOME` and `ANDROID_HOME`, then:

```powershell
.\gradlew.bat assembleRelease
```

The APK lands in `build\outputs\apk\release\`. On Windows, a deeply nested folder can exceed the path limit;
`-Pcinema.buildDir=C:\some\short\path` moves the build output.

Release builds are signed with the building PC's debug key. A build from another PC can't update the installed
app in place: uninstall it first.

## How it works

| File | Role |
|---|---|
| `src/main/kotlin/HomeActivity.kt` | The home screen: hero, both rows, top bar, backdrop and app-colour glow |
| `src/main/kotlin/TvArt.kt` | What apps publish for the TV home screen: artwork for their backdrops, and Netflix's Watch Next for Continue watching |
| `src/main/kotlin/BannerArt.kt` | The banner backdrop for apps that publish no artwork |
| `src/main/kotlin/Plex.kt` | Plex sign-in (plex.tv/link code), server discovery, Continue watching, resized artwork |
| `src/main/kotlin/Apps.kt` | Which apps are in the row and in what order; launching apps |
| `src/main/kotlin/Rows.kt` | The tiles of both rows and the focus zoom |
| `src/main/kotlin/PlexLinkActivity.kt` | The "enter this code at plex.tv/link" screen |
| `src/main/kotlin/AllAppsActivity.kt` | The All apps grid, and editing the home row (the pencil) |
| `src/main/kotlin/ButtonService.kt` | Assigned remote buttons → their app, and Home → Cinema when it isn't the home app (accessibility key filter) |
| `src/main/kotlin/SmartTube.kt` | SmartTube in YouTube's place: which packages, and its YouTube-with-"smart" tile |
| `src/main/kotlin/RemoteButtons.kt` | Which buttons can be assigned, the defaults (Google Play → Plex, Guide → TV guide), and button names |
| `src/main/kotlin/GuideActivity.kt` | The TV guide screen: the programme in focus on top, the grid below |
| `src/main/kotlin/GuideView.kt` | The guide grid: channels, programmes on a time axis, the now line, D-pad navigation |
| `src/main/kotlin/TvGuide.kt` | Loads the programmes from Telenet's online guide |
| `src/main/kotlin/SessionWatch.kt` | Follows what VTM GO plays (its media session), for progress and "seen" in the Following row |
| `src/main/kotlin/Episodes.kt` | Followed series, their latest episode and their page in the broadcaster's app, for the Following row |
| `src/main/kotlin/Channels.kt` | The guide's channels, their guide ids and livestream links, and opening them in VRT MAX, VTM GO, Play or DAZN |
| `src/main/kotlin/PlexWatch.kt` | Tells when Plex is ready for a resume link, from Plex's accessibility events |

- **Finding the server:** the launcher asks plex.tv for your servers and uses the first address that answers from
  the TV: home network over HTTPS, then plain HTTP, then remote, then Plex's relay. It remembers the one that worked
  and looks again when it stops answering.
- **Continue watching:** `/hubs/continueWatching/items` on the server, falling back to older endpoints and finally
  `/library/onDeck`. It refreshes every time you come back to the home screen.
- **Continue watching from Netflix:** Netflix has no public API, and on this TV it publishes no Android "Watch Next"
  items either. But its row for the TV home screen starts with the titles you're watching, each described as
  "Continue watching <episode>". With "read TV listings" Cinema shows those (and any Watch Next items, should Netflix
  add them). OK sends Netflix's own link, which resumes the episode where you stopped. Netflix shares no episode
  number or progress, so the tiles show Netflix's own artwork (with its progress bar) and the hero the episode name.
  Without the permission the row says so. Netflix's line is in English; with Netflix in another language the row stays
  empty.
- **App backdrops:** apps keep publishing artwork for the TV home screen (Watch Next items and their rows, or
  "channels") to Android's TV provider, even with Google's home screen off. With "read TV listings" Cinema may read
  it. For the focused app it shows the newest Watch Next item, otherwise the top of the rows Google's home screen
  showed, then the app's other rows. Only landscape images are used, since a portrait poster would crop badly. The
  list refreshes every time you come back to the home screen. Without artwork (or when it won't load), Cinema draws
  the app's banner at the highest density the app ships, right of the title, on its edge colour; bright banners are
  dimmed so the text stays readable and a dark room stays dark. The colour glow is left for apps without a banner.
- **Opening an item:** OK opens Plex normally, waits until Plex is ready, then sends Plex's own link format (found inside the Plex app),
  `plex://watch/video?uri=server://<server>/com.plexapp.plugins.library/library/metadata/<id>&offset=<seconds>`, once.
  The offset makes Plex resume where you stopped. Only if the server reports nothing playing 25 s later does it send
  the link a second time. Measured on this TV: a Plex that is *started* by a link ignores links for minutes; a Plex
  started from scratch shows "Can't reach server" for a link at 6 s and plays it cleanly at 9 s; and playback then
  takes 5 to 17 s to start, during which a new link restarts it with an "Item not known" error.
  "Ready" comes from Plex's accessibility events, seen by Cinema's accessibility service (event type and class name
  only): from scratch, Plex is ready when its home list first changes, once your server's data arrives (7 to 11 s);
  when it was already running, focus lands within a split second of its window appearing. Without the service
  Cinema waits a fixed 9 s. See `PlexWatch.kt`.

Cinema is released under the MIT License, see `LICENSE`. Space Grotesk font: SIL Open Font License, see
`licenses/SpaceGrotesk-OFL.txt`. The settings icon is adapted from
Feather Icons (MIT).
