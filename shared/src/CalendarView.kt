@file:Suppress("RestrictedApi")

package com.avaidyam.upnext

import android.app.ActivityOptions
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.RemoteViews
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.remote.creation.compose.action.PendingIntentAction
import androidx.compose.remote.creation.compose.action.RemoteAction
import androidx.compose.remote.creation.compose.action.rememberPendingIntentAction
import androidx.compose.remote.creation.compose.capture.RemoteCapturedDocument
import androidx.compose.remote.creation.compose.capture.RemoteCreationDisplayInfo
import androidx.compose.remote.creation.compose.capture.RemoteImageVector
import androidx.compose.remote.creation.compose.capture.captureSingleRemoteDocument
import androidx.compose.remote.creation.compose.capture.RemoteWriterEvents
import androidx.compose.remote.creation.compose.capture.toRemoteImageVector
import androidx.compose.remote.creation.RemoteComposeWriterAndroid
import androidx.compose.remote.creation.profile.Profile
import androidx.compose.remote.creation.profile.RcPlatformProfiles
import androidx.compose.remote.creation.compose.layout.RemoteAlignment
import androidx.compose.remote.creation.compose.layout.RemoteArrangement
import androidx.compose.remote.creation.compose.layout.RemoteBox
import androidx.compose.remote.creation.compose.layout.RemoteColumn
import androidx.compose.remote.creation.compose.layout.RemoteComposable
import androidx.compose.remote.creation.compose.layout.RemoteRow
import androidx.compose.remote.creation.compose.layout.RemoteText
import androidx.compose.remote.creation.compose.modifier.RemoteModifier
import androidx.compose.remote.creation.compose.modifier.background
import androidx.compose.remote.creation.compose.modifier.border
import androidx.compose.remote.creation.compose.modifier.clickable
import androidx.compose.remote.creation.compose.modifier.clip
import androidx.compose.remote.creation.compose.modifier.fillMaxSize
import androidx.compose.remote.creation.compose.modifier.fillMaxWidth
import androidx.compose.remote.creation.compose.modifier.height
import androidx.compose.remote.creation.compose.modifier.horizontalScroll
import androidx.compose.remote.creation.compose.modifier.offset
import androidx.compose.remote.creation.compose.modifier.padding
import androidx.compose.remote.creation.compose.modifier.rememberRemoteScrollState
import androidx.compose.remote.creation.compose.modifier.size
import androidx.compose.remote.creation.compose.modifier.verticalScroll
import androidx.compose.remote.creation.compose.modifier.width
import androidx.compose.remote.creation.compose.shapes.RemoteCircleShape
import androidx.compose.remote.creation.compose.shapes.RemoteRoundedCornerShape
import androidx.compose.remote.creation.compose.state.RemoteColor
import androidx.compose.remote.creation.compose.state.createThemedRemoteColor
import androidx.compose.remote.creation.compose.state.rc
import androidx.compose.remote.creation.compose.state.rdp
import androidx.compose.remote.creation.compose.state.rf
import androidx.compose.remote.creation.compose.state.rs
import androidx.compose.remote.creation.compose.state.rsp
import androidx.compose.remote.creation.compose.text.RemoteFontFamily
import androidx.compose.remote.creation.compose.text.RemoteFontWeight
import androidx.compose.remote.creation.compose.text.RemoteTextAlign
import androidx.compose.remote.creation.compose.text.RemoteTextOverflow
import androidx.compose.remote.foundation.icon.RemoteBasicIcon
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

// ============================================================================
// REMOTE COMPOSE UI STRUCTURE & DRAW INSTRUCTIONS CAPTURE
// ============================================================================

private const val TAG_REMOTE_WIDGET = "DayBlockRemote"
private const val EVENT_BORDER_WIDTH_DP = 1.0f
private val GoogleSansRemoteFontFamily: RemoteFontFamily = RemoteFontFamily.Named("google-sans")
private val NormalTitleStyle = androidx.compose.remote.creation.compose.text.RemoteTextStyle()
private val DeclinedTitleStyle =
  androidx.compose.remote.creation.compose.text.RemoteTextStyle(
    textDecoration = androidx.compose.remote.creation.compose.text.RemoteTextDecoration.LineThrough,
  )

private fun Color.opaque(): Color = Color(toArgb() or -0x1000000)

private data class EventCardColors(val bg: RemoteColor, val fg: RemoteColor, val border: RemoteColor)

private data class WidgetPalette(
  val widgetBg: RemoteColor,
  val hourBlock: RemoteColor,
  val primary: RemoteColor,
  val onPrimary: RemoteColor,
  val secondaryContainer: RemoteColor,
  val onSecondaryContainer: RemoteColor,
  val tertiaryContainer: RemoteColor,
  val onTertiaryContainer: RemoteColor,
  val onSurface: RemoteColor,
  val onSurfaceVariant: RemoteColor,
  val divider: RemoteColor,
  val isLightTheme: Boolean,
  val allowMultilineEvents: Boolean = false,
) {
  fun resolveEventColor(rawArgb: Int?): Color =
    rawArgb?.takeIf { it != 0 }?.let { mapExpressiveEventColor(it, isLightTheme) } ?: Color.Transparent

  fun calendarBarColor(rawEventColor: Int?, rawCalendarColor: Int?): Color? {
    val calArgb = rawCalendarColor?.takeIf { it != 0 } ?: return null
    val calColor = mapExpressiveEventColor(calArgb, isLightTheme)
    val eventColor = resolveEventColor(rawEventColor)
    return calColor.takeIf { it != eventColor }
  }

  fun cardColors(rawCalendarColor: Int?, isUnacceptedInvite: Boolean, isBirthday: Boolean = false): EventCardColors {
    if (isBirthday && !isUnacceptedInvite) {
      return EventCardColors(
        bg = tertiaryContainer,
        fg = onTertiaryContainer,
        border = hourBlock,
      )
    }
    val hasCustomColor = rawCalendarColor != null && rawCalendarColor != 0
    if (!hasCustomColor) {
      return EventCardColors(
        bg = if (isUnacceptedInvite) hourBlock else primary,
        fg = if (isUnacceptedInvite) primary else onPrimary,
        border = if (isUnacceptedInvite) primary else hourBlock,
      )
    }
    val eventColor = mapExpressiveEventColor(rawCalendarColor, isLightTheme)
    val fg =
      if (isUnacceptedInvite) {
        eventColor
      } else {
        eventColor.toTintedForeground(isDarkText = eventColor.luminance() > 0.36f)
      }
    return EventCardColors(
      bg = if (isUnacceptedInvite) hourBlock else eventColor.rc,
      fg = fg.rc,
      border = if (isUnacceptedInvite) eventColor.rc else hourBlock,
    )
  }
}

// Maps Google Calendar's Modern (24), Classic calendar (24), and Classic event (11) DB RGB hex
// codes to their sampled Material 3 Expressive light-mode shades. Dark mode is derived smoothly
// via HSL so both built-in and custom colors stay cohesive.
val EXPRESSIVE_EVENT_COLORS: Map<Int, Int> =
  mapOf(
    // Modern (Calendar & Event)
    0xAD1457 to 0xC15376, // Radicchio
    0xD81B60 to 0xE15E7E, // Cherry Blossom
    0xE67C73 to 0xEE978E, // Flamingo
    0xD50000 to 0xE3583B, // Tomato
    0xF4511E to 0xFA7B50, // Tangerine
    0xEF6C00 to 0xF78C48, // Pumpkin
    0xF09300 to 0xF6A94F, // Mango
    0xF6BF26 to 0xFBCA61, // Banana
    0xE4C441 to 0xECD06F, // Citron
    0xC0CA33 to 0xD0D466, // Avocado
    0x7CB342 to 0x98C26C, // Pistachio
    0x0B8043 to 0x509866, // Basil
    0x33B679 to 0x69C594, // Sage
    0x009688 to 0x54ACA0, // Eucalyptus
    0x039BE5 to 0x66AEE9, // Peacock
    0x4285F4 to 0x7A9CF5, // Cobalt
    0x7986CB to 0x949DD4, // Lavender
    0x3F51B5 to 0x6E71C2, // Blueberry
    0xB39DDB to 0xC2B0E2, // Wisteria
    0x9E69AF to 0xB186BE, // Amethyst
    0x8E24AA to 0xA55AB9, // Grape
    0x795548 to 0x967468, // Cocoa
    0x616161 to 0x7E7E7E, // Graphite
    0xA79B8E to 0xBAAEA0, // Birch
    // Classic calendar aliases
    0xCCA6AC to 0xC15376, // Radicchio
    0xF691B2 to 0xE15E7E, // Cherry Blossom
    0xD06B64 to 0xEE978E, // Flamingo
    0xF83A22 to 0xE3583B, // Tomato
    0xFA573C to 0xFA7B50, // Tangerine
    0xFF7537 to 0xF78C48, // Pumpkin
    0xFFAD46 to 0xF6A94F, // Mango
    0xFAD165 to 0xFBCA61, // Banana
    0xFBE983 to 0xECD06F, // Citron
    0xB3DC6C to 0xD0D466, // Avocado
    0x7BD148 to 0x98C26C, // Pistachio
    0x16A765 to 0x509866, // Basil
    0x92E1C0 to 0x69C594, // Sage
    0x42D692 to 0x54ACA0, // Eucalyptus
    0x9FE1E7 to 0x66AEE9, // Peacock
    0x9FC6E7 to 0x7A9CF5, // Cobalt
    0x9A9CFF to 0x949DD4, // Lavender
    0x4986E7 to 0x6E71C2, // Blueberry
    0xB99AFF to 0xC2B0E2, // Wisteria
    0xA47AE2 to 0xB186BE, // Amethyst
    0xCD74E6 to 0xA55AB9, // Grape
    0xAC725E to 0x967468, // Cocoa
    0xC2C2C2 to 0x7E7E7E, // Graphite
    0xCABDBF to 0xBAAEA0, // Birch
    // Classic event aliases
    0xA4BDFC to 0x949DD4, // Lavender
    0x7AE7BF to 0x69C594, // Sage
    0xDBADFF to 0xA55AB9, // Grape
    0xFF887C to 0xEE978E, // Flamingo
    0xFBD75B to 0xFBCA61, // Banana
    0xFFB878 to 0xFA7B50, // Tangerine
    0x46D6DB to 0x66AEE9, // Peacock
    0xE1E1E1 to 0x7E7E7E, // Graphite
    0x5484ED to 0x6E71C2, // Blueberry
    0x51B749 to 0x509866, // Basil
    0xDC2127 to 0xE3583B, // Tomato
  )

private fun Color.toDarkEventColor(): Color =
  FloatArray(3)
    .also {
      ColorUtils.colorToHSL(toArgb(), it)
      it[1] = (it[1] * 0.90f).coerceIn(0f, 1f)
      it[2] *= 1f - 0.10f * ((it[2] - 0.45f) / 0.30f).coerceIn(0f, 1f)
    }
    .let { Color(ColorUtils.HSLToColor(it)) }

private fun Color.toTintedForeground(isDarkText: Boolean): Color =
  FloatArray(3)
    .also {
      ColorUtils.colorToHSL(toArgb(), it)
      if (isDarkText) {
        it[1] = (it[1] * 0.85f).coerceIn(0f, 0.70f)
        it[2] = 0.15f
      } else {
        it[1] = (it[1] * 0.75f).coerceIn(0f, 0.60f)
        it[2] = 0.94f
      }
    }
    .let { Color(ColorUtils.HSLToColor(it)) }

private fun mapExpressiveEventColor(rawArgb: Int, isLightTheme: Boolean): Color {
  val rgb = rawArgb and 0x00FFFFFF
  val baseColor = Color(0xFF000000.toInt() or (EXPRESSIVE_EVENT_COLORS[rgb] ?: rgb))
  return if (isLightTheme) baseColor else baseColor.toDarkEventColor()
}

private fun resolveWidgetPalette(
  context: Context,
  scheme: ColorScheme,
  allowMultilineEvents: Boolean = false,
): WidgetPalette {
  val light = dynamicLightColorScheme(context)
  val dark = dynamicDarkColorScheme(context)
  return WidgetPalette(
    widgetBg =
      RemoteColor.createThemedRemoteColor(
        lightColorRes = android.R.color.system_secondary_container_light,
        darkColorRes = android.R.color.system_secondary_container_dark,
        lightFallback = light.secondaryContainer.opaque(),
        darkFallback = dark.secondaryContainer.opaque(),
      ),
    hourBlock =
      RemoteColor.createThemedRemoteColor(
        lightColorRes = android.R.color.system_surface_bright_light,
        darkColorRes = android.R.color.system_surface_bright_dark,
        lightFallback = light.surfaceBright.opaque(),
        darkFallback = dark.surfaceBright.opaque(),
      ),
    primary =
      RemoteColor.createThemedRemoteColor(
        lightColorRes = android.R.color.system_primary_light,
        darkColorRes = android.R.color.system_primary_dark,
        lightFallback = light.primary.opaque(),
        darkFallback = dark.primary.opaque(),
      ),
    onPrimary =
      RemoteColor.createThemedRemoteColor(
        lightColorRes = android.R.color.system_on_primary_light,
        darkColorRes = android.R.color.system_on_primary_dark,
        lightFallback = light.onPrimary.opaque(),
        darkFallback = dark.onPrimary.opaque(),
      ),
    secondaryContainer =
      RemoteColor.createThemedRemoteColor(
        lightColorRes = android.R.color.system_secondary_container_light,
        darkColorRes = android.R.color.system_secondary_container_dark,
        lightFallback = light.secondaryContainer.opaque(),
        darkFallback = dark.secondaryContainer.opaque(),
      ),
    onSecondaryContainer =
      RemoteColor.createThemedRemoteColor(
        lightColorRes = android.R.color.system_on_secondary_container_light,
        darkColorRes = android.R.color.system_on_secondary_container_dark,
        lightFallback = light.onSecondaryContainer.opaque(),
        darkFallback = dark.onSecondaryContainer.opaque(),
      ),
    tertiaryContainer =
      RemoteColor.createThemedRemoteColor(
        lightColorRes = android.R.color.system_tertiary_container_light,
        darkColorRes = android.R.color.system_tertiary_container_dark,
        lightFallback = light.tertiaryContainer.opaque(),
        darkFallback = dark.tertiaryContainer.opaque(),
      ),
    onTertiaryContainer =
      RemoteColor.createThemedRemoteColor(
        lightColorRes = android.R.color.system_on_tertiary_container_light,
        darkColorRes = android.R.color.system_on_tertiary_container_dark,
        lightFallback = light.onTertiaryContainer.opaque(),
        darkFallback = dark.onTertiaryContainer.opaque(),
      ),
    onSurface =
      RemoteColor.createThemedRemoteColor(
        lightColorRes = android.R.color.system_on_surface_light,
        darkColorRes = android.R.color.system_on_surface_dark,
        lightFallback = light.onSurface.opaque(),
        darkFallback = dark.onSurface.opaque(),
      ),
    onSurfaceVariant =
      RemoteColor.createThemedRemoteColor(
        lightColorRes = android.R.color.system_on_surface_variant_light,
        darkColorRes = android.R.color.system_on_surface_variant_dark,
        lightFallback = light.onSurfaceVariant.opaque(),
        darkFallback = dark.onSurfaceVariant.opaque(),
      ),
    divider =
      RemoteColor.createThemedRemoteColor(
        lightColorRes = android.R.color.system_outline_variant_light,
        darkColorRes = android.R.color.system_outline_variant_dark,
        lightFallback = light.outlineVariant.opaque(),
        darkFallback = dark.outlineVariant.opaque(),
      ),
    isLightTheme = scheme.surface.luminance() > 0.5f,
    allowMultilineEvents = allowMultilineEvents,
  )
}

private fun buildMaterialIcon(name: String, pathData: String): ImageVector =
  ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    .addPath(pathData = addPathNodes(pathData), fill = SolidColor(Color.Black))
    .build()

val MaterialAddIcon: ImageVector by lazy {
  buildMaterialIcon("MaterialAdd", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z")
}
val MaterialLockIcon: ImageVector by lazy {
  buildMaterialIcon(
    "MaterialLock",
    "M18,8h-1V6c0,-2.76 -2.24,-5 -5,-5S7,3.24 7,6v2H6c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V10c0,-1.1 -0.9,-2 -2,-2zM12,17c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2 2,0.9 2,2 -0.9,2 -2,2zM15.1,8H8.9V6c0,-1.71 1.39,-3.1 3.1,-3.1 1.71,0 3.1,1.39 3.1,3.1v2z",
  )
}

private fun buildMaterialRemoteIcon(name: String, pathData: String): RemoteImageVector =
  buildMaterialIcon(name, pathData).toRemoteImageVector()

private val MaterialRepeatRemoteIcon by lazy {
  buildMaterialRemoteIcon("MaterialRepeat", "M7,7h10v3l4,-4 -4,-4v3L5,5v6h2L7,7zM17,17L7,17v-3l-4,4 4,4v-3h12v-6h-2v4z")
}
private val MaterialCakeRemoteIcon by lazy {
  buildMaterialRemoteIcon(
    "MaterialCake",
    "M12,6c1.11,0 2,-0.9 2,-2 0,-0.38 -0.1,-0.73 -0.29,-1.03L12,0l-1.71,2.97c-0.19,0.3 -0.29,0.65 -0.29,1.03 0,1.1 0.9,2 2,2zM16.6,15.99l-1.07,-1.07 -1.08,1.07c-1.3,1.3 -3.58,1.31 -4.89,0l-1.07,-1.07 -1.09,1.07C6.75,16.64 5.88,17 4.96,17c-0.73,0 -1.4,-0.23 -1.96,-0.61L3,21c0,0.55 0.45,1 1,1h16c0.55,0 1,-0.45 1,-1v-4.61c-0.56,0.38 -1.23,0.61 -1.96,0.61 -0.92,0 -1.79,-0.36 -2.44,-1.01zM18,9h-5L13,7h-2v2L6,9c-1.66,0 -3,1.34 -3,3v1.54c0,1.08 0.88,1.96 1.96,1.96 0.52,0 1.02,-0.2 1.38,-0.57l2.14,-2.13 2.13,2.13c0.74,0.74 2.03,0.74 2.77,0l2.14,-2.13 2.13,2.13c0.37,0.37 0.86,0.57 1.38,0.57 1.08,0 1.96,-0.88 1.96,-1.96L21,12c0,-1.66 -1.34,-3 -3,-3z",
  )
}
private val MaterialGroupRemoteIcon by lazy {
  buildMaterialRemoteIcon(
    "MaterialGroup",
    "M16,11c1.66,0 2.99,-1.34 2.99,-3S17.66,5 16,5c-1.66,0 -3,1.34 -3,3s1.34,3 3,3zM8,11c1.66,0 2.99,-1.34 2.99,-3S9.66,5 8,5C6.34,5 5,6.34 5,8s1.34,3 3,3zM8,13c-2.33,0 -7,1.17 -7,3.5L1,19h14v-2.5c0,-2.33 -4.67,-3.5 -7,-3.5zM16,13c-0.29,0 -0.62,0.02 -0.97,0.05 1.16,0.84 1.97,1.97 1.97,3.45L17,19h6v-2.5c0,-2.33 -4.67,-3.5 -7,-3.5z",
  )
}
private val MaterialLocationPinRemoteIcon by lazy {
  buildMaterialRemoteIcon(
    "MaterialLocationPin",
    "M12,2C8.13,2 5,5.13 5,9c0,5.25 7,13 7,13s7,-7.75 7,-13c0,-3.87 -3.13,-7 -7,-7zM12,11.5c-1.38,0 -2.5,-1.12 -2.5,-2.5s1.12,-2.5 2.5,-2.5 2.5,1.12 2.5,2.5 -1.12,2.5 -2.5,2.5z",
  )
}
private val MaterialClockRemoteIcon by lazy {
  buildMaterialRemoteIcon(
    "MaterialClock",
    "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8zM12.5,7H11v6l5.25,3.15 0.75,-1.23 -4.5,-2.67z",
  )
}

private fun buildWidgetActivityPendingIntent(
  context: Context,
  requestCode: Int,
  intent: Intent,
): PendingIntent =
  PendingIntent.getActivity(
    context.applicationContext ?: context,
    requestCode,
    intent,
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    ActivityOptions.makeBasic()
      .setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE)
      .toBundle(),
  )

private fun RemoteModifier.clickableOrNone(action: RemoteAction?): RemoteModifier =
  if (action != null) clickable(action) else this

@Composable
private fun pendingActivityAction(requestCode: Int, buildIntent: (Context) -> Intent): RemoteAction? {
  val ctx = LocalContext.current
  val pi =
    runCatching { buildWidgetActivityPendingIntent(ctx, requestCode, buildIntent(ctx)) }.getOrNull()
      ?: return null
  return rememberPendingIntentAction { pi }
}

data class CapturedRemoteDayWidget(
  val capturedDocument: RemoteCapturedDocument,
  val widthPx: Int,
  val heightPx: Int,
  val widgetWidthDp: Float,
  val widgetHeightDp: Float,
)

// Workaround for remote-creation:1.0.0-alpha26, where WIDGETS_V6/WIDGETS_V7 drop writerCallback
// (RemoteWriterEvents). Passing writerCallback keeps PendingIntent storage working while retaining
// the widgets operations profile so clicks emit HostIdAction matching setOnClickPendingIntent.
private val LauncherWidgetProfile: Profile =
  RcPlatformProfiles.WIDGETS_V7.let { base ->
    Profile(
      base.apiLevel,
      base.operationsProfiles,
      base.platform,
      { base.supportedOperations },
    ) { displayInfo, profile, writerCallback ->
      RemoteComposeWriterAndroid(displayInfo, null, profile, writerCallback)
    }
  }

suspend fun captureRemoteDayWidget(
  context: Context,
  document: RemoteDayViewDocument,
  selectedCalendarsCount: Int,
  scheme: ColorScheme,
  widgetWidthDp: Float = 320f,
  widgetHeightDp: Float = 360f,
  appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
  emptyPromptIntent: ((Context) -> Intent)? = null,
  isWearEdgeButtons: Boolean = false,
): Result<CapturedRemoteDayWidget> =
  runCatching {
    val appCtx = context.applicationContext ?: context
    val safeWidthDp = widgetWidthDp.takeIf { it.isFinite() && it >= 120f } ?: 320f
    val safeHeightDp = widgetHeightDp.takeIf { it.isFinite() && it >= 120f } ?: 360f
    val densityDpi = appCtx.resources.displayMetrics.densityDpi.coerceAtLeast(160)
    val densityScale = densityDpi / 160f
    val widthPx = (safeWidthDp * densityScale).roundToInt().coerceAtLeast(200)
    val heightPx = (safeHeightDp * densityScale).roundToInt().coerceAtLeast(200)

    val capturedDoc =
      captureSingleRemoteDocument(
        context = appCtx,
        creationDisplayInfo = RemoteCreationDisplayInfo(widthPx, heightPx, densityDpi),
        profile = LauncherWidgetProfile,
        writerEvents = RemoteWriterEvents(),
        savedState = null,
      ) {
        DayBlockRemoteWidgetContent(
          document,
          selectedCalendarsCount,
          scheme,
          safeWidthDp,
          appWidgetId,
          emptyPromptIntent,
          isWearEdgeButtons,
        )
      }
    check(capturedDoc.bytes.isNotEmpty()) { "captureSingleRemoteDocument produced empty byte buffer" }
    CapturedRemoteDayWidget(capturedDoc, widthPx, heightPx, safeWidthDp, safeHeightDp)
  }.onFailure { err ->
    if (err is CancellationException) throw err
    Log.e(TAG_REMOTE_WIDGET, "Failed capturing RemoteCompose document", err)
  }

fun buildDrawInstructionRemoteViews(capturedDoc: RemoteCapturedDocument): RemoteViews =
  RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(capturedDoc.bytes)).build()).apply {
    capturedDoc.pendingIntents.forEach { actionId, pi ->
      setOnClickPendingIntent(PendingIntentAction.FIRST_ACTION_ID + actionId, pi)
    }
  }

@RemoteComposable
@Composable
fun DayBlockRemoteWidgetContent(
  document: RemoteDayViewDocument,
  selectedCalendarsCount: Int,
  scheme: ColorScheme,
  widgetWidthDp: Float = 320f,
  appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
  emptyPromptIntent: ((Context) -> Intent)? = null,
  isWearEdgeButtons: Boolean = false,
) {
  val containerWidthDp = widgetWidthDp.takeIf { it > 100f } ?: 320f
  val gutterWidthDp = 38f
  val gridWidthDp = (containerWidthDp - gutterWidthDp - 8f).coerceAtLeast(120f)
  val timelineWidthDp = gutterWidthDp + gridWidthDp
  val hourHeightDp = document.hourHeightDp.coerceIn(MIN_HOUR_HEIGHT_DP, MAX_HOUR_HEIGHT_DP)
  val validWidgetId = CalendarRepository.isValidWidgetId(appWidgetId)
  val widgetRequestOffset = if (validWidgetId) (appWidgetId and 0x3FFF) * 100_000 else 0
  val palette = resolveWidgetPalette(LocalContext.current, scheme, document.allowMultilineEvents)

  val visibleDays = document.days
  val showEmptyPrompt =
    selectedCalendarsCount == 0 && visibleDays.all { it.placements.isEmpty() && it.allDayEvents.isEmpty() }

  // FIXME: In the launcher's live wallpaper/color-picker preview, all child themed colors update
  // in real time except this root widgetBg until the widget is re-captured (wrapping in a
  // RemoteBox and swapping to system_secondary_container_* did not fix it).
  RemoteColumn(
    modifier = RemoteModifier.fillMaxSize().background(palette.widgetBg),
    verticalArrangement = RemoteArrangement.Top,
    horizontalAlignment = RemoteAlignment.Start,
  ) {
    if (showEmptyPrompt) {
      val openConfigAction =
        pendingActivityAction(widgetRequestOffset + 100) { ctx ->
          emptyPromptIntent?.invoke(ctx)
            ?: Intent().setClassName(ctx, "com.avaidyam.upnext.WidgetSettingsActivity").apply {
              if (validWidgetId) {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse("dayblock://widget/$appWidgetId")
              }
              flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }
      RemoteBox(
        modifier =
          RemoteModifier.fillMaxWidth()
            .padding(12.rdp, 6.rdp)
            .clip(RemoteRoundedCornerShape(12.rdp))
            .background(palette.secondaryContainer)
            .clickableOrNone(openConfigAction)
            .padding(12.rdp, 10.rdp),
        contentAlignment = RemoteAlignment.Center,
      ) {
        RemoteText(
          text = "Tap to choose which system calendars to display".rs,
          color = palette.onSecondaryContainer,
          fontSize = 16.rsp,
          fontWeight = RemoteFontWeight.Bold,
          fontFamily = GoogleSansRemoteFontFamily,
          maxLines = 1,
          overflow = RemoteTextOverflow.Ellipsis,
        )
      }
    }

    if (document.continuousScroll) {
      val scrollState = rememberRemoteScrollState()
      RemoteColumn(
        modifier = RemoteModifier.fillMaxWidth().weight(1f.rf).verticalScroll(scrollState),
        verticalArrangement = RemoteArrangement.Top,
        horizontalAlignment = RemoteAlignment.Start,
      ) {
        if (isWearEdgeButtons) {
          val createAction =
            pendingActivityAction(widgetRequestOffset + 101) { CalendarRepository.buildCreateEventIntent(it) }
          RemoteBox(
            modifier = RemoteModifier.fillMaxWidth().padding(0.rdp, 4.rdp, 0.rdp, 4.rdp),
            contentAlignment = RemoteAlignment.Center,
          ) {
            RemoteBox(
              modifier =
                RemoteModifier.width(120.rdp)
                  .height(38.rdp)
                  .clip(RemoteRoundedCornerShape(48.rdp, 48.rdp, 18.rdp, 18.rdp))
                  .background(palette.primary)
                  .clickableOrNone(createAction),
              contentAlignment = RemoteAlignment.Center,
            ) {
              val barMod = RemoteModifier.clip(RemoteRoundedCornerShape(1.rdp)).background(palette.onPrimary)
              RemoteBox(modifier = barMod.width(12.rdp).height(2.rdp))
              RemoteBox(modifier = barMod.width(2.rdp).height(12.rdp))
            }
          }
        }
        for ((idx, colSpec) in visibleDays.withIndex()) {
          RemoteSingleDayTimelineSection(
            colSpec = colSpec,
            currentTimeHour = document.currentTimeHour,
            currentTimeFormatted = document.currentTimeFormatted,
            compactDateHeader = document.compactDateHeader,
            showWeekNumber = document.showWeekNumber,
            showDayDivider = idx < visibleDays.lastIndex,
            widgetRequestOffset = widgetRequestOffset,
            palette = palette,
            gutterWidthDp = gutterWidthDp,
            timelineWidthDp = timelineWidthDp,
            gridWidthDp = gridWidthDp,
            hourHeightDp = hourHeightDp,
            hideHeaderCreateButton = isWearEdgeButtons,
          )
        }
        if (isWearEdgeButtons) {
          val optionsAction =
            pendingActivityAction(widgetRequestOffset + 102) { ctx ->
              emptyPromptIntent?.invoke(ctx) ?: Intent()
            }
          RemoteBox(
            modifier = RemoteModifier.fillMaxWidth().padding(0.rdp, 6.rdp, 0.rdp, 6.rdp),
            contentAlignment = RemoteAlignment.Center,
          ) {
            RemoteBox(
              modifier =
                RemoteModifier.width(120.rdp)
                  .height(38.rdp)
                  .clip(RemoteRoundedCornerShape(18.rdp, 18.rdp, 48.rdp, 48.rdp))
                  .background(palette.secondaryContainer)
                  .clickableOrNone(optionsAction),
              contentAlignment = RemoteAlignment.Center,
            ) {
              RemoteText(
                text = "Options".rs,
                color = palette.onSecondaryContainer,
                fontSize = 12.rsp,
                fontWeight = RemoteFontWeight.Bold,
                fontFamily = GoogleSansRemoteFontFamily,
                maxLines = 1,
              )
            }
          }
        } else {
          RemoteBox(modifier = RemoteModifier.fillMaxWidth().height(12.rdp))
        }
      }
    } else if (visibleDays.isNotEmpty()) {
      RemoteMultiDayColumnsContent(
        modifier = RemoteModifier.fillMaxWidth().weight(1f.rf),
        visibleDays = visibleDays,
        currentTimeHour = document.currentTimeHour,
        currentTimeFormatted = document.currentTimeFormatted,
        compactDateHeader = document.compactDateHeader,
        showWeekNumber = document.showWeekNumber,
        pinAllDayEvents = document.pinAllDayEvents,
        widgetRequestOffset = widgetRequestOffset,
        palette = palette,
        gutterWidthDp = gutterWidthDp,
        gridWidthDp = gridWidthDp,
        hourHeightDp = hourHeightDp,
      )
    }
  }
}

@RemoteComposable
@Composable
private fun RemoteMonthHeaderRow(
  monthLabel: String,
  monthYear: String?,
  dayStartMillis: Long,
  showCreateEventButton: Boolean,
  monthHeaderRequestCode: Int,
  createEventRequestCode: Int,
  palette: WidgetPalette,
) {
  val openMonthHeaderAction =
    pendingActivityAction(monthHeaderRequestCode) { CalendarRepository.buildOpenCalendarDayIntent(dayStartMillis, it) }
  RemoteRow(
    modifier =
      RemoteModifier.fillMaxWidth()
        .padding(6.rdp, if (showCreateEventButton) 4.rdp else 6.rdp, 8.rdp, 4.rdp),
    horizontalArrangement = if (showCreateEventButton) RemoteArrangement.SpaceBetween else RemoteArrangement.Start,
    verticalAlignment = RemoteAlignment.CenterVertically,
  ) {
    RemoteRow(
      modifier =
        RemoteModifier.clip(RemoteRoundedCornerShape(8.rdp))
          .clickableOrNone(openMonthHeaderAction)
          .padding(4.rdp, 2.rdp),
      horizontalArrangement = RemoteArrangement.spacedBy(5.rdp),
      verticalAlignment = RemoteAlignment.CenterVertically,
    ) {
      RemoteText(
        text = monthLabel.rs,
        color = palette.onSurface,
        fontSize = 17.rsp,
        fontWeight = RemoteFontWeight.Bold,
        fontFamily = GoogleSansRemoteFontFamily,
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
      if (monthYear != null) {
        RemoteText(
          text = monthYear.rs,
          color = palette.onSurfaceVariant,
          fontSize = 17.rsp,
          fontWeight = RemoteFontWeight.Thin,
          fontFamily = GoogleSansRemoteFontFamily,
          maxLines = 1,
          overflow = RemoteTextOverflow.Visible,
        )
      }
    }

    if (showCreateEventButton) {
      val createEventAction =
        pendingActivityAction(createEventRequestCode) { CalendarRepository.buildCreateEventIntent(it) }
      RemoteBox(
        modifier =
          RemoteModifier.width(48.rdp)
            .height(28.rdp)
            .clip(RemoteRoundedCornerShape(14.rdp))
            .background(palette.primary)
            .clickableOrNone(createEventAction),
        contentAlignment = RemoteAlignment.Center,
      ) {
        val barMod = RemoteModifier.clip(RemoteRoundedCornerShape(1.rdp)).background(palette.onPrimary)
        RemoteBox(modifier = barMod.width(12.rdp).height(2.rdp))
        RemoteBox(modifier = barMod.width(2.rdp).height(12.rdp))
      }
    }
  }
}

@RemoteComposable
@Composable
private fun RemoteHourGutterLabel(
  hour24: Int,
  isFirstRow: Boolean,
  lineY: Float,
  gutterWidthDp: Float,
  onSurfaceVariantColor: RemoteColor,
) {
  val (hourNumText, amPmText) = formatHourParts12(hour24)
  val labelTopDp = if (isFirstRow) lineY else (lineY - 8f).coerceAtLeast(0f)
  RemoteBox(
    modifier =
      RemoteModifier.offset(0.rdp, labelTopDp.rdp)
        .width(gutterWidthDp.rdp)
        .padding(0.rdp, 0.rdp, 4.rdp, 0.rdp),
    contentAlignment = if (isFirstRow) RemoteAlignment.TopEnd else RemoteAlignment.CenterEnd,
  ) {
    RemoteRow(
      modifier = RemoteModifier.fillMaxWidth(),
      horizontalArrangement = RemoteArrangement.End,
      verticalAlignment = RemoteAlignment.Bottom,
    ) {
      RemoteText(
        text = hourNumText.rs,
        color = onSurfaceVariantColor,
        fontSize = 12.rsp,
        fontWeight = RemoteFontWeight.Bold,
        fontFamily = GoogleSansRemoteFontFamily,
        maxLines = 1,
        overflow = RemoteTextOverflow.Visible,
      )
      RemoteText(
        text = amPmText.rs,
        modifier = RemoteModifier.padding(1.5f.rdp, 0.rdp, 0.rdp, 1.rdp),
        color = onSurfaceVariantColor,
        fontSize = 9.rsp,
        fontWeight = RemoteFontWeight.Normal,
        fontFamily = GoogleSansRemoteFontFamily,
        maxLines = 1,
        overflow = RemoteTextOverflow.Visible,
      )
    }
  }
}

@RemoteComposable
@Composable
private fun RemoteNowPill(
  modifier: RemoteModifier,
  pillWidthDp: Float,
  pillHeightDp: Float,
  currentTimeFormatted: String,
  palette: WidgetPalette,
) {
  RemoteBox(
    modifier =
      modifier
        .width(pillWidthDp.rdp)
        .height(pillHeightDp.rdp)
        .clip(RemoteRoundedCornerShape((pillHeightDp * 0.5f).rdp))
        .background(palette.primary),
    contentAlignment = RemoteAlignment.Center,
  ) {
    RemoteText(
      text = currentTimeFormatted.rs,
      color = palette.onPrimary,
      fontSize = 11.rsp,
      fontWeight = RemoteFontWeight.Bold,
      fontFamily = GoogleSansRemoteFontFamily,
      textAlign = RemoteTextAlign.Center,
      maxLines = 1,
      overflow = RemoteTextOverflow.Visible,
    )
  }
}

@RemoteComposable
@Composable
private fun RemoteSingleDayTimelineSection(
  colSpec: RemoteDayColumnSpec,
  currentTimeHour: Float,
  currentTimeFormatted: String,
  compactDateHeader: Boolean,
  showWeekNumber: Boolean,
  showDayDivider: Boolean,
  widgetRequestOffset: Int,
  palette: WidgetPalette,
  gutterWidthDp: Float,
  timelineWidthDp: Float,
  gridWidthDp: Float,
  hourHeightDp: Float,
  hideHeaderCreateButton: Boolean = false,
) {
  val hourCount = (colSpec.windowEndHour - colSpec.windowStartHour).coerceAtLeast(2)
  val timelineHeightDp = hourCount * hourHeightDp
  val allDayCardHeightDp = (hourHeightDp * 0.5f - 2f).coerceAtLeast(26f)
  val eventGeometries = colSpec.computeNativeEventGeometries(gutterWidthDp, gridWidthDp, hourHeightDp)
  val hasAllDayEvents = colSpec.allDayEvents.isNotEmpty()
  val dayBaseRequestCode = widgetRequestOffset + 10_000 + (colSpec.dayIndex + 20) * 1_000
  val openCalendarDayAction =
    pendingActivityAction(dayBaseRequestCode) { CalendarRepository.buildOpenCalendarDayIntent(colSpec.dayStartMillis, it) }

  RemoteColumn(
    modifier =
      RemoteModifier.fillMaxWidth()
        .padding(0.rdp, if (colSpec.monthHeaderLabel != null) 0.rdp else 4.rdp, 0.rdp, 4.rdp),
    verticalArrangement = RemoteArrangement.Top,
    horizontalAlignment = RemoteAlignment.Start,
  ) {
    if (colSpec.monthHeaderLabel != null) {
      RemoteMonthHeaderRow(
        monthLabel = colSpec.monthHeaderLabel,
        monthYear = colSpec.monthHeaderYear,
        dayStartMillis = colSpec.dayStartMillis,
        showCreateEventButton = !hideHeaderCreateButton && colSpec.showCreateEventButton,
        monthHeaderRequestCode = dayBaseRequestCode + 900,
        createEventRequestCode = widgetRequestOffset + 9000,
        palette = palette,
      )
    }

    if (!compactDateHeader) {
      RemoteRow(
        modifier = RemoteModifier.width(timelineWidthDp.rdp).padding(0.rdp, 2.rdp, 0.rdp, 4.rdp),
        horizontalArrangement = RemoteArrangement.Start,
        verticalAlignment = RemoteAlignment.CenterVertically,
      ) {
        if (showWeekNumber) {
          RemoteBox(
            modifier = RemoteModifier.width(gutterWidthDp.rdp).padding(0.rdp, 0.rdp, 4.rdp, 0.rdp),
            contentAlignment = RemoteAlignment.CenterEnd,
          ) {
            if (colSpec.weekNumberLabel.isNotEmpty()) {
              RemoteWeekNumberGutterLabel(colSpec.weekNumberLabel, palette)
            }
          }
        }
        RemoteBox(
          modifier =
            RemoteModifier.width((if (showWeekNumber) gridWidthDp else timelineWidthDp).rdp)
              .clip(RemoteRoundedCornerShape(8.rdp))
              .clickableOrNone(openCalendarDayAction)
              .padding(if (showWeekNumber) 2.rdp else 8.rdp, 4.rdp),
          contentAlignment = RemoteAlignment.CenterStart,
        ) {
          RemoteDayHeaderTitleRow(colSpec.dateSubtitle, 14f, 6f, colSpec.dayIndex == 0, palette)
        }
      }
    }

    if (hasAllDayEvents) {
      val allDayCount = colSpec.allDayEvents.size
      val allDaySectionHeightDp =
        (allDayCount * allDayCardHeightDp + (allDayCount - 1).coerceAtLeast(0) * 4f)
          .coerceAtLeast(if (compactDateHeader) 40f else 0f)
      RemoteRow(
        modifier = RemoteModifier.width(timelineWidthDp.rdp).padding(0.rdp, 1.rdp, 0.rdp, 1.rdp),
        horizontalArrangement = RemoteArrangement.Start,
        verticalAlignment = RemoteAlignment.Top,
      ) {
        if (compactDateHeader) {
          RemoteBox(
            modifier = RemoteModifier.width(gutterWidthDp.rdp).clip(RemoteRoundedCornerShape(8.rdp)).clickableOrNone(openCalendarDayAction),
            contentAlignment = RemoteAlignment.TopCenter,
          ) {
            RemoteDayGutterDateBadge(colSpec, palette)
          }
        } else {
          RemoteBox(
            modifier = RemoteModifier.width(gutterWidthDp.rdp).height(allDayCardHeightDp.rdp).padding(0.rdp, 0.rdp, 4.rdp, 0.rdp),
            contentAlignment = RemoteAlignment.CenterEnd,
          ) {
            RemoteAllDayGutterLabel(palette.onSurfaceVariant)
          }
        }

        RemoteColumn(
          modifier = RemoteModifier.width(gridWidthDp.rdp).height(allDaySectionHeightDp.rdp),
          verticalArrangement = RemoteArrangement.spacedBy(4.rdp),
          horizontalAlignment = RemoteAlignment.Start,
        ) {
          for ((idx, allDay) in colSpec.allDayEvents.withIndex()) {
            RemoteAllDayEventCard(allDay, colSpec.dayStartMillis, dayBaseRequestCode + 1 + idx, gridWidthDp, allDayCardHeightDp, palette)
          }
        }
      }
    }

    RemoteBox(
      modifier = RemoteModifier.width(timelineWidthDp.rdp).height(timelineHeightDp.rdp),
      contentAlignment = RemoteAlignment.TopStart,
    ) {
      for (i in 0 until hourCount) {
        val lineY = i * hourHeightDp
        RemoteBox(
          modifier =
            RemoteModifier.offset(gutterWidthDp.rdp, (lineY + 1.5f).rdp)
              .width(gridWidthDp.rdp)
              .height((hourHeightDp - 3f).rdp)
              .clip(RemoteRoundedCornerShape(6.rdp))
              .background(palette.hourBlock)
        )
        if (compactDateHeader && !hasAllDayEvents && i == 0) {
          RemoteBox(
            modifier =
              RemoteModifier.offset(0.rdp, lineY.rdp)
                .width(gutterWidthDp.rdp)
                .clip(RemoteRoundedCornerShape(8.rdp))
                .clickableOrNone(openCalendarDayAction),
            contentAlignment = RemoteAlignment.TopCenter,
          ) {
            RemoteDayGutterDateBadge(colSpec, palette)
          }
        } else {
          RemoteHourGutterLabel(colSpec.windowStartHour + i, i == 0, lineY, gutterWidthDp, palette.onSurfaceVariant)
        }
      }

      for ((idx, geo) in eventGeometries.withIndex()) {
        RemoteTimedEventBlock(geo, colSpec.dayStartMillis, dayBaseRequestCode + 200 + idx, palette)
      }

      if (colSpec.dayIndex == 0 && currentTimeHour in colSpec.windowStartHour.toFloat()..colSpec.windowEndHour.toFloat()) {
        val pillHeightDp = 18f
        val pillWidthDp = (gutterWidthDp - 2f).coerceAtLeast(32f)
        val barWidthDp = (timelineWidthDp - pillWidthDp).coerceAtLeast(gridWidthDp)
        val nowOffsetDp = ((currentTimeHour - colSpec.windowStartHour) * hourHeightDp - pillHeightDp * 0.5f).coerceAtLeast(0f)

        RemoteRow(
          modifier = RemoteModifier.offset(0.rdp, nowOffsetDp.rdp).width((pillWidthDp + barWidthDp).rdp).height(pillHeightDp.rdp),
          horizontalArrangement = RemoteArrangement.Start,
          verticalAlignment = RemoteAlignment.CenterVertically,
        ) {
          RemoteNowPill(RemoteModifier, pillWidthDp, pillHeightDp, currentTimeFormatted, palette)
          RemoteBox(modifier = RemoteModifier.width(barWidthDp.rdp).height(2.rdp).background(palette.primary))
        }
      }
    }

    if (showDayDivider) {
      RemoteBox(
        modifier = RemoteModifier.fillMaxWidth().padding(0.rdp, 10.rdp, 0.rdp, 0.rdp).height(1.rdp).background(palette.divider)
      )
    }
  }
}

@RemoteComposable
@Composable
private fun RemoteMultiDayColumnsContent(
  modifier: RemoteModifier = RemoteModifier.fillMaxSize(),
  visibleDays: List<RemoteDayColumnSpec>,
  currentTimeHour: Float,
  currentTimeFormatted: String,
  compactDateHeader: Boolean,
  showWeekNumber: Boolean,
  pinAllDayEvents: Boolean,
  widgetRequestOffset: Int,
  palette: WidgetPalette,
  gutterWidthDp: Float,
  gridWidthDp: Float,
  hourHeightDp: Float,
) {
  val firstDay = visibleDays.first()
  val dayCount = visibleDays.size.coerceAtLeast(1)
  val rawColWidthDp = gridWidthDp / dayCount.toFloat()
  val needsHorizontalScroll = rawColWidthDp < 92f
  val colWidthDp = if (needsHorizontalScroll) 96f else rawColWidthDp
  val colGapDp = if (dayCount > 1) 3f else 0f
  val cardWidthDp = (colWidthDp - colGapDp).coerceAtLeast(56f)
  val totalSheetWidthDp = gutterWidthDp + dayCount * colWidthDp

  val allDayCardHeightDp = (hourHeightDp * 0.5f - 2f).coerceAtLeast(26f)
  val maxAllDayCount = visibleDays.maxOfOrNull { it.allDayEvents.size } ?: 0
  val allDaySectionHeightDp =
    if (maxAllDayCount > 0) maxAllDayCount * allDayCardHeightDp + (maxAllDayCount - 1) * 4f else 0f

  val sharedStartH = firstDay.windowStartHour
  val sharedEndH = firstDay.windowEndHour
  val hourCount = (sharedEndH - sharedStartH).coerceAtLeast(2)
  val timelineHeightDp = hourCount * hourHeightDp

  val verticalScrollState = rememberRemoteScrollState()
  val horizontalScrollState = if (needsHorizontalScroll) rememberRemoteScrollState() else null

  RemoteColumn(
    modifier = modifier,
    verticalArrangement = RemoteArrangement.Top,
    horizontalAlignment = RemoteAlignment.Start,
  ) {
    if (firstDay.monthHeaderLabel != null) {
      RemoteMonthHeaderRow(
        monthLabel = firstDay.monthHeaderLabel,
        monthYear = firstDay.monthHeaderYear,
        dayStartMillis = firstDay.dayStartMillis,
        showCreateEventButton = true,
        monthHeaderRequestCode = widgetRequestOffset + 9001,
        createEventRequestCode = widgetRequestOffset + 9000,
        palette = palette,
      )
    }

    RemoteColumn(
      modifier =
        RemoteModifier.fillMaxWidth().weight(1f.rf).let {
          if (horizontalScrollState != null) it.horizontalScroll(horizontalScrollState) else it
        },
      verticalArrangement = RemoteArrangement.Top,
      horizontalAlignment = RemoteAlignment.Start,
    ) {
      RemoteRow(
        modifier =
          RemoteModifier.width(totalSheetWidthDp.rdp)
            .padding(0.rdp, if (firstDay.monthHeaderLabel == null) 4.rdp else 0.rdp, 0.rdp, 4.rdp),
        horizontalArrangement = RemoteArrangement.Start,
        verticalAlignment = RemoteAlignment.CenterVertically,
      ) {
        RemoteBox(
          modifier = RemoteModifier.width(gutterWidthDp.rdp).padding(0.rdp, 0.rdp, 4.rdp, 0.rdp),
          contentAlignment = RemoteAlignment.CenterEnd,
        ) {
          if (showWeekNumber) RemoteWeekNumberGutterLabel(firstDay.weekNumberLabel, palette)
        }

        for (colSpec in visibleDays) {
          val dayBaseRequestCode = widgetRequestOffset + 50_000 + (colSpec.dayIndex + 20) * 1_000
          val openDayAction =
            pendingActivityAction(dayBaseRequestCode) { CalendarRepository.buildOpenCalendarDayIntent(colSpec.dayStartMillis, it) }
          RemoteBox(
            modifier =
              RemoteModifier.width(colWidthDp.rdp)
                .padding(0.rdp, 0.rdp, colGapDp.rdp, 0.rdp)
                .clip(RemoteRoundedCornerShape(8.rdp))
                .clickableOrNone(openDayAction)
                .padding(2.rdp, 4.rdp),
            contentAlignment = if (compactDateHeader) RemoteAlignment.Center else RemoteAlignment.CenterStart,
          ) {
            if (compactDateHeader) {
              RemoteDayGutterDateBadge(colSpec, palette)
            } else {
              RemoteDayHeaderTitleRow(
                dateSubtitle = colSpec.dateSubtitle,
                fontSizeSp = if (cardWidthDp < 110f) 12.5f else 14f,
                spacingDp = 5f,
                isToday = colSpec.dayIndex == 0,
                palette = palette,
              )
            }
          }
        }
      }

      if (pinAllDayEvents && maxAllDayCount > 0) {
        RemoteColumnModeAllDaySection(
          visibleDays, totalSheetWidthDp, gutterWidthDp, colWidthDp, colGapDp, cardWidthDp,
          allDayCardHeightDp, allDaySectionHeightDp, widgetRequestOffset, palette, bottomGapDp = 3f,
        )
      }

      RemoteColumn(
        modifier = RemoteModifier.width(totalSheetWidthDp.rdp).weight(1f.rf).verticalScroll(verticalScrollState),
        verticalArrangement = RemoteArrangement.Top,
        horizontalAlignment = RemoteAlignment.Start,
      ) {
        if (!pinAllDayEvents && maxAllDayCount > 0) {
          RemoteColumnModeAllDaySection(
            visibleDays, totalSheetWidthDp, gutterWidthDp, colWidthDp, colGapDp, cardWidthDp,
            allDayCardHeightDp, allDaySectionHeightDp, widgetRequestOffset, palette, bottomGapDp = 1f,
          )
        }
        val todayColIdx = visibleDays.indexOfFirst { it.dayIndex == 0 }
        val nowInWindow = todayColIdx >= 0 && currentTimeHour in sharedStartH.toFloat()..sharedEndH.toFloat()
        val pillHeightDp = 18f
        val pillWidthDp = (gutterWidthDp - 2f).coerceAtLeast(32f)
        val nowPillOffsetDp = ((currentTimeHour - sharedStartH) * hourHeightDp - pillHeightDp * 0.5f).coerceAtLeast(0f)
        val nowLineOffsetDp = ((currentTimeHour - sharedStartH) * hourHeightDp - 1f).coerceAtLeast(0f)

        RemoteRow(
          modifier = RemoteModifier.width(totalSheetWidthDp.rdp).height(timelineHeightDp.rdp),
          horizontalArrangement = RemoteArrangement.Start,
          verticalAlignment = RemoteAlignment.Top,
        ) {
          RemoteBox(
            modifier = RemoteModifier.width(gutterWidthDp.rdp).height(timelineHeightDp.rdp),
            contentAlignment = RemoteAlignment.TopStart,
          ) {
            for (i in 0 until hourCount) {
              RemoteHourGutterLabel(sharedStartH + i, i == 0, i * hourHeightDp, gutterWidthDp, palette.onSurfaceVariant)
            }
            if (nowInWindow && todayColIdx == 0) {
              RemoteNowPill(
                RemoteModifier.offset((gutterWidthDp - pillWidthDp).rdp, nowPillOffsetDp.rdp),
                pillWidthDp, pillHeightDp, currentTimeFormatted, palette,
              )
            }
          }

          for ((colIdx, colSpec) in visibleDays.withIndex()) {
            val dayBaseRequestCode = widgetRequestOffset + 50_000 + (colSpec.dayIndex + 20) * 1_000
            val eventGeometries = colSpec.computeNativeEventGeometries(0f, cardWidthDp, hourHeightDp)

            RemoteBox(
              modifier = RemoteModifier.width(colWidthDp.rdp).height(timelineHeightDp.rdp),
              contentAlignment = RemoteAlignment.TopStart,
            ) {
              for (i in 0 until hourCount) {
                RemoteBox(
                  modifier =
                    RemoteModifier.offset(0.rdp, (i * hourHeightDp + 1.5f).rdp)
                      .width(cardWidthDp.rdp)
                      .height((hourHeightDp - 3f).rdp)
                      .clip(RemoteRoundedCornerShape(6.rdp))
                      .background(palette.hourBlock)
                )
              }

              for ((idx, geo) in eventGeometries.withIndex()) {
                RemoteTimedEventBlock(geo, colSpec.dayStartMillis, dayBaseRequestCode + 200 + idx, palette)
              }

              if (nowInWindow) {
                if (colIdx == todayColIdx - 1) {
                  RemoteNowPill(
                    RemoteModifier.offset((colWidthDp - pillWidthDp).rdp, nowPillOffsetDp.rdp),
                    pillWidthDp, pillHeightDp, currentTimeFormatted, palette,
                  )
                } else if (colIdx == todayColIdx) {
                  RemoteBox(
                    modifier = RemoteModifier.offset(0.rdp, nowLineOffsetDp.rdp).width(cardWidthDp.rdp).height(2.rdp).background(palette.primary)
                  )
                }
              }
            }
          }
        }
        RemoteBox(modifier = RemoteModifier.width(totalSheetWidthDp.rdp).height(12.rdp))
      }
    }
  }
}

@RemoteComposable
@Composable
private fun RemoteDayHeaderTitleRow(
  dateSubtitle: String,
  fontSizeSp: Float,
  spacingDp: Float,
  isToday: Boolean,
  palette: WidgetPalette,
) {
  RemoteRow(
    modifier = RemoteModifier.fillMaxWidth(),
    horizontalArrangement = RemoteArrangement.spacedBy(spacingDp.rdp),
    verticalAlignment = RemoteAlignment.CenterVertically,
  ) {
    RemoteText(
      text = dateSubtitle.rs,
      color = palette.onSurface,
      fontSize = fontSizeSp.rsp,
      fontWeight = RemoteFontWeight.Bold,
      fontFamily = GoogleSansRemoteFontFamily,
      maxLines = 1,
      overflow = RemoteTextOverflow.Ellipsis,
    )
    if (isToday) {
      RemoteBox(modifier = RemoteModifier.size(6.rdp).clip(RemoteCircleShape).background(palette.primary))
    }
  }
}

@RemoteComposable
@Composable
private fun RemoteColumnModeAllDaySection(
  visibleDays: List<RemoteDayColumnSpec>,
  totalSheetWidthDp: Float,
  gutterWidthDp: Float,
  colWidthDp: Float,
  colGapDp: Float,
  cardWidthDp: Float,
  allDayCardHeightDp: Float,
  allDaySectionHeightDp: Float,
  widgetRequestOffset: Int,
  palette: WidgetPalette,
  bottomGapDp: Float,
) {
  RemoteBox(modifier = RemoteModifier.width(totalSheetWidthDp.rdp).height(1.rdp))
  RemoteRow(
    modifier = RemoteModifier.width(totalSheetWidthDp.rdp).height(allDaySectionHeightDp.rdp),
    horizontalArrangement = RemoteArrangement.Start,
    verticalAlignment = RemoteAlignment.Top,
  ) {
    RemoteBox(
      modifier = RemoteModifier.width(gutterWidthDp.rdp).height(allDaySectionHeightDp.rdp),
      contentAlignment = RemoteAlignment.TopEnd,
    ) {
      RemoteBox(
        modifier = RemoteModifier.fillMaxWidth().height(allDayCardHeightDp.rdp).padding(0.rdp, 0.rdp, 4.rdp, 0.rdp),
        contentAlignment = RemoteAlignment.CenterEnd,
      ) {
        RemoteAllDayGutterLabel(palette.onSurfaceVariant)
      }
    }

    for (colSpec in visibleDays) {
      val dayBaseRequestCode = widgetRequestOffset + 50_000 + (colSpec.dayIndex + 20) * 1_000
      RemoteBox(
        modifier = RemoteModifier.width(colWidthDp.rdp).height(allDaySectionHeightDp.rdp).padding(0.rdp, 0.rdp, colGapDp.rdp, 0.rdp),
        contentAlignment = RemoteAlignment.TopStart,
      ) {
        RemoteColumn(
          modifier = RemoteModifier.width(cardWidthDp.rdp),
          verticalArrangement = RemoteArrangement.spacedBy(4.rdp),
          horizontalAlignment = RemoteAlignment.Start,
        ) {
          for ((allDayIdx, allDay) in colSpec.allDayEvents.withIndex()) {
            RemoteAllDayEventCard(allDay, colSpec.dayStartMillis, dayBaseRequestCode + 1 + allDayIdx, cardWidthDp, allDayCardHeightDp, palette)
          }
        }
      }
    }
  }
  RemoteBox(modifier = RemoteModifier.width(totalSheetWidthDp.rdp).height(bottomGapDp.rdp))
}

@RemoteComposable
@Composable
private fun RemoteEventRightIconsColumn(
  isRepeating: Boolean,
  isBirthday: Boolean,
  isUnacceptedInvite: Boolean,
  blockHeightDp: Float,
  tint: RemoteColor,
  bgColor: RemoteColor,
) {
  val showRepeatOrBirthday = isRepeating || isBirthday
  if (!showRepeatOrBirthday && !isUnacceptedInvite) return
  val compactIconStack = showRepeatOrBirthday && isUnacceptedInvite && blockHeightDp < 34f
  val iconSizeDp = if (compactIconStack) 9.5f else 11f
  val badgeSizeDp = iconSizeDp + 4f
  val iconGapDp = if (compactIconStack) 1f else 2f

  RemoteBox(
    modifier = RemoteModifier.fillMaxSize().padding(0.rdp, 2.5f.rdp, 2.5f.rdp, 0.rdp),
    contentAlignment = RemoteAlignment.TopEnd,
  ) {
    RemoteColumn(
      verticalArrangement = RemoteArrangement.spacedBy(iconGapDp.rdp),
      horizontalAlignment = RemoteAlignment.End,
    ) {
      if (showRepeatOrBirthday) {
        RemoteBox(
          modifier =
            RemoteModifier.size(badgeSizeDp.rdp)
              .clip(RemoteRoundedCornerShape(999.rdp))
              .background(bgColor),
          contentAlignment = RemoteAlignment.Center,
        ) {
          if (isBirthday) {
            RemoteBasicIcon(MaterialCakeRemoteIcon, "Birthday event".rs, RemoteModifier.size(iconSizeDp.rdp), tint)
          } else {
            RemoteBasicIcon(MaterialRepeatRemoteIcon, "Repeating event".rs, RemoteModifier.size(iconSizeDp.rdp), tint)
          }
        }
      }
      if (isUnacceptedInvite) {
        RemoteBox(
          modifier =
            RemoteModifier.size(badgeSizeDp.rdp)
              .clip(RemoteRoundedCornerShape(999.rdp))
              .background(bgColor),
          contentAlignment = RemoteAlignment.Center,
        ) {
          RemoteBasicIcon(MaterialGroupRemoteIcon, "Invited event".rs, RemoteModifier.size(iconSizeDp.rdp), tint)
        }
      }
    }
  }
}

@RemoteComposable
@Composable
private fun RemoteAllDayEventCard(
  allDay: CalendarEvent,
  dayStartMillis: Long,
  requestCode: Int,
  cardWidthDp: Float,
  cardHeightDp: Float,
  palette: WidgetPalette,
) {
  val isOutlined = allDay.inviteStatus != InviteStatus.ACCEPTED
  val isDeclined = allDay.inviteStatus == InviteStatus.DECLINED
  val colors = palette.cardColors(allDay.rawCalendarColor, isOutlined, allDay.isBirthday)
  val shape = RemoteRoundedCornerShape(8.rdp)
  val openAllDayAction =
    pendingActivityAction(requestCode) {
      CalendarRepository.buildOpenEventIntent(allDay.systemEventId, allDay.beginMillis, allDay.endMillis, dayStartMillis, it)
    }

  RemoteBox(
    modifier =
      RemoteModifier.width(cardWidthDp.rdp)
        .height(cardHeightDp.rdp)
        .clip(shape)
        .background(colors.bg)
        .let { if (isOutlined) it.border(EVENT_BORDER_WIDTH_DP.rdp, colors.border, shape) else it }
        .clickableOrNone(openAllDayAction),
    contentAlignment = RemoteAlignment.TopStart,
  ) {
    RemoteRow(
      modifier = RemoteModifier.fillMaxSize().padding(6.rdp, 2.5f.rdp),
      horizontalArrangement = RemoteArrangement.Start,
      verticalAlignment = RemoteAlignment.Top,
    ) {
      RemoteEventTitle(allDay.title, colors.fg, isDeclined, RemoteModifier.weight(1f.rf), palette.allowMultilineEvents)
    }
    RemoteEventRightIconsColumn(allDay.isRepeating, allDay.isBirthday, isOutlined, cardHeightDp, colors.fg, colors.bg)
  }
}

@RemoteComposable
@Composable
private fun RemoteTimedEventBlock(
  geo: NativeEventBlockGeometry,
  dayStartMillis: Long,
  requestCode: Int,
  palette: WidgetPalette,
) {
  val ev = geo.placement.event
  val isOutlined = ev.inviteStatus != InviteStatus.ACCEPTED
  val isDeclined = ev.inviteStatus == InviteStatus.DECLINED
  val colors = palette.cardColors(ev.rawCalendarColor, isOutlined, ev.isBirthday)
  val calBarColor = palette.resolveEventColor(ev.calendarColor ?: ev.rawCalendarColor)
  val shape = RemoteRoundedCornerShape(8.rdp)
  val openEventAction =
    pendingActivityAction(requestCode) {
      CalendarRepository.buildOpenEventIntent(ev.systemEventId, ev.beginMillis, ev.endMillis, dayStartMillis, it)
    }

  // Keep layout padding on a non-clickable outer box so the hit-test region is limited to the
  // inner event card rather than expanding from (0, 0) or mismatching RemoteModifier.offset.
  RemoteBox(
    modifier = RemoteModifier.padding(geo.xOffsetDp.rdp, geo.yOffsetDp.rdp, 0.rdp, 0.rdp),
  ) {
    RemoteBox(
      modifier =
        RemoteModifier
          .width(geo.widthDp.rdp)
          .height(geo.heightDp.rdp)
          .clip(shape)
          .background(colors.bg)
          .border(EVENT_BORDER_WIDTH_DP.rdp, colors.border, shape)
          .clickableOrNone(openEventAction),
      contentAlignment = RemoteAlignment.CenterStart,
    ) {
      // FIXME: Hidden for now because the left calendar color bar doesn't look right visually.
      // RemoteBox(
      //   modifier =
      //     RemoteModifier
      //       .padding(2.rdp, 0.rdp, 0.rdp, 0.rdp)
      //       .width(4.rdp)
      //       .height((geo.heightDp - 8f).coerceAtLeast(8f).rdp)
      //       .clip(RemoteRoundedCornerShape(999.rdp))
      //       .background(calBarColor.rc),
      // )
      RemoteColumn(
        modifier = RemoteModifier.fillMaxSize().padding(6.rdp, 2.5f.rdp),
        verticalArrangement = RemoteArrangement.spacedBy(1.rdp),
        horizontalAlignment = RemoteAlignment.Start,
      ) {
        RemoteEventTitle(ev.title, colors.fg, isDeclined, RemoteModifier.fillMaxWidth(), palette.allowMultilineEvents)

        val cleanLocation = ev.location.trim()
        val showLocation = cleanLocation.isNotEmpty() && geo.heightDp >= 35f
        val showTimeSubtitle =
          (cleanLocation.isEmpty() && geo.heightDp >= 35f) ||
            (cleanLocation.isNotEmpty() && geo.heightDp >= 48f)

        if (showLocation) RemoteEventSubtitleRow(MaterialLocationPinRemoteIcon, cleanLocation, colors.fg, palette.allowMultilineEvents)
        if (showTimeSubtitle) RemoteEventSubtitleRow(MaterialClockRemoteIcon, ev.formattedTimeRange(), colors.fg, palette.allowMultilineEvents)
      }

      RemoteEventRightIconsColumn(ev.isRepeating, ev.isBirthday, isOutlined, geo.heightDp, colors.fg, colors.bg)
    }
  }
}

@RemoteComposable
@Composable
private fun RemoteEventTitle(
  title: String,
  tint: RemoteColor,
  isDeclined: Boolean,
  modifier: RemoteModifier,
  allowMultiline: Boolean = false,
) {
  RemoteText(
    text = title.rs,
    modifier = modifier,
    color = tint,
    fontSize = 14.rsp,
    fontWeight = RemoteFontWeight.Bold,
    fontFamily = GoogleSansRemoteFontFamily,
    style = if (isDeclined) DeclinedTitleStyle else NormalTitleStyle,
    maxLines = if (allowMultiline) Int.MAX_VALUE else 1,
    overflow = RemoteTextOverflow.Clip,
  )
}

@RemoteComposable
@Composable
private fun RemoteEventSubtitleRow(
  icon: RemoteImageVector,
  text: String,
  tint: RemoteColor,
  allowMultiline: Boolean = false,
) {
  RemoteRow(
    modifier = RemoteModifier.fillMaxWidth(),
    horizontalArrangement = RemoteArrangement.spacedBy(3.rdp),
    verticalAlignment = RemoteAlignment.Top,
  ) {
    RemoteBasicIcon(icon, null, RemoteModifier.padding(0.rdp, 2.rdp, 0.rdp, 0.rdp).size(10.rdp), tint)
    RemoteText(
      text = text.rs,
      modifier = RemoteModifier.weight(1f.rf),
      color = tint,
      fontSize = 11.5f.rsp,
      fontWeight = RemoteFontWeight.Medium,
      fontFamily = GoogleSansRemoteFontFamily,
      maxLines = if (allowMultiline) Int.MAX_VALUE else 1,
      overflow = RemoteTextOverflow.Clip,
    )
  }
}

@RemoteComposable
@Composable
private fun RemoteAllDayGutterLabel(onSurfaceVariantColor: RemoteColor) {
  RemoteText(
    text = "all day".rs,
    color = onSurfaceVariantColor,
    fontSize = 9.5f.rsp,
    fontWeight = RemoteFontWeight.Medium,
    fontFamily = GoogleSansRemoteFontFamily,
    textAlign = RemoteTextAlign.End,
    maxLines = 1,
    overflow = RemoteTextOverflow.Visible,
  )
}

@RemoteComposable
@Composable
private fun RemoteWeekNumberGutterLabel(weekNumberLabel: String, palette: WidgetPalette) {
  RemoteBox(
    modifier =
      RemoteModifier.clip(RemoteRoundedCornerShape(4.rdp))
        .background(palette.secondaryContainer)
        .padding(4.rdp, 1.5f.rdp),
    contentAlignment = RemoteAlignment.Center,
  ) {
    RemoteText(
      text = weekNumberLabel.rs,
      color = palette.onSecondaryContainer,
      fontSize = 10.rsp,
      fontWeight = RemoteFontWeight.Medium,
      fontFamily = GoogleSansRemoteFontFamily,
      textAlign = RemoteTextAlign.Center,
      maxLines = 1,
      overflow = RemoteTextOverflow.Visible,
    )
  }
}

@RemoteComposable
@Composable
private fun RemoteDayGutterDateBadge(colSpec: RemoteDayColumnSpec, palette: WidgetPalette) {
  val isToday = colSpec.dayIndex == 0
  RemoteColumn(
    modifier = RemoteModifier.fillMaxWidth(),
    verticalArrangement = RemoteArrangement.spacedBy(1.rdp),
    horizontalAlignment = RemoteAlignment.CenterHorizontally,
  ) {
    RemoteText(
      text = colSpec.headerDayOfWeek.rs,
      modifier = RemoteModifier.fillMaxWidth(),
      color = if (isToday) palette.primary else palette.onSurfaceVariant,
      fontSize = 11.rsp,
      fontWeight = RemoteFontWeight.Bold,
      fontFamily = GoogleSansRemoteFontFamily,
      textAlign = RemoteTextAlign.Center,
      maxLines = 1,
      overflow = RemoteTextOverflow.Visible,
    )
    if (isToday) {
      RemoteBox(
        modifier =
          RemoteModifier.clip(RemoteCircleShape)
            .background(palette.primary)
            .padding(4.rdp, 0.rdp),
        contentAlignment = RemoteAlignment.Center,
      ) {
        RemoteText(
          text = colSpec.headerDayNumber.rs,
          color = palette.widgetBg,
          fontSize = 16.rsp,
          fontWeight = RemoteFontWeight.Bold,
          fontFamily = GoogleSansRemoteFontFamily,
          textAlign = RemoteTextAlign.Center,
          maxLines = 1,
          overflow = RemoteTextOverflow.Visible,
        )
      }
    } else {
      RemoteText(
        text = colSpec.headerDayNumber.rs,
        modifier = RemoteModifier.fillMaxWidth(),
        color = palette.onSurface,
        fontSize = 16.rsp,
        fontWeight = RemoteFontWeight.Bold,
        fontFamily = GoogleSansRemoteFontFamily,
        textAlign = RemoteTextAlign.Center,
        maxLines = 1,
        overflow = RemoteTextOverflow.Visible,
      )
    }
  }
}
