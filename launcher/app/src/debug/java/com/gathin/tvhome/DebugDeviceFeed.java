package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic 6-device debug feed activated only when {@link EarthActivity} is launched with
 * {@code --ez debug_devices true} for Android TV emulator and screenshot verification.
 */
final class DebugDeviceFeed {

    private static final String EXTRA_DEBUG_DEVICES = "debug_devices";

    private DebugDeviceFeed() {
    }

    static List<FriendLocation> maybeLoad(Context ctx) {
        if (!(ctx instanceof Activity)) return null;
        Intent intent = ((Activity) ctx).getIntent();
        if (intent == null || !intent.getBooleanExtra(EXTRA_DEBUG_DEVICES, false)) {
            return null;
        }

        long now = System.currentTimeMillis();
        double baseLat = Salah.lat(ctx);
        double baseLon = Salah.lon(ctx);

        List<FriendLocation> list = new ArrayList<>(6);
        // 1. Android device: moving (28 km/h), charging, BT/Wi-Fi/GPS/vibrate, fresh (<2m)
        list.add(new FriendLocation(
                "dbg_aarav", "Aarav Pixel", "", "\uD83D\uDE97", "scooter",
                baseLat + 0.012, baseLon + 0.018, 28.0, 45.0, 8.0, 84,
                1, "Pixel Buds", 1, "vibrate",
                1, 1, 1,
                true, now - 25_000L, "dbg-dev-1", "android"));

        // 2. iOS device: stationary, low battery (<=20%), active-only status icons, fresh (<2m)
        list.add(new FriendLocation(
                "dbg_sara", "Sara iPhone", "", "\uD83C\uDF19", "auto",
                baseLat - 0.008, baseLon + 0.011, 0.0, 0.0, 12.0, 16,
                0, "Off", 0, "",
                1, 0, 1,
                true, now - 45_000L, "dbg-dev-2", "ios"));

        // 3. Idle device (2m..30m)
        list.add(new FriendLocation(
                "dbg_omar", "Omar Galaxy", "", "\uD83C\uDFE0", "auto",
                baseLat + 0.004, baseLon - 0.014, 0.0, 0.0, 15.0, 62,
                1, "Watch 6", 0, "normal",
                1, 1, 1,
                true, now - 11 * 60_000L, "dbg-dev-3", "android"));

        // 4. Stale device (>30m)
        list.add(new FriendLocation(
                "dbg_zain", "Zain OnePlus", "", "\u26A1", "auto",
                baseLat - 0.019, baseLon - 0.009, 0.0, 0.0, 24.0, 41,
                0, "Disconnected", 0, "silent",
                0, 1, 0,
                true, now - 52 * 60_000L, "dbg-dev-4", "android"));

        // 5. Monogram fallback (empty emoji) iOS device, fresh (<2m), charging + BT
        list.add(new FriendLocation(
                "dbg_noor", "Noor iPad", "", "", "auto",
                baseLat + 0.015, baseLon - 0.005, 0.0, 0.0, 10.0, 93,
                1, "AirPods", 1, "",
                1, 0, 1,
                true, now - 70_000L, "dbg-dev-5", "ios"));

        // 6. Overflow device (+1 more footer)
        list.add(new FriendLocation(
                "dbg_hamza", "Hamza Work", "", "\uD83D\uDCBC", "auto",
                baseLat - 0.011, baseLon + 0.022, 0.0, 0.0, 14.0, 57,
                0, "Disconnected", 0, "normal",
                1, 1, 1,
                true, now - 18 * 60_000L, "dbg-dev-6", "android"));

        return list;
    }
}
