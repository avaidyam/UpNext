# Up Next

Material 3 Expressive calendar timeline widget for Android 16+ and WearOS 6+, built with **Jetpack Remote Compose**.

## Previews

<img width="2335" height="1760" alt="33068" src="https://github.com/user-attachments/assets/2c4b9948-d073-40a4-928d-341dbec00bdc" />

> *Rendered headlessly via `android preview render` using `RemoteDocumentPlayer` inside `@Preview`.*

## Highlights

- **Zero-XML widget UI:** The entire calendar grid, headers, all-day pills, current-time indicator, and overlap layout are `@RemoteComposable` code captured via `captureSingleRemoteDocument(...)` into a binary document.
- **Same document on Wear OS:** The Wear app plays back the exact same Remote Compose document via `RemoteDocumentPlayer` on OLED black with Wear Material 3 `EdgeButton`s.
- **Headless `@Preview` rendering via CLI:** Works with `android preview render` using `RemoteDocumentPlayer` inside `@Preview` (with a small `clickableOrNone` guard for Layoutlib where `PendingIntent.getActivity(...)` returns `null`).
- **Dynamic widget picker previews:** Captures the document without `PendingIntent`s instead of shipping static PNGs.

## Architecture

- **`:shared`** — Calendar repository (`CalendarContract.Instances` query & parsing), overlap layout engine, Remote Compose UI (`DayBlockRemoteWidgetContent`), and color/theme system.
- **`:app`** — Phone companion app (`MainActivity`), expressive bottom-sheet settings (`WidgetSettingsActivity`), and home screen `AppWidgetProvider` (`DayBlockWidgetReceiver`).
- **`:wear`** — Wear OS app (`WearDayBlock` hosting `RemoteDocumentPlayer` on OLED black with Wear Material 3 `EdgeButton`s), Wear settings (`WearWidgetSettingsActivity`), and Glance Wear widget.

## Prerequisites

- JDK 21+, SDK 36+
- [Android CLI](https://developer.android.com/cli) (`android`)

## Common Commands

```bash
# Build debug APKs
./gradlew :app:assembleDebug :wear:assembleDebug

# Build minified release APKs
./gradlew :app:assembleRelease :wear:assembleRelease

# Render widget previews headlessly
android preview render :wear \
  --fqn=com.avaidyam.upnext.WearDayBlockKt.WidgetContinuousScroll2x3Preview \
  --fqn=com.avaidyam.upnext.WearDayBlockKt.WidgetMultiDay4x6Preview
```
