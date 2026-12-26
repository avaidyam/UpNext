package com.avaidyam.upnext

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.util.Log
import java.time.LocalDate
import java.time.ZoneId

private const val TAG_CONTACT_BIRTHDAYS = "ContactBirthdays"
private const val BIRTHDAY_EVENT_COLOR = 0xFF009688.toInt() // Google Calendar Eucalyptus

fun hasReadContactsPermission(context: Context): Boolean =
  context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

/**
 * Queries Android's ContactsContract for birthday entries and synthesizes all-day
 * [CalendarEvent]s for any birthday falling within [-daysBeforeToday, +daysAfterToday].
 */
fun queryContactBirthdays(
  context: Context,
  daysBeforeToday: Int,
  daysAfterToday: Int,
  today: LocalDate = LocalDate.now(),
): List<CalendarEvent> {
  if (!hasReadContactsPermission(context)) return emptyList()

  val clampedBefore = daysBeforeToday.coerceIn(0, 13)
  val clampedAfter = daysAfterToday.coerceIn(0, 13)
  val zone = ZoneId.systemDefault()

  // Map (month, dayOfMonth) -> list of dayIndex offsets in the visible window.
  val targetMonthDays = mutableMapOf<Pair<Int, Int>, MutableList<Pair<Int, LocalDate>>>()
  for (offset in -clampedBefore..clampedAfter) {
    val date = today.plusDays(offset.toLong())
    targetMonthDays.getOrPut(date.monthValue to date.dayOfMonth) { mutableListOf() }.add(offset to date)
  }

  val projection =
    arrayOf(
      ContactsContract.Data.CONTACT_ID,
      ContactsContract.Data.DISPLAY_NAME_PRIMARY,
      ContactsContract.CommonDataKinds.Event.START_DATE,
    )
  val selection =
    "${ContactsContract.Data.MIMETYPE} = ? AND ${ContactsContract.CommonDataKinds.Event.TYPE} = ?"
  val selectionArgs =
    arrayOf(
      ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE,
      ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY.toString(),
    )

  val results = mutableListOf<CalendarEvent>()
  val seen = mutableSetOf<Pair<Long, Int>>()

  runCatching {
    context.contentResolver.query(
      ContactsContract.Data.CONTENT_URI,
      projection,
      selection,
      selectionArgs,
      null,
    )?.use { cursor ->
      val idCol = cursor.getColumnIndex(ContactsContract.Data.CONTACT_ID)
      val nameCol = cursor.getColumnIndex(ContactsContract.Data.DISPLAY_NAME_PRIMARY)
      val dateCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Event.START_DATE)

      while (cursor.moveToNext()) {
        val rawDate = if (dateCol >= 0) cursor.getString(dateCol)?.trim().orEmpty() else continue
        val monthDay = parseBirthdayMonthDay(rawDate) ?: continue
        val matches = targetMonthDays[monthDay] ?: continue

        val contactId = if (idCol >= 0) cursor.getLong(idCol) else continue
        val name = if (nameCol >= 0) cursor.getString(nameCol)?.trim().orEmpty() else ""
        if (name.isEmpty()) continue

        for ((dayIndex, date) in matches) {
          if (!seen.add(contactId to dayIndex)) continue
          val startMillis = date.atStartOfDay(zone).toInstant().toEpochMilli()
          val endMillis = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
          results.add(
            CalendarEvent(
              systemEventId = -1_000_000L - contactId,
              dayIndex = dayIndex,
              title = "$name's birthday",
              startHour = 0f,
              endHour = 24f,
              rawCalendarColor = BIRTHDAY_EVENT_COLOR,
              calendarColor = BIRTHDAY_EVENT_COLOR,
              isAllDay = true,
              beginMillis = startMillis,
              endMillis = endMillis,
              isRepeating = true,
            )
          )
        }
      }
    }
  }.onFailure { err ->
    Log.w(TAG_CONTACT_BIRTHDAYS, "Failed querying contact birthdays", err)
  }

  return results
}

private fun parseBirthdayMonthDay(raw: String): Pair<Int, Int>? {
  // Common ContactsContract formats: "YYYY-MM-DD" or "--MM-DD" (year omitted).
  val normalized = raw.substringBefore('T').trim()
  val parts =
    when {
      normalized.startsWith("--") -> normalized.removePrefix("--").split('-')
      else -> normalized.split('-').takeIf { it.size == 3 }?.drop(1)
    } ?: return null
  if (parts.size != 2) return null
  val month = parts[0].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
  val day = parts[1].toIntOrNull()?.takeIf { it in 1..31 } ?: return null
  return month to day
}
