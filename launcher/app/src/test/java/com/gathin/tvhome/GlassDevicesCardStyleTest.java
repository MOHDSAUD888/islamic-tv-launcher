package com.gathin.tvhome;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM acceptance tests for the dark frosted Liquid Glass Device Section tokens
 * ({@link DeviceGlassDrawables}) and state/focus helpers ({@link GlassDevicesCard}).
 */
public class GlassDevicesCardStyleTest {

    private static final int NEON_SNAPCHAT_YELLOW = 0xFFFFFC00;

    private static void assertNoNeonYellow(String label, int[] colors) {
        assertTrue(label + " must be non-empty", colors != null && colors.length > 0);
        for (int c : colors) {
            assertNotEquals(label + " must not use neon yellow", NEON_SNAPCHAT_YELLOW, c);
            assertNotEquals(label + " must not use FFFC00 RGB", 0x00FFFC00, c & 0x00FFFFFF);
        }
    }

    private static double luminance(int argb) {
        double r = ((argb >> 16) & 0xFF) / 255.0;
        double g = ((argb >> 8) & 0xFF) / 255.0;
        double b = (argb & 0xFF) / 255.0;
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    @Test
    public void tokensContainNoNeonYellowAndKeepInwardGlowInset() {
        assertTrue("Inward glow inset must be positive", DeviceGlassDrawables.glowInsetDp() > 0f);
        assertNoNeonYellow("cardBody", DeviceGlassDrawables.cardBodyColors());

        int[] rowStates = {
                DeviceGlassDrawables.ROW_STATE_UNFOCUSED,
                DeviceGlassDrawables.ROW_STATE_ROW_FOCUSED,
                DeviceGlassDrawables.ROW_STATE_CHILD_FOCUSED
        };
        for (int state : rowStates) {
            assertNoNeonYellow("rowBody:" + state, DeviceGlassDrawables.rowBodyColors(state));
            assertNoNeonYellow("rowRim:" + state, DeviceGlassDrawables.rowRimColors(state));
        }

        int[] variants = {
                DeviceGlassDrawables.VARIANT_NEUTRAL,
                DeviceGlassDrawables.VARIANT_MARK,
                DeviceGlassDrawables.VARIANT_TRACK,
                DeviceGlassDrawables.VARIANT_FRIEND
        };
        boolean[] bools = {false, true};
        for (int variant : variants) {
            for (boolean active : bools) {
                for (boolean focused : bools) {
                    String tag = "v=" + variant + ",active=" + active + ",focused=" + focused;
                    assertNoNeonYellow("pillBody:" + tag,
                            DeviceGlassDrawables.pillBodyColors(variant, active, focused));
                    assertNoNeonYellow("pillRim:" + tag,
                            DeviceGlassDrawables.pillRimColors(variant, active, focused));
                    int ink = DeviceGlassDrawables.pillInkColor(variant, active, focused);
                    assertNotEquals("pillInk:" + tag, NEON_SNAPCHAT_YELLOW, ink);
                    assertNotEquals("pillInk RGB:" + tag, 0x00FFFC00, ink & 0x00FFFFFF);
                }
            }
        }

        assertNotEquals(NEON_SNAPCHAT_YELLOW, DeviceGlassDrawables.speedTextColor());
        assertEquals(0xFF6BE3FF, DeviceGlassDrawables.speedTextColor());
        int fresh = DeviceGlassDrawables.statusColor(true, false);
        int idle = DeviceGlassDrawables.statusColor(false, false);
        int stale = DeviceGlassDrawables.statusColor(false, true);
        assertNotEquals(fresh, idle);
        assertNotEquals(idle, stale);
        assertNotEquals(fresh, stale);
    }

    @Test
    public void rowStatesHaveDistinctBodyAndRimTokens() {
        int[] unBody = DeviceGlassDrawables.rowBodyColors(DeviceGlassDrawables.ROW_STATE_UNFOCUSED);
        int[] rowBody = DeviceGlassDrawables.rowBodyColors(DeviceGlassDrawables.ROW_STATE_ROW_FOCUSED);
        int[] childBody = DeviceGlassDrawables.rowBodyColors(DeviceGlassDrawables.ROW_STATE_CHILD_FOCUSED);
        assertFalse(Arrays.equals(unBody, rowBody));
        assertFalse(Arrays.equals(rowBody, childBody));
        assertFalse(Arrays.equals(unBody, childBody));

        int[] unRim = DeviceGlassDrawables.rowRimColors(DeviceGlassDrawables.ROW_STATE_UNFOCUSED);
        int[] rowRim = DeviceGlassDrawables.rowRimColors(DeviceGlassDrawables.ROW_STATE_ROW_FOCUSED);
        int[] childRim = DeviceGlassDrawables.rowRimColors(DeviceGlassDrawables.ROW_STATE_CHILD_FOCUSED);
        assertFalse(Arrays.equals(unRim, rowRim));
        assertFalse(Arrays.equals(rowRim, childRim));
        assertFalse(Arrays.equals(unRim, childRim));
    }

    @Test
    public void pillStatesAndInkPolarityAreDistinctAcrossAllVariants() {
        int[] variants = {
                DeviceGlassDrawables.VARIANT_NEUTRAL,
                DeviceGlassDrawables.VARIANT_MARK,
                DeviceGlassDrawables.VARIANT_TRACK,
                DeviceGlassDrawables.VARIANT_FRIEND
        };
        for (int variant : variants) {
            int[] idleBody = DeviceGlassDrawables.pillBodyColors(variant, false, false);
            int[] activeBody = DeviceGlassDrawables.pillBodyColors(variant, true, false);
            int[] focusBody = DeviceGlassDrawables.pillBodyColors(variant, false, true);
            assertFalse("Idle vs active body for variant " + variant, Arrays.equals(idleBody, activeBody));
            assertFalse("Idle vs focus body for variant " + variant, Arrays.equals(idleBody, focusBody));
            assertFalse("Active vs focus body for variant " + variant, Arrays.equals(activeBody, focusBody));

            int[] idleRim = DeviceGlassDrawables.pillRimColors(variant, false, false);
            int[] activeRim = DeviceGlassDrawables.pillRimColors(variant, true, false);
            int[] focusRim = DeviceGlassDrawables.pillRimColors(variant, false, true);
            int[] activeFocusRim = DeviceGlassDrawables.pillRimColors(variant, true, true);
            assertFalse("Idle vs active rim for variant " + variant,
                    Arrays.equals(idleRim, activeRim));
            assertFalse("Focus vs active+focus rim for variant " + variant,
                    Arrays.equals(focusRim, activeFocusRim));

            int idleInk = DeviceGlassDrawables.pillInkColor(variant, false, false);
            int activeInk = DeviceGlassDrawables.pillInkColor(variant, true, false);
            int focusInk = DeviceGlassDrawables.pillInkColor(variant, false, true);
            int activeFocusInk = DeviceGlassDrawables.pillInkColor(variant, true, true);

            assertTrue("Unfocused pill ink must be bright on dark glass", luminance(idleInk) > 0.70);
            assertTrue("Active unfocused pill ink must be bright on dark glass", luminance(activeInk) > 0.70);
            assertTrue("Focused pill ink must be dark midnight on frost crystal", luminance(focusInk) < 0.10);
            assertEquals("Active+focused shares dark midnight ink", focusInk, activeFocusInk);
        }
    }

    @Test
    public void compactAgeFormatsBoundaries() {
        long now = 1_000_000_000L;
        assertEquals("--", GlassDevicesCard.compactAge(0L, now));
        assertEquals("--", GlassDevicesCard.compactAge(-5L, now));
        assertEquals("now", GlassDevicesCard.compactAge(now - 30_000L, now));
        assertEquals("now", GlassDevicesCard.compactAge(now - 89_000L, now));
        assertEquals("1m", GlassDevicesCard.compactAge(now - 90_000L, now));
        assertEquals("12m", GlassDevicesCard.compactAge(now - 12 * 60_000L, now));
        assertEquals("2h", GlassDevicesCard.compactAge(now - 2 * 3600_000L, now));
        assertEquals("3d", GlassDevicesCard.compactAge(now - 3 * 86_400_000L, now));
    }

    @Test
    public void statusIconVisibilityPreservesIosContract() {
        assertTrue(GlassDevicesCard.shouldShowStatusIcon("ios", 1));
        assertFalse(GlassDevicesCard.shouldShowStatusIcon("ios", 0));
        assertFalse(GlassDevicesCard.shouldShowStatusIcon("ios", -1));
        assertTrue(GlassDevicesCard.shouldShowStatusIcon("android", 1));
        assertTrue(GlassDevicesCard.shouldShowStatusIcon("android", 0));
        assertTrue(GlassDevicesCard.shouldShowStatusIcon("android", -1));
    }

    @Test
    public void focusRestoreGuardsPreventHiddenOrNonInteractiveFocusStealing() {
        assertFalse(GlassDevicesCard.shouldPostFocusRestore(false, true, 0, 5));
        assertFalse(GlassDevicesCard.shouldPostFocusRestore(true, false, 0, 5));
        assertFalse(GlassDevicesCard.shouldPostFocusRestore(true, true, -1, 5));
        assertFalse(GlassDevicesCard.shouldPostFocusRestore(true, true, 0, 0));
        assertTrue(GlassDevicesCard.shouldPostFocusRestore(true, true, 2, 5));

        assertEquals(-1, GlassDevicesCard.resolveRestoredRowIndex(-1, 5));
        assertEquals(-1, GlassDevicesCard.resolveRestoredRowIndex(0, 0));
        assertEquals(1, GlassDevicesCard.resolveRestoredRowIndex(1, 5));
        assertEquals(2, GlassDevicesCard.resolveRestoredRowIndex(4, 3));
    }

    @Test
    public void scrollTargetAndHintHelpersHandleBounds() {
        // Row fully visible -> keep scrollY unchanged.
        assertEquals(0, GlassDevicesCard.computeScrollTargetY(0, 300, 10, 66, 4));
        // Row below viewport -> scroll down just enough including bottom pad.
        assertEquals(112, GlassDevicesCard.computeScrollTargetY(0, 300, 352, 408, 4));
        // Row above viewport -> scroll up to include top pad, clamped at 0.
        assertEquals(60, GlassDevicesCard.computeScrollTargetY(120, 300, 64, 120, 4));
        assertEquals(0, GlassDevicesCard.computeScrollTargetY(40, 300, 2, 58, 4));
        // Zero viewport -> preserve non-negative scrollY.
        assertEquals(25, GlassDevicesCard.computeScrollTargetY(25, 0, 100, 156, 4));

        assertEquals("1\u20135 of 6  \u2193", GlassDevicesCard.scrollHintText(6, 1, 5));
        assertEquals("2\u20136 of 6  \u2191", GlassDevicesCard.scrollHintText(6, 2, 6));
        assertEquals("2\u20136 of 8  \u2195", GlassDevicesCard.scrollHintText(8, 2, 6));
        assertEquals("1\u20135 of 5", GlassDevicesCard.scrollHintText(5, 1, 5));
        assertEquals("", GlassDevicesCard.scrollHintText(0, 1, 0));
    }
}
