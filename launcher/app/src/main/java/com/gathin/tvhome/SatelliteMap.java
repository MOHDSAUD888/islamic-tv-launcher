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
 * Earth's India view (assets/satellite/borders.bin, vector lines made on the PC, sharp at every zoom); then city
 * names (more as the map zooms in) and the home marker. Zoomed in, the base maps come from GIBS at 500 m for the
 * area on screen, so the land gets sharper the closer it is. The map shows one MapArea; downloads are cached per
 * area, so the last picture still shows offline. fetch() and compose() block; setArea() runs on the same thread.
 */
final class SatelliteMap {

    /** The area the assets in assets/satellite were made for; the map's area is cut out of them. */
    private static final double ASSET_LON0 = MapArea.LIMIT_LON0, ASSET_LON1 = MapArea.LIMIT_LON1,
            ASSET_LAT0 = MapArea.LIMIT_LAT0, ASSET_LAT1 = MapArea.LIMIT_LAT1;
    /** Meteosat-IODC's pixel over India, seen from 45.5°E: about 4 to 5 km, in degrees. */
    private static final double NATIVE_DEG = 0.042;
    /** Meteosat-IODC takes a picture every 15 minutes. */
    private static final long SLOT_MS = 15 * 60_000L;

    private static final String TAG = "TvHome.Satellite";
    private static final String WMS = "https://view.eumetsat.int/geoserver/wms?service=WMS&version=1.1.1"
            + "&request=GetMap&srs=EPSG:4326&styles=&bbox=%s,%s,%s,%s&width=%d&height=%d&layers=%s&format=image/jpeg";
    /** NASA GIBS: Blue Marble by day and Black Marble city lights by night, both 500 m, for a zoomed-in area. */
    private static final String GIBS = "https://gibs.earthdata.nasa.gov/wms/epsg4326/best/wms.cgi?SERVICE=WMS"
            + "&REQUEST=GetMap&VERSION=1.1.1&STYLES=&SRS=EPSG:4326&FORMAT=image/jpeg&BBOX=%s,%s,%s,%s&WIDTH=%d&HEIGHT=%d"
            + "&LAYERS=%s";

    /** How many 15-minute pictures the animation loops through: the last three hours. */
    static final int FRAMES = 12;

    private final Context context;
    private final File root;
    private File dir;
    private final int width, height;
    /** Read by downloads on other threads, to stop when the owner zooms elsewhere. */
    private volatile MapArea area;
    /** Whether the pictures show rain (the Rain layer), read when each is composed. */
    private volatile boolean rain;
    /** The satellite layers come as tiles x tiles screen-sized pictures: 2 for India, 1 zoomed in. */
    private int tiles;

    SatelliteMap(Context context, int width, int height, MapArea area) {
        this.context = context.getApplicationContext();
        this.width = width;
        this.height = height;
        root = new File(context.getCacheDir(), "satellite_areas");
        // Pictures cached before areas had folders of their own; drop them.
        deleteDir(new File(context.getCacheDir(), "satellite"));
        deleteDir(new File(context.getCacheDir(), "satellite_india"));
        setArea(area);
    }

    MapArea area() {
        return area;
    }

    /** Shows another area: its own cache folder; the folders of areas other than this and India are deleted. */
    void setArea(MapArea a) {
        area = a;
        tiles = a.zoom == 0 ? 2 : 1;
        dir = new File(root, a.key());
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        base = null;
        lights = null;
        File[] old = root.listFiles();
        if (old != null) {
            for (File f : old) if (!f.getName().equals(a.key()) && !f.getName().equals(MapArea.home().key())) deleteDir(f);
        }
    }

    static void deleteDir(File old) {
        File[] files = old.listFiles();
        if (files == null) return;
        //noinspection ResultOfMethodCallIgnored
        for (File f : files) f.delete();
        //noinspection ResultOfMethodCallIgnored
        old.delete();
    }

    /** The newest picture the server says it has (its scan's start time), or 0 before it has been asked. */
    private static volatile long latest;
    private static volatile long askedLatest;

    /**
     * Asks the server which picture is its newest. A picture is named by when its scan began and is ready some 20 to
     * 30 minutes after; a fixed half hour back put the loop's end up to 45 minutes behind. Blocks (worker).
     */
    static void refreshLatest() {
        // The server is slow to answer this; asked at most every few minutes, a zoom does not wait behind it.
        long now = System.currentTimeMillis();
        if (now - askedLatest < 4 * 60_000L) return;
        askedLatest = now;
        HttpURLConnection http = null;
        try {
            http = (HttpURLConnection) new URL("https://view.eumetsat.int/geoserver/msg_iodc/wms?service=WMS"
                    + "&request=GetCapabilities&version=1.3.0").openConnection();
            http.setConnectTimeout(15000);
            http.setReadTimeout(30000);
            if (http.getResponseCode() != 200) return;
            String caps;
            try (InputStream in = http.getInputStream()) {
                java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[16384];
                int n;
                while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
                caps = buf.toString("UTF-8");
            }
            int at = caps.indexOf("<Name>rgb_naturalenhncd</Name>");
            int d = at < 0 ? -1 : caps.indexOf("default=\"", at);
            if (d < 0) return;
            String iso = caps.substring(d + 9, caps.indexOf('"', d + 9));
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            latest = f.parse(iso.substring(0, 19)).getTime() / SLOT_MS * SLOT_MS;
        } catch (Exception e) {
            Log.w(TAG, "newest picture time unknown", e);
        } finally {
            if (http != null) http.disconnect();
        }
    }

    /**
     * The slots the animation should hold now, newest first: from the server's newest picture when it has said
     * (refreshLatest), else from half an hour ago, as the newest is often still being made then.
     */
    static long[] wanted(long now) {
        long guess = (now - 30 * 60_000L) / SLOT_MS * SLOT_MS;
        long newest = latest > guess && latest <= now ? latest : guess;
        long[] out = new long[FRAMES];
        for (int i = 0; i < FRAMES; i++) out[i] = newest - i * SLOT_MS;
        return out;
    }

    /** Whether this slot's real-colour picture is cached complete. */
    boolean have(long slot) {
        return new File(dir, "nat" + slot + "_" + (tiles - 1) + (tiles - 1) + ".jpg").exists();
    }

    /**
     * Fetches one slot: the real-colour picture (false if it fails or has holes, to be tried again next time) and
     * the infrared clouds for the night side, which may be missing without failing the slot. Each layer comes as a
     * 2x2 grid of screen-sized tiles, twice the screen in all, since the server often leaves blocks black in one
     * large picture.
     */
    void setRain(boolean on) {
        rain = on;
    }

    /** Whether the Rain layer is on and this slot's picture has no rain yet (fetched before it was turned on). */
    boolean wantsRain(long slot) {
        return rain && !new File(dir, "wet" + slot + "_00.jpg").exists();
    }

    /** Fetches only the rain for a slot already here. True when it came. */
    boolean fetchRain(long slot) {
        return tiles(new Spot(area, dir, tiles), "msg_iodc:h63", "wet" + slot, slot, false);
    }

    /**
     * The area, folder and tiling a download was started for. A download still running after the owner zoomed
     * keeps writing into its own area's folder, never into the new one.
     */
    private static final class Spot {
        final MapArea area;
        final File dir;
        final int tiles;

        Spot(MapArea area, File dir, int tiles) {
            this.area = area;
            this.dir = dir;
            this.tiles = tiles;
        }
    }

    boolean fetch(long slot) {
        Spot s = new Spot(area, dir, tiles);
        // The three layers at once: the server answers each slowly, so in turn they took three times as long.
        Thread ir = new Thread(() -> tiles(s, "msg_iodc:ir108", "ir" + slot, slot, false), "satellite-ir");
        // H SAF's rain rate for the same moment (H63: the infrared calibrated by microwave passes), for the Rain layer.
        Thread wet = rain ? new Thread(() -> tiles(s, "msg_iodc:h63", "wet" + slot, slot, false), "satellite-rain") : null;
        ir.start();
        if (wet != null) wet.start();
        boolean ok = tiles(s, "msg_iodc:rgb_naturalenhncd", "nat" + slot, slot, true);
        try {
            ir.join();
            if (wet != null) wet.join();
        } catch (InterruptedException e) {
            ir.interrupt();
            if (wet != null) wet.interrupt();
            Thread.currentThread().interrupt();
            return false;
        }
        return ok;
    }

    /** Deletes the cached pictures of every slot not in keep. */
    void prune(long[] keep) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            boolean kept = false;
            for (long slot : keep) {
                kept |= f.getName().startsWith("nat" + slot) || f.getName().startsWith("ir" + slot)
                        || f.getName().startsWith("wet" + slot);
            }
            //noinspection ResultOfMethodCallIgnored
            if (!kept) f.delete();
        }
    }

    /**
     * Fetches one layer for one time slot as its 2x2 tiles into new files, and only when every tile came and the
     * whole has no holes inside the satellite's view do they replace the cached ones. A real-colour layer is only
     * checked where the sun is up, since it is rightly black at night.
     */
    private boolean tiles(Spot s, String layer, String name, long slot, boolean daylightOnly) {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:00'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
        String time = iso.format(new Date(slot));
        double lonStep = s.area.lonSpan() / s.tiles, latStep = s.area.latSpan() / s.tiles;
        for (int row = 0; row < s.tiles; row++) {
            for (int col = 0; col < s.tiles; col++) {
                // Zoomed elsewhere meanwhile: this area's pictures are no longer wanted.
                if (s.area != area) return false;
                double west = s.area.lon0 + col * lonStep, north = s.area.lat1 - row * latStep;
                String tile = name + ".new_" + row + col + ".jpg";
                boolean ok = get(s, layer, time, tile, west, north - latStep, west + lonStep, north)
                        || get(s, layer, time, tile, west, north - latStep, west + lonStep, north);
                if (!ok) return false;
            }
        }
        // Only the real-colour picture is checked for holes, on a picture a quarter the size (decoding every
        // download at full size kept the TV short of memory). The rain is transparent where it is dry, and the
        // infrared is near black over hot ground by day, so black there is no sign of a hole.
        boolean dry = !layer.endsWith("rgb_naturalenhncd");
        int[] px = dry ? new int[0] : preview(s, name + ".new");
        if (px == null || !dry && holes(s, px, daylightOnly ? Earth.sunVector(slot) : null) > 0.01f) {
            Log.w(TAG, layer + " at " + time + " has holes; trying an earlier slot");
            return false;
        }
        for (int row = 0; row < s.tiles; row++) {
            for (int col = 0; col < s.tiles; col++) {
                //noinspection ResultOfMethodCallIgnored
                new File(s.dir, name + ".new_" + row + col + ".jpg").renameTo(new File(s.dir, name + "_" + row + col + ".jpg"));
            }
        }
        return true;
    }

    /**
     * The share of pixels the satellite should see (within ~75° of its point over 45.5°E) that came back black;
     * with sun given, only where the sun is more than ~6° up. 0 when there is nothing to check.
     */
    private float holes(Spot s, int[] px, double[] sun) {
        int seen = 0, black = 0;
        int width = this.width / PREVIEW, height = this.height / PREVIEW;
        for (int y = 0; y < height; y++) {
            double lat = Math.toRadians(s.area.lat1 - s.area.latSpan() * (y + 0.5) / height);
            for (int x = 0; x < width; x++) {
                double lon = Math.toRadians(s.area.lon0 + s.area.lonSpan() * (x + 0.5) / width);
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

    private boolean get(Spot s, String layer, String time, String name, double west, double south, double east,
            double north) {
        // Zoomed in, ask for the satellite's own resolution: a larger picture is only the server's blocky enlargement.
        // compose() enlarges it smoothly and sharpens the cloud edges instead.
        int w = width, h = height;
        // Not the rain: enlarged smoothly, its bands run together into one blob; the server's own picture keeps them.
        if (s.area.zoom > 0 && !layer.endsWith("h63")) {
            w = (int) Math.max(160, Math.min(width, Math.round((east - west) / NATIVE_DEG)));
            h = Math.round(w * height / (float) width);
        }
        String url = String.format(Locale.US, WMS, fmt(west), fmt(south), fmt(east), fmt(north), w, h, layer)
                + "&time=" + time;
        // The rain only comes as PNG, clear where it is dry; BitmapFactory reads it whatever the file is called.
        if (layer.endsWith("h63")) url = url.replace("image/jpeg", "image/png") + "&transparent=true";
        return download(url, new File(s.dir, name), layer);
    }

    /** One picture into a file, through a .part file so a broken download never looks complete. */
    private boolean download(String url, File target, String layer) {
        HttpURLConnection http = null;
        File part = new File(target.getPath() + ".part");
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
            return part.renameTo(target);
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
    private Borders borders;

    /**
     * The map for one slot: that slot's pictures under the sun of that moment, so the night side moves on through
     * the animation, with borders and names. Null when the base maps cannot be read.
     */
    Bitmap compose(long slot, double homeLat, double homeLon, String homeName) {
        if (base == null) base = baseMap("BlueMarble_NextGeneration", "base_day.jpg", "satellite/day.jpg");
        if (lights == null) lights = baseMap("VIIRS_Black_Marble", "base_night.jpg", "satellite/night.jpg");
        if (borders == null) borders = Borders.load(context);
        if (base == null || lights == null) return null;
        long utcMillis = slot;
        int[] sat = cached("nat" + slot);
        int[] ir = cached("ir" + slot);
        int[] wet = rain ? cached("wet" + slot) : null;
        // Zoomed in, the 3 km pixels are enlarged several times; an unsharp mask about one pixel wide brings the cloud
        // edges back so they read crisp instead of soft.
        float enlarge = (float) (area.lonSpan() / NATIVE_DEG / width);
        if (enlarge < 0.9f) {
            int r = Math.max(1, Math.round(0.6f / enlarge));
            if (sat != null) sharpen(sat, r, 0.45f);
            if (ir != null) sharpen(ir, r, 0.45f);
        }
        double[] s = Earth.sunVector(utcMillis);
        double[] cosLon = new double[width], sinLon = new double[width];
        float[] edge = new float[width];
        for (int x = 0; x < width; x++) {
            double deg = area.lon0 + area.lonSpan() * (x + 0.5) / width;
            // The satellite's pictures stop near 120°E in a hard line; fade them out before it.
            edge[x] = 1f - smooth(EDGE0, EDGE1, (float) deg);
            double lon = Math.toRadians(deg);
            cosLon[x] = Math.cos(lon);
            sinLon[x] = Math.sin(lon);
        }
        int[] px = new int[width * height];
        boolean showRain = wet != null;
        for (int y = 0; y < height; y++) {
            double lat = Math.toRadians(area.lat1 - area.latSpan() * (y + 0.5) / height);
            double cl = Math.cos(lat), sl = Math.sin(lat);
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                float cos = (float) (cl * cosLon[x] * s[0] + cl * sinLon[x] * s[1] + sl * s[2]);
                px[i] = pixel(cos, base[i], lights[i], sat != null ? sat[i] : 0, ir != null ? ir[i] : 0, edge[x]);
                if (showRain) px[i] = rain(px[i], wet[i], edge[x]);
            }
        }
        Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        frame.setPixels(px, 0, width, 0, 0, width, height);
        Canvas c = new Canvas(frame);
        if (borders != null) borders.draw(c, area, width, height, context.getResources().getDisplayMetrics().density);
        return frame;
    }

    /** The storms' cones, tracks and names, onto the overlay picture (so switching them off redraws no frame). */
    void drawStorms(Canvas c, java.util.List<Cyclones.Storm> storms) {
        for (Cyclones.Storm st : storms) storm(c, st);
    }

    /**
     * A storm, Zoom Earth style: the uncertainty cone, the track (solid so far, dashed ahead) with dots coloured by
     * strength. The spinning symbol and its name and wind are views over the map (SatelliteScene), so they can
     * turn and follow the storm along its track through the loop.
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
        // Each part of the track in the colour of the storm's strength on it, as storm maps draw it.
        line.setStrokeWidth(3f * d);
        dash.setStrokeWidth(2.6f * d);
        for (int k = 1; k < st.track.size(); k++) {
            Cyclones.Point a = st.track.get(k - 1), b = st.track.get(k);
            Paint p = b.forecast ? dash : line;
            p.setColor(categoryColor(b.category));
            c.drawLine(x(a.lon), y(a.lat), x(b.lon), y(b.lat), p);
        }
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setShadowLayer(3 * d, 0, 0, 0xCC000000);
        for (Cyclones.Point p : st.track) {
            dot.setColor(categoryColor(p.category));
            c.drawCircle(x(p.lon), y(p.lat), (p.forecast ? 3.6f : 4.6f) * d, dot);
        }
        // The speed and time at each point go on the label layer (labels()), above the wind.
    }

    /**
     * Beside each track point on the map, the storm's wind there and when it was (or is forecast to be) there, so
     * the track reads as its history: a small pill to the left of the point, forecasts dimmer. A pill that would
     * overlap one already drawn is left out.
     */
    private void pointLabels(Canvas c, Cyclones.Storm st, float d) {
        Paint speed = new Paint(Paint.ANTI_ALIAS_FLAG), when = new Paint(Paint.ANTI_ALIAS_FLAG);
        try {
            speed.setTypeface(UiFont.get(context, R.string.font_medium));
            when.setTypeface(UiFont.get(context, R.string.font_regular));
        } catch (Exception ignored) {
            // the system font is fine
        }
        speed.setTextSize(10.5f * d);
        when.setTextSize(9f * d);
        Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        java.util.List<android.graphics.RectF> drawn = new java.util.ArrayList<>();
        for (Cyclones.Point p : st.track) {
            android.graphics.RectF box = pointBox(p, speed, when, d);
            if (box == null) continue;
            boolean clash = false;
            for (android.graphics.RectF r : drawn) clash |= android.graphics.RectF.intersects(r, box);
            if (clash) continue;
            drawn.add(box);
            pill.setColor(p.forecast ? 0x8C101418 : 0xBF101418);
            c.drawRoundRect(box, 6 * d, 6 * d, pill);
            speed.setColor(p.forecast ? 0xCCFFFFFF : 0xFFFFFFFF);
            speed.setColor(blend(categoryColor(p.category), speed.getColor()));
            when.setColor(p.forecast ? 0x99FFFFFF : 0xB3FFFFFF);
            c.drawText(p.windKmh + " km/h", box.left + 6 * d, box.top + 12 * d, speed);
            c.drawText(pointTime(p), box.left + 6 * d, box.top + 23 * d, when);
        }
    }

    /** A point's label box, to the left of it, or null when the point is off the map or its wind is not known. */
    private android.graphics.RectF pointBox(Cyclones.Point p, Paint speed, Paint when, float d) {
        if (p.windKmh <= 0 || p.utc <= 0 || !area.contains(p.lat, p.lon)) return null;
        float x = x(p.lon), y = y(p.lat);
        float w = Math.max(speed.measureText(p.windKmh + " km/h"), when.measureText(pointTime(p))) + 12 * d;
        return new android.graphics.RectF(x - 10 * d - w, y - 14 * d, x - 10 * d, y + 13 * d);
    }

    private static String pointTime(Cyclones.Point p) {
        return (p.forecast ? "≈ " : "") + new java.text.SimpleDateFormat("d MMM, h:mm a", Locale.US).format(new java.util.Date(p.utc));
    }

    /** The speed text a little towards the strength's colour, still light enough to read. */
    private static int blend(int tint, int base) {
        int out = base & 0xFF000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int a = (tint >> shift) & 0xFF, b = (base >> shift) & 0xFF;
            out |= Math.round(b + (a - b) * 0.35f) << shift;
        }
        return out;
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
            // Cold cloud tops are bright in the infrared: grey-white over the dark land, the high ones whitest.
            float g = ((ir >> 8) & 0xFF) / 255f;
            float cloud = smooth(0.36f, 0.80f, g) * 0.95f * edge;
            float tone = 110 + 70 * smooth(0.6f, 0.95f, g);
            nr += (tone - nr) * cloud;
            ng += (tone + 8 - ng) * cloud;
            nb += (tone + 26 - nb) * cloud;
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

    /**
     * The place names and the home marker on a transparent picture of their own, shown above the clouds and the wind
     * so a name on a white cloud or under the streaks still reads; each name has a dark outline.
     */
    Bitmap labelLayer(double homeLat, double homeLon, String homeName, long utcMillis, double[][] temps) {
        Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        labels(new Canvas(out), homeLat, homeLon, homeName, utcMillis, temps);
        return out;
    }

    /** Text with a dark outline under it, readable on white cloud as on dark land. */
    private static void outlined(Canvas c, String s, float x, float y, Paint fill, Paint outline) {
        outline.setTextSize(fill.getTextSize());
        c.drawText(s, x, y, outline);
        c.drawText(s, x, y, fill);
    }

    /**
     * temps, when given, is the temperature at each of Cities.visible(area) in order: then each place is its name with
     * a pill of its temperature under it, as a weather map shows them; without, a dot and the name beside it.
     */
    static String stormLabel(Cyclones.Storm st) {
        return st.name + (st.windKmh > 0 ? "  ·  " + st.windKmh + " km/h" : "");
    }

    /** How far back the loop's first picture is, about. */
    private static final long LOOP_SPAN_MS = 3 * 3_600_000L + 30 * 60_000L;

    /** Where the storms' symbols and name pills are, so labels() keeps the place names off them. */
    private final java.util.List<android.graphics.RectF> stormBoxes = new java.util.ArrayList<>();
    /** The storms whose track points labels() marks with their speed and time. */
    private java.util.List<Cyclones.Storm> labelStorms = new java.util.ArrayList<>();

    /** The storms drawn on the map now (none when the layer is off), read by the next labelLayer(). */
    void setStorms(java.util.List<Cyclones.Storm> storms) {
        float d = context.getResources().getDisplayMetrics().density;
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        try {
            text.setTypeface(UiFont.get(context, R.string.font_medium));
        } catch (Exception ignored) {
            // the system font is fine
        }
        text.setTextSize(12.5f * d);
        stormBoxes.clear();
        labelStorms = new java.util.ArrayList<>(storms);
        long now = System.currentTimeMillis();
        for (Cyclones.Storm st : storms) {
            // Where the loop starts and where it ends: the symbol and its name move between them.
            for (long t : new long[]{now - LOOP_SPAN_MS, now}) {
                double[] at = Cyclones.positionAt(st, t);
                float x = x(at[1]), y = y(at[0]);
                float tx = x + 22 * d, ty = y - 14 * d;
                stormBoxes.add(new android.graphics.RectF(x - 20 * d, y - 20 * d, x + 20 * d, y + 20 * d));
                stormBoxes.add(new android.graphics.RectF(tx - 10 * d, ty - 16 * d,
                        tx + text.measureText(stormLabel(st)) + 22 * d, ty + 8 * d));
            }
            // The track points' speed and time pills.
            Paint speed = new Paint(text), when = new Paint(text);
            speed.setTextSize(10.5f * d);
            when.setTextSize(9f * d);
            for (Cyclones.Point p : st.track) {
                android.graphics.RectF box = pointBox(p, speed, when, d);
                if (box != null) stormBoxes.add(box);
            }
        }
    }

    private void labels(Canvas c, double homeLat, double homeLon, String homeName, long utcMillis, double[][] temps) {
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
        text.setShadowLayer(3 * d, 0, d * 0.6f, 0x99000000);
        Paint outline = new Paint(text);
        outline.clearShadowLayer();
        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeWidth(2.6f * d);
        outline.setStrokeJoin(Paint.Join.ROUND);
        outline.setColor(0xD9000000);
        dot.setColor(0xFFFFFFFF);
        dot.setShadowLayer(3 * d, 0, 0, 0xCC000000);
        // The most important places first; a name that would overlap one already drawn is left out.
        java.util.List<android.graphics.RectF> taken = new java.util.ArrayList<>();
        float hx0 = x(homeLon), hy0 = y(homeLat);
        taken.add(new android.graphics.RectF(hx0 - 12 * d, hy0 - 12 * d, hx0 + 16 * d + text.measureText(homeName) * 1.4f,
                hy0 + 12 * d));
        taken.addAll(stormBoxes);
        for (Cyclones.Storm st : labelStorms) pointLabels(c, st, d);
        Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        pill.setShadowLayer(2.5f * d, 0, 0.8f * d, 0x99000000);
        Paint pillText = new Paint(text);
        pillText.clearShadowLayer();
        pillText.setColor(0xFF141414);
        pillText.setTextSize(10.5f * d);
        java.util.List<Cities.City> places = Cities.visible(area);
        for (int i = 0; i < places.size(); i++) {
            Cities.City city = places.get(i);
            if (city.name.equals(homeName)) continue;
            float x = x(city.lon), y = y(city.lat);
            float tw = text.measureText(city.name);
            if (temps != null && i < temps.length && !Double.isNaN(temps[i][0])) {
                // Name above the place, its temperature in a pill below, both centred on it.
                String t = Math.round(temps[i][0]) + "°";
                float pw = pillText.measureText(t) + 12 * d, ph = 15 * d;
                android.graphics.RectF box = new android.graphics.RectF(x - Math.max(tw, pw) / 2 - 2 * d, y - 13 * d,
                        x + Math.max(tw, pw) / 2 + 2 * d, y + 4 * d + ph);
                boolean clash = false;
                for (android.graphics.RectF r : taken) clash |= android.graphics.RectF.intersects(r, box);
                if (clash) continue;
                taken.add(box);
                outlined(c, city.name, x - tw / 2, y - 2 * d, text, outline);
                pill.setColor(Overlays.tempColor(temps[i][0]));
                android.graphics.RectF p = new android.graphics.RectF(x - pw / 2, y + 3 * d, x + pw / 2, y + 3 * d + ph);
                c.drawRoundRect(p, ph / 2, ph / 2, pill);
                c.drawText(t, x - pillText.measureText(t) / 2, p.bottom - 4 * d, pillText);
                continue;
            }
            boolean left = city.left && area.zoom == 0;
            float tx = left ? x - 6 * d - tw : x + 6 * d;
            android.graphics.RectF box = new android.graphics.RectF(Math.min(tx, x - 3 * d), y - 8 * d,
                    Math.max(tx + tw, x + 3 * d), y + 7 * d);
            boolean clash = false;
            for (android.graphics.RectF r : taken) clash |= android.graphics.RectF.intersects(r, box);
            if (clash) continue;
            taken.add(box);
            c.drawCircle(x, y, 2.4f * d, dot);
            outlined(c, city.name, tx, y + 4 * d, text, outline);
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
        outlined(c, homeName, hx + 14 * d, hy + 5 * d, text, outline);
    }

    private float x(double lon) {
        return area.x(lon, width);
    }

    private float y(double lat) {
        return area.y(lat, height);
    }

    /** A base map from the APK as pixels at map size. */
    private int[] asset(String name) {
        Bitmap b = crop(decodeAsset(name, Bitmap.Config.ARGB_8888));
        return b == null ? null : toPixels(b);
    }

    /**
     * A base map at map size: India from the APK; a zoomed-in area from GIBS at 500 m (cached), so it is sharper the
     * closer it is, falling back to the APK's picture enlarged when GIBS cannot be reached.
     */
    private int[] baseMap(String layer, String file, String asset) {
        if (area.zoom > 0) {
            File f = new File(dir, file);
            if (!f.exists()) {
                String url = String.format(Locale.US, GIBS, fmt(area.lon0), fmt(area.lat0), fmt(area.lon1),
                        fmt(area.lat1), width, height, layer);
                download(url, f, layer);
            }
            if (f.exists()) {
                Bitmap b = BitmapFactory.decodeFile(f.getPath());
                if (b != null) return toPixels(b);
            }
        }
        return asset(asset);
    }

    /** The map's area cut out of a picture of the assets' area. */
    private Bitmap crop(Bitmap b) {
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        int x0 = (int) Math.round((area.lon0 - ASSET_LON0) / (ASSET_LON1 - ASSET_LON0) * w);
        int x1 = (int) Math.round((area.lon1 - ASSET_LON0) / (ASSET_LON1 - ASSET_LON0) * w);
        int y0 = (int) Math.round((ASSET_LAT1 - area.lat1) / (ASSET_LAT1 - ASSET_LAT0) * h);
        int y1 = (int) Math.round((ASSET_LAT1 - area.lat0) / (ASSET_LAT1 - ASSET_LAT0) * h);
        Bitmap out = Bitmap.createBitmap(b, x0, y0, Math.max(1, x1 - x0), Math.max(1, y1 - y0));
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
            int tw = width / tiles, th = height / tiles;
            for (int row = 0; row < tiles; row++) {
                for (int col = 0; col < tiles; col++) {
                    File f = new File(dir, name + "_" + row + col + ".jpg");
                    if (!f.exists()) continue;
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = tiles;
                    Bitmap tile = BitmapFactory.decodeFile(f.getPath(), o);
                    if (tile == null) continue;
                    if (whole == null) whole = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    // Enlarged more than twice, go by halves: bilinear steps blend the satellite's pixels into
                    // smooth cloud instead of the squares one big step leaves.
                    while (tile.getWidth() * 2 < tw) {
                        Bitmap step = Bitmap.createScaledBitmap(tile, tile.getWidth() * 2, tile.getHeight() * 2, true);
                        tile.recycle();
                        tile = step;
                    }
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

    /** Previews are this many times smaller than the map each way. */
    private static final int PREVIEW = 4;

    /** A cached layer at a quarter of the map's size, for the hole check; null when a tile is missing or broken. */
    private int[] preview(Spot s, String name) {
        int w = width / PREVIEW, h = height / PREVIEW, tw = w / s.tiles, th = h / s.tiles;
        Bitmap whole = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(whole);
            for (int row = 0; row < s.tiles; row++) {
                for (int col = 0; col < s.tiles; col++) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = PREVIEW;
                    Bitmap tile = BitmapFactory.decodeFile(new File(s.dir, name + "_" + row + col + ".jpg").getPath(), o);
                    if (tile == null) return null;
                    c.drawBitmap(tile, null, new Rect(col * tw, row * th, (col + 1) * tw, (row + 1) * th), null);
                    tile.recycle();
                }
            }
            int[] px = new int[w * h];
            whole.getPixels(px, 0, w, 0, 0, w, h);
            return px;
        } catch (Exception | OutOfMemoryError e) {
            return null;
        } finally {
            whole.recycle();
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

    /** Unsharp mask in place: each channel pushed away from its box-blurred neighbourhood of radius r by amount. */
    private void sharpen(int[] px, int r, float amount) {
        int[] blur = new int[px.length], tmp = new int[px.length];
        boxBlur(px, tmp, r, true);
        boxBlur(tmp, blur, r, false);
        for (int i = 0; i < px.length; i++) {
            int c = px[i], b = blur[i];
            int rr = clamp(((c >> 16) & 0xFF) + amount * (((c >> 16) & 0xFF) - ((b >> 16) & 0xFF)));
            int gg = clamp(((c >> 8) & 0xFF) + amount * (((c >> 8) & 0xFF) - ((b >> 8) & 0xFF)));
            int bb = clamp((c & 0xFF) + amount * ((c & 0xFF) - (b & 0xFF)));
            // Keep black (no data) black, so the hole checks and the night side still see it.
            px[i] = c == 0 ? 0 : 0xFF000000 | rr << 16 | gg << 8 | bb;
        }
    }

    private void boxBlur(int[] in, int[] out, int r, boolean horizontal) {
        int len = horizontal ? width : height, lines = horizontal ? height : width, div = 2 * r + 1;
        for (int line = 0; line < lines; line++) {
            int sr = 0, sg = 0, sb = 0;
            for (int k = -r; k <= r; k++) {
                int c = in[at(line, Math.min(len - 1, Math.max(0, k)), horizontal)];
                sr += (c >> 16) & 0xFF;
                sg += (c >> 8) & 0xFF;
                sb += c & 0xFF;
            }
            for (int k = 0; k < len; k++) {
                out[at(line, k, horizontal)] = 0xFF000000 | (sr / div) << 16 | (sg / div) << 8 | (sb / div);
                int add = in[at(line, Math.min(len - 1, k + r + 1), horizontal)];
                int sub = in[at(line, Math.max(0, k - r), horizontal)];
                sr += ((add >> 16) & 0xFF) - ((sub >> 16) & 0xFF);
                sg += ((add >> 8) & 0xFF) - ((sub >> 8) & 0xFF);
                sb += (add & 0xFF) - (sub & 0xFF);
            }
        }
    }

    private int at(int line, int k, boolean horizontal) {
        return horizontal ? line * width + k : k * width + line;
    }

    /**
     * The radar palette, light rain to the heaviest: pale blue, blue, purple, magenta, red, orange, yellow; the alpha
     * is how strongly each covers the map.
     */
    private static final int[] RADAR = {0x7063A9FF, 0xB02D63F0, 0xC28C3CDC, 0xD2DC2896, 0xDCF03232, 0xE6FF8C00, 0xF0FFE600};

    /**
     * Rain over one map pixel from H63's picture of the same moment, so the rain bands turn with a storm's clouds
     * through the loop. H63 draws the rate pale yellow (light) through green and blue to navy (50 mm/h and more): its
     * darkness is the rate, which is recoloured to the radar palette.
     */
    private static int rain(int px, int wet, float edge) {
        int wa = wet >>> 24;
        if (wa < 40 || edge <= 0f) return px;
        float lum = 0.3f * ((wet >> 16) & 0xFF) + 0.59f * ((wet >> 8) & 0xFF) + 0.11f * (wet & 0xFF);
        // H63's palest step is drizzle under 1 mm/h over wide areas: left out, as a radar map leaves it, so the
        // bands stand apart.
        if (lum >= 246f) return px;
        // Raised to a power, so the wide moderate rain stays blue and only the cores turn red and yellow.
        float k = (float) Math.pow(Math.max(0f, Math.min(1f, (248f - lum) / 200f)), 1.3);
        float f = k * (RADAR.length - 1);
        int i = Math.min(RADAR.length - 2, (int) f);
        float t = f - i;
        int a = RADAR[i], b = RADAR[i + 1];
        // The edge of the rain fades in over a short step rather than ending on a hard line.
        float alpha = (((a >>> 24) + ((b >>> 24) - (a >>> 24)) * t) / 255f) * (wa / 255f) * edge;
        int out = 0xFF000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            float c = ((a >> shift) & 0xFF) + (((b >> shift) & 0xFF) - ((a >> shift) & 0xFF)) * t;
            float m = (px >> shift) & 0xFF;
            out |= clamp(m + (c - m) * alpha) << shift;
        }
        return out;
    }

    private static float smooth(float e0, float e1, float x) {
        float t = Math.min(1f, Math.max(0f, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    private static int clamp(float v) {
        return v <= 0 ? 0 : v >= 255 ? 255 : (int) v;
    }
}
