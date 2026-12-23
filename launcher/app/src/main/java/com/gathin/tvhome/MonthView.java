package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

import java.util.Calendar;

/**
 * This month as a grid, Sunday first, on the masjid board: today in a gold disc, a gold dot under each Islamic
 * occasion and a coral one under each holiday or festival (Events). show() works the month out once a day.
 */
final class MonthView extends View {

    static final int CORAL = 0xFFFF9E7A;
    private static final String[] WEEK = {"S", "M", "T", "W", "T", "F", "S"};

    private final int hijriOffset;
    private final float d;
    private final Paint number = new Paint(Paint.ANTI_ALIAS_FLAG), week = new Paint(Paint.ANTI_ALIAS_FLAG),
            mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** Events.kind of each day of the month, by its date. */
    private final int[] kind = new int[32];
    private int days, first, today;

    MonthView(Context ctx, int hijriOffset) {
        super(ctx);
        this.hijriOffset = hijriOffset;
        d = getResources().getDisplayMetrics().density;
        float sp = getResources().getDisplayMetrics().scaledDensity;
        number.setTextAlign(Paint.Align.CENTER);
        number.setTextSize(12 * sp);
        number.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        week.set(number);
        week.setTextSize(10 * sp);
        week.setColor(0x80FFFFFF);
    }

    void show(Calendar now) {
        show(now, hijriOffset);
    }

    void show(Calendar now, int offset) {
        Calendar c = (Calendar) now.clone();
        today = c.get(Calendar.DAY_OF_MONTH);
        days = c.getActualMaximum(Calendar.DAY_OF_MONTH);
        c.set(Calendar.DAY_OF_MONTH, 1);
        first = c.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY;
        for (int i = 1; i <= days; i++, c.add(Calendar.DAY_OF_MONTH, 1)) kind[i] = Events.kind(c, offset);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int weeks = (first + days + 6) / 7;   // 4 to 6 rows, spread over the height
        float cw = getWidth() / 7f, head = 18 * d, rh = (getHeight() - head) / Math.max(weeks, 1);
        for (int i = 0; i < 7; i++) c.drawText(WEEK[i], cw * (i + 0.5f), head - 6 * d, week);
        for (int i = 1; i <= days; i++) {
            int cell = first + i - 1;
            float x = cw * (cell % 7 + 0.5f), y = head + rh * (cell / 7 + 0.5f);
            if (i == today) {
                mark.setColor(IslamicArt.GOLD);
                c.drawCircle(x, y, Math.min(cw, rh) * 0.42f, mark);
            }
            number.setColor(i == today ? 0xFF0B1733 : 0xE6FFFFFF);
            c.drawText(Integer.toString(i), x, y + number.getTextSize() * 0.35f, number);
            if (kind[i] == 0) continue;
            mark.setColor(kind[i] == 1 ? IslamicArt.GOLD : CORAL);
            c.drawCircle(x, y + rh / 2 - 1.5f * d, 2 * d, mark);
        }
    }
}
