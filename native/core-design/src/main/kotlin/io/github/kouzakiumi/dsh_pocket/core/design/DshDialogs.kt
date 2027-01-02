package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy

@Composable
private fun dialogContainerColor() =
    if (DshThemeTokens.isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }

/**
 * Standard Material 3 confirmation dialog matching DSH's flat hairline style.
 * All user-visible labels are supplied by the caller.
 */
@Composable
fun DshConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
    confirmModifier: Modifier = Modifier,
    dismissModifier: Modifier = Modifier,
    confirmEnabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = DshThemeTokens.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        icon = icon,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = scheme.onSurface,
            )
        },
        text = {
            Text(
                text = message,
                modifier = Modifier.verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = confirmModifier,
                enabled = confirmEnabled,
                shape = DshShapeTokens.radiusMd,
                colors = if (destructive) {
                    ButtonDefaults.buttonColors(
                        containerColor = colors.danger,
                        contentColor = colors.onDanger,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
            ) {
                Text(text = confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = dismissModifier) {
                Text(text = dismissLabel)
            }
        },
        shape = DshThemeTokens.style.groupShape(),
        containerColor = dialogContainerColor(),
        tonalElevation = 0.dp,
    )
}

/**
 * Risky-action confirmation dialog requiring the user to press and hold the confirm button
 * for [holdDurationMs] milliseconds before [onConfirm] fires. Releasing early cancels and
 * smoothly rewinds the fill bar.
 */
@Composable
fun DshHoldToConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    holdingLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    holdDurationMs: Long = 1200L,
    destructive: Boolean = true,
    enabled: Boolean = true,
    confirmButtonTag: String = "dsh_hold_confirm_button",
    guide: Pair<GuideTopic, String>? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = DshThemeTokens.colors
    val haptic = LocalHapticFeedback.current
    var progress by remember { mutableFloatStateOf(0f) }
    var press by remember { mutableStateOf<Any?>(null) }
    val holding = press != null
    var fired by remember { mutableStateOf(false) }
    val confirm by rememberUpdatedState(onConfirm)

    // Every press needs the full interval, even with animations disabled or a
    // second gesture starting before the next frame after release.
    val gesture = press
    LaunchedEffect(gesture, enabled, holdDurationMs) {
        progress = 0f
        if (gesture == null || !enabled) return@LaunchedEffect
        val start = withFrameNanos { it }
        val duration = holdDurationMs.coerceAtLeast(100L)
        while (gesture === press && !fired) {
            val elapsed = (withFrameNanos { it } - start) / 1_000_000L
            progress = (elapsed.toFloat() / duration).coerceIn(0f, 1f)
            if (elapsed >= duration && gesture === press && !fired) {
                fired = true
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                confirm()
            }
        }
    }

    val accentContainer = if (destructive) colors.dangerContainer else scheme.primaryContainer
    val accentFill = if (destructive) colors.danger else scheme.primary
    val accentContent = if (destructive) colors.onDangerContainer else scheme.onPrimaryContainer
    val filledContent = if (destructive) colors.onDanger else scheme.onPrimary
    val currentText = if (holding) holdingLabel else confirmLabel
    val buttonShape = DshShapeTokens.radiusMd

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = modifier.widthIn(max = 420.dp).fillMaxWidth(),
            shape = DshThemeTokens.style.groupShape(),
            color = dialogContainerColor(),
            border = BorderStroke(DshThemeTokens.style.borderWidth, scheme.outlineVariant),
            tonalElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier.padding(DshSpace.xl),
                verticalArrangement = Arrangement.spacedBy(DshSpace.md),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                ) {
                    if (destructive) {
                        Icon(
                            imageVector = DshIcons.Warning,
                            contentDescription = null,
                            tint = colors.danger,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = scheme.onSurface,
                    )
                }

                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(DshSpace.md),
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )

                    guide?.let { (topic, label) -> AskGuideLink(topic, label, onDismiss) }
                }
                Spacer(modifier = Modifier.height(DshSpace.xs))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(text = dismissLabel)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(buttonShape)
                            .background(accentContainer)
                            .drawBehind {
                                val fraction = progress.coerceIn(0f, 1f)
                                if (fraction > 0f) {
                                    drawRect(accentFill, size = size.copy(width = size.width * fraction))
                                }
                            }
                            .testTag(confirmButtonTag)
                            .semantics(mergeDescendants = true) {
                                role = Role.Button
                                progressBarRangeInfo = ProgressBarRangeInfo(
                                    current = progress,
                                    range = 0f..1f,
                                )
                                if (enabled) {
                                    onLongClick(label = confirmLabel) {
                                        if (!fired) {
                                            fired = true
                                            confirm()
                                        }
                                        true
                                    }
                                }
                            }
                            .pointerInput(enabled) {
                                if (!enabled) return@pointerInput
                                detectTapGestures(
                                    onPress = {
                                        fired = false
                                        press = Any()
                                        try {
                                            tryAwaitRelease()
                                        } finally {
                                            press = null
                                        }
                                    },
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = currentText,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (progress > 0.55f) filledContent else accentContent,
                            maxLines = 2,
                            textAlign = TextAlign.Center,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = DshSpace.md, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Masked secret/token input dialog with visibility toggle.
 * All copy is supplied by the caller.
 */
@Composable
fun DshSecretInputDialog(
    title: String,
    confirmLabel: String,
    dismissLabel: String,
    showSecretContentDescription: String,
    hideSecretContentDescription: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    message: String? = null,
    initialValue: String = "",
    label: String? = null,
    placeholder: String? = null,
    errorText: String? = null,
    allowEmpty: Boolean = false,
    inputTag: String = "dsh_secret_input",
    toggleVisibilityTag: String = "dsh_secret_toggle",
) {
    val scheme = MaterialTheme.colorScheme
    // Neither the secret nor its visibility belongs in saved instance state.
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    var revealed by remember(initialValue) { mutableStateOf(false) }
    val canConfirm = allowEmpty || value.isNotEmpty()

    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = scheme.onSurface,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(DshSpace.md),
            ) {
                if (!message.isNullOrBlank()) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    modifier = Modifier.fillMaxWidth().testTag(inputTag),
                    singleLine = true,
                    label = label?.let { { Text(it) } },
                    placeholder = placeholder?.let { { Text(it) } },
                    isError = errorText != null,
                    supportingText = errorText?.let { { Text(it) } },
                    visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = DshShapeTokens.radiusMd,
                    trailingIcon = {
                        IconButton(
                            onClick = { revealed = !revealed },
                            modifier = Modifier.testTag(toggleVisibilityTag),
                        ) {
                            Icon(
                                imageVector = if (revealed) DshIcons.VisibilityOff else DshIcons.Visibility,
                                contentDescription = if (revealed) {
                                    hideSecretContentDescription
                                } else {
                                    showSecretContentDescription
                                },
                            )
                        }
                    },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(value) },
                enabled = canConfirm,
                shape = DshShapeTokens.radiusMd,
            ) {
                Text(text = confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = dismissLabel)
            }
        },
        shape = DshThemeTokens.style.groupShape(),
        containerColor = dialogContainerColor(),
        tonalElevation = 0.dp,
    )
}

/**
 * Multiline text editor dialog with optional length limit and counter.
 * All copy is supplied by the caller.
 */
@Composable
fun DshMultilineTextDialog(
    title: String,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    message: String? = null,
    initialValue: String = "",
    label: String? = null,
    placeholder: String? = null,
    errorText: String? = null,
    maxLength: Int? = null,
    minLines: Int = 3,
    maxLines: Int = 8,
    allowEmpty: Boolean = true,
    inputTag: String = "dsh_multiline_input",
) {
    val scheme = MaterialTheme.colorScheme
    var value by rememberSaveable(initialValue) { mutableStateOf(initialValue) }
    val canConfirm = allowEmpty || value.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = scheme.onSurface,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(DshSpace.md),
            ) {
                if (!message.isNullOrBlank()) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = value,
                    onValueChange = { next ->
                        value = if (maxLength != null && next.length > maxLength) {
                            next.take(maxLength)
                        } else {
                            next
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag(inputTag),
                    minLines = minLines,
                    maxLines = maxLines,
                    label = label?.let { { Text(it) } },
                    placeholder = placeholder?.let { { Text(it) } },
                    isError = errorText != null,
                    supportingText = if (errorText != null || maxLength != null) {
                        {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(text = errorText.orEmpty(), modifier = Modifier.weight(1f))
                                if (maxLength != null) {
                                    Text(text = "${value.length}/$maxLength")
                                }
                            }
                        }
                    } else {
                        null
                    },
                    shape = DshShapeTokens.radiusMd,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(value) },
                enabled = canConfirm,
                shape = DshShapeTokens.radiusMd,
            ) {
                Text(text = confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = dismissLabel)
            }
        },
        shape = DshThemeTokens.style.groupShape(),
        containerColor = dialogContainerColor(),
        tonalElevation = 0.dp,
    )
}
