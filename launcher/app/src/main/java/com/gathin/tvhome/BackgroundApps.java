package com.gathin.tvhome;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;

import java.util.HashSet;
import java.util.Set;

/**
 * Frees the memory of apps left in the background: on this 1.5 GB TV, YouTube and the other apps kept cached after
 * being left filled the RAM until the system swapped, and Home and the satellite screensaver crawled. The owner
 * prefers apps to start afresh. killBackgroundProcesses only ends processes the system already counts as
 * background, never the app on screen or a service it runs in the foreground.
 */
final class BackgroundApps {

    private BackgroundApps() {
    }

    /** Ends the background processes of every app on the TV's app list but this one (off the main thread). */
    static void trim(Context context) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            ActivityManager am = app.getSystemService(ActivityManager.class);
            if (am == null) return;
            Set<String> packages = new HashSet<>();
            for (String category : new String[]{Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER}) {
                Intent i = new Intent(Intent.ACTION_MAIN).addCategory(category);
                for (ResolveInfo r : app.getPackageManager().queryIntentActivities(i, 0)) {
                    packages.add(r.activityInfo.packageName);
                }
            }
            packages.remove(app.getPackageName());
            for (String p : packages) {
                try {
                    am.killBackgroundProcesses(p);
                } catch (SecurityException e) {
                    return;
                }
            }
        }, "background-apps").start();
    }
}
