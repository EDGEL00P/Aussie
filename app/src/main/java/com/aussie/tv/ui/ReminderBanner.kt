package com.aussie.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.aussie.tv.R
import com.aussie.tv.data.Reminder
import com.aussie.tv.data.hhmm
import kotlinx.coroutines.delay

/**
 * "Starting now" for a reminder. Takes focus so one press tunes; it goes by
 * itself after [AUTO_HIDE_MS] if nobody answers.
 */
@Composable
fun ReminderBanner(
    reminder: Reminder,
    onWatch: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val watchFocus = remember { FocusRequester() }
    LaunchedEffect(reminder.key) {
        delay(120)
        runCatching { watchFocus.requestFocus() }
        delay(AUTO_HIDE_MS)
        onDismiss()
    }
    Column(
        modifier
            .widthIn(max = 560.dp)
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.97f), RoundedCornerShape(Radii.xl))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), RoundedCornerShape(Radii.xl))
            .padding(Overlay.pad),
    ) {
        Txt(stringResource(R.string.reminder_banner_title, hhmm(reminder.start)), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.2.sp), maxLines = 1)
        Spacer(Modifier.height(Space.xs))
        Txt(reminder.title, display(24.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 2)
        Spacer(Modifier.height(Space.xxs))
        Txt(stringResource(R.string.reminder_banner_now_on, reminder.channelName), cond(13.sp, MaterialTheme.colorScheme.onSurfaceVariant, 0.6.sp), maxLines = 1)
        Spacer(Modifier.height(Overlay.gap))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton(stringResource(R.string.action_watch), onWatch, Modifier.focusRequester(watchFocus), glyph = Glyph.Play)
            Spacer(Modifier.width(Space.xs))
            GhostButton(stringResource(R.string.action_dismiss), onDismiss, glyph = Glyph.Close)
        }
    }
}

private const val AUTO_HIDE_MS = 45_000L
