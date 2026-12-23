package com.gathin.tvhome;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;

import java.io.File;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Frees the memory of apps left in the background: on this 1.5 GB TV, YouTube and the other apps kept cached after
 * being left filled the RAM until the system swapped, and Home and the satellite screensaver crawled. The owner
 * prefers apps to start afresh. killBackgroundProcesses only ends processes the system already counts as
 * background, never the app on screen or a service it runs in the foreground.
 */
final class BackgroundApps {

    private static final long TRIM_COOLDOWN_MS = 60_000L;
    private static long lastTrimAt;

    private BackgroundApps() {
    }

    /** Ends the background processes of every app on the TV's app list but this one (off the main thread). */
    static void trim(Context context) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastTrimAt < TRIM_COOLDOWN_MS) return;
        lastTrimAt = now;
        Context app = context.getApplicationContext();
        new Thread(() -> kill(app), "background-apps").start();
    }

    /**
     * The Clean pill: ends the apps left in the background, empties this launcher's caches (the satellite and
     * overlay pictures, which download again when next shown) and reports on the main thread what it freed.
     */
    static void clean(Context context, Consumer<String> done) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            ActivityManager am = app.getSystemService(ActivityManager.class);
            long before = avail(am);
            int apps = kill(app);
            long cache = empty(app.getCacheDir()) + empty(app.getExternalCacheDir());
            Runtime.getRuntime().gc();
            try {
                Thread.sleep(1500);   // the system takes a moment to count the memory of the ended processes
            } catch (InterruptedException ignored) {
            }
            long after = avail(am);
            String msg = "Cleaned: " + apps + " apps closed, "
                    + Formatter.formatShortFileSize(app, Math.max(0, after - before)) + " RAM freed, "
                    + Formatter.formatShortFileSize(app, cache) + " cache cleared. Free RAM now "
                    + Formatter.formatShortFileSize(app, after);
            new Handler(Looper.getMainLooper()).post(() -> done.accept(msg));
        }, "clean").start();
    }

    /** Ends the background processes of the TV's listed apps; returns how many were asked. */
    private static int kill(Context app) {
        ActivityManager am = app.getSystemService(ActivityManager.class);
        if (am == null) return 0;
        Set<String> packages = new HashSet<>();
        for (String category : new String[]{Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER}) {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo r : app.getPackageManager().queryIntentActivities(i, 0)) {
                packages.add(r.activityInfo.packageName);
            }
        }
        packages.remove(app.getPackageName());
        String vpn = app.getString(R.string.vpn_app).trim();
        if (!vpn.isEmpty()) packages.remove(vpn);
        int n = 0;
        for (String p : packages) {
            try {
                am.killBackgroundProcesses(p);
                n++;
            } catch (SecurityException e) {
                break;
            }
        }
        return n;
    }

    private static long avail(ActivityManager am) {
        if (am == null) return 0;
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(info);
        return info.availMem;
    }

    /** Deletes the files under dir but keeps its folders, which open screens may still write into; returns the bytes. */
    private static long empty(File dir) {
        File[] files = dir == null ? null : dir.listFiles();
        if (files == null) return 0;
        long bytes = 0;
        for (File f : files) {
            if (f.isDirectory()) {
                bytes += empty(f);
            } else {
                long size = f.length();
                if (f.delete()) bytes += size;
            }
        }
        return bytes;
    }
}
