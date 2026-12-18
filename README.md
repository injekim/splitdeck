# split/deck

Split screen physical keyboard/trackpad emulator for Android foldables.

<img src="screenshots/demo.gif" alt="Opening split/deck in split screen and typing">

- Full keyboard with modifiers, F keys and arrows, in a Mac or Windows layout
- Trackpad with a real mouse pointer, right click, scrolling and dragging
- English and Korean, with a 한/영 key
- Light and dark themes

| Light | Dark |
|:---:|:---:|
| <img src="screenshots/light.jpg" alt="split/deck in light mode" width="380"> | <img src="screenshots/dark.jpg" alt="split/deck in dark mode" width="380"> |

## Requirements

- Android 13 or later.
- [Shizuku](https://shizuku.rikka.app/)

## Using it

1. Start Shizuku.
2. Open split/deck in split screen with another app, or as a floating window.
3. Allow split/deck in Shizuku when asked.
4. Tap the other app once, then type.

The keyboard and mouse are unplugged whenever split/deck is off the screen, so the normal on-screen keyboard comes back.

### Typing

While it is on the screen, split/deck is also Android's selected keyboard app, and 한/영 switches its language.
Also supports auto-correction using phone's default spell checker.

### Trackpad

| Gesture | Does |
|---|---|
| Move one finger | Moves the pointer |
| Tap | Click |
| Two-finger tap | Right click |
| Move two fingers | Scroll |
| Tap, then touch again and move | Drag |

In split screen the pointer stops at the edge of split/deck. With a floating window it can pass over it.

### Preferences

Tap the gear beside the trackpad.

| Setting | Choices (default first) |
|---|---|
| Theme | System, Dark, Light |
| Windows layout | Off (Mac), On |
| Korean | On, Off. Off puts an fn key in place of 한/영: with delete it deletes forward, with the arrows it is Home, End, Page Up and Page Down |
| Built-in typing | On, Off. Off leaves the typing to your usual keyboard app |
| Autocorrect | On, Off. Needs built-in typing |
| Auto-capitalisation | On, Off. Needs built-in typing |
| Double-space period | On, Off. Needs built-in typing |
| Tapping a modifier key | Holds it for the next key, Holds it until tapped again, Does nothing extra |
| ⌘ cmd or ⊞ win key sends | Command / Windows without going to the home screen when pressed alone, The same but going home, Control, Option / Alt (swapped) |
| Shortcuts skip Android | On, Off. Combinations with ⌘, ⌥ or ⌃ go straight to the app. Needs built-in typing |
| Vibrate on key press, Vibrate on click | On, Off |
| Pointer speed | Normal, Slow, Fast, Very fast |
| Reverse scroll direction | Off, On |

## Building

With the Android SDK and Android Studio's JDK set up:

```bash
./gradlew assembleRelease
```

The app is then at `app/build/outputs/apk/release/app-release.apk`. Release builds are signed with the debug key of the computer that built them, so change that in `app/build.gradle.kts` before giving the app to anyone.

### Testing without Shizuku

`Harness` runs the app on an emulator, getting shell access from Android's test framework instead. It checks the key tables, modifier logic, Korean syllables and autocorrect rules, then leaves the app open to use by touch. It keeps running until the app is stopped.

```bash
./gradlew installDebug installDebugAndroidTest
```

```bash
adb shell am instrument -w app.splitdeck.test/app.splitdeck.Harness
```

`Probe`, in the same test app, is a text field that logs every key and mouse event it gets.
