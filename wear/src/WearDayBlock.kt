@file:Suppress("RestrictedApi")

package com.avaidyam.upnext

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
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
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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

      val view = LocalView.current
      val rotaryFocusRequester = remember { FocusRequester() }
      LaunchedEffect(Unit) { rotaryFocusRequester.requestFocus() }

      Box(modifier = Modifier.fillMaxSize().background(Color.Black).testTag("wear_tile_root")) {
        BoxWithConstraints(
          modifier =
            Modifier.fillMaxSize()
              .windowInsetsPadding(WindowInsets.safeDrawing)
              .onRotaryScrollEvent { event ->
                val dy = -event.verticalScrollPixels
                val cx = view.width / 2f
                val cy = view.height / 2f
                val now = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, cx, cy, 0)
                val move = MotionEvent.obtain(now, now + 1, MotionEvent.ACTION_MOVE, cx, cy + dy, 0)
                val up = MotionEvent.obtain(now, now + 2, MotionEvent.ACTION_UP, cx, cy + dy, 0)
                view.dispatchTouchEvent(down)
                view.dispatchTouchEvent(move)
                view.dispatchTouchEvent(up)
                down.recycle()
                move.recycle()
                up.recycle()
                true
              }
              .focusRequester(rotaryFocusRequester)
              .focusable(),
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
                  isWearEdgeButtons = true,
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
  val darkScheme = androidx.compose.material3.darkColorScheme()
  Box(
    modifier =
      Modifier.fillMaxSize()
        .clip(androidx.compose.foundation.shape.CircleShape)
        .background(Color.Black),
  ) {
    WidgetRemotePlayerPreviewHost(
      continuousScroll = true,
      dayCount = 1,
      widthDp = 216f,
      heightDp = 216f,
      scheme = darkScheme,
      widgetBgColor = Color.Black,
      isWearEdgeButtons = true,
    )
  }
}

private fun samplePreviewDocument(
  continuousScroll: Boolean,
  dayCount: Int,
  compactDateHeader: Boolean = false,
  allowMultilineEvents: Boolean = false,
): RemoteDayViewDocument {
  val expressive = EXPRESSIVE_EVENT_COLORS.values.distinct()
  val events =
    listOf(
      CalendarEvent(systemEventId = 1, dayIndex = 0, title = "Standup", startHour = 9f, endHour = 9.75f, rawCalendarColor = expressive[14], isRepeating = true),
      CalendarEvent(systemEventId = 2, dayIndex = 0, title = "Design Review", startHour = 10f, endHour = 11.5f, rawCalendarColor = expressive[7], location = "Room 4B"),
      CalendarEvent(systemEventId = 3, dayIndex = 0, title = "1:1 Sync", startHour = 10f, endHour = 11f, rawCalendarColor = expressive[2], isRepeating = true),
      CalendarEvent(systemEventId = 4, dayIndex = 0, title = "Lunch Break", startHour = 12f, endHour = 13f, rawCalendarColor = expressive[12]),
      CalendarEvent(systemEventId = 5, dayIndex = 0, title = "Focus Time", startHour = 13.5f, endHour = 15.5f, rawCalendarColor = expressive[17], isRepeating = true),
      CalendarEvent(systemEventId = 6, dayIndex = 0, title = "Release Prep", startHour = 14.25f, endHour = 15.25f, rawCalendarColor = expressive[4]),
      CalendarEvent(systemEventId = 99L, dayIndex = 0, title = "Holiday", startHour = 0f, endHour = 24f, rawCalendarColor = expressive[7], isAllDay = true),
      CalendarEvent(systemEventId = 11, dayIndex = 1, title = "Morning Run", startHour = 8f, endHour = 9f, rawCalendarColor = expressive[11], isRepeating = true),
      CalendarEvent(systemEventId = 12, dayIndex = 1, title = "Brunch w/ Alex", startHour = 10.5f, endHour = 12f, rawCalendarColor = expressive[1], location = "Cafe Sol"),
      CalendarEvent(systemEventId = 13, dayIndex = 1, title = "Errands", startHour = 13f, endHour = 14.5f, rawCalendarColor = expressive[22]),
      CalendarEvent(systemEventId = 14, dayIndex = 1, title = "Movie Night", startHour = 15f, endHour = 16f, rawCalendarColor = expressive[20], inviteStatus = InviteStatus.TENTATIVE),
      CalendarEvent(systemEventId = 101L, dayIndex = 1, title = "Alex's Bday", startHour = 0f, endHour = 24f, rawCalendarColor = expressive[13], isAllDay = true, isRepeating = true, isBirthday = true),
      CalendarEvent(systemEventId = 21, dayIndex = 2, title = "Coffee & Reading", startHour = 8.5f, endHour = 10f, rawCalendarColor = expressive[21]),
      CalendarEvent(systemEventId = 22, dayIndex = 2, title = "Family Call", startHour = 11f, endHour = 12f, rawCalendarColor = expressive[16], isRepeating = true),
      CalendarEvent(systemEventId = 23, dayIndex = 2, title = "Meal Prep", startHour = 13f, endHour = 15f, rawCalendarColor = expressive[10]),
      CalendarEvent(systemEventId = 24, dayIndex = 2, title = "Old Hold", startHour = 13.75f, endHour = 14.5f, rawCalendarColor = expressive[3], inviteStatus = InviteStatus.DECLINED),
      CalendarEvent(systemEventId = 100L, dayIndex = 2, title = "Pay Rent", startHour = 0f, endHour = 24f, rawCalendarColor = expressive[0], isAllDay = true, isRepeating = true),
      CalendarEvent(systemEventId = 31, dayIndex = 3, title = "Standup", startHour = 9f, endHour = 9.75f, rawCalendarColor = expressive[14], isRepeating = true),
      CalendarEvent(systemEventId = 32, dayIndex = 3, title = "Sprint Planning", startHour = 10f, endHour = 11.5f, rawCalendarColor = expressive[15], location = "Main Conf"),
      CalendarEvent(systemEventId = 33, dayIndex = 3, title = "Tech Talk", startHour = 10.75f, endHour = 12f, rawCalendarColor = expressive[13]),
      CalendarEvent(systemEventId = 34, dayIndex = 3, title = "Dentist", startHour = 13f, endHour = 14f, rawCalendarColor = expressive[18], location = "Downtown"),
      CalendarEvent(systemEventId = 35, dayIndex = 3, title = "Deep Work", startHour = 14.5f, endHour = 16f, rawCalendarColor = expressive[12]),
    )
  val config =
    WidgetConfig(
      daysBeforeToday = 0,
      daysAfterToday = (dayCount - 1).coerceAtLeast(0),
      compactDateHeader = compactDateHeader,
      continuousScroll = continuousScroll,
      showWeekNumber = true,
      pinAllDayEvents = true,
      allowMultilineEvents = allowMultilineEvents,
    )
  return CalendarRepository.buildDocument(
    events = events.filter { it.dayIndex < dayCount },
    config = config,
    currentTimeHour = 9.6f,
  )
}

@androidx.compose.runtime.Composable
private fun WidgetRemotePlayerPreviewHost(
  continuousScroll: Boolean,
  dayCount: Int,
  widthDp: Float,
  heightDp: Float,
  scheme: androidx.compose.material3.ColorScheme = androidx.compose.material3.lightColorScheme(),
  widgetBgColor: Color? = null,
  isWearEdgeButtons: Boolean = false,
  compactDateHeader: Boolean = false,
  allowMultilineEvents: Boolean = false,
) {
  val context = LocalContext.current
  val result =
    remember<Result<CapturedRemoteDayWidget>>(
      continuousScroll,
      dayCount,
      widthDp,
      heightDp,
      scheme,
      widgetBgColor,
      isWearEdgeButtons,
      compactDateHeader,
      allowMultilineEvents,
    ) {
      val doc = samplePreviewDocument(continuousScroll, dayCount, compactDateHeader, allowMultilineEvents)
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
            widgetBgColor = widgetBgColor,
            isWearEdgeButtons = isWearEdgeButtons,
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
  WidgetRemotePlayerPreviewHost(
    continuousScroll = true,
    dayCount = 1,
    widthDp = 220f,
    heightDp = 330f,
    compactDateHeader = true,
  )
}

@androidx.compose.ui.tooling.preview.Preview(name = "Multi Day 4x6", widthDp = 420, heightDp = 640, showBackground = true)
@androidx.compose.runtime.Composable
private fun WidgetMultiDay4x6Preview() {
  WidgetRemotePlayerPreviewHost(
    continuousScroll = false,
    dayCount = 4,
    widthDp = 420f,
    heightDp = 640f,
    allowMultilineEvents = true,
  )
}

@androidx.compose.ui.tooling.preview.Preview(name = "Widget Showcase Grid", widthDp = 720, heightDp = 1364, showBackground = true)
@androidx.compose.runtime.Composable
private fun WidgetShowcaseGridPreview() {
  val bgBrush =
    androidx.compose.ui.graphics.Brush.linearGradient(
      colors = listOf(Color(0xFFE8E6E1), Color(0xFFD5D7DC), Color(0xFFC9CDD4)),
    )
  val cardShape = RoundedCornerShape(24.dp)
  val lightScheme = androidx.compose.material3.lightColorScheme()
  val darkScheme = androidx.compose.material3.darkColorScheme()

  Box(
    modifier = Modifier.fillMaxSize().background(bgBrush).padding(28.dp),
    contentAlignment = Alignment.Center,
  ) {
    androidx.compose.foundation.layout.Column(
      verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(28.dp),
    ) {
      val baseContext = LocalContext.current
      for (scheme in listOf(lightScheme, darkScheme)) {
        val isDark = scheme === darkScheme
        val themedContext =
          remember(baseContext, isDark) {
            val config = android.content.res.Configuration(baseContext.resources.configuration)
            val nightMode =
              if (isDark) {
                android.content.res.Configuration.UI_MODE_NIGHT_YES
              } else {
                android.content.res.Configuration.UI_MODE_NIGHT_NO
              }
            config.uiMode = (config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
            baseContext.createConfigurationContext(config)
          }
        androidx.compose.runtime.CompositionLocalProvider(LocalContext provides themedContext) {
          androidx.compose.foundation.layout.Row(
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.Top,
          ) {
            Box(modifier = Modifier.size(220.dp, 330.dp).clip(cardShape)) {
              WidgetRemotePlayerPreviewHost(
                continuousScroll = true,
                dayCount = 1,
                widthDp = 220f,
                heightDp = 330f,
                scheme = scheme,
                compactDateHeader = true,
              )
            }
            Box(modifier = Modifier.size(420.dp, 640.dp).clip(cardShape)) {
              WidgetRemotePlayerPreviewHost(
                continuousScroll = false,
                dayCount = 4,
                widthDp = 420f,
                heightDp = 640f,
                scheme = scheme,
                allowMultilineEvents = true,
              )
            }
          }
        }
      }
    }
  }
}



