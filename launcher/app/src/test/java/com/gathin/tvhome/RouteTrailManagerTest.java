package com.gathin.tvhome;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RouteTrailManagerTest {

    @Test
    public void buildOsrmMatchUrlUsesLonLatOrderAndClampsRadiuses() {
        List<RouteTrailManager.RawPoint> pts = Arrays.asList(
                new RouteTrailManager.RawPoint(1, 26.860259, 80.901867, 5.0),
                new RouteTrailManager.RawPoint(2, 26.860850, 80.902500, 0.0),
                new RouteTrailManager.RawPoint(3, 26.861500, 80.903100, 120.0)
        );
        String url = RouteTrailManager.buildOsrmMatchUrl(pts);
        assertTrue(url.startsWith("https://router.project-osrm.org/match/v1/driving/"));
        assertTrue(url.contains("80.901867,26.860259;80.902500,26.860850;80.903100,26.861500"));
        assertTrue(url.contains("overview=full&geometries=geojson&gaps=ignore&radiuses=15;25;35"));
    }

    @Test
    public void parseOsrmMatchCoordinatesSwapsLonLatAndIgnoresTracepoints() {
        String sample = "{"
                + "\"code\":\"Ok\","
                + "\"matchings\":["
                + "{\"confidence\":0.9,\"geometry\":{\"coordinates\":[[80.901867,26.860259],[80.902100,26.860500]],\"type\":\"LineString\"}},"
                + "{\"confidence\":0.8,\"geometry\":{\"coordinates\":[[80.902500,26.860900],[80.903000,26.861200]],\"type\":\"LineString\"}}"
                + "],"
                + "\"tracepoints\":[{\"location\":[80.999999,26.999999]}]"
                + "}";
        List<double[]> parsed = RouteTrailManager.parseOsrmMatchCoordinates(sample);
        assertEquals(4, parsed.size());
        assertEquals(26.860259, parsed.get(0)[0], 1e-6);
        assertEquals(80.901867, parsed.get(0)[1], 1e-6);
        assertEquals(26.861200, parsed.get(3)[0], 1e-6);
        assertEquals(80.903000, parsed.get(3)[1], 1e-6);

        assertTrue(RouteTrailManager.parseOsrmMatchCoordinates("{\"code\":\"NoMatch\"}").isEmpty());
        assertTrue(RouteTrailManager.parseOsrmMatchCoordinates("").isEmpty());
    }

    @Test
    public void noiseFilterRejectsCoarseSpikeUnlessLargeJump() {
        RouteTrailManager mgr = new RouteTrailManager(false);
        long t = 1_000_000L;
        mgr.onLocation("u1", 26.860000, 80.900000, 25.0, 8.0, t, null);
        // Accurate 20m move -> accepted
        mgr.onLocation("u1", 26.860180, 80.900000, 25.0, 10.0, t + 1_000L, null);
        // Coarse 120m accuracy spike moving only ~50m -> rejected
        mgr.onLocation("u1", 26.860600, 80.900400, 25.0, 120.0, t + 2_000L, null);

        List<double[]> pts = mgr.getDisplayPoints("u1", 0, 0, false, t + 2_000L);
        assertEquals(2, pts.size());
        assertEquals(26.860180, pts.get(1)[0], 1e-6);

        // Coarse fix jumping ~500m (> 300m threshold) -> accepted so recovery works after GPS tunnel
        mgr.onLocation("u1", 26.865000, 80.900000, 30.0, 120.0, t + 5_000L, null);
        assertEquals(3, mgr.getDisplayPoints("u1", 0, 0, false, t + 5_000L).size());
    }

    @Test
    public void trailExpiresAfterThreeMinutesStationaryWithSmoothFade() {
        RouteTrailManager mgr = new RouteTrailManager(false);
        long t0 = 5_000_000L;
        mgr.onLocation("u1", 26.860000, 80.900000, 20.0, 5.0, t0, null);
        mgr.onLocation("u1", 26.860200, 80.900000, 20.0, 5.0, t0 + 1_000L, null);
        long stoppedAt = t0 + 1_000L;

        // Stationary jitter (< 8m and speed < 4 km/h) must NOT refresh expiry timer.
        mgr.onLocation("u1", 26.860220, 80.900000, 0.5, 5.0, stoppedAt + 60_000L, null);

        assertEquals(1.0f, mgr.alphaFactor("u1", stoppedAt + 165_000L), 0.01f);
        assertEquals(0.5f, mgr.alphaFactor("u1", stoppedAt + 172_500L), 0.02f);
        assertTrue(mgr.hasFadingTrails(stoppedAt + 172_500L));
        assertEquals(0.0f, mgr.alphaFactor("u1", stoppedAt + 180_000L), 0.001f);

        assertTrue(mgr.pruneExpired(stoppedAt + 180_000L));
        assertFalse(mgr.pruneExpired(stoppedAt + 181_000L));
        assertTrue(mgr.getDisplayPoints("u1", 0, 0, false, stoppedAt + 180_000L).isEmpty());
    }

    @Test
    public void teleportJumpResetsPreviousTrail() {
        RouteTrailManager mgr = new RouteTrailManager(false);
        long t0 = 1_000_000L;
        mgr.onLocation("u1", 26.860000, 80.900000, 20.0, 5.0, t0, null);
        mgr.onLocation("u1", 26.860200, 80.900000, 20.0, 5.0, t0 + 1_000L, null);
        // > 2 km jump resets trail cleanly to the new single anchor point
        mgr.onLocation("u1", 26.890000, 80.900000, 20.0, 5.0, t0 + 2_000L, null);
        assertTrue(mgr.getDisplayPoints("u1", 0, 0, false, t0 + 2_000L).isEmpty());
        // Next point begins the new trail cleanly
        mgr.onLocation("u1", 26.890200, 80.900000, 20.0, 5.0, t0 + 3_000L, null);
        List<double[]> pts = mgr.getDisplayPoints("u1", 0, 0, false, t0 + 3_000L);
        assertEquals(2, pts.size());
        assertEquals(26.890000, pts.get(0)[0], 1e-6);
    }
}
