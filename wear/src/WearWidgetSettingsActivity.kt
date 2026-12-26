package com.avaidyam.upnext

import android.app.Activity
import android.content.Intent
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.CheckboxButton
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ListHeaderDefaults
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Slider
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.dynamicColorScheme
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Stable
private class WearSettingsState {
  var hasReadPermission by mutableStateOf(false)
  var hasWritePermission by mutableStateOf(false)
  var availableCalendars by mutableStateOf<List<SystemCalendarInfo>>(emptyList())
  var selectedCalendarIds by mutableStateOf<Set<Long>>(emptySet())
  var config by mutableStateOf(WidgetConfig())

  var dirtyWidgetSync: Boolean = false
  var pendingConfigToSave: WidgetConfig? = null
  var refreshJob: Job? = null
  var saveConfigJob: Job? = null
}

private val WEAR_SNAP_PERCENTS = floatArrayOf(1f, 100f, 200f)

class WearWidgetSettingsActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setResult(Activity.RESULT_OK)

    setContent {
      val context = LocalContext.current
      val colorScheme = remember(context) { dynamicColorScheme(context) }
      MaterialTheme(colorScheme = colorScheme ?: MaterialTheme.colorScheme) {
        WearWidgetSettingsScreen(onDone = ::finish)
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    recreate()
  }
}

@Composable
fun WearWidgetSettingsScreen(onDone: () -> Unit) {
  val context = LocalContext.current
  val appCtx = remember(context) { context.applicationContext ?: context }
  val lifecycleOwner = LocalLifecycleOwner.current
  val coroutineScope = rememberCoroutineScope()
  val haptics = LocalHapticFeedback.current
  val state = remember { WearSettingsState() }

  fun flushPendingChanges(forceWidgetSync: Boolean = false) {
    state.saveConfigJob?.cancel()
    state.saveConfigJob = null
    state.pendingConfigToSave?.let { pending ->
      state.pendingConfigToSave = null
      CalendarRepository.saveWidgetConfig(appCtx, pending)
    }
    if (forceWidgetSync || state.dirtyWidgetSync) {
      state.dirtyWidgetSync = false
      triggerWearWidgetsUpdate(appCtx, debounceMs = 0L)
    }
  }

  fun scheduleRefresh(debounceMs: Long = 0L) {
    state.refreshJob?.cancel()
    state.refreshJob =
      coroutineScope.launch {
        if (debounceMs > 0L) delay(debounceMs)
        val result =
          withContext(Dispatchers.IO) {
            val readGranted = CalendarRepository.hasReadCalendarPermission(appCtx)
            val writeGranted = CalendarRepository.hasWriteCalendarPermission(appCtx)
            val loadedConfig = state.pendingConfigToSave ?: CalendarRepository.loadWidgetConfig(appCtx)
            val cals = if (readGranted) CalendarRepository.queryAvailableSystemCalendars(appCtx) else emptyList()
            val availableIdSet = cals.mapTo(HashSet(cals.size)) { it.id }
            val selected =
              CalendarRepository.loadSelectedCalendarIds(appCtx, availableCalendarIds = availableIdSet)
                .intersect(availableIdSet)
            Quintet(readGranted, writeGranted, cals, selected, loadedConfig)
          }
        state.hasReadPermission = result.readGranted
        state.hasWritePermission = result.writeGranted
        state.availableCalendars = result.calendars
        state.selectedCalendarIds = result.selectedIds
        state.config = result.config
      }
  }

  fun updateSelection(updatedIds: Set<Long>, turnedOnIds: Set<Long> = emptySet()) {
    state.selectedCalendarIds = updatedIds
    state.dirtyWidgetSync = true
    val snapshotCalendars = state.availableCalendars
    coroutineScope.launch(Dispatchers.IO) {
      CalendarRepository.saveSelectedCalendarIds(appCtx, updatedIds)
      if (turnedOnIds.isNotEmpty() && state.hasReadPermission) {
        val needsSync =
          snapshotCalendars.any { it.id in turnedOnIds && !it.isWearSynced && !it.syncEvents }
        if (needsSync && CalendarRepository.ensureSelectedCalendarsSynced(appCtx, turnedOnIds, snapshotCalendars, forceRequestSync = true)) {
          val refreshed = CalendarRepository.queryAvailableSystemCalendars(appCtx)
          withContext(Dispatchers.Main) { state.availableCalendars = refreshed }
        }
      }
    }
    triggerWearWidgetsUpdate(appCtx, debounceMs = 1200L)
  }

  fun updateConfig(debounceSaveMs: Long = 0L, transform: (WidgetConfig) -> WidgetConfig) {
    val updated = transform(state.config).normalized()
    if (updated == state.config) return
    state.config = updated
    state.pendingConfigToSave = updated
    state.dirtyWidgetSync = true

    state.saveConfigJob?.cancel()
    state.saveConfigJob =
      coroutineScope.launch(Dispatchers.IO) {
        if (debounceSaveMs > 0L) delay(debounceSaveMs)
        CalendarRepository.saveWidgetConfig(appCtx, updated)
        if (state.pendingConfigToSave == updated) {
          state.pendingConfigToSave = null
        }
      }
    triggerWearWidgetsUpdate(appCtx, debounceMs = 1200L)
  }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
      state.dirtyWidgetSync = true
      scheduleRefresh(debounceMs = 0L)
    }

  LaunchedEffect(Unit) {
    if (!CalendarRepository.hasReadCalendarPermission(appCtx)) {
      permissionLauncher.launch(WEAR_CALENDAR_PERMISSIONS)
    }
  }

  DisposableEffect(appCtx, lifecycleOwner) {
    val lifecycleObserver = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> scheduleRefresh(debounceMs = 0L)
        Lifecycle.Event.ON_STOP -> flushPendingChanges(forceWidgetSync = false)
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
      flushPendingChanges(forceWidgetSync = false)
    }
  }

  DisposableEffect(appCtx, state.hasReadPermission) {
    if (!state.hasReadPermission) {
      onDispose {}
    } else {
      val contentObserver =
        object : ContentObserver(Handler(Looper.getMainLooper())) {
          override fun onChange(selfChange: Boolean) = scheduleRefresh(debounceMs = 350L)
        }
      val _ = runCatching { appCtx.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, contentObserver) }
      val _ = runCatching {
        appCtx.contentResolver.registerContentObserver(
          CalendarRepository.WEARABLE_CALENDAR_CONTENT_URI,
          true,
          contentObserver,
        )
      }
      onDispose {
        val _ = runCatching { appCtx.contentResolver.unregisterContentObserver(contentObserver) }
      }
    }
  }

  val columnState = rememberTransformingLazyColumnState()
  val transformationSpec = rememberTransformationSpec()

  val onRequestPermission = remember(permissionLauncher) { { permissionLauncher.launch(WEAR_CALENDAR_PERMISSIONS) } }
  val onDoneClick = remember(onDone) {
    {
      flushPendingChanges(forceWidgetSync = true)
      onDone()
    }
  }
  val onToggleAll = remember {
    { selectAll: Boolean ->
      if (selectAll) {
        val allIds = state.availableCalendars.mapTo(HashSet(state.availableCalendars.size)) { it.id }
        updateSelection(updatedIds = allIds, turnedOnIds = allIds)
      } else {
        updateSelection(updatedIds = emptySet())
      }
    }
  }
  val onToggleCalendar = remember {
    { calId: Long, turningOn: Boolean ->
      val current = state.selectedCalendarIds
      updateSelection(
        updatedIds = if (turningOn) current + calId else current - calId,
        turnedOnIds = if (turningOn) setOf(calId) else emptySet(),
      )
    }
  }

  AppScaffold {
    ScreenScaffold(
      scrollState = columnState,
      edgeButton = {
        EdgeButton(
          onClick = onDoneClick,
          modifier = Modifier.testTag("wear_settings_done_button"),
        ) {
          Text("Done")
        }
      },
    ) { contentPadding ->
      val hasReadPermission = state.hasReadPermission
      val calendars = state.availableCalendars

      TransformingLazyColumn(
        state = columnState,
        contentPadding = contentPadding,
        modifier = Modifier.fillMaxSize().testTag("wear_settings_list"),
      ) {
        if (!hasReadPermission) {
          item(key = "permission_card", contentType = "permission_card") {
            TitleCard(
              onClick = onRequestPermission,
              title = { Text("Calendar Access") },
              modifier =
                Modifier.fillMaxWidth()
                  .transformedHeight(this, transformationSpec)
                  .minimumVerticalContentPadding(CardDefaults.minimumVerticalListContentPadding)
                  .testTag("grant_calendar_permission_button"),
              transformation = rememberSurfaceTransformation(transformationSpec),
            ) {
              Text("Allow Calendar access to select your system calendars.")
              Button(
                onClick = onRequestPermission,
                icon = { Icon(MaterialLockIcon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = { Text("Allow", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
              )
            }
          }
        }

        item(key = "header_calendars", contentType = "header") {
          ListHeader(
            modifier =
              Modifier.fillMaxWidth()
                .transformedHeight(this, transformationSpec)
                .minimumVerticalContentPadding(ListHeaderDefaults.minimumTopListContentPadding),
            transformation = rememberSurfaceTransformation(transformationSpec),
          ) {
            Text("Choose Calendars", maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }

        if (calendars.isEmpty()) {
          item(key = "no_calendars", contentType = "empty") {
            Text(
              text = "No system calendars found.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
              modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
          }
        } else {
          item(key = "toggle_all_calendars", contentType = "checkbox") {
            WearAllCalendarsCheckbox(
              state = state,
              totalCount = calendars.size,
              transformation = rememberSurfaceTransformation(transformationSpec),
              onCheckedChange = onToggleAll,
              modifier =
                Modifier.fillMaxWidth()
                  .transformedHeight(this, transformationSpec)
                  .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                  .testTag("toggle_all_calendars_checkbox"),
            )
          }

          items(
            items = calendars,
            key = { "cal_${it.id}" },
            contentType = { "checkbox" },
          ) { cal ->
            WearCalendarCheckbox(
              calendar = cal,
              state = state,
              transformation = rememberSurfaceTransformation(transformationSpec),
              onToggle = onToggleCalendar,
              modifier =
                Modifier.fillMaxWidth()
                  .transformedHeight(this, transformationSpec)
                  .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                  .testTag("calendar_item_${cal.id}"),
            )
          }
        }

        item(key = "header_display", contentType = "header") {
          ListHeader(
            modifier =
              Modifier.fillMaxWidth()
                .transformedHeight(this, transformationSpec)
                .minimumVerticalContentPadding(ListHeaderDefaults.minimumTopListContentPadding),
            transformation = rememberSurfaceTransformation(transformationSpec),
          ) {
            Text("Display Options", maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }

        item(key = "opt_all_day", contentType = "switch") {
          WearConfigSwitch(
            label = "Show All Day Events",
            description = "Banners above the grid",
            checkedProvider = { state.config.showAllDayEvents },
            onCheckedChange = { enabled -> updateConfig { it.copy(showAllDayEvents = enabled) } },
            transformation = rememberSurfaceTransformation(transformationSpec),
            modifier =
              Modifier.fillMaxWidth()
                .transformedHeight(this, transformationSpec)
                .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                .testTag("show_all_day_events_switch"),
          )
        }

        item(key = "opt_pin_all_day", contentType = "switch") {
          WearConfigSwitch(
            label = "Pin All Day to Top",
            description = "Fixed in column mode",
            checkedProvider = { if (!state.config.continuousScroll) state.config.pinAllDayEvents else true },
            enabledProvider = { !state.config.continuousScroll },
            onCheckedChange = { pinned -> updateConfig { it.copy(pinAllDayEvents = pinned) } },
            transformation = rememberSurfaceTransformation(transformationSpec),
            modifier =
              Modifier.fillMaxWidth()
                .transformedHeight(this, transformationSpec)
                .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                .testTag("pin_all_day_events_switch"),
          )
        }

        item(key = "opt_compact_header", contentType = "switch") {
          WearConfigSwitch(
            label = "Compact Date Header",
            description = "Compact stacked date badge",
            checkedProvider = { state.config.compactDateHeader },
            onCheckedChange = { compact -> updateConfig { it.copy(compactDateHeader = compact) } },
            transformation = rememberSurfaceTransformation(transformationSpec),
            modifier =
              Modifier.fillMaxWidth()
                .transformedHeight(this, transformationSpec)
                .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                .testTag("compact_date_header_switch"),
          )
        }

        item(key = "opt_week_number", contentType = "switch") {
          WearConfigSwitch(
            label = "Show Week Number",
            description = "ISO week label in gutter",
            checkedProvider = {
              val enabled = !(state.config.continuousScroll && state.config.compactDateHeader)
              if (enabled) state.config.showWeekNumber else false
            },
            enabledProvider = { !(state.config.continuousScroll && state.config.compactDateHeader) },
            onCheckedChange = { show -> updateConfig { it.copy(showWeekNumber = show) } },
            transformation = rememberSurfaceTransformation(transformationSpec),
            modifier =
              Modifier.fillMaxWidth()
                .transformedHeight(this, transformationSpec)
                .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                .testTag("show_week_number_switch"),
          )
        }

        item(key = "opt_multiline_events", contentType = "switch") {
          WearConfigSwitch(
            label = "Multi-line Event Text",
            description = "Wrap overflowing event text",
            checkedProvider = { state.config.allowMultilineEvents },
            onCheckedChange = { allow -> updateConfig { it.copy(allowMultilineEvents = allow) } },
            transformation = rememberSurfaceTransformation(transformationSpec),
            modifier =
              Modifier.fillMaxWidth()
                .transformedHeight(this, transformationSpec)
                .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                .testTag("allow_multiline_events_switch"),
          )
        }

        item(key = "opt_contact_birthdays", contentType = "switch") {
          val contactsCtx = LocalContext.current
          val contactsPermLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
              if (granted) updateConfig { it.copy(showContactBirthdays = true) }
            }
          WearConfigSwitch(
            label = "Contact Birthdays",
            description = "Show birthdays from Contacts",
            checkedProvider = { state.config.showContactBirthdays },
            onCheckedChange = { show ->
              if (show && !hasReadContactsPermission(contactsCtx)) {
                contactsPermLauncher.launch(android.Manifest.permission.READ_CONTACTS)
              } else {
                updateConfig { it.copy(showContactBirthdays = show) }
              }
            },
            transformation = rememberSurfaceTransformation(transformationSpec),
            modifier =
              Modifier.fillMaxWidth()
                .transformedHeight(this, transformationSpec)
                .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                .testTag("show_contact_birthdays_switch"),
          )
        }

        item(key = "opt_hide_month", contentType = "switch") {
          WearConfigSwitch(
            label = "Hide Month Header",
            description = "Omit top month title",
            checkedProvider = { state.config.hideMonthHeader },
            onCheckedChange = { hide -> updateConfig { it.copy(hideMonthHeader = hide) } },
            transformation = rememberSurfaceTransformation(transformationSpec),
            modifier =
              Modifier.fillMaxWidth()
                .transformedHeight(this, transformationSpec)
                .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                .testTag("hide_month_header_switch"),
          )
        }

        item(key = "opt_full_24h", contentType = "switch") {
          WearConfigSwitch(
            label = "Show Full 24 Hours",
            description = "Midnight to midnight",
            checkedProvider = { state.config.showFull24Hours },
            onCheckedChange = { full24 -> updateConfig { it.copy(showFull24Hours = full24) } },
            transformation = rememberSurfaceTransformation(transformationSpec),
            modifier =
              Modifier.fillMaxWidth()
                .transformedHeight(this, transformationSpec)
                .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                .testTag("show_full_24_hours_switch"),
          )
        }

        item(key = "opt_start_now", contentType = "switch") {
          WearConfigSwitch(
            label = "Start at Current Time",
            description = "Today starts 1h before now",
            checkedProvider = { if (state.config.continuousScroll) state.config.startAtCurrentTime else false },
            enabledProvider = { state.config.continuousScroll },
            onCheckedChange = { startNow -> updateConfig { it.copy(startAtCurrentTime = startNow) } },
            transformation = rememberSurfaceTransformation(transformationSpec),
            modifier =
              Modifier.fillMaxWidth()
                .transformedHeight(this, transformationSpec)
                .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding)
                .testTag("start_at_current_time_switch"),
          )
        }

        item(key = "label_days_before", contentType = "subheader") {
          WearValueSubHeader(
            textProvider = { "Days Before Today: ${state.config.daysBeforeToday}" },
            transformation = rememberSurfaceTransformation(transformationSpec),
            modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
          )
        }

        item(key = "slider_days_before", contentType = "slider") {
          WearIntSliderItem(
            valueProvider = { state.config.daysBeforeToday },
            onValueChange = { days -> updateConfig(debounceSaveMs = 150L) { it.copy(daysBeforeToday = days.coerceIn(0, 13)) } },
            modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec).testTag("days_before_today_slider"),
          )
        }

        item(key = "label_days_after", contentType = "subheader") {
          WearValueSubHeader(
            textProvider = { "Days After Today: ${state.config.daysAfterToday}" },
            transformation = rememberSurfaceTransformation(transformationSpec),
            modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
          )
        }

        item(key = "slider_days_after", contentType = "slider") {
          WearIntSliderItem(
            valueProvider = { state.config.daysAfterToday },
            onValueChange = { days -> updateConfig(debounceSaveMs = 150L) { it.copy(daysAfterToday = days.coerceIn(0, 13)) } },
            modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec).testTag("days_after_today_slider"),
          )
        }

        item(key = "label_event_size", contentType = "subheader") {
          WearValueSubHeader(
            textProvider = { "Event Size: ${wearHourHeightDpToPercent(state.config.hourHeightDp).roundToInt()}%" },
            transformation = rememberSurfaceTransformation(transformationSpec),
            modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
          )
        }

        item(key = "slider_event_size", contentType = "slider") {
          WearEventSizeSliderItem(
            hourHeightProvider = { state.config.hourHeightDp },
            onHeightChange = { newHeight, snapped ->
              if (snapped) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              updateConfig(debounceSaveMs = 150L) { it.copy(hourHeightDp = newHeight) }
            },
            modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec).testTag("event_size_slider"),
          )
        }
      }
    }
  }
}

@Composable
private fun TransformingLazyColumnItemScope.rememberSurfaceTransformation(
  spec: TransformationSpec,
): SurfaceTransformation = remember(this, spec) { SurfaceTransformation(spec) }

private data class Quintet(
  val readGranted: Boolean,
  val writeGranted: Boolean,
  val calendars: List<SystemCalendarInfo>,
  val selectedIds: Set<Long>,
  val config: WidgetConfig,
)

@Composable
private fun WearAllCalendarsCheckbox(
  state: WearSettingsState,
  totalCount: Int,
  transformation: SurfaceTransformation,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val selectedCount = state.selectedCalendarIds.size
  val allSelected = totalCount > 0 && selectedCount >= totalCount
  CheckboxButton(
    checked = allSelected,
    onCheckedChange = onCheckedChange,
    label = { Text("All Calendars", maxLines = 1, overflow = TextOverflow.Ellipsis) },
    secondaryLabel = { Text("$selectedCount of $totalCount", maxLines = 1, overflow = TextOverflow.Ellipsis) },
    transformation = transformation,
    modifier = modifier,
  )
}

@Composable
private fun WearCalendarCheckbox(
  calendar: SystemCalendarInfo,
  state: WearSettingsState,
  transformation: SurfaceTransformation,
  onToggle: (Long, Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val checked = calendar.id in state.selectedCalendarIds
  val subtitle =
    if (checked && !calendar.syncEvents && !calendar.isWearSynced) {
      if (state.hasWritePermission) "Syncing calendar events..." else "System sync is off"
    } else {
      calendar.accountName
    }
  val swatchColor = remember(calendar.colorArgb) { Color(calendar.colorArgb) }
  CheckboxButton(
    checked = checked,
    onCheckedChange = { turningOn -> onToggle(calendar.id, turningOn) },
    icon = { Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(swatchColor)) },
    label = { Text(calendar.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    secondaryLabel = { Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    transformation = transformation,
    modifier = modifier,
  )
}

@Composable
private fun WearConfigSwitch(
  label: String,
  description: String? = null,
  checkedProvider: () -> Boolean,
  onCheckedChange: (Boolean) -> Unit,
  transformation: SurfaceTransformation,
  modifier: Modifier = Modifier,
  enabledProvider: () -> Boolean = { true },
) {
  SwitchButton(
    checked = checkedProvider(),
    onCheckedChange = onCheckedChange,
    enabled = enabledProvider(),
    label = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    secondaryLabel = description?.let { text -> { Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
    transformation = transformation,
    modifier = modifier,
  )
}

@Composable
private fun WearValueSubHeader(
  textProvider: () -> String,
  transformation: SurfaceTransformation,
  modifier: Modifier = Modifier,
) {
  ListSubHeader(
    modifier = modifier,
    transformation = transformation,
  ) {
    Text(textProvider(), maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
}

@Composable
private fun WearIntSliderItem(
  valueProvider: () -> Int,
  onValueChange: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  Slider(
    value = valueProvider(),
    onValueChange = onValueChange,
    valueProgression = 0..13,
    segmented = false,
    modifier = modifier,
  )
}

@Composable
private fun WearEventSizeSliderItem(
  hourHeightProvider: () -> Float,
  onHeightChange: (newHeightDp: Float, snappedToAnchor: Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val currentPercent = wearHourHeightDpToPercent(hourHeightProvider())
  Slider(
    value = currentPercent,
    onValueChange = { raw ->
      val clamped = raw.coerceIn(1f, 200f)
      var nearest = WEAR_SNAP_PERCENTS[0]
      var nearestDist = abs(nearest - clamped)
      for (i in 1 until WEAR_SNAP_PERCENTS.size) {
        val candidate = WEAR_SNAP_PERCENTS[i]
        val d = abs(candidate - clamped)
        if (d < nearestDist) {
          nearest = candidate
          nearestDist = d
        }
      }
      val didSnap = nearestDist <= 5f
      val finalPercent = if (didSnap) nearest else clamped
      val hapticTick = didSnap && finalPercent != currentPercent
      onHeightChange(wearPercentToHourHeightDp(finalPercent), hapticTick)
    },
    valueRange = 1f..200f,
    steps = 19,
    segmented = false,
    modifier = modifier,
  )
}

private fun wearPercentToHourHeightDp(percent: Float): Float {
  val p = percent.coerceIn(1f, 200f)
  return if (p <= 100f) MIN_HOUR_HEIGHT_DP + ((p - 1f) / 99f) * (DEFAULT_HOUR_HEIGHT_DP - MIN_HOUR_HEIGHT_DP)
  else DEFAULT_HOUR_HEIGHT_DP + ((p - 100f) / 100f) * (MAX_HOUR_HEIGHT_DP - DEFAULT_HOUR_HEIGHT_DP)
}

@androidx.compose.ui.tooling.preview.Preview(
  name = "Wear OS Settings",
  widthDp = 216,
  heightDp = 216,
  showBackground = true,
  backgroundColor = 0xFF000000,
)
@Composable
private fun WearWidgetSettingsPreview() {
  androidx.wear.compose.material3.MaterialTheme {
    androidx.compose.foundation.layout.Column(
      modifier = Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 12.dp, vertical = 16.dp),
      verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
    ) {
      SwitchButton(
        checked = false,
        onCheckedChange = {},
        label = { Text("24-hour view") },
        secondaryLabel = { Text("Show all 24 hours") },
      )
      SwitchButton(
        checked = true,
        onCheckedChange = {},
        label = { Text("Continuous scroll") },
        secondaryLabel = { Text("Scroll through days") },
      )
    }
  }
}

@androidx.compose.ui.tooling.preview.Preview(
  name = "Wear OS Settings Full",
  widthDp = 216,
  heightDp = 960,
  showBackground = true,
  backgroundColor = 0xFF000000,
)
@Composable
private fun WearWidgetSettingsFullPreview() {
  androidx.wear.compose.material3.MaterialTheme {
    WearWidgetSettingsScreen(onDone = {})
  }
}

private fun wearHourHeightDpToPercent(hourHeightDp: Float): Float {
  val h = hourHeightDp.coerceIn(MIN_HOUR_HEIGHT_DP, MAX_HOUR_HEIGHT_DP)
  return if (h <= DEFAULT_HOUR_HEIGHT_DP) 1f + ((h - MIN_HOUR_HEIGHT_DP) / (DEFAULT_HOUR_HEIGHT_DP - MIN_HOUR_HEIGHT_DP)) * 99f
  else 100f + ((h - DEFAULT_HOUR_HEIGHT_DP) / (MAX_HOUR_HEIGHT_DP - DEFAULT_HOUR_HEIGHT_DP)) * 100f
}
