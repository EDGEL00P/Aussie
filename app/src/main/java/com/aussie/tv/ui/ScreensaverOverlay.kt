package com.aussie.tv.ui

import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.viewinterop.AndroidView
import com.aussie.tv.screensaver.DreamBackdropController

/**
 * Full-screen ambient screensaver overlay inside AUSSIE, sharing the exact same
 * [DreamBackdropController] that powers [com.aussie.tv.screensaver.AussieDreamService].
 */
@Composable
fun ScreensaverOverlay(onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    var controllerRef = remember { arrayOfNulls<DreamBackdropController>(1) }

    BackHandler(onBack = onDismiss)

    Box(
        Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                controllerRef[0]?.handleKey(ev.nativeKeyEvent) == true
            },
    ) {
        AndroidView(
            factory = { ctx ->
                FrameLayout(ctx).also { frame ->
                    val ctrl = DreamBackdropController(ctx, frame, onWake = onDismiss)
                    controllerRef[0] = ctrl
                    ctrl.start()
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }

    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
    }

    DisposableEffect(Unit) {
        onDispose {
            controllerRef[0]?.stop()
            controllerRef[0] = null
        }
    }
}
