package com.gathin.tvhome;

/**
 * Smooth spherical camera & zoom controller for the Home 3D Earth globe.
 * Handles clamped zoom bounds, shortest-arc longitude wrapping, zoom-scaled rotation sensitivity,
 * fly-to focus animations, and smooth full-globe overview reset.
 */
final class GlobeCameraController {

    static final float MIN_ZOOM = 1.0f;
    static final float MAX_ZOOM = 4.5f;
    static final float ZOOM_STEP_FACTOR = 1.38f;
    static final float FLY_TO_FRIEND_ZOOM = 2.75f;
    private static final float BASE_ROTATE_DEG = 20.0f;
    private static final double MIN_LAT = -82.0;
    private static final double MAX_LAT = 82.0;

    private final double defaultLat;
    private final double defaultLon;

    private double currentLat;
    private double currentLon;
    private float currentZoom;

    private double targetLat;
    private double targetLon;
    private float targetZoom;

    GlobeCameraController(double defaultLat, double defaultLon) {
        this.defaultLat = clampLat(defaultLat);
        this.defaultLon = wrapLon(defaultLon);
        this.currentLat = this.defaultLat;
        this.currentLon = this.defaultLon;
        this.currentZoom = MIN_ZOOM;
        this.targetLat = this.defaultLat;
        this.targetLon = this.defaultLon;
        this.targetZoom = MIN_ZOOM;
    }

    /** Rotation delta per step scales inversely with zoom: crisp slow motion close in, swift wide sweeps zoomed out. */
    static float rotationStepDegrees(float zoom) {
        return BASE_ROTATE_DEG / Math.max(MIN_ZOOM, zoom);
    }

    static double wrapLon(double lon) {
        double w = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        return w == -180.0 && lon > 0 ? 180.0 : w;
    }

    static double shortestLonDelta(double fromLon, double toLon) {
        return ((toLon - fromLon + 540.0) % 360.0 + 360.0) % 360.0 - 180.0;
    }

    static double clampLat(double lat) {
        return Math.max(MIN_LAT, Math.min(MAX_LAT, lat));
    }

    static float clampZoom(float zoom) {
        return Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom));
    }

    void flyTo(double lat, double lon, float zoom) {
        targetLat = clampLat(lat);
        targetLon = wrapLon(lon);
        targetZoom = clampZoom(zoom);
    }

    void zoomIn() {
        targetZoom = clampZoom(targetZoom * ZOOM_STEP_FACTOR);
    }

    void zoomOut() {
        float next = clampZoom(targetZoom / ZOOM_STEP_FACTOR);
        if (next <= 1.08f) next = MIN_ZOOM;
        targetZoom = next;
    }

    void panByUnits(double latSign, double lonSign) {
        float step = rotationStepDegrees(targetZoom);
        targetLat = clampLat(targetLat + latSign * step);
        targetLon = wrapLon(targetLon + lonSign * step);
    }

    void resetOverview() {
        targetLat = defaultLat;
        targetLon = defaultLon;
        targetZoom = MIN_ZOOM;
    }

    boolean isModifiedFromOverview() {
        if (targetZoom > MIN_ZOOM + 0.05f || currentZoom > MIN_ZOOM + 0.05f) return true;
        double dLat = Math.abs(targetLat - defaultLat);
        double dLon = Math.abs(shortestLonDelta(defaultLon, targetLon));
        return dLat > 2.0 || dLon > 2.0;
    }

    /**
     * Advances interpolation by {@code dtSeconds}. Returns true while further animation frames are needed.
     */
    boolean step(float dtSeconds) {
        float clampedDt = Math.max(0.001f, Math.min(0.05f, dtSeconds));
        double alpha = 1.0 - Math.exp(-9.5 * clampedDt);

        double dLat = targetLat - currentLat;
        double dLon = shortestLonDelta(currentLon, targetLon);
        float dZoom = targetZoom - currentZoom;

        boolean moving = Math.abs(dLat) > 0.02 || Math.abs(dLon) > 0.02 || Math.abs(dZoom) > 0.002f;
        if (!moving) {
            currentLat = targetLat;
            currentLon = targetLon;
            currentZoom = targetZoom;
            return false;
        }
        currentLat = clampLat(currentLat + dLat * alpha);
        currentLon = wrapLon(currentLon + dLon * alpha);
        currentZoom = clampZoom((float) (currentZoom + dZoom * alpha));
        return true;
    }

    double getCurrentLat() {
        return currentLat;
    }

    double getCurrentLon() {
        return currentLon;
    }

    float getCurrentZoom() {
        return currentZoom;
    }

    double getTargetLat() {
        return targetLat;
    }

    double getTargetLon() {
        return targetLon;
    }

    float getTargetZoom() {
        return targetZoom;
    }
}
