package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FriendLocationPlatformTest {

    @Test
    public void statusIconVisibilityHidesOfflineAndUnknownOnlyForIos() {
        assertTrue(GlassDevicesCard.shouldShowStatusIcon("ios", 1));
        assertFalse(GlassDevicesCard.shouldShowStatusIcon("ios", 0));
        assertFalse(GlassDevicesCard.shouldShowStatusIcon("ios", -1));

        assertTrue(GlassDevicesCard.shouldShowStatusIcon("android", 1));
        assertTrue(GlassDevicesCard.shouldShowStatusIcon("android", 0));
        assertTrue(GlassDevicesCard.shouldShowStatusIcon("android", -1));
        assertTrue(GlassDevicesCard.shouldShowStatusIcon("", 0));
    }

    @Test
    public void resolvePlatformAcceptsExplicitAndFallsBackForAndroidRinger() {
        assertEquals("android", FriendLocation.resolvePlatform("android", ""));
        assertEquals("android", FriendLocation.resolvePlatform("  ANDROID ", ""));
        assertEquals("ios", FriendLocation.resolvePlatform("ios", ""));
        assertEquals("ios", FriendLocation.resolvePlatform("iPhone", ""));
        assertEquals("ios", FriendLocation.resolvePlatform("iPad", ""));
        assertEquals("ios", FriendLocation.resolvePlatform("apple", ""));
        assertEquals("ios", FriendLocation.resolvePlatform("ios", "silent"));
        assertEquals("android", FriendLocation.resolvePlatform("", "normal"));
        assertEquals("android", FriendLocation.resolvePlatform(null, "vibrate"));
        assertEquals("", FriendLocation.resolvePlatform("", ""));
        assertEquals("", FriendLocation.resolvePlatform("unknown", ""));
    }

    @Test
    public void constructorStoresNormalizedPlatform() {
        FriendLocation ios = new FriendLocation(
                "u1", "Saud", "", "😎", "auto",
                26.8, 80.9, 0.0, 0.0, 10.0, 88,
                -1, "", 1, "", 1, 0, 1,
                true, 1000L, "dev1", "iOS"
        );
        assertEquals("ios", ios.platform);

        FriendLocation legacyAndroid = new FriendLocation(
                "u2", "Aarav", "", "🦁", "bike",
                26.8, 80.9, 0.0, 0.0, 10.0, 75,
                1, "Buds", 0, "silent", 1, 1, 1,
                true, 1000L, "dev2"
        );
        assertEquals("android", legacyAndroid.platform);
    }
}
