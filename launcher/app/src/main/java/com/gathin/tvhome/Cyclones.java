package com.gathin.tvhome;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Active tropical cyclones from GDACS (UN/EU Global Disaster Alert, JTWC tracks, public API): name, wind, the
 * track so far and forecast, and the uncertainty cone, for the storms inside a map's area. The last answer is
 * kept in preferences so the map still shows the storm offline. fetch() blocks.
 */
final class Cyclones {

    /** One position on a storm's track. */
    static final class Point {
        double lat, lon;
        long utc;
        /** Strength on the segment that ends here: TD, TS or HU (as GDACS labels its track lines). */
        String category = "";
        boolean forecast;
        /** The wind here from the timeline, km/h; 0 when not known. */
        int windKmh;
    }

    static final class Storm {
        String name = "";
        int windKmh;
        String alert = "";
        double lat, lon;
        final List<Point> track = new ArrayList<>();
        /** The uncertainty cone as {lon, lat} pairs, or empty. */
        final List<double[]> cone = new ArrayList<>();
    }

    private static final String TAG = "TvHome.Cyclones";
    private static final String LIST = "https://www.gdacs.org/gdacsapi/api/events/geteventlist/SEARCH?eventlist=TC";
    private static final String PREFS = "cyclones";

    private Cyclones() {
    }

    /** The storms from the last good fetch. */
    static List<Storm> cached(Context context, long now) {
        List<Storm> out = new ArrayList<>();
        try {
            JSONArray all = new JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("json", "[]"));
            for (int i = 0; i < all.length(); i++) out.add(parse(all.getJSONObject(i).getJSONObject("event"),
                    all.getJSONObject(i).getJSONObject("geometry"), all.getJSONObject(i).optJSONArray("winds"), now));
        } catch (Exception e) {
            out.clear();
        }
        return out;
    }

    /** Fetches the current storms inside lon0..lon1, lat0..lat1. Null when GDACS could not be reached. */
    static List<Storm> fetch(Context context, double lon0, double lon1, double lat0, double lat1) {
        try {
            JSONArray events = new JSONObject(get(LIST)).getJSONArray("features");
            JSONArray keep = new JSONArray();
            List<Storm> out = new ArrayList<>();
            long now = System.currentTimeMillis();
            for (int i = 0; i < events.length(); i++) {
                JSONObject ev = events.getJSONObject(i);
                JSONObject p = ev.getJSONObject("properties");
                if (!"true".equals(p.optString("iscurrent"))) continue;
                JSONArray at = ev.getJSONObject("geometry").getJSONArray("coordinates");
                double lon = at.getDouble(0), lat = at.getDouble(1);
                // A few degrees of margin: a storm just outside still has its track crossing the map.
                if (lon < lon0 - 5 || lon > lon1 + 5 || lat < lat0 - 5 || lat > lat1 + 5) continue;
                String url = p.getJSONObject("url").getString("geometry");
                JSONObject geometry = new JSONObject(get(url));
                JSONArray winds = winds(p);
                out.add(parse(ev, geometry, winds, now));
                keep.put(new JSONObject().put("event", ev).put("geometry", geometry).put("winds", winds));
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("json", keep.toString()).apply();
            return out;
        } catch (Exception e) {
            Log.w(TAG, "cyclone fetch failed", e);
            return null;
        }
    }

    /**
     * Where the storm is at this instant: between the two track points around it (the last advisory and the first
     * forecast), so the symbol keeps up with the clouds instead of staying where the last advisory put it hours ago.
     * The event's own position when the track does not cover the instant.
     */
    static double[] positionAt(Storm s, long utc) {
        Point before = null, after = null;
        for (Point p : s.track) {
            if (p.utc <= 0) continue;
            if (p.utc <= utc && (before == null || p.utc > before.utc)) before = p;
            if (p.utc > utc && (after == null || p.utc < after.utc)) after = p;
        }
        if (before != null && after != null) {
            double t = (utc - before.utc) / (double) (after.utc - before.utc);
            return new double[]{before.lat + (after.lat - before.lat) * t, before.lon + (after.lon - before.lon) * t};
        }
        if (before != null && utc - before.utc < 12 * 3_600_000L) return new double[]{before.lat, before.lon};
        return new double[]{s.lat, s.lon};
    }

    /**
     * The storm's wind at each advisory and forecast point, [[utc ms, km/h], ...] oldest first, from the event's
     * timeline (GDACS gives it in m/s). Empty when it cannot be had; the event's own figure is then used.
     */
    private static JSONArray winds(JSONObject props) {
        JSONArray out = new JSONArray();
        try {
            JSONObject details = new JSONObject(get(props.getJSONObject("url").getString("details")));
            JSONObject dp = details.has("properties") ? details.getJSONObject("properties") : details;
            String timeline = dp.getJSONArray("impacts").getJSONObject(0).getJSONObject("resource").getString("timeline");
            JSONArray items = new JSONObject(get(timeline)).getJSONObject("channel").getJSONArray("item");
            SimpleDateFormat f = new SimpleDateFormat("dd MMM yyyy HH:mm", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            List<long[]> rows = new ArrayList<>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.getJSONObject(i);
                long utc = f.parse(it.getString("advisory_datetime")).getTime();
                long kmh = Math.round(it.getDouble("wind_speed") * 3.6);
                rows.add(new long[]{utc, kmh});
            }
            rows.sort((a, b) -> Long.compare(a[0], b[0]));
            for (long[] r : rows) out.put(new JSONArray().put(r[0]).put(r[1]));
        } catch (Exception e) {
            Log.w(TAG, "cyclone timeline failed", e);
        }
        return out;
    }

    /** The wind at this instant, between the timeline's points around it; the nearest end outside them. */
    private static int windAt(JSONArray winds, long utc) throws Exception {
        long prevT = 0, prevW = -1;
        for (int i = 0; i < winds.length(); i++) {
            long t = winds.getJSONArray(i).getLong(0), w = winds.getJSONArray(i).getLong(1);
            if (t >= utc) {
                if (prevW < 0) return (int) w;
                return (int) Math.round(prevW + (w - prevW) * (utc - prevT) / (double) (t - prevT));
            }
            prevT = t;
            prevW = w;
        }
        return (int) prevW;
    }

    private static Storm parse(JSONObject event, JSONObject geometry, JSONArray winds, long now) throws Exception {
        Storm s = new Storm();
        JSONObject p = event.getJSONObject("properties");
        String name = p.optString("eventname", p.optString("name"));
        int dash = name.lastIndexOf('-');
        s.name = dash > 0 ? name.substring(0, dash) : name;
        s.alert = p.optString("alertlevel");
        JSONObject sev = p.optJSONObject("severitydata");
        // The severity is the strongest the storm has been, not how strong it is now: the timeline says that.
        s.windKmh = winds != null && winds.length() > 0 ? windAt(winds, now)
                : sev != null ? (int) Math.round(sev.optDouble("severity", 0)) : 0;
        JSONArray at = event.getJSONObject("geometry").getJSONArray("coordinates");
        s.lon = at.getDouble(0);
        s.lat = at.getDouble(1);
        JSONArray features = geometry.getJSONArray("features");
        List<double[]> lines = new ArrayList<>();
        List<String> lineCats = new ArrayList<>();
        for (int i = 0; i < features.length(); i++) {
            JSONObject f = features.getJSONObject(i);
            JSONObject fp = f.getJSONObject("properties");
            String cls = fp.optString("Class");
            JSONObject g = f.getJSONObject("geometry");
            if (cls.startsWith("Point_Polygon_Point")) {
                // Each track point is a tiny circle labelled "dd/MM HH:mm UTC": its centre is the position.
                JSONArray ring = g.getJSONArray("coordinates").getJSONArray(0);
                double sx = 0, sy = 0;
                for (int k = 0; k < ring.length(); k++) {
                    sx += ring.getJSONArray(k).getDouble(0);
                    sy += ring.getJSONArray(k).getDouble(1);
                }
                Point pt = new Point();
                pt.lon = sx / ring.length();
                pt.lat = sy / ring.length();
                pt.utc = parseLabel(fp.optString("polygonlabel"), now);
                pt.forecast = pt.utc > now;
                s.track.add(pt);
            } else if (cls.startsWith("Line_Line")) {
                JSONArray c = g.getJSONArray("coordinates");
                lines.add(new double[]{c.getJSONArray(1).getDouble(0), c.getJSONArray(1).getDouble(1)});
                lineCats.add(fp.optString("polygonlabel"));
            } else if (cls.equals("Poly_Cones")) {
                JSONArray ring = g.getJSONArray("coordinates").getJSONArray(0);
                for (int k = 0; k < ring.length(); k += 3) {
                    s.cone.add(new double[]{ring.getJSONArray(k).getDouble(0), ring.getJSONArray(k).getDouble(1)});
                }
            }
        }
        s.track.sort((a, b) -> Long.compare(a.utc, b.utc));
        if (winds != null && winds.length() > 0) {
            for (Point pt : s.track) if (pt.utc > 0) pt.windKmh = windAt(winds, pt.utc);
        }
        // A line's category belongs to the point it ends at.
        for (Point pt : s.track) {
            for (int k = 0; k < lines.size(); k++) {
                if (Math.abs(lines.get(k)[0] - pt.lon) < 0.05 && Math.abs(lines.get(k)[1] - pt.lat) < 0.05) {
                    pt.category = lineCats.get(k);
                }
            }
        }
        return s;
    }

    /** "02/11 06:00 UTC" → epoch ms, in the year that puts it nearest to now. */
    private static long parseLabel(String label, long now) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("dd/MM HH:mm", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            c.setTime(f.parse(label.replace(" UTC", "").trim()));
            Calendar ref = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            ref.setTimeInMillis(now);
            long best = 0;
            for (int y = ref.get(Calendar.YEAR) - 1; y <= ref.get(Calendar.YEAR) + 1; y++) {
                c.set(Calendar.YEAR, y);
                if (best == 0 || Math.abs(c.getTimeInMillis() - now) < Math.abs(best - now)) best = c.getTimeInMillis();
            }
            return best;
        } catch (Exception e) {
            return 0;
        }
    }

    private static String get(String url) throws Exception {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        try {
            http.setConnectTimeout(20000);
            http.setReadTimeout(30000);
            if (http.getResponseCode() != 200) throw new java.io.IOException("HTTP " + http.getResponseCode());
            try (InputStream in = http.getInputStream()) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] chunk = new byte[16384];
                int n;
                while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
                return buf.toString("UTF-8");
            }
        } finally {
            http.disconnect();
        }
    }
}
