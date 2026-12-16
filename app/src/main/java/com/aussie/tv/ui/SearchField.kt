package com.aussie.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * Shared 10-foot text field. On a TV the field takes focus like any other tile;
 * the keyboard and the caret only start when the viewer presses OK. Navigating
 * past the field therefore never covers the screen with the IME.
 */
@Composable
fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
) {
    var editing by remember { mutableStateOf(false) }
    val fieldState = rememberTextFieldState(query)
    val triggerFocus = remember { FocusRequester() }
    val fieldFocus = remember { FocusRequester() }
    var restoreTrigger by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val shape = RoundedCornerShape(Radii.md)

    val currentQuery by androidx.compose.runtime.rememberUpdatedState(query)
    val currentOnChange by androidx.compose.runtime.rememberUpdatedState(onQueryChange)

    // Back exits edit mode and hides the IME instead of closing the screen behind it.
    androidx.activity.compose.BackHandler(enabled = editing) {
        editing = false
        restoreTrigger = true
        keyboard?.hide()
    }

    // A query cleared or seeded from outside the field must show in the field.
    LaunchedEffect(query) {
        if (fieldState.text.toString() != query) fieldState.setTextAndPlaceCursorAtEnd(query)
    }
    LaunchedEffect(fieldState) {
        snapshotFlow { fieldState.text.toString() }.collectLatest { text ->
            if (text == currentQuery) return@collectLatest
            if (text.isNotEmpty()) delay(250)
            currentOnChange(text)
        }
    }
    LaunchedEffect(editing, restoreTrigger) {
        if (!editing && restoreTrigger) {
            restoreTrigger = false
            kotlinx.coroutines.delay(60)
            runCatching { triggerFocus.requestFocus() }
        }
    }

    if (!editing) {
        Focusable(
            modifier = modifier.height(40.dp).focusRequester(triggerFocus),
            shape = shape,
            baseBorder = MaterialTheme.colorScheme.outlineVariant,
            focusBorder = MaterialTheme.colorScheme.focus,
            background = MaterialTheme.colorScheme.background.copy(alpha = 0.42f),
            scaleTo = FocusScale.row,
            onClick = { editing = true },
        ) {
            Box(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Txt(
                    query.ifEmpty { hint },
                    body(15.sp, if (query.isEmpty()) MaterialTheme.colorScheme.muted else MaterialTheme.colorScheme.onSurface),
                    maxLines = 1,
                )
            }
        }
    } else {
        var hadFocus by remember { mutableStateOf(false) }
        Box(
            modifier
                .height(40.dp)
                .border(2.dp, MaterialTheme.colorScheme.focus, shape)
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.42f), shape)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                state = fieldState,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(fieldFocus)
                    .onFocusChanged { focus ->
                        if (focus.isFocused) {
                            hadFocus = true
                        } else if (hadFocus) {
                            editing = false
                            keyboard?.hide()
                        }
                    },
                textStyle = body(15.sp, MaterialTheme.colorScheme.onSurface),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = {
                    val latest = fieldState.text.toString()
                    if (latest != currentQuery) currentOnChange(latest)
                    keyboard?.hide()
                    editing = false
                    restoreTrigger = true
                    onSearch()
                },
                lineLimits = TextFieldLineLimits.SingleLine,
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
            )
            LaunchedEffect(Unit) {
                runCatching { fieldFocus.requestFocus() }
                keyboard?.show()
            }
        }
    }
}
