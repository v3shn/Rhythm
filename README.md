# Rhythm

**Your vibe, on repeat.**  
Developed by [@v3shn](https://github.com/v3shn) · [Instagram](https://www.instagram.com/v3shn/)

Rhythm is a native Android music player for Jelly Bean, KitKat and Lollipop. The installable file is **Rhythm-1.1.0-Universal.apk**. The package name is `com.v3shn.rhythm`. Android 4.1 (API 16) is the minimum version. The APK includes ARMv7, ARM64, x86 and x86-64.

## Waveform seeking in 1.1

Tap the waveform to jump, or drag to preview the target time and how far you will move. Release to seek once. Scrubbing a paused song keeps it paused. The mini player also shows the progress waveform.

The dark bars mark elapsed time. An amber line marks your position. The player measures audio levels as it decodes each song. A faint guide fills sections that have not been decoded yet, including skipped sections. Recent measurements stay in memory for up to 24 tracks while the service is running. The waveform needs no microphone permission or additional network requests.

## Listening

* **Home** offers quick picks and a shuffled mix from the selected music category. Tap Search to find an artist or song.
* **Search** supports signed-out YouTube Music and JioSaavn. The current audio provider appears below the seek bar. If a full YouTube AAC stream is unavailable, Rhythm looks for the same recording by title, duration and artist or album. Availability varies by region, recording and provider. Try the JioSaavn tab directly if no match is found.
* **Music servers** are available from the settings button. Sign in to a Jellyfin or Subsonic-compatible server, including Navidrome. Credentials are held in memory for this session. Use HTTPS. Local network addresses can also use HTTP, which transmits traffic without encryption.
* **Library** shows liked tracks, recent playback, playlists and device music indexed by Android. Tap the heart to save a track. Hold a track or use the playlist button on the player to add it to a playlist. Saved online tracks still need network access.
* **Now playing** includes seeking, previous and next, shuffle, repeat, sleep timer, queue, lyrics, and controls in the notification area. Use the queue dialog to stop playback.

## Port and data flow

The starting point was the supplied [PixelMusic 2.0](https://github.com/ianshulyadav/PixelMusic) source. Its Android 11 minimum and UI stack required a legacy interface. The original server clients, credential models, parsers, cloud validation and icon paths were adapted. Android Views and ExoPlayer 2.17.1 replace Compose and Media3. A small data source reads authenticated ranges directly. The supplied tree lacked the advertised YouTube code, so the signed-out client and fallback were implemented separately. This port does not include account synchronization, Telegram, AI features or every original effect.

Public searches and track requests go to the selected service. Home uses YouTube Music with the India catalog. JioSaavn requests go through the independent service at `saavn.sumit.co` and audio uses the provider CDN. Fallback sends the track title and artist. Lyrics lookup can send a title and artist to LRCLIB. Listening history, likes and playlists are stored in the app's private preferences. The app uses Conscrypt with certificate validation and additional public roots from the Android Studio JBR trust store to support legacy Android.

## Build from source

Open the root folder in Android Studio. Use the supplied Gradle wrapper, JDK 25, Android SDK Platform 37 and Build Tools 36.0.0. The Windows build used the Android Studio runtime.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleRelease
```

The build writes APKs under `app/build/outputs/apk/`. The debug build signs automatically. To reproduce the signed release locally, retain the private `.signing/rhythm.p12` and `.signing/password` files together. The source archive intentionally omits these files. Without them the release build is unsigned. For an independent build use your own signing key. Android requires the same key to update a previous installation. Do not publish the key or password.

See [PROJECT_PROGRESS.md](PROJECT_PROGRESS.md) for the tested device matrix, build checks, and known limits. See [the screenshots](docs/screenshots/) for the release UI.

## Credits

Released under the [GNU GPL v3](LICENSE). See [app credits](app/src/main/assets/credits.txt), [upstream provenance](docs/PROVENANCE.md) and [upstream notices](docs/THIRD_PARTY_NOTICES.md). These upstream documents describe PixelMusic. Its publishing and hosting statements refer to the original project. This Rhythm build was created locally.
