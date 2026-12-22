# Up Next

Material 3 Expressive calendar timeline and Android home screen / Wear OS widget built with Jetpack Compose, Remote Compose, and Glance Wear.

## Modules

- `:app` — Phone app, launcher activity, widget configuration sheet, and home screen widget provider.
- `:wear` — Wear OS app, settings screen, and Glance Wear widget provider.
- `shared/` — Shared calendar data layer, timeline layout engine, Remote Compose UI, and resources.

## Prerequisites

- [Android CLI](https://developer.android.com/cli) (`android`)
- JDK 17+
- Android SDK Platform 37 (configured via `android sdk install platforms/android-37.0`)
- Gradle 9.6+ (system `gradle` or Android Studio; no Gradle wrapper is checked into this repo)

## Development with Android CLI

```bash
# Initialize Android CLI and default agent skills
android init

# Inspect SDK environment
android info

# Install required SDK packages
android sdk install platforms/android-37.0 build-tools/36.0.0

# Build with system Gradle (or use Android Studio)
gradle :app:assembleDebug :wear:assembleDebug

# Run and inspect on a connected device or emulator
android run --apks=app/build/outputs/apk/debug/app-debug.apk
android layout
android screen capture -o screen.png

# Analyze APK / AAB size and shrinking metrics
android analyze app/build/outputs/apk/debug/app-debug.apk

# List / render Compose @Preview functions headlessly
android preview list :app
android preview render :app --fqn <preview-fqn>
```

> **Note:** Some `android` commands that invoke Gradle automatically (such as `android describe` and `android build`) expect a `gradlew` wrapper in the repository root.
