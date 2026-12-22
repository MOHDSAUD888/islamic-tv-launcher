package com.gathin.friendglobe.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockReset
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gathin.friendglobe.PinGateMode
import com.gathin.friendglobe.PinUiState
import com.gathin.friendglobe.security.PinLockManager
import com.gathin.friendglobe.ui.theme.CardStroke
import com.gathin.friendglobe.ui.theme.CardSurface
import com.gathin.friendglobe.ui.theme.DeepSpace
import com.gathin.friendglobe.ui.theme.OrbitBlue
import com.gathin.friendglobe.ui.theme.SnapYellow
import kotlinx.coroutines.delay
import java.util.Locale

private val ErrorCoral = Color(0xFFFF8A80)
private val ErrorSurface = Color(0xFF2B1722)
private val ErrorBorder = Color(0xFF6B2B3A)
private val OnPrimaryDark = Color(0xFF0A0D14)
private val MutedText = Color(0xFFB3C0DC)

@Composable
fun PinLockScreen(
    state: PinUiState,
    onSubmitSetupPin: (String) -> Unit,
    onConfirmSetupPin: (String) -> Unit,
    onCancelSetupConfirm: () -> Unit,
    onAcknowledgeRecoveryCode: () -> Unit,
    onSubmitUnlockPin: (String) -> Unit,
    onOpenRecovery: () -> Unit,
    onBackToUnlock: () -> Unit,
    onSubmitRecoveryCode: (String) -> Unit,
    onSubmitRecoveryNewPin: (String) -> Unit,
    onConfirmRecoveryNewPin: (String) -> Unit,
    onCancelRecoveryConfirmPin: () -> Unit,
    onSubmitConfirmUninstallPin: (String) -> Unit,
    onCancelConfirmUninstall: () -> Unit,
    onRefreshLockout: () -> Unit
) {
    var inputPin by remember { mutableStateOf("") }
    var recoveryInput by remember { mutableStateOf("") }
    var recoverySavedChecked by remember { mutableStateOf(false) }

    val isLockedOut = state.lockoutRemainingMs > 0L
    val controlsDisabled = state.isBusy || isLockedOut
    val latestRefresh by rememberUpdatedState(onRefreshLockout)

    // Clear sensitive transient UI inputs whenever the gate mode changes.
    LaunchedEffect(state.mode) {
        inputPin = ""
        recoveryInput = ""
        recoverySavedChecked = false
    }

    // Keep lockout countdown synced to the real clock and auto-unlock UI when it reaches zero.
    LaunchedEffect(isLockedOut) {
        while (isLockedOut) {
            delay(1_000L)
            latestRefresh()
        }
    }

    when (state.mode) {
        PinGateMode.SETUP_CONFIRM -> BackHandler(enabled = true) {
            if (!state.isBusy) {
                inputPin = ""
                onCancelSetupConfirm()
            }
        }
        PinGateMode.RECOVERY_ENTER_CODE -> BackHandler(enabled = true) {
            if (!state.isBusy) {
                recoveryInput = ""
                onBackToUnlock()
            }
        }
        PinGateMode.RECOVERY_NEW_PIN -> BackHandler(enabled = true) {
            if (!state.isBusy) {
                inputPin = ""
                onBackToUnlock()
            }
        }
        PinGateMode.RECOVERY_CONFIRM_PIN -> BackHandler(enabled = true) {
            if (!state.isBusy) {
                inputPin = ""
                onCancelRecoveryConfirmPin()
            }
        }
        PinGateMode.CONFIRM_UNINSTALL -> BackHandler(enabled = true) {
            if (!state.isBusy) {
                inputPin = ""
                onCancelConfirmUninstall()
            }
        }
        PinGateMode.SETUP_CREATE,
        PinGateMode.SHOW_RECOVERY_CODE,
        PinGateMode.LOCKED,
        PinGateMode.UNLOCKED -> Unit
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF02040B), DeepSpace, Color(0xFF0A1530))))
            .systemBarsPadding()
            .imePadding()
    ) {
        val minContentHeight = maxHeight
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp)
                    .heightIn(min = minContentHeight)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
            when (state.mode) {
                PinGateMode.SHOW_RECOVERY_CODE -> {
                    RecoveryCodeDisplayContent(
                        recoveryCode = state.pendingRecoveryCode.orEmpty(),
                        acknowledged = recoverySavedChecked,
                        isBusy = state.isBusy,
                        errorMessage = state.errorMessage,
                        onToggleAcknowledged = { recoverySavedChecked = it },
                        onContinue = onAcknowledgeRecoveryCode,
                        onFallbackToLock = onBackToUnlock
                    )
                }

                PinGateMode.RECOVERY_ENTER_CODE -> {
                    RecoveryCodeEntryContent(
                        input = recoveryInput,
                        controlsDisabled = controlsDisabled,
                        isBusy = state.isBusy,
                        lockoutRemainingMs = state.lockoutRemainingMs,
                        errorMessage = state.errorMessage,
                        onInputChange = { raw ->
                            recoveryInput = raw
                                .replace("\n", "")
                                .replace("\r", "")
                                .uppercase(Locale.US)
                                .take(20)
                        },
                        onVerify = {
                            val submitted = recoveryInput
                            recoveryInput = ""
                            onSubmitRecoveryCode(submitted)
                        },
                        onBack = {
                            recoveryInput = ""
                            onBackToUnlock()
                        }
                    )
                }

                PinGateMode.SETUP_CREATE,
                PinGateMode.SETUP_CONFIRM,
                PinGateMode.LOCKED,
                PinGateMode.RECOVERY_NEW_PIN,
                PinGateMode.RECOVERY_CONFIRM_PIN,
                PinGateMode.CONFIRM_UNINSTALL,
                PinGateMode.UNLOCKED -> {
                    val header = pinHeaderFor(state.mode)
                    val isUnlockOrVerify = state.mode == PinGateMode.LOCKED || state.mode == PinGateMode.CONFIRM_UNINSTALL
                    val showLockout = isUnlockOrVerify && isLockedOut
                    val pinControlsDisabled = state.isBusy || showLockout

                    HeaderBadge(icon = header.icon, tint = header.tint)
                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = header.title,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF3F6FF)
                        ),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = header.subtitle,
                        style = MaterialTheme.typography.bodyMedium.copy(color = MutedText),
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    PinDotsIndicator(enteredLength = inputPin.length, maxLength = 6)

                    Spacer(modifier = Modifier.height(10.dp))

                    if (state.isBusy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = SnapYellow
                            )
                            Text(
                                text = "Please wait…",
                                style = MaterialTheme.typography.bodySmall.copy(color = MutedText)
                            )
                        }
                    } else if (showLockout) {
                        LockoutBanner(remainingMs = state.lockoutRemainingMs)
                    } else if (!state.errorMessage.isNullOrBlank()) {
                        Text(
                            text = state.errorMessage,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = ErrorCoral,
                                fontWeight = FontWeight.Medium
                            ),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                    } else {
                        Text(
                            text = if (inputPin.isEmpty()) "4–6 digits" else "${inputPin.length}/6 digits",
                            style = MaterialTheme.typography.bodySmall.copy(color = MutedText.copy(alpha = 0.75f))
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    PinKeypad(
                        enabled = !pinControlsDisabled,
                        canSubmit = !pinControlsDisabled && inputPin.length in 4..6,
                        canBackspace = !pinControlsDisabled && inputPin.isNotEmpty(),
                        onDigit = { digit ->
                            if (!pinControlsDisabled && inputPin.length < 6) {
                                inputPin += digit
                            }
                        },
                        onBackspace = {
                            if (!pinControlsDisabled && inputPin.isNotEmpty()) {
                                inputPin = inputPin.dropLast(1)
                            }
                        },
                        onSubmit = {
                            if (pinControlsDisabled || inputPin.length !in 4..6) return@PinKeypad
                            val submitted = inputPin
                            inputPin = ""
                            when (state.mode) {
                                PinGateMode.SETUP_CREATE -> onSubmitSetupPin(submitted)
                                PinGateMode.SETUP_CONFIRM -> onConfirmSetupPin(submitted)
                                PinGateMode.LOCKED -> onSubmitUnlockPin(submitted)
                                PinGateMode.RECOVERY_NEW_PIN -> onSubmitRecoveryNewPin(submitted)
                                PinGateMode.RECOVERY_CONFIRM_PIN -> onConfirmRecoveryNewPin(submitted)
                                PinGateMode.CONFIRM_UNINSTALL -> onSubmitConfirmUninstallPin(submitted)
                                else -> Unit
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    when (state.mode) {
                        PinGateMode.LOCKED -> {
                            if (state.hasRecoveryCode) {
                                TextButton(
                                    onClick = {
                                        inputPin = ""
                                        onOpenRecovery()
                                    },
                                    enabled = !state.isBusy
                                ) {
                                    Text(
                                        text = "Forgot PIN?",
                                        color = OrbitBlue,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        PinGateMode.SETUP_CONFIRM -> {
                            TextButton(
                                onClick = {
                                    inputPin = ""
                                    onCancelSetupConfirm()
                                },
                                enabled = !state.isBusy
                            ) {
                                Text(text = "Start Over", color = MutedText)
                            }
                        }

                        PinGateMode.RECOVERY_NEW_PIN -> {
                            TextButton(
                                onClick = {
                                    inputPin = ""
                                    onBackToUnlock()
                                },
                                enabled = !state.isBusy
                            ) {
                                Text(text = "Back to PIN", color = MutedText)
                            }
                        }

                        PinGateMode.RECOVERY_CONFIRM_PIN -> {
                            TextButton(
                                onClick = {
                                    inputPin = ""
                                    onCancelRecoveryConfirmPin()
                                },
                                enabled = !state.isBusy
                            ) {
                                Text(text = "Change New PIN", color = MutedText)
                            }
                        }

                        PinGateMode.CONFIRM_UNINSTALL -> {
                            TextButton(
                                onClick = {
                                    inputPin = ""
                                    onCancelConfirmUninstall()
                                },
                                enabled = !state.isBusy
                            ) {
                                Text(text = "Cancel", color = MutedText)
                            }
                        }

                        else -> Unit
                    }
                }
            }
            }
        }
    }
}

private data class PinHeader(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val tint: Color
)

private fun pinHeaderFor(mode: PinGateMode): PinHeader = when (mode) {
    PinGateMode.SETUP_CREATE -> PinHeader(
        title = "Create App PIN",
        subtitle = "Choose a 4–6 digit PIN to lock Friend Globe.",
        icon = Icons.Rounded.Lock,
        tint = SnapYellow
    )
    PinGateMode.SETUP_CONFIRM -> PinHeader(
        title = "Confirm App PIN",
        subtitle = "Re-enter your PIN to make sure it matches.",
        icon = Icons.Rounded.Lock,
        tint = SnapYellow
    )
    PinGateMode.RECOVERY_NEW_PIN -> PinHeader(
        title = "Set New PIN",
        subtitle = "Choose a new 4–6 digit PIN for Friend Globe.",
        icon = Icons.Rounded.LockReset,
        tint = OrbitBlue
    )
    PinGateMode.RECOVERY_CONFIRM_PIN -> PinHeader(
        title = "Confirm New PIN",
        subtitle = "Re-enter your new PIN to confirm.",
        icon = Icons.Rounded.LockReset,
        tint = OrbitBlue
    )
    PinGateMode.CONFIRM_UNINSTALL -> PinHeader(
        title = "Confirm Uninstall",
        subtitle = "Enter your PIN to deactivate Device Admin and uninstall Friend Globe.",
        icon = Icons.Rounded.Security,
        tint = ErrorCoral
    )
    else -> PinHeader(
        title = "Friend Globe Locked",
        subtitle = "Enter your PIN to continue.",
        icon = Icons.Rounded.Lock,
        tint = SnapYellow
    )
}

@Composable
private fun HeaderBadge(icon: ImageVector, tint: Color) {
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(CardSurface)
            .border(1.5.dp, CardStroke, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(26.dp)
        )
    }
}

@Composable
private fun PinDotsIndicator(enteredLength: Int, maxLength: Int) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(maxLength) { index ->
            val filled = index < enteredLength
            Box(
                modifier = Modifier
                    .size(if (filled) 16.dp else 14.dp)
                    .clip(CircleShape)
                    .background(if (filled) SnapYellow else CardSurface)
                    .border(
                        width = if (filled) 2.dp else 1.5.dp,
                        color = if (filled) SnapYellow else CardStroke,
                        shape = CircleShape
                    )
            )
        }
    }
}

@Composable
private fun LockoutBanner(remainingMs: Long) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ErrorSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, ErrorBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Too many wrong attempts",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = ErrorCoral,
                    fontWeight = FontWeight.Medium
                ),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Try again in ${PinLockManager.formatCountdown(remainingMs)}",
                style = MaterialTheme.typography.titleMedium.copy(
                    color = ErrorCoral,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                ),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun PinKeypad(
    enabled: Boolean,
    canSubmit: Boolean,
    canBackspace: Boolean,
    onDigit: (String) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit
) {
    val rows = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9")
    )

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                row.forEach { digit ->
                    DigitKey(
                        digit = digit,
                        enabled = enabled,
                        onClick = { onDigit(digit) }
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            ActionKey(
                icon = Icons.AutoMirrored.Rounded.Backspace,
                contentDescription = "Backspace",
                enabled = canBackspace,
                highlighted = false,
                onClick = onBackspace
            )
            DigitKey(
                digit = "0",
                enabled = enabled,
                onClick = { onDigit("0") }
            )
            ActionKey(
                icon = Icons.Rounded.Check,
                contentDescription = "Submit PIN",
                enabled = canSubmit,
                highlighted = canSubmit,
                onClick = onSubmit
            )
        }
    }
}

@Composable
private fun DigitKey(
    digit: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    Surface(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        shape = CircleShape,
        color = if (enabled) CardSurface else CardSurface.copy(alpha = 0.45f),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (enabled) CardStroke else CardStroke.copy(alpha = 0.4f)
        ),
        modifier = Modifier.size(64.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = digit,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                color = if (enabled) Color(0xFFF3F6FF) else MutedText.copy(alpha = 0.4f)
            )
        }
    }
}

@Composable
private fun ActionKey(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val bgColor = when {
        highlighted -> SnapYellow
        enabled -> CardSurface
        else -> CardSurface.copy(alpha = 0.4f)
    }
    val borderColor = when {
        highlighted -> SnapYellow
        enabled -> CardStroke
        else -> CardStroke.copy(alpha = 0.35f)
    }
    val iconColor = when {
        highlighted -> OnPrimaryDark
        enabled -> Color(0xFFF3F6FF)
        else -> MutedText.copy(alpha = 0.35f)
    }

    Surface(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        shape = CircleShape,
        color = bgColor,
        border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
        modifier = Modifier.size(64.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = iconColor,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
private fun RecoveryCodeDisplayContent(
    recoveryCode: String,
    acknowledged: Boolean,
    isBusy: Boolean,
    errorMessage: String?,
    onToggleAcknowledged: (Boolean) -> Unit,
    onContinue: () -> Unit,
    onFallbackToLock: () -> Unit
) {
    HeaderBadge(icon = Icons.Rounded.Key, tint = SnapYellow)
    Spacer(modifier = Modifier.height(18.dp))

    Text(
        text = "Save Recovery Code",
        style = MaterialTheme.typography.headlineSmall.copy(
            fontWeight = FontWeight.Bold,
            color = Color(0xFFF3F6FF)
        ),
        textAlign = TextAlign.Center
    )
    Spacer(modifier = Modifier.height(10.dp))
    Text(
        text = "Shown only once. Write this down safely — it's the only way to reset a forgotten PIN.",
        style = MaterialTheme.typography.bodyMedium.copy(color = MutedText),
        textAlign = TextAlign.Center
    )

    Spacer(modifier = Modifier.height(24.dp))

    if (recoveryCode.isNotBlank()) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = CardSurface,
            border = androidx.compose.foundation.BorderStroke(1.5.dp, CardStroke)
        ) {
            Text(
                text = recoveryCode,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 22.dp),
                textAlign = TextAlign.Center,
                fontFamily = FontFamily.Monospace,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp,
                maxLines = 1,
                softWrap = false,
                color = SnapYellow
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = !isBusy) { onToggleAcknowledged(!acknowledged) }
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = acknowledged,
                onCheckedChange = onToggleAcknowledged,
                enabled = !isBusy,
                colors = CheckboxDefaults.colors(
                    checkedColor = SnapYellow,
                    checkmarkColor = OnPrimaryDark,
                    uncheckedColor = MutedText
                )
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "I have saved my recovery code",
                style = MaterialTheme.typography.bodyMedium.copy(color = Color(0xFFF3F6FF))
            )
        }

        if (!errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall.copy(color = ErrorCoral),
                textAlign = TextAlign.Center
            )
        }

        Spacer(modifier = Modifier.height(22.dp))

        Button(
            onClick = onContinue,
            enabled = acknowledged && !isBusy,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = SnapYellow,
                contentColor = OnPrimaryDark,
                disabledContainerColor = CardSurface,
                disabledContentColor = MutedText.copy(alpha = 0.5f)
            )
        ) {
            Text(text = "Continue", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
    } else {
        Text(
            text = "Recovery code is unavailable right now. Unlock with your PIN.",
            style = MaterialTheme.typography.bodyMedium.copy(color = ErrorCoral),
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = onFallbackToLock,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(text = "Back to PIN", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RecoveryCodeEntryContent(
    input: String,
    controlsDisabled: Boolean,
    isBusy: Boolean,
    lockoutRemainingMs: Long,
    errorMessage: String?,
    onInputChange: (String) -> Unit,
    onVerify: () -> Unit,
    onBack: () -> Unit
) {
    val isLockedOut = lockoutRemainingMs > 0L

    HeaderBadge(icon = Icons.Rounded.LockReset, tint = OrbitBlue)
    Spacer(modifier = Modifier.height(18.dp))

    Text(
        text = "Reset PIN",
        style = MaterialTheme.typography.headlineSmall.copy(
            fontWeight = FontWeight.Bold,
            color = Color(0xFFF3F6FF)
        ),
        textAlign = TextAlign.Center
    )
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = "Enter your one-time recovery code (XXXX-XXXX-XXXX).",
        style = MaterialTheme.typography.bodyMedium.copy(color = MutedText),
        textAlign = TextAlign.Center
    )

    Spacer(modifier = Modifier.height(24.dp))

    OutlinedTextField(
        value = input,
        onValueChange = onInputChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = !controlsDisabled,
        singleLine = true,
        label = { Text("Recovery code") },
        placeholder = { Text("XXXX-XXXX-XXXX", fontFamily = FontFamily.Monospace) },
        textStyle = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.5.sp,
            color = Color(0xFFF3F6FF),
            textAlign = TextAlign.Center
        ),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done
        ),
        keyboardActions = KeyboardActions(
            onDone = {
                if (!controlsDisabled && input.isNotBlank()) onVerify()
            }
        ),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = OrbitBlue,
            unfocusedBorderColor = CardStroke,
            focusedLabelColor = OrbitBlue,
            unfocusedLabelColor = MutedText,
            focusedContainerColor = CardSurface,
            unfocusedContainerColor = CardSurface,
            disabledContainerColor = CardSurface.copy(alpha = 0.5f),
            disabledBorderColor = CardStroke.copy(alpha = 0.4f),
            cursorColor = OrbitBlue
        ),
        shape = RoundedCornerShape(14.dp)
    )

    Spacer(modifier = Modifier.height(14.dp))

    if (isBusy) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = OrbitBlue
            )
            Text(
                text = "Verifying code…",
                style = MaterialTheme.typography.bodySmall.copy(color = MutedText)
            )
        }
    } else if (isLockedOut) {
        LockoutBanner(remainingMs = lockoutRemainingMs)
    } else if (!errorMessage.isNullOrBlank()) {
        Text(
            text = errorMessage,
            style = MaterialTheme.typography.bodySmall.copy(
                color = ErrorCoral,
                fontWeight = FontWeight.Medium
            ),
            textAlign = TextAlign.Center
        )
    }

    Spacer(modifier = Modifier.height(22.dp))

    Button(
        onClick = onVerify,
        enabled = !controlsDisabled && input.isNotBlank(),
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = SnapYellow,
            contentColor = OnPrimaryDark,
            disabledContainerColor = CardSurface,
            disabledContentColor = MutedText.copy(alpha = 0.5f)
        )
    ) {
        Text(text = "Verify Code", fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }

    Spacer(modifier = Modifier.height(10.dp))

    TextButton(
        onClick = onBack,
        enabled = !isBusy
    ) {
        Text(text = "Back to PIN", color = MutedText)
    }
}
