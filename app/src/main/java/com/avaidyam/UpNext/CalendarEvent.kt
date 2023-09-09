@file:Suppress("PackageName")
package com.avaidyam.UpNext

import android.Manifest
import android.app.Activity
import android.content.*
import android.provider.*
import androidx.compose.ui.graphics.*
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.PermissionChecker
import java.time.*
import java.time.temporal.*
import org.threeten.extra.*

// TODO: .view() support for allDay events (ZoneId Instant conversion breaks it).
// TODO: extend allDay events virtually if >1 day?

data class Event(
    val id: Int = 0,
    val calendar: Int = 0,
    val title: String = "",
    val description: String = "",
    val location: String = "",
    val color: Color = Color.Transparent,
    val begin: ZonedDateTime = ZonedDateTime.now(),
    val end: ZonedDateTime = ZonedDateTime.now().plusSeconds(1),
    val allDay: Boolean = false,
    val status: Status = Status.TENTATIVE,
) {
    enum class Status { TENTATIVE, CONFIRMED, CANCELLED }
    data class Section(
        val name: String,
        val events: Set<Event>
    )
    companion object {
        private val FIELDS = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.EVENT_COLOR,
            CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_TIMEZONE,
            CalendarContract.Instances.EVENT_END_TIMEZONE,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.STATUS,
        )
        fun requestPermissionsIfNeeded(activity: Activity) {
            if (ContextCompat.checkSelfPermission(activity, Manifest.permission.READ_CALENDAR) != PermissionChecker.PERMISSION_GRANTED)
                ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.READ_CALENDAR), 12)
        }
        fun list(ctx: Context, beforeDays: UInt = 0U, afterDays: UInt = 1U): Set<Event> {
            val resolver: ContentResolver = ctx.contentResolver
            val today = ZonedDateTime.now().truncatedTo(ChronoUnit.DAYS)
            val yesterdayMS = today.plusDays(beforeDays.toLong()).toInstant().toEpochMilli()
            val tomorrowMS = today.plusDays(afterDays.toLong()).toInstant().toEpochMilli()
            val cursor = CalendarContract.Instances.query(resolver, FIELDS, yesterdayMS, tomorrowMS)
            val events: MutableSet<Event> = mutableSetOf()
            if (cursor?.count ?: 0 > 0) {
                while (cursor.moveToNext()) {
                    val allDay = cursor.getInt(11) != 0
                    val zoneStart = cursor.getString(9) ?: "UTC"
                    val zoneEnd = cursor.getString(10) ?: zoneStart
                    val timeStart = ZonedDateTime.ofInstant(
                        Instant.ofEpochMilli(cursor.getLong(7)),
                        ZoneId.of(zoneStart))
                    val timeEnd = ZonedDateTime.ofInstant(
                        Instant.ofEpochMilli(cursor.getLong(8)),
                        ZoneId.of(zoneEnd))
                    events.add(Event(
                        id = cursor.getInt(0),
                        calendar = cursor.getInt(1),
                        title = cursor.getString(2),
                        description = cursor.getString(3),
                        location = cursor.getString(4),
                        color = Color((if (cursor.getInt(5) > 0)
                            cursor.getInt(5) else cursor.getInt(6))),
                        begin = if (allDay) timeStart.withZoneSameLocal(ZoneId.systemDefault()) else timeStart,
                        end = if (allDay) timeEnd.withZoneSameLocal(ZoneId.systemDefault()) else timeEnd,
                        allDay = allDay,
                        status = Status.values()[cursor.getInt(12)],
                    ))
                }
            }
            cursor.close()
            return events
        }
        fun create(): Intent {
            return Intent(Intent.ACTION_INSERT)
                .setData(CalendarContract.Events.CONTENT_URI)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        fun view(): Intent {
            return Intent(Intent.ACTION_VIEW)
                .setData(ContentUris.appendId(
                    CalendarContract.CONTENT_URI
                        .buildUpon()
                        .appendPath("time"),
                    Instant.now().toEpochMilli()
                ).build())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
    fun view(): Intent {
        return Intent(Intent.ACTION_VIEW)
            .setData(ContentUris.withAppendedId(
                CalendarContract.Events.CONTENT_URI,
                this.id.toLong()))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, this.begin.toInstant().toEpochMilli())
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, this.end.toInstant().toEpochMilli())
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, this.allDay)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val summary: String get() {
        val beginMinute = begin.get(ChronoField.MINUTE_OF_HOUR)
        val endMinute = end.get(ChronoField.MINUTE_OF_HOUR)
        val beginTime = "${begin.get(ChronoField.CLOCK_HOUR_OF_AMPM)}" + (if (beginMinute > 0) ":${beginMinute}" else "")
        val endTime = "${end.get(ChronoField.CLOCK_HOUR_OF_AMPM)}" + (if (endMinute > 0) ":${endMinute}" else "")
        val beginAMPM = if (begin.get(ChronoField.AMPM_OF_DAY) == 1) " PM" else " AM"
        val endAMPM = if (end.get(ChronoField.AMPM_OF_DAY) == 1) " PM" else " AM"
        return when {
            location.isNotBlank() -> "${beginTime}${beginAMPM} at $location"
            beginAMPM != endAMPM  -> "${beginTime}${beginAMPM} — ${endTime}${endAMPM}"
            beginAMPM == endAMPM  -> "$beginTime — ${endTime}${endAMPM}"
            else                  -> "${beginTime}${beginAMPM}"
        }
    }
    fun overlaps(other: Event): Boolean {
        val self = Interval.of(this.begin.toInstant(), this.end.toInstant())
        val other2 = Interval.of(other.begin.toInstant(), other.end.toInstant())
        return self.overlaps(other2)
        /*return (
            other.begin >= this.begin &&   /* it begins EITHER [at or after] THIS begin */
            other.begin < this.end         /* it begins ONLY [before] THIS end  */
        ) || (
            other.end > this.begin &&      /* it ends ONLY [after] THIS begin */
            other.begin < this.end         /* it begins ONLY [before] THIS end */
        )*/
    }
}

fun ZonedDateTime.between(
    target: ZonedDateTime,
    increment: ZonedDateTime.() -> ZonedDateTime
): Sequence<ZonedDateTime> {
    return generateSequence(
        seed = this,
        nextFunction = {
            val next = it.increment()
            if (next.isBefore(target)) next else null
        }
    )
}

infix fun ZonedDateTime.daysBetween(target: ZonedDateTime): Sequence<ZonedDateTime> {
    val start = truncatedTo(ChronoUnit.DAYS)
    return start.between(target.truncatedTo(ChronoUnit.DAYS).plusDays(1)) {
        plusDays(1)
    }
}

fun Set<Event>.redacted(): Set<Event> = this.map {
    it.copy(title = "Redacted", location = if (it.location.isBlank()) "" else "Redacted")
}.toSet()

@Suppress("unused")
fun demoSections() = listOf(
    Event.Section(
        "Platform Schedule",
        events = setOf(
            Event(
                begin = ZonedDateTime.now().minusHours(1),
                end = ZonedDateTime.now().plusHours(1),
                title = "Hello World",
                description = "ABC 123",
                color = Color.Red
            ),
            Event(
                begin = ZonedDateTime.now().plusMinutes(30),
                end = ZonedDateTime.now().plusMinutes(30).plusHours(1),
                title = "Hello World 2",
                description = "",
                color = Color.Blue
            )
        )
    ),
    Event.Section(
        "Compose Schedule",
        events = setOf(
            Event(
                begin = ZonedDateTime.now().plusHours(2),
                end = ZonedDateTime.now().plusHours(3),
                title = "Hello Something",
                description = "",
                color = Color.Green
            ),
            Event(
                begin = ZonedDateTime.now().plusMinutes(45).plusHours(2),
                end = ZonedDateTime.now().plusMinutes(15).plusHours(3),
                title = "Hello Something 2",
                description = "Testing!",
                color = Color.Yellow
            )
        )
    )
)
