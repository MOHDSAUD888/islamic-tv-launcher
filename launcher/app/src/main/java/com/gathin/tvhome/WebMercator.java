package com.gathin.tvhome;

/**
 * Pure Web Mercator (EPSG:3857) projection helpers for the extreme-zoom Hybrid Satellite + Street map.
 * Matches standard 256px slippy tile coordinates used by ArcGIS / OSM tile servers.
 */
final class WebMercator {

    static final int TILE_SIZE = 256;
    static final float MIN_ZOOM = 3.0f;
    static final float MAX_ZOOM = 19.0f;
    private static final double MAX_LAT = 85.05112878;

    private WebMercator() {
    }

    static double clampLat(double lat) {
        return Math.max(-MAX_LAT, Math.min(MAX_LAT, lat));
    }

    static double wrapLng(double lng) {
        double w = ((lng + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        return w == -180.0 && lng > 0 ? 180.0 : w;
    }

    static double worldSizePx(double zoom) {
        return TILE_SIZE * Math.pow(2.0, zoom);
    }

    static double lngToWorldX(double lng, double zoom) {
        return (wrapLng(lng) + 180.0) / 360.0 * worldSizePx(zoom);
    }

    static double latToWorldY(double lat, double zoom) {
        double sinLat = Math.sin(Math.toRadians(clampLat(lat)));
        double y = 0.5 - Math.log((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * Math.PI);
        return y * worldSizePx(zoom);
    }

    static double worldXToLng(double wx, double zoom) {
        double size = worldSizePx(zoom);
        double wrapped = ((wx % size) + size) % size;
        return wrapped / size * 360.0 - 180.0;
    }

    static double worldYToLat(double wy, double zoom) {
        double size = worldSizePx(zoom);
        double n = Math.PI - 2.0 * Math.PI * (wy / size);
        return clampLat(Math.toDegrees(Math.atan(Math.sinh(n))));
    }

    static float[] projectToScreen(double lat, double lng,
                                   double centerLat, double centerLng, double zoom,
                                   int viewW, int viewH) {
        double cx = lngToWorldX(centerLng, zoom);
        double cy = latToWorldY(centerLat, zoom);
        double px = lngToWorldX(lng, zoom);
        double py = latToWorldY(lat, zoom);
        double size = worldSizePx(zoom);
        double dx = px - cx;
        if (dx > size * 0.5) dx -= size;
        if (dx < -size * 0.5) dx += size;
        double dy = py - cy;
        return new float[]{(float) (viewW * 0.5 + dx), (float) (viewH * 0.5 + dy)};
    }
}
