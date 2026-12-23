package com.gathin.tvhome;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Projects spherical friend coordinates onto the orthographic TV Earth globe (matching {@link Earth.View#project})
 * and performs zoom-aware screen-space proximity clustering and inverse distance marker scaling.
 */
final class PinClusterer {

    /** Zoom level above which all pins expand individually regardless of proximity. */
    static final float UNCLUSTER_ZOOM = 3.1f;

    /** Projected globe point on screen, or null when occluded on the far hemisphere. */
    static final class ProjectedPoint {
        final float screenX;
        final float screenY;
        final float cosc;

        ProjectedPoint(float screenX, float screenY, float cosc) {
            this.screenX = screenX;
            this.screenY = screenY;
            this.cosc = cosc;
        }
    }

    /** Either a single friend marker or a collapsed cluster of nearby friends. */
    static final class MarkerItem {
        final List<FriendLocation> friends;
        final double centroidLat;
        final double centroidLng;
        final float screenX;
        final float screenY;
        final float cosc;

        MarkerItem(List<FriendLocation> friends, double centroidLat, double centroidLng,
                   float screenX, float screenY, float cosc) {
            this.friends = Collections.unmodifiableList(new ArrayList<>(friends));
            this.centroidLat = centroidLat;
            this.centroidLng = centroidLng;
            this.screenX = screenX;
            this.screenY = screenY;
            this.cosc = cosc;
        }

        boolean isCluster() {
            return friends.size() > 1;
        }

        FriendLocation primary() {
            return friends.get(0);
        }

        String badgeText() {
            return "+" + friends.size();
        }
    }

    private PinClusterer() {
    }

    /**
     * Converts geographic latitude/longitude into screen coordinates matching {@link Earth.View#project}.
     * Returns null when the point sits on the back side of the globe ({@code cosc < 0}).
     */
    static ProjectedPoint project(double lat, double lon, double centerLat, double centerLon,
                                  float globeCenterX, float globeCenterY, float baseRadiusPx, float zoom) {
        double phi = Math.toRadians(centerLat);
        double lam = Math.toRadians(centerLon);
        double la = Math.toRadians(lat);
        double lo = Math.toRadians(lon);
        double cosc = Math.sin(phi) * Math.sin(la) + Math.cos(phi) * Math.cos(la) * Math.cos(lo - lam);
        if (cosc < 0.0) return null;
        double u = Math.cos(la) * Math.sin(lo - lam);
        double v = Math.cos(phi) * Math.sin(la) - Math.sin(phi) * Math.cos(la) * Math.cos(lo - lam);
        double radius = baseRadiusPx * Math.max(1.0f, zoom);
        return new ProjectedPoint(
                (float) (globeCenterX + u * radius),
                (float) (globeCenterY - v * radius),
                (float) cosc
        );
    }

    /**
     * Inverse distance scaling factor for Bitmoji pins so markers stay crisp and proportionate
     * without obscuring close-up map terrain when zoomed in.
     */
    static float pinScaleForZoom(float zoom) {
        double raw = 1.04 / Math.pow(Math.max(1.0f, zoom), 0.25);
        return (float) Math.max(0.70, Math.min(1.05, raw));
    }

    /**
     * Projects active friends and clusters nearby points within {@code baseClusterDistPx} when zoomed out,
     * smoothly splitting into individual pins as {@code zoom} approaches {@link #UNCLUSTER_ZOOM}.
     */
    static List<MarkerItem> cluster(List<FriendLocation> friends,
                                    double centerLat, double centerLon,
                                    float globeCenterX, float globeCenterY,
                                    float baseRadiusPx, float zoom,
                                    int viewWidth, int viewHeight,
                                    float baseClusterDistPx) {
        if (friends == null || friends.isEmpty() || baseRadiusPx <= 0f) {
            return Collections.emptyList();
        }
        List<ProjectedEntry> visible = new ArrayList<>();
        float margin = Math.max(48f, baseClusterDistPx);
        for (FriendLocation f : friends) {
            if (f == null || !f.sharingLocation || !f.hasValidCoordinates()) continue;
            ProjectedPoint pt = project(f.lat, f.lng, centerLat, centerLon, globeCenterX, globeCenterY, baseRadiusPx, zoom);
            if (pt == null) continue;
            if (viewWidth > 0 && (pt.screenX < -margin || pt.screenX > viewWidth + margin)) continue;
            if (viewHeight > 0 && (pt.screenY < -margin || pt.screenY > viewHeight + margin)) continue;
            visible.add(new ProjectedEntry(f, pt));
        }
        if (visible.isEmpty()) return Collections.emptyList();

        // Smoothly shrink clustering radius as the camera zooms in; disable past UNCLUSTER_ZOOM.
        float effectiveDist = 0f;
        if (zoom < UNCLUSTER_ZOOM && baseClusterDistPx > 0f) {
            float t = Math.max(0f, Math.min(1f, (zoom - 1.0f) / (UNCLUSTER_ZOOM - 1.0f)));
            effectiveDist = baseClusterDistPx * (1.0f - 0.55f * t);
        }
        float distSqLimit = effectiveDist * effectiveDist;

        boolean[] used = new boolean[visible.size()];
        List<MarkerItem> result = new ArrayList<>();
        for (int i = 0; i < visible.size(); i++) {
            if (used[i]) continue;
            used[i] = true;
            ProjectedEntry seed = visible.get(i);
            List<FriendLocation> group = new ArrayList<>();
            group.add(seed.friend);

            if (distSqLimit > 0f) {
                for (int j = i + 1; j < visible.size(); j++) {
                    if (used[j]) continue;
                    ProjectedEntry cand = visible.get(j);
                    float dx = cand.point.screenX - seed.point.screenX;
                    float dy = cand.point.screenY - seed.point.screenY;
                    if (dx * dx + dy * dy <= distSqLimit) {
                        used[j] = true;
                        group.add(cand.friend);
                    }
                }
            }

            if (group.size() == 1) {
                result.add(new MarkerItem(group, seed.friend.lat, seed.friend.lng,
                        seed.point.screenX, seed.point.screenY, seed.point.cosc));
            } else {
                double[] centroid = sphericalCentroid(group);
                ProjectedPoint cPt = project(centroid[0], centroid[1], centerLat, centerLon,
                        globeCenterX, globeCenterY, baseRadiusPx, zoom);
                float sx = cPt != null ? cPt.screenX : seed.point.screenX;
                float sy = cPt != null ? cPt.screenY : seed.point.screenY;
                float cosc = cPt != null ? cPt.cosc : seed.point.cosc;
                result.add(new MarkerItem(group, centroid[0], centroid[1], sx, sy, cosc));
            }
        }
        return result;
    }

    /** Anti-meridian-safe 3D spherical mean of a friend group. */
    private static double[] sphericalCentroid(List<FriendLocation> group) {
        double sx = 0, sy = 0, sz = 0;
        for (FriendLocation f : group) {
            double la = Math.toRadians(f.lat);
            double lo = Math.toRadians(f.lng);
            sx += Math.cos(la) * Math.cos(lo);
            sy += Math.cos(la) * Math.sin(lo);
            sz += Math.sin(la);
        }
        double len = Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (len < 1e-6) {
            FriendLocation first = group.get(0);
            return new double[]{first.lat, first.lng};
        }
        double cLat = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, sz / len))));
        double cLon = Math.toDegrees(Math.atan2(sy, sx));
        return new double[]{cLat, cLon};
    }

    private static final class ProjectedEntry {
        final FriendLocation friend;
        final ProjectedPoint point;

        ProjectedEntry(FriendLocation friend, ProjectedPoint point) {
            this.friend = friend;
            this.point = point;
        }
    }
}
