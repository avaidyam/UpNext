package com.avaidyam.upnext

import android.Manifest
import android.accounts.Account
import android.appwidget.AppWidgetManager
import android.content.ContentProviderClient
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// ============================================================================
// CALENDAR MODELS, TIMELINE LAYOUT ENGINE & SYSTEM CALENDAR REPOSITORY
// ============================================================================

const val DEFAULT_HOUR_HEIGHT_DP = 56f
const val MIN_HOUR_HEIGHT_DP = 32f
const val MAX_HOUR_HEIGHT_DP = 96f

private const val SIMULTANEOUS_START_THRESHOLD_HOURS = 0.34f
private val UNACCEPTED_ATTENDEE_STATUSES =
  setOf(
    CalendarContract.Attendees.ATTENDEE_STATUS_INVITED,
    CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
  )

@Immutable
@Serializable
data class WidgetConfig(
  val showAllDayEvents: Boolean = true,
  val daysBeforeToday: Int = 0,
  val daysAfterToday: Int = 13,
  val compactDateHeader: Boolean = true,
  val continuousScroll: Boolean = true,
  val showWeekNumber: Boolean = false,
  val pinAllDayEvents: Boolean = true,
  val hideMonthHeader: Boolean = false,
  val showFull24Hours: Boolean = false,
  val startAtCurrentTime: Boolean = false,
  val allowMultilineEvents: Boolean = false,
  val hourHeightDp: Float = DEFAULT_HOUR_HEIGHT_DP,
) {
  fun normalized(): WidgetConfig =
    copy(
      daysBeforeToday = daysBeforeToday.coerceIn(0, 13),
      daysAfterToday = daysAfterToday.coerceIn(0, 13),
      hourHeightDp = hourHeightDp.coerceIn(MIN_HOUR_HEIGHT_DP, MAX_HOUR_HEIGHT_DP),
    )
}

@Immutable
data class SystemCalendarInfo(
  val id: Long,
  val displayName: String,
  val accountName: String,
  val colorArgb: Int,
  val accountType: String = "",
  val syncEvents: Boolean = true,
  val isWearSynced: Boolean = false,
  val isPrimary: Boolean = false,
)

enum class InviteStatus { ACCEPTED, TENTATIVE, DECLINED }

data class CalendarEvent(
  val systemEventId: Long = 0L,
  val dayIndex: Int,
  val title: String,
  val startHour: Float,
  val endHour: Float,
  val rawCalendarColor: Int? = null,
  val calendarColor: Int? = null,
  val isAllDay: Boolean = false,
  val location: String = "",
  val beginMillis: Long = 0L,
  val endMillis: Long = 0L,
  val isRepeating: Boolean = false,
  val isBirthday: Boolean = false,
  val inviteStatus: InviteStatus = InviteStatus.ACCEPTED,
) {
  val durationHours: Float
    get() = (endHour - startHour).coerceAtLeast(0.25f)

  fun formattedTimeRange(): String = "${formatHourAmPm(startHour)} - ${formatHourAmPm(endHour)}"

  companion object {
    fun formatHourAmPm(hourFloat: Float): String {
      val totalMinutes = (hourFloat * 60f).roundToInt().coerceIn(0, 24 * 60)
      val h24 = (totalMinutes / 60) % 24
      val min = totalMinutes % 60
      val h12 = if (h24 % 12 == 0) 12 else h24 % 12
      val suffix = if (h24 >= 12) "PM" else "AM"
      return if (min == 0) "$h12 $suffix" else String.format(Locale.US, "%d:%02d %s", h12, min, suffix)
    }
  }
}

data class OverlapPlacement(
  val event: CalendarEvent,
  val totalColumns: Int,
  val xFractionStart: Float,
  val xFractionWidth: Float,
  val zIndex: Float,
)

data class NativeEventBlockGeometry(
  val placement: OverlapPlacement,
  val xOffsetDp: Float,
  val yOffsetDp: Float,
  val widthDp: Float,
  val heightDp: Float,
)

data class RemoteDayColumnSpec(
  val dayIndex: Int,
  val headerDayOfWeek: String,
  val headerDayNumber: String,
  val dateSubtitle: String,
  val weekNumberLabel: String = "",
  val dayStartMillis: Long = 0L,
  val monthHeaderLabel: String? = null,
  val monthHeaderYear: String? = null,
  val showCreateEventButton: Boolean = false,
  val allDayEvents: List<CalendarEvent> = emptyList(),
  val windowStartHour: Int,
  val windowEndHour: Int,
  val placements: List<OverlapPlacement>,
) {
  fun computeNativeEventGeometries(
    gutterWidthDp: Float,
    gridWidthDp: Float,
    hourHeightDp: Float,
  ): List<NativeEventBlockGeometry> {
    val usableGridWidthDp = gridWidthDp.coerceAtLeast(64f)
    return placements.mapNotNull { placement ->
      val ev = placement.event
      val clippedStart = ev.startHour.coerceIn(windowStartHour.toFloat(), windowEndHour.toFloat())
      val clippedEnd = ev.endHour.coerceIn(windowStartHour.toFloat(), windowEndHour.toFloat())
      if (clippedEnd <= clippedStart + 0.01f) return@mapNotNull null

      val yTopDp = (clippedStart - windowStartHour) * hourHeightDp + 1f
      val yBottomDp = (clippedEnd - windowStartHour) * hourHeightDp - 1f
      NativeEventBlockGeometry(
        placement = placement,
        xOffsetDp = gutterWidthDp + placement.xFractionStart * usableGridWidthDp,
        yOffsetDp = yTopDp,
        widthDp = (placement.xFractionWidth * usableGridWidthDp).coerceAtLeast(34f),
        heightDp = max(yBottomDp - yTopDp, 26f),
      )
    }
  }
}

data class RemoteDayViewDocument(
  val currentTimeHour: Float,
  val currentTimeFormatted: String,
  val days: List<RemoteDayColumnSpec>,
  val compactDateHeader: Boolean = true,
  val continuousScroll: Boolean = true,
  val showWeekNumber: Boolean = false,
  val pinAllDayEvents: Boolean = true,
  val allowMultilineEvents: Boolean = false,
  val hourHeightDp: Float = DEFAULT_HOUR_HEIGHT_DP,
)

/**
 * Full-Duration Overlap Layout Engine:
 * - Events whose titles would overlap (within 20 minutes, or vertically closer than the
 *   rendered title+padding height at the current hourHeightDp) split into equal columns.
 * - Subsequent overlapping events cascade slightly to keep earlier headers readable and tappable.
 */
fun computeOverlapPlacements(
  dayEvents: List<CalendarEvent>,
  hourHeightDp: Float = DEFAULT_HOUR_HEIGHT_DP,
): List<OverlapPlacement> {
  val timedEvents =
    dayEvents
      .filter { !it.isAllDay }
      .sortedWith(compareBy<CalendarEvent> { it.startHour }.thenByDescending { it.durationHours })

  if (timedEvents.isEmpty()) return emptyList()

  // Split side-by-side whenever the next event would cover the prior event's title + padding.
  val titleOverlapThresholdHours =
    max(SIMULTANEOUS_START_THRESHOLD_HOURS, 28f / hourHeightDp.coerceAtLeast(MIN_HOUR_HEIGHT_DP))

  val placements = mutableListOf<OverlapPlacement>()
  var cluster = mutableListOf<CalendarEvent>()
  var clusterMaxEnd = -1f

  fun layoutCluster(clusterEvents: List<CalendarEvent>) {
    if (clusterEvents.isEmpty()) return
    if (clusterEvents.size == 1) {
      placements.add(OverlapPlacement(clusterEvents[0], totalColumns = 1, xFractionStart = 0f, xFractionWidth = 1f, zIndex = 1f))
      return
    }

    val simGroups = mutableListOf<MutableList<CalendarEvent>>()
    for (ev in clusterEvents) {
      val lastGroup = simGroups.lastOrNull()
      if (lastGroup != null && abs(ev.startHour - lastGroup.first().startHour) < titleOverlapThresholdHours) {
        lastGroup.add(ev)
      } else {
        simGroups.add(mutableListOf(ev))
      }
    }

    val activePriorEndHours = mutableListOf<Float>()
    simGroups.forEachIndexed { groupIdx, group ->
      val groupStart = group.first().startHour
      activePriorEndHours.removeAll { it <= groupStart + 0.02f }

      val leftInset = (activePriorEndHours.size * 0.06f).coerceAtMost(0.15f)
      val eachWidth = (1f - leftInset).coerceAtLeast(0.85f) / group.size.toFloat()

      group.forEachIndexed { colIdx, ev ->
        placements.add(
          OverlapPlacement(
            event = ev,
            totalColumns = group.size,
            xFractionStart = leftInset + colIdx * eachWidth,
            xFractionWidth = eachWidth,
            zIndex = (groupIdx + 1) + colIdx * 0.1f,
          )
        )
      }
      activePriorEndHours.add(group.maxOf { it.endHour })
    }
  }

  for (ev in timedEvents) {
    if (cluster.isEmpty() || ev.startHour < clusterMaxEnd - 0.01f) {
      cluster.add(ev)
      clusterMaxEnd = max(clusterMaxEnd, ev.endHour)
    } else {
      layoutCluster(cluster)
      cluster = mutableListOf(ev)
      clusterMaxEnd = ev.endHour
    }
  }
  layoutCluster(cluster)
  return placements.sortedBy { it.zIndex }
}

fun formatHourParts12(hour24: Int): Pair<String, String> =
  (if (hour24 % 12 == 0) 12 else hour24 % 12).toString() to if (hour24 in 12..23) "PM" else "AM"

object CalendarRepository {
  private const val TAG_CALENDAR_REPO = "CalendarRepo"
  private const val PREFS_NAME = "dayblock_system_prefs"
  private const val KEY_SELECTED_CALENDARS = "selected_calendar_ids_v2"
  private const val KEY_WIDGET_CONFIG = "widget_config_json_v1"

  const val WEARABLE_CALENDAR_AUTHORITY = "com.google.android.wearable.provider.calendar"
  val WEARABLE_CALENDAR_CONTENT_URI: Uri = Uri.parse("content://$WEARABLE_CALENDAR_AUTHORITY")
  private val WEARABLE_CALENDARS_URI: Uri = Uri.withAppendedPath(WEARABLE_CALENDAR_CONTENT_URI, "calendars")
  private val WEARABLE_INSTANCES_URI: Uri = Uri.withAppendedPath(WEARABLE_CALENDAR_CONTENT_URI, "instances/when")
  private val WEARABLE_EVENTS_URI: Uri = Uri.withAppendedPath(WEARABLE_CALENDAR_CONTENT_URI, "events")
  private val WEARABLE_ATTENDEES_URI: Uri = Uri.withAppendedPath(WEARABLE_CALENDAR_CONTENT_URI, "attendees")

  private const val WEAR_CALENDAR_ID_FLAG = Long.MIN_VALUE
  const val BIRTHDAYS_CALENDAR_ID = -1L
  private const val DEFAULT_CALENDAR_COLOR = 0xFF4CAF50.toInt()
  private const val SYNC_REQUEST_COOLDOWN_MS = 60_000L
  private val lastSyncRequestMsByAccount = ConcurrentHashMap<String, Long>()

  private data class PendingInviteMeta(val selfEmailsLower: Set<String>, val organizerLower: String)

  private data class EventDedupeKey(
    val dayIndex: Int,
    val isAllDay: Boolean,
    val beginMillis: Long,
    val endMillis: Long,
    val normalizedTitle: String,
  )

  fun isWearCalendarId(encodedId: Long): Boolean = encodedId < 0L && encodedId != BIRTHDAYS_CALENDAR_ID

  private fun encodeWearCalendarId(rawId: Long): Long = rawId.coerceAtLeast(0L) or WEAR_CALENDAR_ID_FLAG

  private fun decodeWearCalendarId(encodedId: Long): Long = encodedId and Long.MAX_VALUE

  private fun hasPermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

  fun hasReadCalendarPermission(context: Context): Boolean =
    hasPermission(context, Manifest.permission.READ_CALENDAR)

  fun hasWriteCalendarPermission(context: Context): Boolean =
    hasPermission(context, Manifest.permission.WRITE_CALENDAR)

  private val configJson = Json { ignoreUnknownKeys = true }

  fun currentSystemTimeHour(): Float =
    LocalTime.now().let { it.hour + it.minute / 60f + it.second / 3600f }

  fun currentSystemTimeFormatted(): String =
    LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm", Locale.getDefault()))

  fun isValidWidgetId(appWidgetId: Int): Boolean =
    appWidgetId > 0 && appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID

  private fun widgetKey(baseKey: String, appWidgetId: Int): String =
    if (isValidWidgetId(appWidgetId)) "${baseKey}_w_$appWidgetId" else baseKey

  private fun prefs(context: Context) =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun clearWidgetSettings(context: Context, appWidgetId: Int) {
    if (!isValidWidgetId(appWidgetId)) return
    prefs(context).edit {
      remove(widgetKey(KEY_SELECTED_CALENDARS, appWidgetId))
      remove(widgetKey(KEY_WIDGET_CONFIG, appWidgetId))
    }
  }

  fun loadSelectedCalendarIds(
    context: Context,
    appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
    availableCalendarIds: Set<Long>? = null,
  ): Set<Long> {
    val p = prefs(context)
    val key = widgetKey(KEY_SELECTED_CALENDARS, appWidgetId)
    if (!p.contains(key)) {
      return availableCalendarIds ?: queryAvailableSystemCalendars(context).map { it.id }.toSet()
    }
    return (p.getStringSet(key, emptySet()) ?: emptySet()).mapNotNull { it.toLongOrNull() }.toSet()
  }

  fun saveSelectedCalendarIds(
    context: Context,
    ids: Set<Long>,
    appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
  ) {
    prefs(context).edit {
      putStringSet(widgetKey(KEY_SELECTED_CALENDARS, appWidgetId), ids.map { it.toString() }.toSet())
    }
  }

  fun loadWidgetConfig(
    context: Context,
    appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
  ): WidgetConfig {
    val raw = prefs(context).getString(widgetKey(KEY_WIDGET_CONFIG, appWidgetId), null) ?: return WidgetConfig()
    return runCatching { configJson.decodeFromString<WidgetConfig>(raw).normalized() }
      .getOrDefault(WidgetConfig())
  }

  fun saveWidgetConfig(
    context: Context,
    config: WidgetConfig,
    appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
  ) {
    prefs(context).edit {
      putString(widgetKey(KEY_WIDGET_CONFIG, appWidgetId), configJson.encodeToString(config.normalized()))
    }
  }

  private fun Cursor.optNonEmpty(col: Int): String? =
    if (col >= 0 && !isNull(col)) {
      getString(col)?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    } else null

  private fun Cursor.optIntOrNull(col: Int): Int? =
    if (col >= 0 && !isNull(col)) getInt(col) else null

  private fun Cursor.optLongOrNull(col: Int): Long? =
    if (col >= 0 && !isNull(col)) getLong(col) else null

  private fun Cursor.optLongOrDefault(col: Int, default: Long): Long =
    optLongOrNull(col) ?: default

  private fun queryWearProviderSafe(
    client: ContentProviderClient,
    uri: Uri,
    preferredProjection: Array<String>?,
  ): Cursor? {
    if (preferredProjection != null) {
      val preferred = runCatching { client.query(uri, preferredProjection, null, null, null) }.getOrNull()
      if (preferred != null) return preferred
    }
    return runCatching { client.query(uri, null, null, null, null) }.getOrNull()
  }

  private fun queryStandardCalendars(context: Context): List<SystemCalendarInfo> {
    val list = mutableListOf<SystemCalendarInfo>()
    val projection =
      arrayOf(
        CalendarContract.Calendars._ID,
        CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
        CalendarContract.Calendars.ACCOUNT_NAME,
        CalendarContract.Calendars.ACCOUNT_TYPE,
        CalendarContract.Calendars.CALENDAR_COLOR,
        CalendarContract.Calendars.SYNC_EVENTS,
        CalendarContract.Calendars.IS_PRIMARY,
      )
    val _ = runCatching {
      context.contentResolver
        .query(
          CalendarContract.Calendars.CONTENT_URI,
          projection,
          null,
          null,
          "${CalendarContract.Calendars.ACCOUNT_NAME} ASC, ${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} ASC",
        )
        ?.use { cursor ->
          val idCol = cursor.getColumnIndex(CalendarContract.Calendars._ID)
          val nameCol = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
          val accCol = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_NAME)
          val accTypeCol = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_TYPE)
          val colorCol = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_COLOR)
          val syncCol = cursor.getColumnIndex(CalendarContract.Calendars.SYNC_EVENTS)
          val primaryCol = cursor.getColumnIndex(CalendarContract.Calendars.IS_PRIMARY)

          while (cursor.moveToNext()) {
            val id = cursor.optLongOrNull(idCol) ?: continue
            list.add(
              SystemCalendarInfo(
                id = id,
                displayName = cursor.optNonEmpty(nameCol) ?: "Calendar #$id",
                accountName = cursor.optNonEmpty(accCol) ?: "Local Account",
                colorArgb = cursor.optIntOrNull(colorCol) ?: DEFAULT_CALENDAR_COLOR,
                accountType = cursor.optNonEmpty(accTypeCol).orEmpty(),
                syncEvents = (cursor.optIntOrNull(syncCol) ?: 1) != 0,
                isWearSynced = false,
                isPrimary = (cursor.optIntOrNull(primaryCol) ?: 0) != 0,
              )
            )
          }
        }
    }
    return list
  }

  private fun queryWearableSyncedCalendars(context: Context): List<SystemCalendarInfo> {
    val client =
      runCatching { context.contentResolver.acquireUnstableContentProviderClient(WEARABLE_CALENDAR_AUTHORITY) }
        .getOrNull() ?: return emptyList()

    val byRawId = LinkedHashMap<Long, SystemCalendarInfo>()
    client.use { provider ->
      // 1) Try Wear provider's /calendars table directly (when exposed on the device).
      val calProjection =
        arrayOf(
          CalendarContract.Calendars._ID,
          CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
          CalendarContract.Calendars.ACCOUNT_NAME,
          CalendarContract.Calendars.ACCOUNT_TYPE,
          CalendarContract.Calendars.CALENDAR_COLOR,
        )
      queryWearProviderSafe(provider, WEARABLE_CALENDARS_URI, calProjection)?.use { cursor ->
        val idCol = cursor.getColumnIndex(CalendarContract.Calendars._ID).takeIf { it >= 0 }
          ?: cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_ID)
        val nameCol = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME).takeIf { it >= 0 }
          ?: cursor.getColumnIndex(CalendarContract.Calendars.NAME)
        val accCol = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_NAME).takeIf { it >= 0 }
          ?: cursor.getColumnIndex(CalendarContract.Calendars.OWNER_ACCOUNT)
        val accTypeCol = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_TYPE)
        val colorCol = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_COLOR)

        while (cursor.moveToNext()) {
          val rawId = cursor.optLongOrNull(idCol) ?: continue
          val displayName = cursor.optNonEmpty(nameCol) ?: cursor.optNonEmpty(accCol) ?: "Synced Calendar #$rawId"
          val accountName = cursor.optNonEmpty(accCol) ?: "Watch Sync"
          byRawId[rawId] =
            SystemCalendarInfo(
              id = encodeWearCalendarId(rawId),
              displayName = displayName,
              accountName = accountName,
              colorArgb = cursor.optIntOrNull(colorCol)?.takeIf { it != 0 } ?: DEFAULT_CALENDAR_COLOR,
              accountType = cursor.optNonEmpty(accTypeCol).orEmpty(),
              syncEvents = true,
              isWearSynced = true,
            )
        }
      }

      // 2) Fallback: Wear OS's WearableCalendarContract frequently exposes /instances/when without /calendars.
      // Discover synced calendars from instances across a wide window (-14d..+30d).
      if (byRawId.isEmpty()) {
        val nowMs = System.currentTimeMillis()
        val discoveryUri =
          WEARABLE_INSTANCES_URI.buildUpon().apply {
            ContentUris.appendId(this, nowMs - 14L * 24 * 3600_000L)
            ContentUris.appendId(this, nowMs + 30L * 24 * 3600_000L)
          }.build()
        val discoveryProjection =
          arrayOf(
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Instances.OWNER_ACCOUNT,
            CalendarContract.Instances.CALENDAR_COLOR,
            CalendarContract.Instances.DISPLAY_COLOR,
          )
        queryWearProviderSafe(provider, discoveryUri, discoveryProjection)?.use { cursor ->
          collectCalendarsFromRows(cursor, byRawId)
        }
      }

      // 3) Secondary fallback: inspect /events table if /calendars and /instances/when returned nothing.
      if (byRawId.isEmpty()) {
        queryWearProviderSafe(provider, WEARABLE_EVENTS_URI, null)?.use { cursor ->
          collectCalendarsFromRows(cursor, byRawId)
        }
      }
    }

    return byRawId.values.sortedWith(
      compareBy<SystemCalendarInfo> { it.accountName.lowercase(Locale.ROOT) }
        .thenBy { it.displayName.lowercase(Locale.ROOT) }
    )
  }

  private fun collectCalendarsFromRows(
    cursor: Cursor,
    outByRawId: MutableMap<Long, SystemCalendarInfo>,
  ) {
    val calIdCol = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_ID)
    val displayNameCol = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
    val accCol = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_NAME)
    val ownerCol = cursor.getColumnIndex(CalendarContract.Instances.OWNER_ACCOUNT)
    val calColorCol = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_COLOR)
    val displayColorCol = cursor.getColumnIndex(CalendarContract.Instances.DISPLAY_COLOR)
    val evColorCol = cursor.getColumnIndex(CalendarContract.Instances.EVENT_COLOR)

    while (cursor.moveToNext()) {
      val rawId = cursor.optLongOrNull(calIdCol) ?: 0L
      val existing = outByRawId[rawId]
      val displayName =
        cursor.optNonEmpty(displayNameCol)
          ?: cursor.optNonEmpty(ownerCol)
          ?: cursor.optNonEmpty(accCol)
          ?: if (rawId > 0L) "Synced Calendar #$rawId" else "Synced Calendar"
      val accountName =
        cursor.optNonEmpty(accCol)
          ?: cursor.optNonEmpty(ownerCol)
          ?: "Watch Sync"
      val colorArgb =
        cursor.optIntOrNull(calColorCol)?.takeIf { it != 0 }
          ?: cursor.optIntOrNull(displayColorCol)?.takeIf { it != 0 }
          ?: cursor.optIntOrNull(evColorCol)?.takeIf { it != 0 }
          ?: DEFAULT_CALENDAR_COLOR

      if (existing == null) {
        outByRawId[rawId] =
          SystemCalendarInfo(
            id = encodeWearCalendarId(rawId),
            displayName = displayName,
            accountName = accountName,
            colorArgb = colorArgb,
            accountType = "wear_sync",
            syncEvents = true,
            isWearSynced = true,
          )
      } else if (existing.colorArgb == DEFAULT_CALENDAR_COLOR && colorArgb != DEFAULT_CALENDAR_COLOR) {
        outByRawId[rawId] = existing.copy(colorArgb = colorArgb)
      }
    }
  }

  fun queryAvailableSystemCalendars(context: Context): List<SystemCalendarInfo> {
    if (!hasReadCalendarPermission(context)) return emptyList()
    val standardCalendars = queryStandardCalendars(context)
    val wearCalendars = queryWearableSyncedCalendars(context)
    val birthdaysEntry =
      SystemCalendarInfo(
        id = BIRTHDAYS_CALENDAR_ID,
        displayName = "Birthdays",
        accountName = "Synced from calendars",
        colorArgb = DEFAULT_CALENDAR_COLOR,
      )
    if (wearCalendars.isEmpty()) return standardCalendars + birthdaysEntry
    if (standardCalendars.isEmpty()) return wearCalendars + birthdaysEntry

    val standardKeys =
      standardCalendars.map {
        it.displayName.lowercase(Locale.ROOT) to it.accountName.lowercase(Locale.ROOT)
      }.toSet()

    val labeledWearCalendars =
      wearCalendars.map { cal ->
        val key = cal.displayName.lowercase(Locale.ROOT) to cal.accountName.lowercase(Locale.ROOT)
        if (key in standardKeys) cal.copy(accountName = "${cal.accountName} (Watch Sync)") else cal
      }
    return standardCalendars + labeledWearCalendars + birthdaysEntry
  }

  /**
   * Shared/secondary calendars often default to `SYNC_EVENTS = 0` in Android's CalendarProvider.
   * Enable `SYNC_EVENTS = 1` and request an expedited sync when selected by the user.
   */
  fun ensureSelectedCalendarsSynced(
    context: Context,
    selectedIds: Set<Long>,
    calendars: List<SystemCalendarInfo>,
    forceRequestSync: Boolean = false,
  ): Boolean {
    if (selectedIds.isEmpty() || !hasWriteCalendarPermission(context)) return false
    var updatedAnySyncFlag = false
    val accountsToSync = LinkedHashMap<String, Account>()

    for (cal in calendars) {
      if (cal.id !in selectedIds || cal.isWearSynced || isWearCalendarId(cal.id) || cal.id == BIRTHDAYS_CALENDAR_ID) continue
      val isExternalAccount =
        cal.accountName.isNotBlank() &&
          cal.accountType.isNotBlank() &&
          cal.accountType != CalendarContract.ACCOUNT_TYPE_LOCAL

      val enabledNow =
        if (!cal.syncEvents) {
          val values = ContentValues().apply { put(CalendarContract.Calendars.SYNC_EVENTS, 1) }
          val calUri = ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, cal.id)
          val updated =
            runCatching { context.contentResolver.update(calUri, values, null, null) }
              .onFailure { Log.w(TAG_CALENDAR_REPO, "Failed enabling SYNC_EVENTS for ${cal.id}", it) }
              .getOrDefault(0) > 0
          if (updated) updatedAnySyncFlag = true
          true
        } else {
          false
        }

      if (isExternalAccount && (enabledNow || forceRequestSync)) {
        accountsToSync["${cal.accountType}::${cal.accountName}"] = Account(cal.accountName, cal.accountType)
      }
    }

    val now = System.currentTimeMillis()
    val syncExtras =
      Bundle().apply {
        putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
        putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
      }
    for ((key, account) in accountsToSync) {
      val prevTs = lastSyncRequestMsByAccount[key] ?: 0L
      if (updatedAnySyncFlag || forceRequestSync || (now - prevTs >= SYNC_REQUEST_COOLDOWN_MS)) {
        lastSyncRequestMsByAccount[key] = now
        runCatching { ContentResolver.requestSync(account, CalendarContract.AUTHORITY, syncExtras) }
          .onFailure { Log.w(TAG_CALENDAR_REPO, "requestSync failed for ${account.type}", it) }
      }
    }
    return updatedAnySyncFlag
  }

  private fun utcToLocalMidnight(utcMillis: Long): Long =
    Instant.ofEpochMilli(utcMillis)
      .atZone(ZoneOffset.UTC)
      .toLocalDate()
      .atStartOfDay(ZoneId.systemDefault())
      .toInstant()
      .toEpochMilli()

  private fun collectEventsFromCursor(
    cursor: Cursor,
    selectedRawIds: Set<Long>,
    isWearSource: Boolean,
    calendarAccountById: Map<Long, String>,
    clampedBefore: Int,
    totalDays: Int,
    rangeStartMillis: Long,
    dayBoundaries: LongArray,
    results: MutableList<CalendarEvent>,
    pendingInviteChecks: MutableMap<Long, PendingInviteMeta>,
  ) {
    val idCol = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
    val calIdCol = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_ID)
    val titleCol = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
    val beginCol = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
    val endCol = cursor.getColumnIndex(CalendarContract.Instances.END)
    val allDayCol = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
    val colorCol = cursor.getColumnIndex(CalendarContract.Instances.DISPLAY_COLOR)
    val evColorCol = cursor.getColumnIndex(CalendarContract.Instances.EVENT_COLOR)
    val calColorCol = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_COLOR)
    val locCol = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
    val rruleCol = cursor.getColumnIndex(CalendarContract.Instances.RRULE)
    val rdateCol = cursor.getColumnIndex(CalendarContract.Instances.RDATE)
    val origIdCol = cursor.getColumnIndex(CalendarContract.Instances.ORIGINAL_ID)
    val selfStatusCol = cursor.getColumnIndex(CalendarContract.Instances.SELF_ATTENDEE_STATUS)
    val organizerCol = cursor.getColumnIndex(CalendarContract.Instances.ORGANIZER)
    val ownerAccountCol = cursor.getColumnIndex(CalendarContract.Instances.OWNER_ACCOUNT)

    var seq = 0
    while (cursor.moveToNext()) {
      val eventId = cursor.optLongOrDefault(idCol, seq++.toLong())
      val rawCalId = cursor.optLongOrDefault(calIdCol, 0L)
      if (rawCalId !in selectedRawIds) continue

      val encodedCalId = if (isWearSource) encodeWearCalendarId(rawCalId) else rawCalId
      val title = cursor.optNonEmpty(titleCol) ?: "(No title)"
      val beginMs = cursor.optLongOrDefault(beginCol, rangeStartMillis)
      val endMs = max(cursor.optLongOrDefault(endCol, beginMs + 3600_000L), beginMs + 15 * 60_000L)
      val isAllDay = cursor.optIntOrNull(allDayCol) == 1
      val calColor = cursor.optIntOrNull(calColorCol)?.takeIf { it != 0 }
      val rawColor =
        cursor.optIntOrNull(evColorCol)?.takeIf { it != 0 }
          ?: cursor.optIntOrNull(colorCol)?.takeIf { it != 0 }
          ?: calColor
      val location = cursor.optNonEmpty(locCol).orEmpty()
      val isRepeating =
        cursor.optNonEmpty(rruleCol) != null ||
          cursor.optNonEmpty(rdateCol) != null ||
          cursor.optLongOrDefault(origIdCol, 0L) > 0L

      val selfStatus =
        cursor.optIntOrNull(selfStatusCol) ?: CalendarContract.Attendees.ATTENDEE_STATUS_NONE
      val inviteStatus =
        when (selfStatus) {
          CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED -> InviteStatus.DECLINED
          in UNACCEPTED_ATTENDEE_STATUSES -> InviteStatus.TENTATIVE
          else -> InviteStatus.ACCEPTED
        }
      if (inviteStatus == InviteStatus.ACCEPTED && selfStatus == CalendarContract.Attendees.ATTENDEE_STATUS_NONE && eventId > 0L) {
        val organizer = cursor.optNonEmpty(organizerCol).orEmpty()
        val ownerAccount = cursor.optNonEmpty(ownerAccountCol).orEmpty()
        val accountName =
          calendarAccountById[encodedCalId]
            ?.removeSuffix(" (Watch Sync)")
            ?.trim()
            .orEmpty()
        val selfEmailsLower =
          listOf(ownerAccount, accountName)
            .filter { it.isNotEmpty() && "@" in it }
            .map { it.lowercase(Locale.ROOT) }
            .toSet()
        pendingInviteChecks[eventId] = PendingInviteMeta(selfEmailsLower, organizer.lowercase(Locale.ROOT))
      }

      if (isAllDay) {
        val localStart = utcToLocalMidnight(beginMs)
        val localEndInclusive = utcToLocalMidnight(max(beginMs, endMs - 1L)).coerceAtLeast(localStart)
        for (slot in 0 until totalDays) {
          if (dayBoundaries[slot] in localStart..localEndInclusive) {
            results.add(
              CalendarEvent(
                systemEventId = eventId,
                dayIndex = slot - clampedBefore,
                title = title,
                startHour = 0f,
                endHour = 24f,
                rawCalendarColor = rawColor,
                calendarColor = calColor,
                isAllDay = true,
                location = location,
                beginMillis = beginMs,
                endMillis = endMs,
                isRepeating = isRepeating,
                inviteStatus = inviteStatus,
              )
            )
          }
        }
      } else {
        for (slot in 0 until totalDays) {
          val dayStart = dayBoundaries[slot]
          val dayEnd = dayBoundaries[slot + 1]
          if (endMs <= dayStart || beginMs >= dayEnd) continue

          val clippedBegin = max(beginMs, dayStart)
          val clippedEnd = min(endMs, dayEnd)
          val zone = ZoneId.systemDefault()
          val startTime = Instant.ofEpochMilli(clippedBegin).atZone(zone)
          val endTime = Instant.ofEpochMilli(clippedEnd).atZone(zone)
          val sHour = startTime.hour + startTime.minute / 60f
          val endH = endTime.hour
          val endM = endTime.minute
          val eHourRaw = if (clippedEnd == dayEnd && endH == 0 && endM == 0) 24f else endH + endM / 60f
          val eHour = max(eHourRaw, sHour + 0.35f).coerceAtMost(24f)

          results.add(
            CalendarEvent(
              systemEventId = eventId,
              dayIndex = slot - clampedBefore,
              title = title,
              startHour = sHour,
              endHour = eHour,
              rawCalendarColor = rawColor,
              calendarColor = calColor,
              isAllDay = false,
              location = location,
              beginMillis = beginMs,
              endMillis = endMs,
              isRepeating = isRepeating,
              inviteStatus = inviteStatus,
            )
          )
        }
      }
    }
  }

  fun querySystemCalendarEventsFor14Days(
    context: Context,
    selectedCalendarIds: Set<Long> = loadSelectedCalendarIds(context),
    daysBeforeToday: Int = 0,
    daysAfterToday: Int = 13,
    availableCalendars: List<SystemCalendarInfo>? = null,
  ): List<CalendarEvent> {
    if (!hasReadCalendarPermission(context) || selectedCalendarIds.isEmpty()) return emptyList()

    val clampedBefore = daysBeforeToday.coerceIn(0, 13)
    val clampedAfter = daysAfterToday.coerceIn(0, 13)
    val totalDays = clampedBefore + 1 + clampedAfter

    val zone = ZoneId.systemDefault()
    val rangeStartDate = LocalDate.now(zone).minusDays(clampedBefore.toLong())
    val rangeStartMillis = rangeStartDate.atStartOfDay(zone).toInstant().toEpochMilli()
    val dayBoundaries = LongArray(totalDays + 1) { slot ->
      rangeStartDate.plusDays(slot.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
    }
    val queryBeginMillis = rangeStartMillis - 24 * 3600_000L
    val queryEndMillis = dayBoundaries[totalDays] + 24 * 3600_000L

    val projection =
      arrayOf(
        CalendarContract.Instances.EVENT_ID,
        CalendarContract.Instances.CALENDAR_ID,
        CalendarContract.Instances.TITLE,
        CalendarContract.Instances.BEGIN,
        CalendarContract.Instances.END,
        CalendarContract.Instances.ALL_DAY,
        CalendarContract.Instances.DISPLAY_COLOR,
        CalendarContract.Instances.EVENT_COLOR,
        CalendarContract.Instances.CALENDAR_COLOR,
        CalendarContract.Instances.EVENT_LOCATION,
        CalendarContract.Instances.RRULE,
        CalendarContract.Instances.RDATE,
        CalendarContract.Instances.ORIGINAL_ID,
        CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        CalendarContract.Instances.ORGANIZER,
        CalendarContract.Instances.OWNER_ACCOUNT,
      )

    val allAvailableCalendars = availableCalendars ?: queryAvailableSystemCalendars(context)
    val calendarAccountById = allAvailableCalendars.associate { it.id to it.accountName }
    val includeBirthdays = BIRTHDAYS_CALENDAR_ID in selectedCalendarIds
    val standardSelectedIds = selectedCalendarIds.filter { !isWearCalendarId(it) && it != BIRTHDAYS_CALENDAR_ID }.toSet()
    val wearSelectedRawIds = selectedCalendarIds.filter { isWearCalendarId(it) }.map { decodeWearCalendarId(it) }.toSet()

    val standardResults = mutableListOf<CalendarEvent>()
    if (standardSelectedIds.isNotEmpty()) {
      val queryUri =
        CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
          ContentUris.appendId(this, queryBeginMillis)
          ContentUris.appendId(this, queryEndMillis)
        }.build()
      val selection = "${CalendarContract.Instances.CALENDAR_ID} IN (${standardSelectedIds.joinToString(",")})"
      val pendingInviteChecks = mutableMapOf<Long, PendingInviteMeta>()

      val _ = runCatching {
        context.contentResolver
          .query(
            queryUri,
            projection,
            selection,
            null,
            "${CalendarContract.Instances.BEGIN} ASC, ${CalendarContract.Instances.END} DESC",
          )
          ?.use { cursor ->
            collectEventsFromCursor(
              cursor = cursor,
              selectedRawIds = standardSelectedIds,
              isWearSource = false,
              calendarAccountById = calendarAccountById,
              clampedBefore = clampedBefore,
              totalDays = totalDays,
              rangeStartMillis = rangeStartMillis,
              dayBoundaries = dayBoundaries,
              results = standardResults,
              pendingInviteChecks = pendingInviteChecks,
            )
          }
      }
      if (pendingInviteChecks.isNotEmpty()) {
        resolveFallbackPendingInvites(
          context = context,
          eventsUri = CalendarContract.Events.CONTENT_URI,
          attendeesUri = CalendarContract.Attendees.CONTENT_URI,
          pendingInviteChecks = pendingInviteChecks,
          results = standardResults,
        )
      }
      resolveBirthdayEvents(context, standardResults)
      if (!includeBirthdays) {
        standardResults.removeAll { it.isBirthday }
      }
    }

    if (includeBirthdays) {
      val birthdayOnlyIds =
        allAvailableCalendars
          .filter {
            !isWearCalendarId(it.id) &&
              it.id != BIRTHDAYS_CALENDAR_ID &&
              it.id !in standardSelectedIds &&
              it.isPrimary &&
              it.accountType == "com.google"
          }
          .map { it.id }
          .toSet()
      if (birthdayOnlyIds.isNotEmpty()) {
        val birthdayOnlyResults = mutableListOf<CalendarEvent>()
        val queryUri =
          CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
            ContentUris.appendId(this, queryBeginMillis)
            ContentUris.appendId(this, queryEndMillis)
          }.build()
        val selection = "${CalendarContract.Instances.CALENDAR_ID} IN (${birthdayOnlyIds.joinToString(",")})"
        val _ = runCatching {
          context.contentResolver
            .query(
              queryUri,
              projection,
              selection,
              null,
              "${CalendarContract.Instances.BEGIN} ASC",
            )
            ?.use { cursor ->
              collectEventsFromCursor(
                cursor = cursor,
                selectedRawIds = birthdayOnlyIds,
                isWearSource = false,
                calendarAccountById = calendarAccountById,
                clampedBefore = clampedBefore,
                totalDays = totalDays,
                rangeStartMillis = rangeStartMillis,
                dayBoundaries = dayBoundaries,
                results = birthdayOnlyResults,
                pendingInviteChecks = mutableMapOf(),
              )
            }
        }
        resolveBirthdayEvents(context, birthdayOnlyResults)
        standardResults.addAll(birthdayOnlyResults.filter { it.isBirthday })
      }
    }

    val wearResults = mutableListOf<CalendarEvent>()
    if (wearSelectedRawIds.isNotEmpty()) {
      val client =
        runCatching { context.contentResolver.acquireUnstableContentProviderClient(WEARABLE_CALENDAR_AUTHORITY) }
          .getOrNull()
      if (client != null) {
        val wearQueryUri =
          WEARABLE_INSTANCES_URI.buildUpon().apply {
            ContentUris.appendId(this, queryBeginMillis)
            ContentUris.appendId(this, queryEndMillis)
          }.build()
        val wearPendingInviteChecks = mutableMapOf<Long, PendingInviteMeta>()
        client.use { provider ->
          queryWearProviderSafe(provider, wearQueryUri, projection)?.use { cursor ->
            collectEventsFromCursor(
              cursor = cursor,
              selectedRawIds = wearSelectedRawIds,
              isWearSource = true,
              calendarAccountById = calendarAccountById,
              clampedBefore = clampedBefore,
              totalDays = totalDays,
              rangeStartMillis = rangeStartMillis,
              dayBoundaries = dayBoundaries,
              results = wearResults,
              pendingInviteChecks = wearPendingInviteChecks,
            )
          }
        }
        if (wearPendingInviteChecks.isNotEmpty()) {
          resolveFallbackPendingInvites(
            context = context,
            eventsUri = WEARABLE_EVENTS_URI,
            attendeesUri = WEARABLE_ATTENDEES_URI,
            pendingInviteChecks = wearPendingInviteChecks,
            results = wearResults,
          )
        }
      }
    }

    if (wearResults.isEmpty()) return standardResults
    if (standardResults.isEmpty()) {
      return wearResults.sortedWith(
        compareBy<CalendarEvent> { it.dayIndex }.thenBy { it.beginMillis }.thenByDescending { it.endMillis }
      )
    }

    val seen = LinkedHashMap<EventDedupeKey, CalendarEvent>(standardResults.size + wearResults.size)
    for (ev in standardResults) {
      seen[EventDedupeKey(ev.dayIndex, ev.isAllDay, ev.beginMillis, ev.endMillis, ev.title.trim().lowercase(Locale.ROOT))] = ev
    }
    for (ev in wearResults) {
      seen.putIfAbsent(
        EventDedupeKey(ev.dayIndex, ev.isAllDay, ev.beginMillis, ev.endMillis, ev.title.trim().lowercase(Locale.ROOT)),
        ev,
      )
    }
    return seen.values.sortedWith(
      compareBy<CalendarEvent> { it.dayIndex }.thenBy { it.beginMillis }.thenByDescending { it.endMillis }
    )
  }

  private fun resolveBirthdayEvents(context: Context, results: MutableList<CalendarEvent>) {
    val candidateIds = results.filter { it.isAllDay && it.systemEventId > 0L }.map { it.systemEventId }.toSet()
    if (candidateIds.isEmpty()) return
    val birthdayIds = mutableSetOf<Long>()
    runCatching {
      context.contentResolver.query(
        CalendarContract.ExtendedProperties.CONTENT_URI,
        arrayOf(CalendarContract.ExtendedProperties.EVENT_ID),
        "${CalendarContract.ExtendedProperties.EVENT_ID} IN (${candidateIds.joinToString(",")}) AND ${CalendarContract.ExtendedProperties.NAME} = ? AND ${CalendarContract.ExtendedProperties.VALUE} = ?",
        arrayOf("shared:calendarProviderEventType", "BIRTHDAY"),
        null,
      )?.use { cursor ->
        val idCol = cursor.getColumnIndex(CalendarContract.ExtendedProperties.EVENT_ID)
        while (cursor.moveToNext()) {
          val evId = if (idCol >= 0) cursor.getLong(idCol) else continue
          birthdayIds.add(evId)
        }
      }
    }.onFailure { Log.w(TAG_CALENDAR_REPO, "Failed querying extended properties for birthday events", it) }
    if (birthdayIds.isEmpty()) return
    for (i in results.indices) {
      val ev = results[i]
      if (ev.systemEventId in birthdayIds) {
        results[i] = ev.copy(isBirthday = true)
      }
    }
  }

  private fun resolveFallbackPendingInvites(
    context: Context,
    eventsUri: Uri,
    attendeesUri: Uri,
    pendingInviteChecks: Map<Long, PendingInviteMeta>,
    results: MutableList<CalendarEvent>,
  ) {
    val unacceptedIds = mutableSetOf<Long>()
    val resolvedIds = mutableSetOf<Long>()

    val declinedIds = mutableSetOf<Long>()
    val _ = runCatching {
      context.contentResolver
        .query(
          eventsUri,
          arrayOf(CalendarContract.Events._ID, CalendarContract.Events.SELF_ATTENDEE_STATUS),
          "${CalendarContract.Events._ID} IN (${pendingInviteChecks.keys.joinToString(",")})",
          null,
          null,
        )
        ?.use { cursor ->
          val idCol = cursor.getColumnIndex(CalendarContract.Events._ID)
          val statusCol = cursor.getColumnIndex(CalendarContract.Events.SELF_ATTENDEE_STATUS)
          while (cursor.moveToNext()) {
            val evId = if (idCol >= 0) cursor.getLong(idCol) else continue
            val status = cursor.optIntOrNull(statusCol)
            when (status) {
              in UNACCEPTED_ATTENDEE_STATUSES -> {
                unacceptedIds.add(evId)
                if (status == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) declinedIds.add(evId)
                resolvedIds.add(evId)
              }
              CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED -> resolvedIds.add(evId)
            }
          }
        }
    }

    val remainingIds = pendingInviteChecks.keys - resolvedIds
    if (remainingIds.isNotEmpty()) {
      val _ = runCatching {
        context.contentResolver
          .query(
            attendeesUri,
            arrayOf(
              CalendarContract.Attendees.EVENT_ID,
              CalendarContract.Attendees.ATTENDEE_EMAIL,
              CalendarContract.Attendees.ATTENDEE_STATUS,
            ),
            "${CalendarContract.Attendees.EVENT_ID} IN (${remainingIds.joinToString(",")})",
            null,
            null,
          )
          ?.use { cursor ->
            val evCol = cursor.getColumnIndex(CalendarContract.Attendees.EVENT_ID)
            val emailCol = cursor.getColumnIndex(CalendarContract.Attendees.ATTENDEE_EMAIL)
            val statusCol = cursor.getColumnIndex(CalendarContract.Attendees.ATTENDEE_STATUS)
            while (cursor.moveToNext()) {
              val evId = if (evCol >= 0) cursor.getLong(evCol) else continue
              val meta = pendingInviteChecks[evId] ?: continue
              val email = cursor.optNonEmpty(emailCol)?.lowercase(Locale.ROOT).orEmpty()
              if (email.isEmpty() || email !in meta.selfEmailsLower) continue
              val status = cursor.optIntOrNull(statusCol)
              if (status in UNACCEPTED_ATTENDEE_STATUSES) {
                unacceptedIds.add(evId)
                if (status == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) declinedIds.add(evId)
              }
              resolvedIds.add(evId)
            }
          }
      }
    }

    for (evId in (pendingInviteChecks.keys - resolvedIds)) {
      val meta = pendingInviteChecks[evId] ?: continue
      if (meta.organizerLower.isNotEmpty() && meta.selfEmailsLower.isNotEmpty() && meta.organizerLower !in meta.selfEmailsLower) {
        unacceptedIds.add(evId)
      }
    }

    if (unacceptedIds.isNotEmpty()) {
      for (i in results.indices) {
        val id = results[i].systemEventId
        if (id in unacceptedIds) {
          results[i] = results[i].copy(inviteStatus = if (id in declinedIds) InviteStatus.DECLINED else InviteStatus.TENTATIVE)
        }
      }
    }
  }

  private fun hourWindowForEvents(
    events: List<CalendarEvent>,
    currentTimeHour: Float,
    includeCurrentTime: Boolean,
    defaultRange: Pair<Int, Int>,
  ): Pair<Int, Int> {
    if (events.isEmpty()) return defaultRange
    val minEv = floor(events.minOf { it.startHour }).toInt()
    val maxEv = ceil(events.maxOf { it.endHour }).toInt()
    val rawMin = if (includeCurrentTime) min(minEv, floor(currentTimeHour).toInt()) else minEv
    val rawMax = if (includeCurrentTime) max(maxEv, ceil(currentTimeHour).toInt()) else maxEv
    val s = (rawMin - 1).coerceIn(0, 22)
    return s to (rawMax + 1).coerceIn(s + 2, 24)
  }

  fun buildDocument(
    events: List<CalendarEvent>,
    config: WidgetConfig = WidgetConfig(),
    currentTimeHour: Float = currentSystemTimeHour(),
  ): RemoteDayViewDocument {
    val cfg = config.normalized()
    val zone = ZoneId.systemDefault()
    val locale = Locale.getDefault()
    val today = LocalDate.now(zone)
    val weekFields = WeekFields.of(locale)
    val dayOfWeekShortFmt = DateTimeFormatter.ofPattern("EEE", locale)
    val fullDateFmt = DateTimeFormatter.ofPattern("EEE, MMM d", locale)
    val monthOnlyFmt = DateTimeFormatter.ofPattern("MMMM", locale)
    val yearOnlyFmt = DateTimeFormatter.ofPattern("yyyy", locale)
    var prevYear = -1
    var prevMonth = -1

    val todayDefaultWindow =
      (floor(currentTimeHour).toInt() - 1).coerceIn(0, 22).let { it to (it + 2).coerceAtMost(24) }

    val sharedColumnRange: Pair<Int, Int>? =
      if (!cfg.continuousScroll) {
        if (cfg.showFull24Hours) 0 to 24
        else {
          hourWindowForEvents(
            events = events.filter { !it.isAllDay && it.dayIndex in -cfg.daysBeforeToday..cfg.daysAfterToday },
            currentTimeHour = currentTimeHour,
            includeCurrentTime = true,
            defaultRange = todayDefaultWindow,
          )
        }
      } else null

    val days =
      (-cfg.daysBeforeToday..cfg.daysAfterToday).map { d ->
        val dayDate = today.plusDays(d.toLong())
        val calYear = dayDate.year
        val calMonth = dayDate.monthValue
        val showMonthHeader = !cfg.hideMonthHeader && ((d == -cfg.daysBeforeToday) || calYear != prevYear || calMonth != prevMonth)
        prevYear = calYear
        prevMonth = calMonth

        val dayEvents = events.filter { it.dayIndex == d }
        val timed = dayEvents.filter { !it.isAllDay }
        val (startH, endH) =
          sharedColumnRange
            ?: run {
              val (baseStart, baseEnd) =
                if (cfg.showFull24Hours) 0 to 24
                else hourWindowForEvents(timed, currentTimeHour, includeCurrentTime = (d == 0), defaultRange = if (d == 0) todayDefaultWindow else (8 to 10))
              if (d == 0 && cfg.startAtCurrentTime) {
                val nowStart = (floor(currentTimeHour).toInt() - 1).coerceIn(0, 22)
                nowStart to baseEnd.coerceAtLeast(nowStart + 2).coerceAtMost(24)
              } else {
                baseStart to baseEnd
              }
            }

        RemoteDayColumnSpec(
          dayIndex = d,
          headerDayOfWeek = dayDate.format(dayOfWeekShortFmt),
          headerDayNumber = dayDate.dayOfMonth.toString(),
          dateSubtitle = dayDate.format(fullDateFmt),
          weekNumberLabel =
            if (d == -cfg.daysBeforeToday || dayDate.dayOfWeek == weekFields.firstDayOfWeek) {
              "W${dayDate.get(weekFields.weekOfWeekBasedYear())}"
            } else {
              ""
            },
          dayStartMillis = if (d == 0) System.currentTimeMillis() else dayDate.atTime(8, 0).atZone(zone).toInstant().toEpochMilli(),
          monthHeaderLabel = if (showMonthHeader) dayDate.format(monthOnlyFmt) else null,
          monthHeaderYear = if (showMonthHeader) dayDate.format(yearOnlyFmt) else null,
          showCreateEventButton = (d == -cfg.daysBeforeToday),
          allDayEvents = if (cfg.showAllDayEvents) dayEvents.filter { it.isAllDay } else emptyList(),
          windowStartHour = startH,
          windowEndHour = endH,
          placements = computeOverlapPlacements(timed, config.hourHeightDp),
        )
      }

    val effectiveCompact = cfg.compactDateHeader
    return RemoteDayViewDocument(
      currentTimeHour = currentTimeHour,
      currentTimeFormatted = currentSystemTimeFormatted(),
      days = days,
      compactDateHeader = effectiveCompact,
      continuousScroll = cfg.continuousScroll,
      showWeekNumber = !(cfg.continuousScroll && effectiveCompact) && cfg.showWeekNumber,
      pinAllDayEvents = if (cfg.continuousScroll) true else cfg.pinAllDayEvents,
      allowMultilineEvents = cfg.allowMultilineEvents,
      hourHeightDp = cfg.hourHeightDp,
    )
  }

  private fun firstResolvableIntent(context: Context?, vararg candidates: Intent): Intent =
    context?.let { ctx -> candidates.firstOrNull { it.resolveActivity(ctx.packageManager) != null } } ?: candidates.first()

  private fun calendarIntent(
    action: String,
    uri: Uri? = null,
    mimeType: String? = null,
    beginMillis: Long = 0L,
    endMillis: Long = 0L,
  ): Intent =
    Intent(action).apply {
      when {
        uri != null && mimeType != null -> setDataAndType(uri, mimeType)
        uri != null -> data = uri
        mimeType != null -> type = mimeType
      }
      if (beginMillis > 0L) putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginMillis)
      if (endMillis > 0L) putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }

  fun buildOpenEventIntent(
    systemEventId: Long,
    beginMillis: Long = 0L,
    endMillis: Long = 0L,
    fallbackDayMillis: Long = 0L,
    context: Context? = null,
  ): Intent {
    if (systemEventId <= 0L) return buildOpenCalendarDayIntent(fallbackDayMillis, context)
    val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, systemEventId)
    return firstResolvableIntent(
      context,
      calendarIntent(Intent.ACTION_VIEW, uri = uri, beginMillis = beginMillis, endMillis = endMillis),
      calendarIntent(Intent.ACTION_VIEW, uri = uri, mimeType = "vnd.android.cursor.item/event", beginMillis = beginMillis, endMillis = endMillis),
      buildOpenCalendarDayIntent(fallbackDayMillis, context),
    )
  }

  fun buildOpenCalendarDayIntent(dayMillis: Long = 0L, context: Context? = null): Intent {
    val targetMillis = if (dayMillis > 0L) dayMillis else System.currentTimeMillis()
    val dayUri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").also { ContentUris.appendId(it, targetMillis) }.build()
    return firstResolvableIntent(
      context,
      calendarIntent(Intent.ACTION_VIEW, uri = dayUri),
      calendarIntent(Intent.ACTION_VIEW, uri = CalendarContract.Events.CONTENT_URI),
    )
  }

  fun buildCreateEventIntent(context: Context? = null): Intent {
    val startMs = ZonedDateTime.now().plusHours(1).withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli()
    val endMs = startMs + 3600_000L
    return firstResolvableIntent(
      context,
      calendarIntent(Intent.ACTION_INSERT, uri = CalendarContract.Events.CONTENT_URI, beginMillis = startMs, endMillis = endMs),
      calendarIntent(Intent.ACTION_INSERT, uri = CalendarContract.Events.CONTENT_URI, mimeType = "vnd.android.cursor.dir/event", beginMillis = startMs, endMillis = endMs),
      calendarIntent(Intent.ACTION_EDIT, mimeType = "vnd.android.cursor.item/event", beginMillis = startMs, endMillis = endMs),
    )
  }
}
