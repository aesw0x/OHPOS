package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex

@Stable
class FullScreenOverlayHostState {
    private val overlays = mutableStateMapOf<Any, @Composable () -> Unit>()

    fun setOverlay(key: Any, content: (@Composable () -> Unit)?) {
        if (content == null) {
            overlays.remove(key)
        } else {
            overlays[key] = content
        }
    }

    @Composable
    internal fun RenderOverlays() {
        overlays.entries.forEach { (overlayKey, overlayContent) ->
            key(overlayKey) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(10f)
                ) {
                    overlayContent()
                }
            }
        }
    }
}

val LocalFullScreenOverlayHost = staticCompositionLocalOf<FullScreenOverlayHostState?> { null }

@Composable
fun FullScreenOverlayHost(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val hostState = remember { FullScreenOverlayHostState() }
    CompositionLocalProvider(LocalFullScreenOverlayHost provides hostState) {
        Box(modifier = modifier.fillMaxSize()) {
            content()
            hostState.RenderOverlays()
        }
    }
}
