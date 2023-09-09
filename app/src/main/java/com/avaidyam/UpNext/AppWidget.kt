@file:Suppress("PackageName")
package com.avaidyam.UpNext

import android.util.Log
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.material.Divider
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import androidx.glance.*
import androidx.glance.action.*
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.*
import androidx.glance.appwidget.lazy.*
import androidx.glance.layout.*
import androidx.glance.text.*
import androidx.glance.unit.ColorProvider
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalUnit
import kotlin.math.max

// TODO: Support `hideAllDayEvents`
// TODO: Support `mirrorCalendarApp` vs. selected Calendars only

data class Event2(
    val id: String,
    val dateObj: Event2.Date,
    var layout: Event2.Layout = Layout(),
) {
    data class Date(
        val start: ZonedDateTime,
        val end: ZonedDateTime,
    )
    data class Layout(
        var earlyOverlap: List<Event2> = emptyList(),
        var lateOverlap: List<Event2> = emptyList(),
        var maxRight: Int = 0,
        var left: Int = 0,
        var width: Int = 0,
    )
    val totalMinutes: Int get() = ((this.dateObj.end.toEpochSecond() - this.dateObj.start.toEpochSecond()) / 60).toInt()
}

fun Test(calendarData: List<Event2>): List<Event2> {

    // STEP ONE
    // Each item creates a list of those items that overlap it (co-occur at
    // some point in time). The other overlapping items that start before the
    // start time of the item will be referenced in that item's "earlyOverlap"
    // array. The overlapping items that start after the start time of the
    // item go in the "lateOverlap" array.
    calendarData.forEach { d ->
        d.layout.earlyOverlap = calendarData.filter { c ->
            if (c == d) return@filter false
            if (c.dateObj.start < d.dateObj.start && c.dateObj.end > d.dateObj.start) {
                return@filter true
            } else if (d.dateObj.start == c.dateObj.start) {
                if (c.totalMinutes > d.totalMinutes) return@filter true
                else if (c.totalMinutes == d.totalMinutes && c.id < d.id) return@filter true
            }
            return@filter false
        }
        d.layout.lateOverlap = calendarData.filter { c ->
            if (c == d) return@filter false
            if (c.dateObj.start > d.dateObj.start && c.dateObj.start < d.dateObj.end) {
                return@filter true
            } else if (d.dateObj.start == c.dateObj.start) {
                if (c.totalMinutes < d.totalMinutes) return@filter true
                else if (c.totalMinutes == d.totalMinutes && c.id > d.id) return@filter true
            }
            return@filter false
        }
    }

    // STEP TWO
    // Each item recursively searches through its "lateOverlap" array to
    // find the longest chain of overlapping items to its right. (For instance,
    // there might be five items to the right of an item, but only two of
    // these items co-occur with each other, so the "maxRight" value would be 2).
    calendarData.forEach { d ->
        var mostEntries = 0
        fun getLater(d: Event2, num: Int) {
            if (d.layout.lateOverlap.isEmpty()) {
                //we've reached the end of a branch
                if (num > mostEntries) mostEntries = num
            } else {
                d.layout.lateOverlap.forEach { d -> getLater(d, num + 1) }
            }
        }
        getLater(d, 0)
        d.layout.maxRight = mostEntries
    }

    // STEP THREE
    // Starting with the left-most items (those items that have empty
    // "earlyOverlap" arrays), calculate the item's width and left offset
    // based on knowledge of its "maxRight" number and the combined widths
    // of the prior elements. Then do the same for the elements in the
    // "lateOverlap" array.
    calendarData.forEach { d ->
        fun getWidthAndPosition(d: Event2) {
            var beforeWidth = 0
            var immediatelyBefore: Event2? = null
            if (d.layout.earlyOverlap.isEmpty()) {
                beforeWidth = 0
            } else {
                //because the sort might not be perfect
                fun _inner1(): Event2? {
                    var farthestRight: Event2? = null
                    d.layout.earlyOverlap.forEach { item ->
                        if (farthestRight == null || item.layout.left > farthestRight!!.layout.left) {
                            farthestRight = item
                        }
                    }
                    return farthestRight
                }
                immediatelyBefore = _inner1()!!
                beforeWidth = immediatelyBefore.layout.left + immediatelyBefore.layout.width
            }
            //divide the remaining width equally between this block
            //and the later overlapping ones
            d.layout.width = (100 - beforeWidth) / (1 + d.layout.maxRight)
            d.layout.left = beforeWidth
            d.layout.lateOverlap.forEach { l ->
                if (l.layout.earlyOverlap[l.layout.earlyOverlap.size - 1] == d) {
                    getWidthAndPosition(l)
                }
            }
        }
        if (d.layout.earlyOverlap.isEmpty()) {
            //it's a top level
            getWidthAndPosition(d)
        }
    }

    return calendarData
}

@Composable fun AppWidgetContent2(
    data: Set<Event> = setOf(),
    modifier: GlanceModifier = GlanceModifier
) = LazyColumn(modifier = modifier
    .fillMaxSize()
    .cornerRadius(28.dp)
    .background(android.R.color.system_accent2_900)
    .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
    .appWidgetBackground()
) {
    item {
        val size = LocalSize.current
        val fullWidth = size.width - 16.dp
        Box(modifier = modifier.fillMaxSize()) {
            Box(GlanceModifier.fillMaxSize()) {
                for (hour in 0..8) {
                    Box(GlanceModifier
                        .fillMaxWidth()
                        .padding(top = (hour * 64 /* 1 hour = 64 dp */).dp)
                        .height((hour * 64 /* 1 hour = 64 dp */).dp + 1.dp)
                    ) {
                        Spacer(GlanceModifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(android.R.color.system_accent2_400)
                        )
                    }
                }
            }
            val events = data
                .filter { !it.allDay /*&& (it.begin >= refPt || it.end >= refPt)*/ }
                .sortedWith(compareBy(Event::begin, Event::calendar))
            for (event in events) {
                val offset = max(
                    event.begin.toEpochSecond() - ZonedDateTime.now().toEpochSecond(), 0
                ).toFloat() / (60f * 60f) * 64f /* 1 hour = 64 dp */
                val height = max(
                    event.end.toEpochSecond() - event.begin.toEpochSecond(), 0
                ).toFloat() / (60f * 60f) * 64f /* 1 hour = 64 dp */
                val overlaps = events.filter { it.overlaps(event) } // TODO: filter this to remove non-essential overlaps
                val o2 = overlaps
                    .filter { it.id != event.id }
                    .map { other -> events.filter { it.overlaps(other) } }

                // ┌───────────────────┐     Overlaps Table:      # Overlap Sets:
                // │ ╔═══╗ ╔═══╗       │ [ ] [0] [1] [2] [3] [4]  #
                // │ ║   ║ ║ 1 ║ ╔═══╗ │ [0]  x   x   x   x       # 1 = [1, 0, 2],    2 = [2, 0, 1], 3 = [3, 0]
                // │ ║   ║ ╚═══╝ ║ 2 ║ │ [1]  x   x   x           # 0 = [0, 1, 2, 3], 2 = [2, 0, 1], 3 = [3, 0]
                // │ ║ 0 ║       ╚═══╝ │ [2]  x   x   x           # 0 = [0, 1, 2, 3], 1 = [1, 0, 2], 3 = [3, 0]
                // │ ║   ║             │ [3]  x           x       # 0 = [0, 1, 2, 3], 1 = [1, 0, 2], 2 = [2, 0, 1]
                // │ ║   ║ ╔═════════╗ │ [4]                  x   #
                // │ ║   ║ ║    3    ║ │
                // │ ╚═══╝ ╚═════════╝ │
                // │ ╔═══════════════╗ │
                // │ ║       4       ║ │
                // │ ╚═══════════════╝ │
                // └───────────────────┘

                // check overlap -> find one -> set of [this, ov1] + overlaps ov2? -> span!
                // find maximal overlap set = 4 (where this = ov0) -> [ov0 x ov1?] -> span

                Log.i("AppWidget-TEST", "got ${o2.map { it.size }}")
                // FIXME: need to find the:
                //  1. max overlapping per block -> use overlap{size=3,offset=0} vs. overlap{size=4,offset=0}
                //  2. overlapping per instance -> use overlap{size=3,offset=1} vs. overlap{size=2,offset=1}
                val overlapOffset = overlaps.indexOf(event) // sort order must always be determinate & idempotent
                val overlapUnit = fullWidth / overlaps.size
                Log.i("AppWidget-TEST", "got event ${event.title} with overlaps = ${overlaps.size} and offset = $overlapOffset")
                Box(GlanceModifier
                    .fillMaxWidth()
                    .padding(top = offset.dp, start = overlapUnit * overlapOffset)
                    .height(offset.dp + height.dp)
                ) {
                    Text(event.title + " (${overlaps.size} - ${overlapOffset})", modifier = GlanceModifier
                        .width(overlapUnit)
                        .height(height.dp)
                        .background(ColorProvider(event.color.desaturate()))
                    )
                }
            }
        }
    }
}

@Composable fun MonthView(
    data: Set<Event> = setOf(),
    modifier: GlanceModifier = GlanceModifier
) {
    val size = LocalSize.current
    val square = min(size.width, size.height) // 1:1 aspect ratio
    Box(modifier = modifier
        .width(square).height(square)
        .padding(
            top = (size.height - square) / 2f,
            start = (size.width - square) / 2f
        )
    ) {
        Column(modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(28.dp)
            .background(android.R.color.system_accent2_900)
            .appWidgetBackground()
        ) {
            val fixedBox = GlanceModifier
                .fillMaxWidth()
                .height(square / 7f)
            Text(
                text = "DECEMBER",
                style = TextStyle(
                    color = ColorProvider(android.R.color.system_accent1_400)
                ),
                modifier = fixedBox
            )
            MonthDayRow(-1, square, fixedBox)
            for (i in 0..5) { MonthDayRow(i, square, fixedBox) }
        }
    }
}

@Composable fun MonthDayRow(
    row: Int = 0, // -1 = header
    size: Dp = 0.dp,
    modifier: GlanceModifier = GlanceModifier
) = Row(modifier) {
    val fixedBox = GlanceModifier.fillMaxHeight().width(size / 7f)
    if (row >= 0) {
        for (i in 0..7) {
            Column(fixedBox) {
                Text("${row * i}")
                Row {
                    Box {} // dots
                }
            }
        }
    } else {
        Text("D", fixedBox)
    }
}

@Composable fun AppWidgetContent(
    data: Set<Event> = setOf(),
    modifier: GlanceModifier = GlanceModifier
) = Column(modifier = modifier
    .fillMaxSize()
    .cornerRadius(28.dp)
    .background(android.R.color.system_accent2_900)
    .appWidgetBackground()
) {
    val size = LocalSize.current
    if (size.height > 1.cell)
        Header(
            condensedTitle = size.width < 3.cell,
            hideAddButton = size.width < 2.cell
        )
    EventList(
        data = data
            .groupBy { it.begin.toLocalDate() }
            .entries.map { (key, value) -> (key to value
                .sortedWith(compareBy(Event::begin, Event::calendar)))},
        hideSidebar = size.width < 3.cell
    )
}

@Composable fun Header(
    condensedTitle: Boolean = false,
    hideAddButton: Boolean = false,
    modifier: GlanceModifier = GlanceModifier
) = Row(modifier = modifier
    .fillMaxWidth()
    .height(48.dp)
    .background(android.R.color.system_accent2_700)
) {
    Column(modifier = GlanceModifier
        .fillMaxHeight()
        .padding(start = 16.dp, top = 4.dp, bottom = 4.dp)
        .defaultWeight()
        .clickable(actionStartActivity(Event.view()))
    ) {
        if (!condensedTitle) {
            Spacer(GlanceModifier.height(10.dp))
        } else {
            Text(
                text = DateTimeFormatter.ofPattern("E").format(ZonedDateTime.now()),
                style = TextStyle(
                    color = ColorProvider(android.R.color.system_accent2_100),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal
                ),
            )
        }
        Text(
            text = DateTimeFormatter.ofPattern(if (!condensedTitle) "MMMM" else "MMM dd").format(ZonedDateTime.now()),
            style = TextStyle(
                color = ColorProvider(android.R.color.system_accent2_100),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            ),
            modifier = GlanceModifier.defaultWeight()
        )
    }
    if (!hideAddButton) {
        Image(
            ImageProvider(R.drawable.ic_add),
            "add",
            modifier = GlanceModifier
                .size(48.dp)
                .padding(end = 8.dp, top = 12.dp, bottom = 8.dp)
                .clickable(actionStartActivity(Event.create()))
        )
    }
}

@Composable fun EventList(
    data: List<Pair<LocalDate, List<Event>>>,
    hideSidebar: Boolean = false,
    modifier: GlanceModifier = GlanceModifier
) = LazyColumn(modifier = modifier.fillMaxWidth()) {
    itemsIndexed(data) { index, (key, value) ->
        if (!hideSidebar) {
            EventListSectionExpanded(
                highlighted = index == 0,
                date = key,
                events = value,
                modifier = GlanceModifier.padding(top = 4.dp, bottom = 2.dp)
            )
        } else {
            EventListSectionCondensed(
                highlighted = index == 0,
                date = key,
                events = value,
            )
        }
    }
    if (hideSidebar)
        item { Spacer(GlanceModifier.height(6.dp)) }
}

@Composable fun EventListSectionCondensed(
    highlighted: Boolean = false,
    date: LocalDate,
    events: List<Event>,
    modifier: GlanceModifier = GlanceModifier
) = Column(modifier = modifier.fillMaxWidth()) {
    if (!highlighted)
        SectionHeaderLine(date)
    else Spacer(GlanceModifier.height(8.dp))
    events.forEach { EventItem(it) }
}

@Composable fun EventListSectionExpanded(
    highlighted: Boolean = false,
    date: LocalDate,
    events: List<Event>,
    modifier: GlanceModifier = GlanceModifier
) = Column(modifier = modifier
    .fillMaxWidth()
) {
    val size = LocalSize.current
    val firstDayOfWeek = DayOfWeek.MONDAY // WeekFields.of(Locale.getDefault()).firstDayOfWeek
    if (date.dayOfWeek == firstDayOfWeek && !highlighted)
        SectionWeekDivider(date)
    Row(modifier = modifier
        .wrapContentHeight()
        .fillMaxWidth()
        .padding(start = 4.dp)
    ) {
        SectionHeaderBubble(highlighted, date)
        Column(modifier = GlanceModifier.fillMaxWidth().padding(start = (-4).dp)) {
            events.forEach {
                EventItem(it,
                    larger = true,
                    alwaysShowTimes = size.width > 3.cell,
                    modifier = GlanceModifier
                        .defaultWeight()
                        .wrapContentHeight()
                )
            }
        }
    }
}

@Composable fun SectionHeaderBubble(
    highlighted: Boolean = false,
    date: LocalDate,
    modifier: GlanceModifier = GlanceModifier
) = Column(modifier = modifier
    .size(40.dp)
    .cornerRadius(20.dp)
    .background(if (highlighted) ColorProvider(android.R.color.system_accent1_200)
                else ColorProvider(Color.Transparent))
) {
    Text(
        text = with(DateTimeFormatter.ofPattern("E").format(date)) {
            if (highlighted) this.substring(0..0) else this
        },
        style = TextStyle(
            color = if (highlighted) ColorProvider(android.R.color.system_accent2_800)
            else ColorProvider(android.R.color.system_accent2_200),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        ),
        modifier = GlanceModifier.fillMaxWidth().padding(bottom = (-4).dp)
    )
    Text(
        text = DateTimeFormatter.ofPattern("d").format(date),
        style = TextStyle(
            color = if (highlighted) ColorProvider(android.R.color.system_accent2_800)
            else ColorProvider(android.R.color.system_accent2_100),
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        ),
        modifier = GlanceModifier.fillMaxWidth().padding(top = (-2).dp)
    )
}

@Composable fun SectionHeaderLine(
    date: LocalDate,
    modifier: GlanceModifier = GlanceModifier
) = Text(
    text = DateTimeFormatter.ofPattern(
        if (date.isEqual(LocalDate.now().plusDays(1)))
            "'Tomorrow', MMM d" else "E, MMM d"
    ).format(date),
    style = TextStyle(
        color = ColorProvider(android.R.color.system_accent2_100),
        fontSize = 16.sp,
        fontWeight = FontWeight.Medium
    ),
    modifier = modifier
        .fillMaxWidth()
        .wrapContentHeight()
        .padding(start = 16.dp, end = 12.dp, top = 13.dp, bottom = 8.dp)
)

@Composable fun SectionWeekDivider(
    date: LocalDate,
    modifier: GlanceModifier = GlanceModifier
) = Column(modifier.fillMaxWidth()) {
    val now = DateTimeFormatter.ofPattern("MMM d").format(date)
    val next = with(date.plusWeeks(1L).minusDays(1L)) {
        DateTimeFormatter
            .ofPattern(if (this.month == date.month) "d" else "MMM d")
            .format(this)
    }
    Spacer(GlanceModifier
        .height(1.dp)
        .fillMaxWidth()
        .background(ColorProvider(android.R.color.system_accent2_600)))
    Text(
        text = "$now — $next",
        style = TextStyle(
            color = ColorProvider(android.R.color.system_accent2_400),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        ),
        modifier = GlanceModifier.padding(start = 40.dp + 12.dp, top = 8.dp, bottom = 8.dp)
    )
}

@Composable fun EventItem(
    event: Event,
    larger: Boolean = false,
    alwaysShowTimes: Boolean = false,
    modifier: GlanceModifier = GlanceModifier
) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = modifier
        .fillMaxSize()
        .padding(start = 8.dp, end = 8.dp, bottom = 4.dp)
) {
    Row(modifier = GlanceModifier
        .fillMaxSize()
        .padding(
            start = 8.dp * (if (larger) 1.25f else 1f),
            end = 2.dp * (if (larger) 1 else 1),
            top = 4.dp * (if (larger) 2 else 1),
            bottom = 4.dp * (if (larger) 2 else 1)
        )
        .background(event.color.desaturate(0.2f, 0.0f, 0.0f, 0.0f))
        .cornerRadius(8.dp)
        .clickable(actionStartActivity(event.view()))
    ) {
        Column(GlanceModifier.defaultWeight()) {
            Text(
                text = event.title,
                style = TextStyle(
                    color = ColorProvider(android.R.color.system_neutral1_100),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                ),
                modifier = GlanceModifier.fillMaxWidth().height(18.dp).padding(top = (-4).dp + (if (event.allDay) 2.dp else 0.dp))
            )
            if (!event.allDay) {
                Text(
                    text = if (alwaysShowTimes && larger) event.location else event.summary,
                    style = TextStyle(
                        color = ColorProvider(android.R.color.system_neutral1_100),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal
                    ),
                    modifier = GlanceModifier.fillMaxWidth().height(18.dp).padding(top = (-2).dp)
                )
            }
        }
        if (alwaysShowTimes && larger) {
            Column(GlanceModifier.padding(start = 2.dp, end = 4.dp)) {
                Text(
                    text = if (event.allDay) "all-day" else
                        DateTimeFormatter.ofPattern("h:mm a").format(event.begin),
                    style = TextStyle(
                        color = ColorProvider(android.R.color.system_neutral1_100),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Normal,
                        textAlign = TextAlign.Right
                    ),
                    modifier = GlanceModifier.fillMaxWidth().height(18.dp)
                )
                if (!event.allDay) {
                    Text(
                        text = DateTimeFormatter.ofPattern("h:mm a").format(event.end),
                        style = TextStyle(
                            color = ColorProvider(android.R.color.system_neutral1_100),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Normal,
                            textAlign = TextAlign.Right
                        ),
                        modifier = GlanceModifier.fillMaxWidth().height(18.dp).padding(top = (-2).dp)
                    )
                }
            }
        }
    }
}

fun Color.desaturate(factor: Float = 0.2f, lumaR: Float = 0.3f, lumaG: Float = 0.6f, lumaB: Float = 0.1f): Color {
    val r = this.component1()
    val g = this.component2()
    val b = this.component3()
    val l = lumaR*r + lumaG*g + lumaB*b
    val newR = r + factor * (l - r)
    val newG = g + factor * (l - g)
    val newB = b + factor * (l - b)
    return Color(newR, newG, newB, this.alpha, this.colorSpace)
}

// Helper to map Launcher Cells to (roughly) the correct Dp values.
inline val Int.cell: Dp get() = Dp(value = ((70 * this) - 30).toFloat())
