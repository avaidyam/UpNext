package com.avaidyam.upnext

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@SuppressLint("UnusedBoxWithConstraintsScope")
@Composable
fun FloatingBottomSheet(
  onDismissStart: () -> Unit,
  onDismissComplete: () -> Unit,
  content: @Composable ColumnScope.() -> Unit,
) {
  val coroutineScope = rememberCoroutineScope()
  val density = LocalDensity.current
  val sheetProgress = remember { Animatable(0f) }
  var dragOffsetPx by remember { mutableFloatStateOf(0f) }
  val extraHeightAnim = remember { Animatable(0f) }
  var isDismissing by remember { mutableStateOf(false) }
  val scrollState = rememberScrollState()

  LaunchedEffect(Unit) {
    sheetProgress.animateTo(1f, spring(dampingRatio = 0.76f, stiffness = Spring.StiffnessMediumLow))
  }

  fun dismissSheet() {
    if (isDismissing) return
    isDismissing = true
    onDismissStart()
    coroutineScope.launch {
      sheetProgress.animateTo(0f, tween(durationMillis = 190))
      onDismissComplete()
    }
  }

  fun snapExtra(targetExtraPx: Float) {
    coroutineScope.launch { extraHeightAnim.snapTo(targetExtraPx) }
  }

  fun snapSheetToHeight(targetExtraPx: Float) {
    coroutineScope.launch {
      launch {
        Animatable(dragOffsetPx).animateTo(0f, spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium)) {
          dragOffsetPx = value
        }
      }
      launch {
        extraHeightAnim.animateTo(targetExtraPx, spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium))
      }
    }
  }

  BackHandler(enabled = !isDismissing) { dismissSheet() }

  val dismissThresholdPx = with(density) { 110.dp.toPx() }
  var currentMaxExtraHeightPx by remember { mutableFloatStateOf(0f) }
  val sheetNestedScrollConnection =
    remember(dismissThresholdPx) {
      object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
          if (isDismissing) return Offset.Zero
          val deltaY = available.y
          if (dragOffsetPx > 0f) {
            val prev = dragOffsetPx
            dragOffsetPx = (prev + deltaY).coerceAtLeast(0f)
            return Offset(0f, dragOffsetPx - prev)
          }
          if (deltaY > 0f && scrollState.value == 0 && source == NestedScrollSource.UserInput) {
            if (extraHeightAnim.value > 0f) {
              val prevExtra = extraHeightAnim.value
              val nextExtra = (prevExtra - deltaY).coerceAtLeast(0f)
              snapExtra(nextExtra)
              val overflow = (deltaY - (prevExtra - nextExtra)).coerceAtLeast(0f)
              if (overflow > 0f) dragOffsetPx += overflow
            } else {
              dragOffsetPx += deltaY
            }
            return Offset(0f, deltaY)
          }
          return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
          if (dragOffsetPx > 0f) {
            if (dragOffsetPx > dismissThresholdPx || available.y > 900f) dismissSheet() else snapSheetToHeight(0f)
            return available
          }
          val maxExtra = currentMaxExtraHeightPx
          val curExtra = extraHeightAnim.value
          if (maxExtra > 0f && curExtra > 0f && curExtra < maxExtra) {
            snapSheetToHeight(if (available.y > 600f || curExtra < maxExtra * 0.58f) 0f else maxExtra)
            return available
          }
          return Velocity.Zero
        }
      }
    }

  BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
    val maxHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
    val collapsedHeightDp = (maxHeight * 0.40f).coerceAtLeast(180.dp)

    Box(
      modifier =
        Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) {
          dismissSheet()
        }
    )

    BoxWithConstraints(
      modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(10.dp),
      contentAlignment = Alignment.BottomCenter,
    ) {
      val initialSheetHeightDp = collapsedHeightDp.coerceAtMost(maxHeight)
      val initialHeightPx = with(density) { initialSheetHeightDp.toPx() }
      val maxExtraHeightPx = (with(density) { maxHeight.toPx() } - initialHeightPx).coerceAtLeast(0f)
      currentMaxExtraHeightPx = maxExtraHeightPx
      val clampedExtraPx = extraHeightAnim.value.coerceIn(0f, maxExtraHeightPx)
      val targetSheetHeightDp = with(density) { (initialHeightPx + clampedExtraPx).toDp() }
      val sheetColor = MaterialTheme.colorScheme.surfaceContainerLow

      Surface(
        modifier =
          Modifier.widthIn(max = 560.dp)
            .fillMaxWidth()
            .then(if (clampedExtraPx > 1f) Modifier.height(targetSheetHeightDp) else Modifier.heightIn(max = initialSheetHeightDp))
            .graphicsLayer { translationY = ((1f - sheetProgress.value) * maxHeightPx + dragOffsetPx).coerceAtLeast(-24f) }
            .nestedScroll(sheetNestedScrollConnection)
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
        shape = RoundedCornerShape(28.dp),
        color = sheetColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 6.dp,
        shadowElevation = 16.dp,
      ) {
        Box(modifier = Modifier.fillMaxWidth()) {
          Column(
            modifier =
              Modifier.fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(start = 14.dp, end = 14.dp, top = 28.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
          )

          Box(
            modifier =
              Modifier.fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(sheetColor.copy(alpha = 0.84f), sheetColor.copy(alpha = 0f))))
                .draggable(
                  orientation = Orientation.Vertical,
                  state =
                    rememberDraggableState { delta ->
                      if (isDismissing) return@rememberDraggableState
                      if (delta < 0f) {
                        if (dragOffsetPx > 0f) {
                          val nextDrag = dragOffsetPx + delta
                          if (nextDrag >= 0f) {
                            dragOffsetPx = nextDrag
                          } else {
                            dragOffsetPx = 0f
                            snapExtra((extraHeightAnim.value - nextDrag).coerceIn(0f, maxExtraHeightPx))
                          }
                        } else {
                          snapExtra((extraHeightAnim.value - delta).coerceIn(0f, maxExtraHeightPx))
                        }
                      } else if (delta > 0f) {
                        if (extraHeightAnim.value > 0f) {
                          val nextExtra = extraHeightAnim.value - delta
                          if (nextExtra >= 0f) {
                            snapExtra(nextExtra)
                          } else {
                            snapExtra(0f)
                            dragOffsetPx += -nextExtra
                          }
                        } else {
                          dragOffsetPx = (dragOffsetPx + delta).coerceAtLeast(0f)
                        }
                      }
                    },
                  onDragStopped = { velocity ->
                    when {
                      dragOffsetPx > dismissThresholdPx || (extraHeightAnim.value <= 1f && velocity > 900f) -> dismissSheet()
                      maxExtraHeightPx > 0f && (velocity < -700f || extraHeightAnim.value > maxExtraHeightPx * 0.42f) && dragOffsetPx <= 0f ->
                        snapSheetToHeight(maxExtraHeightPx)
                      else -> snapSheetToHeight(0f)
                    }
                  },
                )
                .padding(top = 12.dp, bottom = 14.dp),
            contentAlignment = Alignment.Center,
          ) {
            Box(
              modifier = Modifier.width(38.dp).height(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f))
            )
          }

          Box(
            modifier =
              Modifier.fillMaxWidth()
                .height(26.dp)
                .align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(sheetColor.copy(alpha = 0f), sheetColor.copy(alpha = 0.84f))))
          )
        }
      }
    }
  }
}
