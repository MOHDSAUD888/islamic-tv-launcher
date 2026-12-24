package com.gathin.tvhome;

import android.content.Context;

import java.util.List;

/**
 * Release no-op stub for {@link DebugDeviceFeed}; ensures zero debug fixtures ship in release builds.
 */
final class DebugDeviceFeed {

    private DebugDeviceFeed() {
    }

    static List<FriendLocation> maybeLoad(Context ctx) {
        return null;
    }
}
