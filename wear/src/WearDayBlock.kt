@file:Suppress("RestrictedApi")

package com.avaidyam.upnext

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.Text as WearText
import androidx.compose.remote.creation.compose.action.PendingIntentAction
import androidx.compose.remote.creation.compose.state.rc
import androidx.compose.remote.player.compose.RemoteDocumentPlayer
import androidx.compose.remote.player.core.RemoteDocument
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.wear.AssociateWithGlanceWearWidget
import androidx.glance.wear.GlanceWearWidget
import androidx.glance.wear.GlanceWearWidgetService
import androidx.glance.wear.WearWidgetBrush
import androidx.glance.wear.WearWidgetData
import androidx.glance.wear.WearWidgetDocument
import androidx.glance.wear.color
import androidx.glance.wear.core.WearWidgetParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

val wearWidgetScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
val WEAR_CALENDAR_PERMISSIONS = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

private val wearWidgetUpdateMutex = Mutex()
private val wearWidgetUpdateRequests =
  MutableSharedFlow<Pair<Context, Long>>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

@OptIn(FlowPreview::class)
private val wearWidgetDebounceJob by lazy {
  wearWidgetScope.launch {
    wearWidgetUpdateRequests
      .debounce { (_, debounceMs) -> debounceMs }
      .collectLatest { (appCtx, _) ->
        wearWidgetUpdateMutex.withLock { DayBlockWearWidget().triggerUpdateAll(appCtx) }
      }
  }
}

fun wearSettingsIntent(context: Context): Intent =
  Intent(context, WearWidgetSettingsActivity::class.java).apply {
    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
  }

fun triggerWearWidgetsUpdate(context: Context, debounceMs: Long = 0L) {
  wearWidgetDebounceJob.start()
  wearWidgetUpdateRequests.tryEmit((context.applicationContext ?: context) to debounceMs)
}

private suspend fun loadWearTimeline(context: Context): Pair<RemoteDayViewDocument, Int> =
  withContext(Dispatchers.IO) {
    val availableCalendars = CalendarRepository.queryAvailableSystemCalendars(context)
    val availableIds = availableCalendars.map { it.id }.toSet()
    val selectedIds = CalendarRepository.loadSelectedCalendarIds(context, availableCalendarIds = availableIds).intersect(availableIds)
    CalendarRepository.ensureSelectedCalendarsSynced(context, selectedIds, availableCalendars)
    val config = CalendarRepository.loadWidgetConfig(context)
    val events =
      CalendarRepository.querySystemCalendarEventsFor14Days(
        context = context,
        selectedCalendarIds = selectedIds,
        daysBeforeToday = config.daysBeforeToday,
        daysAfterToday = config.daysAfterToday,
        availableCalendars = availableCalendars,
      )
    CalendarRepository.buildDocument(events, config) to selectedIds.size
  }

class DayBlockWearWidget : GlanceWearWidget() {
  override suspend fun provideWidgetData(context: Context, params: WearWidgetParams): WearWidgetData {
    val appCtx = context.applicationContext ?: context
    val scheme = dynamicDarkColorScheme(appCtx)
    val (document, calendarCount) = loadWearTimeline(appCtx)
    val contentWidthDp = (params.widthDp - 2f * params.horizontalPaddingDp).coerceAtLeast(120f)
    return WearWidgetDocument(background = WearWidgetBrush.color(Color.Black.rc)) {
      DayBlockRemoteWidgetContent(
        document = document,
        selectedCalendarsCount = calendarCount,
        scheme = scheme,
        widgetWidthDp = contentWidthDp,
        emptyPromptIntent = ::wearSettingsIntent,
        widgetBgColor = Color.Black,
      )
    }
  }
}

@AssociateWithGlanceWearWidget(DayBlockWearWidget::class)
class DayBlockWearWidgetService : GlanceWearWidgetService() {
  override val widget: GlanceWearWidget = DayBlockWearWidget()
}

private fun BroadcastReceiver.runAsyncWearWork(context: Context) {
  val appCtx = context.applicationContext ?: context
  val pendingResult = goAsync()
  wearWidgetScope.launch {
    try {
      withTimeoutOrNull(9_000L) { DayBlockWearWidget().triggerUpdateAll(appCtx) }
    } finally {
      pendingResult.finish()
    }
  }
}

class WearWidgetUpdateReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) = runAsyncWearWork(context)
}

class WearCalendarProviderChangedReceiver : BroadcastReceiver() {
  companion object {
    private val lastUpdateMs = AtomicLong(0L)
    private const val DEBOUNCE_MS = 1000L
  }

  override fun onReceive(context: Context, intent: Intent?) {
    val now = System.currentTimeMillis()
    val prev = lastUpdateMs.get()
    if (now - prev < DEBOUNCE_MS || !lastUpdateMs.compareAndSet(prev, now)) return
    runAsyncWearWork(context)
  }
}

class WearMainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      val context = LocalContext.current
      val lifecycleOwner = LocalLifecycleOwner.current
      val scheme = remember(context) { dynamicDarkColorScheme(context) }
      var refreshTick by remember { mutableIntStateOf(0) }
      var capturedWidget by remember { mutableStateOf<CapturedRemoteDayWidget?>(null) }

      val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
          refreshTick++
          triggerWearWidgetsUpdate(context)
        }

      LaunchedEffect(Unit) {
        if (!CalendarRepository.hasReadCalendarPermission(context)) {
          permissionLauncher.launch(WEAR_CALENDAR_PERMISSIONS)
        }
      }

      DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
          if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
      }

      Box(modifier = Modifier.fillMaxSize().background(Color.Black).testTag("wear_tile_root")) {
        BoxWithConstraints(
          modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
          val widthDp = maxWidth.value
          val heightDp = maxHeight.value
          LaunchedEffect(widthDp, heightDp, refreshTick) {
            if (widthDp <= 0f || heightDp <= 0f) return@LaunchedEffect
            val appCtx = context.applicationContext ?: context
            val (document, calendarCount) = loadWearTimeline(appCtx)
            capturedWidget =
              withContext(Dispatchers.Default) {
                captureRemoteDayWidget(
                  context = appCtx,
                  document = document,
                  selectedCalendarsCount = calendarCount,
                  scheme = scheme,
                  widgetWidthDp = widthDp,
                  widgetHeightDp = heightDp,
                  emptyPromptIntent = ::wearSettingsIntent,
                  widgetBgColor = Color.Black,
                ).getOrNull()
              }
          }

          capturedWidget?.let { captured ->
            val coreDocument = remember(captured.capturedDocument.bytes) {
              RemoteDocument(captured.capturedDocument.bytes).document
            }
            RemoteDocumentPlayer(
              document = coreDocument,
              documentWidth = captured.widthPx,
              documentHeight = captured.heightPx,
              modifier = Modifier.fillMaxSize(),
              onAction = { actionId, _ ->
                if (!CalendarRepository.hasReadCalendarPermission(context)) {
                  permissionLauncher.launch(WEAR_CALENDAR_PERMISSIONS)
                } else {
                  val idx = actionId - PendingIntentAction.FIRST_ACTION_ID
                  captured.capturedDocument.pendingIntents.get(idx)?.send()
                }
              },
              onNamedAction = { name, value, _ ->
                if (name == PendingIntentAction.ACTION_NAME) {
                  val idx = value?.toString()?.substringBefore('\u001e')?.toIntOrNull()
                  if (idx != null) captured.capturedDocument.pendingIntents.get(idx)?.send()
                }
              },
            )
          }
        }

        // Top edge-hugging '+' button to create a new event.
        WearEdgeButtons(
          scheme = scheme,
          onCreateEvent = {
            val _ = runCatching { context.startActivity(CalendarRepository.buildCreateEventIntent(context)) }
          },
          onOpenOptions = {
            val _ = runCatching { context.startActivity(wearSettingsIntent(context)) }
          },
        )
      }
    }
  }
}

@androidx.compose.runtime.Composable
private fun androidx.compose.foundation.layout.BoxScope.WearEdgeButtons(
  scheme: androidx.compose.material3.ColorScheme,
  onCreateEvent: () -> Unit,
  onOpenOptions: () -> Unit,
) {
  EdgeButton(
    onClick = onCreateEvent,
    modifier = Modifier.align(Alignment.TopCenter).graphicsLayer { rotationZ = 180f },
    buttonSize = EdgeButtonSize.ExtraSmall,
    colors = ButtonDefaults.buttonColors(containerColor = scheme.primaryContainer, contentColor = scheme.onPrimaryContainer),
  ) {
    WearText("+", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.graphicsLayer { rotationZ = 180f })
  }

  EdgeButton(
    onClick = onOpenOptions,
    modifier = Modifier.align(Alignment.BottomCenter),
    buttonSize = EdgeButtonSize.ExtraSmall,
    colors = ButtonDefaults.buttonColors(containerColor = scheme.surfaceContainerHigh, contentColor = scheme.onSurface),
  ) {
    WearText("Options", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
  }
}

@androidx.compose.ui.tooling.preview.Preview(
  name = "Wear OS Edge Buttons",
  widthDp = 216,
  heightDp = 216,
  showBackground = true,
  backgroundColor = 0xFF000000,
)
@androidx.compose.runtime.Composable
private fun WearMainChromePreview() {
  Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
    WearEdgeButtons(
      scheme = androidx.compose.material3.darkColorScheme(),
      onCreateEvent = {},
      onOpenOptions = {},
    )
  }
}

private fun samplePreviewDocument(continuousScroll: Boolean, dayCount: Int): RemoteDayViewDocument {
  val dayLabels = listOf("Fri" to "25", "Sat" to "26", "Sun" to "27", "Mon" to "28")
  val days = (0 until dayCount).map { idx ->
    val (dow, num) = dayLabels[idx % dayLabels.size]
    val events =
      listOf(
        CalendarEvent(systemEventId = idx * 10L + 1, dayIndex = idx, title = "Standup", startHour = 9f, endHour = 9.75f, rawCalendarColor = 0x039BE5),
        CalendarEvent(systemEventId = idx * 10L + 2, dayIndex = idx, title = "Design Review", startHour = 10f, endHour = 11.5f, rawCalendarColor = 0xF6BF26, location = "Room 4B"),
        CalendarEvent(systemEventId = idx * 10L + 3, dayIndex = idx, title = "1:1 Sync", startHour = 10f, endHour = 11f, rawCalendarColor = 0xE67C73),
        CalendarEvent(systemEventId = idx * 10L + 4, dayIndex = idx, title = "Focus Time", startHour = 13f, endHour = 15f, rawCalendarColor = 0x33B679),
      )
    RemoteDayColumnSpec(
      dayIndex = idx,
      headerDayOfWeek = dow,
      headerDayNumber = num,
      dateSubtitle = "$dow $num",
      weekNumberLabel = "W52",
      monthHeaderLabel = if (idx == 0) "December" else null,
      monthHeaderYear = if (idx == 0) "2026" else null,
      showCreateEventButton = idx == 0,
      allDayEvents = if (idx == 0) listOf(CalendarEvent(systemEventId = 99L, dayIndex = 0, title = "Holiday", startHour = 0f, endHour = 24f, rawCalendarColor = 0xF6BF26, isAllDay = true)) else emptyList(),
      windowStartHour = 8,
      windowEndHour = 16,
      placements = computeOverlapPlacements(events),
    )
  }
  return RemoteDayViewDocument(
    currentTimeHour = 9.6f,
    currentTimeFormatted = "9:37",
    days = days,
    compactDateHeader = true,
    continuousScroll = continuousScroll,
    showWeekNumber = false,
    pinAllDayEvents = true,
  )
}

@androidx.compose.runtime.Composable
private fun WidgetRemotePlayerPreviewHost(continuousScroll: Boolean, dayCount: Int, widthDp: Float, heightDp: Float) {
  val context = LocalContext.current
  val scheme = androidx.compose.material3.lightColorScheme()
  val result =
    remember<Result<CapturedRemoteDayWidget>>(continuousScroll, dayCount, widthDp, heightDp) {
      val doc = samplePreviewDocument(continuousScroll, dayCount)
      runCatching {
        kotlinx.coroutines.runBlocking {
          captureRemoteDayWidget(
            context = context,
            document = doc,
            selectedCalendarsCount = 1,
            scheme = scheme,
            widgetWidthDp = widthDp,
            widgetHeightDp = heightDp,
            emptyPromptIntent = { android.content.Intent() },
          ).getOrThrow()
        }
      }
    }
  val captured = result.getOrNull()
  if (captured != null) {
    val coreDocument = remember(captured.capturedDocument.bytes) {
      RemoteDocument(captured.capturedDocument.bytes).document
    }
    RemoteDocumentPlayer(
      document = coreDocument,
      documentWidth = captured.widthPx,
      documentHeight = captured.heightPx,
      modifier = Modifier.fillMaxSize(),
      onAction = { _, _ -> },
      onNamedAction = { _, _, _ -> },
    )
  } else {
    val err = result.exceptionOrNull()
    WearText(
      text = "Capture failed:\n${err?.javaClass?.simpleName}: ${err?.message}\n${err?.stackTraceToString()?.take(400)}",
      color = Color.Red,
      fontSize = 9.sp,
    )
  }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Continuous Scroll 2x3", widthDp = 220, heightDp = 330, showBackground = true)
@androidx.compose.runtime.Composable
private fun WidgetContinuousScroll2x3Preview() {
  WidgetRemotePlayerPreviewHost(continuousScroll = true, dayCount = 1, widthDp = 220f, heightDp = 330f)
}

@androidx.compose.ui.tooling.preview.Preview(name = "Multi Day 4x4", widthDp = 420, heightDp = 420, showBackground = true)
@androidx.compose.runtime.Composable
private fun WidgetMultiDay4x4Preview() {
  WidgetRemotePlayerPreviewHost(continuousScroll = false, dayCount = 4, widthDp = 420f, heightDp = 420f)
}

