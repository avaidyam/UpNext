package com.avaidyam.upnext

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DayBlockUiState(
  val hasReadPermission: Boolean = false,
  val hasWritePermission: Boolean = false,
  val availableCalendars: List<SystemCalendarInfo> = emptyList(),
  val selectedCalendarIds: Set<Long> = emptySet(),
  val config: WidgetConfig = WidgetConfig(),
)

class WidgetSettingsActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
    overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
    enableEdgeToEdge()

    val appWidgetId =
      intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        ?: AppWidgetManager.INVALID_APPWIDGET_ID

    if (CalendarRepository.isValidWidgetId(appWidgetId)) {
      setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
    }

    setContent {
      DayBlockExpressiveTheme {
        FloatingWidgetSettingsSheet(
          appWidgetId = appWidgetId,
          onDismissComplete = {
            finish()
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
          },
        )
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
fun FloatingWidgetSettingsSheet(
  appWidgetId: Int,
  onDismissComplete: () -> Unit,
) {
  val context = LocalContext.current
  val appCtx = remember(context) { context.appContext() }
  val lifecycleOwner = LocalLifecycleOwner.current
  val coroutineScope = rememberCoroutineScope()
  val targetWidgetIds = remember(appWidgetId) { if (CalendarRepository.isValidWidgetId(appWidgetId)) intArrayOf(appWidgetId) else null }
  var uiState by remember { mutableStateOf(DayBlockUiState()) }

  fun syncRemoteWidget() {
    appWidgetScope.launch { updateDayBlockAppWidgets(appCtx, appWidgetIds = targetWidgetIds) }
  }

  fun refresh(syncIds: Set<Long> = emptySet(), forceSync: Boolean = false) {
    coroutineScope.launch {
      val readGranted = CalendarRepository.hasReadCalendarPermission(appCtx)
      val writeGranted = CalendarRepository.hasWriteCalendarPermission(appCtx)
      val config = CalendarRepository.loadWidgetConfig(appCtx, appWidgetId)
      val (calendars, validSelectedIds) =
        withContext(Dispatchers.IO) {
          var cals = if (readGranted) CalendarRepository.queryAvailableSystemCalendars(appCtx) else emptyList()
          val availableIdSet = cals.map { it.id }.toSet()
          val selected = CalendarRepository.loadSelectedCalendarIds(appCtx, appWidgetId, availableIdSet).intersect(availableIdSet)
          val toSync = if (syncIds.isNotEmpty()) syncIds else selected
          if (readGranted && toSync.isNotEmpty() && CalendarRepository.ensureSelectedCalendarsSynced(appCtx, toSync, cals, forceSync)) {
            cals = CalendarRepository.queryAvailableSystemCalendars(appCtx)
          }
          cals to selected
        }
      uiState = DayBlockUiState(readGranted, writeGranted, calendars, validSelectedIds, config)
      syncRemoteWidget()
    }
  }

  fun updateSelection(updatedIds: Set<Long>, syncIds: Set<Long> = emptySet()) {
    CalendarRepository.saveSelectedCalendarIds(appCtx, updatedIds, appWidgetId)
    uiState = uiState.copy(selectedCalendarIds = updatedIds)
    refresh(syncIds = syncIds, forceSync = syncIds.isNotEmpty())
  }

  fun updateConfig(transform: (WidgetConfig) -> WidgetConfig) {
    val updated = transform(uiState.config).normalized()
    CalendarRepository.saveWidgetConfig(appCtx, updated, appWidgetId)
    uiState = uiState.copy(config = updated)
    syncRemoteWidget()
  }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
      refresh()
      scheduleWidgetPreviewUpdate(appCtx)
    }

  LaunchedEffect(appWidgetId) {
    if (!CalendarRepository.hasReadCalendarPermission(appCtx)) {
      permissionLauncher.launch(CALENDAR_PERMISSIONS)
    } else {
      refresh()
    }
  }

  DisposableEffect(appCtx, lifecycleOwner, appWidgetId) {
    val contentObserver =
      object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
      }
    if (CalendarRepository.hasReadCalendarPermission(appCtx)) {
      val _ = runCatching { appCtx.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, contentObserver) }
    }
    val lifecycleObserver = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) refresh()
    }
    lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
    onDispose {
      val _ = runCatching { appCtx.contentResolver.unregisterContentObserver(contentObserver) }
      lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
    }
  }

  FloatingBottomSheet(
    onDismissStart = ::syncRemoteWidget,
    onDismissComplete = onDismissComplete,
  ) {
    if (!uiState.hasReadPermission) {
      CalendarPermissionCard { permissionLauncher.launch(CALENDAR_PERMISSIONS) }
    }

    CalendarSelectionCard(
      availableCalendars = uiState.availableCalendars,
      selectedIds = uiState.selectedCalendarIds,
      hasWritePermission = uiState.hasWritePermission,
      onToggleCalendar = { calId ->
        val current = uiState.selectedCalendarIds
        val turningOn = calId !in current
        updateSelection(
          updatedIds = if (turningOn) current + calId else current - calId,
          syncIds = if (turningOn) setOf(calId) else emptySet(),
        )
      },
      onSelectAll = {
        val allIds = uiState.availableCalendars.map { it.id }.toSet()
        updateSelection(allIds, allIds)
      },
      onClearAll = { updateSelection(emptySet()) },
    )

    DisplayOptionsCard(
      config = uiState.config,
      onUpdateConfig = ::updateConfig,
    )
  }
}

@Composable
fun CalendarSelectionCard(
  availableCalendars: List<SystemCalendarInfo>,
  selectedIds: Set<Long>,
  hasWritePermission: Boolean,
  onToggleCalendar: (Long) -> Unit,
  onSelectAll: () -> Unit,
  onClearAll: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val selectAllState =
    when {
      availableCalendars.isEmpty() || selectedIds.isEmpty() -> ToggleableState.Off
      availableCalendars.all { it.id in selectedIds } -> ToggleableState.On
      else -> ToggleableState.Indeterminate
    }

  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainer, contentColor = scheme.onSurface),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(end = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("Choose Calendars", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (availableCalendars.isNotEmpty()) {
          TriStateCheckbox(
            state = selectAllState,
            onClick = { if (selectAllState == ToggleableState.On) onClearAll() else onSelectAll() },
            modifier = Modifier.testTag("toggle_all_calendars_checkbox"),
          )
        }
      }

      Spacer(Modifier.height(8.dp))

      if (availableCalendars.isEmpty()) {
        Text(
          text = "No system calendars found.",
          style = MaterialTheme.typography.bodyMedium,
          color = scheme.onSurfaceVariant,
          modifier = Modifier.padding(vertical = 8.dp),
        )
      } else {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          for (cal in availableCalendars) {
            val checked = cal.id in selectedIds
            Surface(
              onClick = { onToggleCalendar(cal.id) },
              shape = MaterialTheme.shapes.small,
              color = if (checked) scheme.secondaryContainer.copy(alpha = 0.65f) else scheme.surfaceContainerHigh,
              modifier = Modifier.fillMaxWidth().testTag("calendar_item_${cal.id}"),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(Color(cal.colorArgb)))
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = cal.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = cal.accountName,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  if (checked && !cal.syncEvents) {
                    Text(
                      text = if (hasWritePermission) "Syncing calendar events..." else "System sync is off — enable Sync in Calendar app",
                      style = MaterialTheme.typography.labelSmall,
                      color = scheme.primary,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }
                Checkbox(checked = checked, onCheckedChange = { onToggleCalendar(cal.id) })
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun OptionSwitchRow(
  title: String,
  description: String? = null,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  rowTestTag: String,
  switchTestTag: String,
  enabled: Boolean = true,
) {
  val scheme = MaterialTheme.colorScheme
  val alpha = if (enabled) 1f else 0.45f
  Surface(
    onClick = { if (enabled) onCheckedChange(!checked) },
    enabled = enabled,
    shape = MaterialTheme.shapes.small,
    color = scheme.surfaceContainerHigh,
    modifier = Modifier.fillMaxWidth().testTag(rowTestTag),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Bold,
          color = scheme.onSurface.copy(alpha = alpha),
        )
        if (description != null) {
          Text(
            text = description,
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant.copy(alpha = alpha),
          )
        }
      }
      Switch(
        checked = checked,
        onCheckedChange = { if (enabled) onCheckedChange(it) },
        enabled = enabled,
        modifier = Modifier.testTag(switchTestTag),
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OptionSliderRow(
  title: String,
  description: String? = null,
  valueText: String,
  value: Float,
  onValueChange: (Float) -> Unit,
  valueRange: ClosedFloatingPointRange<Float>,
  steps: Int = 0,
  onValueChangeFinished: () -> Unit,
  sliderTestTag: String,
) {
  val scheme = MaterialTheme.colorScheme
  // Keep SliderState in sync when the caller snaps or resets the value (e.g. Event Size anchors).
  val sliderState = remember(steps, valueRange) { SliderState(value = value, steps = steps, trackRange = valueRange) }
  LaunchedEffect(value) {
    if (sliderState.value != value) sliderState.value = value
  }
  Surface(shape = MaterialTheme.shapes.small, color = scheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Text(valueText, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = scheme.primary)
      }
      if (description != null) {
        Text(
          text = description,
          style = MaterialTheme.typography.labelSmall,
          color = scheme.onSurfaceVariant,
        )
      }
      Slider(
        state = sliderState,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        modifier = Modifier.fillMaxWidth().testTag(sliderTestTag),
      )
    }
  }
}

@Composable
fun DisplayOptionsCard(
  config: WidgetConfig,
  onUpdateConfig: ((WidgetConfig) -> WidgetConfig) -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  var sliderEventSizePercent by remember(config.hourHeightDp) { mutableFloatStateOf(hourHeightDpToPercent(config.hourHeightDp)) }
  var sliderDaysBefore by remember(config.daysBeforeToday) { mutableFloatStateOf(config.daysBeforeToday.toFloat()) }
  var sliderDaysAfter by remember(config.daysAfterToday) { mutableFloatStateOf(config.daysAfterToday.toFloat()) }
  val haptics = LocalHapticFeedback.current
  val snapPercents = listOf(1f, 100f, 200f)

  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainer, contentColor = scheme.onSurface),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("Display Options", style = MaterialTheme.typography.titleMedium)

      OptionSwitchRow(
        title = "Show All Day Events",
        description = "Display all-day banners above the timed grid.",
        checked = config.showAllDayEvents,
        onCheckedChange = { enabled -> onUpdateConfig { it.copy(showAllDayEvents = enabled) } },
        rowTestTag = "show_all_day_events_row",
        switchTestTag = "show_all_day_events_switch",
      )

      val pinAllDayEnabled = !config.continuousScroll
      OptionSwitchRow(
        title = "Pin All Day Events to Top",
        description = "Keep all-day banners fixed while scrolling column mode.",
        checked = if (pinAllDayEnabled) config.pinAllDayEvents else true,
        onCheckedChange = { pinned -> onUpdateConfig { it.copy(pinAllDayEvents = pinned) } },
        rowTestTag = "pin_all_day_events_row",
        switchTestTag = "pin_all_day_events_switch",
        enabled = pinAllDayEnabled,
      )

      OptionSwitchRow(
        title = "Continuous Scroll",
        description = "Stack days vertically instead of side-by-side columns.",
        checked = config.continuousScroll,
        onCheckedChange = { continuous -> onUpdateConfig { it.copy(continuousScroll = continuous) } },
        rowTestTag = "continuous_scroll_row",
        switchTestTag = "continuous_scroll_switch",
      )

      OptionSwitchRow(
        title = "Compact Date Header",
        description = "Show a compact stacked date badge in the header or time gutter.",
        checked = config.compactDateHeader,
        onCheckedChange = { compact -> onUpdateConfig { it.copy(compactDateHeader = compact) } },
        rowTestTag = "compact_date_header_row",
        switchTestTag = "compact_date_header_switch",
      )

      val weekNumberEnabled = !(config.continuousScroll && config.compactDateHeader)
      OptionSwitchRow(
        title = "Show Week Number",
        description = "Display the ISO week label (e.g. W12) in the gutter.",
        checked = if (weekNumberEnabled) config.showWeekNumber else false,
        onCheckedChange = { show -> onUpdateConfig { it.copy(showWeekNumber = show) } },
        rowTestTag = "show_week_number_row",
        switchTestTag = "show_week_number_switch",
        enabled = weekNumberEnabled,
      )

      OptionSwitchRow(
        title = "Multi-line Event Text",
        description = "Wrap overflowing event text onto multiple lines; when off, text clips without ellipses.",
        checked = config.allowMultilineEvents,
        onCheckedChange = { allow -> onUpdateConfig { it.copy(allowMultilineEvents = allow) } },
        rowTestTag = "allow_multiline_events_row",
        switchTestTag = "allow_multiline_events_switch",
      )

      val contactsCtx = LocalContext.current
      val contactsPermLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
          if (granted) onUpdateConfig { it.copy(showContactBirthdays = true) }
        }
      OptionSwitchRow(
        title = "Show Contact Birthdays",
        description = "Display birthdays from your Contacts as all-day events.",
        checked = config.showContactBirthdays,
        onCheckedChange = { show ->
          if (show && !hasReadContactsPermission(contactsCtx)) {
            contactsPermLauncher.launch(android.Manifest.permission.READ_CONTACTS)
          } else {
            onUpdateConfig { it.copy(showContactBirthdays = show) }
          }
        },
        rowTestTag = "show_contact_birthdays_row",
        switchTestTag = "show_contact_birthdays_switch",
      )

      OptionSwitchRow(
        title = "Hide Month Header",
        description = "Omit the month title and add-event button at the top.",
        checked = config.hideMonthHeader,
        onCheckedChange = { hide -> onUpdateConfig { it.copy(hideMonthHeader = hide) } },
        rowTestTag = "hide_month_header_row",
        switchTestTag = "hide_month_header_switch",
      )

      OptionSwitchRow(
        title = "Show Full 24 Hours",
        description = "Show midnight to midnight instead of trimming empty hours.",
        checked = config.showFull24Hours,
        onCheckedChange = { full24 -> onUpdateConfig { it.copy(showFull24Hours = full24) } },
        rowTestTag = "show_full_24_hours_row",
        switchTestTag = "show_full_24_hours_switch",
      )

      OptionSwitchRow(
        title = "Start at Current Time",
        description = "Begin today's timeline one hour before now in continuous scroll.",
        checked = if (config.continuousScroll) config.startAtCurrentTime else false,
        onCheckedChange = { startNow -> onUpdateConfig { it.copy(startAtCurrentTime = startNow) } },
        rowTestTag = "start_at_current_time_row",
        switchTestTag = "start_at_current_time_switch",
        enabled = config.continuousScroll,
      )

      OptionSliderRow(
        title = "Days Before Today",
        description = "How many past days to include in the timeline.",
        valueText = sliderDaysBefore.roundToInt().toString(),
        value = sliderDaysBefore,
        onValueChange = { sliderDaysBefore = it },
        valueRange = 0f..13f,
        steps = 12,
        onValueChangeFinished = { onUpdateConfig { it.copy(daysBeforeToday = sliderDaysBefore.roundToInt().coerceIn(0, 13)) } },
        sliderTestTag = "days_before_today_slider",
      )

      OptionSliderRow(
        title = "Days After Today",
        description = "How many upcoming days to include in the timeline.",
        valueText = sliderDaysAfter.roundToInt().toString(),
        value = sliderDaysAfter,
        onValueChange = { sliderDaysAfter = it },
        valueRange = 0f..13f,
        steps = 12,
        onValueChangeFinished = { onUpdateConfig { it.copy(daysAfterToday = sliderDaysAfter.roundToInt().coerceIn(0, 13)) } },
        sliderTestTag = "days_after_today_slider",
      )

      OptionSliderRow(
        title = "Event Size",
        description = "Scale the vertical height of each hour row (snaps at 100%).",
        valueText = "${sliderEventSizePercent.roundToInt()}%",
        value = sliderEventSizePercent,
        onValueChange = { raw ->
          val clamped = raw.coerceIn(1f, 200f)
          val nearest = snapPercents.minByOrNull { abs(it - clamped) }
          val snapped = if (nearest != null && abs(nearest - clamped) <= 4f) nearest else clamped
          if (snapped in snapPercents && snapped != sliderEventSizePercent) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          }
          sliderEventSizePercent = snapped
        },
        valueRange = 1f..200f,
        onValueChangeFinished = { onUpdateConfig { it.copy(hourHeightDp = percentToHourHeightDp(sliderEventSizePercent)) } },
        sliderTestTag = "event_size_slider",
      )
    }
  }
}

private fun percentToHourHeightDp(percent: Float): Float {
  val p = percent.coerceIn(1f, 200f)
  return if (p <= 100f) MIN_HOUR_HEIGHT_DP + ((p - 1f) / 99f) * (DEFAULT_HOUR_HEIGHT_DP - MIN_HOUR_HEIGHT_DP)
  else DEFAULT_HOUR_HEIGHT_DP + ((p - 100f) / 100f) * (MAX_HOUR_HEIGHT_DP - DEFAULT_HOUR_HEIGHT_DP)
}

private fun hourHeightDpToPercent(hourHeightDp: Float): Float {
  val h = hourHeightDp.coerceIn(MIN_HOUR_HEIGHT_DP, MAX_HOUR_HEIGHT_DP)
  return if (h <= DEFAULT_HOUR_HEIGHT_DP) 1f + ((h - MIN_HOUR_HEIGHT_DP) / (DEFAULT_HOUR_HEIGHT_DP - MIN_HOUR_HEIGHT_DP)) * 99f
  else 100f + ((h - DEFAULT_HOUR_HEIGHT_DP) / (MAX_HOUR_HEIGHT_DP - DEFAULT_HOUR_HEIGHT_DP)) * 100f
}

@Composable
fun CalendarPermissionCard(onGrantClick: () -> Unit) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    colors =
      CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
      ),
  ) {
    Row(
      modifier = Modifier.padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(MaterialLockIcon, contentDescription = null, modifier = Modifier.size(22.dp))
      Text("Allow Calendar access to select your system calendars.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
      Button(onClick = onGrantClick, shape = MaterialTheme.shapes.small, modifier = Modifier.testTag("grant_calendar_permission_button")) {
        Text("Allow", fontWeight = FontWeight.Bold)
      }
    }
  }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Phone Permission Card", widthDp = 360, showBackground = true)
@Composable
private fun CalendarPermissionCardPreview() {
  DayBlockExpressiveTheme {
    Box(modifier = Modifier.padding(16.dp)) { CalendarPermissionCard(onGrantClick = {}) }
  }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Phone Display Options", widthDp = 360, heightDp = 640, showBackground = true)
@Composable
private fun DisplayOptionsCardPreview() {
  DayBlockExpressiveTheme {
    Box(modifier = Modifier.padding(16.dp)) {
      DisplayOptionsCard(
        config = WidgetConfig(),
        onUpdateConfig = {},
      )
    }
  }
}
