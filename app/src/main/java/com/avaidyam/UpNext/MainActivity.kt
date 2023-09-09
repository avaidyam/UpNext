@file:Suppress("PackageName")
package com.avaidyam.UpNext

import android.os.*
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.LocalContext
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import java.time.ZonedDateTime
import kotlin.math.max

class MainActivity: ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Event.requestPermissionsIfNeeded(this)
        setContent {
            UpNextTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colors.background) {
                    Text("Hello World")
                }
            }
        }


        val events = Event.list(this, afterDays = 1U)
            .filter { !it.allDay }
            .sortedWith(compareBy(Event::begin, Event::calendar))
        val input = events.map { Event2(id="${it.id}", dateObj=Event2.Date(it.begin, it.end)) }
        Log.i("AppWidget-TEST", "input = ${input}")
        Log.i("AppWidget-TEST", "output = ${Test(input)}")

    }
}

class AppWidgetReceiver: GlanceAppWidgetReceiver() {
    class AppWidget: GlanceAppWidget() {
        override val sizeMode get() = androidx.glance.appwidget.SizeMode.Exact
        /*SizeMode.Responsive(setOf(
            DpSize(1.cell, 1.cell), // APP_ICON
            DpSize(2.cell, 1.cell), // SMALL_SQUARE
            DpSize(2.cell, 2.cell), // VERTICAL_RECT
            DpSize(3.cell, 2.cell), // BIG_SQUARE
            DpSize(5.cell, 1.cell), // HORIZONTAL_RECT
        ))*/
        @Composable override fun Content() =
            AppWidgetContent2(Event.list(LocalContext.current, afterDays = 1U))
            //AppWidgetContent(Event.list(LocalContext.current, afterDays = 14U)) // .redacted()
    }
    override val glanceAppWidget = AppWidget()
}

@Suppress("LocalVariableName")
@Composable
fun UpNextTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val Purple200 = Color(0xFFBB86FC)
    val Purple500 = Color(0xFF6200EE)
    val Purple700 = Color(0xFF3700B3)
    val Teal200 = Color(0xFF03DAC5)
    MaterialTheme(
        colors = when (darkTheme) {
            true -> darkColors(
                primary = Purple200,
                primaryVariant = Purple700,
                secondary = Teal200
            )
            false -> lightColors(
                primary = Purple500,
                primaryVariant = Purple700,
                secondary = Teal200
                /* Other default colors to override
                background = Color.White,
                surface = Color.White,
                onPrimary = Color.White,
                onSecondary = Color.Black,
                onBackground = Color.Black,
                onSurface = Color.Black,
                */
            )
        },
        typography = Typography(defaultFontFamily = FontFamily(fonts = listOf(
            Font(
                resId = R.font.google_sans_text,
                weight = FontWeight.W400,
                style = FontStyle.Normal
            ),
            Font(
                resId = R.font.google_sans_text_medium,
                weight = FontWeight.W500,
                style = FontStyle.Normal
            ),
            Font(
                resId = R.font.google_sans_text_bold,
                weight = FontWeight.W700,
                style = FontStyle.Normal
            ),
        ))),
        shapes = Shapes(
            small = RoundedCornerShape(4.dp),
            medium = RoundedCornerShape(4.dp),
            large = RoundedCornerShape(0.dp)
        ),
        content = content
    )
}
