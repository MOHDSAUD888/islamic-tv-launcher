package com.gathin.friendglobe.location.resilient

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences

/**
 * Storage contract for resilient location cache and user consent/opt-in flags.
 */
interface LocationCacheStore {
    fun loadCachedFix(): LocationSnapshot?
    fun saveCachedFix(snapshot: LocationSnapshot)
    fun clearCachedFix()

    fun loadIpCache(): LocationSnapshot?
    fun saveIpCache(snapshot: LocationSnapshot)
    fun clearIpCache()

    fun hasIpConsent(): Boolean
    fun setIpConsent(consented: Boolean)

    fun isBackgroundOptIn(): Boolean
    fun setBackgroundOptIn(enabled: Boolean)
}

/**
 * SharedPreferences-backed implementation following the existing app persistence pattern
 * (no Room or DataStore in this project).
 */
class LocationPreferencesStore(context: Context) : LocationCacheStore {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadCachedFix(): LocationSnapshot? {
        if (!prefs.getBoolean(KEY_HAS_CACHED_FIX, false)) return null
        val lat = java.lang.Double.longBitsToDouble(
            prefs.getLong(KEY_CACHED_LAT_BITS, java.lang.Double.doubleToRawLongBits(Double.NaN))
        )
        val lng = java.lang.Double.longBitsToDouble(
            prefs.getLong(KEY_CACHED_LNG_BITS, java.lang.Double.doubleToRawLongBits(Double.NaN))
        )
        val ts = prefs.getLong(KEY_CACHED_TS, 0L)
        if (!LocationResolver.hasValidCoordinates(lat, lng) || ts <= 0L) return null

        val accuracy = if (prefs.getBoolean(KEY_CACHED_HAS_ACCURACY, false)) {
            prefs.getFloat(KEY_CACHED_ACCURACY, -1f).takeIf { it.isFinite() && it >= 0f }
        } else {
            null
        }
        return LocationSnapshot(
            latitude = lat,
            longitude = lng,
            accuracyMeters = accuracy,
            source = LocationSource.CACHED,
            timestampMillis = ts,
            city = prefs.getString(KEY_CACHED_CITY, null)?.takeIf { it.isNotBlank() },
            countryCode = prefs.getString(KEY_CACHED_COUNTRY_CODE, null)?.takeIf { it.isNotBlank() }
        )
    }

    override fun saveCachedFix(snapshot: LocationSnapshot) {
        if (snapshot.source == LocationSource.IP_ESTIMATE) return
        if (!LocationResolver.hasValidCoordinates(snapshot.latitude, snapshot.longitude)) return
        if (snapshot.timestampMillis <= 0L) return

        val accuracy = snapshot.accuracyMeters?.takeIf { it.isFinite() && it >= 0f }
        val editor = prefs.edit()
            .putBoolean(KEY_HAS_CACHED_FIX, true)
            .putLong(KEY_CACHED_LAT_BITS, java.lang.Double.doubleToRawLongBits(snapshot.latitude))
            .putLong(KEY_CACHED_LNG_BITS, java.lang.Double.doubleToRawLongBits(snapshot.longitude))
            .putBoolean(KEY_CACHED_HAS_ACCURACY, accuracy != null)
            .putLong(KEY_CACHED_TS, snapshot.timestampMillis)
            .putString(KEY_CACHED_CITY, snapshot.city)
            .putString(KEY_CACHED_COUNTRY_CODE, snapshot.countryCode)
        if (accuracy != null) {
            editor.putFloat(KEY_CACHED_ACCURACY, accuracy)
        } else {
            editor.remove(KEY_CACHED_ACCURACY)
        }
        editor.apply()
    }

    override fun clearCachedFix() {
        prefs.edit()
            .remove(KEY_HAS_CACHED_FIX)
            .remove(KEY_CACHED_LAT_BITS)
            .remove(KEY_CACHED_LNG_BITS)
            .remove(KEY_CACHED_HAS_ACCURACY)
            .remove(KEY_CACHED_ACCURACY)
            .remove(KEY_CACHED_TS)
            .remove(KEY_CACHED_CITY)
            .remove(KEY_CACHED_COUNTRY_CODE)
            .apply()
    }

    override fun loadIpCache(): LocationSnapshot? {
        if (!prefs.getBoolean(KEY_HAS_IP_CACHE, false)) return null
        val lat = java.lang.Double.longBitsToDouble(
            prefs.getLong(KEY_IP_LAT_BITS, java.lang.Double.doubleToRawLongBits(Double.NaN))
        )
        val lng = java.lang.Double.longBitsToDouble(
            prefs.getLong(KEY_IP_LNG_BITS, java.lang.Double.doubleToRawLongBits(Double.NaN))
        )
        val ts = prefs.getLong(KEY_IP_TS, 0L)
        if (!LocationResolver.hasValidCoordinates(lat, lng) || ts <= 0L) return null

        return LocationSnapshot(
            latitude = lat,
            longitude = lng,
            accuracyMeters = null,
            source = LocationSource.IP_ESTIMATE,
            timestampMillis = ts,
            city = prefs.getString(KEY_IP_CITY, null)?.takeIf { it.isNotBlank() },
            countryCode = prefs.getString(KEY_IP_COUNTRY_CODE, null)?.takeIf { it.isNotBlank() }
        )
    }

    override fun saveIpCache(snapshot: LocationSnapshot) {
        if (!LocationResolver.hasValidCoordinates(snapshot.latitude, snapshot.longitude)) return
        if (snapshot.timestampMillis <= 0L) return

        prefs.edit()
            .putBoolean(KEY_HAS_IP_CACHE, true)
            .putLong(KEY_IP_LAT_BITS, java.lang.Double.doubleToRawLongBits(snapshot.latitude))
            .putLong(KEY_IP_LNG_BITS, java.lang.Double.doubleToRawLongBits(snapshot.longitude))
            .putLong(KEY_IP_TS, snapshot.timestampMillis)
            .putString(KEY_IP_CITY, snapshot.city)
            .putString(KEY_IP_COUNTRY_CODE, snapshot.countryCode)
            .apply()
    }

    override fun clearIpCache() {
        prefs.edit()
            .remove(KEY_HAS_IP_CACHE)
            .remove(KEY_IP_LAT_BITS)
            .remove(KEY_IP_LNG_BITS)
            .remove(KEY_IP_TS)
            .remove(KEY_IP_CITY)
            .remove(KEY_IP_COUNTRY_CODE)
            .apply()
    }

    override fun hasIpConsent(): Boolean = prefs.getBoolean(KEY_IP_CONSENT, false)

    // Synchronous commit ensures consent withdrawal (and IP cache purge) is flushed immediately.
    @SuppressLint("ApplySharedPref")
    override fun setIpConsent(consented: Boolean) {
        val editor = prefs.edit().putBoolean(KEY_IP_CONSENT, consented)
        if (!consented) {
            editor
                .remove(KEY_HAS_IP_CACHE)
                .remove(KEY_IP_LAT_BITS)
                .remove(KEY_IP_LNG_BITS)
                .remove(KEY_IP_TS)
                .remove(KEY_IP_CITY)
                .remove(KEY_IP_COUNTRY_CODE)
        }
        editor.commit()
    }

    override fun isBackgroundOptIn(): Boolean = prefs.getBoolean(KEY_BG_OPT_IN, false)

    // Synchronous commit ensures boot/service observers see the latest opt-in immediately.
    @SuppressLint("ApplySharedPref")
    override fun setBackgroundOptIn(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BG_OPT_IN, enabled).commit()
    }

    companion object {
        const val PREFS_NAME = "resilient_location_prefs"

        private const val KEY_HAS_CACHED_FIX = "has_cached_fix"
        private const val KEY_CACHED_LAT_BITS = "cached_lat_bits"
        private const val KEY_CACHED_LNG_BITS = "cached_lng_bits"
        private const val KEY_CACHED_HAS_ACCURACY = "cached_has_accuracy"
        private const val KEY_CACHED_ACCURACY = "cached_accuracy"
        private const val KEY_CACHED_TS = "cached_ts"
        private const val KEY_CACHED_CITY = "cached_city"
        private const val KEY_CACHED_COUNTRY_CODE = "cached_country_code"

        private const val KEY_HAS_IP_CACHE = "has_ip_cache"
        private const val KEY_IP_LAT_BITS = "ip_lat_bits"
        private const val KEY_IP_LNG_BITS = "ip_lng_bits"
        private const val KEY_IP_TS = "ip_ts"
        private const val KEY_IP_CITY = "ip_city"
        private const val KEY_IP_COUNTRY_CODE = "ip_country_code"

        private const val KEY_IP_CONSENT = "ip_consent"
        private const val KEY_BG_OPT_IN = "bg_opt_in"
    }
}
