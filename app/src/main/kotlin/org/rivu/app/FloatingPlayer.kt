package org.rivu.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal enum class PlayerCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

/** The quadrant containing the player's centre also contains most of its area. */
internal fun playerCorner(x: Float, y: Float, width: Float, height: Float, areaWidth: Float, areaHeight: Float): PlayerCorner {
    val right = x + width / 2 >= areaWidth / 2
    val bottom = y + height / 2 >= areaHeight / 2
    return when {
        bottom && right -> PlayerCorner.BOTTOM_RIGHT
        bottom -> PlayerCorner.BOTTOM_LEFT
        right -> PlayerCorner.TOP_RIGHT
        else -> PlayerCorner.TOP_LEFT
    }
}

@Composable
fun FloatingPlayerLayer(vm: RivuViewModel, transitionFrame: ImageBitmap? = null, onFrameConsumed: () -> Unit = {}) {
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(bottom = 64.dp)) {
        val density = LocalDensity.current
        val layoutDirection = LocalLayoutDirection.current
        val margin = with(density) { 12.dp.toPx() }
        val playerWidth = minOf(with(density) { 200.dp.toPx() }, (constraints.maxWidth - margin * 2).coerceAtLeast(1f))
        val playerHeight = playerWidth * 9f / 16f
        val right = (constraints.maxWidth - playerWidth - margin).coerceAtLeast(margin)
        val bottom = (constraints.maxHeight - playerHeight - margin).coerceAtLeast(margin)
        fun destination(corner: PlayerCorner) = Offset(
            if (corner == PlayerCorner.TOP_RIGHT || corner == PlayerCorner.BOTTOM_RIGHT) right else margin,
            if (corner == PlayerCorner.BOTTOM_LEFT || corner == PlayerCorner.BOTTOM_RIGHT) bottom else margin,
        )
        var corner by rememberSaveable { mutableStateOf(PlayerCorner.BOTTOM_RIGHT) }
        val position = remember { Animatable(destination(corner), Offset.VectorConverter) }
        val scope = rememberCoroutineScope()
        var dragging by remember { mutableStateOf(false) }
        var dragPosition by remember { mutableStateOf(position.value) }
        LaunchedEffect(right, bottom) { if (!dragging) position.snapTo(destination(corner)) }
        fun settle(target: PlayerCorner) {
            corner = target
            scope.launch {
                position.snapTo(dragPosition)
                dragging = false
                position.animateTo(destination(target), spring())
            }
        }
        val actions = PlayerCorner.entries.map { target ->
            CustomAccessibilityAction("Move player to ${target.name.lowercase().replace('_', ' ')}") {
                dragPosition = if (dragging) dragPosition else position.value
                settle(target)
                true
            }
        }
        val originX = if (layoutDirection == LayoutDirection.Rtl) constraints.maxWidth - playerWidth else 0f
        MiniPlayer(vm, Modifier
            .absoluteOffset {
                val displayed = if (dragging) dragPosition else position.value
                IntOffset((displayed.x - originX).roundToInt(), displayed.y.roundToInt())
            }
            .width(with(density) { playerWidth.toDp() })
            .testTag("floating-player")
            .semantics { customActions = actions }
            .pointerInput(right, bottom, playerWidth, playerHeight) {
                detectDragGestures(
                    onDragStart = {
                        scope.launch { position.stop() }
                        dragPosition = position.value
                        dragging = true
                    },
                    onDrag = { change, delta ->
                        change.consume()
                        dragPosition = Offset((dragPosition.x + delta.x).coerceIn(margin, right), (dragPosition.y + delta.y).coerceIn(margin, bottom))
                    },
                    onDragEnd = { settle(playerCorner(dragPosition.x, dragPosition.y, playerWidth, playerHeight, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())) },
                    onDragCancel = { settle(corner) },
                )
            }, transitionFrame, onFrameConsumed)
    }
}
