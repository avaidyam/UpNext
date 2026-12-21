# Fix DayBlock Widget "Can't Show Content" Error

This plan resolves the Jetpack Glance home screen widget crash (`"Can't show content"`) caused by exceeding Glance's 10-child container limit and deep `RemoteViews` nesting inside `GlanceLazyColumn`, while optimizing the home screen widget to a fast 3-day scrollable timeline.

## User Review & Critical Decisions

> [!IMPORTANT]
> The root cause of `"Can't show content"` is that `androidx.glance:glance-appwidget` only generates `Column` and `Row` XML layouts for **0 to 10 direct children**. Previously, each day in the widget was rendered as a single `GlanceColumn` containing the day header, spacers, divider, and 8–18+ hour/event slice rows (12–23+ direct children), throwing an `IllegalArgumentException` during `RemoteViews` translation.

- **Confirmed Decision 1 — Flatten Timeline Rows into `GlanceLazyColumn` Items**: Instead of wrapping an entire day's hour slices inside a single `GlanceColumn`, each day header, current-time indicator, timeline hour/event slice, and day divider will be emitted as its own top-level `GlanceLazyColumn` item. Every `GlanceRow` and `GlanceColumn` in the widget will have at most 2–6 direct children (well under Glance's 10-child ceiling).
- **Confirmed Decision 2 — 3-Day Home Screen Widget Horizon**: The home screen Glance widget will render a focused **3-day scrollable timeline** (`Today`, `Tomorrow`, and `Day +2`) for instant updates and minimal `RemoteViews` binder payload size.

---

## 1. Overview & Core Concept

- **What It Does**: Renders a responsive, scrollable 3-day Day View calendar widget on the Android home screen using native Jetpack Glance `RemoteViews` primitives (`GlanceLazyColumn`, `GlanceRow`, `GlanceColumn`, `GlanceBox`, `GlanceText`), displaying proportional-duration event blocks, side-by-side simultaneous events, cascaded staggered overlaps, and a live current-time indicator without triggering Glance composition errors.
- **Target Audience / Persona**: Users who rely on their home screen calendar widget to inspect today's and upcoming days' time-blocked schedules and jump directly into viewing or creating system calendar events.
- **Key Value**: Eliminates the `"Can't show content"` error layout permanently while preserving exact proportional event heights, independent tap targets for overlapping events, and fast widget refresh times.

---

## 2. User Experience & Visual Design

- **Key User Flows**:
  1. **Home Screen Widget Display**: Placing or resizing the DayBlock widget on the home screen immediately renders the top status/action bar (`Current Time`, `Calendars (N)`, and `+` quick-add button) above a vertically scrollable 3-day timeline (`Today`, `Tomorrow`, `Day +2`).
  2. **Proportional Event & Overlap Inspection**: Simultaneous events split side-by-side (`50% / 50%`), and staggered overlapping events cascade with an `18%` left indent while keeping the earlier event's top header and left bar independently tappable.
  3. **Direct Event & Time-Slot Actions**: Tapping any event block opens that event in the system calendar app; tapping any empty hour slot opens the system calendar event creation sheet pre-filled for that day and hour; tapping `Calendars (N)` opens the configuration activity.
- **Visual Identity & Theme**:
  - *Aesthetic Direction*: Material 3 Expressive dynamic color system (`resolveSystemColorSchemeForWidget`) adapting automatically to light and dark system themes.
  - *Color Palette & Mood*: High-contrast `surfaceContainerHigh` widget background (`24.dp` corner radius), `surfaceContainerHighest` top header bar, `error` accent for the live current-time indicator dot/line and today's header label, and blended calendar-specific pastel fills with saturated left accent bars.
  - *Typography & Hierarchy*: Bold `11.sp` day headers, `26.sp` prominent date number on Today, `9.sp` right-aligned hour gutter labels, and `10.sp` bold event titles with `9.sp` start-time subtitles.
  - *Component Styling & Layout*: Flat `GlanceLazyColumn` item architecture where each item is a single shallow row (`GlanceRow`) with explicit width/height in `dp`, eliminating deep view hierarchies.
- **Interactive Feedback & Motion**: Instant widget refresh via the header clock tap target (`RefreshWidgetActionCallback`), smooth vertical scrolling across all 3 days via `RemoteCollectionItems`, and zero-flicker in-place updates when calendars are toggled in the configuration screen.

---

## 3. Key Product Decisions & Trade-Offs

- **Decision 1 — Flat `GlanceLazyColumn` Item Emission vs. Nested Per-Day `GlanceColumn`**
  - *Chosen Approach*: Emit each day header, live red-line indicator, proportional timeline slice (`NativeTimelineRowSlice`), and day separator as individual top-level `GlanceLazyColumn` items with deterministic stable `itemId` values.
  - *Why*: `GlanceLazyColumn` is backed by Android's `RemoteCollectionItems` (which supports hundreds of items cleanly), whereas `GlanceColumn` is backed by static `LinearLayout` templates capped at 10 children. Flattening each slice into a `GlanceLazyColumn` item reduces per-container child counts to `<= 6` and cuts view nesting depth in half.
  - *Alternatives Considered*: Chunking `rowSlice` items into nested `GlanceColumn` groups of 10 was passed over because it adds extra container depth and still packs an entire day's view tree into a single `RemoteViews` list item.
- **Decision 2 — 3-Day Scrollable Window in Home Screen Widget**
  - *Chosen Approach*: Slice `document.days.take(3)` for the smartphone `GlanceAppWidget` while keeping horizontal slot coalescing capped at a maximum of 6 slots per row slice.
  - *Why*: Reduces total `RemoteViews` collection items by ~78% compared to 14 days, ensuring fast widget updateswell below Android's Binder transaction buffer limits.
- **Decision 3 — Lazy/Guarded `DrawInstructions` Capture**
  - *Chosen Approach*: Avoid running `captureRemoteComposableToDrawInstructionRemoteViews` during standard Glance widget updates unless Android 16+ `DrawInstructions` backend is active, and wrap widget content state preparation safely.
  - *Why*: Eliminates redundant background `WearWidgetDocument` serialization overhead during standard home screen widget updates.

---

## 4. Technical Architecture & Data Strategy *(Technical Reference)*

- **Architecture & Component Diagram**:

```
┌─────────────────────────────────────────────────────────────────────────┐
│                        System Calendar Provider                         │
│             (CalendarContract.Calendars & Instances Queries)            │
└───────────────────────────────────┬─────────────────────────────────────┘
                                    │
                                    ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                           CalendarRepository                            │
│  • buildDocument() -> RemoteDayViewDocument                             │
│  • computeOverlapPlacements() -> Side-by-Side & 18% Cascade Geometry    │
│  • computeNativeTimelineRows() -> Non-overlapping Slices (<= 6 Slots)   │
└─────────────────┬─────────────────────────────────────┬─────────────────┘
                  │                                     │
                  ▼                                     ▼
┌───────────────────────────────────┐ ┌───────────────────────────────────┐
│   DayBlockAppWidget (Glance)      │ │  MainActivity Configuration UI    │
│ • Top Header Bar (<= 3 children)  │ │ • Live RemoteCompose Preview Host │
│ • Flat GlanceLazyColumn (3 Days): │ │ • System Calendar Multi-Select    │
│   ├─ Item: Day Header + All-Day   │ │ • Sample Calendar Seeder          │
│   ├─ Item: Now Red-Line Indicator │ │ • Pin / Save & Sync Widget        │
│   ├─ Item: Timeline Slice Row     │ └───────────────────────────────────┘
│   └─ Item: Day Divider Box        │
└───────────────────────────────────┘
```

- **Data Model & State**:
  - `GlanceTimelineLazyItem` (sealed model for flat `GlanceLazyColumn` items):
    - `EmptyCalendarPrompt(itemId: Long)`: Shown at top when `selectedCalendarsCount == 0`.
    - `DayHeader(itemId: Long, colSpec: RemoteDayColumnSpec)`: Renders the day-of-week title, today's date number, and optional all-day event pill.
    - `NowIndicator(itemId: Long, dayIndex: Int)`: Renders the red current-time dot and horizontal line at the current hour cut point on Day 0.
    - `TimelineSlice(itemId: Long, dayIndex: Int, sliceIndex: Int, rowSlice: NativeTimelineRowSlice)`: Renders a single proportional vertical slice (`heightDp`) with the left hour label gutter (`gutterWidthDp`) and `1..6` non-overlapping horizontal event/empty slots (`gridWidthDp`).
    - `DayDivider(itemId: Long, dayIndex: Int)`: Renders the bottom spacing and `1.dp` horizontal divider between days.
- **Interactive Component & State Mapping**:
  - **Header Refresh Tap** (`RefreshWidgetActionCallback`): Re-queries `CalendarRepository` and updates all active Glance widget instances.
  - **Header Calendar Filter Pill Tap** (`OpenConfigActionCallback`): Launches `MainActivity` to select/deselect system calendars.
  - **Header `+` Button & Empty Grid Slot Tap** (`InsertEventActionCallback`): Opens `Intent.ACTION_INSERT` on `CalendarContract.Events.CONTENT_URI` for the tapped `dayIndex` and `startHour`.
  - **Event Slice & All-Day Pill Tap** (`OpenEventActionCallback`): Opens `Intent.ACTION_VIEW` for the tapped `systemEventId`.
  - **Robolectric Verification**: Unit/Robolectric test suites verify both the flattened 3-day item builder (confirming every emitted container has `<= 10` children) and end-to-end `DayBlockAppWidget` composition translation.
