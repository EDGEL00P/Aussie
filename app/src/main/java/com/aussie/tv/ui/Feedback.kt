package com.aussie.tv.ui

import android.content.Context
import android.media.AudioManager
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput

/** Whether AUSSIE plays soft UI click/navigation sounds on remote actions. */
val LocalClickSounds = compositionLocalOf { true }

/**
 * Lightweight system-integrated UI audio feedback (no raw AudioTrack allocation).
 */
object UiFeedback {

    private var lastFocusMs = 0L

    fun playClick(context: Context, enabled: Boolean) {
        if (!enabled) return
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching { am.playSoundEffect(AudioManager.FX_KEY_CLICK, 0.35f) }
    }

    fun playFocusMove(context: Context, enabled: Boolean) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastFocusMs < 45L) return
        lastFocusMs = now
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching { am.playSoundEffect(AudioManager.FX_FOCUS_NAVIGATION_RIGHT, 0.22f) }
    }
}

/**
 * Air-mouse / pointer hover support: hovering a mouse or air-mouse pointer over
 * a TV focusable item smoothly moves the focus ring onto it so pointer and D-pad
 * navigation stay unified.
 */
fun Modifier.pointerHoverFocus(requester: FocusRequester): Modifier =
    pointerInput(requester) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Enter) {
                    runCatching { requester.requestFocus() }
                }
            }
        }
    }
