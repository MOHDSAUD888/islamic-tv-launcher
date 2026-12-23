package com.gathin.friendglobe.data

import android.content.Context
import com.gathin.friendglobe.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Writes friend profile metadata to `/friendRegistry/{auth.uid}` and live GPS pings to
 * `/owntracks/{auth.uid}/{writeToken}` so the TV launcher displays dedicated Android app users
 * and iPhone OwnTracks users uniformly in real time.
 */
class FirebaseUserRepository(private val context: Context) {

    fun isConfigured(): Boolean {
        if (FirebaseApp.getApps(context).isNotEmpty()) return true
        return BuildConfig.FIREBASE_DATABASE_URL.isNotBlank() &&
            BuildConfig.FIREBASE_API_KEY.isNotBlank() &&
            BuildConfig.FIREBASE_APP_ID.isNotBlank()
    }

    private fun ensureInitialized(): Boolean {
        if (FirebaseApp.getApps(context).isNotEmpty()) return true
        if (!isConfigured()) return false
        return try {
            val builder = FirebaseOptions.Builder()
                .setDatabaseUrl(BuildConfig.FIREBASE_DATABASE_URL)
                .setApiKey(BuildConfig.FIREBASE_API_KEY)
                .setApplicationId(BuildConfig.FIREBASE_APP_ID)
            if (BuildConfig.FIREBASE_PROJECT_ID.isNotBlank()) {
                builder.setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
            }
            FirebaseApp.initializeApp(context.applicationContext, builder.build())
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun ensureAuthUid(): Result<String> {
        if (!ensureInitialized()) {
            return Result.failure(IllegalStateException("Firebase not configured (add google-services.json)"))
        }
        val auth = FirebaseAuth.getInstance()
        auth.currentUser?.let { return Result.success(it.uid) }
        return suspendCancellableCoroutine { cont ->
            auth.signInAnonymously()
                .addOnSuccessListener { res ->
                    val uid = res.user?.uid
                    if (uid != null) cont.resume(Result.success(uid))
                    else cont.resume(Result.failure(IllegalStateException("Missing auth UID")))
                }
                .addOnFailureListener { e -> cont.resume(Result.failure(e)) }
        }
    }

    private fun database(): FirebaseDatabase =
        if (BuildConfig.FIREBASE_DATABASE_URL.isNotBlank()) {
            FirebaseDatabase.getInstance(BuildConfig.FIREBASE_DATABASE_URL)
        } else {
            FirebaseDatabase.getInstance()
        }

    suspend fun upsertRegistryProfile(profile: UserProfile): Result<String> {
        val uidResult = ensureAuthUid()
        if (uidResult.isFailure) return Result.failure(uidResult.exceptionOrNull()!!)
        val authUid = uidResult.getOrThrow()
        val store = SessionStore(context)
        val token = profile.writeToken.takeIf { it.length >= 24 } ?: store.getOrCreateWriteToken()
        val deviceId = store.getDeviceId()

        val payload = UserPayloadValidator.buildRegistryMap(
            displayName = profile.displayName,
            emoji = profile.emoji,
            vehiclePref = profile.vehiclePref,
            writeToken = token,
            isSharingLocation = profile.isSharingLocation,
            updatedAtValue = ServerValue.TIMESTAMP,
            photoData = profile.photoData,
            deviceId = deviceId
        )
        val res = setValueSuspend(database().getReference("friendRegistry").child(authUid), payload)
        if (res.isSuccess) store.setDeviceIdSynced(deviceId)
        return if (res.isSuccess) Result.success(authUid) else Result.failure(res.exceptionOrNull()!!)
    }

    suspend fun pushLocationPing(
        profile: UserProfile,
        lat: Double,
        lng: Double,
        speedKmh: Double,
        bearingDeg: Double,
        accuracyM: Int,
        batteryPct: Int,
        btConnected: Boolean? = null,
        btName: String = "",
        charging: Boolean? = null,
        ringerMode: String = "",
        wifiConnected: Boolean? = null,
        cellConnected: Boolean? = null,
        gpsEnabled: Boolean? = null
    ): Result<Unit> {
        val uidResult = ensureAuthUid()
        if (uidResult.isFailure) return Result.failure(uidResult.exceptionOrNull()!!)
        val authUid = uidResult.getOrThrow()
        val token = profile.writeToken.takeIf { it.length >= 24 }
            ?: SessionStore(context).getOrCreateWriteToken()

        val ping = UserPayloadValidator.buildLocationPing(
            displayName = profile.displayName,
            lat = lat,
            lng = lng,
            speedKmh = speedKmh,
            bearingDeg = bearingDeg,
            accuracyM = accuracyM,
            batteryPct = batteryPct,
            btConnected = btConnected,
            btName = btName,
            charging = charging,
            ringerMode = ringerMode,
            wifiConnected = wifiConnected,
            cellConnected = cellConnected,
            gpsEnabled = gpsEnabled,
            timestampSec = System.currentTimeMillis() / 1000L
        )
        return setValueSuspend(
            database().getReference("owntracks").child(authUid).child(token),
            ping
        )
    }

    suspend fun setGhostMode(profile: UserProfile, isSharingLocation: Boolean): Result<String> {
        return upsertRegistryProfile(profile.copy(isSharingLocation = isSharingLocation))
    }

    /**
     * Subscribes to `/syncRequests/{auth.uid}` so the TV can request an immediate fresh GPS fix
     * whenever the user points at this device on the TV map. Returns a detach lambda.
     */
    suspend fun attachSyncRequestListener(onRequested: () -> Unit): () -> Unit {
        val uidRes = ensureAuthUid()
        if (uidRes.isFailure) return {}
        val authUid = uidRes.getOrThrow()
        val ref = database().getReference("syncRequests").child(authUid)
        var initialSeen = false
        var lastTs = 0L
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val ts = (snapshot.getValue(Long::class.java)) ?: return
                if (!initialSeen) {
                    initialSeen = true
                    lastTs = ts
                    return
                }
                if (ts > lastTs) {
                    lastTs = ts
                    onRequested()
                }
            }

            override fun onCancelled(error: DatabaseError) {}
        }
        ref.addValueEventListener(listener)
        return { ref.removeEventListener(listener) }
    }

    private suspend fun setValueSuspend(ref: DatabaseReference, value: Any): Result<Unit> =
        suspendCancellableCoroutine { cont ->
            ref.setValue(value)
                .addOnSuccessListener { cont.resume(Result.success(Unit)) }
                .addOnFailureListener { e -> cont.resume(Result.failure(e)) }
        }
}
