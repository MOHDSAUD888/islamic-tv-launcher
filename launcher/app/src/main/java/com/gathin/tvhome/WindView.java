package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.util.Random;

/**
 * Wind animation over the satellite map, Zoom Earth style: white streaks flowing with the 10 m wind (Overlays' grid
 * from Open-Meteo, interpolated between the points). Each streak keeps its last few positions and draws them as a
 * tail that fades towards its end, so the flow reads at a glance; it fades in, travels for a few seconds and fades
 * out somewhere else. Lines only, drawn on the GPU in one call per tail segment.
 */
final class WindView extends View {

    private static final int PARTICLES = 1100;
    /** Positions kept per streak: the tail's length in frames. */
    private static final int TAIL = 18;
    /** Map pixels moved per frame for each km/h of wind. */
    private static final float SPEED = 0.04f;
    private static final int LIFE = 150;

    private final Random random = new Random();
    private final Paint[] paints = new Paint[TAIL - 1];
    /** Each streak's tail, newest first: x then y, TAIL points per streak. */
    private final float[] tx = new float[PARTICLES * TAIL], ty = new float[PARTICLES * TAIL];
    private final int[] age = new int[PARTICLES], life = new int[PARTICLES];
    private final float[] strength = new float[PARTICLES];
    /** Segment k of every tail, as line pairs for drawLines. */
    private final float[][] segments = new float[TAIL - 1][PARTICLES * 4];
    private final int[] counts = new int[TAIL - 1];
    /** u and v (east and north, km/h) on the grid, row by row from the north; null until the wind is known. */
    private float[] u, v;
    private int cols, rows;
    /** The area the wind is for; the streaks move faster as the map zooms in, as the ground does. */
    private MapArea area;
    private float speed = SPEED;
    private boolean running;

    WindView(Context context) {
        super(context);
        float d = getResources().getDisplayMetrics().density;
        for (int k = 0; k < paints.length; k++) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStrokeCap(Paint.Cap.ROUND);
            // The head is thickest and brightest; the tail thins and fades.
            float t = 1f - k / (float) paints.length;
            p.setStrokeWidth((0.9f + 1.6f * t) * d);
            p.setColor(Math.round(240 * (float) Math.pow(t, 1.5)) << 24 | 0xFFFFFF);
            paints[k] = p;
        }
    }

    /** The wind as {speed km/h, direction it blows from} per Overlays.windGrid() point. */
    void setWind(double[][] wind, MapArea a) {
        int c = Overlays.WIND_COLS;
        int r = wind.length / c;
        // sample() reads a 2x2 cell; a short answer (a cached one from another grid, or fewer places) has none.
        if (r < 2) return;
        float[] nu = new float[wind.length], nv = new float[wind.length];
        for (int i = 0; i < wind.length; i++) {
            double speed = Double.isNaN(wind[i][0]) ? 0 : wind[i][0];
            double from = Math.toRadians(Double.isNaN(wind[i][1]) ? 0 : wind[i][1]);
            // Meteorological direction is where it comes from; the air moves the other way.
            nu[i] = (float) (-speed * Math.sin(from));
            nv[i] = (float) (-speed * Math.cos(from));
        }
        cols = c;
        rows = r;
        area = a;
        speed = SPEED * (float) Math.sqrt(MapArea.SPANS[0] / a.lonSpan());
        u = nu;
        v = nv;
        for (int i = 0; i < PARTICLES; i++) spawn(i, true);
    }

    void start() {
        running = true;
        postInvalidateOnAnimation();
    }

    void stop() {
        running = false;
    }

    private void spawn(int i, boolean anyAge) {
        float x = random.nextFloat() * Math.max(1, getWidth()), y = random.nextFloat() * Math.max(1, getHeight());
        for (int k = 0; k < TAIL; k++) {
            tx[i * TAIL + k] = x;
            ty[i * TAIL + k] = y;
        }
        life[i] = LIFE / 2 + random.nextInt(LIFE);
        age[i] = anyAge ? random.nextInt(life[i]) : 0;
    }

    /** The wind at a screen point, bilinear between the grid points, as {u, v} km/h. */
    private void sample(float x, float y, float[] out) {
        float gx = x / getWidth() * (cols - 1);
        float gy = (float) (area.latSpan() * y / getHeight() / Overlays.windStep(area));
        int x0 = Math.max(0, Math.min(cols - 2, (int) gx)), y0 = Math.max(0, Math.min(rows - 2, (int) gy));
        float fx = Math.max(0, Math.min(1, gx - x0)), fy = Math.max(0, Math.min(1, gy - y0));
        int a = y0 * cols + x0, b = a + 1, c = a + cols, d = c + 1;
        out[0] = (u[a] * (1 - fx) + u[b] * fx) * (1 - fy) + (u[c] * (1 - fx) + u[d] * fx) * fy;
        out[1] = (v[a] * (1 - fx) + v[b] * fx) * (1 - fy) + (v[c] * (1 - fx) + v[d] * fx) * fy;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (u == null || getWidth() == 0) return;
        float[] w = new float[2];
        int width = getWidth(), height = getHeight();
        java.util.Arrays.fill(counts, 0);
        for (int i = 0; i < PARTICLES; i++) {
            int base = i * TAIL;
            float x = tx[base], y = ty[base];
            if (++age[i] > life[i] || x < 0 || y < 0 || x > width || y > height) {
                spawn(i, false);
                continue;
            }
            sample(x, y, w);
            // The tail moves back one place and the head moves on with the wind.
            System.arraycopy(tx, base, tx, base + 1, TAIL - 1);
            System.arraycopy(ty, base, ty, base + 1, TAIL - 1);
            tx[base] = x + w[0] * speed;
            ty[base] = y - w[1] * speed;
            strength[i] = Math.min(1f, (float) Math.hypot(w[0], w[1]) / 25f);
            // Fade in over the first 15 frames and out over the last 25; calm air draws a dimmer, shorter tail.
            float fade = age[i] < 15 ? age[i] / 15f : life[i] - age[i] < 25 ? (life[i] - age[i]) / 25f : 1f;
            // Near-calm air would draw only dots; it is left out, as wind maps leave calm areas clear.
            if (strength[i] < 0.12f) continue;
            int segs = Math.max(2, Math.round((TAIL - 1) * fade * (0.4f + 0.6f * strength[i])));
            for (int k = 0; k < segs; k++) {
                float[] s = segments[k];
                int n = counts[k];
                s[n] = tx[base + k];
                s[n + 1] = ty[base + k];
                s[n + 2] = tx[base + k + 1];
                s[n + 3] = ty[base + k + 1];
                counts[k] = n + 4;
            }
        }
        for (int k = 0; k < segments.length; k++) {
            if (counts[k] > 0) canvas.drawLines(segments[k], 0, counts[k], paints[k]);
        }
        if (running) postInvalidateOnAnimation();
    }
}
