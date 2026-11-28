package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Home's Live Earth background (config.xml earth_wallpaper): the globe in space, lit by the real sun, low on the
 * right so the clock and the dock stay readable. Re-rendered every ten minutes while Home is visible, and each
 * new frame becomes the liquid glass backdrop.
 */
final class EarthWallpaper {

    private static final long REFRESH_MS = 10 * 60_000L;

    private final Context context;
    private final FrameLayout root;
    private final ImageView image;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final int width, height;
    private final double lat, lon;
    /** islamic_theme: the emerald and gold backdrop (IslamicArt) in the globe's place, drawn once. */
    private final boolean islamic;
    private Earth.View view;
    private Bitmap current;
    private boolean active, closed, rendering;
    private long renderedAt;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            render();
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    EarthWallpaper(Context context, FrameLayout root) {
        this.context = context.getApplicationContext();
        this.root = root;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        width = dm.widthPixels;
        height = dm.heightPixels;
        lat = parse(context.getString(R.string.latitude), 21.42);
        lon = parse(context.getString(R.string.longitude), 39.83);
        islamic = context.getResources().getBoolean(R.bool.islamic_theme);
        image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(image, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    void start() {
        active = true;
        handler.removeCallbacks(refresh);
        // Back on Home within the refresh window keeps the frame on screen; otherwise draw now.
        long due = current == null ? 0 : Math.max(0, REFRESH_MS - (System.currentTimeMillis() - renderedAt));
        handler.postDelayed(refresh, due);
    }

    void stop() {
        active = false;
        handler.removeCallbacks(refresh);
        // Hidden Home keeps only its picture: the globe's lookup tables (~16 MB) and the Earth textures (~9 MB) are
        // let go, on the worker so a render still running finishes first; the next render makes them again.
        if (!closed) worker.execute(() -> {
            view = null;
            Earth.release();
        });
    }

    void close() {
        active = false;
        handler.removeCallbacks(refresh);
        closed = true;
        worker.shutdownNow();
    }

    /** Lets go of the frame under memory pressure while Home is hidden; start() draws a new one. */
    void release() {
        image.setImageDrawable(null);
        current = null;
    }

    private void render() {
        // The pattern never changes: once drawn it stays until release() lets it go.
        if (rendering || closed || islamic && current != null) return;
        rendering = true;
        long now = System.currentTimeMillis();
        worker.execute(() -> {
            Bitmap frame = null;
            try {
                if (islamic) {
                    frame = IslamicArt.wallpaper(width, height);
                    shade(frame);
                } else if (Earth.load(context)) {
                    // A globe 1.25 screens tall, centred low on the right, turned so the home city sits in its
                    // visible upper half.
                    int size = Math.round(height * 1.25f);
                    if (view == null || view.size != size) view = new Earth.View(size, lat - 24, lon + 8);
                    frame = Earth.scene(width, height, view, 0.70f, 0.98f, now, 0xFF02040B, 0xFF0A1530);
                    shade(frame);
                }
            } catch (Exception | OutOfMemoryError ignored) {
                frame = null;
            }
            Bitmap result = frame;
            handler.post(() -> {
                rendering = false;
                if (result == null) return;
                if (closed) {
                    result.recycle();
                    return;
                }
                LiquidGlass.setBackdrop(result);
                Bitmap old = current;
                current = result;
                renderedAt = now;
                root.setBackground(null);
                image.setImageBitmap(result);
                if (old != null) image.postDelayed(old::recycle, 500);
            });
        });
    }

    /** Darkens the top-left behind the clock and the bottom behind the dock, so text stays crisp over the globe. */
    private void shade(Bitmap frame) {
        Canvas c = new Canvas(frame);
        Paint p = new Paint();
        p.setShader(new LinearGradient(0, 0, width * 0.55f, height * 0.45f, 0x8C000000, 0x00000000, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, width, height, p);
        p.setShader(new LinearGradient(0, height * 0.6f, 0, height, 0x00000000, 0x4D000000, Shader.TileMode.CLAMP));
        c.drawRect(0, height * 0.55f, width, height, p);
    }

    private static double parse(String s, double fallback) {
        try {
            return s == null || s.trim().isEmpty() ? fallback : Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
