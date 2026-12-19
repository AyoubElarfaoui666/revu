package org.rivu.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.launch

/** Scroll deltas update placement, never the composition of the video feed. */
@Stable
class ScrollChrome(private val scope: kotlinx.coroutines.CoroutineScope) {
    var fraction by mutableFloatStateOf(0f); private set
    var travelPx = 200f
    var enabled = true
    private var target = 0f
    private var snap: kotlinx.coroutines.Job? = null
    private val animatable = Animatable(0f)
    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (enabled && source == NestedScrollSource.UserInput && available.y != 0f) {
                snap?.cancel()
                target = if (available.y < 0) 1f else 0f
                val before = fraction
                fraction = (fraction - available.y / travelPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                return Offset(0f, (before - fraction) * travelPx)
            }
            return Offset.Zero
        }
        override suspend fun onPreFling(available: Velocity): Velocity {
            if (enabled && fraction > 0f && fraction < 1f) settle()
            return Velocity.Zero
        }
        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (enabled) settle()
            return Velocity.Zero
        }
    }
    fun show() { snap?.cancel(); fraction = 0f; target = 0f }
    private fun settle() {
        snap?.cancel()
        snap = scope.launch {
            val destination = target
            animatable.snapTo(fraction)
            animatable.animateTo(destination, spring(stiffness = 700f)) { fraction = value }
        }
    }
}
val LocalScrollChrome = staticCompositionLocalOf<ScrollChrome?> { null }
