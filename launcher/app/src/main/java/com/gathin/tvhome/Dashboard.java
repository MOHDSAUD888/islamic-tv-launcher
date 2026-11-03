package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Home's glass dashboard, in the free space between the clock and the dock's title: the weather now, the latest
 * satellite picture (as the screensaver last drew it) with any storm on it, and the coming hours. Display only; it
 * shows with the dock's title and hides when focus leaves the dock. Main thread, except the weather download.
 */
final class Dashboard {

    /** The satellite picture the screensaver keeps for Home (SatelliteScene.saveThumb), and when it was taken. */
    static final String THUMB = "satellite_thumb.jpg";
    private static final String THUMB_PREFS = "satellite_view", THUMB_AT = "thumb_at";
    /** The weather is fetched again when older than this. */
    private static final long WEATHER_MAX_AGE = 30 * 60 * 1000L;
    /** Shown only when at least this tall; on a short screen the dock's title needs the room. */
    private static final int MIN_HEIGHT_DP = 110, MAX_HEIGHT_DP = 160;

    private final Context ctx;
    private final View root;
    private final float density;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView city, temp, text, range, detail, satLabel, storm, hoursTitle;
    private final ImageView icon, satImage;
    private final LinearLayout hourRow;
    private final WeatherIcon nowIcon = new WeatherIcon();
    private final double lat, lon;
    private boolean fits, shown, fetching;
    private long thumbAt = -1;

    Dashboard(Context ctx, ViewGroup parent, int index) {
        this.ctx = ctx;
        density = ctx.getResources().getDisplayMetrics().density;
        root = LayoutInflater.from(ctx).inflate(R.layout.home_dashboard, parent, false);
        parent.addView(root, index);
        city = root.findViewById(R.id.dashCity);
        temp = root.findViewById(R.id.dashTemp);
        text = root.findViewById(R.id.dashText);
        range = root.findViewById(R.id.dashRange);
        detail = root.findViewById(R.id.dashDetail);
        satLabel = root.findViewById(R.id.dashSatLabel);
        storm = root.findViewById(R.id.dashStorm);
        icon = root.findViewById(R.id.dashIcon);
        satImage = root.findViewById(R.id.dashSatImage);
        hourRow = root.findViewById(R.id.dashHourRow);
        hoursTitle = root.findViewById(R.id.dashHoursTitle);
        icon.setImageDrawable(nowIcon);
        // The picture's corners follow the glass card's.
        View frame = root.findViewById(R.id.dashSatFrame);
        frame.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), 13 * density);
            }
        });
        frame.setClipToOutline(true);
        for (int id : new int[]{R.id.dashWeather, R.id.dashSatellite, R.id.dashHours}) {
            LiquidGlass.register(root.findViewById(id));
        }
        lat = parse(ctx.getString(R.string.latitude), 26.85);
        lon = parse(ctx.getString(R.string.longitude), 80.95);
        city.setText(ctx.getString(R.string.weather_city));
    }

    /** Fills the cards from what is saved, and fetches the weather when it is old. */
    void refresh() {
        Weather.Now w = Weather.cached(ctx);
        showWeather(w);
        showSatellite();
        if ((w == null || System.currentTimeMillis() - w.fetchedAt > WEATHER_MAX_AGE) && !fetching) {
            fetching = true;
            new Thread(() -> {
                Weather.Now fresh = Weather.fetch(ctx, lat, lon);
                handler.post(() -> {
                    fetching = false;
                    if (fresh != null) showWeather(fresh);
                });
            }, "dashboard-weather").start();
        }
    }

    /**
     * Fits the dashboard between the header's bottom and the dock title's top (both in the parent's coordinates);
     * where the room is too small it stays hidden.
     */
    void place(float top, float bottom) {
        float gap = 14 * density;
        int h = Math.round(Math.min(MAX_HEIGHT_DP * density, bottom - top - 2 * gap));
        fits = h >= MIN_HEIGHT_DP * density;
        if (!fits) {
            show(false);
            return;
        }
        ViewGroup.LayoutParams lp = root.getLayoutParams();
        if (lp.height != h) {
            lp.height = h;
            root.setLayoutParams(lp);
        }
        // Centred in the room, a little nearer the header.
        root.setY(top + Math.max(gap, (bottom - top - h) * 0.4f));
    }

    void show(boolean on) {
        on &= fits;
        if (on == shown) return;
        shown = on;
        root.animate().cancel();
        root.animate().alpha(on ? 1f : 0f).setDuration(on ? 260 : 160).start();
    }

    void hideNow() {
        shown = false;
        root.animate().cancel();
        root.setAlpha(0f);
    }

    // ---- the cards ----

    private void showWeather(Weather.Now w) {
        if (w == null) {
            temp.setText("--°");
            text.setText("Weather");
            range.setText("Loading…");
            detail.setText("");
            return;
        }
        nowIcon.set(Weather.kind(w.code), w.isDay);
        temp.setText(String.format(Locale.US, "%d°", Math.round(w.temp)));
        text.setText(Weather.describe(w.code));
        range.setText(String.format(Locale.US, "↑%d°  ↓%d°", Math.round(w.high), Math.round(w.low)));
        detail.setText(String.format(Locale.US, "Feels %d°  ·  Humidity %d%%  ·  %d km/h",
                Math.round(w.feels), w.humidity, Math.round(w.wind)));
        hoursTitle.setText(String.format(Locale.US, "NEXT HOURS  ·  SUN %s – %s", w.sunrise, w.sunset));
        hourRow.removeAllViews();
        for (int i = 0; i < w.hourLabels.length; i++) {
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            hourRow.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            col.addView(label(w.hourLabels[i], 11, 0xB3FFFFFF));
            ImageView hi = new ImageView(ctx);
            WeatherIcon wi = new WeatherIcon();
            wi.set(Weather.kind(w.hourCodes[i]), daytime(w.hourLabels[i], w));
            hi.setImageDrawable(wi);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(Math.round(28 * density), Math.round(28 * density));
            ip.topMargin = Math.round(5 * density);
            ip.bottomMargin = Math.round(5 * density);
            col.addView(hi, ip);
            col.addView(label(Math.round(w.hourTemps[i]) + "°", 15, 0xFFFFFFFF));
        }
    }

    /** Whether an hour label ("3 PM") is between today's sunrise and sunset ("HH:mm"). */
    private static boolean daytime(String label, Weather.Now w) {
        try {
            String[] p = label.split(" ");
            int h = Integer.parseInt(p[0]) % 12 + (p[1].equals("PM") ? 12 : 0);
            int rise = Integer.parseInt(w.sunrise.substring(0, 2)), set = Integer.parseInt(w.sunset.substring(0, 2));
            return h > rise && h <= set;
        } catch (Exception e) {
            return w.isDay;
        }
    }

    private void showSatellite() {
        long at = ctx.getSharedPreferences(THUMB_PREFS, Context.MODE_PRIVATE).getLong(THUMB_AT, 0);
        File f = new File(ctx.getFilesDir(), THUMB);
        if (at != thumbAt) {
            thumbAt = at;
            Bitmap b = f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
            satImage.setImageBitmap(b);
        }
        satLabel.setText(at > 0 && f.exists()
                ? "● SATELLITE  ·  " + DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(at))
                : "● SATELLITE  ·  starts with the screensaver");
        List<Cyclones.Storm> storms = Cyclones.cached(ctx, System.currentTimeMillis());
        if (storms.isEmpty()) {
            storm.setVisibility(View.GONE);
            return;
        }
        Cyclones.Storm st = storms.get(0);
        CycloneIcon ci = new CycloneIcon(SatelliteMap.alertColor(st.alert));
        int s = Math.round(16 * density);
        ci.setBounds(0, 0, s, s);
        storm.setCompoundDrawables(ci, null, null, null);
        storm.setText(storms.size() > 1
                ? String.format(Locale.US, "%s · %d km/h  +%d", st.name, st.windKmh, storms.size() - 1)
                : String.format(Locale.US, "%s · %d km/h", st.name, st.windKmh));
        storm.setVisibility(View.VISIBLE);
    }

    private TextView label(String s, int sp, int color) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(UiFont.get(ctx, R.string.font_regular));
        return t;
    }

    private static double parse(String s, double fallback) {
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Saves the screensaver's newest picture, small, for the dashboard (worker thread). */
    static void saveThumb(Context ctx, Bitmap full, long slot) {
        int w = 480, h = Math.round(480f * full.getHeight() / full.getWidth());
        Bitmap small = Bitmap.createScaledBitmap(full, w, h, true);
        File part = new File(ctx.getFilesDir(), THUMB + ".part");
        try (FileOutputStream out = new FileOutputStream(part)) {
            small.compress(Bitmap.CompressFormat.JPEG, 85, out);
        } catch (Exception e) {
            return;
        } finally {
            if (small != full) small.recycle();
        }
        if (part.renameTo(new File(ctx.getFilesDir(), THUMB))) {
            ctx.getSharedPreferences(THUMB_PREFS, Context.MODE_PRIVATE).edit().putLong(THUMB_AT, slot).apply();
        }
    }
}
