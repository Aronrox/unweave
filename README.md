# Unweave

An arrow-escape puzzle game for Android. Tap an arrow and it slides off the way it points, as long as nothing is in its path. Clear them all to finish the board.

- No ads, no accounts, no permissions. It works offline.
- Endless levels, from Normal to Master, plus a new daily puzzle every day
- Hint, Erase and Paths tools, free and unlimited
- Special pieces: two-way arrows, turn tiles, keys and locks, portals, tied arrows
- Monthly awards and 25 achievements
- Light, Dark and AMOLED black themes

Levels are built on the phone from the level number, so level 40 is the same board for everyone. The generator refuses any arrow that would leave the board stuck, so every level can be cleared.

## Download

Get the latest APK from [Releases](https://github.com/Aronrox/unweave/releases/latest). You need Android 8.0 or newer. See the [changelog](CHANGELOG.md) for what changed.

## Build

You need JDK 17 or newer, the Android SDK (platform 36) and Gradle 8.13 or newer. The app runs on Android 8.0 and up.

```
gradle :app:testDebugUnitTest    # checks levels 1-600 and 401 daily puzzles
gradle :app:assembleDebug
```

To sign a release, put a `keystore.properties` file next to `settings.gradle.kts`. It is ignored by git.

```
file=your-key.jks
alias=your-alias
password=your-password
```

Then run `gradle :app:assembleRelease`.

## Code

| File | What it does |
|---|---|
| `Puzzle.kt` | Rules, level settings and the level generator |
| `BoardView.kt` | Draws the board and handles touch |
| `MainActivity.kt` | Screens and game flow |
| `Ui.kt` | Themes, buttons, awards and sound |
| `Store.kt` | Saved progress and achievements |
| `ConfettiView.kt` | The burst when a level is cleared |

Typeface: Familjen Grotesk, under the SIL Open Font License (see `licenses/`).

Made by Aronrox ❤️
