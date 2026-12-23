package com.gathin.friendglobe

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gathin.friendglobe.data.FirebaseUserRepository
import com.gathin.friendglobe.data.SessionStore
import com.gathin.friendglobe.data.UserPayloadValidator
import com.gathin.friendglobe.data.UserProfile
import com.gathin.friendglobe.launcher.IconVisibilityNotification
import com.gathin.friendglobe.launcher.LauncherIconManager
import com.gathin.friendglobe.location.BluetoothStatusHelper
import com.gathin.friendglobe.location.DeviceStatusHelper
import com.gathin.friendglobe.location.LocationSyncWorker
import com.gathin.friendglobe.location.LocationTrackingService
import com.gathin.friendglobe.location.ServiceWatchdogReceiver
import com.gathin.friendglobe.location.resilient.LocationForegroundService
import com.gathin.friendglobe.location.resilient.LocationState
import com.gathin.friendglobe.location.resilient.LocationUiState
import com.gathin.friendglobe.location.resilient.LocationUiStateMapper
import com.gathin.friendglobe.location.resilient.PermissionFeedback
import com.gathin.friendglobe.location.resilient.ResilientLocationContainer
import com.gathin.friendglobe.security.AppDeviceAdminReceiver
import com.gathin.friendglobe.security.HashedSecret
import com.gathin.friendglobe.security.PinCrypto
import com.gathin.friendglobe.security.PinLockManager
import com.gathin.friendglobe.security.PinStore
import com.gathin.friendglobe.update.AppUpdater
import com.gathin.friendglobe.update.UpdateInfo
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class PinGateMode {
    SETUP_CREATE,
    SETUP_CONFIRM,
    SHOW_RECOVERY_CODE,
    LOCKED,
    RECOVERY_ENTER_CODE,
    RECOVERY_NEW_PIN,
    RECOVERY_CONFIRM_PIN,
    CONFIRM_UNINSTALL,
    UNLOCKED
}

data class PinUiState(
    val mode: PinGateMode = PinGateMode.LOCKED,
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
    val failedAttempts: Int = 0,
    val remainingFreeAttempts: Int = 5,
    val lockoutRemainingMs: Long = 0L,
    val pendingRecoveryCode: String? = null,
    val hasRecoveryCode: Boolean = false
)

data class MainUiState(
    val profile: UserProfile? = null,
    val editingProfile: Boolean = false,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val needsBackgroundHint: Boolean = false,
    val needsBatteryExemption: Boolean = false,
    val needsBluetoothPermission: Boolean = false,
    val autoStartDone: Boolean = false,
    val recentsLockDone: Boolean = false,
    val setupGuideExpanded: Boolean = false,
    val availableUpdate: UpdateInfo? = null,
    val updateDownloading: Boolean = false,
    val updateProgress: Int = 0,
    val updateMessage: String? = null,
    val pendingInstallApk: File? = null,
    val isDeviceAdminActive: Boolean = false,
    val protectionDisabledAfterUninstallCancel: Boolean = false,
    val protectionErrorMessage: String? = null,
    val pendingUninstallLaunch: Boolean = false,
    val isLauncherIconHidden: Boolean = false,
    val unhidePathWarnings: List<String> = emptyList(),
    val iconSnackbarId: Long = 0L,
    val iconSnackbarMessage: String? = null,
    val iconSnackbarIsError: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val sessionStore = SessionStore(application)
    private val firebaseRepo = FirebaseUserRepository(application)
    private val pinStore = PinStore(application)
    private val resilientLocationRepo = ResilientLocationContainer.getRepository(application)
    private val iconPrefs = application.getSharedPreferences(LauncherIconManager.PREFS, Context.MODE_PRIVATE)
    private val iconPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == LauncherIconManager.KEY_HIDDEN) {
            refreshLauncherIconState()
        }
    }

    private var draftPin: String? = null
    private var recoveryAuthorized: Boolean = false
    private var pinSessionEpoch: Long = 0L
    private var nextIconSnackbarId: Long = 0L
    private var activeResilientRefreshes: Int = 0

    private val _pinState = MutableStateFlow(buildInitialPinUiState())
    val pinState: StateFlow<PinUiState> = _pinState.asStateFlow()

    private val _locationUiState = MutableStateFlow(
        buildLocationUiState(
            state = ResilientLocationContainer.locationState.value,
            previous = LocationUiState()
        )
    )
    val locationUiState: StateFlow<LocationUiState> = _locationUiState.asStateFlow()

    private val _uiState = MutableStateFlow(
        run {
            val adminActive = AppDeviceAdminReceiver.isAdminActive(application)
            if (adminActive) AppDeviceAdminReceiver.setProtectionOffBanner(application, false)
            MainUiState(
                profile = sessionStore.loadProfile(),
                needsBackgroundHint = needsBackgroundLocationPermission(),
                needsBatteryExemption = needsBatteryOptimizationExemption(),
                needsBluetoothPermission = needsBluetoothConnectPermission(),
                autoStartDone = sessionStore.isAutoStartDone(),
                recentsLockDone = sessionStore.isRecentsLockDone(),
                isDeviceAdminActive = adminActive,
                protectionDisabledAfterUninstallCancel = !adminActive &&
                    AppDeviceAdminReceiver.shouldShowProtectionOffBanner(application),
                isLauncherIconHidden = LauncherIconManager.isHidden(application),
                unhidePathWarnings = LauncherIconManager.unhidePathWarnings(application)
            )
        }
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        iconPrefs.registerOnSharedPreferenceChangeListener(iconPrefsListener)
        viewModelScope.launch {
            ResilientLocationContainer.observeSharedLocation(application).collect { state ->
                _locationUiState.update { prev ->
                    buildLocationUiState(state = state, previous = prev)
                }
            }
        }
        viewModelScope.launch {
            ResilientLocationContainer.backgroundOptIn.collect {
                _locationUiState.update { prev ->
                    buildLocationUiState(
                        state = ResilientLocationContainer.locationState.value,
                        previous = prev
                    )
                }
            }
        }
    }

    override fun onCleared() {
        iconPrefs.unregisterOnSharedPreferenceChangeListener(iconPrefsListener)
        super.onCleared()
    }

    private fun buildInitialPinUiState(): PinUiState {
        val hasPin = pinStore.loadPinHash() != null
        val hasRecovery = pinStore.loadRecoveryHash() != null
        if (!hasPin) {
            return PinUiState(
                mode = PinGateMode.SETUP_CREATE,
                hasRecoveryCode = false
            )
        }
        val lockout = pinStore.loadLockoutState()
        val remaining = pinStore.remainingLockoutMs()
        return PinUiState(
            mode = PinGateMode.LOCKED,
            errorMessage = if (remaining > 0L) lockoutMessage(remaining) else null,
            failedAttempts = lockout.failedAttempts,
            remainingFreeAttempts = PinLockManager.remainingFreeAttempts(lockout.failedAttempts),
            lockoutRemainingMs = remaining,
            hasRecoveryCode = hasRecovery
        )
    }

    private fun lockoutMessage(remainingMs: Long): String =
        "Too many wrong attempts. Try again in ${PinLockManager.formatCountdown(remainingMs)}"

    private fun attemptLeftMessage(prefix: String, failedAttempts: Int, remainingMs: Long): String {
        if (remainingMs > 0L) return lockoutMessage(remainingMs)
        val left = PinLockManager.remainingFreeAttempts(failedAttempts)
        val word = if (left == 1) "attempt" else "attempts"
        return "$prefix ($left $word left before delay)"
    }

    fun refreshLockout() {
        val lockout = pinStore.loadLockoutState()
        val remaining = pinStore.remainingLockoutMs()
        val hasRecovery = pinStore.loadRecoveryHash() != null
        _pinState.update { state ->
            val clearedStaleLockoutMsg =
                if (remaining == 0L && state.errorMessage?.startsWith("Too many wrong attempts") == true) {
                    null
                } else if (remaining > 0L && state.mode in setOf(PinGateMode.LOCKED, PinGateMode.RECOVERY_ENTER_CODE, PinGateMode.CONFIRM_UNINSTALL)) {
                    lockoutMessage(remaining)
                } else {
                    state.errorMessage
                }
            state.copy(
                failedAttempts = lockout.failedAttempts,
                remainingFreeAttempts = PinLockManager.remainingFreeAttempts(lockout.failedAttempts),
                lockoutRemainingMs = remaining,
                errorMessage = clearedStaleLockoutMsg,
                hasRecoveryCode = hasRecovery
            )
        }
    }

    fun submitSetupPin(pin: String) {
        if (_pinState.value.isBusy || _pinState.value.mode != PinGateMode.SETUP_CREATE) return
        if (!PinCrypto.isValidPin(pin)) {
            _pinState.update { it.copy(errorMessage = "Enter a 4 to 6 digit PIN.") }
            return
        }
        draftPin = pin
        _pinState.update {
            it.copy(
                mode = PinGateMode.SETUP_CONFIRM,
                errorMessage = null
            )
        }
    }

    fun confirmSetupPin(pin: String) {
        if (_pinState.value.isBusy || _pinState.value.mode != PinGateMode.SETUP_CONFIRM) return
        val expected = draftPin
        draftPin = null
        if (expected == null || pin != expected) {
            _pinState.update {
                it.copy(
                    mode = PinGateMode.SETUP_CREATE,
                    errorMessage = "PINs did not match. Try again."
                )
            }
            return
        }
        if (!PinCrypto.isValidPin(pin)) {
            _pinState.update {
                it.copy(
                    mode = PinGateMode.SETUP_CREATE,
                    errorMessage = "Enter a 4 to 6 digit PIN."
                )
            }
            return
        }
        val epoch = pinSessionEpoch
        _pinState.update { it.copy(isBusy = true, errorMessage = null) }
        viewModelScope.launch {
            val generated = withContext(Dispatchers.Default) {
                val pinHash = PinCrypto.hashSecret(expected)
                val recoveryCode = PinCrypto.generateRecoveryCode()
                val recoveryHash = PinCrypto.hashRecoveryCode(recoveryCode)
                Triple(pinHash, recoveryCode, recoveryHash)
            }
            if (epoch != pinSessionEpoch) return@launch
            val saved = withContext(Dispatchers.IO) {
                pinStore.savePinAndRecovery(generated.first, generated.third)
            }
            if (!saved) {
                if (epoch == pinSessionEpoch) {
                    _pinState.update {
                        it.copy(
                            mode = PinGateMode.SETUP_CREATE,
                            isBusy = false,
                            errorMessage = "Could not save PIN. Please try again."
                        )
                    }
                }
                return@launch
            }
            if (epoch != pinSessionEpoch) {
                lockApp()
                return@launch
            }
            _pinState.value = PinUiState(
                mode = PinGateMode.SHOW_RECOVERY_CODE,
                pendingRecoveryCode = generated.second,
                hasRecoveryCode = true
            )
        }
    }

    fun cancelSetupConfirm() {
        if (_pinState.value.isBusy) return
        draftPin = null
        if (_pinState.value.mode == PinGateMode.SETUP_CONFIRM) {
            _pinState.update {
                it.copy(mode = PinGateMode.SETUP_CREATE, errorMessage = null)
            }
        }
    }

    fun acknowledgeRecoveryCodeSaved() {
        if (_pinState.value.isBusy || _pinState.value.mode != PinGateMode.SHOW_RECOVERY_CODE) return
        draftPin = null
        recoveryAuthorized = false
        if (pinStore.loadPinHash() == null) {
            _pinState.value = PinUiState(mode = PinGateMode.SETUP_CREATE, hasRecoveryCode = false)
            return
        }
        _pinState.value = PinUiState(
            mode = PinGateMode.UNLOCKED,
            hasRecoveryCode = pinStore.loadRecoveryHash() != null
        )
    }

    fun submitUnlockPin(pin: String) {
        if (_pinState.value.isBusy || _pinState.value.mode != PinGateMode.LOCKED) return
        val remainingBefore = pinStore.remainingLockoutMs()
        if (remainingBefore > 0L) {
            val lockout = pinStore.loadLockoutState()
            _pinState.update {
                it.copy(
                    failedAttempts = lockout.failedAttempts,
                    remainingFreeAttempts = PinLockManager.remainingFreeAttempts(lockout.failedAttempts),
                    lockoutRemainingMs = remainingBefore,
                    errorMessage = lockoutMessage(remainingBefore)
                )
            }
            return
        }
        if (!PinCrypto.isValidPin(pin)) {
            _pinState.update { it.copy(errorMessage = "Enter a 4 to 6 digit PIN.") }
            return
        }
        val stored: HashedSecret = pinStore.loadPinHash() ?: run {
            _pinState.value = PinUiState(
                mode = PinGateMode.SETUP_CREATE,
                errorMessage = "Set up a PIN to protect Friend Globe.",
                hasRecoveryCode = false
            )
            return
        }
        val epoch = pinSessionEpoch
        _pinState.update { it.copy(isBusy = true, errorMessage = null) }
        viewModelScope.launch {
            val matched = withContext(Dispatchers.Default) {
                PinCrypto.verifySecret(pin, stored)
            }
            if (matched) {
                if (epoch != pinSessionEpoch) return@launch
                pinStore.clearLockout()
                _pinState.value = PinUiState(
                    mode = PinGateMode.UNLOCKED,
                    hasRecoveryCode = pinStore.loadRecoveryHash() != null
                )
            } else {
                if (epoch != pinSessionEpoch) {
                    if (_pinState.value.mode != PinGateMode.UNLOCKED) {
                        pinStore.recordFailedAttempt()
                    }
                    return@launch
                }
                val next = pinStore.recordFailedAttempt()
                val rem = pinStore.remainingLockoutMs()
                val msg = attemptLeftMessage("Incorrect PIN", next.failedAttempts, rem)
                _pinState.update { state ->
                    state.copy(
                        isBusy = false,
                        failedAttempts = next.failedAttempts,
                        remainingFreeAttempts = PinLockManager.remainingFreeAttempts(next.failedAttempts),
                        lockoutRemainingMs = rem,
                        errorMessage = msg
                    )
                }
            }
        }
    }

    fun openRecovery() {
        if (_pinState.value.isBusy) return
        draftPin = null
        recoveryAuthorized = false
        refreshLockout()
        if (pinStore.loadRecoveryHash() == null) {
            _pinState.update {
                it.copy(
                    hasRecoveryCode = false,
                    errorMessage = "No recovery code is available on this device."
                )
            }
            return
        }
        _pinState.update {
            it.copy(
                mode = PinGateMode.RECOVERY_ENTER_CODE,
                errorMessage = if (it.lockoutRemainingMs > 0L) lockoutMessage(it.lockoutRemainingMs) else null,
                hasRecoveryCode = true
            )
        }
    }

    fun backToUnlock() {
        if (_pinState.value.isBusy) return
        draftPin = null
        recoveryAuthorized = false
        if (pinStore.loadPinHash() == null) {
            _pinState.value = PinUiState(mode = PinGateMode.SETUP_CREATE, hasRecoveryCode = false)
            return
        }
        val lockout = pinStore.loadLockoutState()
        val remaining = pinStore.remainingLockoutMs()
        _pinState.value = PinUiState(
            mode = PinGateMode.LOCKED,
            errorMessage = if (remaining > 0L) lockoutMessage(remaining) else null,
            failedAttempts = lockout.failedAttempts,
            remainingFreeAttempts = PinLockManager.remainingFreeAttempts(lockout.failedAttempts),
            lockoutRemainingMs = remaining,
            hasRecoveryCode = pinStore.loadRecoveryHash() != null
        )
    }

    fun submitRecoveryCode(rawCode: String) {
        if (_pinState.value.isBusy || _pinState.value.mode != PinGateMode.RECOVERY_ENTER_CODE) return
        val remainingBefore = pinStore.remainingLockoutMs()
        if (remainingBefore > 0L) {
            val lockout = pinStore.loadLockoutState()
            _pinState.update {
                it.copy(
                    failedAttempts = lockout.failedAttempts,
                    remainingFreeAttempts = PinLockManager.remainingFreeAttempts(lockout.failedAttempts),
                    lockoutRemainingMs = remainingBefore,
                    errorMessage = lockoutMessage(remainingBefore)
                )
            }
            return
        }
        if (rawCode.isBlank()) {
            _pinState.update { it.copy(errorMessage = "Enter your 12-character recovery code.") }
            return
        }
        val stored = pinStore.loadRecoveryHash() ?: run {
            _pinState.update {
                it.copy(
                    hasRecoveryCode = false,
                    errorMessage = "No recovery code is available on this device."
                )
            }
            return
        }
        val epoch = pinSessionEpoch
        _pinState.update { it.copy(isBusy = true, errorMessage = null) }
        viewModelScope.launch {
            val matched = withContext(Dispatchers.Default) {
                PinCrypto.verifyRecoveryCode(rawCode, stored)
            }
            if (matched) {
                if (epoch != pinSessionEpoch) return@launch
                recoveryAuthorized = true
                pinStore.clearLockout()
                _pinState.update {
                    it.copy(
                        mode = PinGateMode.RECOVERY_NEW_PIN,
                        isBusy = false,
                        errorMessage = null,
                        failedAttempts = 0,
                        remainingFreeAttempts = PinLockManager.remainingFreeAttempts(0),
                        lockoutRemainingMs = 0L
                    )
                }
            } else {
                if (epoch != pinSessionEpoch) {
                    if (_pinState.value.mode != PinGateMode.UNLOCKED) {
                        pinStore.recordFailedAttempt()
                    }
                    return@launch
                }
                val next = pinStore.recordFailedAttempt()
                val rem = pinStore.remainingLockoutMs()
                val msg = attemptLeftMessage("Incorrect recovery code", next.failedAttempts, rem)
                _pinState.update { state ->
                    state.copy(
                        isBusy = false,
                        failedAttempts = next.failedAttempts,
                        remainingFreeAttempts = PinLockManager.remainingFreeAttempts(next.failedAttempts),
                        lockoutRemainingMs = rem,
                        errorMessage = msg
                    )
                }
            }
        }
    }

    fun submitRecoveryNewPin(pin: String) {
        if (_pinState.value.isBusy || _pinState.value.mode != PinGateMode.RECOVERY_NEW_PIN) return
        if (!recoveryAuthorized) {
            backToUnlock()
            return
        }
        if (!PinCrypto.isValidPin(pin)) {
            _pinState.update { it.copy(errorMessage = "Enter a 4 to 6 digit PIN.") }
            return
        }
        draftPin = pin
        _pinState.update {
            it.copy(mode = PinGateMode.RECOVERY_CONFIRM_PIN, errorMessage = null)
        }
    }

    fun confirmRecoveryNewPin(pin: String) {
        if (_pinState.value.isBusy || _pinState.value.mode != PinGateMode.RECOVERY_CONFIRM_PIN) return
        if (!recoveryAuthorized) {
            backToUnlock()
            return
        }
        val expected = draftPin
        draftPin = null
        if (expected == null || pin != expected) {
            _pinState.update {
                it.copy(
                    mode = PinGateMode.RECOVERY_NEW_PIN,
                    errorMessage = "PINs did not match. Try again."
                )
            }
            return
        }
        if (!PinCrypto.isValidPin(pin)) {
            _pinState.update {
                it.copy(
                    mode = PinGateMode.RECOVERY_NEW_PIN,
                    errorMessage = "Enter a 4 to 6 digit PIN."
                )
            }
            return
        }
        val epoch = pinSessionEpoch
        _pinState.update { it.copy(isBusy = true, errorMessage = null) }
        viewModelScope.launch {
            val generated = withContext(Dispatchers.Default) {
                val pinHash = PinCrypto.hashSecret(expected)
                val newCode = PinCrypto.generateRecoveryCode()
                val newRecoveryHash = PinCrypto.hashRecoveryCode(newCode)
                Triple(pinHash, newCode, newRecoveryHash)
            }
            if (epoch != pinSessionEpoch) return@launch
            val saved = withContext(Dispatchers.IO) {
                pinStore.updatePinAndRecoveryAfterReset(generated.first, generated.third)
            }
            if (!saved) {
                if (epoch == pinSessionEpoch) {
                    _pinState.update {
                        it.copy(
                            mode = PinGateMode.RECOVERY_NEW_PIN,
                            isBusy = false,
                            errorMessage = "Could not update PIN. Please try again."
                        )
                    }
                }
                return@launch
            }
            recoveryAuthorized = false
            if (epoch != pinSessionEpoch) {
                lockApp()
                return@launch
            }
            _pinState.value = PinUiState(
                mode = PinGateMode.SHOW_RECOVERY_CODE,
                pendingRecoveryCode = generated.second,
                hasRecoveryCode = true
            )
        }
    }

    fun cancelRecoveryConfirmPin() {
        if (_pinState.value.isBusy) return
        draftPin = null
        if (!recoveryAuthorized) {
            backToUnlock()
            return
        }
        if (_pinState.value.mode == PinGateMode.RECOVERY_CONFIRM_PIN) {
            _pinState.update {
                it.copy(mode = PinGateMode.RECOVERY_NEW_PIN, errorMessage = null)
            }
        }
    }

    fun requestUninstallWithPin() {
        if (_pinState.value.isBusy || _pinState.value.mode != PinGateMode.UNLOCKED) return
        draftPin = null
        recoveryAuthorized = false
        val hasPin = pinStore.loadPinHash() != null
        val hasRecovery = pinStore.loadRecoveryHash() != null
        if (!hasPin) {
            _pinState.value = PinUiState(
                mode = PinGateMode.SETUP_CREATE,
                errorMessage = "Set up a PIN to protect Friend Globe.",
                hasRecoveryCode = false
            )
            return
        }
        val lockout = pinStore.loadLockoutState()
        val remaining = pinStore.remainingLockoutMs()
        _pinState.update {
            it.copy(
                mode = PinGateMode.CONFIRM_UNINSTALL,
                isBusy = false,
                errorMessage = if (remaining > 0L) lockoutMessage(remaining) else null,
                failedAttempts = lockout.failedAttempts,
                remainingFreeAttempts = PinLockManager.remainingFreeAttempts(lockout.failedAttempts),
                lockoutRemainingMs = remaining,
                hasRecoveryCode = hasRecovery
            )
        }
    }

    fun cancelConfirmUninstall() {
        if (_pinState.value.isBusy) return
        if (_pinState.value.mode != PinGateMode.CONFIRM_UNINSTALL) return
        draftPin = null
        recoveryAuthorized = false
        val lockout = pinStore.loadLockoutState()
        val remaining = pinStore.remainingLockoutMs()
        _pinState.value = PinUiState(
            mode = PinGateMode.UNLOCKED,
            failedAttempts = lockout.failedAttempts,
            remainingFreeAttempts = PinLockManager.remainingFreeAttempts(lockout.failedAttempts),
            lockoutRemainingMs = remaining,
            hasRecoveryCode = pinStore.loadRecoveryHash() != null
        )
    }

    fun submitConfirmUninstallPin(pin: String) {
        if (_pinState.value.isBusy || _pinState.value.mode != PinGateMode.CONFIRM_UNINSTALL) return
        val remainingBefore = pinStore.remainingLockoutMs()
        if (remainingBefore > 0L) {
            val lockout = pinStore.loadLockoutState()
            _pinState.update {
                it.copy(
                    failedAttempts = lockout.failedAttempts,
                    remainingFreeAttempts = PinLockManager.remainingFreeAttempts(lockout.failedAttempts),
                    lockoutRemainingMs = remainingBefore,
                    errorMessage = lockoutMessage(remainingBefore)
                )
            }
            return
        }
        if (!PinCrypto.isValidPin(pin)) {
            _pinState.update { it.copy(errorMessage = "Enter a 4 to 6 digit PIN.") }
            return
        }
        val stored: HashedSecret = pinStore.loadPinHash() ?: run {
            _pinState.value = PinUiState(
                mode = PinGateMode.SETUP_CREATE,
                errorMessage = "Set up a PIN to protect Friend Globe.",
                hasRecoveryCode = false
            )
            return
        }
        val epoch = pinSessionEpoch
        _pinState.update { it.copy(isBusy = true, errorMessage = null) }
        viewModelScope.launch {
            val matched = withContext(Dispatchers.Default) {
                PinCrypto.verifySecret(pin, stored)
            }
            if (matched) {
                if (epoch != pinSessionEpoch || _pinState.value.mode != PinGateMode.CONFIRM_UNINSTALL) {
                    return@launch
                }
                pinStore.clearLockout()
                val app = getApplication<Application>()
                val wasAdminActive = AppDeviceAdminReceiver.isAdminActive(app)
                AppDeviceAdminReceiver.removeAdminIfActive(app)
                val stillActive = AppDeviceAdminReceiver.isAdminActive(app)
                if (stillActive) {
                    _uiState.update {
                        it.copy(
                            isDeviceAdminActive = true,
                            protectionErrorMessage = "Could not deactivate Device Admin. Try again."
                        )
                    }
                    _pinState.value = PinUiState(
                        mode = PinGateMode.UNLOCKED,
                        hasRecoveryCode = pinStore.loadRecoveryHash() != null
                    )
                    return@launch
                }
                AppDeviceAdminReceiver.setProtectionOffBanner(app, wasAdminActive)
                _uiState.update { state ->
                    state.copy(
                        isDeviceAdminActive = false,
                        protectionDisabledAfterUninstallCancel = wasAdminActive,
                        protectionErrorMessage = null,
                        pendingUninstallLaunch = true
                    )
                }
                _pinState.value = PinUiState(
                    mode = PinGateMode.UNLOCKED,
                    hasRecoveryCode = pinStore.loadRecoveryHash() != null
                )
            } else {
                if (epoch != pinSessionEpoch || _pinState.value.mode != PinGateMode.CONFIRM_UNINSTALL) {
                    if (_pinState.value.mode != PinGateMode.UNLOCKED) {
                        pinStore.recordFailedAttempt()
                    }
                    return@launch
                }
                val next = pinStore.recordFailedAttempt()
                val rem = pinStore.remainingLockoutMs()
                val msg = attemptLeftMessage("Incorrect PIN", next.failedAttempts, rem)
                _pinState.update { state ->
                    state.copy(
                        isBusy = false,
                        failedAttempts = next.failedAttempts,
                        remainingFreeAttempts = PinLockManager.remainingFreeAttempts(next.failedAttempts),
                        lockoutRemainingMs = rem,
                        errorMessage = msg
                    )
                }
            }
        }
    }

    fun consumeUninstallLaunch() {
        _uiState.update { it.copy(pendingUninstallLaunch = false) }
    }

    fun setProtectionError(message: String) {
        _uiState.update { it.copy(protectionErrorMessage = message) }
    }

    fun lockApp() {
        pinSessionEpoch++
        draftPin = null
        recoveryAuthorized = false
        _uiState.update { it.copy(pendingUninstallLaunch = false) }
        val hasPin = pinStore.loadPinHash() != null
        if (!hasPin) {
            _pinState.value = PinUiState(
                mode = PinGateMode.SETUP_CREATE,
                hasRecoveryCode = false
            )
            return
        }
        val lockout = pinStore.loadLockoutState()
        val remaining = pinStore.remainingLockoutMs()
        _pinState.value = PinUiState(
            mode = PinGateMode.LOCKED,
            isBusy = false,
            errorMessage = if (remaining > 0L) lockoutMessage(remaining) else null,
            failedAttempts = lockout.failedAttempts,
            remainingFreeAttempts = PinLockManager.remainingFreeAttempts(lockout.failedAttempts),
            lockoutRemainingMs = remaining,
            pendingRecoveryCode = null,
            hasRecoveryCode = pinStore.loadRecoveryHash() != null
        )
    }

    fun saveProfile(
        displayName: String,
        emoji: String,
        vehiclePref: String,
        photoData: String,
        autoStartSharing: Boolean
    ) {
        val clean = displayName.trim()
        if (clean.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Please enter your name") }
            return
        }
        val existing = sessionStore.loadProfile()
        val token = existing?.writeToken?.takeIf { it.length >= 24 }
            ?: sessionStore.getOrCreateWriteToken()
        val profile = UserProfile(
            snapUserId = existing?.snapUserId
                ?: UserPayloadValidator.sanitizeKey("user_" + UUID.randomUUID().toString().replace("-", "")),
            displayName = clean,
            emoji = emoji.ifEmpty { "\uD83D\uDE0E" },
            vehiclePref = vehiclePref.ifEmpty { "auto" },
            writeToken = token,
            isSharingLocation = existing?.isSharingLocation ?: autoStartSharing,
            lat = existing?.lat ?: 0.0,
            lng = existing?.lng ?: 0.0,
            speedKmh = existing?.speedKmh ?: 0.0,
            batteryPct = existing?.batteryPct ?: -1,
            btConnected = existing?.btConnected ?: -1,
            btName = existing?.btName ?: "",
            charging = existing?.charging ?: -1,
            ringerMode = existing?.ringerMode ?: "",
            photoData = photoData,
            lastUpdated = existing?.lastUpdated ?: 0L
        )
        sessionStore.saveProfile(profile)
        _uiState.update {
            it.copy(
                profile = profile,
                editingProfile = false,
                isLoading = false,
                errorMessage = null,
                statusMessage = "Syncing profile…"
            )
        }

        viewModelScope.launch {
            val res = firebaseRepo.upsertRegistryProfile(profile)
            _uiState.update {
                it.copy(
                    statusMessage = if (res.isSuccess) "Ready on TV Map!" else res.exceptionOrNull()?.message
                )
            }
            if (profile.isSharingLocation && hasForegroundLocation()) {
                enableLocationSharing()
            }
        }
    }

    fun startEditProfile() {
        _uiState.update { it.copy(editingProfile = true, errorMessage = null) }
    }

    fun cancelEditProfile() {
        _uiState.update { it.copy(editingProfile = false, errorMessage = null) }
    }

    fun refreshFromDisk() {
        val app = getApplication<Application>()
        val adminActive = AppDeviceAdminReceiver.isAdminActive(app)
        if (adminActive) AppDeviceAdminReceiver.setProtectionOffBanner(app, false)
        val iconHidden = LauncherIconManager.syncStateFromPM(app)
        if (iconHidden) {
            IconVisibilityNotification.show(app)
        } else {
            IconVisibilityNotification.cancel(app)
        }
        val profile = sessionStore.loadProfile()
        if (profile != null && profile.isSharingLocation && hasForegroundLocation()) {
            runCatching {
                LocationTrackingService.start(app)
                LocationSyncWorker.schedule(app)
                ServiceWatchdogReceiver.schedule(app)
            }
        }
        val warnings = LauncherIconManager.unhidePathWarnings(app)
        syncResilientLocationFlags(refreshIfChanged = true)
        _uiState.update { state ->
            state.copy(
                profile = profile,
                needsBackgroundHint = needsBackgroundLocationPermission(),
                needsBatteryExemption = needsBatteryOptimizationExemption(),
                needsBluetoothPermission = needsBluetoothConnectPermission(),
                autoStartDone = sessionStore.isAutoStartDone(),
                recentsLockDone = sessionStore.isRecentsLockDone(),
                isDeviceAdminActive = adminActive,
                protectionDisabledAfterUninstallCancel = !adminActive &&
                    AppDeviceAdminReceiver.shouldShowProtectionOffBanner(app),
                protectionErrorMessage = if (!adminActive) null else state.protectionErrorMessage,
                isLauncherIconHidden = iconHidden,
                unhidePathWarnings = warnings
            )
        }
    }

    fun refreshLauncherIconState() {
        val app = getApplication<Application>()
        _uiState.update { state ->
            state.copy(
                isLauncherIconHidden = LauncherIconManager.isHidden(app),
                unhidePathWarnings = LauncherIconManager.unhidePathWarnings(app)
            )
        }
    }

    fun hideLauncherIcon() {
        val app = getApplication<Application>()
        val result = LauncherIconManager.hideWithStatus(app)
        val warnings = LauncherIconManager.unhidePathWarnings(app)
        if (result.success) {
            val eventId = ++nextIconSnackbarId
            _uiState.update { state ->
                state.copy(
                    isLauncherIconHidden = true,
                    unhidePathWarnings = warnings,
                    iconSnackbarId = eventId,
                    iconSnackbarMessage = app.getString(
                        if (result.notificationPosted) R.string.icon_hidden_snackbar
                        else R.string.icon_hidden_no_notif_snackbar
                    ),
                    iconSnackbarIsError = false
                )
            }
        } else {
            val eventId = ++nextIconSnackbarId
            _uiState.update { state ->
                state.copy(
                    isLauncherIconHidden = LauncherIconManager.isHidden(app),
                    unhidePathWarnings = warnings,
                    iconSnackbarId = eventId,
                    iconSnackbarMessage = app.getString(R.string.icon_toggle_error),
                    iconSnackbarIsError = true
                )
            }
        }
    }

    fun showLauncherIcon() {
        val app = getApplication<Application>()
        val ok = LauncherIconManager.show(app)
        val warnings = LauncherIconManager.unhidePathWarnings(app)
        if (ok) {
            val eventId = ++nextIconSnackbarId
            _uiState.update { state ->
                state.copy(
                    isLauncherIconHidden = false,
                    unhidePathWarnings = warnings,
                    iconSnackbarId = eventId,
                    iconSnackbarMessage = app.getString(R.string.icon_restored_snackbar),
                    iconSnackbarIsError = false
                )
            }
        } else {
            val eventId = ++nextIconSnackbarId
            _uiState.update { state ->
                state.copy(
                    isLauncherIconHidden = LauncherIconManager.isHidden(app),
                    unhidePathWarnings = warnings,
                    iconSnackbarId = eventId,
                    iconSnackbarMessage = app.getString(R.string.icon_toggle_error),
                    iconSnackbarIsError = true
                )
            }
        }
    }

    fun consumeIconSnackbarMessage(snackbarId: Long) {
        _uiState.update { state ->
            if (state.iconSnackbarId == snackbarId) {
                state.copy(iconSnackbarMessage = null, iconSnackbarIsError = false)
            } else {
                state
            }
        }
    }

    fun hasResilientForegroundLocation(): Boolean =
        resilientLocationRepo.hasAnyLocationPermission()

    fun refreshResilientLocation() {
        activeResilientRefreshes++
        _locationUiState.update { it.copy(isRefreshing = true) }
        viewModelScope.launch {
            try {
                val state = resilientLocationRepo.refresh()
                _locationUiState.update { prev ->
                    buildLocationUiState(state = state, previous = prev)
                }
            } finally {
                activeResilientRefreshes = (activeResilientRefreshes - 1).coerceAtLeast(0)
                val stillRefreshing = activeResilientRefreshes > 0
                _locationUiState.update { it.copy(isRefreshing = stillRefreshing) }
            }
        }
    }

    fun setIpLocationConsent(enabled: Boolean) {
        resilientLocationRepo.setIpConsent(enabled)
        _locationUiState.update { prev ->
            buildLocationUiState(
                state = ResilientLocationContainer.locationState.value,
                previous = prev
            )
        }
        if (enabled) {
            refreshResilientLocation()
        }
    }

    fun stopResilientBackgroundService() {
        LocationForegroundService.stop(getApplication())
        _locationUiState.update { prev ->
            buildLocationUiState(
                state = ResilientLocationContainer.locationState.value,
                previous = prev
            )
        }
    }

    fun onResilientBackgroundStartResult(started: Boolean) {
        val app = getApplication<Application>()
        _locationUiState.update { prev ->
            val nextPrev = if (started) prev else prev.copy(
                permissionFeedback = PermissionFeedback.BG_START_FAILED,
                permissionMessage = app.getString(R.string.loc_status_bg_start_failed)
            )
            buildLocationUiState(
                state = ResilientLocationContainer.locationState.value,
                previous = nextPrev
            )
        }
    }

    fun updateResilientPermissionFeedback(
        feedback: PermissionFeedback?,
        message: String?
    ) {
        _locationUiState.update { prev ->
            buildLocationUiState(
                state = ResilientLocationContainer.locationState.value,
                previous = prev.copy(
                    permissionFeedback = feedback,
                    permissionMessage = message
                )
            )
        }
    }

    fun syncResilientLocationFlags(refreshIfChanged: Boolean = false) {
        val before = _locationUiState.value
        val after = buildLocationUiState(
            state = ResilientLocationContainer.locationState.value,
            previous = before
        )
        _locationUiState.value = after
        val permissionOrToggleChanged =
            before.hasFinePermission != after.hasFinePermission ||
                before.hasCoarsePermission != after.hasCoarsePermission ||
                before.isSystemLocationEnabled != after.isSystemLocationEnabled ||
                before.isBackgroundOptIn != after.isBackgroundOptIn ||
                before.isIpConsentEnabled != after.isIpConsentEnabled
        if (refreshIfChanged && permissionOrToggleChanged) {
            refreshResilientLocation()
        }
    }

    private fun buildLocationUiState(
        state: LocationState,
        previous: LocationUiState
    ): LocationUiState = LocationUiStateMapper.map(
        state = state,
        previous = previous,
        hasFinePermission = resilientLocationRepo.hasFinePermission(),
        hasCoarsePermission = resilientLocationRepo.hasCoarsePermission(),
        hasBackgroundPermission = resilientLocationRepo.hasBackgroundLocationPermission(),
        isSystemLocationEnabled = resilientLocationRepo.isSystemLocationEnabled(),
        isBackgroundOptIn = resilientLocationRepo.isBackgroundOptIn(),
        isIpConsentEnabled = resilientLocationRepo.hasIpConsent(),
        isRefreshing = activeResilientRefreshes > 0
    )

    fun markAutoStartDone() {
        sessionStore.setAutoStartDone(true)
        _uiState.update { it.copy(autoStartDone = true) }
    }

    fun markRecentsLockDone(done: Boolean) {
        sessionStore.setRecentsLockDone(done)
        _uiState.update { it.copy(recentsLockDone = done) }
    }

    fun setSetupGuideExpanded(expanded: Boolean) {
        _uiState.update { it.copy(setupGuideExpanded = expanded) }
    }

    fun enableLocationSharing() {
        val current = sessionStore.loadProfile() ?: _uiState.value.profile ?: return
        val updated = current.copy(isSharingLocation = true)
        sessionStore.setSharingEnabled(true)
        _uiState.update {
            it.copy(
                profile = updated,
                statusMessage = "24×7 background GPS active",
                needsBackgroundHint = needsBackgroundLocationPermission(),
                needsBatteryExemption = needsBatteryOptimizationExemption(),
                needsBluetoothPermission = needsBluetoothConnectPermission()
            )
        }

        val app = getApplication<Application>()
        LocationTrackingService.start(app)
        LocationSyncWorker.schedule(app)
        ServiceWatchdogReceiver.schedule(app)
        viewModelScope.launch {
            firebaseRepo.setGhostMode(updated, true)
        }
        syncNow()
    }

    fun disableGhostModeImmediately() {
        val current = sessionStore.loadProfile() ?: _uiState.value.profile ?: return
        val updated = current.copy(isSharingLocation = false)
        sessionStore.setSharingEnabled(false)
        _uiState.update { it.copy(profile = updated, statusMessage = "Ghost Mode enabled") }

        val app = getApplication<Application>()
        LocationTrackingService.stop(app)
        LocationSyncWorker.cancel(app)
        ServiceWatchdogReceiver.cancel(app)

        viewModelScope.launch {
            val res = firebaseRepo.setGhostMode(updated, false)
            if (res.isFailure) {
                _uiState.update { it.copy(statusMessage = res.exceptionOrNull()?.message) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun syncNow() {
        val current = sessionStore.loadProfile() ?: _uiState.value.profile ?: return
        if (!current.isSharingLocation || !hasForegroundLocation()) return
        val app = getApplication<Application>()
        val client = LocationServices.getFusedLocationProviderClient(app)
        val cts = CancellationTokenSource()
        client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
            .addOnSuccessListener { loc ->
                if (loc == null) return@addOnSuccessListener
                val now = System.currentTimeMillis()
                val speedKmh = if (loc.hasSpeed() && loc.speed >= 0f) loc.speed * 3.6 else 0.0
                val bearing = if (loc.hasBearing()) loc.bearing.toDouble() else 0.0
                val acc = if (loc.hasAccuracy()) loc.accuracy.toInt() else 0
                val batt = LocationTrackingService.readBatteryPercent(app)
                val charging = LocationTrackingService.readCharging(app)
                val ringer = LocationTrackingService.readRingerMode(app)
                val bt = BluetoothStatusHelper.readState(app)
                val btInt = if (bt == null) -1 else if (bt.connected) 1 else 0
                val btName = bt?.deviceName.orEmpty()
                val dev = DeviceStatusHelper.readState(app)

                sessionStore.updateTelemetry(
                    loc.latitude, loc.longitude, speedKmh, batt, btInt, btName, now,
                    charging = if (charging) 1 else 0,
                    ringerMode = ringer,
                    wifiOn = if (dev.wifiConnected) 1 else 0,
                    cellOn = if (dev.cellConnected) 1 else 0,
                    gpsOn = if (dev.gpsEnabled) 1 else 0
                )
                val updated = current.copy(
                    lat = loc.latitude,
                    lng = loc.longitude,
                    speedKmh = speedKmh,
                    batteryPct = batt,
                    btConnected = btInt,
                    btName = btName,
                    charging = if (charging) 1 else 0,
                    ringerMode = ringer,
                    wifiOn = if (dev.wifiConnected) 1 else 0,
                    cellOn = if (dev.cellConnected) 1 else 0,
                    gpsOn = if (dev.gpsEnabled) 1 else 0,
                    lastUpdated = now
                )
                _uiState.update { it.copy(profile = updated) }
                viewModelScope.launch {
                    val res = firebaseRepo.pushLocationPing(
                        profile = updated,
                        lat = loc.latitude,
                        lng = loc.longitude,
                        speedKmh = speedKmh,
                        bearingDeg = bearing,
                        accuracyM = acc,
                        batteryPct = batt,
                        btConnected = bt?.connected,
                        btName = btName,
                        charging = charging,
                        ringerMode = ringer,
                        wifiConnected = dev.wifiConnected,
                        cellConnected = dev.cellConnected,
                        gpsEnabled = dev.gpsEnabled
                    )
                    _uiState.update {
                        it.copy(statusMessage = if (res.isSuccess) "Live pin updated" else res.exceptionOrNull()?.message)
                    }
                }
            }
    }

    fun signOut() {
        val current = _uiState.value.profile
        if (current != null && current.isSharingLocation) {
            viewModelScope.launch {
                firebaseRepo.setGhostMode(current, false)
            }
        }
        val app = getApplication<Application>()
        LocationTrackingService.stop(app)
        LocationSyncWorker.cancel(app)
        ServiceWatchdogReceiver.cancel(app)
        sessionStore.clear()
        val adminActive = AppDeviceAdminReceiver.isAdminActive(app)
        val iconHidden = LauncherIconManager.syncStateFromPM(app)
        if (iconHidden) {
            IconVisibilityNotification.show(app)
        } else {
            IconVisibilityNotification.cancel(app)
        }
        val warnings = LauncherIconManager.unhidePathWarnings(app)
        _uiState.update { currentState ->
            MainUiState(
                profile = null,
                needsBackgroundHint = needsBackgroundLocationPermission(),
                needsBatteryExemption = needsBatteryOptimizationExemption(),
                needsBluetoothPermission = needsBluetoothConnectPermission(),
                autoStartDone = sessionStore.isAutoStartDone(),
                recentsLockDone = sessionStore.isRecentsLockDone(),
                isDeviceAdminActive = adminActive,
                protectionDisabledAfterUninstallCancel = if (adminActive) false else currentState.protectionDisabledAfterUninstallCancel,
                isLauncherIconHidden = iconHidden,
                unhidePathWarnings = warnings
            )
        }
    }

    fun hasForegroundLocation(): Boolean {
        val app = getApplication<Application>()
        val fine = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    private fun needsBackgroundLocationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        if (!hasForegroundLocation()) return false
        val app = getApplication<Application>()
        return ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_BACKGROUND_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
    }

    private fun needsBatteryOptimizationExemption(): Boolean {
        val app = getApplication<Application>()
        val pm = app.getSystemService(PowerManager::class.java) ?: return false
        return !pm.isIgnoringBatteryOptimizations(app.packageName)
    }

    private fun needsBluetoothConnectPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return !BluetoothStatusHelper.hasPermission(getApplication())
    }

    private var lastUpdateCheckMs: Long = 0L

    fun maybeAutoCheckUpdate() {
        val now = System.currentTimeMillis()
        if (now - lastUpdateCheckMs < 6 * 60 * 60_000L && _uiState.value.availableUpdate == null) {
            if (lastUpdateCheckMs != 0L) return
        }
        checkForUpdate(manual = false)
    }

    fun checkForUpdate(manual: Boolean) {
        if (_uiState.value.updateDownloading) return
        lastUpdateCheckMs = System.currentTimeMillis()
        if (manual) {
            _uiState.update { it.copy(updateMessage = "Checking for updates…") }
        }
        viewModelScope.launch {
            val res = AppUpdater.fetchLatest()
            res.onSuccess { info ->
                _uiState.update {
                    it.copy(
                        availableUpdate = info,
                        updateMessage = when {
                            info != null -> null
                            manual -> "Already up to date (v${BuildConfig.VERSION_NAME})"
                            else -> null
                        }
                    )
                }
            }.onFailure { err ->
                if (manual) {
                    _uiState.update { it.copy(updateMessage = err.message ?: "Update check failed") }
                }
            }
        }
    }

    fun downloadAndInstallUpdate() {
        val info = _uiState.value.availableUpdate ?: return
        if (_uiState.value.updateDownloading) return
        val app = getApplication<Application>()
        val existing = _uiState.value.pendingInstallApk
        if (existing != null && existing.exists()) {
            triggerInstall(app, existing)
            return
        }
        _uiState.update {
            it.copy(updateDownloading = true, updateProgress = 0, updateMessage = "Downloading v${info.versionName}…")
        }
        viewModelScope.launch {
            val res = AppUpdater.downloadApk(app, info) { pct ->
                _uiState.update { it.copy(updateProgress = pct) }
            }
            res.onSuccess { apk ->
                _uiState.update {
                    it.copy(
                        updateDownloading = false,
                        updateProgress = 100,
                        pendingInstallApk = apk,
                        updateMessage = "Ready to install"
                    )
                }
                triggerInstall(app, apk)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        updateDownloading = false,
                        updateMessage = err.message ?: "Download failed"
                    )
                }
            }
        }
    }

    fun resumePendingInstallIfPermitted() {
        val apk = _uiState.value.pendingInstallApk ?: return
        val app = getApplication<Application>()
        if (apk.exists() && AppUpdater.canInstallPackages(app)) {
            _uiState.update { it.copy(pendingInstallApk = null, updateMessage = null) }
            runCatching { AppUpdater.launchInstaller(app, apk) }
        }
    }

    private fun triggerInstall(app: Application, apk: File) {
        if (!AppUpdater.canInstallPackages(app)) {
            _uiState.update {
                it.copy(updateMessage = "Allow \"Install unknown apps\" once, then tap Install")
            }
            runCatching { AppUpdater.openInstallPermissionSettings(app) }
            return
        }
        _uiState.update { it.copy(pendingInstallApk = null) }
        runCatching { AppUpdater.launchInstaller(app, apk) }
            .onFailure { err ->
                _uiState.update { it.copy(updateMessage = err.message ?: "Could not open installer") }
            }
    }
}
