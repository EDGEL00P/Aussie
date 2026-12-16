package com.aussie.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aussie.tv.R
import com.aussie.tv.data.AppEntry
import com.aussie.tv.data.KeyRemapRule
import com.aussie.tv.data.RemoteRemapStore
import com.aussie.tv.service.AussieKeyService
import kotlinx.coroutines.delay

private enum class ActionSlot { Tap, DoubleTap, Hold }

/**
 * In-app Remote Button Remapper + "Learn remote button" capture flow.
 * Works together with [AussieKeyService] for global key remapping across apps.
 */
@Composable
fun RemoteMapperDialog(
    installedApps: List<AppEntry>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val rules by RemoteRemapStore.rules.collectAsState()
    var serviceEnabled by remember { mutableStateOf(AussieKeyService.isEnabled(context)) }
    var learning by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<KeyRemapRule?>(null) }
    var pickingSlot by remember { mutableStateOf<ActionSlot?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        RemoteRemapStore.ensureLoaded(context)
        serviceEnabled = AussieKeyService.isEnabled(context)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                serviceEnabled = AussieKeyService.isEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            RemoteRemapStore.learnCallback = null
        }
    }

    DialogFrame(onDismiss = onDismiss, width = 760.dp, scroll = true) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Txt(
                    stringResource(R.string.remote_mapper_title).uppercase(),
                    labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.4.sp),
                    maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                Txt(
                    if (serviceEnabled) stringResource(R.string.remote_service_on)
                    else stringResource(R.string.remote_service_off),
                    body(13.sp, if (serviceEnabled) MaterialTheme.colorScheme.success else MaterialTheme.colorScheme.onSurfaceVariant),
                    maxLines = 2,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton(
                    stringResource(R.string.remote_open_accessibility),
                    { AussieKeyService.openAccessibilitySettings(context) },
                    glyph = Glyph.Options,
                )
                PrimaryButton(
                    stringResource(R.string.remote_learn_button),
                    { learning = true },
                    glyph = Glyph.Plus,
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        if (rules.isEmpty()) {
            EmptyPanel(
                title = stringResource(R.string.remote_empty_title),
                message = stringResource(R.string.remote_empty_body),
                action = stringResource(R.string.remote_learn_button),
                onAction = { learning = true },
            )
        } else {
            Column(
                Modifier.padding(horizontal = Space.xs, vertical = Space.xxs),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rules.forEach { rule ->
                    Focusable(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(Radii.md),
                        focusBorder = MaterialTheme.colorScheme.focus,
                        scaleTo = FocusScale.row,
                        onClick = { editing = rule },
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Txt(
                                    "${rule.keyName}  (code ${rule.keyCode})",
                                    cond(16.sp, MaterialTheme.colorScheme.onSurface, 0.3.sp),
                                    maxLines = 1,
                                )
                                val summary = buildList {
                                    if (rule.tapAction != KeyRemapRule.ACTION_NONE) {
                                        add("Tap: ${KeyRemapRule.actionLabel(rule.tapAction, installedApps)}")
                                    }
                                    if (rule.doubleTapAction != KeyRemapRule.ACTION_NONE) {
                                        add("2x: ${KeyRemapRule.actionLabel(rule.doubleTapAction, installedApps)}")
                                    }
                                    if (rule.holdAction != KeyRemapRule.ACTION_NONE) {
                                        add("Hold: ${KeyRemapRule.actionLabel(rule.holdAction, installedApps)}")
                                    }
                                }.joinToString("  ·  ")
                                Txt(summary, body(12.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 2)
                            }
                            Chip("EDIT", MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        GhostButton(stringResource(R.string.action_close), onDismiss, glyph = Glyph.Close)
    }

    if (learning) {
        LearnKeyDialog(
            onCaptured = { keyCode, scanCode ->
                learning = false
                val existing = RemoteRemapStore.findRule(context, keyCode, scanCode)
                editing = existing ?: KeyRemapRule(
                    keyCode = keyCode,
                    scanCode = scanCode,
                    keyName = KeyRemapRule.friendlyKeyName(keyCode, scanCode),
                )
            },
            onCancel = { learning = false },
        )
    }

    editing?.let { rule ->
        DialogFrame(onDismiss = { editing = null }, width = 600.dp) {
            Txt(rule.keyName, display(22.sp), maxLines = 1)
            Spacer(Modifier.height(4.dp))
            Txt(
                "keyCode=${rule.keyCode}  ·  scanCode=${rule.scanCode}",
                digits(12.sp, MaterialTheme.colorScheme.muted),
                maxLines = 1,
            )
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier.padding(horizontal = Space.xs, vertical = Space.xxs),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RuleSlotButton(
                    label = "Tap",
                    value = KeyRemapRule.actionLabel(rule.tapAction, installedApps),
                ) { pickingSlot = ActionSlot.Tap }
                RuleSlotButton(
                    label = "Double-tap",
                    value = KeyRemapRule.actionLabel(rule.doubleTapAction, installedApps),
                ) { pickingSlot = ActionSlot.DoubleTap }
                RuleSlotButton(
                    label = "Hold (0.5s)",
                    value = KeyRemapRule.actionLabel(rule.holdAction, installedApps),
                ) { pickingSlot = ActionSlot.Hold }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(
                    stringResource(R.string.action_save),
                    {
                        RemoteRemapStore.upsert(context, rule)
                        editing = null
                    },
                    glyph = Glyph.Check,
                )
                GhostButton(
                    stringResource(R.string.action_remove),
                    {
                        RemoteRemapStore.remove(context, rule.keyCode, rule.scanCode)
                        editing = null
                    },
                    glyph = Glyph.Close,
                )
                GhostButton(stringResource(R.string.action_cancel), { editing = null })
            }
        }
    }

    val activeRule = editing
    val slot = pickingSlot
    if (activeRule != null && slot != null) {
        DialogFrame(onDismiss = { pickingSlot = null }, width = 560.dp, scroll = true) {
            Txt(
                stringResource(R.string.remote_choose_action).uppercase(),
                labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.2.sp),
                maxLines = 1,
            )
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier.padding(horizontal = Space.xs, vertical = Space.xxs),
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                KeyRemapRule.BUILTIN_ACTIONS.forEach { (id, label) ->
                    Focusable(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(Radii.sm),
                        focusBorder = MaterialTheme.colorScheme.focus,
                        scaleTo = FocusScale.row,
                        onClick = {
                            editing = when (slot) {
                                ActionSlot.Tap -> activeRule.copy(tapAction = id)
                                ActionSlot.DoubleTap -> activeRule.copy(doubleTapAction = id)
                                ActionSlot.Hold -> activeRule.copy(holdAction = id)
                            }
                            pickingSlot = null
                        },
                    ) {
                        Txt(label, body(15.sp, MaterialTheme.colorScheme.onSurface), Modifier.padding(horizontal = 14.dp, vertical = 10.dp), maxLines = 1)
                    }
                }
                if (installedApps.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Txt(stringResource(R.string.remote_mapper_installed_apps), labelCaps(10.sp, MaterialTheme.colorScheme.muted, 1.8.sp), maxLines = 1)
                    installedApps.forEach { app ->
                        val id = KeyRemapRule.PREFIX_APP + app.packageName
                        Focusable(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(Radii.sm),
                            focusBorder = MaterialTheme.colorScheme.focus,
                            scaleTo = FocusScale.row,
                            onClick = {
                                editing = when (slot) {
                                    ActionSlot.Tap -> activeRule.copy(tapAction = id)
                                    ActionSlot.DoubleTap -> activeRule.copy(doubleTapAction = id)
                                    ActionSlot.Hold -> activeRule.copy(holdAction = id)
                                }
                                pickingSlot = null
                            },
                        ) {
                            Txt(app.label, body(15.sp, MaterialTheme.colorScheme.onSurface), Modifier.padding(horizontal = 14.dp, vertical = 10.dp), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RuleSlotButton(label: String, value: String, onClick: () -> Unit) {
    Focusable(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radii.md),
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.row,
        onClick = onClick,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(label, cond(15.sp, MaterialTheme.colorScheme.onSurface, 0.3.sp), maxLines = 1)
            Txt(value, body(14.sp, MaterialTheme.colorScheme.primary), maxLines = 1)
        }
    }
}

@Composable
private fun LearnKeyDialog(
    onCaptured: (Int, Int) -> Unit,
    onCancel: () -> Unit,
) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { cancelFocus.requestFocus() }
    }
    DisposableEffect(Unit) {
        RemoteRemapStore.learnCallback = { kc, sc -> onCaptured(kc, sc) }
        onDispose { RemoteRemapStore.learnCallback = null }
    }
    DialogFrame(onDismiss = onCancel, width = 520.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.repeatCount == 0) {
                        val kc = ev.nativeKeyEvent.keyCode
                        val sc = ev.nativeKeyEvent.scanCode
                        // Steering keys are never learned: they keep navigating this dialog.
                        if (kc !in KeyRemapRule.PROTECTED_KEYS) {
                            onCaptured(kc, sc)
                            true
                        } else {
                            false
                        }
                    } else {
                        false
                    }
                },
        ) {
            Txt(
                stringResource(R.string.remote_learn_prompt_title),
                display(24.sp),
                maxLines = 2,
            )
            Spacer(Modifier.height(8.dp))
            Txt(
                stringResource(R.string.remote_learn_prompt_body),
                body(15.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                maxLines = 4,
            )
            Spacer(Modifier.height(16.dp))
            GhostButton(
                stringResource(R.string.action_cancel),
                onCancel,
                Modifier.focusRequester(cancelFocus),
                glyph = Glyph.Close,
            )
        }
    }
}
