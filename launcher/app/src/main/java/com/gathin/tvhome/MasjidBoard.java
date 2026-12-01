package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The screensaver for islamic_theme (ClockDream), as the prayer board of a masjid: a live clock with seconds, the
 * Gregorian and Hijri dates, the countdown to the next prayer, and a row of Tahajjud, the five prayers and sunrise
 * with the next one in gold. Ticks once a second while attached.
 */
final class MasjidBoard extends FrameLayout {

    private static final int GOLD = IslamicArt.GOLD;
    /** Fajr, Dhuhr, Asr, Maghrib, Isha, Tahajjud (AdhanActivity.PHOTO): a navy veil, light by day, deep at night. */
    private static final int[] VEIL = {0x800A1433, 0x400A1433, 0x4D0A1433, 0x660A1433, 0x990A1433, 0xA60A1433};
    /** The row, in the order of the day: Tahajjud, Fajr, sunrise, Dhuhr, Asr, Maghrib, Isha. */
    private static final int TAHAJJUD = -1, SUNRISE = -2;
    private static final int[] ROW = {TAHAJJUD, 0, SUNRISE, 1, 2, 3, 4};

    private final float d;
    private final int hijriOffset;
    private final LinearLayout board;
    private final TextView clock, seconds, ampm, date, hijri, festival, nextArabic, nextName, nextTime, countdown,
            monthName, hijriMonth, credit, azanOff;
    private final MonthView month;
    private final TextView[] eventDot = new TextView[3], eventName = new TextView[3], eventWhen = new TextView[3];
    private final LinearLayout[] card = new LinearLayout[ROW.length];
    private final TextView[] cardArabic = new TextView[ROW.length], cardName = new TextView[ROW.length],
            cardTime = new TextView[ROW.length];
    private final PrayerScene[] scene = new PrayerScene[ROW.length];
    private final Runnable tick = this::refresh, glow = this::glow;
    /** The rakat lines, the cards' and the legend's last, and the gold pills behind them that glow. */
    private final TextView[] rakat = new TextView[ROW.length + 1];
    private final GradientDrawable[] pill = new GradientDrawable[ROW.length + 1];
    private int lastMinute = -1, lastDay = -1, shown = -1;

    MasjidBoard(Context ctx) {
        super(ctx);
        d = getResources().getDisplayMetrics().density;
        hijriOffset = getResources().getInteger(R.integer.hijri_offset_days);
        setForeground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x4D000000, 0x14000000, 0x99000000}));   // the words at the top, the cards at the foot

        board = column(this);
        board.setGravity(Gravity.CENTER_HORIZONTAL);
        board.setPadding(dp(36), dp(16), dp(36), 0);

        // Three columns: the clock and the dates, the next prayer in a mihrab, the month and its occasions.
        LinearLayout top = row(board);
        LinearLayout.LayoutParams topAt = (LinearLayout.LayoutParams) top.getLayoutParams();
        topAt.width = LayoutParams.MATCH_PARENT;
        topAt.height = dp(310);

        LinearLayout left = column(top);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
        left.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout time = row(left);
        time.setGravity(Gravity.BOTTOM);
        clock = text(time, 80, 0xFFFFFFFF, R.string.font_light);
        seconds = text(time, 30, GOLD, R.string.font_regular);
        seconds.setPadding(dp(5), 0, 0, dp(10));
        ampm = text(time, 20, 0xB3FFFFFF, R.string.font_medium);
        ampm.setPadding(dp(8), 0, 0, dp(13));
        date = text(left, 19, 0xE6FFFFFF, R.string.font_regular);
        hijri = text(left, 19, GOLD, R.string.font_regular);
        hijri.setPadding(0, dp(6), 0, 0);
        festival = text(left, 14, 0xFF0B1733, R.string.font_medium);   // today's occasion; gone on other days
        festival.setShadowLayer(0, 0, 0, 0);
        festival.setBackground(box(GOLD, 12, GOLD));
        festival.setPadding(dp(12), dp(5), dp(12), dp(5));
        ((LinearLayout.LayoutParams) festival.getLayoutParams()).topMargin = dp(14);

        LinearLayout arch = column(top);
        arch.setLayoutParams(new LinearLayout.LayoutParams(dp(250), LayoutParams.MATCH_PARENT));
        arch.setGravity(Gravity.CENTER_HORIZONTAL);
        arch.setBackground(new Mihrab(d));
        arch.setPadding(0, dp(74), 0, 0);
        text(arch, 12, GOLD, R.string.font_medium).setText("NEXT PRAYER");
        nextArabic = text(arch, 26, GOLD, R.string.font_regular);
        nextArabic.setPadding(0, dp(8), 0, 0);
        nextName = text(arch, 22, 0xFFFFFFFF, R.string.font_medium);
        nextName.setPadding(0, dp(2), 0, 0);
        nextTime = text(arch, 36, 0xFFFFFFFF, R.string.font_medium);
        nextTime.setPadding(0, dp(8), 0, 0);
        countdown = text(arch, 26, GOLD, R.string.font_medium);
        countdown.setPadding(0, dp(6), 0, dp(2));
        text(arch, 12, 0x99FFFFFF, R.string.font_regular).setText("Time remaining");
        azanOff = text(arch, 12, MonthView.CORAL, R.string.font_medium);   // Home's Azan switch is off
        azanOff.setText("Azan off");
        azanOff.setPadding(0, dp(6), 0, 0);
        // The maker's name at the foot of the mihrab, a quiet echo of NEXT PRAYER at its top: maker_name in config.xml.
        String maker = ctx.getString(R.string.maker_name).trim();
        if (!maker.isEmpty()) {
            arch.addView(new View(ctx), new LinearLayout.LayoutParams(1, 0, 1f));   // pushes it to the bottom
            View rule = new View(ctx);
            rule.setBackgroundColor(0x66E8C36A);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(28), Math.max(1, dp(1)));
            lp.bottomMargin = dp(6);
            arch.addView(rule, lp);
            TextView made = text(arch, 10, 0xB3E8C36A, R.string.font_medium);
            made.setText("MADE BY " + maker.toUpperCase(Locale.US));
            made.setLetterSpacing(0.12f);
            made.setPadding(0, 0, 0, dp(14));
        }

        LinearLayout right = column(top);
        right.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
        right.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout cal = column(right);
        cal.setLayoutParams(new LinearLayout.LayoutParams(dp(260), LayoutParams.WRAP_CONTENT));
        cal.setBackground(box(0xB30B1733, 16, 0x73E8C36A));
        cal.setPadding(dp(14), dp(12), dp(14), dp(12));
        monthName = text(cal, 15, GOLD, R.string.font_medium);
        hijriMonth = text(cal, 11, 0x99FFFFFF, R.string.font_regular);
        hijriMonth.setPadding(0, dp(2), 0, dp(6));
        month = new MonthView(ctx, hijriOffset);
        cal.addView(month, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(146)));
        TextView soon = text(cal, 11, GOLD, R.string.font_medium);
        soon.setText("UPCOMING");
        soon.setPadding(0, dp(8), 0, dp(2));
        for (int i = 0; i < eventName.length; i++) {
            LinearLayout line = row(cal);
            line.getLayoutParams().width = LayoutParams.MATCH_PARENT;
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, dp(3), 0, 0);
            eventDot[i] = text(line, 9, GOLD, R.string.font_regular);
            eventDot[i].setText("●  ");
            eventName[i] = text(line, 12, 0xE6FFFFFF, R.string.font_regular);
            eventName[i].setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
            eventName[i].setSingleLine(true);
            eventName[i].setEllipsize(android.text.TextUtils.TruncateAt.END);
            eventWhen[i] = text(line, 11, 0x99FFFFFF, R.string.font_regular);
        }

        // The photo's credit, as its licence asks.
        LinearLayout foot = column(this);
        foot.setLayoutParams(new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.END | Gravity.BOTTOM));
        ((LayoutParams) foot.getLayoutParams()).setMargins(0, 0, dp(16), dp(6));
        credit = text(foot, 10, 0x99FFFFFF, R.string.font_regular);

        LinearLayout cards = row(board);
        LinearLayout.LayoutParams at = (LinearLayout.LayoutParams) cards.getLayoutParams();
        at.width = LayoutParams.MATCH_PARENT;
        at.topMargin = dp(14);
        for (int c = 0; c < ROW.length; c++) {
            card[c] = column(cards);
            card[c].setGravity(Gravity.CENTER_HORIZONTAL);
            card[c].setPadding(0, dp(12), 0, dp(12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(5), 0, dp(5), 0);
            card[c].setLayoutParams(lp);
            scene[c] = new PrayerScene(c, d);   // the row is in PrayerScene's order
            card[c].setBackground(scene[c]);
            cardArabic[c] = text(card[c], 20, GOLD, R.string.font_regular);
            cardName[c] = text(card[c], 15, 0xCCFFFFFF, R.string.font_regular);
            cardName[c].setPadding(0, dp(4), 0, dp(6));
            cardTime[c] = text(card[c], 24, 0xFFFFFFFF, R.string.font_medium);
            TextView line = glowing(card[c], c);
            line.setMaxLines(1);   // Isha's six groups shrink to fit the card
            line.setAutoSizeTextTypeUniformWithConfiguration(8, 13, 1, TypedValue.COMPLEX_UNIT_SP);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(22));
            rp.setMargins(dp(6), dp(6), dp(6), 0);
            line.setLayoutParams(rp);
        }
        TextView legend = glowing(board, ROW.length);
        legend.setText("Rakat  ·  S Sunnat   F Farz   N Nafl   W Witr");
        legend.setPadding(dp(14), dp(4), dp(14), dp(4));
        ((LinearLayout.LayoutParams) legend.getLayoutParams()).topMargin = dp(10);
    }

    /** A rakat line: warm white with a gold glow, on a dark pill with a gold edge that glow() makes breathe. */
    private TextView glowing(LinearLayout parent, int i) {
        TextView t = rakat[i] = text(parent, 13, 0xFFFFF1C9, R.string.font_medium);
        t.setGravity(Gravity.CENTER);
        t.setShadowLayer(dp(6), 0, 0, GOLD);   // fixed: a blur that changes each frame doubled the board's CPU
        t.setBackground(pill[i] = box(0xA6140E00, 11, GOLD));
        return t;
    }

    /** The rakat pills' breathing, on instants of the scenes' 66 ms frames so both share one redraw. */
    private void glow() {
        long now = SystemClock.uptimeMillis();
        float p = 0.5f + 0.5f * (float) Math.sin(now * 2 * Math.PI / 2400);
        for (GradientDrawable g : pill) g.setAlpha(Math.round(110 + 145 * p));
        postDelayed(glow, 132 - now % 132);   // every other scene frame: the slow breath needs no more
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refresh();
        glow();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        removeCallbacks(glow);
        super.onDetachedFromWindow();
    }

    private void refresh() {
        Calendar now = Waqt.calendar(getContext());
        long ms = now.getTimeInMillis();
        if (!Waqt.known(getContext())) {   // a clock reset by a power cut: no wrong times while Waqt asks the internet
            clock.setText("--:--");
            seconds.setText(null);
            ampm.setText(null);
            date.setText("Time not set  ·  checking the internet");
            lastMinute = lastDay = -1;
            Waqt.checkIfDue(getContext(), null);
            postDelayed(tick, 2000);
            return;
        }
        Date at = new Date(ms);
        clock.setText(new SimpleDateFormat("h:mm", Locale.US).format(at));
        seconds.setText(new SimpleDateFormat("ss", Locale.US).format(at));
        ampm.setText(new SimpleDateFormat("a", Locale.US).format(at));

        int minute = now.get(Calendar.MINUTE);
        if (minute != lastMinute) {   // the rest changes at most once a minute
            lastMinute = minute;
            Context app = getContext().getApplicationContext();
            Waqt.checkIfDue(app, () -> Salah.schedule(app));   // the internet's check every few hours
            date.setText(new SimpleDateFormat("EEEE, d MMMM", Locale.US).format(at));
            hijri.setText(Dashboard.hijriDate(ms, hijriOffset));
            // The switch is on Home, so it cannot change while the board shows: a check a minute is plenty.
            azanOff.setVisibility(Salah.azanOn(getContext()) ? GONE : VISIBLE);
            int today = now.get(Calendar.DAY_OF_YEAR);
            if (today != lastDay) {   // the calendar changes once a day
                lastDay = today;
                monthName.setText(new SimpleDateFormat("MMMM yyyy", Locale.US).format(at).toUpperCase(Locale.US));
                hijriMonth.setText(Dashboard.hijriDate(ms, hijriOffset).replaceFirst("^\\d+ ", ""));
                month.show(now);
                List<String[]> soon = Events.upcoming(now, hijriOffset, eventName.length);
                for (int i = 0; i < eventName.length; i++) {
                    ((View) eventName[i].getParent()).setVisibility(i < soon.size() ? VISIBLE : GONE);
                    if (i >= soon.size()) continue;
                    String[] e = soon.get(i);
                    eventDot[i].setTextColor("i".equals(e[3]) ? GOLD : MonthView.CORAL);
                    eventName[i].setText(e[0] + "   " + e[1]);
                    eventWhen[i].setText(e[2]);
                }
                boolean on = !soon.isEmpty() && "Today".equals(soon.get(0)[2]);
                festival.setText(on ? "Today  ·  " + soon.get(0)[1] : null);
                festival.setVisibility(on ? VISIBLE : GONE);
            }
        }

        double[] day = Salah.day(getContext(), now);
        double hour = now.get(Calendar.HOUR_OF_DAY) + minute / 60.0 + now.get(Calendar.SECOND) / 3600.0;
        int k = Salah.photo(getContext(), day, hour);
        if (k != shown) {
            shown = k;
            setBackground(backdrop(k));
            credit.setText(AdhanActivity.CREDIT[k]);
        }
        // The next of Tahajjud and the five, whichever comes first from now, round the clock.
        int next = -1;
        double wait = 25;
        for (int c = 0; c < ROW.length; c++) {
            if (ROW[c] == SUNRISE) continue;
            double w = (time(day, ROW[c], now) - hour + 24) % 24;
            if (w < wait) {
                wait = w;
                next = c;
            }
        }
        for (int c = 0; c < ROW.length; c++) {
            int r = ROW[c];
            cardArabic[c].setText(r == TAHAJJUD ? "التهجد" : r == SUNRISE ? "الشروق" : Salah.arabic(r, now));
            cardName[c].setText(r == TAHAJJUD ? "Tahajjud" : r == SUNRISE ? "Sunrise" : Salah.name(r, now));
            cardTime[c].setText(Dashboard.clock(time(day, r, now)));
            rakat[c].setText(r == SUNRISE ? "No salah" : Salah.rakat(r == TAHAJJUD ? Salah.TAHAJJUD : r, now));
            boolean gold = c == next;
            cardTime[c].setTextColor(gold ? GOLD : 0xFFFFFFFF);
            scene[c].setNext(gold);
        }
        nextArabic.setText(cardArabic[next].getText());
        nextName.setText(cardName[next].getText());
        nextTime.setText(cardTime[next].getText());
        int s = (int) Math.round(wait * 3600);
        countdown.setText(String.format(Locale.US, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60));
        postDelayed(tick, 1000 - ms % 1000 + 20);
    }

    /** The masjid photo of the hour under its navy veil, so the board shows the day by day and the night by night. */
    private Drawable backdrop(int k) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inMutable = true;
        Bitmap b = BitmapFactory.decodeResource(getResources(), AdhanActivity.PHOTO[k], o);
        new Canvas(b).drawColor(VEIL[k]);
        return new BitmapDrawable(getResources(), b);
    }

    private double time(double[] day, int r, Calendar now) {
        return r == TAHAJJUD ? Salah.nextTahajjud(getContext(), now) : r == SUNRISE ? day[1] : day[Salah.INDEX[r]];
    }

    private GradientDrawable box(int fill, int radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(1.5f), stroke);
        return g;
    }

    private LinearLayout column(android.view.ViewGroup parent) {
        LinearLayout l = new LinearLayout(getContext());
        l.setOrientation(LinearLayout.VERTICAL);
        parent.addView(l, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return l;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout l = new LinearLayout(getContext());
        parent.addView(l, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        return l;
    }

    private TextView text(LinearLayout parent, int sp, int color, int font) {
        TextView t = new TextView(getContext());
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setTypeface(UiFont.get(getContext(), font));
        t.setShadowLayer(dp(3), 0, dp(1), 0xCC000000);
        parent.addView(t, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        return t;
    }

    private int dp(float v) {
        return Math.round(v * d);
    }
}
