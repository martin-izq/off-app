# Off

**Life happens off.** Off is an Android app: put your phone down, score points. You score with your phone locked, while you walk, working out and using less social media. It's better with friends: social, actually social. When you meet, start a switch off: whoever leaves their phone alone the longest scores the most.

No account, no servers, no ads. The app has no INTERNET permission: everything is computed and stored on the phone, and groups sync face to face, over Bluetooth or by QR code.

[Website](https://martin-izq.github.io/off-app/) · [Download the APK](https://github.com/martin-izq/off-app/releases/latest/download/off.apk) · [Privacy policy](https://martin-izq.github.io/off-app/privacy)

## Install

Off is not on Google Play. Download `off.apk` from the [latest release](https://github.com/martin-izq/off-app/releases/latest) on an Android 9+ phone, open it and allow your browser to install apps when Android asks. New versions install over the old one and keep your data.

## How it works

- **Locked time:** 1 point per 30 minutes locked, 8 am to midnight, plus a bonus for every 2 hours straight.
- **Unplugged steps:** steps from Health Connect count only while the phone is locked. Workouts such as cycling or gym count by minutes.
- **Fewer unlocks** than your weekly average add points when the day closes.
- **Sessions** of 30 min, 1 h or 2 h double their blocks if you never unlock.
- **Social media** over your weekly average costs 1 point every 5 minutes.
- **Goal and streak:** hitting the daily goal, and still holding it at midnight, pays a bonus that the streak multiplies, with one free pass a week.
- **IRL, switch offs:** meet up, put the phones down and score 1 point for every 10 minutes of your longest stretch without unlocking. Each group has its ranking, and there is a monthly one with everyone you have met. Nearby phones see each other over Bluetooth, without a connection or a server; the QR code is the fallback.
- **Sharing:** your week, a ranking or a result in four designs, and a year in review in December.
- **Backup:** a file with everything, to move to a new phone.

The scoring rules are fixed constants in `Score.kt` and `SwitchOff.kt`.

## Building

Requirements: JDK 17 and the Android SDK (compileSdk 36, minSdk 28).

```sh
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # unit tests for scoring, IRL and sharing
./gradlew assembleDebug -PidSuffix=.prueba   # a separate test copy that installs next to the real app
```

**Releases:** `./gradlew assembleRelease` signs with the release key, read from `~/.gradle/gradle.properties` (`offStoreFile`, `offStorePassword`, `offKeyAlias`, `offKeyPassword`). Bump `versionCode` and `versionName` in `app/build.gradle.kts`, then upload the APK as `off.apk` with `gh release create vX.Y off.apk`: the website always links to the latest release's `off.apk`. Every release must use the same key, or it won't install over the previous version.

On first launch the app needs usage access (Settings › Usage access › Off). Health Connect and notifications are optional.

## Project layout

Everything lives in one package, `app.getoff`, under `app/src/main/java/app/getoff/`:

| File | What it holds |
| --- | --- |
| `Score.kt` | Pure scoring rules: blocks, rests, unlocks, steps, exercise, social media, goal, streak, levels |
| `SwitchOff.kt` | Pure IRL logic: points, rankings, the QR code format |
| `Air.kt` | Nearby phones: 16-byte Bluetooth announcements and what each phone learns from them |
| `Usage.kt` | Reads Android usage events, builds each day and the `Snapshot` the UI shows |
| `Health.kt` | Health Connect: steps and workouts |
| `Store.kt` | SharedPreferences storage |
| `ScoreWorker.kt`, `Session.kt` | Background scoring every 15 minutes, notifications, sessions |
| `Today.kt`, `History.kt`, `Irl.kt`, `Sheets.kt`, `Onboarding.kt` | Compose screens |
| `Invite.kt` | Invite links to the website; install-referrer reading kept for a future Play listing |
| `Backup.kt` | The backup file: save, check and restore |
| `Share.kt`, `WeekCards.kt`, `IrlCards.kt` | Share images drawn with Android Canvas at 1080×1920 |
| `Theme.kt` | Colors, Geist, shared components and the `t("es", "en")` text helper |
| `Widget.kt` | Home screen widgets |

**Languages:** English is the default and Spanish is used when the device is in Spanish. User-facing text is written inline as `t("español", "English")`; `strings.xml` is only used for text that lives in XML (widgets).

**Website:** `docs/index.html`, served by GitHub Pages. One layout for both color modes; English in the HTML, Spanish in the `ES` object of its script.

**Store listing (unused for now):** texts, graphics and screenshots for a future Play listing are in `fastlane/metadata/android/`, with notes in `docs/play-console.md`.

## Fonts

Geist and Geist Mono by Vercel, under the SIL Open Font License 1.1.
