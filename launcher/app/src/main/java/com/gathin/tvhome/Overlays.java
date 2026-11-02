package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The satellite map's data layers, Zoom Earth style, drawn into one transparent picture over the animated frames:
 * rain (NASA GPM IMERG, recoloured blue to purple), active fires (Meteosat-IODC, live), heat spots (NASA VIIRS,
 * daily), a coordinate grid and the temperature at each named city (Open-Meteo). Also fetches the wind field the
 * WindView animates. Every download is cached with its time, refreshed only when due. fetch() blocks.
 */
final class Overlays {

    private static final String TAG = "TvHome.Overlays";
    private static final String GIBS = "https://gibs.earthdata.nasa.gov/wms/epsg4326/best/wms.cgi?SERVICE=WMS"
            + "&REQUEST=GetMap&VERSION=1.1.1&STYLES=&SRS=EPSG:4326&FORMAT=image/png&TRANSPARENT=true&BBOX=";
    private static final String EUMETSAT = "https://view.eumetsat.int/geoserver/wms?service=WMS&version=1.1.1"
            + "&request=GetMap&srs=EPSG:4326&styles=&format=image/png&transparent=true&bbox=";
    /** The wind grid has this many points across the map, whatever the zoom. */
    static final int WIND_COLS = 13;

    /** Which layers to draw: the Map Layers menu's choice. */
    private final SatLayers layers;
    private final Context context;
    private final File root;
    private File dir;
    private final int width, height;
    private MapArea area;
    private double lon0, lon1, lat0, lat1;

    Overlays(Context context, int width, int height, MapArea area) {
        this.context = context.getApplicationContext();
        this.width = width;
        this.height = height;
        root = new File(context.getCacheDir(), "overlay_areas");
        // Layers cached before areas had folders of their own no longer line up.
        SatelliteMap.deleteDir(new File(context.getCacheDir(), "overlays"));
        SatelliteMap.deleteDir(new File(context.getCacheDir(), "overlays_india"));
        layers = new SatLayers(context);
        setArea(area);
    }

    /** Draws and fetches for another area, cached in its own folder; other areas' folders but India's are deleted. */
    void setArea(MapArea a) {
        area = a;
        lon0 = a.lon0;
        lon1 = a.lon1;
        lat0 = a.lat0;
        lat1 = a.lat1;
        dir = new File(root, a.key());
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File[] old = root.listFiles();
        if (old != null) {
            for (File f : old) {
                if (!f.getName().equals(a.key()) && !f.getName().equals(MapArea.home().key())) SatelliteMap.deleteDir(f);
            }
        }
    }

    private String bbox() {
        return String.format(Locale.US, "%.3f,%.3f,%.3f,%.3f", lon0, lat0, lon1, lat1);
    }

    /** Refreshes each layer that is on and due. True when anything new came in. */
    boolean fetch(double[][] coords) {
        String box = bbox();
        boolean any = false;
        if (layers.on(SatLayers.RADAR) && due("rain.png", 30)) {
            any |= get(GIBS + box + "&LAYERS=IMERG_Precipitation_Rate&WIDTH=" + width + "&HEIGHT=" + height, "rain.png");
        }
        if (layers.on(SatLayers.FIRES) && due("fires.png", 15)) {
            any |= get(EUMETSAT + box + "&layers=msg_iodc:fire&width=" + width + "&height=" + height, "fires.png");
        }
        if (layers.on(SatLayers.HEAT) && due("heat.png", 360)) {
            any |= get(GIBS + box + "&LAYERS=VIIRS_NOAA20_Thermal_Anomalies_375m_All&WIDTH=" + width + "&HEIGHT=" + height, "heat.png");
        }
        // Fetched even with the map's temperature pills off: the temperature list shows them too.
        if (due(temps(coords), 30)) any |= points(coords, "temperature_2m", temps(coords));
        if (layers.on(SatLayers.WIND) && due("wind.json", 60)) {
            any |= points(windGrid(area), "wind_speed_10m,wind_direction_10m", "wind.json");
        }
        return any;
    }

    /** The overlay picture of the layers that are on, transparent where none draws. */
    Bitmap draw(List<Cities.City> cities) {
        Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        if (layers.on(SatLayers.GRID)) grid(c);
        if (layers.on(SatLayers.RADAR)) rain(c);
        // Heat spots are drawn where VIIRS is fairly sure; Meteosat's live fire product only where it is confident,
        // as its 3 km pixels also flag sunlit rock and snow edges at a low probability.
        if (layers.on(SatLayers.HEAT)) layer(c, "heat.png", 0xFFFF5A3C, 1.0f, 110, 5, false);
        if (layers.on(SatLayers.FIRES)) layer(c, "fires.png", 0xFFFFC020, 1.4f, 120, 4, true);
        // The temperatures are drawn with the place names (SatelliteMap.labelLayer), each under its name.
        return out;
    }

    // ---- layers ----

    /** Faint lines, every 10° for India and closer as the map zooms in, with their degrees along the top and left. */
    private void grid(Canvas c) {
        double step = 10;
        for (double s : new double[]{5, 2, 1, 0.5}) if ((lon1 - lon0) / s <= 12) step = s;
        float d = context.getResources().getDisplayMetrics().density;
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setColor(0x26FFFFFF);
        line.setStrokeWidth(Math.max(1f, 0.7f * d));
        Paint text = textPaint(9 * d, 0x80FFFFFF);
        for (double lon = Math.ceil(lon0 / step) * step; lon <= lon1; lon += step) {
            float x = x(lon);
            c.drawLine(x, 0, x, height, line);
            c.drawText(deg(lon) + "°E", x + 3 * d, 11 * d, text);
        }
        for (double lat = Math.ceil(lat0 / step) * step; lat <= lat1; lat += step) {
            float y = y(lat);
            c.drawLine(0, y, width, y, line);
            c.drawText(deg(Math.abs(lat)) + (lat >= 0 ? "°N" : "°S"), 3 * d, y - 3 * d, text);
        }
    }

    private static String deg(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.US, "%.1f", v);
    }

    /**
     * IMERG's palette (green light rain, yellow, red heavy, cyan snow) recoloured to a radar look: blue light rain
     * through violet to magenta, snow pale blue-white, with the faintest drizzle left out so the map stays clean.
     */
    private void rain(Canvas c) {
        Bitmap src = decode("rain.png");
        if (src == null) return;
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        src.recycle();
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            int a = p >>> 24;
            if (a < 40) {
                px[i] = 0;
                continue;
            }
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
            if (b > r && b > 120 && g > 120) {
                // Snow (cyan in IMERG's palette).
                px[i] = 0xB0E6F0FF;
                continue;
            }
            // Green (0,134,58) light → yellow (255,255,0) → red (255,0,0) heavy.
            float t = Math.min(1f, Math.max(0f, (r + (255 - g)) / 510f));
            if (t < 0.28f) {
                px[i] = 0;
                continue;
            }
            px[i] = radar((t - 0.28f) / 0.72f);
        }
        Bitmap recoloured = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        c.drawBitmap(recoloured, null, new Rect(0, 0, width, height), new Paint(Paint.FILTER_BITMAP_FLAG));
        recoloured.recycle();
    }

    /** The radar palette: light rain pale blue, then blue, purple, magenta, red, orange and yellow for the heaviest. */
    private static final int[] RADAR = {0x9663A9FF, 0xB02D63F0, 0xC28C3CDC, 0xD2DC2896, 0xDCF03232, 0xE6FF8C00, 0xF0FFE600};

    private static int radar(float k) {
        float f = Math.max(0, Math.min(1, k)) * (RADAR.length - 1);
        int i = Math.min(RADAR.length - 2, (int) f);
        float t = f - i;
        int a = RADAR[i], b = RADAR[i + 1], out = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            int ca = (a >>> shift) & 0xFF, cb = (b >>> shift) & 0xFF;
            out |= Math.round(ca + (cb - ca) * t) << shift;
        }
        return out;
    }

    /**
     * A point layer (fires, heat spots): each block of block x block pixels with a lit pixel at least minAlpha
     * strong becomes one small glowing dot. redOnly keeps only red pixels: Meteosat's fire product draws "possible
     * fire" in yellow and confirmed fire in red.
     */
    private void layer(Canvas c, String name, int color, float radiusDp, int minAlpha, int block, boolean redOnly) {
        Bitmap src = decode(name);
        if (src == null) return;
        float d = context.getResources().getDisplayMetrics().density;
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        src.recycle();
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setColor((color & 0xFFFFFF) | 0x40000000);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(color);
        float sx = width / (float) w, sy = height / (float) h;
        // One dot per block at most, so a cluster stays a cluster instead of a smear.
        for (int y = 0; y < h; y += block) {
            for (int x = 0; x < w; x += block) {
                int best = 0;
                for (int dy = 0; dy < block && y + dy < h; dy++) {
                    for (int dx = 0; dx < block && x + dx < w; dx++) {
                        int p = px[(y + dy) * w + x + dx];
                        if (redOnly && (((p >> 8) & 0xFF) > 120 || ((p >> 16) & 0xFF) < 180)) continue;
                        best = Math.max(best, p >>> 24);
                    }
                }
                if (best < minAlpha) continue;
                float cx = (x + block / 2f) * sx, cy = (y + block / 2f) * sy;
                c.drawCircle(cx, cy, radiusDp * 1.8f * d, glow);
                c.drawCircle(cx, cy, radiusDp * d, dot);
            }
        }
    }

    /** Each city's temperature in a small pill under its name, coloured from cool blue to hot red. */
    private void temperatures(Canvas c, List<Cities.City> cities) {
        double[][] values = read(temps(Cities.coords(cities)), 1);
        if (values == null) return;
        float d = context.getResources().getDisplayMetrics().density;
        Paint text = textPaint(10 * d, 0xFF101010);
        Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        pill.setShadowLayer(3 * d, 0, d, 0x99000000);
        RectF r = new RectF();
        List<RectF> taken = new ArrayList<>();
        for (int i = 0; i < cities.size() && i < values.length; i++) {
            Cities.City city = cities.get(i);
            if (Double.isNaN(values[i][0])) continue;
            String t = Math.round(values[i][0]) + "°";
            float x = x(city.lon), y = y(city.lat);
            float tw = text.measureText(t);
            // On the far side of the dot from the name: below it, the pill hid the names of the cities beneath.
            boolean nameLeft = city.left && area.zoom == 0;
            // Bengaluru's right side is Chennai's pill, so its own goes below the dot.
            boolean below = "Bengaluru".equals(city.name) && area.zoom == 0;
            float w = tw + 10 * d, left = below ? x - w / 2 : nameLeft ? x + 6 * d : x - 6 * d - w;
            if (below) y += 12 * d;
            r.set(left, y - 7 * d, left + w, y + 7 * d);
            boolean clash = false;
            for (RectF t2 : taken) clash |= RectF.intersects(t2, r);
            if (clash) continue;
            taken.add(new RectF(r));
            pill.setColor(tempColor(values[i][0]));
            c.drawRoundRect(r, 7 * d, 7 * d, pill);
            c.drawText(t, left + 5 * d, y + 3.5f * d, text);
        }
    }

    /** Zoom Earth's temperature colours: blue under 10°, green-yellow in the twenties, orange, red from 35°. */
    static int tempColor(double t) {
        if (t < 0) return 0xFFB8D8FF;
        if (t < 10) return 0xFF8CC8FF;
        if (t < 18) return 0xFFB8F0A0;
        if (t < 24) return 0xFFE8F57A;
        if (t < 29) return 0xFFFFC94A;
        if (t < 34) return 0xFFFF9A3C;
        return 0xFFFF6A4A;
    }

    /** The latest temperature at each place, {°C} per place in order, or null before the first fetch. */
    double[][] temperatures(List<Cities.City> cities) {
        return read(temps(Cities.coords(cities)), 1);
    }

    /** The temperatures' file for this list of places, so a changed list never shows another place's value. */
    private static String temps(double[][] coords) {
        return "temps_" + Integer.toHexString(java.util.Arrays.deepHashCode(coords)) + ".json";
    }

    // ---- wind ----

    /** The wind grid's points as {lat, lon}, row by row from the north. */
    static double[][] windGrid(MapArea a) {
        double step = windStep(a);
        int rows = (int) Math.ceil(a.latSpan() / step) + 1;
        double[][] pts = new double[WIND_COLS * rows][];
        for (int r = 0; r < rows; r++) {
            for (int k = 0; k < WIND_COLS; k++) pts[r * WIND_COLS + k] = new double[]{a.lat1 - r * step, a.lon0 + k * step};
        }
        return pts;
    }

    /** Degrees between wind grid points in this area. */
    static double windStep(MapArea a) {
        return a.lonSpan() / (WIND_COLS - 1);
    }

    /** The cached wind as {speed km/h, direction it blows from in degrees} per windGrid() point, or null. */
    double[][] wind() {
        return read("wind.json", 2);
    }

    // ---- downloads ----

    private boolean due(String name, int minutes) {
        File f = new File(dir, name);
        return !f.exists() || System.currentTimeMillis() - f.lastModified() > minutes * 60_000L;
    }

    /** Open-Meteo's current values for many places in one request, saved as a JSON array of value arrays. */
    private boolean points(double[][] coords, String fields, String name) {
        StringBuilder lat = new StringBuilder(), lon = new StringBuilder();
        for (double[] p : coords) {
            if (lat.length() > 0) {
                lat.append(',');
                lon.append(',');
            }
            lat.append(String.format(Locale.US, "%.2f", p[0]));
            lon.append(String.format(Locale.US, "%.2f", p[1]));
        }
        String url = "https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon + "&current=" + fields;
        try {
            String body = text(url);
            JSONArray places = body.trim().startsWith("[") ? new JSONArray(body) : new JSONArray().put(new JSONObject(body));
            String[] keys = fields.split(",");
            JSONArray out = new JSONArray();
            for (int i = 0; i < places.length(); i++) {
                JSONObject cur = places.getJSONObject(i).getJSONObject("current");
                JSONArray v = new JSONArray();
                for (String k : keys) v.put(cur.optDouble(k, Double.NaN));
                out.put(v);
            }
            write(name, out.toString());
            Log.i(TAG, name + ": " + out.length() + " places");
            return true;
        } catch (Exception e) {
            Log.w(TAG, name + " fetch failed", e);
            return false;
        }
    }

    private double[][] read(String name, int fields) {
        File f = new File(dir, name);
        if (!f.exists()) return null;
        try (InputStream in = new java.io.FileInputStream(f)) {
            JSONArray all = new JSONArray(readAll(in));
            double[][] out = new double[all.length()][fields];
            for (int i = 0; i < all.length(); i++) {
                for (int k = 0; k < fields; k++) out[i][k] = all.getJSONArray(i).optDouble(k, Double.NaN);
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private boolean get(String url, String name) {
        File part = new File(dir, name + ".part");
        HttpURLConnection http = null;
        try {
            http = (HttpURLConnection) new URL(url).openConnection();
            http.setConnectTimeout(20000);
            http.setReadTimeout(60000);
            if (http.getResponseCode() != 200 || !String.valueOf(http.getContentType()).startsWith("image/")) {
                Log.w(TAG, name + ": HTTP " + http.getResponseCode() + " " + http.getContentType());
                return false;
            }
            try (InputStream in = http.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return part.renameTo(new File(dir, name));
        } catch (Exception e) {
            Log.w(TAG, name + " fetch failed", e);
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            return false;
        } finally {
            if (http != null) http.disconnect();
        }
    }

    private static String text(String url) throws Exception {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        try {
            http.setConnectTimeout(15000);
            http.setReadTimeout(30000);
            if (http.getResponseCode() != 200) throw new java.io.IOException("HTTP " + http.getResponseCode());
            try (InputStream in = http.getInputStream()) {
                return readAll(in);
            }
        } finally {
            http.disconnect();
        }
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        int n;
        while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
        return buf.toString("UTF-8");
    }

    private void write(String name, String body) throws java.io.IOException {
        File part = new File(dir, name + ".part");
        try (OutputStream out = new FileOutputStream(part)) {
            out.write(body.getBytes("UTF-8"));
        }
        if (!part.renameTo(new File(dir, name))) throw new java.io.IOException("rename failed");
    }

    private Bitmap decode(String name) {
        File f = new File(dir, name);
        if (!f.exists()) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    private Paint textPaint(float size, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        try {
            p.setTypeface(UiFont.get(context, R.string.font_medium));
        } catch (Exception e) {
            p.setTypeface(Typeface.DEFAULT_BOLD);
        }
        p.setTextSize(size);
        p.setColor(color);
        return p;
    }

    private float x(double lon) {
        return area.x(lon, width);
    }

    private float y(double lat) {
        return area.y(lat, height);
    }
}
