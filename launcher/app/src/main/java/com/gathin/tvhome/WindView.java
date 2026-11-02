package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.util.Random;

/**
 * Wind animation over the satellite map, Zoom Earth style: short white streaks drifting with the 10 m wind
 * (Overlays' 5° grid from Open-Meteo, interpolated between the points). Each streak fades in, travels for a few
 * seconds and fades out somewhere else, so the screen never fills with lines. Lines only, drawn on the GPU.
 */
final class WindView extends View {

    private static final int PARTICLES = 700;
    /** Map pixels moved per frame for each km/h of wind. */
    private static final float SPEED = 0.018f;
    private static final int LIFE = 150;

    private final Random random = new Random();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] px = new float[PARTICLES], py = new float[PARTICLES];
    private final int[] age = new int[PARTICLES], life = new int[PARTICLES];
    private final float[] line = new float[4];
    /** u and v (east and north, km/h) on the grid, row by row from the north; null until the wind is known. */
    private float[] u, v;
    private int cols, rows;
    /** The area the wind is for; the streaks move faster as the map zooms in, as the ground does. */
    private MapArea area;
    private float speed = SPEED;
    private boolean running;

    WindView(Context context) {
        super(context);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(1.6f * getResources().getDisplayMetrics().density);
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
        px[i] = random.nextFloat() * Math.max(1, getWidth());
        py[i] = random.nextFloat() * Math.max(1, getHeight());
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
        float trail = 9f;
        for (int i = 0; i < PARTICLES; i++) {
            if (++age[i] > life[i] || px[i] < 0 || py[i] < 0 || px[i] > getWidth() || py[i] > getHeight()) {
                spawn(i, false);
                continue;
            }
            sample(px[i], py[i], w);
            float dx = w[0] * speed, dy = -w[1] * speed;
            px[i] += dx;
            py[i] += dy;
            // Fade in over the first 20 frames and out over the last 30; stronger wind draws brighter.
            float t = age[i] < 20 ? age[i] / 20f : life[i] - age[i] < 30 ? (life[i] - age[i]) / 30f : 1f;
            float strength = Math.min(1f, (float) Math.hypot(w[0], w[1]) / 30f);
            paint.setColor(Math.round(255 * t * (0.55f + 0.45f * strength)) << 24 | 0xFFFFFF);
            line[0] = px[i];
            line[1] = py[i];
            line[2] = px[i] - dx * trail;
            line[3] = py[i] - dy * trail;
            canvas.drawLines(line, paint);
        }
        if (running) postInvalidateOnAnimation();
    }
}
