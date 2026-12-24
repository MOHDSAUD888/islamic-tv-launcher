package com.gathin.tvhome;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Immutable snapshot of one friend's live location synced from Firebase Realtime Database
 * (supports both {@code /users/{id}} and OwnTracks {@code /friendRegistry} + {@code /owntracks} feeds).
 */
final class FriendLocation {

    final String snapUserId;
    final String displayName;
    final String bitmojiAvatarUrl;
    final String emoji;
    final String vehiclePref;
    final double lat;
    final double lng;
    final double speedKmh;
    final double courseDeg;
    final double accuracyM;
    final int batteryPct;
    final int btConnected; // -1 unknown, 0 disconnected/off, 1 connected
    final String btName;
    final int charging; // -1 unknown, 0 on battery, 1 charging
    final String ringerMode; // "", "silent", "vibrate", "normal"
    final int wifiOn; // -1 unknown, 0 off/disconnected, 1 connected
    final int cellOn; // -1 unknown, 0 off/disconnected, 1 connected
    final int gpsOn; // -1 unknown, 0 off, 1 on
    final boolean sharingLocation;
    final long lastUpdated;
    final String deviceId;
    final String platform; // "", "android", "ios"

    FriendLocation(String snapUserId, String displayName, String bitmojiAvatarUrl,
                   double lat, double lng, boolean sharingLocation, long lastUpdated) {
        this(snapUserId, displayName, bitmojiAvatarUrl, "", "auto",
                lat, lng, 0.0, 0.0, 0.0, -1, -1, "", -1, "", sharingLocation, lastUpdated);
    }

    FriendLocation(String snapUserId, String displayName, String bitmojiAvatarUrl,
                   String emoji, String vehiclePref,
                   double lat, double lng, double speedKmh, double courseDeg, int batteryPct,
                   boolean sharingLocation, long lastUpdated) {
        this(snapUserId, displayName, bitmojiAvatarUrl, emoji, vehiclePref,
                lat, lng, speedKmh, courseDeg, 0.0, batteryPct, -1, "", -1, "", sharingLocation, lastUpdated);
    }

    FriendLocation(String snapUserId, String displayName, String bitmojiAvatarUrl,
                   String emoji, String vehiclePref,
                   double lat, double lng, double speedKmh, double courseDeg, int batteryPct,
                   int btConnected, String btName,
                   boolean sharingLocation, long lastUpdated) {
        this(snapUserId, displayName, bitmojiAvatarUrl, emoji, vehiclePref,
                lat, lng, speedKmh, courseDeg, 0.0, batteryPct, btConnected, btName, -1, "", sharingLocation, lastUpdated);
    }

    FriendLocation(String snapUserId, String displayName, String bitmojiAvatarUrl,
                   String emoji, String vehiclePref,
                   double lat, double lng, double speedKmh, double courseDeg, int batteryPct,
                   int btConnected, String btName, int charging, String ringerMode,
                   boolean sharingLocation, long lastUpdated) {
        this(snapUserId, displayName, bitmojiAvatarUrl, emoji, vehiclePref,
                lat, lng, speedKmh, courseDeg, 0.0, batteryPct, btConnected, btName, charging, ringerMode, sharingLocation, lastUpdated);
    }

    FriendLocation(String snapUserId, String displayName, String bitmojiAvatarUrl,
                   String emoji, String vehiclePref,
                   double lat, double lng, double speedKmh, double courseDeg, double accuracyM, int batteryPct,
                   int btConnected, String btName, int charging, String ringerMode,
                   boolean sharingLocation, long lastUpdated) {
        this(snapUserId, displayName, bitmojiAvatarUrl, emoji, vehiclePref,
                lat, lng, speedKmh, courseDeg, accuracyM, batteryPct, btConnected, btName,
                charging, ringerMode, -1, -1, -1, sharingLocation, lastUpdated);
    }

    FriendLocation(String snapUserId, String displayName, String bitmojiAvatarUrl,
                   String emoji, String vehiclePref,
                   double lat, double lng, double speedKmh, double courseDeg, double accuracyM, int batteryPct,
                   int btConnected, String btName, int charging, String ringerMode,
                   int wifiOn, int cellOn, int gpsOn,
                   boolean sharingLocation, long lastUpdated) {
        this(snapUserId, displayName, bitmojiAvatarUrl, emoji, vehiclePref,
                lat, lng, speedKmh, courseDeg, accuracyM, batteryPct, btConnected, btName,
                charging, ringerMode, wifiOn, cellOn, gpsOn, sharingLocation, lastUpdated, "");
    }

    FriendLocation(String snapUserId, String displayName, String bitmojiAvatarUrl,
                   String emoji, String vehiclePref,
                   double lat, double lng, double speedKmh, double courseDeg, double accuracyM, int batteryPct,
                   int btConnected, String btName, int charging, String ringerMode,
                   int wifiOn, int cellOn, int gpsOn,
                   boolean sharingLocation, long lastUpdated, String deviceId) {
        this(snapUserId, displayName, bitmojiAvatarUrl, emoji, vehiclePref,
                lat, lng, speedKmh, courseDeg, accuracyM, batteryPct, btConnected, btName,
                charging, ringerMode, wifiOn, cellOn, gpsOn, sharingLocation, lastUpdated, deviceId, "");
    }

    FriendLocation(String snapUserId, String displayName, String bitmojiAvatarUrl,
                   String emoji, String vehiclePref,
                   double lat, double lng, double speedKmh, double courseDeg, double accuracyM, int batteryPct,
                   int btConnected, String btName, int charging, String ringerMode,
                   int wifiOn, int cellOn, int gpsOn,
                   boolean sharingLocation, long lastUpdated, String deviceId, String platform) {
        this.snapUserId = snapUserId != null ? snapUserId : "";
        this.displayName = (displayName != null && !displayName.trim().isEmpty()) ? displayName.trim() : "Friend";
        this.bitmojiAvatarUrl = bitmojiAvatarUrl != null ? bitmojiAvatarUrl.trim() : "";
        this.emoji = emoji != null ? emoji.trim() : "";
        this.vehiclePref = (vehiclePref != null && !vehiclePref.trim().isEmpty())
                ? vehiclePref.trim().toLowerCase(Locale.US) : "auto";
        this.lat = lat;
        this.lng = lng;
        this.speedKmh = Double.isNaN(speedKmh) || Double.isInfinite(speedKmh) ? 0.0 : Math.max(0.0, speedKmh);
        this.courseDeg = Double.isNaN(courseDeg) || Double.isInfinite(courseDeg) ? 0.0 : courseDeg;
        this.accuracyM = Double.isNaN(accuracyM) || Double.isInfinite(accuracyM) ? 0.0 : Math.max(0.0, accuracyM);
        this.batteryPct = batteryPct;
        this.btConnected = btConnected;
        this.btName = btName != null ? btName.trim() : "";
        this.charging = charging;
        this.ringerMode = ringerMode != null ? ringerMode.trim().toLowerCase(Locale.US) : "";
        this.wifiOn = wifiOn;
        this.cellOn = cellOn;
        this.gpsOn = gpsOn;
        this.sharingLocation = sharingLocation;
        this.lastUpdated = lastUpdated;
        this.deviceId = deviceId != null ? deviceId.trim().toLowerCase(Locale.US) : "";
        this.platform = resolvePlatform(platform, this.ringerMode);
    }

    /**
     * Normalizes explicit {@code platform} telemetry values to {@code "android"}, {@code "ios"},
     * or {@code ""}. Falls back to {@code "android"} when an older ping omits {@code platform}
     * but includes Android-only {@code ringer} mode.
     */
    static String resolvePlatform(String rawPlatform, String ringerMode) {
        String p = rawPlatform != null ? rawPlatform.trim().toLowerCase(Locale.US) : "";
        if ("android".equals(p)) return "android";
        if ("ios".equals(p) || "iphone".equals(p) || "ipad".equals(p) || "apple".equals(p)) return "ios";
        String r = ringerMode != null ? ringerMode.trim() : "";
        return r.isEmpty() ? "" : "android";
    }

    /** Deduplicates multiple auth UIDs sharing the same non-empty deviceId, keeping the newest ping. */
    static List<FriendLocation> deduplicateByDeviceId(List<FriendLocation> input) {
        if (input == null || input.isEmpty()) return new ArrayList<>();
        Map<String, FriendLocation> byDevice = new LinkedHashMap<>();
        List<FriendLocation> noDevice = new ArrayList<>();
        for (FriendLocation f : input) {
            if (f == null) continue;
            if (f.deviceId.isEmpty()) {
                noDevice.add(f);
                continue;
            }
            FriendLocation prev = byDevice.get(f.deviceId);
            if (prev == null || isNewerEntry(f, prev)) {
                byDevice.put(f.deviceId, f);
            }
        }
        List<FriendLocation> out = new ArrayList<>(noDevice.size() + byDevice.size());
        out.addAll(noDevice);
        out.addAll(byDevice.values());
        return out;
    }

    private static boolean isNewerEntry(FriendLocation candidate, FriendLocation existing) {
        if (candidate.lastUpdated != existing.lastUpdated) {
            return candidate.lastUpdated > existing.lastUpdated;
        }
        return candidate.snapUserId.compareTo(existing.snapUserId) > 0;
    }

    boolean isStale(long nowMs) {
        return lastUpdated > 0 && (nowMs - lastUpdated) > 30 * 60_000L;
    }

    static double distanceKm(double lat1, double lng1, double lat2, double lng2) {
        double r = 6_371.0;
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = Math.toRadians(lat2 - lat1);
        double dl = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2.0 * r * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1.0 - a)));
    }

    static String formatDistance(double km) {
        if (Double.isNaN(km) || Double.isInfinite(km) || km < 0) return "";
        if (km < 0.25) return "Home";
        if (km < 1.0) return Math.round(km * 1000.0) + " m";
        if (km < 10.0) return String.format(Locale.US, "%.1f km", km);
        return Math.round(km) + " km";
    }

    String btStatusText() {
        if (btConnected < 0) return "";
        if (btConnected == 1) {
            return btName.isEmpty() || "Connected".equalsIgnoreCase(btName)
                    ? "BT: Connected"
                    : "BT: " + btName;
        }
        return "Off".equalsIgnoreCase(btName) ? "BT: Off" : "BT: Disconnected";
    }

    String chargingLabel() {
        if (charging < 0) return "";
        return charging == 1 ? "\u26A1 Charging" : "Battery";
    }

    String ringerLabel() {
        if ("silent".equals(ringerMode)) return "Silent";
        if ("vibrate".equals(ringerMode)) return "Vibrate";
        if ("normal".equals(ringerMode)) return "General";
        return "";
    }

    boolean hasValidCoordinates() {
        return !Double.isNaN(lat) && !Double.isNaN(lng)
                && !Double.isInfinite(lat) && !Double.isInfinite(lng)
                && lat >= -90.0 && lat <= 90.0
                && lng >= -180.0 && lng <= 180.0;
    }

    static final double VEHICLE_ALERT_MIN_SPEED_KMH = 12.0;
    static final double AUTO_SCOOTER_MIN_SPEED_KMH = 22.0;
    static final double AUTO_CAR_MIN_SPEED_KMH = 55.0;

    boolean isMoving() {
        return speedKmh >= 4.0;
    }

    /**
     * Classifies Scooter/Car movement for TV screensaver alerts.
     * Returns {@code "scooter"}, {@code "car"}, {@code "vehicle"} (auto mode scooter/car speed),
     * or {@code ""} when stationary, walking, cycling, or on a non-scooter/car preference.
     */
    static String vehicleAlertType(double speedKmh, String pref) {
        if (Double.isNaN(speedKmh) || Double.isInfinite(speedKmh)
                || speedKmh < VEHICLE_ALERT_MIN_SPEED_KMH) {
            return "";
        }
        String p = pref != null ? pref.trim().toLowerCase(Locale.US) : "auto";
        switch (p) {
            case "scooter":
                return "scooter";
            case "car":
                return "car";
            case "bike":
            case "cycle":
                return "";
            default:
                if (speedKmh >= AUTO_CAR_MIN_SPEED_KMH) return "car";
                if (speedKmh >= AUTO_SCOOTER_MIN_SPEED_KMH) return "vehicle";
                return "";
        }
    }

    /** Returns the vehicle emoji badge when moving (empty string when stationary so the friend's face stands out). */
    static String vehicleEmoji(double speedKmh, String pref) {
        if (speedKmh < 4.0) return "";
        String p = pref != null ? pref.toLowerCase(Locale.US) : "auto";
        switch (p) {
            case "bike":
                return "\uD83C\uDFCD";      // motorcycle
            case "scooter":
                return "\uD83D\uDEF5";      // scooter
            case "car":
                return "\uD83D\uDE97";      // car
            case "cycle":
                return "\uD83D\uDEB2";      // bicycle
            default:
                if (speedKmh < 12.0) return "\uD83D\uDEB6"; // walking
                if (speedKmh < 22.0) return "\uD83D\uDEB2"; // cycling
                if (speedKmh < 55.0) return "\uD83C\uDFCD"; // motorcycle/bike
                return "\uD83D\uDE97";                      // car
        }
    }

    /** Great-circle Haversine speed estimate (km/h) when a GPS client omits {@code vel}. */
    static double estimateSpeedKmh(double lat1, double lng1, long t1Ms,
                                   double lat2, double lng2, long t2Ms) {
        return estimateSpeedKmh(lat1, lng1, t1Ms, lat2, lng2, t2Ms, 0.0);
    }

    /**
     * Accuracy-aware speed estimate (km/h). Ignores indoor GPS drift that falls inside the
     * uncertainty deadband ({@code max(18m, min(80m, accuracyM * 0.9))}) so stationary phones
     * stop flashing phantom 4–8 km/h movement.
     */
    static double estimateSpeedKmh(double lat1, double lng1, long t1Ms,
                                   double lat2, double lng2, long t2Ms, double accuracyM) {
        long dtMs = t2Ms - t1Ms;
        if (dtMs < 5_000L || dtMs > 30 * 60_000L) return 0.0;
        double meters = distanceKm(lat1, lng1, lat2, lng2) * 1000.0;
        double acc = (Double.isNaN(accuracyM) || Double.isInfinite(accuracyM) || accuracyM < 0.0)
                ? 0.0 : accuracyM;
        double noiseFloorM = Math.max(18.0, Math.min(80.0, acc * 0.9));
        if (meters < noiseFloorM) return 0.0;
        double kmh = (meters / (dtMs / 1000.0)) * 3.6;
        return kmh > 220.0 ? 0.0 : kmh; // discard GPS jump spikes
    }

    /** Returns true when a low-speed GPS jump is indistinguishable from indoor multipath drift. */
    static boolean isIndoorDrift(double distMeters, double speedKmh, double accuracyM) {
        if (speedKmh >= 10.0) return false;
        double acc = (Double.isNaN(accuracyM) || Double.isInfinite(accuracyM) || accuracyM < 0.0)
                ? 0.0 : accuracyM;
        double deadbandM = Math.max(14.0, Math.min(45.0, acc * 0.85));
        return distMeters < deadbandM;
    }

    static String formatRelativeTime(long lastUpdatedMs, long nowMs) {
        if (lastUpdatedMs <= 0) return "Live";
        long diffMs = Math.max(0L, nowMs - lastUpdatedMs);
        long minutes = diffMs / 60_000L;
        if (minutes < 1L) return "Just now";
        if (minutes < 60L) return minutes + "m ago";
        long hours = minutes / 60L;
        if (hours < 24L) return hours + "h ago";
        long days = hours / 24L;
        return days + "d ago";
    }

    static String initials(String name) {
        if (name == null || name.trim().isEmpty()) return "?";
        String[] parts = name.trim().split("\\s+");
        if (parts.length == 1) {
            return parts[0].substring(0, 1).toUpperCase(Locale.US);
        }
        return (parts[0].substring(0, 1) + parts[1].substring(0, 1)).toUpperCase(Locale.US);
    }
}
