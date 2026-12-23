package com.gathin.friendglobe.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gathin.friendglobe.BuildConfig
import com.gathin.friendglobe.R
import com.gathin.friendglobe.data.UserProfile
import com.gathin.friendglobe.location.resilient.LocationSource
import com.gathin.friendglobe.location.resilient.LocationUiState
import com.gathin.friendglobe.location.resilient.LocationUiStateMapper
import com.gathin.friendglobe.location.resilient.UnavailableReason
import com.gathin.friendglobe.update.UpdateInfo
import com.gathin.friendglobe.util.AvatarPhotoEncoder
import com.gathin.friendglobe.ui.theme.CardStroke
import com.gathin.friendglobe.ui.theme.CardSurface
import com.gathin.friendglobe.ui.theme.DeepSpace
import com.gathin.friendglobe.ui.theme.OrbitBlue
import com.gathin.friendglobe.ui.theme.SnapYellow
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun DashboardScreen(
    profile: UserProfile,
    statusMessage: String?,
    needsBackgroundPermissionHint: Boolean,
    needsBatteryExemption: Boolean,
    needsBluetoothPermission: Boolean,
    autoStartDone: Boolean,
    recentsLockDone: Boolean,
    setupGuideExpanded: Boolean,
    availableUpdate: UpdateInfo?,
    updateDownloading: Boolean,
    updateProgress: Int,
    updateMessage: String?,
    onCheckUpdate: () -> Unit,
    onInstallUpdate: () -> Unit,
    onToggleSharing: (Boolean) -> Unit,
    onGrantBackgroundLocation: () -> Unit,
    onGrantBluetooth: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
    onConfirmRecentsLock: () -> Unit,
    onToggleSetupGuide: (Boolean) -> Unit,
    onEditProfile: () -> Unit,
    onSyncNow: () -> Unit,
    onSignOut: () -> Unit,
    isDeviceAdminActive: Boolean,
    protectionDisabledAfterUninstallCancel: Boolean,
    protectionErrorMessage: String? = null,
    onEnableDeviceAdmin: () -> Unit,
    onRequestUninstall: () -> Unit,
    isLauncherIconHidden: Boolean = false,
    unhidePathWarnings: List<String> = emptyList(),
    iconSnackbarId: Long = 0L,
    iconSnackbarMessage: String? = null,
    iconSnackbarIsError: Boolean = false,
    onRefreshLauncherIconState: () -> Unit = {},
    onHideLauncherIcon: () -> Unit = {},
    onShowLauncherIcon: () -> Unit = {},
    onConsumeIconSnackbar: (Long) -> Unit = {},
    locationUiState: LocationUiState = LocationUiState(),
    onRefreshResilientLocation: () -> Unit = {},
    onToggleResilientBackground: (Boolean) -> Unit = {},
    onToggleIpLocationConsent: (Boolean) -> Unit = {},
    onRequestResilientBackgroundAfterReboot: () -> Unit = {},
    onOpenLocationSourceSettings: () -> Unit = {},
    onOpenAppDetailsSettings: () -> Unit = {}
) {
    val isLive = profile.isSharingLocation
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val snackbarHostState = remember { SnackbarHostState() }
    var displayedSnackbarIsError by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000L)
            nowMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(iconSnackbarId) {
        val currentId = iconSnackbarId
        val message = iconSnackbarMessage ?: return@LaunchedEffect
        if (currentId == 0L) return@LaunchedEffect
        displayedSnackbarIsError = iconSnackbarIsError
        try {
            snackbarHostState.showSnackbar(
                message = message,
                withDismissAction = true,
                duration = SnackbarDuration.Long
            )
        } finally {
            onConsumeIconSnackbar(currentId)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF02040B), DeepSpace, Color(0xFF0A1530))))
                .systemBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val avatarBmp = remember(profile.photoData) {
                    AvatarPhotoEncoder.decodeDataUrl(profile.photoData)
                }
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF172748))
                        .border(2.5.dp, if (isLive) OrbitBlue else CardStroke, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (avatarBmp != null) {
                        Image(
                            bitmap = avatarBmp.asImageBitmap(),
                            contentDescription = "Face Photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = profile.emoji.ifEmpty { "\uD83D\uDE0E" },
                            fontSize = 34.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.displayName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (isLive) Icons.Rounded.WifiTethering else Icons.Rounded.VisibilityOff,
                            contentDescription = null,
                            tint = if (isLive) OrbitBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isLive) "Live on TV Map" else "Ghost Mode Active",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isLive) OrbitBlue else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                TextButton(onClick = onEditProfile) {
                    Icon(Icons.Rounded.Edit, contentDescription = "Edit", modifier = Modifier.size(18.dp))
                }
            }

            if (availableUpdate != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF1A2A46),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, SnapYellow.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Update Available · v${availableUpdate.versionName}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = SnapYellow,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onInstallUpdate,
                                enabled = !updateDownloading
                            ) {
                                Text(
                                    if (updateDownloading) "$updateProgress%" else "Install",
                                    color = Color(0xFF4CE0B3),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        if (availableUpdate.notes.isNotBlank()) {
                            Text(
                                text = availableUpdate.notes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (updateDownloading) {
                            LinearProgressIndicator(
                                progress = { (updateProgress / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (!updateMessage.isNullOrBlank()) {
                            Text(
                                text = updateMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = OrbitBlue
                            )
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = CardSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, if (isLive) OrbitBlue.copy(alpha = 0.55f) else CardStroke, RoundedCornerShape(20.dp))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "24×7 Live Location (Screen Off)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (isLive) {
                                "Adaptive background GPS (2s moving · 30s idle) + 5m watchdog."
                            } else {
                                "Ghost Mode ON. Your pin is hidden from TV."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Switch(
                        checked = isLive,
                        onCheckedChange = onToggleSharing,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF0A0D14),
                            checkedTrackColor = SnapYellow
                        )
                    )
                }
            }

            if (isLive) {
                SetupGuideCard(
                    bgLocationOk = !needsBackgroundPermissionHint,
                    batteryOk = !needsBatteryExemption,
                    autoStartDone = autoStartDone,
                    recentsLockDone = recentsLockDone,
                    needsBluetooth = needsBluetoothPermission,
                    forceExpanded = setupGuideExpanded,
                    onToggleExpand = onToggleSetupGuide,
                    onGrantBackgroundLocation = onGrantBackgroundLocation,
                    onRequestBatteryExemption = onRequestBatteryExemption,
                    onOpenAutoStartSettings = onOpenAutoStartSettings,
                    onConfirmRecentsLock = onConfirmRecentsLock,
                    onGrantBluetooth = onGrantBluetooth
                )
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CardSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, CardStroke, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Live Telemetry",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Last updated: ${formatRelative(profile.lastUpdated, nowMs)}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            text = String.format(Locale.US, "Speed: %.0f km/h", profile.speedKmh),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Vehicle: ${profile.vehiclePref.replaceFirstChar { it.uppercase() }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (profile.batteryPct >= 0) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Rounded.BatteryChargingFull,
                                    contentDescription = null,
                                    tint = OrbitBlue,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "${profile.batteryPct}%" + if (profile.charging == 1) " ⚡" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (profile.charging == 1) Color(0xFF4CE0B3) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    if (profile.charging >= 0 || profile.ringerMode.isNotBlank()) {
                        val chgText = if (profile.charging == 1) "Charging" else "On Battery"
                        val chgColor = if (profile.charging == 1) Color(0xFF4CE0B3) else MaterialTheme.colorScheme.onSurfaceVariant
                        val ringerLabel = when (profile.ringerMode) {
                            "silent" -> "Silent"
                            "vibrate" -> "Vibrate"
                            "normal" -> "General"
                            else -> ""
                        }
                        val ringerColor = when (profile.ringerMode) {
                            "silent" -> Color(0xFFFF8A80)
                            "vibrate" -> Color(0xFFFFD54F)
                            "normal" -> Color(0xFF4CE0B3)
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (profile.charging >= 0) {
                                Text(chgText, style = MaterialTheme.typography.bodySmall, color = chgColor)
                            }
                            if (ringerLabel.isNotEmpty()) {
                                Text("Mode: $ringerLabel", style = MaterialTheme.typography.bodySmall, color = ringerColor)
                            }
                        }
                    }
                    if (profile.wifiOn >= 0 || profile.cellOn >= 0 || profile.gpsOn >= 0) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusDotChip("Wi-Fi", profile.wifiOn)
                            StatusDotChip("Data", profile.cellOn)
                            StatusDotChip("GPS", profile.gpsOn)
                        }
                    }
                    if (profile.btConnected >= 0) {
                        val btOn = profile.btConnected == 1
                        val btLabel = when {
                            btOn && profile.btName.isNotBlank() -> "BT: ${profile.btName}"
                            btOn -> "BT: Connected"
                            profile.btName.equals("Off", ignoreCase = true) -> "BT: Off"
                            else -> "BT: Disconnected"
                        }
                        val btTint = if (btOn) Color(0xFF4CE0B3) else Color(0xFFFF8A80)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = when {
                                    btOn -> Icons.Rounded.BluetoothConnected
                                    profile.btName.equals("Off", ignoreCase = true) -> Icons.Rounded.BluetoothDisabled
                                    else -> Icons.Rounded.Bluetooth
                                },
                                contentDescription = null,
                                tint = btTint,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = btLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = btTint
                            )
                        }
                    }
                    if (isLive && (profile.lat != 0.0 || profile.lng != 0.0)) {
                        Text(
                            text = String.format(Locale.US, "GPS: %.5f, %.5f", profile.lat, profile.lng),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!statusMessage.isNullOrBlank()) {
                        Text(
                            text = statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = OrbitBlue
                        )
                    }
                }
            }

            if (isLive) {
                Button(
                    onClick = onSyncNow,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Sync Location Now", fontWeight = FontWeight.SemiBold)
                }
            }

            LocationStatusCard(
                uiState = locationUiState,
                nowMs = nowMs,
                onRefreshNow = onRefreshResilientLocation,
                onToggleBackground = onToggleResilientBackground,
                onToggleIpConsent = onToggleIpLocationConsent,
                onConfirmBackgroundAfterReboot = onRequestResilientBackgroundAfterReboot,
                onOpenLocationSettings = onOpenLocationSourceSettings,
                onOpenAppSettings = onOpenAppDetailsSettings
            )

            AppProtectionCard(
                isDeviceAdminActive = isDeviceAdminActive,
                protectionDisabledAfterUninstallCancel = protectionDisabledAfterUninstallCancel,
                protectionErrorMessage = protectionErrorMessage,
                onEnableDeviceAdmin = onEnableDeviceAdmin,
                onRequestUninstall = onRequestUninstall
            )

            HideIconCard(
                isHidden = isLauncherIconHidden,
                unhidePathWarnings = unhidePathWarnings,
                onRequestHideDialog = onRefreshLauncherIconState,
                onConfirmHide = onHideLauncherIcon,
                onShowIcon = onShowLauncherIcon
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (availableUpdate == null && !updateMessage.isNullOrBlank()) {
                Text(
                    text = updateMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = OrbitBlue,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = { onToggleSetupGuide(!setupGuideExpanded) },
                    enabled = !updateDownloading
                ) {
                    Text("Setup Guide", color = SnapYellow, style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = onCheckUpdate, enabled = !updateDownloading) {
                    Text("Check for Update", color = OrbitBlue, style = MaterialTheme.typography.labelSmall)
                }
            }
            OutlinedButton(
                onClick = onSignOut,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Reset / Sign Out")
            }
        }
    }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .systemBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) { data ->
            val contentColor = if (displayedSnackbarIsError) Color(0xFFFF8A80) else MaterialTheme.colorScheme.onBackground
            Snackbar(
                snackbarData = data,
                containerColor = if (displayedSnackbarIsError) Color(0xFF4A1F28) else Color(0xFF1A2A46),
                contentColor = contentColor,
                dismissActionContentColor = contentColor
            )
        }
    }
}

@Composable
private fun HideIconCard(
    isHidden: Boolean,
    unhidePathWarnings: List<String>,
    onRequestHideDialog: () -> Unit,
    onConfirmHide: () -> Unit,
    onShowIcon: () -> Unit
) {
    var showConfirmDialog by rememberSaveable { mutableStateOf(false) }
    val coral = Color(0xFFFF8A80)

    LaunchedEffect(isHidden) {
        if (isHidden) {
            showConfirmDialog = false
        }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = CardSurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, if (isHidden) SnapYellow.copy(alpha = 0.55f) else CardStroke, RoundedCornerShape(18.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.VisibilityOff,
                    contentDescription = null,
                    tint = if (isHidden) SnapYellow else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.hide_icon_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = isHidden,
                    onCheckedChange = { wantHidden ->
                        if (wantHidden) {
                            onRequestHideDialog()
                            showConfirmDialog = true
                        } else {
                            onShowIcon()
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF0A0D14),
                        checkedTrackColor = SnapYellow
                    )
                )
            }
            Text(
                text = stringResource(R.string.hide_icon_helper),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (isHidden && unhidePathWarnings.isNotEmpty()) {
                unhidePathWarnings.forEach { warning ->
                    Text(
                        text = warning,
                        style = MaterialTheme.typography.bodySmall,
                        color = coral
                    )
                }
            }
        }
    }

    if (showConfirmDialog && !isHidden) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            containerColor = Color(0xFF141E36),
            title = { Text(stringResource(R.string.hide_icon_dialog_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(stringResource(R.string.hide_icon_dialog_body))
                    unhidePathWarnings.forEach { warning ->
                        Text(
                            text = warning,
                            color = coral,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showConfirmDialog = false
                    onConfirmHide()
                }) {
                    Text(
                        stringResource(R.string.hide_icon_dialog_confirm),
                        color = SnapYellow,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) {
                    Text(
                        stringResource(R.string.hide_icon_dialog_cancel),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
    }
}

@Composable
private fun LocationStatusCard(
    uiState: LocationUiState,
    nowMs: Long,
    onRefreshNow: () -> Unit,
    onToggleBackground: (Boolean) -> Unit,
    onToggleIpConsent: (Boolean) -> Unit,
    onConfirmBackgroundAfterReboot: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onOpenAppSettings: () -> Unit
) {
    var showBgDisclosureDialog by rememberSaveable { mutableStateOf(false) }
    val coral = Color(0xFFFF8A80)
    val mint = Color(0xFF4CE0B3)
    val badgeLabel = LocationUiStateMapper.sourceBadgeLabel(
        source = uiState.source,
        isLoading = uiState.isLoading,
        timestampMillis = uiState.timestampMillis,
        nowMillis = nowMs
    )
    val badgeColor = when (uiState.source) {
        LocationSource.LIVE_PRECISE, LocationSource.LIVE_APPROXIMATE -> mint
        LocationSource.CACHED -> SnapYellow
        LocationSource.IP_ESTIMATE -> OrbitBlue
        null -> if (uiState.isLoading) MaterialTheme.colorScheme.onSurfaceVariant else coral
    }
    val canAskRebootBackground = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
        uiState.isBackgroundOptIn &&
        (uiState.hasFinePermission || uiState.hasCoarsePermission) &&
        !uiState.hasBackgroundPermission

    LaunchedEffect(uiState.hasBackgroundPermission) {
        if (uiState.hasBackgroundPermission) {
            showBgDisclosureDialog = false
        }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = CardSurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, CardStroke, RoundedCornerShape(18.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.loc_status_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = badgeColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.55f))
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            if (!uiState.isSystemLocationEnabled) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF2B1722),
                    border = BorderStroke(1.dp, coral.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = coral,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.loc_status_system_off_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = coral,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onOpenLocationSettings) {
                            Text(
                                text = stringResource(R.string.loc_status_open_location_settings),
                                style = MaterialTheme.typography.labelSmall,
                                color = SnapYellow,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (uiState.latitude != null && uiState.longitude != null) {
                Text(
                    text = String.format(Locale.US, "%.5f, %.5f", uiState.latitude, uiState.longitude),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                val place = listOfNotNull(
                    uiState.city?.takeIf { it.isNotBlank() },
                    uiState.countryCode?.takeIf { it.isNotBlank() }
                ).joinToString(", ")
                if (place.isNotEmpty()) {
                    Text(
                        text = place,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val accuracy = uiState.accuracyMeters
                if (accuracy != null) {
                    Text(
                        text = stringResource(
                            R.string.loc_status_accuracy_fmt,
                            String.format(Locale.US, "%.0f", accuracy)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (!uiState.isLoading) {
                Text(
                    text = stringResource(R.string.loc_status_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = coral
                )
                val reasonRes = when (uiState.unavailableReason) {
                    UnavailableReason.PERMISSION_DENIED -> R.string.loc_status_reason_permission
                    UnavailableReason.LOCATION_DISABLED -> R.string.loc_status_reason_disabled
                    UnavailableReason.NO_FIX, null -> R.string.loc_status_reason_no_fix
                }
                Text(
                    text = stringResource(reasonRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!uiState.permissionMessage.isNullOrBlank()) {
                Text(
                    text = uiState.permissionMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (uiState.isLocationPermanentlyDenied) coral else OrbitBlue
                )
            }

            if (uiState.showOpenAppSettingsAction) {
                OutlinedButton(
                    onClick = onOpenAppSettings,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.loc_status_open_app_settings))
                }
            }

            OutlinedButton(
                onClick = onRefreshNow,
                enabled = !uiState.isRefreshing,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
            ) {
                if (uiState.isRefreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = OrbitBlue
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.loc_status_refreshing))
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.loc_status_refresh), fontWeight = FontWeight.SemiBold)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.loc_status_bg_switch_title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.loc_status_bg_switch_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = uiState.isBackgroundOptIn,
                    onCheckedChange = onToggleBackground,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF0A0D14),
                        checkedTrackColor = SnapYellow
                    )
                )
            }

            if (canAskRebootBackground) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.loc_status_bg_reboot_title),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = SnapYellow
                        )
                        Text(
                            text = stringResource(R.string.loc_status_bg_reboot_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { showBgDisclosureDialog = true }) {
                        Text(
                            text = stringResource(R.string.loc_status_bg_reboot_action),
                            color = SnapYellow,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.loc_status_ip_switch_title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.loc_status_ip_switch_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = uiState.isIpConsentEnabled,
                    onCheckedChange = onToggleIpConsent,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF0A0D14),
                        checkedTrackColor = OrbitBlue
                    )
                )
            }
        }
    }

    if (showBgDisclosureDialog && !uiState.hasBackgroundPermission) {
        AlertDialog(
            onDismissRequest = { showBgDisclosureDialog = false },
            containerColor = Color(0xFF141E36),
            title = {
                Text(
                    stringResource(R.string.loc_status_bg_disclosure_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.loc_status_bg_disclosure_body),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showBgDisclosureDialog = false
                    onConfirmBackgroundAfterReboot()
                }) {
                    Text(
                        stringResource(R.string.loc_status_bg_disclosure_continue),
                        color = SnapYellow,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showBgDisclosureDialog = false }) {
                    Text(
                        stringResource(R.string.loc_status_bg_disclosure_cancel),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
    }
}

@Composable
private fun AppProtectionCard(
    isDeviceAdminActive: Boolean,
    protectionDisabledAfterUninstallCancel: Boolean,
    protectionErrorMessage: String?,
    onEnableDeviceAdmin: () -> Unit,
    onRequestUninstall: () -> Unit
) {
    val showOffBannerAfterCancel = protectionDisabledAfterUninstallCancel && !isDeviceAdminActive
    val coral = Color(0xFFFF8A80)
    val mint = Color(0xFF4CE0B3)
    var showEnableDialog by remember { mutableStateOf(false) }
    var showUninstallDialog by remember { mutableStateOf(false) }

    val borderColor = when {
        showOffBannerAfterCancel -> coral
        isDeviceAdminActive -> mint.copy(alpha = 0.55f)
        else -> CardStroke
    }
    val surfaceColor = if (showOffBannerAfterCancel) Color(0xFF2B1722) else CardSurface

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = surfaceColor,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(18.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when {
                showOffBannerAfterCancel -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = coral,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Protection is OFF",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = coral
                        )
                    }
                    Text(
                        text = "Device Admin is disabled. Re-enable it to restore basic uninstall protection.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onEnableDeviceAdmin,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SnapYellow,
                            contentColor = Color(0xFF0A0D14)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        Text("Enable Device Admin", fontWeight = FontWeight.Bold)
                    }
                }

                isDeviceAdminActive -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            tint = mint,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Uninstall Protection · Active",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = mint
                        )
                    }
                    Text(
                        text = "Helps prevent accidental uninstall. Inside this app, uninstall requires your PIN. Android Settings does not ask for your app PIN — it uses the system Device Admin screen instead.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!protectionErrorMessage.isNullOrBlank()) {
                        Text(
                            text = protectionErrorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = coral
                        )
                    }
                    OutlinedButton(
                        onClick = { showUninstallDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, coral.copy(alpha = 0.6f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = coral),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        Text("Deactivate and uninstall", fontWeight = FontWeight.SemiBold)
                    }
                }

                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Uninstall Protection · Off",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Text(
                        text = "Enable Device Admin to help prevent accidental uninstall. No Settings blocking, overlays, or wipe policies are used.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { showEnableDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        Text("Enable Device Admin", fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(
                        onClick = { showUninstallDialog = true },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text(
                            text = "Uninstall app",
                            color = coral,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }
    }

    if (showEnableDialog) {
        AlertDialog(
            onDismissRequest = { showEnableDialog = false },
            containerColor = Color(0xFF141E36),
            title = { Text("Enable Device Admin", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Friend Globe uses Device Admin only to help prevent accidental uninstall. No device lock, wipe, or Settings blocking policies are requested. You can deactivate it anytime inside the app (with PIN) or in Android Settings after seeing a warning."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showEnableDialog = false
                    onEnableDeviceAdmin()
                }) {
                    Text("Continue", color = SnapYellow, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEnableDialog = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    if (showUninstallDialog) {
        AlertDialog(
            onDismissRequest = { showUninstallDialog = false },
            containerColor = Color(0xFF141E36),
            title = {
                Text(
                    text = if (isDeviceAdminActive) "Deactivate and uninstall?" else "Uninstall Friend Globe?",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    if (isDeviceAdminActive) {
                        "Entering your PIN will deactivate Device Admin and open Android's uninstall screen. Location sharing will stop if the app is removed."
                    } else {
                        "Entering your PIN will open Android's uninstall screen. Location sharing will stop if the app is removed."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showUninstallDialog = false
                    onRequestUninstall()
                }) {
                    Text("Continue to PIN", color = coral, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showUninstallDialog = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }
}

@Composable
private fun SetupGuideCard(
    bgLocationOk: Boolean,
    batteryOk: Boolean,
    autoStartDone: Boolean,
    recentsLockDone: Boolean,
    needsBluetooth: Boolean,
    forceExpanded: Boolean,
    onToggleExpand: (Boolean) -> Unit,
    onGrantBackgroundLocation: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
    onConfirmRecentsLock: () -> Unit,
    onGrantBluetooth: () -> Unit
) {
    val coreDoneCount = listOf(bgLocationOk, batteryOk, autoStartDone, recentsLockDone).count { it }
    val allDone = coreDoneCount == 4 && !needsBluetooth
    val expanded = forceExpanded || !allDone
    val mint = Color(0xFF4CE0B3)
    val oemHint = remember { oemAutoStartHint() }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFF141E36),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                if (allDone) mint.copy(alpha = 0.55f) else SnapYellow.copy(alpha = 0.5f),
                RoundedCornerShape(18.dp)
            )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExpand(!expanded) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (allDone) Icons.Rounded.CheckCircle else Icons.Rounded.WifiTethering,
                    contentDescription = null,
                    tint = if (allDone) mint else SnapYellow,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (allDone) {
                        "24×7 Ready · All 4 Done"
                    } else {
                        "24×7 Setup Guide · $coreDoneCount/4 Done"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (allDone) mint else SnapYellow,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            if (expanded) {
                SetupStepRow(
                    done = bgLocationOk,
                    title = "Location: Allow all the time",
                    guide = "Tap Allow → choose \"Allow all the time\"",
                    actionLabel = if (bgLocationOk) "OK" else "Allow",
                    onAction = onGrantBackgroundLocation
                )
                SetupStepRow(
                    done = batteryOk,
                    title = "Battery: Unrestricted",
                    guide = "Allow background use so OS never sleeps GPS",
                    actionLabel = if (batteryOk) "OK" else "Fix",
                    onAction = onRequestBatteryExemption
                )
                SetupStepRow(
                    done = autoStartDone,
                    title = "Auto-start (${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }})",
                    guide = oemHint,
                    actionLabel = if (autoStartDone) "Open" else "Open",
                    onAction = onOpenAutoStartSettings,
                    allowActionWhenDone = true
                )
                SetupStepRow(
                    done = recentsLockDone,
                    title = "Lock in Recents",
                    guide = "Open Recents → tap ⋮ / ⋯ on Friend Globe → Lock \uD83D\uDD12",
                    actionLabel = if (recentsLockDone) "Done" else "Done",
                    onAction = onConfirmRecentsLock
                )
                if (needsBluetooth) {
                    SetupStepRow(
                        done = false,
                        title = "Bluetooth status",
                        guide = "Show connected earbuds/car on TV map",
                        actionLabel = "Allow",
                        onAction = onGrantBluetooth
                    )
                }
            }
        }
    }
}

@Composable
private fun SetupStepRow(
    done: Boolean,
    title: String,
    guide: String,
    actionLabel: String,
    onAction: () -> Unit,
    allowActionWhenDone: Boolean = false
) {
    val mint = Color(0xFF4CE0B3)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (done) mint else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = if (done) mint else MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = guide,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!done || allowActionWhenDone) {
            TextButton(onClick = onAction) {
                Text(
                    text = actionLabel,
                    color = if (done) OrbitBlue else SnapYellow,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@Composable
private fun StatusDotChip(label: String, state: Int) {
    if (state < 0) return
    val on = state == 1
    val dotColor = if (on) Color(0xFF4CE0B3) else Color(0xFFFF5252)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = dotColor
        )
    }
}

private fun oemAutoStartHint(): String {
    val m = Build.MANUFACTURER.lowercase(Locale.US)
    return when {
        m.contains("oppo") || m.contains("realme") || m.contains("oneplus") ->
            "Enable Auto-launch + Allow background activity"
        m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") ->
            "Turn ON Autostart → Battery saver → No restrictions"
        m.contains("vivo") || m.contains("iqoo") ->
            "Enable Autostart + High background power use"
        m.contains("samsung") ->
            "Battery → Unrestricted (not Sleeping apps)"
        else ->
            "Turn ON Auto-start / Background activity"
    }
}

private fun formatRelative(timestampMs: Long, nowMs: Long): String {
    if (timestampMs <= 0L) return "Not synced yet"
    val diff = (nowMs - timestampMs).coerceAtLeast(0L)
    val secs = diff / 1000L
    val mins = secs / 60L
    return when {
        secs < 10L -> "Just now"
        secs < 60L -> "${secs}s ago"
        mins < 60L -> "${mins}m ago"
        mins < 1440L -> "${mins / 60L}h ago"
        else -> "${mins / 1440L}d ago"
    }
}
