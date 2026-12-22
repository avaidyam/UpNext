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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.dynamicDarkColorScheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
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

private fun opaqueSurfaceContainerHighest(context: Context) =
  dynamicDarkColorScheme(context).let { scheme ->
    scheme to Color(scheme.surfaceContainerHighest.toArgb() or -0x1000000)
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
    val (scheme, bgColor) = opaqueSurfaceContainerHighest(appCtx)
    val (document, calendarCount) = loadWearTimeline(appCtx)
    val contentWidthDp = (params.widthDp - 2f * params.horizontalPaddingDp).coerceAtLeast(120f)
    return WearWidgetDocument(background = WearWidgetBrush.color(bgColor.rc)) {
      DayBlockRemoteWidgetContent(
        document = document,
        selectedCalendarsCount = calendarCount,
        scheme = scheme,
        widgetWidthDp = contentWidthDp,
        emptyPromptIntent = ::wearSettingsIntent,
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
      val (scheme, bgColor) = remember(context) { opaqueSurfaceContainerHighest(context) }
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

      Box(modifier = Modifier.fillMaxSize().background(bgColor).testTag("wear_tile_root")) {
        BoxWithConstraints(
          modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
          val widthDp = maxWidth.value
          val heightDp = maxHeight.value
          LaunchedEffect(widthDp, heightDp, refreshTick) {
            if (widthDp <= 0f || heightDp <= 0f) return@LaunchedEffect
            val (document, calendarCount) = loadWearTimeline(context.applicationContext ?: context)
            capturedWidget =
              captureRemoteDayWidget(
                context = context,
                document = document,
                selectedCalendarsCount = calendarCount,
                scheme = scheme,
                widgetWidthDp = widthDp,
                widgetHeightDp = heightDp,
                emptyPromptIntent = ::wearSettingsIntent,
              ).getOrNull()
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
