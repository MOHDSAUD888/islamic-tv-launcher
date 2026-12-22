package com.gathin.friendglobe

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.gathin.friendglobe.launcher.IconVisibilityNotification
import com.gathin.friendglobe.security.AppDeviceAdminReceiver
import com.gathin.friendglobe.ui.DashboardScreen
import com.gathin.friendglobe.ui.OnboardingScreen
import com.gathin.friendglobe.ui.PinLockScreen
import com.gathin.friendglobe.ui.theme.FriendGlobeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val foregroundPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        viewModel.refreshFromDisk()
        if (granted) {
            maybeAskNotificationsThenStartSharing()
        } else {
            viewModel.disableGhostModeImmediately()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.enableLocationSharing()
    }

    private val backgroundPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshFromDisk()
    }

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshFromDisk()
        if (granted) viewModel.syncNow()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        IconVisibilityNotification.createChannel(this)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        enableEdgeToEdge()
        setContent {
            FriendGlobeTheme {
                val pinState by viewModel.pinState.collectAsState()
                val state by viewModel.uiState.collectAsState()
                LaunchedEffect(pinState.mode) {
                    if (pinState.mode == PinGateMode.UNLOCKED) {
                        viewModel.maybeAutoCheckUpdate()
                        viewModel.resumePendingInstallIfPermitted()
                    }
                }
                LaunchedEffect(state.pendingUninstallLaunch, pinState.mode) {
                    if (state.pendingUninstallLaunch && pinState.mode == PinGateMode.UNLOCKED) {
                        viewModel.consumeUninstallLaunch()
                        runCatching {
                            startActivity(AppDeviceAdminReceiver.buildUninstallIntent(this@MainActivity))
                        }.onFailure {
                            viewModel.setProtectionError("Could not open Android's uninstall screen.")
                        }
                    }
                }
                if (pinState.mode != PinGateMode.UNLOCKED) {
                    PinLockScreen(
                        state = pinState,
                        onSubmitSetupPin = viewModel::submitSetupPin,
                        onConfirmSetupPin = viewModel::confirmSetupPin,
                        onCancelSetupConfirm = viewModel::cancelSetupConfirm,
                        onAcknowledgeRecoveryCode = viewModel::acknowledgeRecoveryCodeSaved,
                        onSubmitUnlockPin = viewModel::submitUnlockPin,
                        onOpenRecovery = viewModel::openRecovery,
                        onBackToUnlock = viewModel::backToUnlock,
                        onSubmitRecoveryCode = viewModel::submitRecoveryCode,
                        onSubmitRecoveryNewPin = viewModel::submitRecoveryNewPin,
                        onConfirmRecoveryNewPin = viewModel::confirmRecoveryNewPin,
                        onCancelRecoveryConfirmPin = viewModel::cancelRecoveryConfirmPin,
                        onSubmitConfirmUninstallPin = viewModel::submitConfirmUninstallPin,
                        onCancelConfirmUninstall = viewModel::cancelConfirmUninstall,
                        onRefreshLockout = viewModel::refreshLockout
                    )
                } else {
                    val profile = state.profile
                    if (profile == null || state.editingProfile) {
                        OnboardingScreen(
                            initialName = profile?.displayName ?: "",
                            initialEmoji = profile?.emoji ?: "\uD83D\uDE0E",
                            initialVehicle = profile?.vehiclePref ?: "auto",
                            initialPhotoData = profile?.photoData ?: "",
                            isEditing = profile != null && state.editingProfile,
                            isLoading = state.isLoading,
                            errorMessage = state.errorMessage,
                            onSave = { name, emoji, vehicle, photoData ->
                                val wasNew = profile == null
                                viewModel.saveProfile(name, emoji, vehicle, photoData, autoStartSharing = false)
                                if (wasNew) handleEnableSharingRequest()
                            },
                            onCancelEdit = if (profile != null) viewModel::cancelEditProfile else null
                        )
                    } else {
                        DashboardScreen(
                            profile = profile,
                            statusMessage = state.statusMessage,
                            needsBackgroundPermissionHint = state.needsBackgroundHint,
                            needsBatteryExemption = state.needsBatteryExemption,
                            needsBluetoothPermission = state.needsBluetoothPermission,
                            autoStartDone = state.autoStartDone,
                            recentsLockDone = state.recentsLockDone,
                            setupGuideExpanded = state.setupGuideExpanded,
                            availableUpdate = state.availableUpdate,
                            updateDownloading = state.updateDownloading,
                            updateProgress = state.updateProgress,
                            updateMessage = state.updateMessage,
                            onCheckUpdate = { viewModel.checkForUpdate(manual = true) },
                            onInstallUpdate = viewModel::downloadAndInstallUpdate,
                            onToggleSharing = { enable ->
                                if (enable) handleEnableSharingRequest()
                                else viewModel.disableGhostModeImmediately()
                            },
                            onGrantBackgroundLocation = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    backgroundPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                                }
                            },
                            onGrantBluetooth = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                }
                            },
                            onRequestBatteryExemption = ::requestIgnoreBatteryOptimization,
                            onOpenAutoStartSettings = {
                                viewModel.markAutoStartDone()
                                openOemAutoStartSettings()
                            },
                            onConfirmRecentsLock = { viewModel.markRecentsLockDone(true) },
                            onToggleSetupGuide = viewModel::setSetupGuideExpanded,
                            onEditProfile = viewModel::startEditProfile,
                            onSyncNow = viewModel::syncNow,
                            onSignOut = viewModel::signOut,
                            isDeviceAdminActive = state.isDeviceAdminActive,
                            protectionDisabledAfterUninstallCancel = state.protectionDisabledAfterUninstallCancel,
                            protectionErrorMessage = state.protectionErrorMessage,
                            onEnableDeviceAdmin = {
                                runCatching {
                                    startActivity(AppDeviceAdminReceiver.buildActivationIntent(this@MainActivity))
                                }.onFailure {
                                    viewModel.setProtectionError("Could not open Device Admin settings.")
                                }
                            },
                            onRequestUninstall = viewModel::requestUninstallWithPin,
                            isLauncherIconHidden = state.isLauncherIconHidden,
                            unhidePathWarnings = state.unhidePathWarnings,
                            iconSnackbarId = state.iconSnackbarId,
                            iconSnackbarMessage = state.iconSnackbarMessage,
                            iconSnackbarIsError = state.iconSnackbarIsError,
                            onRefreshLauncherIconState = viewModel::refreshLauncherIconState,
                            onHideLauncherIcon = viewModel::hideLauncherIcon,
                            onShowLauncherIcon = viewModel::showLauncherIcon,
                            onConsumeIconSnackbar = viewModel::consumeIconSnackbarMessage
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            viewModel.lockApp()
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshLockout()
        viewModel.refreshFromDisk()
        if (viewModel.pinState.value.mode == PinGateMode.UNLOCKED) {
            viewModel.maybeAutoCheckUpdate()
            viewModel.resumePendingInstallIfPermitted()
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimization() {
        runCatching {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }.onFailure {
            runCatching {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }

    private fun openOemAutoStartSettings() {
        val pkg = packageName
        val candidates = listOf(
            // OPPO / Realme / OnePlus (ColorOS / OxygenOS)
            Intent().setClassName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            Intent().setClassName("com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity"),
            Intent().setClassName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            // Xiaomi / Redmi / POCO (MIUI / HyperOS)
            Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            // Vivo / iQOO (FuntouchOS / OriginOS)
            Intent().setClassName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            Intent().setClassName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            // Samsung OneUI
            Intent().setClassName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
            // Universal App Details fallback (Battery -> Unrestricted)
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply { data = Uri.parse("package:$pkg") }
        )
        for (i in candidates) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = runCatching {
                startActivity(i)
                true
            }.getOrDefault(false)
            if (ok) return
        }
    }

    private fun handleEnableSharingRequest() {
        if (!viewModel.hasForegroundLocation()) {
            foregroundPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
            return
        }
        maybeAskNotificationsThenStartSharing()
    }

    private fun maybeAskNotificationsThenStartSharing() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        viewModel.enableLocationSharing()
    }
}
