<div align="center">

<img src="desktop/src/main/resources/icon.png" alt="Echo" width="96" />

# Echo

English | [Русский](README.ru.md)

**A black-and-white music player for Windows: YouTube search, My wave, mixes, lyrics, and an Island on top of all windows.**

[![Release](https://img.shields.io/github/v/release/TomiRoba/echo-desktop?style=flat-square&labelColor=0b0b0b&color=f2f2f2&label=release)](https://github.com/TomiRoba/echo-desktop/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/TomiRoba/echo-desktop/total?style=flat-square&labelColor=0b0b0b&color=f2f2f2&label=downloads)](https://github.com/TomiRoba/echo-desktop/releases)
[![Platform](https://img.shields.io/badge/platform-Windows%2010%20%C2%B7%2011-f2f2f2?style=flat-square&labelColor=0b0b0b&logo=windows&logoColor=white)](https://github.com/TomiRoba/echo-desktop/releases/latest)
[![Android](https://img.shields.io/badge/Android-echo--player-f2f2f2?style=flat-square&labelColor=0b0b0b&logo=android&logoColor=white)](https://github.com/TomiRoba/echo-player)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose%20Desktop-f2f2f2?style=flat-square&labelColor=0b0b0b&logo=kotlin&logoColor=white)](#how-it-works)
[![License](https://img.shields.io/github/license/TomiRoba/echo-desktop?style=flat-square&labelColor=0b0b0b&color=f2f2f2&label=license)](LICENSE)
[![Telegram](https://img.shields.io/badge/Telegram-%40TomiRoba-f2f2f2?style=flat-square&labelColor=0b0b0b&logo=telegram&logoColor=white)](https://t.me/TomiRoba)

[Download](#download) • [How it looks](#how-it-looks) • [Features](#features) • [How it works](#how-it-works) • [For developers](#for-developers)

[![Watch the Echo film on YouTube](docs/film.jpg)](https://www.youtube.com/watch?v=cdc_V56UAKE)

**[Watch the film on YouTube](https://www.youtube.com/watch?v=cdc_V56UAKE)** (1:30) • [Short version](https://www.youtube.com/shorts/bb-odw6B-go) • [Echo for Android](https://www.youtube.com/watch?v=B_-e1d5Qdac) • [Channel](https://www.youtube.com/@GetEchoPlayer)

</div>

---

No ads, and an account is optional. The Android version lives in a separate repository, [echo-player](https://github.com/TomiRoba/echo-player).

## Download

**[Echo for Windows, latest version](https://github.com/TomiRoba/echo-desktop/releases/latest)**: download `Echo-….exe` and run it. There is nothing else to install: Java and VLC (which plays the sound) are already inside. If Windows says "Windows protected your PC" (the installer has no paid signature), click "More info" → "Run anyway".

Updates install over the old version: the installer closes a running Echo by itself, and your library, account and settings stay. If something breaks, just install it again. If Echo closes on startup, the reason is written to `%APPDATA%\Echo\crash.log` (you can attach it through "Report a problem").

## How it looks

Like the Android version: a black-and-white palette, covers in shades of gray, glass on the player and the queue, and Apple-like spring animations. The window opens at almost full screen, with sections on the left and the player at the bottom. Click the cover to open the full-screen player (to close it, use the arrow, press Esc or drag it down).

Keys: Space pauses, Ctrl+→/Ctrl+← go to the next and previous track, Ctrl+↑/Ctrl+↓ change the volume (so does the mouse wheel over the volume control, and the level is remembered), Esc closes the player or the queue. While you type in the search box, the keys belong to the text and don't affect the music. While you drag the time bar, the background blurs and the position you will land on is shown large in the middle.

The close button doesn't quit Echo but hides it in the tray: the music keeps playing and the media keys work. The tray icon menu has pause, next track and "Quit". Launching the shortcut again simply opens the Echo that is already running. The icon is the same as on Android and is drawn by `java tools/IconGen.java`.

The three bars on the current track move only while music is playing. On the "My wave" card, the Echo sign is a dot with arcs spreading from it. When music starts, the dot falls together with the arcs and an equalizer rises in its place; on pause they rise back. Bass is in the middle, treble toward the edges. The equalizer follows the real sound of the track: Echo analyzes the downloaded track by frequency in advance (a silent second VLC, a couple of seconds), so the bars hit the beat.

## Features

- Search: YouTube Music first, and regular YouTube if it is not available in your region. Clicking a track plays it, and the rest of the results become the queue.
- Player at the bottom of the window: pause, next/previous, seek, shuffle (⇄), repeat the queue or the track (↻). Playlists, favorites and mixes loop by default, and the repeat mode you choose is remembered.
- "Island", a mini player at the top of the screen, like Dynamic Island: while Echo is minimized or another window is in front, it stays as a black pill with the cover and sound bars, shows the title for a couple of seconds when a new track starts, and expands under the mouse with a seek bar and buttons. It doesn't take focus, you can drag it, and it hides when another app is full screen (a video or a game). You can turn it off in the settings.
- Themes: dark, light, like Windows, and seven with a colour of their own (Forest, Night, Aurora, Amber, Ocean, Latte, Sakura). Covers and the smoke behind the record take the colour of the theme. The colour themes have a living background: fireflies over a forest, stars, northern lights, sparks, waves, steam, petals. It rests while the window isn't in focus and can be turned off in the settings.
- An app icon for every theme: the window, the taskbar and the shortcuts change with it, or keep the one of nine you pick in settings.
- Lyrics: the "Lyrics" button in the full-screen player shows the words instead of the cover. The current line is highlighted and moves to the middle by itself, and clicking a line jumps to it. The lyrics line also appears in the expanded Island. Lyrics come from the open [LRCLIB](https://lrclib.net) database, and from NetEase Cloud Music for songs LRCLIB does not have. For "sped up" and "slowed" versions Echo finds the original, compares the two by sound and moves the lines to where they are sung, without the parts that were cut out.
- Two looks of the full-screen player: the cover, or vinyl. On vinyl a record spins at the left edge with a picture of its own for every theme (pines, star trails, a sailing boat, a branch in bloom), the track time is an arc around it that you can drag, the lyrics run on the right, and gray smoke drifts behind. Switch with the button in the top right corner of the player or in the settings.
- Sleep timer (the moon in the player): stops the music after 15, 30 or 60 minutes, fading out over the last seconds, or at the end of the track.
- Artist page: a large photo, popular songs, albums and singles. Open it by clicking the artist's name in the player, or with "Go to artist" in the track menu. The list of songs and albums comes from Deezer's public catalog (only the artist's name is sent), and the songs themselves are found on YouTube.
- Month in review (Profile → "Month in review"): how long you listened, which artists took the most time, and the songs of the month. It is counted on this computer and stays there; the last 13 months are kept.
- Playlist import by link from Spotify or Yandex Music: "+" on the side panel → "Import from link". Echo finds the same songs on YouTube Music and creates a playlist with the same name; songs it could not find are shown as a list. Without signing in, Spotify shows only the first 100 songs.
- Crossfade between tracks: 3, 6 or 10 seconds (Settings → Playback), off by default.
- Discord status: friends see that you are listening to Echo, with the title, artist, cover and time bar. The status disappears on pause. You can turn it off in the settings. Activity sharing must also be enabled in Discord's own activity privacy settings.
- Queue (☰ in the player): "Play next" and "Add to queue" in the track menu. In the queue you can jump to a track, remove it or clear everything.
- Search loads more results as you scroll and remembers recent queries.
- The last ~512 MB of what you listened to is cached, so replaying a track doesn't download it again.
- Media keys and headphone buttons work even when the window is minimized. The track and its cover are shown in the Windows media panel (above the volume control) and on the lock screen.
- If headphones disconnect, whether a wired pair is unplugged or Bluetooth drops, the music pauses instead of continuing through the speakers. When the same headphones reconnect, it resumes.
- Search suggests from the first letter: your own past queries, then YouTube Music suggestions. Arrow keys select, Enter searches.
- The mouse wheel over the track bar seeks 5 seconds per notch (up is forward), just as it changes the volume over the volume control.
- The mouse wheel scrolls every list smoothly, and the "My wave" queue loads more tracks when you reach the end.
- While the window is minimized or hidden in the tray, animations stop: the music plays and the processor rests.
- The side panel is a narrow strip of icons: "Wave", "Search", settings; below them favorites (a heart icon), the covers of all playlists and "+" for a new one; at the bottom, your avatar. Names appear on hover.
- "Your mixes" on the home screen: up to five daily mixes based on your favorite artists, with your tracks mixed with similar new ones and dotted halftone covers labeled MIX 1…5. They are rebuilt on every launch and once an hour, with different finds each time. An open mix doesn't change while you use it.
- Profile: an avatar (your own photo, a rounded square, sharp at any screen scale), a name, how many times you listened to music and who you play most. You also sign in here. With an account, the name and avatar are the same on all devices (the latest edit wins). On the first sign-in with GitHub, an empty profile takes its name and avatar from there, and you can change them as usual.
- Your own background: in the settings you can put any picture behind the app (it is dimmed so that text stays readable) and remove it.
- Settings are at the bottom of the side panel, under the icon with three faders: a short list of parts (appearance, player look, mini player, playback, hotkeys, problem report), each opening its own page with a live preview beside the controls. There you find the theme (dark, light or same as Windows); graphics ("Full", or "Light" without glass blur and with fewer frames; on slow computers, with up to 4 processor threads or less than 6 GB of memory, "Light" turns on by itself); language (Russian, English, Ukrainian, German, French, Spanish, Portuguese, Italian, Polish, Turkish, Japanese, Korean, Chinese); and the Echo version with a link to all releases.
- "Report a problem" in the settings: a few words about what happened and a screenshot from the clipboard or a file. Echo adds its version, the system and recent errors by itself (paths without your user name). The report opens as a ready message to the developer in Telegram or as a ready issue on GitHub, where you paste the screenshot with Ctrl+V. You can also copy the whole report and send it any way you like.
- "My wave" (the first tab): an endless stream of similar tracks based on your favorites and what you listen to the end. It loads more by itself when 3 tracks are left in the queue. Anything you skip in the first 30 seconds is not offered again. Below it is "Recently played": you can drag the row with the left mouse button or scroll it with the thin bar underneath.
- Long pages have a thin scroll bar at the right edge. It appears while the page is moving or the mouse is near, and you can drag it or click the track.
- Favorites: the heart in the player or "Add to favorites" in the track menu (⋯ or right click). You set the order: hold a track with the left button and drag it up or down, and the list scrolls by itself at the edge.
- Playlists: "+" on the side panel creates a playlist, and its cover appears on the panel. Add tracks from the track menu or with the "+" button in the player. Inside a playlist you can play, shuffle, rename or delete it, remove a track, and reorder tracks by dragging.
- An account is optional, and everything works without one. In the profile (the avatar at the bottom of the panel), choose "Sign in with GitHub" or "Sign in with email" (a link in a message, to be opened on the same computer). Favorites and playlists become the same on all devices where you are signed in. Syncing is automatic: after signing in, on launch, after changes and every three minutes. Nothing gets lost: what you add anywhere stays, and what you delete stays deleted. After "Sign out", the library stays on the computer.

The library is stored in `%APPDATA%\Echo\library.json`, the account sign-in in `account.json` and recent queries in `search-history.txt` in the same folder, and the cache in `%APPDATA%\Echo\cache\audio`.

## How it works

<details>
<summary>Under the hood: sound, search, code files</summary>

- Kotlin + Compose for Desktop. Sound is played by VLC through [vlcj](https://github.com/caprica/vlcj).
- VLC takes the sound not from YouTube directly but from a small local server (`AudioServer`, 127.0.0.1 only). The server downloads the track in 2 MB chunks, because googlevideo.com serves a whole file more slowly than it plays, passes them to VLC right away and saves them to the cache (`AudioCache`).
- Search and audio links come from the [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) library.

```
shared/src/main/kotlin/dev/echo/player/data/
    YouTube.kt: search, recommendations, audio links; Library.kt: favorites, history, playlists;
    Wave.kt: My wave; OkHttpDownloader.kt; LibraryDoc.kt: merging the libraries of two devices
shared/src/main/kotlin/dev/echo/player/sync/
    Supabase.kt: sign-in and the cloud copy of the library (Supabase); CloudSync.kt: when and how to sync
supabase/schema.sql: the table and access rules in the database (everyone sees only their own library)
supabase/profiles.sql: the account profile, name and avatar (everyone sees only their own)
desktop/src/main/kotlin/dev/echo/desktop/
    Main.kt: window; App.kt: tabs and dialogs; Player.kt: VLC player, queue;
    AudioCache.kt, AudioServer.kt: cache and audio server for VLC; Home.kt: Recently played;
    MediaControls.kt: Windows system media controls (WinRT through JNA);
    SettingsSections.kt: settings, their parts and previews; SettingsScreen.kt: their controls; RecordArt.kt: the pictures on the records; Report.kt: problem report;
    Strings.kt and Strings*.kt: interface texts, one file per language;
    AudioOutputs.kt: watches audio output devices (Core Audio through JNA), pauses when headphones disconnect;
    WaveScreen.kt, SearchScreen.kt, MineScreen.kt, QueueScreen.kt, PlayerBar.kt, FullPlayer.kt, TrackRow.kt, Dialogs.kt
    Theme.kt: palette, fonts, springs; Components.kt, Glass.kt, Icons.kt: shared parts; Scenery.kt: living backgrounds; Graphics.kt: light graphics and pausing off-screen animations
    Scrolling.kt: dragging rows with the mouse and glass scroll bars
    Reorder.kt: reordering tracks in favorites and playlists
    Login.kt: sign-in through the browser, returning to 127.0.0.1:47823
```

</details>

## For developers

<details>
<summary>Build from source</summary>

You need JDK 21 and VLC 3 (64-bit), for example `winget install VideoLAN.VLC`.

```powershell
.\gradlew.bat :desktop:run                       # run
.\gradlew.bat :shared:test :desktop:test          # tests
.\gradlew.bat :desktop:packageReleaseExe                 # installer in desktop/build/compose/binaries/main-release/exe/
```

The build takes VLC from the installed copy (`VLC_HOME` or `C:\Program Files\VideoLAN\VLC`) and puts all of it into the installer; its license is in `app\resources\vlc\COPYING.txt`. The tests click through the window, check the queue and the cache without a network, and check search, playback and the wave on live YouTube. `ScreenshotTest` saves screenshots of the screens to `desktop/build/screenshots`.

</details>
