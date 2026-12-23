package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.annotation.NonNull;

import java.util.Random;

/**
 * Lightweight Dark Aurora + Twinkling Stars + Shooting Star live wallpaper for the Apps screen.
 * Runs cleanly at ~20fps purely on Canvas (zero video decoding, zero network, pauses when hidden).
 */
final class LiveAuroraWallpaperView extends View {

    private static final int STAR_COUNT = 92;
    private static final long TICK_MS = 50L; // ~20fps silky smooth, tiny TV GPU cost

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Paint bgPaint = new Paint();
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint meteorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float[] starX = new float[STAR_COUNT];
    private final float[] starY = new float[STAR_COUNT];
    private final float[] starR = new float[STAR_COUNT];
    private final float[] starPhase = new float[STAR_COUNT];
    private final float[] starSpeed = new float[STAR_COUNT];

    private boolean running;
    private boolean paused;
    private boolean closed;
    private long startMs = System.currentTimeMillis();

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            running = false;
            if (closed || paused || getVisibility() != VISIBLE) return;
            invalidate();
            running = true;
            handler.postDelayed(this, TICK_MS);
        }
    };

    LiveAuroraWallpaperView(Context ctx) {
        super(ctx);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        meteorPaint.setStrokeCap(Paint.Cap.ROUND);
        meteorPaint.setStrokeWidth(2.1f * getResources().getDisplayMetrics().density);

        Random rng = new Random(8881L);
        for (int i = 0; i < STAR_COUNT; i++) {
            starX[i] = rng.nextFloat();
            starY[i] = rng.nextFloat() * 0.88f;
            starR[i] = 0.7f + rng.nextFloat() * 1.5f;
            starPhase[i] = rng.nextFloat() * 6.283f;
            starSpeed[i] = 0.7f + rng.nextFloat() * 1.8f;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (h > 0) {
            bgPaint.setShader(new LinearGradient(
                    0, 0, 0, h,
                    new int[]{0xFF03060E, 0xFF071127, 0xFF050A19, 0xFF02040B},
                    new float[]{0f, 0.42f, 0.78f, 1f},
                    Shader.TileMode.CLAMP
            ));
        }
    }

    void resume() {
        paused = false;
        if (!closed && getVisibility() == VISIBLE && !running) {
            running = true;
            handler.post(tick);
        }
    }

    void pause() {
        paused = true;
        running = false;
        handler.removeCallbacks(tick);
    }

    void release() {
        closed = true;
        pause();
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if (visibility == VISIBLE && !paused && !closed) resume();
        else {
            running = false;
            handler.removeCallbacks(tick);
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        c.drawRect(0, 0, w, h, bgPaint);

        float t = (System.currentTimeMillis() - startMs) / 1000f;

        // Drifting Aurora / Nebula clouds.
        drawNebula(c,
                w * (0.26f + 0.14f * (float) Math.sin(t * 0.11f)),
                h * (0.34f + 0.08f * (float) Math.cos(t * 0.09f)),
                Math.max(w, h) * 0.48f,
                0x5212E2B6); // teal aurora

        drawNebula(c,
                w * (0.74f + 0.12f * (float) Math.cos(t * 0.08f)),
                h * (0.28f + 0.09f * (float) Math.sin(t * 0.10f)),
                Math.max(w, h) * 0.50f,
                0x4A4A6DFF); // cosmic blue-indigo

        drawNebula(c,
                w * (0.50f + 0.18f * (float) Math.sin(t * 0.06f + 1.4f)),
                h * (0.62f + 0.07f * (float) Math.cos(t * 0.07f + 0.8f)),
                Math.max(w, h) * 0.42f,
                0x369C5CFF); // subtle violet glow behind dock

        // Twinkling starfield.
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < STAR_COUNT; i++) {
            float tw = 0.42f + 0.58f * (0.5f + 0.5f * (float) Math.sin(t * starSpeed[i] + starPhase[i]));
            int alpha = Math.round(tw * 215f);
            starPaint.setColor(Color.argb(alpha, 232, 242, 255));
            c.drawCircle(starX[i] * w, starY[i] * h, starR[i] * d, starPaint);
        }

        // Subtle shooting star every ~9.5s.
        float cycle = t % 9.5f;
        if (cycle < 0.85f) {
            float p = cycle / 0.85f;
            int idx = (int) (t / 9.5f);
            float sx0 = w * (0.18f + ((idx * 37) % 55) / 100f);
            float sy0 = h * (0.10f + ((idx * 23) % 24) / 100f);
            float dx = w * 0.19f;
            float dy = h * 0.11f;
            float hx = sx0 + dx * p;
            float hy = sy0 + dy * p;
            float tx = hx - dx * 0.28f;
            float ty = hy - dy * 0.28f;
            int a = Math.round((float) Math.sin(p * Math.PI) * 195f);
            meteorPaint.setShader(new LinearGradient(
                    hx, hy, tx, ty,
                    Color.argb(a, 255, 255, 255),
                    Color.argb(0, 107, 227, 255),
                    Shader.TileMode.CLAMP
            ));
            c.drawLine(tx, ty, hx, hy, meteorPaint);
            meteorPaint.setShader(null);
        }
    }

    private void drawNebula(Canvas c, float cx, float cy, float radius, int color) {
        glowPaint.setShader(new RadialGradient(
                cx, cy, radius,
                new int[]{color, color & 0x00FFFFFF},
                new float[]{0f, 1f},
                Shader.TileMode.CLAMP
        ));
        c.drawCircle(cx, cy, radius, glowPaint);
        glowPaint.setShader(null);
    }
}
