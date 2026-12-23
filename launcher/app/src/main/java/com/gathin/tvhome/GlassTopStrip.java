package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Calendar;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Floating frosted-glass top widgets matching the compact capsule layout:
 * - Inline City + Temp mini-pill beside the clock pill in the top bar.
 * - Compact 2-card glass row directly beneath the top bar (6-hour forecast + next prayer/Hijri).
 * Non-focusable so TV D-Pad navigation stays fast between top buttons, map pins, and bottom dock.
 */
final class GlassTopStrip {

    private static final long WEATHER_REFRESH_MS = 30 * 60_000L;

    private final Context ctx;
    private final float d;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    private final LinearLayout topLocationPill;
    private final ImageView topPillIcon;
    private final TextView topPillText;

    private final LinearLayout cardsRow;
    private final LinearLayout forecastRow;
    private final TextView forecastMeta;
    private final TextView prayerNameView;
    private final TextView prayerTimeView;
    private final TextView prayerMetaView;

    private boolean fetching;
    private boolean closed;
    private boolean shown = true;
    private long lastWeatherAt;
    private String lastCity = "";

    GlassTopStrip(Context ctx, FrameLayout root) {
        this.ctx = ctx;
        this.d = ctx.getResources().getDisplayMetrics().density;

        // 1. Inline City + live temp pill placed to the left of the clock pill in the header.
        topLocationPill = new LinearLayout(ctx);
        topLocationPill.setOrientation(LinearLayout.HORIZONTAL);
        topLocationPill.setGravity(Gravity.CENTER_VERTICAL);
        topLocationPill.setFocusable(false);
        topLocationPill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        topLocationPill.setPadding(dp(11), 0, dp(12), 0);
        topLocationPill.setBackground(new LiquidGlass.PillDrawable(topLocationPill, d));
        LiquidGlass.register(topLocationPill);

        topPillIcon = new ImageView(ctx);
        topPillIcon.setImageDrawable(new WeatherIcon());
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(18), dp(18));
        ip.setMarginEnd(dp(6));
        topLocationPill.addView(topPillIcon, ip);

        topPillText = label(11.5f, 0xF2FFFFFF, R.string.font_medium);
        topPillText.setText(Salah.cityName(ctx));
        topLocationPill.addView(topPillText);

        // 2. Compact floating glass card row right below the top pills (keeps center globe/map clear).
        cardsRow = new LinearLayout(ctx);
        cardsRow.setOrientation(LinearLayout.HORIZONTAL);
        cardsRow.setGravity(Gravity.CENTER_HORIZONTAL);
        cardsRow.setFocusable(false);
        cardsRow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        // Left card: 6-hour forecast strip.
        GlassPanel forecastCard = new GlassPanel(ctx, null);
        forecastCard.setOrientation(LinearLayout.VERTICAL);
        forecastCard.setShade(0x42081020);
        forecastCard.setPadding(dp(14), dp(6), dp(14), dp(6));
        LiquidGlass.register(forecastCard);

        LinearLayout fHead = new LinearLayout(ctx);
        fHead.setOrientation(LinearLayout.HORIZONTAL);
        fHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView fTitle = label(8.5f, 0xBFFFFFFF, R.string.font_medium);
        fTitle.setText("FORECAST");
        fTitle.setLetterSpacing(0.14f);
        fHead.addView(fTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        forecastMeta = label(8.5f, 0xCCFFFFFF, R.string.font_regular);
        fHead.addView(forecastMeta);
        forecastCard.addView(fHead, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        forecastRow = new LinearLayout(ctx);
        forecastRow.setOrientation(LinearLayout.HORIZONTAL);
        forecastRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams frp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        frp.topMargin = dp(2);
        forecastCard.addView(forecastRow, frp);

        LinearLayout.LayoutParams fcp = new LinearLayout.LayoutParams(dp(396), dp(74));
        cardsRow.addView(forecastCard, fcp);

        // Right card: Next Prayer + Countdown + Hijri date (compact, no huge box over globe).
        GlassPanel prayerCard = new GlassPanel(ctx, null);
        prayerCard.setOrientation(LinearLayout.VERTICAL);
        prayerCard.setGravity(Gravity.CENTER_VERTICAL);
        prayerCard.setShade(0x42081020);
        prayerCard.setPadding(dp(14), dp(6), dp(14), dp(6));
        LiquidGlass.register(prayerCard);

        prayerNameView = label(9f, IslamicArt.GOLD, R.string.font_medium);
        prayerNameView.setLetterSpacing(0.14f);
        prayerCard.addView(prayerNameView);

        prayerTimeView = label(17f, 0xFFFFFFFF, R.string.font_medium);
        prayerTimeView.setTypeface(UiFont.get(ctx, R.string.font_medium), Typeface.BOLD);
        LinearLayout.LayoutParams ptp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ptp.topMargin = dp(1);
        prayerCard.addView(prayerTimeView, ptp);

        prayerMetaView = label(9f, 0xCCFFFFFF, R.string.font_regular);
        prayerMetaView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams pmp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pmp.topMargin = dp(2);
        prayerCard.addView(prayerMetaView, pmp);

        LinearLayout.LayoutParams pcp = new LinearLayout.LayoutParams(dp(194), dp(74));
        pcp.setMarginStart(dp(10));
        cardsRow.addView(prayerCard, pcp);

        FrameLayout.LayoutParams rowLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        rowLp.topMargin = dp(58);
        View anchor = root.findViewById(R.id.hero);
        int idx = anchor != null ? root.indexOfChild(anchor) : -1;
        if (idx >= 0) {
            root.addView(cardsRow, idx, rowLp);
        } else {
            root.addView(cardsRow, rowLp);
        }

        cardsRow.setVisibility(View.GONE);
        refresh();
    }

    LinearLayout getTopLocationPill() {
        return topLocationPill;
    }

    void placeBelow(View headerView) {
        if (headerView == null) return;
        headerView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            View parent = (View) v.getParent();
            int topOffset = parent != null ? parent.getPaddingTop() : 0;
            int bottom = topOffset + b + dp(8);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) cardsRow.getLayoutParams();
            if (lp.topMargin != bottom && bottom >= dp(46) && bottom <= dp(96)) {
                lp.topMargin = bottom;
                cardsRow.setLayoutParams(lp);
            }
        });
    }

    void setVisible(boolean visible) {
        if (shown == visible) return;
        shown = visible;
        cardsRow.animate().cancel();
        topLocationPill.animate().cancel();
        cardsRow.setVisibility(View.GONE);
        if (visible) {
            topLocationPill.setVisibility(View.VISIBLE);
            topLocationPill.animate().alpha(1f).setDuration(180).start();
        } else {
            topLocationPill.animate().alpha(0f).setDuration(140)
                    .withEndAction(() -> {
                        if (!shown) topLocationPill.setVisibility(View.GONE);
                    }).start();
        }
    }

    void refresh() {
        if (closed) return;
        String city = Salah.cityName(ctx);
        boolean cityChanged = !city.equals(lastCity);
        lastCity = city;
        refreshPrayerCard();
        Weather.Now cached = Weather.cached(ctx);
        if (cityChanged) {
            topPillText.setText(city);
            renderEmptyForecast();
            fetchWeatherAsync();
            return;
        }
        if (cached != null) {
            bindWeather(cached);
            lastWeatherAt = cached.fetchedAt;
        } else {
            renderEmptyForecast();
        }
        if (cached == null || System.currentTimeMillis() - lastWeatherAt >= WEATHER_REFRESH_MS) {
            fetchWeatherAsync();
        }
    }

    private void refreshPrayerCard() {
        Calendar now = Waqt.calendar(ctx);
        if (!Waqt.known(ctx)) {
            prayerNameView.setText("NEXT PRAYER");
            prayerTimeView.setText("--:--");
            prayerMetaView.setText(Salah.cityName(ctx));
            return;
        }
        double[] day = Salah.day(ctx, now);
        double[] p = Salah.five(day);
        double hour = now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60.0;
        int upcoming = Salah.upcoming(p, hour);
        double wait = (p[upcoming] - hour + 24.0) % 24.0;
        String hijri = Dashboard.hijriDate(now.getTimeInMillis(), Salah.hijriOffset(ctx));
        // Shorten long Hijri month names slightly so it fits neatly in one crisp line.
        hijri = hijri.replace("Jumada al-Akhira", "Jum. II")
                .replace("Jumada al-Ula", "Jum. I")
                .replace("Rabi al-Awwal", "Rabi I")
                .replace("Rabi al-Thani", "Rabi II");
        prayerNameView.setText("NEXT · " + Salah.name(upcoming, now).toUpperCase(Locale.US));
        prayerTimeView.setText(Dashboard.clock(p[upcoming]));
        prayerMetaView.setText("in " + Salah.span(wait) + " · " + hijri);
    }

    private void bindWeather(Weather.Now w) {
        String city = Salah.cityName(ctx);
        topPillText.setText(String.format(Locale.US, "%s · %.0f°", city, w.temp));
        WeatherIcon pillIcon = (WeatherIcon) topPillIcon.getDrawable();
        if (pillIcon != null) pillIcon.set(Weather.kind(w.code), w.isDay);

        forecastMeta.setText(String.format(Locale.US, "%s · H %.0f°  L %.0f°",
                Weather.describe(w.code), w.high, w.low));

        forecastRow.removeAllViews();
        int count = Math.min(6, w.hourLabels.length);
        if (count == 0) {
            renderEmptyForecast();
            return;
        }
        for (int i = 0; i < count; i++) {
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);

            TextView tLabel = label(8.5f, 0xBFFFFFFF, R.string.font_regular);
            tLabel.setGravity(Gravity.CENTER);
            tLabel.setText(w.hourLabels[i].replace(" ", ""));
            col.addView(tLabel, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            ImageView icon = new ImageView(ctx);
            WeatherIcon wi = new WeatherIcon();
            wi.set(Weather.kind(w.hourCodes[i]), isHourDay(w.hourLabels[i]));
            icon.setImageDrawable(wi);
            LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(18), dp(18));
            icLp.topMargin = dp(2);
            icLp.bottomMargin = dp(2);
            col.addView(icon, icLp);

            TextView tTemp = label(10f, 0xFFFFFFFF, R.string.font_medium);
            tTemp.setGravity(Gravity.CENTER);
            tTemp.setText(String.format(Locale.US, "%.0f°", w.hourTemps[i]));
            col.addView(tTemp, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            forecastRow.addView(col, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    private void renderEmptyForecast() {
        forecastMeta.setText(Salah.cityName(ctx));
        forecastRow.removeAllViews();
        TextView hint = label(10f, 0xB3FFFFFF, R.string.font_regular);
        hint.setText("Loading live weather forecast…");
        hint.setGravity(Gravity.CENTER);
        forecastRow.addView(hint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void fetchWeatherAsync() {
        if (fetching || closed) return;
        fetching = true;
        double lat = Salah.lat(ctx);
        double lon = Salah.lon(ctx);
        worker.execute(() -> {
            Weather.Now res = null;
            try {
                res = Weather.fetch(ctx, lat, lon);
            } catch (Exception ignored) {
            }
            Weather.Now finalRes = res;
            main.post(() -> {
                fetching = false;
                if (closed || finalRes == null) return;
                lastWeatherAt = finalRes.fetchedAt;
                bindWeather(finalRes);
            });
        });
    }

    private static boolean isHourDay(String lbl) {
        if (lbl == null) return true;
        if (lbl.contains("AM")) {
            return lbl.startsWith("6") || lbl.startsWith("7") || lbl.startsWith("8")
                    || lbl.startsWith("9") || lbl.startsWith("10") || lbl.startsWith("11");
        }
        if (lbl.contains("PM")) {
            return lbl.startsWith("12") || lbl.startsWith("1") || lbl.startsWith("2")
                    || lbl.startsWith("3") || lbl.startsWith("4") || lbl.startsWith("5");
        }
        return true;
    }

    private TextView label(float sp, int color, int fontRes) {
        TextView t = new TextView(ctx);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setIncludeFontPadding(false);
        t.setTypeface(UiFont.get(ctx, fontRes));
        return t;
    }

    private int dp(float v) {
        return Math.round(v * d);
    }

    void release() {
        closed = true;
        worker.shutdownNow();
    }
}
