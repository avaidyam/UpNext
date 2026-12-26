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
// Positive high-bit flag so synthetic birthday IDs never collide with negative Wear calendar IDs.
private const val CONTACT_BIRTHDAY_CALENDAR_ID_FLAG = 1L shl 62

fun hasReadContactsPermission(context: Context): Boolean =
  context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

fun isContactBirthdayCalendarId(id: Long): Boolean = (id and CONTACT_BIRTHDAY_CALENDAR_ID_FLAG) != 0L

fun encodeContactBirthdayCalendarId(accountName: String, accountType: String): Long {
  val keyHash = "$accountName\u0000$accountType".hashCode().toLong() and 0xFFFF_FFFFL
  return CONTACT_BIRTHDAY_CALENDAR_ID_FLAG or keyHash
}

/**
 * Returns one synthetic "Birthdays" [SystemCalendarInfo] entry per Contacts account that has
 * birthday data (when READ_CONTACTS is granted).
 */
fun queryContactBirthdayCalendars(context: Context): List<SystemCalendarInfo> {
  if (!hasReadContactsPermission(context)) return emptyList()

  val accounts = LinkedHashMap<Long, SystemCalendarInfo>()
  val projection =
    arrayOf(
      ContactsContract.RawContacts.ACCOUNT_NAME,
      ContactsContract.RawContacts.ACCOUNT_TYPE,
    )
  val selection =
    "${ContactsContract.Data.MIMETYPE} = ? AND ${ContactsContract.CommonDataKinds.Event.TYPE} = ?"
  val selectionArgs =
    arrayOf(
      ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE,
      ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY.toString(),
    )

  runCatching {
    context.contentResolver.query(
      ContactsContract.Data.CONTENT_URI,
      projection,
      selection,
      selectionArgs,
      null,
    )?.use { cursor ->
      val acctNameCol = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_NAME)
      val acctTypeCol = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)

      while (cursor.moveToNext()) {
        val accountName =
          if (acctNameCol >= 0) cursor.getString(acctNameCol)?.trim().takeUnless { it.isNullOrEmpty() } ?: "Local" else "Local"
        val accountType =
          if (acctTypeCol >= 0) cursor.getString(acctTypeCol)?.trim().orEmpty() else ""
        val calId = encodeContactBirthdayCalendarId(accountName, accountType)
        accounts.putIfAbsent(
          calId,
          SystemCalendarInfo(
            id = calId,
            displayName = "Birthdays",
            accountName = accountName,
            colorArgb = BIRTHDAY_EVENT_COLOR,
            accountType = accountType,
            syncEvents = true,
          ),
        )
      }
    }
  }.onFailure { err ->
    Log.w(TAG_CONTACT_BIRTHDAYS, "Failed querying contact birthday accounts", err)
  }

  return accounts.values.toList()
}

/**
 * Queries Android's ContactsContract for birthday entries belonging to the selected synthetic
 * birthday calendar accounts and synthesizes all-day [CalendarEvent]s within
 * [-daysBeforeToday, +daysAfterToday].
 */
fun queryContactBirthdays(
  context: Context,
  selectedCalendarIds: Set<Long>,
  daysBeforeToday: Int,
  daysAfterToday: Int,
  today: LocalDate = LocalDate.now(),
): List<CalendarEvent> {
  if (!hasReadContactsPermission(context)) return emptyList()
  val selectedBirthdayIds = selectedCalendarIds.filterTo(mutableSetOf()) { isContactBirthdayCalendarId(it) }
  if (selectedBirthdayIds.isEmpty()) return emptyList()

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
      ContactsContract.RawContacts.ACCOUNT_NAME,
      ContactsContract.RawContacts.ACCOUNT_TYPE,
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
      val acctNameCol = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_NAME)
      val acctTypeCol = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)

      while (cursor.moveToNext()) {
        val accountName =
          if (acctNameCol >= 0) cursor.getString(acctNameCol)?.trim().takeUnless { it.isNullOrEmpty() } ?: "Local" else "Local"
        val accountType =
          if (acctTypeCol >= 0) cursor.getString(acctTypeCol)?.trim().orEmpty() else ""
        if (encodeContactBirthdayCalendarId(accountName, accountType) !in selectedBirthdayIds) continue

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
