package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/**
 * The part of the world the Live Satellite map shows: a 16:9 box in degrees at one of a few zoom levels. Zoom 0 is
 * all of India top to bottom. The owner's last zoom and position are kept, so the map opens where it was left.
 */
final class MapArea {

    /** The region the base maps and borders cover; an area never leaves it. The server sends black north of 45°N. */
    static final double LIMIT_LON0 = 26, LIMIT_LON1 = 126, LIMIT_LAT0 = -11.25, LIMIT_LAT1 = 45;
    /** Zoom 0: India, Kashmir to Kanyakumari and Indira Point. */
    static final double HOME_LON = 82, HOME_LAT = 21.875;
    /** Degrees of longitude across the screen at each zoom level, each 1.5 times closer. */
    static final double[] SPANS = {60, 40, 26.667, 17.778, 11.852, 7.901, 5.267};
    /** How far one press of an arrow moves the map, as a share of the screen. */
    private static final double PAN_STEP = 0.2;
    private static final String PREFS = "satellite_view";

    final int zoom;
    final double lon0, lon1, lat0, lat1;

    private MapArea(int zoom, double centerLon, double centerLat) {
        this.zoom = Math.max(0, Math.min(SPANS.length - 1, zoom));
        double w = SPANS[this.zoom], h = w * 9 / 16;
        double cx = Math.max(LIMIT_LON0 + w / 2, Math.min(LIMIT_LON1 - w / 2, centerLon));
        double cy = Math.max(LIMIT_LAT0 + h / 2, Math.min(LIMIT_LAT1 - h / 2, centerLat));
        lon0 = cx - w / 2;
        lon1 = cx + w / 2;
        lat0 = cy - h / 2;
        lat1 = cy + h / 2;
    }

    static MapArea home() {
        return new MapArea(0, HOME_LON, HOME_LAT);
    }

    /** The view the owner left the map at, or India. */
    static MapArea saved(Context context) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!p.contains("zoom")) return home();
        return new MapArea(p.getInt("zoom", 0), p.getFloat("lon", (float) HOME_LON), p.getFloat("lat", (float) HOME_LAT));
    }

    void save(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("zoom", zoom)
                .putFloat("lon", (float) centerLon()).putFloat("lat", (float) centerLat()).apply();
    }

    double centerLon() {
        return (lon0 + lon1) / 2;
    }

    double centerLat() {
        return (lat0 + lat1) / 2;
    }

    double lonSpan() {
        return lon1 - lon0;
    }

    double latSpan() {
        return lat1 - lat0;
    }

    MapArea zoomed(int by) {
        return new MapArea(zoom + by, centerLon(), centerLat());
    }

    /** Moved by dx, dy presses: right and up are positive. */
    MapArea panned(int dx, int dy) {
        return new MapArea(zoom, centerLon() + dx * PAN_STEP * lonSpan(), centerLat() + dy * PAN_STEP * latSpan());
    }

    boolean contains(double lat, double lon) {
        return lon >= lon0 && lon <= lon1 && lat >= lat0 && lat <= lat1;
    }

    float x(double lon, int width) {
        return (float) ((lon - lon0) / lonSpan() * width);
    }

    float y(double lat, int height) {
        return (float) ((lat1 - lat) / latSpan() * height);
    }

    /** A name for the area's cache folder. */
    String key() {
        return String.format(Locale.US, "z%d_%.3f_%.3f", zoom, centerLon(), centerLat());
    }

    /** "1×", "1.5×", … for the zoom label. */
    String label() {
        double f = SPANS[0] / SPANS[zoom];
        return (f == Math.rint(f) ? String.format(Locale.US, "%d×", (int) f) : String.format(Locale.US, "%.1f×", f));
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof MapArea && ((MapArea) o).key().equals(key());
    }

    @Override
    public int hashCode() {
        return key().hashCode();
    }
}
