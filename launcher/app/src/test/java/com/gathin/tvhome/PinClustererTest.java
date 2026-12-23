package com.gathin.tvhome;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * JVM unit tests verifying spherical projection parity, zoom bounds, inverse pin scaling,
 * proximity clustering, and smooth camera sensitivity scaling.
 */
public class PinClustererTest {

    @Test
    public void projectCenterAndOppositeHemisphere() {
        PinClusterer.ProjectedPoint center = PinClusterer.project(
                26.85, 80.95, 26.85, 80.95, 640f, 335f, 245f, 1.0f);
        assertNotNull(center);
        assertEquals(640f, center.screenX, 0.5f);
        assertEquals(335f, center.screenY, 0.5f);
        assertEquals(1.0f, center.cosc, 0.001f);

        PinClusterer.ProjectedPoint farSide = PinClusterer.project(
                -26.85, -99.05, 26.85, 80.95, 640f, 335f, 245f, 1.0f);
        assertNull(farSide);
    }

    @Test
    public void inverseDistancePinScaleRemainsBounded() {
        float overview = PinClusterer.pinScaleForZoom(1.0f);
        float mid = PinClusterer.pinScaleForZoom(2.5f);
        float max = PinClusterer.pinScaleForZoom(4.5f);

        assertTrue(overview > mid);
        assertTrue(mid > max);
        assertTrue(max >= 0.70f);
        assertTrue(overview <= 1.05f);
    }

    @Test
    public void proximityClusterMergesZoomedOutAndSplitsZoomedIn() {
        FriendLocation a = new FriendLocation("u1", "Aarav", "", 26.8467, 80.9462, true, 1000L);
        FriendLocation b = new FriendLocation("u2", "Zoya", "", 27.1767, 78.0081, true, 1000L);
        List<FriendLocation> friends = Arrays.asList(a, b);

        // Overview 1.0x (~290 km apart = ~11px on 720p globe -> merges within 58px radius)
        List<PinClusterer.MarkerItem> clustered = PinClusterer.cluster(
                friends, 26.85, 80.95, 640f, 335f, 245f, 1.0f, 1280, 720, 58f);
        assertEquals(1, clustered.size());
        assertTrue(clustered.get(0).isCluster());
        assertEquals("+2", clustered.get(0).badgeText());

        // Zoomed in past UNCLUSTER_ZOOM -> expands into individual pins
        List<PinClusterer.MarkerItem> expanded = PinClusterer.cluster(
                friends, 26.85, 80.95, 640f, 335f, 245f, 3.5f, 1280, 720, 58f);
        assertEquals(2, expanded.size());
        assertFalse(expanded.get(0).isCluster());
        assertFalse(expanded.get(1).isCluster());
    }

    @Test
    public void cameraZoomClampingAndSensitivityScaling() {
        GlobeCameraController cam = new GlobeCameraController(14.85, 80.95);
        for (int i = 0; i < 10; i++) cam.zoomIn();
        assertEquals(GlobeCameraController.MAX_ZOOM, cam.getTargetZoom(), 0.001f);

        float closeStep = GlobeCameraController.rotationStepDegrees(cam.getTargetZoom());
        cam.resetOverview();
        assertEquals(GlobeCameraController.MIN_ZOOM, cam.getTargetZoom(), 0.001f);
        float wideStep = GlobeCameraController.rotationStepDegrees(cam.getTargetZoom());

        assertTrue(wideStep > closeStep * 3f);
    }

    @Test
    public void handlesShortestLongitudeWrapAndReset() {
        double delta = GlobeCameraController.shortestLonDelta(170.0, -170.0);
        assertEquals(20.0, delta, 0.001);

        GlobeCameraController cam = new GlobeCameraController(15.0, 80.0);
        assertFalse(cam.isModifiedFromOverview());
        cam.flyTo(35.6762, 139.6503, 2.75f);
        assertTrue(cam.isModifiedFromOverview());
        cam.resetOverview();
        for (int i = 0; i < 120; i++) cam.step(0.016f);
        assertFalse(cam.isModifiedFromOverview());
        assertEquals(15.0, cam.getCurrentLat(), 0.05);
        assertEquals(80.0, cam.getCurrentLon(), 0.05);
        assertEquals(Collections.<FriendLocation>emptyList(), Collections.<FriendLocation>emptyList());
    }

    @Test
    public void webMercatorRoundTripAndExtremeZoomProjection() {
        double wx = WebMercator.lngToWorldX(80.9019, 17.0);
        double wy = WebMercator.latToWorldY(26.8603, 17.0);
        assertEquals(80.9019, WebMercator.worldXToLng(wx, 17.0), 0.0001);
        assertEquals(26.8603, WebMercator.worldYToLat(wy, 17.0), 0.0001);

        float[] center = WebMercator.projectToScreen(26.8603, 80.9019, 26.8603, 80.9019, 18.0, 1280, 720);
        assertEquals(640f, center[0], 0.5f);
        assertEquals(360f, center[1], 0.5f);
    }

    @Test
    public void vehicleEmojiAndHaversineSpeedWork() {
        assertEquals("", FriendLocation.vehicleEmoji(0.0, "auto"));
        assertEquals("\uD83D\uDEB6", FriendLocation.vehicleEmoji(7.0, "auto"));
        assertEquals("\uD83D\uDEB2", FriendLocation.vehicleEmoji(16.0, "auto"));
        assertEquals("\uD83C\uDFCD", FriendLocation.vehicleEmoji(38.0, "auto"));
        assertEquals("\uD83D\uDE97", FriendLocation.vehicleEmoji(72.0, "auto"));
        assertEquals("\uD83D\uDEF5", FriendLocation.vehicleEmoji(28.0, "scooter"));

        double est = FriendLocation.estimateSpeedKmh(26.8600, 80.9000, 0L, 26.8690, 80.9000, 100_000L);
        assertTrue(est > 30.0 && est < 45.0);
        assertEquals(0.0, FriendLocation.estimateSpeedKmh(
                26.86000, 80.90000, 0L, 26.86015, 80.90000, 10_000L, 0.0), 0.001);
        assertEquals(0.0, FriendLocation.estimateSpeedKmh(
                26.86000, 80.90000, 0L, 26.86025, 80.90000, 15_000L, 35.0), 0.001);
        double realEst = FriendLocation.estimateSpeedKmh(
                26.86000, 80.90000, 0L, 26.86045, 80.90000, 10_000L, 20.0);
        assertTrue(realEst > 15.0 && realEst < 22.0);
        assertTrue(FriendLocation.isIndoorDrift(10.0, 5.5, 12.0));
        assertTrue(FriendLocation.isIndoorDrift(25.0, 6.0, 35.0));
        assertFalse(FriendLocation.isIndoorDrift(25.0, 12.0, 35.0));
        assertFalse(FriendLocation.isIndoorDrift(40.0, 6.0, 20.0));
    }

    @Test
    public void vehicleAlertTypeDetectsScooterAndCarWithoutWalkingNoise() {
        assertEquals("", FriendLocation.vehicleAlertType(0.0, "auto"));
        assertEquals("", FriendLocation.vehicleAlertType(6.0, "scooter"));
        assertEquals("", FriendLocation.vehicleAlertType(11.9, "car"));
        assertEquals("scooter", FriendLocation.vehicleAlertType(12.0, "scooter"));
        assertEquals("scooter", FriendLocation.vehicleAlertType(28.0, "SCOOTER"));
        assertEquals("car", FriendLocation.vehicleAlertType(12.0, "car"));
        assertEquals("car", FriendLocation.vehicleAlertType(42.0, "CAR"));
        assertEquals("", FriendLocation.vehicleAlertType(40.0, "bike"));
        assertEquals("", FriendLocation.vehicleAlertType(20.0, "cycle"));
        assertEquals("", FriendLocation.vehicleAlertType(18.0, "auto"));
        assertEquals("vehicle", FriendLocation.vehicleAlertType(22.0, "auto"));
        assertEquals("vehicle", FriendLocation.vehicleAlertType(54.9, "auto"));
        assertEquals("car", FriendLocation.vehicleAlertType(55.0, "auto"));
        assertEquals("", FriendLocation.vehicleAlertType(Double.NaN, "car"));
        assertEquals("", FriendLocation.vehicleAlertType(Double.POSITIVE_INFINITY, "scooter"));
    }

    @Test
    public void deduplicateByDeviceIdKeepsNewestAndPreservesDistinctOrLegacyEntries() {
        FriendLocation oldSaud = new FriendLocation("uid_old", "Saud", "", "\uD83D\uDE0E", "auto",
                26.85, 80.95, 0, 0, 10, 100, -1, "", 1, "normal", 1, 1, 1, true, 1000L, "dev_1");
        FriendLocation newSaud = new FriendLocation("uid_new", "Saud", "", "\uD83D\uDE20", "auto",
                26.86, 80.96, 0, 0, 10, 72, -1, "", 0, "normal", 1, 1, 1, true, 5000L, "DEV_1");
        FriendLocation otherSaud = new FriendLocation("uid_other", "Saud", "", "\uD83D\uDE0A", "auto",
                26.87, 80.97, 0, 0, 10, 80, -1, "", 0, "normal", 1, 1, 1, true, 4000L, "dev_2");
        FriendLocation legacy = new FriendLocation("uid_leg", "Arfat", "", "\uD83D\uDE0A", "auto",
                26.88, 80.98, 0, 0, 10, 76, -1, "", 1, "normal", -1, -1, -1, true, 2000L, "");

        List<FriendLocation> out = FriendLocation.deduplicateByDeviceId(
                Arrays.asList(oldSaud, newSaud, otherSaud, legacy));
        assertEquals(3, out.size());
        assertTrue(out.contains(newSaud));
        assertFalse(out.contains(oldSaud));
        assertTrue(out.contains(otherSaud));
        assertTrue(out.contains(legacy));
    }
}
