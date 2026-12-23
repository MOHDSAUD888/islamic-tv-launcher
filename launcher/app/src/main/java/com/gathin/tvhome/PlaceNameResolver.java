package com.gathin.tvhome;

import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Zero-cost cached reverse-geocoder backed by OpenStreetMap Nominatim.
 * Buckets coordinates into ~200m grid cells (`0.002 deg`) and rate-limits requests (>= 1.2s apart).
 */
final class PlaceNameResolver {

    interface Callback {
        void onResolved();
    }

    private static final long MIN_INTERVAL_MS = 1_250L;

    private final LruCache<String, String> cache = new LruCache<>(64);
    private final Set<String> inFlight = Collections.synchronizedSet(new HashSet<>());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile long lastRequestAt;
    private volatile boolean closed;

    String getOrFetch(double lat, double lng, Callback cb) {
        String key = cellKey(lat, lng);
        String hit = cache.get(key);
        if (hit != null) return hit;
        if (closed || !inFlight.add(key)) return "";

        long now = System.currentTimeMillis();
        if (now - lastRequestAt < MIN_INTERVAL_MS) {
            inFlight.remove(key);
            return "";
        }
        lastRequestAt = now;

        executor.execute(() -> {
            HttpURLConnection conn = null;
            try {
                String url = String.format(Locale.US,
                        "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.5f&lon=%.5f&zoom=14&addressdetails=1",
                        lat, lng);
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(4500);
                conn.setReadTimeout(4500);
                conn.setRequestProperty("User-Agent", "CleanYourTV-FriendGlobe/1.0");
                if (conn.getResponseCode() != 200) return;

                ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
                byte[] buf = new byte[2048];
                try (InputStream in = conn.getInputStream()) {
                    for (int n; (n = in.read(buf)) != -1; ) out.write(buf, 0, n);
                }
                JSONObject root = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
                JSONObject addr = root.optJSONObject("address");
                String label = "";
                if (addr != null) {
                    label = firstNonEmpty(
                            addr.optString("neighbourhood"),
                            addr.optString("suburb"),
                            addr.optString("city_district"),
                            addr.optString("town"),
                            addr.optString("village"),
                            addr.optString("city")
                    );
                }
                if (label.isEmpty()) label = root.optString("name", "").trim();
                if (label.length() > 22) label = label.substring(0, 21) + "\u2026";
                if (!label.isEmpty() && !closed) {
                    cache.put(key, label);
                    if (cb != null) main.post(cb::onResolved);
                }
            } catch (Exception ignored) {
                cache.put(key, ""); // avoid hammering on offline/errors
            } finally {
                if (conn != null) conn.disconnect();
                inFlight.remove(key);
            }
        });
        return "";
    }

    private static String cellKey(double lat, double lng) {
        int la = (int) Math.round(lat / 0.002);
        int lo = (int) Math.round(lng / 0.002);
        return la + "," + lo;
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) {
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    void release() {
        closed = true;
        executor.shutdownNow();
        cache.evictAll();
    }
}
