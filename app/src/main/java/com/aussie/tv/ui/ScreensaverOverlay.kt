package com.aussie.tv.ui

import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.viewinterop.AndroidView
import com.aussie.tv.screensaver.DreamBackdropController
import kotlinx.coroutines.delay

/**
 * Full-screen ambient screensaver overlay inside AUSSIE, sharing the exact same
 * [DreamBackdropController] that powers [com.aussie.tv.screensaver.AussieDreamService].
 */
@Composable
fun ScreensaverOverlay(onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    val currentDismiss = rememberUpdatedState(onDismiss)
    val controllerRef = remember { arrayOfNulls<DreamBackdropController>(1) }

    BackHandler { currentDismiss.value() }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim)
            .onPreviewKeyEvent { ev ->
                if (ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
                controllerRef[0]?.handleKey(ev.nativeKeyEvent) == true
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        AndroidView(
            factory = { ctx ->
                FrameLayout(ctx).also { frame ->
                    val ctrl = DreamBackdropController(ctx, frame, onWake = { currentDismiss.value() })
                    controllerRef[0] = ctrl
                    ctrl.start()
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }

    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        delay(120)
        runCatching { focus.requestFocus() }
    }

    DisposableEffect(Unit) {
        onDispose {
            controllerRef[0]?.stop()
            controllerRef[0] = null
        }
    }
}
