package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * A live satellite map of the region around India, Zoom Earth style.
 *
 * Layers, bottom to top: NASA's Blue Marble and VIIRS city lights for this exact region (assets/satellite, from
 * GIBS); Meteosat-IODC's real-colour picture by day and its 10.8 µm infrared clouds by night (EUMETSAT public
 * WMS, every 15 minutes, fetched at twice the screen size for a sharper picture); a soft day/night shadow from the
 * real sun with a wide twilight; India's Survey of India border, its states and the neighbours from Natural
 * Earth's India view (assets/satellite/borders.png, made on the PC); then city names and the home marker.
 * The downloads are cached, so the last picture still shows offline. fetch() and compose() block.
 */
final class SatelliteMap {

    /** 16:9 in degrees, zoomed so all of India fits top to bottom, Kashmir to Kanyakumari and Indira Point. */
    static final double LON0 = 52, LON1 = 112, LAT0 = 5, LAT1 = 38.75;
    /** The area the base maps in assets/satellite were made for; the map's area is cut out of them. */
    private static final double ASSET_LON0 = 26, ASSET_LON1 = 126, ASSET_LAT0 = -11.25, ASSET_LAT1 = 45;
    /** The satellite layers are fetched this many times larger than the screen, then scaled down when decoded. */
    private static final int OVERSAMPLE = 2;
    /** Meteosat-IODC takes a picture every 15 minutes. */
    private static final long SLOT_MS = 15 * 60_000L;

    private static final String TAG = "TvHome.Satellite";
    private static final String WMS = "https://view.eumetsat.int/geoserver/wms?service=WMS&version=1.1.1"
            + "&request=GetMap&srs=EPSG:4326&styles=&bbox=%s,%s,%s,%s&width=%d&height=%d&layers=%s&format=image/jpeg";

    /** Places named on the map, with their {lat, lon}. */
    static final String[] CITIES = {"New Delhi", "Mumbai", "Kolkata", "Chennai", "Bengaluru", "Hyderabad",
            "Ahmedabad", "Jaipur", "Patna", "Karachi", "Lahore", "Dhaka", "Kathmandu", "Colombo", "Dubai", "Muscat",
            "Kabul", "Bangkok", "Yangon", "Srinagar", "Bhopal", "Guwahati", "Thiruvananthapuram"};
    static final double[][] COORDS = {{28.61, 77.21}, {19.08, 72.88}, {22.57, 88.36}, {13.08, 80.27},
            {12.97, 77.59}, {17.39, 78.49}, {23.02, 72.57}, {26.91, 75.79}, {25.59, 85.14}, {24.86, 67.01},
            {31.55, 74.34}, {23.81, 90.41}, {27.72, 85.32}, {6.93, 79.86}, {25.20, 55.27}, {23.59, 58.41},
            {34.56, 69.21}, {13.76, 100.50}, {16.87, 96.20}, {34.08, 74.80}, {23.26, 77.41}, {26.14, 91.74},
            {8.52, 76.94}};
    /** Names that go on the left of their dot, so close neighbours do not overlap. */
    static final String[] LEFT = {"Bengaluru", "Ahmedabad", "Lahore"};

    /** How many 15-minute pictures the animation loops through: the last three hours. */
    static final int FRAMES = 12;

    private final Context context;
    private final File dir;
    private final int width, height;

    SatelliteMap(Context context, int width, int height) {
        this.context = context.getApplicationContext();
        this.width = width;
        this.height = height;
        dir = new File(context.getCacheDir(), "satellite_india");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        // Pictures cached for the earlier, wider area would draw stretched; drop them.
        deleteDir(new File(context.getCacheDir(), "satellite"));
    }

    static void deleteDir(File old) {
        File[] files = old.listFiles();
        if (files == null) return;
        //noinspection ResultOfMethodCallIgnored
        for (File f : files) f.delete();
        //noinspection ResultOfMethodCallIgnored
        old.delete();
    }

    /**
     * The slots the animation should hold now, newest first. The newest picture is often still being made and
     * comes back with black blocks, so the loop ends half an hour ago.
     */
    static long[] wanted(long now) {
        long newest = (now - 30 * 60_000L) / SLOT_MS * SLOT_MS;
        long[] out = new long[FRAMES];
        for (int i = 0; i < FRAMES; i++) out[i] = newest - i * SLOT_MS;
        return out;
    }

    /** Whether this slot's real-colour picture is cached complete. */
    boolean have(long slot) {
        return new File(dir, "nat" + slot + "_11.jpg").exists();
    }

    /**
     * Fetches one slot: the real-colour picture (false if it fails or has holes, to be tried again next time) and
     * the infrared clouds for the night side, which may be missing without failing the slot. Each layer comes as a
     * 2x2 grid of screen-sized tiles, twice the screen in all, since the server often leaves blocks black in one
     * large picture.
     */
    boolean fetch(long slot) {
        if (!tiles("msg_iodc:rgb_naturalenhncd", "nat" + slot, slot, true)) return false;
        tiles("msg_iodc:ir108", "ir" + slot, slot, false);
        return true;
    }

    /** Deletes the cached pictures of every slot not in keep. */
    void prune(long[] keep) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            boolean kept = false;
            for (long slot : keep) kept |= f.getName().startsWith("nat" + slot) || f.getName().startsWith("ir" + slot);
            //noinspection ResultOfMethodCallIgnored
            if (!kept) f.delete();
        }
    }

    /**
     * Fetches one layer for one time slot as its 2x2 tiles into new files, and only when every tile came and the
     * whole has no holes inside the satellite's view do they replace the cached ones. A real-colour layer is only
     * checked where the sun is up, since it is rightly black at night.
     */
    private boolean tiles(String layer, String name, long slot, boolean daylightOnly) {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:00'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
        String time = iso.format(new Date(slot));
        double lonStep = (LON1 - LON0) / OVERSAMPLE, latStep = (LAT1 - LAT0) / OVERSAMPLE;
        for (int row = 0; row < OVERSAMPLE; row++) {
            for (int col = 0; col < OVERSAMPLE; col++) {
                double west = LON0 + col * lonStep, north = LAT1 - row * latStep;
                String tile = name + ".new_" + row + col + ".jpg";
                boolean ok = get(layer, time, tile, west, north - latStep, west + lonStep, north)
                        || get(layer, time, tile, west, north - latStep, west + lonStep, north);
                if (!ok) return false;
            }
        }
        int[] px = cached(name + ".new");
        if (px == null || holes(px, daylightOnly ? Earth.sunVector(slot) : null) > 0.01f) {
            Log.w(TAG, layer + " at " + time + " has holes; trying an earlier slot");
            return false;
        }
        for (int row = 0; row < OVERSAMPLE; row++) {
            for (int col = 0; col < OVERSAMPLE; col++) {
                //noinspection ResultOfMethodCallIgnored
                new File(dir, name + ".new_" + row + col + ".jpg").renameTo(new File(dir, name + "_" + row + col + ".jpg"));
            }
        }
        return true;
    }

    /**
     * The share of pixels the satellite should see (within ~75° of its point over 45.5°E) that came back black;
     * with sun given, only where the sun is more than ~6° up. 0 when there is nothing to check.
     */
    private float holes(int[] px, double[] sun) {
        int seen = 0, black = 0;
        for (int y = 0; y < height; y += 4) {
            double lat = Math.toRadians(LAT1 - (LAT1 - LAT0) * (y + 0.5) / height);
            for (int x = 0; x < width; x += 4) {
                double lon = Math.toRadians(LON0 + (LON1 - LON0) * (x + 0.5) / width);
                if (Math.cos(lat) * Math.cos(lon - Math.toRadians(45.5)) < 0.3) continue;
                if (sun != null && Math.cos(lat) * Math.cos(lon) * sun[0] + Math.cos(lat) * Math.sin(lon) * sun[1]
                        + Math.sin(lat) * sun[2] < 0.1) continue;
                seen++;
                int c = px[y * width + x];
                if (((c >> 16) & 0xFF) + ((c >> 8) & 0xFF) + (c & 0xFF) < 10) black++;
            }
        }
        return seen == 0 ? 0f : black / (float) seen;
    }

    private boolean get(String layer, String time, String name, double west, double south, double east, double north) {
        String url = String.format(Locale.US, WMS, fmt(west), fmt(south), fmt(east), fmt(north), width, height, layer)
                + "&time=" + time;
        HttpURLConnection http = null;
        File part = new File(dir, name + ".part");
        try {
            http = (HttpURLConnection) new URL(url).openConnection();
            http.setConnectTimeout(20000);
            http.setReadTimeout(90000);
            if (http.getResponseCode() != 200 || !String.valueOf(http.getContentType()).startsWith("image/")) {
                Log.w(TAG, layer + ": HTTP " + http.getResponseCode() + " " + http.getContentType());
                return false;
            }
            try (InputStream in = http.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return part.renameTo(new File(dir, name));
        } catch (Exception e) {
            Log.w(TAG, layer + " fetch failed", e);
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            return false;
        } finally {
            if (http != null) http.disconnect();
        }
    }

    private static String fmt(double v) {
        return String.format(Locale.US, "%.2f", v);
    }

    /** Longitudes over which the satellite's pictures fade out into the base map. */
    private static final float EDGE0 = 111f, EDGE1 = 119f;

    /** The base maps and borders, decoded once for every frame. */
    private int[] base, lights;
    private Bitmap borders;

    /**
     * The map for one slot: that slot's pictures under the sun of that moment, so the night side moves on through
     * the animation, with borders and names. Null when the base maps cannot be read.
     */
    Bitmap compose(long slot, double homeLat, double homeLon, String homeName) {
        if (base == null) base = asset("satellite/day.jpg");
        if (lights == null) lights = asset("satellite/night.jpg");
        if (borders == null) borders = crop(decodeAsset("satellite/borders.png", Bitmap.Config.ARGB_8888));
        if (base == null || lights == null) return null;
        long utcMillis = slot;
        int[] sat = cached("nat" + slot);
        int[] ir = cached("ir" + slot);
        double[] s = Earth.sunVector(utcMillis);
        double[] cosLon = new double[width], sinLon = new double[width];
        float[] edge = new float[width];
        for (int x = 0; x < width; x++) {
            double deg = LON0 + (LON1 - LON0) * (x + 0.5) / width;
            // The satellite's pictures stop near 120°E in a hard line; fade them out before it.
            edge[x] = 1f - smooth(EDGE0, EDGE1, (float) deg);
            double lon = Math.toRadians(deg);
            cosLon[x] = Math.cos(lon);
            sinLon[x] = Math.sin(lon);
        }
        int[] px = new int[width * height];
        for (int y = 0; y < height; y++) {
            double lat = Math.toRadians(LAT1 - (LAT1 - LAT0) * (y + 0.5) / height);
            double cl = Math.cos(lat), sl = Math.sin(lat);
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                float cos = (float) (cl * cosLon[x] * s[0] + cl * sinLon[x] * s[1] + sl * s[2]);
                px[i] = pixel(cos, base[i], lights[i], sat != null ? sat[i] : 0, ir != null ? ir[i] : 0, edge[x]);
            }
        }
        Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        frame.setPixels(px, 0, width, 0, 0, width, height);
        Canvas c = new Canvas(frame);
        if (borders != null) {
            c.drawBitmap(borders, null, new Rect(0, 0, width, height), new Paint(Paint.FILTER_BITMAP_FLAG));
        }
        labels(c, homeLat, homeLon, homeName, utcMillis);
        return frame;
    }

    /** The storms' cones, tracks and names, onto the overlay picture (so switching them off redraws no frame). */
    void drawStorms(Canvas c, java.util.List<Cyclones.Storm> storms) {
        for (Cyclones.Storm st : storms) storm(c, st);
    }

    /**
     * A storm, Zoom Earth style: the uncertainty cone, the track (solid so far, dashed ahead) with dots coloured by
     * strength, and its name and wind beside where it is now. The spinning symbol itself is a view over the map
     * (SatelliteDream), so it can turn.
     */
    private void storm(Canvas c, Cyclones.Storm st) {
        float d = context.getResources().getDisplayMetrics().density;
        if (st.cone.size() > 2) {
            android.graphics.Path cone = new android.graphics.Path();
            for (int k = 0; k < st.cone.size(); k++) {
                float cx = x(st.cone.get(k)[0]), cy = y(st.cone.get(k)[1]);
                if (k == 0) cone.moveTo(cx, cy);
                else cone.lineTo(cx, cy);
            }
            cone.close();
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setColor(0x24FFFFFF);
            c.drawPath(cone, fill);
            fill.setStyle(Paint.Style.STROKE);
            fill.setStrokeWidth(d);
            fill.setColor(0x66FFFFFF);
            c.drawPath(cone, fill);
        }
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2f * d);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setShadowLayer(3 * d, 0, 0, 0xB3000000);
        Paint dash = new Paint(line);
        dash.setPathEffect(new android.graphics.DashPathEffect(new float[]{5 * d, 4 * d}, 0));
        dash.setColor(0xD9FFFFFF);
        line.setColor(0xF2FFFFFF);
        for (int k = 1; k < st.track.size(); k++) {
            Cyclones.Point a = st.track.get(k - 1), b = st.track.get(k);
            c.drawLine(x(a.lon), y(a.lat), x(b.lon), y(b.lat), b.forecast ? dash : line);
        }
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setShadowLayer(3 * d, 0, 0, 0xCC000000);
        for (Cyclones.Point p : st.track) {
            dot.setColor(categoryColor(p.category));
            c.drawCircle(x(p.lon), y(p.lat), (p.forecast ? 3.6f : 4.6f) * d, dot);
        }
        // Name and wind, in a small dark pill beside the storm.
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        try {
            text.setTypeface(UiFont.get(context, R.string.font_medium));
        } catch (Exception ignored) {
            // the system font is fine
        }
        text.setTextSize(12.5f * d);
        text.setColor(0xFFFFFFFF);
        String label = st.name + (st.windKmh > 0 ? "  ·  " + st.windKmh + " km/h" : "");
        // Up and to the right of the storm, clear of the coastal city names under it.
        float tx = x(st.lon) + 22 * d, ty = y(st.lat) - 14 * d;
        float w = text.measureText(label);
        Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        pill.setColor(0xB3101418);
        c.drawRoundRect(tx - 8 * d, ty - 14 * d, tx + w + 8 * d, ty + 6 * d, 10 * d, 10 * d, pill);
        Paint chip = new Paint(Paint.ANTI_ALIAS_FLAG);
        chip.setColor(alertColor(st.alert));
        c.drawRoundRect(tx - 8 * d, ty - 14 * d, tx - 4 * d, ty + 6 * d, 2 * d, 2 * d, chip);
        c.drawText(label, tx, ty, text);
    }

    /** Track dot colours by strength, as storm maps draw them: depression blue, storm yellow, cyclone orange-red. */
    static int categoryColor(String category) {
        switch (category) {
            case "TD":
                return 0xFF5EC8FF;
            case "TS":
                return 0xFFFFD84A;
            case "HU":
                return 0xFFFF6A2E;
            default:
                return 0xFFE0E0E0;
        }
    }

    static int alertColor(String alert) {
        return "Red".equals(alert) ? 0xFFFF3B30 : "Orange".equals(alert) ? 0xFFFF9500 : 0xFF34C759;
    }

    /** Where a place falls on the map, in map pixels. */
    float[] position(double lat, double lon) {
        return new float[]{x(lon), y(lat)};
    }

    /**
     * One map pixel. The day side is the satellite picture (or Blue Marble where the satellite cannot see); the night
     * side is the city lights over faintly moonlit land, with the infrared clouds in grey-blue. Between them a wide,
     * smooth twilight: the light fades from the sun 15° up to 12° below the horizon, as it does from orbit.
     */
    private static int pixel(float cos, int base, int lights, int sat, int ir, float edge) {
        float br = (base >> 16) & 0xFF, bg = (base >> 8) & 0xFF, bb = base & 0xFF;
        // Day.
        float dr, dg, db;
        int sr = (sat >> 16) & 0xFF, sg = (sat >> 8) & 0xFF, sb = sat & 0xFF;
        // Outside the satellite's view: Blue Marble, shaded by the sun's height like the real picture is.
        float lit = 0.55f + 0.45f * smooth(0f, 0.5f, cos);
        if (sr + sg + sb > 9 && edge > 0f) {
            // The satellite sees here. A little contrast and saturation: the raw natural colour is flat.
            float l = 0.3f * sr + 0.59f * sg + 0.11f * sb;
            dr = ((l + (sr - l) * 1.2f) - 128) * 1.1f + 134;
            dg = ((l + (sg - l) * 1.2f) - 128) * 1.1f + 134;
            db = ((l + (sb - l) * 1.2f) - 128) * 1.1f + 134;
            dr = br * lit + (dr - br * lit) * edge;
            dg = bg * lit + (dg - bg * lit) * edge;
            db = bb * lit + (db - bb * lit) * edge;
        } else {
            dr = br * lit;
            dg = bg * lit;
            db = bb * lit;
        }
        // Night: moonlit land in blue, the city lights warm and bright, infrared clouds over both.
        float lum = (((lights >> 16) & 0xFF) * 0.3f + ((lights >> 8) & 0xFF) * 0.59f + (lights & 0xFF) * 0.11f) / 255f;
        float glow = smooth(0.08f, 0.75f, lum);
        float nr = br * 0.07f + 3 + glow * 255, ng = bg * 0.09f + 6 + glow * 200, nb = bb * 0.14f + 16 + glow * 120;
        if (ir != 0) {
            float cloud = smooth(0.42f, 0.86f, ((ir >> 8) & 0xFF) / 255f) * 0.85f * edge;
            nr += (78 - nr) * cloud;
            ng += (88 - ng) * cloud;
            nb += (112 - nb) * cloud;
        }
        // The shadow: day weight from the sun's height, with a smooth twilight.
        float day = smooth(-0.21f, 0.26f, cos);
        float r = dr * day + nr * (1 - day), g = dg * day + ng * (1 - day), b = db * day + nb * (1 - day);
        // Sunset warmth along the terminator: a tint of what is lit there, not paint over the dark sea.
        float tw = (float) Math.exp(-(cos * cos) / 0.012f) * 0.35f;
        r *= 1 + tw * 0.45f;
        g *= 1 + tw * 0.05f;
        b *= 1 - tw * 0.35f;
        return 0xFF000000 | clamp(r) << 16 | clamp(g) << 8 | clamp(b);
    }

    private void labels(Canvas c, double homeLat, double homeLon, String homeName, long utcMillis) {
        float d = context.getResources().getDisplayMetrics().density;
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        Typeface face;
        try {
            face = UiFont.get(context, R.string.font_medium);
        } catch (Exception e) {
            face = Typeface.DEFAULT_BOLD;
        }
        text.setTypeface(face);
        text.setTextSize(11f * d);
        text.setColor(0xF2FFFFFF);
        text.setShadowLayer(4 * d, 0, d * 0.8f, 0xE6000000);
        dot.setColor(0xFFFFFFFF);
        dot.setShadowLayer(3 * d, 0, 0, 0xCC000000);
        for (int i = 0; i < CITIES.length; i++) {
            float x = x(COORDS[i][1]), y = y(COORDS[i][0]);
            if (x < 0 || y < 0 || x > width || y > height) continue;
            c.drawCircle(x, y, 2.4f * d, dot);
            boolean left = false;
            for (String l : LEFT) left |= l.equals(CITIES[i]);
            float tx = left ? x - 6 * d - text.measureText(CITIES[i]) : x + 6 * d;
            c.drawText(CITIES[i], tx, y + 4 * d, text);
        }
        // Home: a glowing ring, blue by day and gold by night, and a larger name.
        float hx = x(homeLon), hy = y(homeLat);
        boolean night = Earth.sunAltitude(utcMillis, homeLat, homeLon) < -3;
        int tone = night ? 0xFFFFC46B : 0xFF6BE3FF;
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setShader(new RadialGradient(hx, hy, 20 * d,
                new int[]{(tone & 0xFFFFFF) | 0xA0000000, tone & 0xFFFFFF}, null, Shader.TileMode.CLAMP));
        c.drawCircle(hx, hy, 20 * d, glow);
        c.drawCircle(hx, hy, 4.5f * d, dot);
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(1.6f * d);
        ring.setColor(tone);
        c.drawCircle(hx, hy, 9 * d, ring);
        text.setTextSize(15 * d);
        text.setColor(0xFFFFFFFF);
        c.drawText(homeName, hx + 14 * d, hy + 5 * d, text);
    }

    private float x(double lon) {
        return (float) ((lon - LON0) / (LON1 - LON0) * width);
    }

    private float y(double lat) {
        return (float) ((LAT1 - lat) / (LAT1 - LAT0) * height);
    }

    /** A base map from the APK as pixels at map size. */
    private int[] asset(String name) {
        Bitmap b = crop(decodeAsset(name, Bitmap.Config.ARGB_8888));
        return b == null ? null : toPixels(b);
    }

    /** The map's area cut out of a picture of the assets' area. */
    private static Bitmap crop(Bitmap b) {
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        int x0 = (int) Math.round((LON0 - ASSET_LON0) / (ASSET_LON1 - ASSET_LON0) * w);
        int x1 = (int) Math.round((LON1 - ASSET_LON0) / (ASSET_LON1 - ASSET_LON0) * w);
        int y0 = (int) Math.round((ASSET_LAT1 - LAT1) / (ASSET_LAT1 - ASSET_LAT0) * h);
        int y1 = (int) Math.round((ASSET_LAT1 - LAT0) / (ASSET_LAT1 - ASSET_LAT0) * h);
        Bitmap out = Bitmap.createBitmap(b, x0, y0, x1 - x0, y1 - y0);
        if (out != b) b.recycle();
        return out;
    }

    private Bitmap decodeAsset(String name, Bitmap.Config config) {
        try (InputStream in = context.getAssets().open(name)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = config;
            return BitmapFactory.decodeStream(in, null, o);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    /**
     * A cached satellite layer, its 2x2 tiles put together, as pixels at map size; null when no tile is cached.
     * Each screen-sized tile covers a quarter of the map, so the JPEG decoder halves it in the DCT, which is
     * sharper and cleaner than a bitmap resize.
     */
    private int[] cached(String name) {
        Bitmap whole = null;
        try {
            int tw = width / OVERSAMPLE, th = height / OVERSAMPLE;
            for (int row = 0; row < OVERSAMPLE; row++) {
                for (int col = 0; col < OVERSAMPLE; col++) {
                    File f = new File(dir, name + "_" + row + col + ".jpg");
                    if (!f.exists()) continue;
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = OVERSAMPLE;
                    Bitmap tile = BitmapFactory.decodeFile(f.getPath(), o);
                    if (tile == null) continue;
                    if (whole == null) whole = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    new Canvas(whole).drawBitmap(tile, null, new Rect(col * tw, row * th, (col + 1) * tw, (row + 1) * th),
                            new Paint(Paint.FILTER_BITMAP_FLAG));
                    tile.recycle();
                }
            }
            return whole == null ? null : toPixels(whole);
        } catch (Exception | OutOfMemoryError e) {
            if (whole != null) whole.recycle();
            return null;
        }
    }

    private int[] toPixels(Bitmap b) {
        if (b.getWidth() != width || b.getHeight() != height) {
            Bitmap s = Bitmap.createScaledBitmap(b, width, height, true);
            b.recycle();
            b = s;
        }
        int[] px = new int[width * height];
        b.getPixels(px, 0, width, 0, 0, width, height);
        b.recycle();
        return px;
    }

    private static float smooth(float e0, float e1, float x) {
        float t = Math.min(1f, Math.max(0f, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    private static int clamp(float v) {
        return v <= 0 ? 0 : v >= 255 ? 255 : (int) v;
    }
}
