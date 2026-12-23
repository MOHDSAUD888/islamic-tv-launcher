package com.gathin.tvhome;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Maintains per-user live route trails with:
 * <ul>
 *   <li>GPS noise / accuracy-spike filtering</li>
 *   <li>Zero-cost road-snapping via public OSRM Match API ({@code router.project-osrm.org})</li>
 *   <li>Graceful fallback to raw GPS trace when offline or unmatched</li>
 *   <li>Automatic expiry 3 minutes after movement stops, with a smooth 15-second fade-out</li>
 * </ul>
 */
final class RouteTrailManager {

    static final int MAX_RAW_POINTS = 60;
    static final double MIN_POINT_MOVE_KM = 0.005;      // 5m spacing for crisp corners
    static final double MIN_ACTIVE_MOVE_KM = 0.008;     // 8m real displacement counts as moving
    static final double ACTIVE_SPEED_KMH = 4.0;
    static final double MAX_ACCURACY_M = 65.0;          // reject coarse cell-tower spikes
    static final double LARGE_JUMP_RESET_KM = 0.300;    // accept >300m jump even with coarse fix
    static final double LIVE_TAIL_MAX_GAP_KM = 0.500;   // don't draw teleport lines
    static final long EXPIRY_MS = 3 * 60_000L;          // clear route 3 min after journey ends
    static final long FADE_WINDOW_MS = 15_000L;         // smooth fade in final 15s

    private static final long MATCH_MIN_INTERVAL_MS = 2_500L;
    private static final long MATCH_GLOBAL_GAP_MS = 1_200L;
    private static final long MATCH_RETRY_BACKOFF_MS = 10_000L;
    private static final String OSRM_BASE = "https://router.project-osrm.org/match/v1/driving/";

    static final class RawPoint {
        final long seq;
        final double lat;
        final double lng;
        final double accuracyM;

        RawPoint(long seq, double lat, double lng, double accuracyM) {
            this.seq = seq;
            this.lat = lat;
            this.lng = lng;
            this.accuracyM = accuracyM;
        }
    }

    private static final class TrailState {
        final ArrayDeque<RawPoint> raw = new ArrayDeque<>();
        List<double[]> snapped = Collections.emptyList();
        long nextSeq;
        long matchedSeq;
        long requestedSeq;
        long lastMoveAtMs;
        long lastMatchAttemptMs;
        long backoffUntilMs;
        boolean inFlight;

        void reset() {
            raw.clear();
            snapped = Collections.emptyList();
            matchedSeq = 0L;
            requestedSeq = 0L;
            lastMoveAtMs = 0L;
            lastMatchAttemptMs = 0L;
            backoffUntilMs = 0L;
        }
    }

    private final Map<String, TrailState> states = new HashMap<>();
    private final ExecutorService executor;
    private final boolean networkEnabled;
    private long lastGlobalRequestMs;
    private volatile boolean closed;

    RouteTrailManager() {
        this(true);
    }

    RouteTrailManager(boolean networkEnabled) {
        this.networkEnabled = networkEnabled;
        this.executor = networkEnabled ? Executors.newSingleThreadExecutor() : null;
    }

    /** Records a live location sample and triggers throttled road-snapping if the user moved. */
    void onLocation(String userId, double lat, double lng, double speedKmh,
                    double accuracyM, long nowMs, Runnable onSnapped) {
        if (userId == null || userId.isEmpty() || !isValidCoord(lat, lng)) return;
        String urlToFetch = null;
        long targetSeq = 0L;

        synchronized (this) {
            TrailState st = states.get(userId);
            if (st == null) {
                st = new TrailState();
                states.put(userId, st);
            }
            if (st.lastMoveAtMs > 0L && (nowMs - st.lastMoveAtMs) >= EXPIRY_MS) {
                st.reset();
            }

            RawPoint last = st.raw.peekLast();
            double movedKm = last != null ? FriendLocation.distanceKm(last.lat, last.lng, lat, lng) : 0.0;

            // Filter noisy GPS spikes once a trail is anchored (unless it's a real >300m jump).
            if (last != null && accuracyM > MAX_ACCURACY_M && movedKm < LARGE_JUMP_RESET_KM) {
                return;
            }

            // Detect real movement vs stationary indoor GPS drift so the 3-minute timer starts accurately.
            double movedMeters = movedKm * 1000.0;
            boolean driftOnly = last != null && FriendLocation.isIndoorDrift(movedMeters, speedKmh, accuracyM);
            if (last == null) {
                st.lastMoveAtMs = nowMs;
            } else if (!driftOnly && (movedKm >= MIN_ACTIVE_MOVE_KM || speedKmh >= ACTIVE_SPEED_KMH)) {
                st.lastMoveAtMs = nowMs;
            }

            // Teleport (>2km jump between consecutive pings) starts a fresh journey trail.
            if (last != null && movedKm > 2.0) {
                st.reset();
                st.lastMoveAtMs = nowMs;
                last = null;
                driftOnly = false;
            }

            boolean appended = false;
            if (last == null || (!driftOnly && movedKm >= MIN_POINT_MOVE_KM)) {
                long seq = ++st.nextSeq;
                st.raw.addLast(new RawPoint(seq, lat, lng, accuracyM));
                while (st.raw.size() > MAX_RAW_POINTS) st.raw.removeFirst();
                appended = true;
            }

            if (networkEnabled && !closed && appended && st.raw.size() >= 2 && !st.inFlight) {
                RawPoint newest = st.raw.peekLast();
                if (newest != null && newest.seq > st.requestedSeq
                        && nowMs >= st.backoffUntilMs
                        && (nowMs - st.lastMatchAttemptMs) >= MATCH_MIN_INTERVAL_MS
                        && (nowMs - lastGlobalRequestMs) >= MATCH_GLOBAL_GAP_MS) {
                    List<RawPoint> snapshot = new ArrayList<>(st.raw);
                    urlToFetch = buildOsrmMatchUrl(snapshot);
                    targetSeq = newest.seq;
                    st.inFlight = true;
                    st.requestedSeq = targetSeq;
                    st.lastMatchAttemptMs = nowMs;
                    lastGlobalRequestMs = nowMs;
                }
            }
        }

        if (urlToFetch != null && executor != null) {
            final String reqUrl = urlToFetch;
            final long seqForReq = targetSeq;
            executor.execute(() -> fetchAndApplyMatch(userId, reqUrl, seqForReq, onSnapped));
        }
    }

    /** Clears trails whose users have been stationary for >= 3 minutes. Returns true if any cleared. */
    boolean pruneExpired(long nowMs) {
        boolean changed = false;
        synchronized (this) {
            for (TrailState st : states.values()) {
                if (!st.raw.isEmpty() && st.lastMoveAtMs > 0L && (nowMs - st.lastMoveAtMs) >= EXPIRY_MS) {
                    st.reset();
                    changed = true;
                }
            }
        }
        return changed;
    }

    /** Returns 1.0 when active, smoothly fading 1.0 -> 0.0 during the final 15s before expiry. */
    float alphaFactor(String userId, long nowMs) {
        synchronized (this) {
            TrailState st = states.get(userId);
            if (st == null || st.raw.isEmpty() || st.lastMoveAtMs <= 0L) return 0f;
            long idleMs = nowMs - st.lastMoveAtMs;
            if (idleMs >= EXPIRY_MS) return 0f;
            long fadeStart = EXPIRY_MS - FADE_WINDOW_MS;
            if (idleMs <= fadeStart) return 1f;
            return Math.max(0f, Math.min(1f, (EXPIRY_MS - idleMs) / (float) FADE_WINDOW_MS));
        }
    }

    /** Returns true if any user is currently in the 15s fade window before clearing. */
    boolean hasFadingTrails(long nowMs) {
        synchronized (this) {
            for (TrailState st : states.values()) {
                if (st.raw.isEmpty() || st.lastMoveAtMs <= 0L) continue;
                long idleMs = nowMs - st.lastMoveAtMs;
                if (idleMs >= (EXPIRY_MS - FADE_WINDOW_MS) && idleMs < EXPIRY_MS) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Returns road-snapped polyline points plus any newer raw GPS points and the animated pin head
     * so the route stays glued to the live marker between road-match refreshes.
     */
    List<double[]> getDisplayPoints(String userId, double liveLat, double liveLng,
                                    boolean hasLivePin, long nowMs) {
        List<double[]> out = new ArrayList<>();
        synchronized (this) {
            TrailState st = states.get(userId);
            if (st == null || st.raw.isEmpty()) return out;
            if (st.lastMoveAtMs > 0L && (nowMs - st.lastMoveAtMs) >= EXPIRY_MS) {
                st.reset();
                return out;
            }
            if (st.snapped.size() >= 2) {
                out.addAll(st.snapped);
                for (RawPoint p : st.raw) {
                    if (p.seq > st.matchedSeq) {
                        appendIfNear(out, p.lat, p.lng);
                    }
                }
            } else {
                for (RawPoint p : st.raw) {
                    out.add(new double[]{p.lat, p.lng});
                }
            }
        }
        if (hasLivePin && isValidCoord(liveLat, liveLng) && !out.isEmpty()) {
            appendIfNear(out, liveLat, liveLng);
        }
        return out.size() >= 2 ? out : Collections.emptyList();
    }

    private static void appendIfNear(List<double[]> out, double lat, double lng) {
        if (out.isEmpty()) {
            out.add(new double[]{lat, lng});
            return;
        }
        double[] prev = out.get(out.size() - 1);
        double d = FriendLocation.distanceKm(prev[0], prev[1], lat, lng);
        if (d > 0.0008 && d <= LIVE_TAIL_MAX_GAP_KM) {
            out.add(new double[]{lat, lng});
        }
    }

    private void fetchAndApplyMatch(String userId, String reqUrl, long targetSeq, Runnable onSnapped) {
        List<double[]> matched = Collections.emptyList();
        boolean ok = false;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(reqUrl).openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4500);
            conn.setRequestProperty("User-Agent", "CleanYourTV-FriendGlobe/1.0");
            if (conn.getResponseCode() == 200) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
                byte[] buf = new byte[4096];
                try (InputStream in = conn.getInputStream()) {
                    for (int n; (n = in.read(buf)) != -1; ) baos.write(buf, 0, n);
                }
                String body = new String(baos.toByteArray(), "UTF-8");
                matched = parseOsrmMatchCoordinates(body);
                ok = matched.size() >= 2;
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }

        boolean notify = false;
        synchronized (this) {
            TrailState st = states.get(userId);
            if (st != null) {
                st.inFlight = false;
                if (ok && !closed && !st.raw.isEmpty() && targetSeq >= st.matchedSeq) {
                    st.snapped = matched;
                    st.matchedSeq = targetSeq;
                    st.backoffUntilMs = 0L;
                    notify = true;
                } else if (!ok) {
                    st.backoffUntilMs = System.currentTimeMillis() + MATCH_RETRY_BACKOFF_MS;
                }
            }
        }
        if (notify && onSnapped != null && !closed) {
            onSnapped.run();
        }
    }

    void release() {
        closed = true;
        if (executor != null) {
            executor.shutdownNow();
        }
        synchronized (this) {
            states.clear();
        }
    }

    /** Builds the public OSRM Match API URL with clamped GPS radiuses for accurate street snapping. */
    static String buildOsrmMatchUrl(List<RawPoint> points) {
        StringBuilder coords = new StringBuilder();
        StringBuilder radiuses = new StringBuilder();
        for (int i = 0; i < points.size(); i++) {
            RawPoint p = points.get(i);
            if (i > 0) {
                coords.append(';');
                radiuses.append(';');
            }
            coords.append(String.format(Locale.US, "%.6f,%.6f", p.lng, p.lat));
            int r = (p.accuracyM > 0.0 && !Double.isNaN(p.accuracyM) && !Double.isInfinite(p.accuracyM))
                    ? (int) Math.round(Math.max(15.0, Math.min(35.0, p.accuracyM)))
                    : 25;
            radiuses.append(r);
        }
        return OSRM_BASE + coords
                + "?overview=full&geometries=geojson&gaps=ignore&radiuses=" + radiuses;
    }

    /**
     * Parses GeoJSON {@code [lon, lat]} coordinates from all {@code matchings[*].geometry.coordinates}
     * inside an OSRM Match response into {@code [lat, lng]} pairs. Zero external JSON dependency so
     * unit tests run cleanly on plain JVM.
     */
    static List<double[]> parseOsrmMatchCoordinates(String json) {
        if (json == null || json.isEmpty()) return Collections.emptyList();
        if (!json.contains("\"code\":\"Ok\"") && !json.contains("\"code\": \"Ok\"")) {
            return Collections.emptyList();
        }
        int matchingsIdx = json.indexOf("\"matchings\"");
        if (matchingsIdx < 0) return Collections.emptyList();
        int matchingsEnd = json.indexOf("\"tracepoints\"", matchingsIdx);
        if (matchingsEnd < 0) matchingsEnd = json.length();

        List<double[]> out = new ArrayList<>();
        int searchFrom = matchingsIdx;
        while (searchFrom < matchingsEnd) {
            int coordKey = json.indexOf("\"coordinates\"", searchFrom);
            if (coordKey < 0 || coordKey >= matchingsEnd) break;
            int outerStart = json.indexOf('[', coordKey + 13);
            if (outerStart < 0 || outerStart >= matchingsEnd) break;

            // Only accept geometry LineString arrays ("[[lon,lat],...]").
            int firstNonWs = outerStart + 1;
            while (firstNonWs < matchingsEnd && Character.isWhitespace(json.charAt(firstNonWs))) {
                firstNonWs++;
            }
            if (firstNonWs >= matchingsEnd || json.charAt(firstNonWs) != '[') {
                searchFrom = outerStart + 1;
                continue;
            }

            int pos = firstNonWs;
            while (pos < matchingsEnd) {
                char ch = json.charAt(pos);
                if (ch == ']') break; // end of outer coordinates array
                if (ch != '[') {
                    pos++;
                    continue;
                }
                int pairEnd = json.indexOf(']', pos + 1);
                if (pairEnd < 0 || pairEnd >= matchingsEnd) break;
                String pair = json.substring(pos + 1, pairEnd);
                int comma = pair.indexOf(',');
                if (comma > 0) {
                    try {
                        double lon = Double.parseDouble(pair.substring(0, comma).trim());
                        double lat = Double.parseDouble(pair.substring(comma + 1).trim());
                        if (isValidCoord(lat, lon)) {
                            if (out.isEmpty() || FriendLocation.distanceKm(
                                    out.get(out.size() - 1)[0], out.get(out.size() - 1)[1], lat, lon) > 0.0005) {
                                out.add(new double[]{lat, lon});
                            }
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
                pos = pairEnd + 1;
            }
            searchFrom = Math.min(matchingsEnd, pos + 1);
        }
        return out;
    }

    private static boolean isValidCoord(double lat, double lng) {
        return !Double.isNaN(lat) && !Double.isNaN(lng)
                && !Double.isInfinite(lat) && !Double.isInfinite(lng)
                && lat >= -90.0 && lat <= 90.0
                && lng >= -180.0 && lng <= 180.0;
    }
}
