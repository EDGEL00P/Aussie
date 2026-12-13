package com.aussie.tv.data

import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A rule may take a shortcut button, never a key the viewer steers the box with. */
class KeyRemapRuleTest {

    @Test
    fun steeringKeys_areProtected() {
        val steering = listOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP_LEFT, KeyEvent.KEYCODE_DPAD_UP_RIGHT,
            KeyEvent.KEYCODE_DPAD_DOWN_LEFT, KeyEvent.KEYCODE_DPAD_DOWN_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_SOFT_SLEEP, KeyEvent.KEYCODE_WAKEUP,
        )
        steering.forEach { code -> assertTrue("key code $code must be protected", code in KeyRemapRule.PROTECTED_KEYS) }
    }

    @Test
    fun shortcutButtons_canStillBeRemapped() {
        val free = listOf(
            KeyEvent.KEYCODE_BUTTON_1, KeyEvent.KEYCODE_PROG_RED,
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_GUIDE,
        )
        free.forEach { code -> assertFalse("key code $code must stay remappable", code in KeyRemapRule.PROTECTED_KEYS) }
    }
}
