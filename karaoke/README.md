# Couchside Karaoke

A karaoke app for Android TV (the NVIDIA Shield), beside Couchside. It opens on its own in Android Studio.

- `app/`: the app (`com.buddyhug.couchside.karaoke`), with its demo song in `app/src/main/assets/demo/`.
- **Singing coach** (`CoachScreens.kt`, logic in `core/karaoke/Coach.kt` and `CoachTone.kt`): range check, then short pitch and tone exercises. The limits for tone are in `ToneLimits`. After a song sung alone, the score card has a tip and practice on its hardest line (`core/karaoke/SongHelp.kt`). It needs only a mic: no songs, no bridge. What it keeps about a profile (range, levels, results, no sound) stays in this app on the TV.
- It uses two of Couchside's modules from where they are: `../apps/androidtv/core` (its scoring, words and mic logic is in `core/karaoke`, with the tests) and `../apps/androidtv/shared` (the look, and moving through it with a remote). A change there reaches both apps.
- The room, the phone page, the songs folder and the words and notes come from the bridge: `../bridge/src/karaoke`.
- It gets the bridge's address and this TV's token from Couchside, which only answers an app signed with the same key. Build both apps on the same PC.

## Build and install, on David's PC in PowerShell

```powershell
cd C:\Users\dtrue\couchside-fantasy\karaoke
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
.\gradlew :karaoke:assembleRelease
& $adb connect 192.168.1.114
& $adb -s 192.168.1.114:5555 install-multiple -r app\build\outputs\apk\release\karaoke-release.apk app\build\outputs\apk\release\baselineProfiles\1\karaoke-release.dm
& $adb -s 192.168.1.114:5555 shell am start -n com.buddyhug.couchside.karaoke/.MainActivity
```

The `.dm` has to go with the APK: without it the screens stutter. `.\gradlew :core:test` runs the logic's tests. GitHub builds it with Couchside (`.github/workflows/androidtv.yml`).
