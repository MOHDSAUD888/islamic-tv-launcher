package com.gathin.tvhome;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The masjids round the TV for the masjid board, nearest first: from OpenStreetMap (the Overpass API), which needs no
 * key and works wherever the TV is, or from Google Maps (the Places API's Nearby Search) when home.xml has a key; with
 * masjids written in by hand in home.xml beside them. Fetched once and kept in a file, then asked again only when the
 * list is a month old, the TV has moved a kilometre or the source has changed. Distances are
 * worked out on the TV from where it is (here()), as the crow flies. Main thread only, but for the fetch.
 */
final class NearbyMasjids {

    private static final String TAG = "NearbyMasjids", FILE = "nearby_masjids_v3.json";
    static final int SHOW = 10;
    private static final int RADIUS = 5000, KEEP = 60;
    private static final long MONTH = 30L * 24 * 3_600_000L, RETRY = 3_600_000L, FIRST_RETRY = 5 * 60_000L;
    private static final String SEARCH = "https://places.googleapis.com/v1/places:searchNearby";
    private static final String[] OVERPASS = {
            "https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter"};
    /** Maps files some shrines, graves, imambaras and madrasas as mosques too; this is masjids. */
    private static final Pattern NOT_A_MASJID = Pattern.compile("(?i)dargah|darga\\b|mazar|mazaar|maqbara|makbara|"
            + "tomb|shrine|imambara|imambada|imambargah|karbal|kabristan|qabristan|graveyard|madrasa|madarsa");

    /** One line of the board: a name and how far it is. */
    static final class Masjid {
        final String name;
        final float metres;

        Masjid(String name, float metres) {
            this.name = name;
            this.metres = metres;
        }
    }

    private static final class Place {
        final String name;
        final double lat, lon;

        Place(String name, double lat, double lon) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
        }
    }

    private static List<Place> places, own;
    /** Where the list in places came from: "osm" or "google". */
    private static String source;
    private static double[] centre;
    private static long fetchedAt, failedAt;
    private static boolean loaded, busy;

    private NearbyMasjids() {
    }

    static boolean busy() {
        return busy;
    }

    /**
     * The nearest SHOW masjids, nearest first, or null while there is no list yet. Starts a fetch when one is due;
     * changed runs on the main thread when it ends, list or not.
     */
    static List<Masjid> nearest(Context ctx, Runnable changed) {
        Context app = ctx.getApplicationContext();
        if (!loaded) {
            loaded = true;
            load(app);
        }
        double[] here = here(app);
        boolean due = places == null || Math.abs(System.currentTimeMillis() - fetchedAt) > MONTH
                || metres(here[0], here[1], centre[0], centre[1]) > 1000;
        String key = key(app);
        due |= places != null && !from(key).equals(source);   // a key added or taken away
        if (due && !busy && (failedAt == 0 || SystemClock.elapsedRealtime() - failedAt > (places == null ? FIRST_RETRY : RETRY))) {
            fetch(app, key, here, changed);
        }
        List<Place> own = own(app);
        if (places == null && own.isEmpty()) return null;
        List<Masjid> out = new ArrayList<>();
        for (Place p : own) out.add(new Masjid(p.name, metres(here[0], here[1], p.lat, p.lon)));
        if (places != null) {
            for (Place p : places) {   // the map's copy of one of them, under another name or none, is left out
                boolean same = false;
                for (Place q : own) same |= metres(q.lat, q.lon, p.lat, p.lon) < 100;
                if (!same) out.add(new Masjid(p.name, metres(here[0], here[1], p.lat, p.lon)));
            }
        }
        Collections.sort(out, (a, b) -> Float.compare(a.metres, b.metres));
        return out.size() > SHOW ? out.subList(0, SHOW) : out;
    }

    /** "350 m", "1.2 km", "12 km". */
    static String distance(float metres) {
        if (metres < 1000) return Math.max(10, Math.round(metres / 10) * 10) + " m";
        if (metres < 10_000) return String.format(Locale.US, "%.1f km", metres / 1000);
        return Math.round(metres / 1000) + " km";
    }

    static void invalidate() {
        places = null;
        fetchedAt = 0;
        failedAt = 0;
    }

    /**
     * Where the TV is: a city chosen in Islamic settings, else home_latitude and home_longitude from
     * res/values/home.xml, else config.xml's latitude and longitude.
     */
    static double[] here(Context ctx) {
        if (Salah.hasCustomLocation(ctx)) return new double[]{Salah.lat(ctx), Salah.lon(ctx)};
        double[] home = pair(ctx, "home_latitude", "home_longitude");
        if (home != null) return home;
        double[] city = pair(ctx, "latitude", "longitude");
        return city != null ? city : new double[]{21.42, 39.83};
    }

    /**
     * Masjids written in by hand, for the ones OpenStreetMap lacks: home_masjids in res/values/home.xml, each
     * "Name | latitude, longitude" as Google Maps copies a dropped pin. Read once.
     */
    @SuppressLint("DiscouragedApi")   // by name, because home.xml is not in every checkout
    private static List<Place> own(Context ctx) {
        if (own != null) return own;
        own = new ArrayList<>();
        int id = ctx.getResources().getIdentifier("home_masjids", "array", ctx.getPackageName());
        if (id == 0) return own;
        for (String line : ctx.getResources().getStringArray(id)) {
            String[] part = line.split("\\|");
            String[] at = part.length == 2 ? part[1].split(",") : new String[0];
            try {
                own.add(new Place(part[0].trim(), Double.parseDouble(at[0].trim()), Double.parseDouble(at[1].trim())));
            } catch (RuntimeException e) {
                Log.w(TAG, "home_masjids: not \"Name | lat, lon\": " + line);
            }
        }
        return own;
    }

    /** Two numbers from string resources found by name, or null when either is missing or not a number. */
    @SuppressLint("DiscouragedApi")   // by name, because home.xml is not in every checkout
    private static double[] pair(Context ctx, String lat, String lon) {
        int a = ctx.getResources().getIdentifier(lat, "string", ctx.getPackageName());
        int b = ctx.getResources().getIdentifier(lon, "string", ctx.getPackageName());
        if (a == 0 || b == 0) return null;
        try {
            return new double[]{Double.parseDouble(ctx.getString(a)), Double.parseDouble(ctx.getString(b))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The Google Maps API key, google_maps_key in home.xml, or null when there is none. */
    @SuppressLint("DiscouragedApi")   // by name, because home.xml is not in every checkout
    static String key(Context ctx) {
        int id = ctx.getResources().getIdentifier("google_maps_key", "string", ctx.getPackageName());
        String key = id == 0 ? "" : ctx.getString(id).trim();
        return key.isEmpty() ? null : key;
    }

    private static void fetch(Context app, String key, double[] at, Runnable changed) {
        busy = true;
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            List<Place> got = null;
            if (key != null) {
                try {
                    got = parseGoogle(postGoogle(key, at));
                } catch (Exception e) {
                    Log.w(TAG, "Google Places: " + e);
                }
            } else {
                String query = String.format(Locale.US, "[out:json][timeout:25];"
                        + "nwr[\"amenity\"=\"place_of_worship\"][\"religion\"=\"muslim\"](around:%d,%.5f,%.5f);"
                        + "out center tags;", RADIUS, at[0], at[1]);
                // A busy server answers 502, 429 or 504 at once: each is asked twice, ten seconds apart.
                for (int k = 0; got == null && k < OVERPASS.length * 2; k++) {
                    String server = OVERPASS[k / 2];
                    try {
                        got = parseOsm(postOsm(server, query), at);
                    } catch (Exception e) {
                        Log.w(TAG, server + ": " + e);
                        if (k % 2 == 1 || !String.valueOf(e.getMessage()).matches("HTTP (502|429|504)")) k |= 1;
                        else SystemClock.sleep(10_000);
                    }
                }
            }
            long now = System.currentTimeMillis();
            String from = from(key);
            if (got != null) save(app, got, at, now, from);
            List<Place> result = got;
            main.post(() -> {
                busy = false;
                if (result == null) {
                    failedAt = SystemClock.elapsedRealtime();
                } else {
                    places = result;
                    source = from;
                    centre = at;
                    fetchedAt = now;
                    failedAt = 0;
                    Log.i(TAG, result.size() + " masjids from " + from);
                }
                if (changed != null) changed.run();
            });
        }, TAG).start();
    }

    /** Google's mosques, nearest first as it ranks them, without the shrines and the like it files with them. */
    private static List<Place> parseGoogle(String json) throws Exception {
        JSONArray all = new JSONObject(json).optJSONArray("places");
        List<Place> out = new ArrayList<>();
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject e = all.getJSONObject(i);
            JSONObject name = e.optJSONObject("displayName"), at = e.optJSONObject("location");
            if (at == null) continue;
            String n = name == null ? "" : name.optString("text", "").trim();
            if (NOT_A_MASJID.matcher(n).find()) continue;
            out.add(new Place(n.isEmpty() ? "Masjid" : n, at.getDouble("latitude"), at.getDouble("longitude")));
        }
        return out;
    }

    /** One Nearby Search: up to 20 mosques within RADIUS, by distance; names and places only, the cheapest fields. */
    private static String postGoogle(String key, double[] at) throws Exception {
        String body = String.format(Locale.US, "{\"includedTypes\":[\"mosque\"],\"maxResultCount\":20,"
                + "\"rankPreference\":\"DISTANCE\",\"languageCode\":\"en\",\"locationRestriction\":{\"circle\":"
                + "{\"center\":{\"latitude\":%.6f,\"longitude\":%.6f},\"radius\":%d.0}}}", at[0], at[1], RADIUS);
        HttpURLConnection http = (HttpURLConnection) new URL(SEARCH).openConnection();
        try {
            http.setConnectTimeout(15000);
            http.setReadTimeout(30000);
            http.setDoOutput(true);
            http.setRequestProperty("Content-Type", "application/json");
            http.setRequestProperty("X-Goog-Api-Key", key);
            http.setRequestProperty("X-Goog-FieldMask", "places.displayName,places.location");
            try (OutputStream o = http.getOutputStream()) {
                o.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = http.getResponseCode();
            if (code != 200) {
                String why = "";
                try (InputStream err = http.getErrorStream()) {
                    if (err != null) why = read(err);
                } catch (java.io.IOException ignored) {
                }
                throw new java.io.IOException("HTTP " + code + " " + why.replaceAll("\s+", " "));
            }
            try (InputStream in = http.getInputStream()) {
                return read(in);
            }
        } finally {
            http.disconnect();
        }
    }

    /** "google" with a key, else "osm". */
    private static String from(String key) {
        return key != null ? "google" : "osm";
    }

    /** OpenStreetMap's named masjids nearest first, the first KEEP of them, and unnamed ones only to make up SHOW. */
    private static List<Place> parseOsm(String json, double[] at) throws Exception {
        JSONArray all = new JSONObject(json).getJSONArray("elements");
        List<Place> named = new ArrayList<>(), unnamed = new ArrayList<>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject e = all.getJSONObject(i);
            JSONObject c = e.has("center") ? e.getJSONObject("center") : e;
            if (!c.has("lat")) continue;
            JSONObject tags = e.optJSONObject("tags");
            String name = tags == null ? "" : tags.optString("name:en", tags.optString("name", "")).trim();
            if (NOT_A_MASJID.matcher(name).find()) continue;
            (name.isEmpty() ? unnamed : named).add(new Place(name.isEmpty() ? "Unnamed masjid" : name,
                    c.getDouble("lat"), c.getDouble("lon")));
        }
        Collections.sort(named, (a, b) -> Float.compare(metres(at[0], at[1], a.lat, a.lon),
                metres(at[0], at[1], b.lat, b.lon)));
        Collections.sort(unnamed, (a, b) -> Float.compare(metres(at[0], at[1], a.lat, a.lon),
                metres(at[0], at[1], b.lat, b.lon)));
        List<Place> out = new ArrayList<>();
        for (Place p : named) {   // a masjid mapped twice, as a point and as its building, is one line
            boolean twice = false;
            for (Place q : out) twice |= q.name.equals(p.name) && metres(q.lat, q.lon, p.lat, p.lon) < 150;
            if (!twice) out.add(p);
            if (out.size() == KEEP) break;
        }
        for (int i = 0; out.size() < SHOW && i < unnamed.size(); i++) out.add(unnamed.get(i));
        return out;
    }

    private static String postOsm(String server, String query) throws Exception {
        HttpURLConnection http = (HttpURLConnection) new URL(server).openConnection();
        try {
            http.setConnectTimeout(15000);
            http.setReadTimeout(60000);   // the main server can take 40 s
            http.setDoOutput(true);
            http.setRequestProperty("User-Agent", "IslamicTVLauncher/1.0 (Android TV)");
            http.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream o = http.getOutputStream()) {
                o.write(("data=" + URLEncoder.encode(query, "UTF-8")).getBytes(StandardCharsets.UTF_8));
            }
            if (http.getResponseCode() != 200) throw new java.io.IOException("HTTP " + http.getResponseCode());
            try (InputStream in = http.getInputStream()) {
                return read(in);
            }
        } finally {
            http.disconnect();
        }
    }

    private static String read(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        int n;
        while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
        return buf.toString("UTF-8");
    }

    private static void load(Context app) {
        File f = new File(app.getFilesDir(), FILE);
        if (!f.exists()) return;
        try (InputStream in = new FileInputStream(f)) {
            JSONObject o = new JSONObject(read(in));
            JSONArray list = o.getJSONArray("places");
            List<Place> got = new ArrayList<>();
            for (int i = 0; i < list.length(); i++) {
                JSONArray p = list.getJSONArray(i);
                got.add(new Place(p.getString(0), p.getDouble(1), p.getDouble(2)));
            }
            centre = new double[]{o.getDouble("lat"), o.getDouble("lon")};
            fetchedAt = o.getLong("at");
            source = o.optString("from", "osm");
            places = got;
        } catch (Exception e) {
            Log.w(TAG, "load: " + e);
        }
    }

    private static void save(Context app, List<Place> list, double[] at, long now, String from) {
        try {
            JSONArray a = new JSONArray();
            for (Place p : list) a.put(new JSONArray().put(p.name).put(p.lat).put(p.lon));
            JSONObject o = new JSONObject().put("lat", at[0]).put("lon", at[1]).put("at", now).put("from", from).put("places", a);
            File f = new File(app.getFilesDir(), FILE), tmp = new File(app.getFilesDir(), FILE + ".tmp");
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write(o.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) Log.w(TAG, "save: rename failed");
        } catch (Exception e) {
            Log.w(TAG, "save: " + e);
        }
    }

    /** Great-circle distance in metres. */
    private static float metres(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2), dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return (float) (6_371_000 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a)));
    }
}
