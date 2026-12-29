# Rhythm

**Your vibe, on repeat.**  
Developed by [@v3shn](https://github.com/v3shn) · [Instagram](https://www.instagram.com/v3shn/)

Rhythm is a native Android music player for Jelly Bean, KitKat and Lollipop. The installable file is **Rhythm-1.8.1-Universal.apk**. The package name is `com.v3shn.rhythm`. Android 4.1 (API 16) is the minimum version. The APK includes ARMv7, ARM64, x86 and x86-64.

## Look and theme in 1.5

The interface follows Material 3 Expressive. When a song plays, the whole app takes its colors from the album cover. The last colors return the next time you open the app. Black and white covers give a gray theme. Each color role has a fixed brightness, so text stays readable on every cover.

The default theme is dark with a pure black background, which saves power on AMOLED screens. For the light theme, open Settings and tap Theme. Text uses the [Nunito](https://github.com/googlefonts/nunito) font. Letters that Nunito does not have, such as Malayalam and Hindi, use the font of the device.

Google's Material library no longer supports Android 4.1, so the colors, shapes, dialogs and loading indicator are part of this app and look the same on every Android version.

## Seeking

Tap the seek bar to jump, or drag to preview the target time and how far you will move. Release to seek once. Scrubbing a paused song keeps it paused.

The seek bar is a wavy line that moves while music plays. To see the loudness of the song instead, open Settings, tap Seek bar and choose Song waveform. Its solid bars mark elapsed time and a two-tone line marks your position. The player measures audio levels as it decodes each song. A faint guide fills sections that have not been decoded yet, including skipped sections. Recent measurements stay in memory for up to 24 tracks while the service is running. The waveform needs no microphone permission or additional network requests.
## Listening

* **Home** offers quick picks and a shuffled mix from the selected music category. Tap Search to find an artist or song.
* **Search** supports signed-out YouTube Music and JioSaavn. The current audio provider appears below the seek bar. If a full YouTube AAC stream is unavailable, Rhythm looks for the same recording by title, duration and artist or album. Availability varies by region, recording and provider. Try the JioSaavn tab directly if no match is found.
* **Music servers** are available from the settings button. Sign in to a Jellyfin or Subsonic-compatible server, including Navidrome. Credentials are held in memory for this session. Use HTTPS. Local network addresses can also use HTTP, which transmits traffic without encryption.
* **JioSaavn lookup service** is in the same settings menu. It is optional. Rhythm asks JioSaavn directly and uses the shared service at `saavn.sumit.co` only if that fails. To use your own compatible service instead, enter its address. Rhythm runs one test search before saving. The address is remembered. Remote services need HTTPS. For HTTP on your own network, include `http://` in the address.
* **YouTube helper** plays full YouTube songs through [yt-dlp](https://github.com/yt-dlp/yt-dlp) on your own Windows computer. It needs Python 3 and a current Node.js or Deno. Run `tools/ytdlp-helper/start-helper.bat` and keep it open. Rhythm finds it when the app opens or when a song needs it, by checking the network gateway and sending one local broadcast. If it is not found, enter the address it shows under settings, YouTube helper. Turn the helper off there on networks you do not trust, because Rhythm uses any helper that answers. Your device must be on the same network and Windows Firewall must allow Python on that network. Windows treats each network as Private or Public, so set your home network to Private. Stop the helper on shared Wi-Fi. The helper answers private network addresses only. It downloads yt-dlp on the first start and updates it on later starts. If the helper is off, Rhythm uses the sources above. yt-dlp is unofficial and may conflict with YouTube's terms.
* **Library** shows liked tracks, recent playback, playlists and device music indexed by Android. Tap the dots beside a track, or hold the track, to like it or add it to a playlist. The player has buttons for both. Saved online tracks still need network access.
* **Now playing** includes seeking, previous and next, shuffle, repeat, volume, sleep timer, queue, lyrics, and controls in the notification area and on the lock screen. Headset buttons work too. The volume button is beside the like button. It changes the music volume of the device, so it also works on a phone with broken volume keys. Use the queue dialog to stop playback.

## Updates and problem reports

Rhythm looks for a new version on the [releases page](https://github.com/v3shn/Rhythm/releases) when it opens, at most twice a day, and again when a song fails. To look at once, tap Check for updates in About or in Settings. If there is a new version, it shows what changed and an Update button. It downloads the APK, checks its size and SHA-256, and opens the Android installer. Android accepts only updates signed with the same key, and likes and playlists stay. Unknown sources must be allowed on the device.

To publish an update:

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts` and build the release APK.
2. Run `powershell -ExecutionPolicy Bypass -File tools\prepare-update.ps1 -Notes "What changed"`.
3. Open the page that the script prints, drag in every file from the `release` folder, and publish. The repository must be public.

**Report a problem** in Settings shows the app version, the device model, the last few errors with song titles, and the last crash. Links are left out. Nothing is sent unless the user taps Send and picks an app.

## Port and data flow

The starting point was the supplied [PixelMusic 2.0](https://github.com/ianshulyadav/PixelMusic) source. Its Android 11 minimum and UI stack required a legacy interface. The original server clients, credential models, parsers, cloud validation and icon paths were adapted. Android Views and ExoPlayer 2.17.1 replace Compose and Media3. A small data source reads authenticated ranges directly. The supplied tree lacked the advertised YouTube code, so the signed-out client and fallback were implemented separately. This port does not include account synchronization, Telegram, AI features or every original effect.

Public searches and track requests go to the selected service. Home uses YouTube Music with the India catalog. JioSaavn requests go to `www.jiosaavn.com`, with the independent service at `saavn.sumit.co` as the backup, or to the lookup service you set. This access is unofficial and can stop working if JioSaavn changes it. Audio uses the provider CDN. Fallback sends the track title and artist. Lyrics lookup can send a title and artist to LRCLIB. Listening history, likes and playlists are stored in the app's private preferences. The app uses Conscrypt with certificate validation and additional public roots from the Android Studio JBR trust store to support legacy Android.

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
