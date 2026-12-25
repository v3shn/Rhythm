# Rhythm development log

## 21 December 2026 · Recovery and setup

* Destination is C:\Users\v3shn\Desktop\Rhythm. It was empty at the start of this turn. Leave the supplied PixelMusic-2.0 download unchanged.
* Keep the name Rhythm, tagline “Your vibe, on repeat.”, developer @v3shn and the requested Instagram and GitHub contacts.
* Inspected the v2.0 sources. The project requires API 30. Compose and modern Media3 cannot run on Android 4.1. The supplied Subsonic/Navidrome and Jellyfin clients, parsers and cloud policies can be adapted. Both the local and upstream public source trees lack the YouTube client advertised in the README. A separate live InnerTube search and AAC range request worked on the PC.
* Reused the Gradle wrapper and license. Set up a native Android module, minSdk 16. Gradle dependency resolution succeeded. Downloaded verified Android 16, 19 and 22 x86 system images into the ignored .work directory and started isolated headless emulators. Ports 5554, 5560, 5566 correspond to Jelly Bean, KitKat, Lollipop.
* Next up is recovery of any prior implementation, then provider integration, player, UI, install and playback checks. No verified APK yet.

## 21 December · Sources and provider port

* Reviewed the earlier session. The older nostplayer/PixelPlayer task was explicitly stopped. Preserve this project's PixelMusic 2.0 base. Keep in-app YouTube Music search, cover art and playback. No Audius.
* Created the native resources and converted PixelMusic vector paths to legacy PNGs. Adapted the actual Kotlin server clients, credential validation, models, parsers and CloudStreamSecurity under com.unshoo.pixelmusic. Kept GPL and notices. Server sessions are memory only.
* Integrated an independent signed-out YouTube client, AAC selection, canonical track model and lyrics lookup. The initial Gradle compilation of ported providers passed. This intermediate APK has no launchable UI yet.
* Next implement the ExoPlayer 2.17.1 audio service, custom data source for API 16, native screens and verification. Use the installed Android Studio jbr for JAVA_HOME.

## 21 December · Playback and screens

* Added ExoPlayer 2.17.1, API 16 byte-range data source, TLS via Conscrypt, server and CDN checks, background service, playback notification, focus, sleep timer and queue.
* Home, quick picks, Search, server login, local MediaStore, playlists, likes, recent songs, player, artwork colors, lyrics and About contacts are implemented. Fixed the initial MainActivity and GradientDrawable compilation errors. Building and installing for the first runtime test.
* Test devices are isolated emulators only. Check for TLS failures, old Dalvik compatibility and whether the position advances. The debug APK location is app/build/outputs/apk/debug/app-debug.apk.

## 21 December · First live playback checks

* Debug APK installed on Android 4.1.2, 4.4.2 and 5.1.1. YouTube Music search, cover art and Android audio decoding worked. The first open-ended range request returned 403. Bounded ranges played, but the service denied audio after the first MiB on these tests. Treat initial elapsed time alone as insufficient verification.
* Added a late range check and a matched JioSaavn fallback using saavn.sumit.co, plus explicit JioSaavn search. The source label follows the actual stream. Check start, end and seek with the new build.
* Initial release lint flagged targetSdk 28. Raised target to 34 and kept minSdk 16. Re-run lint, unit tests, signing and release install before delivery.

## 21 December · Rhythm 1.0.0 release verified

* The final combined Gradle run finished successfully. All 9 JVM tests passed, lint found 0 errors and 16 warnings, and R8 produced the release variant. The notification permission check and Windows SDK path lint errors were fixed. Warnings include legacy dependencies, new Android compatibility, native 16 KB page alignment and presentation details.
* APK is Rhythm-1.0.0-Universal.apk in the project root, 4,100,232 bytes. SHA-256 is df03888b8182ec2217d1ced56064924dd0f95e673b6aa64eff7d905601ab258c. apksigner verified v1 and v2. aapt verified minSdk 16, targetSdk 34 and armeabi-v7a, arm64-v8a, x86 and x86_64. The key is in .signing, which is private and excluded from the source archive. Keep it for updates.
* Installed and launched the signed APK on x86 Android 4.1.2, 4.4.2 and 5.1.1. Confirmed playback via UI position and Android audio service state. Android 4.1.2 showed 3:36 of 4:35 after seeking. Android 4.4.2 scanned and played a generated 95-second WAV from virtual SD. Direct JioSaavn search played Tum Hi Ho and advanced to 3:37 of 4:22 after seeking. Tested pause, resume, liked state, background audio and the three-action notification. Android 5.1.1 showed 5:36 of 6:02 after seeking and then moved to the next track. Screenshots are in docs/screenshots. Host audio was disabled. These were emulator checks, not physical listening tests.
* The initial HTTP 403 is handled by checking full stream availability and matching the recording through JioSaavn. No guarantee exists for every title. Signed-out YouTube Music search and covers worked. Full-length playback in the live tests used JioSaavn. If a recording has no match, use direct JioSaavn search. Recheck provider availability after upstream changes.
* Server protocols were tested with MockWebServer. No live personal server credentials were used. Android 4.1 display capture was black in the host emulator, so UI hierarchy and Android audio service state were used to verify that device. The KitKat virtual SD test passed after recreating its emulator profile.
* See README.md for the build and feature scope. No unfinished compilation or signing work. Further improvements would include physical ARM hardware testing and testing with real server libraries. No login sync, Telegram, AI playlists or paid lossless integrations were ported.

## Final handoff

* Closed the isolated test emulators. Automatic approval review blocked deletion of the temporary emulator files. Their staging folder was moved to %TEMP%\Rhythm-EmulatorTests-20261221. The project and APK do not use it.
* Rhythm-1.0.0-source.zip contains the build scripts, wrapper, source, resources, tests, credits, screenshots and this log. The private signing folder, machine configuration and build caches are excluded.

## Rhythm 1.1.0 · Waveform seeking

* Building on the working 1.0.0 release, with the same package ID and local signing configuration. Version code 2. The previous APK and archive are preserved.
* Added a PCM envelope in TrackWave and WaveRenderers, attached to ExoPlayer's existing audio sink. Each of 512 time bins learns from real decoded 16-bit samples. In-memory caching covers the last 24 tracks. No second download, microphone access, PCM recording or new permissions.
* Added native waveform scrubbing, a preview with time and offset while dragging, and a compact mini-player waveform. Muted guide bars represent sections that have not yet been decoded. The debug build compiled. Next check live playback, drag/tap, an upgrade from 1.0.0 and signed releases on the legacy emulators.
