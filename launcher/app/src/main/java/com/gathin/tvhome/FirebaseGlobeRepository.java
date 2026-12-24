package com.gathin.tvhome;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;

import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.Query;
import com.google.firebase.database.ServerValue;
import com.google.firebase.database.ValueEventListener;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Real-time Firebase Realtime Database subscriber for the TV Home Live Friend Globe & Hybrid Satellite Map.
 * Supports both legacy {@code /users} records and OwnTracks 24x7 iPhone/Android feeds under
 * {@code /friendRegistry} + {@code /owntracks/{uid}/{writeToken}}.
 */
final class FirebaseGlobeRepository {

    private static final String TAG = "FirebaseGlobeRepo";

    interface Listener {
        void onFriendsChanged(List<FriendLocation> activeFriends);

        void onConnectionStateChanged(String statusLabel);
    }

    private static final class RegistryEntry {
        final String uid;
        final String displayName;
        final String emoji;
        final String vehiclePref;
        final String photoData;
        final String writeToken;
        final String deviceId;

        RegistryEntry(String uid, String displayName, String emoji, String vehiclePref,
                      String photoData, String writeToken, String deviceId) {
            this.uid = uid;
            this.displayName = displayName;
            this.emoji = emoji;
            this.vehiclePref = vehiclePref;
            this.photoData = photoData != null ? photoData : "";
            this.writeToken = writeToken;
            this.deviceId = deviceId != null ? deviceId : "";
        }
    }

    private final Context context;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Map<String, FriendLocation> userSource = new HashMap<>();
    private final Map<String, FriendLocation> ownTracksSource = new HashMap<>();
    private final Map<String, DatabaseReference> otRefs = new HashMap<>();
    private final Map<String, ValueEventListener> otListeners = new HashMap<>();
    private final Map<String, RegistryEntry> registryCache = new HashMap<>();
    private final Map<String, Long> lastSyncRequestMs = new HashMap<>();
    private static final long SYNC_REQUEST_COOLDOWN_MS = 5_000L;

    private Query usersQuery;
    private ValueEventListener usersListener;
    private Query registryQuery;
    private ValueEventListener registryListener;
    private boolean started;
    private boolean initialized;

    FirebaseGlobeRepository(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    void start() {
        if (started) return;
        started = true;
        if (!ensureFirebaseApp()) {
            notifyStatus("Firebase setup needed");
            return;
        }
        FirebaseAuth auth = FirebaseAuth.getInstance();
        if (auth.getCurrentUser() != null) {
            attachListeners();
        } else {
            notifyStatus("Connecting…");
            auth.signInAnonymously()
                    .addOnSuccessListener(result -> {
                        if (started) attachListeners();
                    })
                    .addOnFailureListener(e -> {
                        Log.w(TAG, "Anonymous auth failed", e);
                        if (started) attachListeners();
                    });
        }
    }

    void stop() {
        started = false;
        detachAll();
    }

    /** Sends an on-demand ping request to one friend's phone via `/syncRequests/{uid}` (5s cooldown). */
    void requestLiveSync(String uid) {
        if (uid == null || uid.trim().isEmpty()) return;
        long now = System.currentTimeMillis();
        Long prev = lastSyncRequestMs.get(uid);
        if (prev != null && (now - prev) < SYNC_REQUEST_COOLDOWN_MS) return;
        if (!ensureFirebaseApp()) return;
        if (FirebaseAuth.getInstance().getCurrentUser() == null) return;
        lastSyncRequestMs.put(uid, now);
        try {
            String dbUrl = BuildConfig.FIREBASE_DATABASE_URL;
            FirebaseDatabase db = (dbUrl != null && !dbUrl.isEmpty())
                    ? FirebaseDatabase.getInstance(dbUrl)
                    : FirebaseDatabase.getInstance();
            db.getReference("syncRequests").child(uid).setValue(ServerValue.TIMESTAMP)
                    .addOnFailureListener(e -> Log.w(TAG, "syncRequest failed for " + uid + ": " + e.getMessage()));
        } catch (Exception e) {
            Log.w(TAG, "syncRequest error", e);
        }
    }

    private boolean ensureFirebaseApp() {
        if (initialized && !FirebaseApp.getApps(context).isEmpty()) return true;
        if (!FirebaseApp.getApps(context).isEmpty()) {
            initialized = true;
            return true;
        }
        String dbUrl = BuildConfig.FIREBASE_DATABASE_URL;
        String apiKey = BuildConfig.FIREBASE_API_KEY;
        String appId = BuildConfig.FIREBASE_APP_ID;
        if (dbUrl.isEmpty() || apiKey.isEmpty() || appId.isEmpty()) return false;
        try {
            FirebaseOptions.Builder builder = new FirebaseOptions.Builder()
                    .setDatabaseUrl(dbUrl)
                    .setApiKey(apiKey)
                    .setApplicationId(appId);
            if (!BuildConfig.FIREBASE_PROJECT_ID.isEmpty()) {
                builder.setProjectId(BuildConfig.FIREBASE_PROJECT_ID);
            }
            FirebaseApp.initializeApp(context, builder.build());
            initialized = true;
            return true;
        } catch (Exception e) {
            Log.w(TAG, "FirebaseOptions init failed", e);
            return false;
        }
    }

    private FirebaseDatabase db() {
        return !BuildConfig.FIREBASE_DATABASE_URL.isEmpty()
                ? FirebaseDatabase.getInstance(BuildConfig.FIREBASE_DATABASE_URL)
                : FirebaseDatabase.getInstance();
    }

    private void attachListeners() {
        if (!started) return;
        try {
            FirebaseDatabase database = db();

            // 1. /users listener (compatibility with Android companion app)
            if (usersListener == null) {
                usersQuery = database.getReference("users").orderByChild("isSharingLocation").equalTo(true);
                usersListener = new ValueEventListener() {
                    @Override
                    public void onDataChange(@NonNull DataSnapshot snapshot) {
                        userSource.clear();
                        for (DataSnapshot child : snapshot.getChildren()) {
                            String id = child.getKey();
                            Double lat = dbl(child.child("lat").getValue());
                            Double lng = dbl(child.child("lng").getValue());
                            Boolean sharing = bool(child.child("isSharingLocation").getValue());
                            if (id == null || lat == null || lng == null || sharing == null || !sharing) continue;
                            String name = str(child.child("displayName").getValue());
                            String avatar = str(child.child("bitmojiAvatarUrl").getValue());
                            String emoji = str(child.child("emoji").getValue());
                            String pref = str(child.child("vehiclePref").getValue());
                            long updated = lngVal(child.child("lastUpdated").getValue());
                            Boolean btObj = bool(child.child("bt").getValue());
                            int bt = btObj == null ? -1 : (btObj ? 1 : 0);
                            String btName = str(child.child("btName").getValue());
                            Boolean chgObj = bool(child.child("chg").getValue());
                            int chg = chgObj == null ? -1 : (chgObj ? 1 : 0);
                            String ringer = str(child.child("ringer").getValue());
                            FriendLocation loc = new FriendLocation(id, name, avatar, emoji, pref,
                                    lat, lng, 0.0, 0.0, -1, bt, btName, chg, ringer, true, updated);
                            if (loc.hasValidCoordinates()) userSource.put(id, loc);
                        }
                        emitMerged();
                    }

                    @Override
                    public void onCancelled(@NonNull DatabaseError error) {
                        Log.w(TAG, "Users query cancelled: " + error.getMessage());
                    }
                };
                usersQuery.addValueEventListener(usersListener);
            }

            // 2. /friendRegistry listener (OwnTracks 24x7 iPhone & Android friends with 1000+ Emoji faces)
            if (registryListener == null) {
                registryQuery = database.getReference("friendRegistry")
                        .orderByChild("isSharingLocation").equalTo(true);
                registryListener = new ValueEventListener() {
                    @Override
                    public void onDataChange(@NonNull DataSnapshot snapshot) {
                        Set<String> activeKeys = new HashSet<>();
                        for (DataSnapshot child : snapshot.getChildren()) {
                            String uid = child.getKey();
                            Boolean sharing = bool(child.child("isSharingLocation").getValue());
                            String token = str(child.child("writeToken").getValue());
                            if (uid == null || sharing == null || !sharing || token.length() < 24) continue;
                            String name = str(child.child("displayName").getValue());
                            String emoji = str(child.child("emoji").getValue());
                            String pref = str(child.child("vehiclePref").getValue());
                            String photoData = str(child.child("photoData").getValue());
                            String deviceId = str(child.child("deviceId").getValue());
                            activeKeys.add(uid);
                            RegistryEntry prev = registryCache.get(uid);
                            RegistryEntry entry = new RegistryEntry(uid, name, emoji, pref, photoData, token, deviceId);
                            registryCache.put(uid, entry);
                            if (prev == null || !prev.writeToken.equals(token)) {
                                subscribeOwnTracksNode(database, entry);
                            } else {
                                // Update name/emoji/vehicle/photo/deviceId immediately if friend edited profile.
                                FriendLocation cur = ownTracksSource.get(uid);
                                if (cur != null) {
                                    ownTracksSource.put(uid, new FriendLocation(
                                            uid, entry.displayName, entry.photoData, entry.emoji, entry.vehiclePref,
                                            cur.lat, cur.lng, cur.speedKmh, cur.courseDeg, cur.accuracyM, cur.batteryPct,
                                            cur.btConnected, cur.btName, cur.charging, cur.ringerMode,
                                            cur.wifiOn, cur.cellOn, cur.gpsOn,
                                            true, cur.lastUpdated, entry.deviceId, cur.platform));
                                }
                            }
                        }

                        // Tear down listeners for friends who turned Ghost Mode ON.
                        List<String> stale = new ArrayList<>();
                        for (String uid : new ArrayList<>(otRefs.keySet())) {
                            if (!activeKeys.contains(uid)) stale.add(uid);
                        }
                        for (String uid : stale) {
                            unsubscribeOwnTracksNode(uid);
                            registryCache.remove(uid);
                            ownTracksSource.remove(uid);
                        }
                        emitMerged();
                    }

                    @Override
                    public void onCancelled(@NonNull DatabaseError error) {
                        Log.w(TAG, "Registry query cancelled: " + error.getMessage());
                    }
                };
                registryQuery.addValueEventListener(registryListener);
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to attach RTDB listeners", e);
            notifyStatus("DB unavailable");
        }
    }

    private void subscribeOwnTracksNode(FirebaseDatabase database, RegistryEntry entry) {
        unsubscribeOwnTracksNode(entry.uid);
        DatabaseReference ref = database.getReference("owntracks").child(entry.uid).child(entry.writeToken);
        ValueEventListener l = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                RegistryEntry reg = registryCache.get(entry.uid);
                if (reg == null || !snapshot.exists()) return;
                DataSnapshot ping = resolveLatestPing(snapshot);
                if (ping == null) return;
                Double lat = dbl(ping.child("lat").getValue());
                Double lng = dbl(ping.child("lon").getValue());
                if (lng == null) lng = dbl(ping.child("lng").getValue());
                if (lat == null || lng == null) return;

                long tst = lngVal(ping.child("tst").getValue());
                long updatedMs = tst > 0 && tst < 10_000_000_000L ? tst * 1000L : (tst > 0 ? tst : System.currentTimeMillis());
                Double velObj = dbl(ping.child("vel").getValue());
                Double cogObj = dbl(ping.child("cog").getValue());
                Double accObj = dbl(ping.child("acc").getValue());
                Long battObj = ping.child("batt").getValue() instanceof Number
                        ? ((Number) ping.child("batt").getValue()).longValue() : null;

                FriendLocation prev = ownTracksSource.get(entry.uid);
                double acc = accObj != null && accObj >= 0 ? accObj : 0.0;
                double speedKmh = velObj != null && velObj >= 0 ? velObj : 0.0;
                double worstAcc = prev != null ? Math.max(acc, prev.accuracyM) : acc;
                if (prev != null) {
                    double movedM = FriendLocation.distanceKm(prev.lat, prev.lng, lat, lng) * 1000.0;
                    if (speedKmh == 0.0) {
                        speedKmh = FriendLocation.estimateSpeedKmh(
                                prev.lat, prev.lng, prev.lastUpdated, lat, lng, updatedMs, worstAcc);
                    } else if (FriendLocation.isIndoorDrift(movedM, speedKmh, worstAcc)
                            && (acc >= 25.0 || speedKmh < 8.5)) {
                        // Suppress bogus low GPS speed reported by indoor cell/multipath drift.
                        speedKmh = 0.0;
                    }
                } else if (acc >= 35.0 && speedKmh < 8.5) {
                    speedKmh = 0.0;
                }
                double course = cogObj != null ? cogObj : (prev != null ? prev.courseDeg : 0.0);
                int batt = battObj != null ? Math.max(0, Math.min(100, battObj.intValue())) : -1;
                Boolean btObj = bool(ping.child("bt").getValue());
                int bt = btObj == null ? -1 : (btObj ? 1 : 0);
                String btName = str(ping.child("btName").getValue());
                Boolean chgObj = bool(ping.child("chg").getValue());
                int chg = chgObj == null ? -1 : (chgObj ? 1 : 0);
                String ringer = str(ping.child("ringer").getValue());
                Boolean wifiObj = bool(ping.child("wifi").getValue());
                int wifiOn = wifiObj == null ? -1 : (wifiObj ? 1 : 0);
                Boolean cellObj = bool(ping.child("cell").getValue());
                int cellOn = cellObj == null ? -1 : (cellObj ? 1 : 0);
                Boolean gpsObj = bool(ping.child("gps").getValue());
                int gpsOn = gpsObj == null ? -1 : (gpsObj ? 1 : 0);
                String platform = str(ping.child("platform").getValue());

                FriendLocation loc = new FriendLocation(
                        entry.uid, reg.displayName, reg.photoData, reg.emoji, reg.vehiclePref,
                        lat, lng, speedKmh, course, acc, batt, bt, btName, chg, ringer,
                        wifiOn, cellOn, gpsOn, true, updatedMs, reg.deviceId, platform);
                if (loc.hasValidCoordinates()) {
                    ownTracksSource.put(entry.uid, loc);
                    emitMerged();
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {
                Log.w(TAG, "OwnTracks node cancelled for " + entry.uid + ": " + error.getMessage());
            }
        };
        otRefs.put(entry.uid, ref);
        otListeners.put(entry.uid, l);
        ref.addValueEventListener(l);
    }

    /** Handles both single-object PUT overwrite and pushed child-list fallback (picks latest tst). */
    private static DataSnapshot resolveLatestPing(DataSnapshot snap) {
        if (snap.hasChild("lat") && (snap.hasChild("lon") || snap.hasChild("lng"))) {
            return snap;
        }
        DataSnapshot best = null;
        long bestTst = Long.MIN_VALUE;
        for (DataSnapshot child : snap.getChildren()) {
            if (child.hasChild("lat") && (child.hasChild("lon") || child.hasChild("lng"))) {
                long t = lngVal(child.child("tst").getValue());
                if (best == null || t >= bestTst) {
                    best = child;
                    bestTst = t;
                }
            }
        }
        return best;
    }

    private void unsubscribeOwnTracksNode(String uid) {
        DatabaseReference r = otRefs.remove(uid);
        ValueEventListener l = otListeners.remove(uid);
        if (r != null && l != null) r.removeEventListener(l);
    }

    private void emitMerged() {
        Map<String, FriendLocation> merged = new HashMap<>(userSource);
        merged.putAll(ownTracksSource);
        List<FriendLocation> list = FriendLocation.deduplicateByDeviceId(new ArrayList<>(merged.values()));
        list.sort(Comparator.comparing((FriendLocation f) -> f.displayName)
                .thenComparing(f -> f.snapUserId));
        mainHandler.post(() -> {
            if (!started) return;
            listener.onFriendsChanged(list);
            listener.onConnectionStateChanged(list.isEmpty() ? "No friends sharing" : list.size() + " live");
        });
    }

    private void detachAll() {
        if (usersQuery != null && usersListener != null) usersQuery.removeEventListener(usersListener);
        if (registryQuery != null && registryListener != null) registryQuery.removeEventListener(registryListener);
        usersQuery = null;
        usersListener = null;
        registryQuery = null;
        registryListener = null;
        for (String uid : new ArrayList<>(otRefs.keySet())) {
            unsubscribeOwnTracksNode(uid);
        }
        registryCache.clear();
        ownTracksSource.clear();
        userSource.clear();
    }

    private void notifyStatus(String label) {
        mainHandler.post(() -> listener.onConnectionStateChanged(label));
    }

    private static String str(Object v) {
        return v instanceof String ? (String) v : "";
    }

    private static Double dbl(Object v) {
        if (v instanceof Double) return (Double) v;
        if (v instanceof Long) return ((Long) v).doubleValue();
        if (v instanceof Number) return ((Number) v).doubleValue();
        return null;
    }

    private static Boolean bool(Object v) {
        return v instanceof Boolean ? (Boolean) v : null;
    }

    private static long lngVal(Object v) {
        if (v instanceof Long) return (Long) v;
        if (v instanceof Number) return ((Number) v).longValue();
        return 0L;
    }
}
