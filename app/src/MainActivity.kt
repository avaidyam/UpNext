@file:Suppress("RestrictedApi")

package com.avaidyam.upnext

import android.Manifest
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.widget.RemoteViews
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.BundleCompat
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// ============================================================================
// 1. MATERIAL 3 EXPRESSIVE THEME
// ============================================================================

val CALENDAR_PERMISSIONS = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

private val GoogleSansDeviceFamily = DeviceFontFamilyName("google-sans")

val GoogleSansFontFamily: FontFamily =
  FontFamily(
    listOf(
      FontWeight.Normal,
      FontWeight.Medium,
      FontWeight.SemiBold,
      FontWeight.Bold,
      FontWeight.ExtraBold,
      FontWeight.Black,
    ).map { Font(familyName = GoogleSansDeviceFamily, weight = it) }
  )

private fun Typography.withFontFamily(fontFamily: FontFamily): Typography =
  copy(
    displayLarge = displayLarge.copy(fontFamily = fontFamily),
    displayMedium = displayMedium.copy(fontFamily = fontFamily),
    displaySmall = displaySmall.copy(fontFamily = fontFamily),
    headlineLarge = headlineLarge.copy(fontFamily = fontFamily),
    headlineMedium = headlineMedium.copy(fontFamily = fontFamily),
    headlineSmall = headlineSmall.copy(fontFamily = fontFamily),
    titleLarge = titleLarge.copy(fontFamily = fontFamily),
    titleMedium = titleMedium.copy(fontFamily = fontFamily),
    titleSmall = titleSmall.copy(fontFamily = fontFamily),
    bodyLarge = bodyLarge.copy(fontFamily = fontFamily),
    bodyMedium = bodyMedium.copy(fontFamily = fontFamily),
    bodySmall = bodySmall.copy(fontFamily = fontFamily),
    labelLarge = labelLarge.copy(fontFamily = fontFamily),
    labelMedium = labelMedium.copy(fontFamily = fontFamily),
    labelSmall = labelSmall.copy(fontFamily = fontFamily),
  )

val ExpressiveTypography =
  Typography(
    displayMedium = TextStyle(fontWeight = FontWeight.Black, fontSize = 36.sp, lineHeight = 40.sp, letterSpacing = (-0.8).sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 20.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.4.sp),
  ).withFontFamily(GoogleSansFontFamily)

val ExpressiveShapes =
  Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
  )

fun resolveSystemColorScheme(
  context: Context,
  isDark: Boolean =
    (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES,
): ColorScheme = if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DayBlockExpressiveTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  content: @Composable () -> Unit,
) {
  MaterialExpressiveTheme(
    colorScheme = resolveSystemColorScheme(LocalContext.current, isDark = darkTheme),
    typography = ExpressiveTypography,
    shapes = ExpressiveShapes,
    content = content,
  )
}

// ============================================================================
// 2. ANDROID APP WIDGET PROVIDER & REMOTE COMPOSE DRAW INSTRUCTIONS DELIVERY
// ============================================================================

private const val TAG_WIDGET = "DayBlockWidget"
val appWidgetScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private val widgetUpdateMutex = Mutex()

fun Context.appContext(): Context = applicationContext ?: this

private val lastPreviewPublishMs = AtomicLong(0L)
private const val PREVIEW_DEBOUNCE_MS = 30_000L

fun scheduleWidgetPreviewUpdate(context: Context) {
  val now = System.currentTimeMillis()
  val prev = lastPreviewPublishMs.get()
  if (now - prev < PREVIEW_DEBOUNCE_MS || !lastPreviewPublishMs.compareAndSet(prev, now)) return
  val appCtx = context.appContext()
  appWidgetScope.launch { publishDefaultWidgetPreview(appCtx) }
}

private fun BroadcastReceiver.runAsyncWidgetWork(block: suspend () -> Unit) {
  val pendingResult = goAsync()
  appWidgetScope.launch {
    try {
      // Stay under Android's 10s BroadcastReceiver ANR limit.
      withTimeoutOrNull(9_000L) { block() }
    } finally {
      pendingResult.finish()
    }
  }
}

private fun resolveWidgetSizeCandidatesDp(options: Bundle?): List<SizeF> =
  options
    ?.let { runCatching { BundleCompat.getParcelableArrayList(it, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java) }.getOrNull() }
    .orEmpty()
    .filter { it.width >= 100f && it.height >= 100f }
    .distinctBy { (it.width * 10f).roundToInt() to (it.height * 10f).roundToInt() }
    .take(4)
    .ifEmpty { listOf(SizeF(320f, 360f)) }

private fun buildFallbackTextRemoteViews(context: Context, message: String): RemoteViews =
  RemoteViews(context.packageName, android.R.layout.simple_list_item_1).apply {
    setTextViewText(android.R.id.text1, message)
  }

suspend fun updateDayBlockAppWidgets(
  context: Context,
  appWidgetManager: AppWidgetManager = AppWidgetManager.getInstance(context.appContext()),
  appWidgetIds: IntArray? = null,
) = widgetUpdateMutex.withLock {
  val appCtx = context.appContext()
  val targetIds =
    appWidgetIds
      ?: runCatching {
        appWidgetManager.getAppWidgetIds(ComponentName(appCtx, DayBlockWidgetReceiver::class.java))
      }.getOrNull() ?: intArrayOf()

  if (targetIds.isEmpty()) return@withLock

  val scheme = resolveSystemColorScheme(appCtx)
  val currentTimeHour = CalendarRepository.currentSystemTimeHour()
  val availableCalendars = withContext(Dispatchers.IO) { CalendarRepository.queryAvailableSystemCalendars(appCtx) }
  val availableCalendarIds = availableCalendars.map { it.id }.toSet()

  withContext(Dispatchers.IO) {
    val allSelectedIds =
      targetIds.filter(CalendarRepository::isValidWidgetId).flatMapTo(mutableSetOf()) {
        CalendarRepository.loadSelectedCalendarIds(appCtx, it, availableCalendarIds)
      }
    CalendarRepository.ensureSelectedCalendarsSynced(appCtx, allSelectedIds, availableCalendars)
  }

  data class EventQueryKey(val calendarIds: Set<Long>, val daysBefore: Int, val daysAfter: Int)
  val eventCache = mutableMapOf<EventQueryKey, List<CalendarEvent>>()

  for (appWidgetId in targetIds) {
    if (!CalendarRepository.isValidWidgetId(appWidgetId)) continue

    val selectedCalendars = CalendarRepository.loadSelectedCalendarIds(appCtx, appWidgetId, availableCalendarIds)
    val config = CalendarRepository.loadWidgetConfig(appCtx, appWidgetId)
    val events =
      eventCache.getOrPut(EventQueryKey(selectedCalendars, config.daysBeforeToday, config.daysAfterToday)) {
        withContext(Dispatchers.IO) {
          CalendarRepository.querySystemCalendarEventsFor14Days(appCtx, selectedCalendars, config.daysBeforeToday, config.daysAfterToday)
        }
      }
    val allEvents =
      if (config.showContactBirthdays) {
        events + withContext(Dispatchers.IO) { queryContactBirthdays(appCtx, config.daysBeforeToday, config.daysAfterToday) }
      } else {
        events
      }

    val document = CalendarRepository.buildDocument(allEvents, config, currentTimeHour)
    val options = runCatching { appWidgetManager.getAppWidgetOptions(appWidgetId) }.getOrNull()
    val sizeCandidates = resolveWidgetSizeCandidatesDp(options)

    val capturedBySize = LinkedHashMap<SizeF, RemoteViews>(sizeCandidates.size)
    var fallbackErrorMsg: String? = null
    for (size in sizeCandidates) {
      captureRemoteDayWidget(appCtx, document, selectedCalendars.size, scheme, size.width, size.height, appWidgetId)
        .onSuccess { capturedBySize[size] = buildDrawInstructionRemoteViews(it.capturedDocument) }
        .onFailure { err ->
          fallbackErrorMsg = "Capture error: ${err.message ?: err::class.java.simpleName}"
          Log.e(TAG_WIDGET, "Failed updating appWidgetId=$appWidgetId size=$size", err)
        }
    }

    val remoteViewsToApply =
      when {
        capturedBySize.size > 1 -> RemoteViews(capturedBySize)
        capturedBySize.isNotEmpty() -> capturedBySize.values.first()
        else -> buildFallbackTextRemoteViews(appCtx, fallbackErrorMsg ?: "Capture failed")
      }

    runCatching { appWidgetManager.updateAppWidget(appWidgetId, remoteViewsToApply) }
      .onFailure { Log.e(TAG_WIDGET, "appWidgetManager.updateAppWidget failed for id=$appWidgetId", it) }
  }
}

private suspend fun captureDefaultPreviewRemoteViews(context: Context): RemoteViews? {
  val appCtx = context.appContext()
  val calendarIds =
    withContext(Dispatchers.IO) { CalendarRepository.queryAvailableSystemCalendars(appCtx).map { it.id }.toSet() }
  val events =
    withContext(Dispatchers.IO) { CalendarRepository.querySystemCalendarEventsFor14Days(appCtx, calendarIds) }
  return captureRemoteDayWidget(
    context = appCtx,
    document = CalendarRepository.buildDocument(events),
    selectedCalendarsCount = calendarIds.size,
    scheme = resolveSystemColorScheme(appCtx),
    widgetWidthDp = 310f,
    widgetHeightDp = 320f,
    appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID,
  ).getOrNull()?.let { RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(it.capturedDocument.bytes)).build()) }
}

suspend fun publishDefaultWidgetPreview(context: Context): Boolean {
  val appCtx = context.appContext()
  val previewRv = captureDefaultPreviewRemoteViews(appCtx) ?: return false
  val provider = ComponentName(appCtx, DayBlockWidgetReceiver::class.java)
  return runCatching {
    AppWidgetManager.getInstance(appCtx).setWidgetPreview(provider, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, previewRv)
  }.onFailure { Log.w(TAG_WIDGET, "setWidgetPreview failed", it) }.getOrDefault(false)
}

class DayBlockWidgetReceiver : AppWidgetProvider() {
  override fun onEnabled(context: Context) {
    runAsyncWidgetWork { publishDefaultWidgetPreview(context) }
  }

  override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
    runAsyncWidgetWork {
      updateDayBlockAppWidgets(context, appWidgetManager, appWidgetIds)
      publishDefaultWidgetPreview(context)
    }
  }

  override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
    runAsyncWidgetWork { updateDayBlockAppWidgets(context, appWidgetManager, intArrayOf(appWidgetId)) }
  }

  override fun onDeleted(context: Context, appWidgetIds: IntArray) {
    appWidgetIds.forEach { CalendarRepository.clearWidgetSettings(context, it) }
  }
}

class WidgetUpdateReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    runAsyncWidgetWork {
      updateDayBlockAppWidgets(context)
      publishDefaultWidgetPreview(context)
    }
  }
}

class CalendarProviderChangedReceiver : BroadcastReceiver() {
  companion object {
    private val lastUpdateTimestamp = AtomicLong(0L)
    private const val DEBOUNCE_WINDOW_MS = 1000L
  }

  override fun onReceive(context: Context, intent: Intent?) {
    val now = System.currentTimeMillis()
    val prev = lastUpdateTimestamp.get()
    if (now - prev < DEBOUNCE_WINDOW_MS || !lastUpdateTimestamp.compareAndSet(prev, now)) return
    runAsyncWidgetWork { updateDayBlockAppWidgets(context) }
  }
}

// ============================================================================
// 3. MAIN ACTIVITY
// ============================================================================

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent { DayBlockExpressiveTheme { AddWidgetLauncherScreen() } }
  }
}

@Composable
fun AddWidgetLauncherScreen() {
  val context = LocalContext.current
  val uiScope = rememberCoroutineScope()
  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
      scheduleWidgetPreviewUpdate(context)
    }

  LaunchedEffect(Unit) {
    if (!CalendarRepository.hasReadCalendarPermission(context)) {
      permissionLauncher.launch(CALENDAR_PERMISSIONS)
    } else {
      scheduleWidgetPreviewUpdate(context)
    }
  }

  Surface(
    modifier = Modifier.fillMaxSize(),
    color = MaterialTheme.colorScheme.background,
    contentColor = MaterialTheme.colorScheme.onBackground,
  ) {
    Box(
      modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp),
      contentAlignment = Alignment.Center,
    ) {
      Button(
        onClick = {
          uiScope.launch {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val provider = ComponentName(context, DayBlockWidgetReceiver::class.java)
            val extras =
              captureDefaultPreviewRemoteViews(context)?.let {
                Bundle().apply { putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, it) }
              }
            val pinned =
              appWidgetManager.isRequestPinAppWidgetSupported &&
                runCatching { appWidgetManager.requestPinAppWidget(provider, extras, null) }.getOrDefault(false)
            if (!pinned) {
              Toast.makeText(context, "Long-press your home screen -> Widgets -> Up Next", Toast.LENGTH_LONG).show()
            }
          }
        },
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
        modifier = Modifier.heightIn(min = 52.dp).testTag("add_widget_button"),
      ) {
        Icon(MaterialAddIcon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Add Widget", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      }
    }
  }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Phone Launcher", widthDp = 360, heightDp = 640, showBackground = true)
@Composable
private fun AddWidgetLauncherPreview() {
  DayBlockExpressiveTheme {
    Surface(
      modifier = Modifier.fillMaxSize(),
      color = MaterialTheme.colorScheme.background,
      contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
      Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Button(onClick = {}, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp), modifier = Modifier.heightIn(min = 52.dp)) {
          Icon(MaterialAddIcon, contentDescription = null, modifier = Modifier.size(20.dp))
          Spacer(Modifier.width(8.dp))
          Text("Add Widget", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
      }
    }
  }
}
