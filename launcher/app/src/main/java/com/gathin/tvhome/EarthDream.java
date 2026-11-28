package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.service.dreams.DreamService;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Screensaver: the live Earth, lit by the real sun so the day/night line crosses the globe as it does outside,
 * with the home city marked, and the time and live weather on liquid glass beside it. The globe is re-rendered
 * every minute and cross-faded in; the weather refreshes every fifteen minutes from Open-Meteo.
 */
public class EarthDream extends DreamService {

    private static final long FRAME_MS = 60_000L;
    private static final long WEATHER_MS = 15 * 60_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private ExecutorService worker;
    private ImageView back, front;
    private View content;
    private GlassPanel card;
    private TextView place, temp, summary, feels, details, sun, updated;
    private LinearLayout hours;
    private final WeatherIcon icon = new WeatherIcon();
    private Earth.View globe;
    private Bitmap shown, blurred;
    private int width, height;
    private double lat, lon;
    private String city;
    private boolean running;

    private final Runnable frameTick = new Runnable() {
        @Override
        public void run() {
            renderFrame();
            drift();
            handler.postDelayed(this, FRAME_MS);
        }
    };

    private final Runnable weatherTick = new Runnable() {
        @Override
        public void run() {
            refreshWeather();
            handler.postDelayed(this, WEATHER_MS);
        }
    };

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        setScreenBright(false);
        setContentView(R.layout.dream_earth);
        View root = getWindow().getDecorView();
        back = root.findViewById(R.id.earthBack);
        front = root.findViewById(R.id.earthFront);
        content = root.findViewById(R.id.earthContent);
        card = root.findViewById(R.id.weatherCard);
        place = root.findViewById(R.id.weatherPlace);
        temp = root.findViewById(R.id.weatherTemp);
        summary = root.findViewById(R.id.weatherSummary);
        feels = root.findViewById(R.id.weatherFeels);
        details = root.findViewById(R.id.weatherDetails);
        sun = root.findViewById(R.id.weatherSun);
        updated = root.findViewById(R.id.weatherUpdated);
        hours = root.findViewById(R.id.weatherHours);
        ((ImageView) root.findViewById(R.id.weatherIcon)).setImageDrawable(icon);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        width = dm.widthPixels;
        height = dm.heightPixels;
        lat = parse(getString(R.string.latitude), 21.42);
        lon = parse(getString(R.string.longitude), 39.83);
        city = getString(R.string.weather_city);
        place.setText(city);
        Weather.Now cached = Weather.cached(this);
        if (cached != null) showWeather(cached);
        else summary.setText("Loading weather…");
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        running = true;
        worker = Executors.newSingleThreadExecutor();
        content.setAlpha(0f);
        content.animate().alpha(1f).setDuration(1500).start();
        handler.post(frameTick);
        handler.post(weatherTick);
    }

    @Override
    public void onDreamingStopped() {
        stop();
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    private void stop() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (worker != null) worker.shutdownNow();
        worker = null;
    }

    private void renderFrame() {
        if (worker == null) return;
        long now = System.currentTimeMillis();
        worker.execute(() -> {
            Bitmap frame, blur;
            try {
                if (!Earth.load(this)) return;
                // The globe 0.94 screens tall on the right, the home city just above its centre.
                int size = Math.round(height * 0.94f);
                if (globe == null || globe.size != size) globe = new Earth.View(size, lat - 10, lon - 4);
                double alt = Earth.sunAltitude(now, lat, lon);
                // Space a touch bluer while it is day at home, deep black at night, warm around dusk and dawn.
                float dayness = (float) Math.max(0, Math.min(1, (alt + 6) / 18));
                float dusk = (float) Math.max(0, 1 - Math.abs(alt) / 10);
                int top = mix(0xFF010208, 0xFF061230, dayness);
                int bottom = mix(mix(0xFF050A18, 0xFF0D2148, dayness), 0xFF3A1A2A, dusk * 0.6f);
                frame = Earth.scene(width, height, globe, 0.69f, 0.5f, now, top, bottom);
                marker(frame, now);
                blur = LiquidGlass.blur(frame);
            } catch (Exception | OutOfMemoryError e) {
                return;
            }
            Bitmap f = frame, b = blur;
            handler.post(() -> {
                if (!running) {
                    f.recycle();
                    b.recycle();
                    return;
                }
                Bitmap oldShown = shown, oldBlur = blurred;
                shown = f;
                blurred = b;
                back.setImageDrawable(front.getDrawable());
                front.setAlpha(0f);
                front.setImageBitmap(f);
                front.animate().alpha(1f).setDuration(4000).withEndAction(() -> {
                    back.setImageDrawable(null);
                    if (oldShown != null) oldShown.recycle();
                }).start();
                card.setBackdrop(b, width, height);
                if (oldBlur != null) handler.postDelayed(oldBlur::recycle, 500);
            });
        });
    }

    /** The home city: a soft glow, a bright dot and its name, drawn onto the frame where it falls on the globe. */
    private void marker(Bitmap frame, long now) {
        float[] at = globe.project(lat, lon);
        if (at == null) return;
        float x = width * 0.69f - globe.size / 2f + at[0], y = height * 0.5f - globe.size / 2f + at[1];
        float d = getResources().getDisplayMetrics().density;
        Canvas c = new Canvas(frame);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean night = Earth.sunAltitude(now, lat, lon) < -3;
        int tone = night ? 0xFFFFC46B : 0xFF6BE3FF;
        p.setShader(new RadialGradient(x, y, 22 * d, new int[]{(tone & 0x00FFFFFF) | 0x99000000, tone & 0x00FFFFFF},
                null, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, 22 * d, p);
        p.setShader(null);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(x, y, 4.5f * d, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f * d);
        p.setColor(tone);
        c.drawCircle(x, y, 9 * d, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xF2FFFFFF);
        p.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15, getResources().getDisplayMetrics()));
        try {
            p.setTypeface(UiFont.get(this, R.string.font_medium));
        } catch (Exception ignored) {
            // the system font is fine
        }
        p.setShadowLayer(6 * d, 0, d, 0xCC000000);
        c.drawText(city, x + 16 * d, y + 5 * d, p);
    }

    private void refreshWeather() {
        if (worker == null) return;
        worker.execute(() -> {
            Weather.Now now = Weather.fetch(this, lat, lon);
            if (now != null) handler.post(() -> {
                if (running) showWeather(now);
            });
        });
    }

    private void showWeather(Weather.Now w) {
        icon.set(Weather.kind(w.code), w.isDay);
        temp.setText(String.format(Locale.US, "%d°", Math.round(w.temp)));
        summary.setText(Weather.describe(w.code));
        feels.setText(String.format(Locale.US, "Feels like %d°", Math.round(w.feels)));
        details.setText(String.format(Locale.US, "H %d°  ·  L %d°  ·  Humidity %d%%  ·  Wind %d km/h",
                Math.round(w.high), Math.round(w.low), w.humidity, Math.round(w.wind)));
        sun.setText("Sunrise " + w.sunrise + "   ·   Sunset " + w.sunset);
        updated.setText(w.fetchedAt > 0
                ? "Updated " + DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(w.fetchedAt)) + "  ·  Open-Meteo"
                : "");
        hours.removeAllViews();
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < w.hourTemps.length; i++) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            hours.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            col.addView(label(w.hourLabels[i], 11, 0xA6FFFFFF));
            ImageView img = new ImageView(this);
            WeatherIcon small = new WeatherIcon();
            boolean day = hourIsDay(w.hourLabels[i], w);
            small.set(Weather.kind(w.hourCodes[i]), day);
            img.setImageDrawable(small);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.round(28 * d), Math.round(28 * d));
            lp.topMargin = Math.round(4 * d);
            lp.bottomMargin = Math.round(2 * d);
            col.addView(img, lp);
            col.addView(label(String.format(Locale.US, "%d°", Math.round(w.hourTemps[i])), 14, 0xF2FFFFFF));
        }
    }

    /** Whether an hour label such as "7 PM" falls between today's sunrise and sunset. */
    private static boolean hourIsDay(String label, Weather.Now w) {
        try {
            String[] parts = label.split(" ");
            int h = Integer.parseInt(parts[0]) % 12 + ("PM".equals(parts[1]) ? 12 : 0);
            int rise = Integer.parseInt(w.sunrise.substring(0, 2)), set = Integer.parseInt(w.sunset.substring(0, 2));
            return h > rise && h <= set;
        } catch (Exception e) {
            return true;
        }
    }

    private TextView label(String text, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        try {
            t.setTypeface(UiFont.get(this, R.string.font_regular));
        } catch (Exception ignored) {
            // the system font is fine
        }
        return t;
    }

    /** A small random shift every minute, so the clock and the card never burn in. */
    private void drift() {
        float d = getResources().getDisplayMetrics().density;
        float dx = (random.nextFloat() * 2 - 1) * 14 * d, dy = (random.nextFloat() * 2 - 1) * 18 * d;
        content.animate().translationX(dx).translationY(dy).setDuration(3000)
                .setUpdateListener(a -> card.invalidate()).start();
    }

    private static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return 0xFF000000 | Math.round(ar + (br - ar) * t) << 16 | Math.round(ag + (bg - ag) * t) << 8
                | Math.round(ab + (bb - ab) * t);
    }

    private static double parse(String s, double fallback) {
        try {
            return s == null || s.trim().isEmpty() ? fallback : Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
