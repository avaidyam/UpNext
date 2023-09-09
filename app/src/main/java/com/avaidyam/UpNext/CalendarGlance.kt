@file:Suppress("PackageName")
package com.avaidyam.UpNext

/*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@Composable
fun GlanceScheduleCalendar(
    state: ScheduleCalendarState,
    modifier: GlanceModifier = GlanceModifier,
    viewSpan: Long = 48 * 3600L, // in seconds
    sections: List<Event.Section> = emptyList(),
    now: ZonedDateTime = ZonedDateTime.now(),
    eventTimesVisible: Boolean = true
) = Box(
    modifier
        .fillMaxWidth()
        .scrollable(
            state.scrollableState,
            Orientation.Horizontal,
            flingBehavior = state.scrollFlingBehavior
        )
) {
    state.updateView(viewSpan, constraints.maxWidth)

    Column {
        GlanceDaysRow(
            state = state,
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        )

        GlanceHoursRow(state)

        Box(modifier = GlanceModifier.fillMaxWidth()) {
            Column {
                sections.forEach {
                    GlanceSectionRow(
                        section = it,
                        state = state,
                        eventTimesVisible = eventTimesVisible
                    )
                }
            }

            // hour dividers
            Canvas(modifier = GlanceModifier.matchParentSize()) {
                state.visibleHours.forEach { ZonedDateTime ->
                    val offsetPercent = state.offsetFraction(ZonedDateTime)
                    drawLine(
                        color = Color.Gray,
                        strokeWidth = 2f,
                        start = Offset(offsetPercent * size.width, 0f),
                        end = Offset(offsetPercent * size.width, size.height),
                        pathEffect = PathEffect.dashPathEffect(
                            intervals = floatArrayOf(10f, 20f),
                            phase = 5f
                        )
                    )
                }
            }
        }
    }

    GlanceDayDividers(
        state = state,
        modifier = GlanceModifier.matchParentSize()
    )

    // "now" indicator
    Canvas(modifier = GlanceModifier.matchParentSize()) {
        val offsetPercent = state.offsetFraction(now)
        drawLine(
            color = Color.Magenta,
            strokeWidth = 6f,
            start = Offset(offsetPercent * size.width, 0f),
            end = Offset(offsetPercent * size.width, size.height)
        )
        drawCircle(
            Color.Magenta,
            center = Offset(offsetPercent * size.width, 12f),
            radius = 12f
        )
    }
}

@Composable
fun GlanceSectionRow(
    section: Event.Section,
    state: ScheduleCalendarState,
    eventTimesVisible: Boolean
) {
    Column(GlanceModifier.animateContentSize()) {
        val eventMap = section.events.map { event ->
            Triple(
                event,
                event.begin.isAfter(state.startDateTime) && event.begin.isBefore(state.endDateTime),
                event.end.isAfter(state.startDateTime) && event.end.isBefore(state.endDateTime),
            )
        }.filter { (event, startHit, endHit) ->
            startHit || endHit || (event.begin.isBefore(state.startDateTime) && event.end.isAfter(state.endDateTime))
        }

        Text(
            text = section.name,
            fontSize = 12.sp,
            fontWeight = FontWeight.W500,
            modifier = GlanceModifier.padding(4.dp)
        )
        if (eventMap.isNotEmpty()) {
            Box(GlanceModifier.fillMaxWidth()) {
                eventMap.forEach { (event, startHit, endHit) ->
                    val (width, offsetX) = state.widthAndOffsetForEvent(
                        start = event.begin,
                        end = event.end,
                        totalWidth = constraints.maxWidth
                    )

                    val shape = when {
                        startHit && endHit -> RoundedCornerShape(4.dp)
                        startHit -> RoundedCornerShape(
                            topStart = 4.dp,
                            bottomStart = 4.dp
                        )
                        endHit -> RoundedCornerShape(
                            topEnd = 4.dp,
                            bottomEnd = 4.dp
                        )
                        else -> RoundedCornerShape(4.dp)
                    }

                    Column(modifier = GlanceModifier
                        .padding(vertical = 8.dp)
                        .width(with(LocalDensity.current) { width.toDp() })
                        .offset { IntOffset(offsetX, 0) }
                        .background(event.color, shape = shape)
                        .clip(shape)
                        .clickable { }
                        .padding(4.dp)
                    ) {
                        Text(
                            text = event.title,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = GlanceModifier.fillMaxWidth()
                        )
                        AnimatedVisibility(visible = eventTimesVisible) {
                            Text(
                                text = event.begin.format(DateTimeFormatter.ofPattern("HH:mm")) + " - " +
                                        event.end.format(DateTimeFormatter.ofPattern("HH:mm")),
                                fontSize = 12.sp,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = GlanceModifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GlanceDaysRow(
    state: ScheduleCalendarState,
    modifier: GlanceModifier = GlanceModifier
) {
    Box(modifier = modifier) {
        (state.startDateTime daysBetween state.endDateTime).forEach { ZonedDateTime ->
            val (width, offsetX) = state.widthAndOffsetForEvent(
                start = ZonedDateTime,
                end = ZonedDateTime.plusDays(1),
                totalWidth = constraints.maxWidth
            )
            Column(modifier = GlanceModifier
                .width(with(LocalDensity.current) { width.toDp() })
                .offset { IntOffset(offsetX, 0) }
                .padding(horizontal = 8.dp)
            ) {
                Text(
                    text = ZonedDateTime.format(DateTimeFormatter.ofPattern("MMM, dd")),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    modifier = GlanceModifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
internal fun GlanceHoursRow(
    state: ScheduleCalendarState
) {
    AnimatedVisibility(visible = state.visibleHours.isNotEmpty()) {
        Layout(
            content = {
                state.visibleHours.forEach { ZonedDateTime ->
                    Text(
                        ZonedDateTime.format(DateTimeFormatter.ofPattern("hh a")),
                        fontSize = 12.sp,
                        modifier = GlanceModifier.then(
                            ZonedDateTimeData(ZonedDateTime)
                        )
                    )
                }
            }
        ) { measurables, constraints ->
            val placeables = measurables.map { it.measure(constraints) to it.zonedDateTime }

            val width = constraints.maxWidth
            val height = if (placeables.isNotEmpty()) { placeables.maxOf { it.first.height } } else { 0 }
            layout(width, height) {
                placeables.forEach { (placeable, ZonedDateTime) ->
                    val origin = state.offsetFraction(ZonedDateTime) * width
                    val x = origin.toInt() - placeable.width / 2
                    placeable.placeRelative(x.coerceAtLeast(0), 0)
                }
            }
        }
    }
}

@Composable
fun GlanceDayDividers(
    state: ScheduleCalendarState,
    modifier: GlanceModifier = GlanceModifier
) {
    Canvas(modifier = modifier) {
        (state.startDateTime daysBetween state.endDateTime).forEach { ZonedDateTime ->
            val offsetPercent = state.offsetFraction(ZonedDateTime)
            drawLine(
                color = Color.Gray,
                strokeWidth = 4f,
                start = Offset(offsetPercent * size.width, 0f),
                end = Offset(offsetPercent * size.width, size.height),
                pathEffect = PathEffect.dashPathEffect(
                    intervals = floatArrayOf(10f, 20f),
                    phase = 5f
                )
            )
        }
    }
}

@Composable
fun GlanceScheduleCalendarLiveDemo(sections: List<Event.Section>? = null) {
    val ctx = LocalContext.current
    val viewSpan = remember { mutableStateOf(48 * 3600L) }
    val eventTimesVisible = remember { mutableStateOf(true) }
    Column(modifier = GlanceModifier.fillMaxHeight()) {
        Row {
            IconButton(onClick = {
                viewSpan.value = (viewSpan.value * 2).coerceAtMost(96 * 3600)
            }) {
                Icon(imageVector = Icons.Default.KeyboardArrowDown, contentDescription = "increase")
            }
            Spacer(modifier = GlanceModifier.width(8.dp))
            IconButton(onClick = {
                viewSpan.value = (viewSpan.value / 2).coerceAtLeast(3 * 3600)
            }) {
                Icon(imageVector = Icons.Default.KeyboardArrowUp, contentDescription = "decrease")
            }
            Spacer(modifier = GlanceModifier.width(8.dp))
            IconButton(onClick = {
                eventTimesVisible.value = !(eventTimesVisible.value)
            }) {
                Icon(imageVector = Icons.Default.Clear, contentDescription = "decrease")
            }
        }
        val calendarState = rememberScheduleCalendarState()
        Spacer(modifier = GlanceModifier.height(8.dp))
        ScheduleCalendar(
            state = calendarState,
            now = ZonedDateTime.now().plusHours(8),
            eventTimesVisible = eventTimesVisible.value,
            sections = sections ?: Event.list(ctx).groupBy { it.calendar }.map { Event.Section("${it.key}", it.value.toSet()) },
            viewSpan = viewSpan.value
        )
    }
}
*/
