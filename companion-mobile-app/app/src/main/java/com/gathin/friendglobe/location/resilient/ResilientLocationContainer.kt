package com.gathin.friendglobe.location.resilient

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.shareIn

/**
 * Application-scoped singleton holder following the existing project's manual DI pattern
 * (no Hilt/Koin/Dagger or custom Application subclass).
 *
 * Owns one shared `PROVIDERS_CHANGED_ACTION` observer stream via [observeSharedLocation] so
 * concurrent collectors (UI ViewModel + foreground service) do not register duplicate receivers
 * or fire parallel refreshes when the system Location toggle changes.
 */
object ResilientLocationContainer {

    private val lock = Any()
    private val containerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var repositoryInstance: LocationRepository? = null

    @Volatile
    private var sharedLocationFlow: Flow<LocationState>? = null

    private val _locationState = MutableStateFlow<LocationState>(LocationState.Loading)
    val locationState: StateFlow<LocationState> = _locationState.asStateFlow()

    private val _backgroundOptIn = MutableStateFlow(false)
    val backgroundOptIn: StateFlow<Boolean> = _backgroundOptIn.asStateFlow()

    fun getRepository(context: Context): LocationRepository {
        repositoryInstance?.let { return it }
        return synchronized(lock) {
            repositoryInstance ?: LocationRepository(
                context = context.applicationContext,
                publishState = ::publishState,
                publishBackgroundOptIn = ::publishBackgroundOptIn
            ).also { repo ->
                repositoryInstance = repo
                _backgroundOptIn.value = repo.isBackgroundOptIn()
            }
        }
    }

    fun observeSharedLocation(context: Context): Flow<LocationState> {
        sharedLocationFlow?.let { return it }
        return synchronized(lock) {
            sharedLocationFlow ?: getRepository(context)
                .observeLocation()
                .shareIn(
                    scope = containerScope,
                    started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 0L),
                    replay = 1
                )
                .also { sharedLocationFlow = it }
        }
    }

    internal fun publishState(state: LocationState) {
        _locationState.value = state
    }

    internal fun publishBackgroundOptIn(enabled: Boolean) {
        _backgroundOptIn.value = enabled
    }
}
