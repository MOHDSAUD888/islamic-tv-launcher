package com.gathin.tvhome;

import android.icu.util.IslamicCalendar;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.text.SimpleDateFormat;

/**
 * The year's occasions for the masjid board's calendar: the Islamic ones from the Hijri date the TV shows, and India's
 * holidays and festivals (Uttar Pradesh and the central government's lists).
 */
final class Events {

    private Events() {
    }

    /** The Islamic occasion on the Hijri day of dayMillis, or null. */
    static String islamic(long dayMillis, int hijriOffset) {
        IslamicCalendar ic = Dashboard.hijri(dayMillis, hijriOffset);
        int month = ic.get(IslamicCalendar.MONTH), day = ic.get(IslamicCalendar.DAY_OF_MONTH);
        if (month == 0 && day == 1)  return "Islamic New Year";
        if (month == 0 && day == 10) return "Ashura";
        if (month == 2 && day == 12) return "Eid Milad-un-Nabi";
        if (month == 6 && day == 13) return "Imam Ali's Birthday";
        if (month == 6 && day == 27) return "Shab-e-Miraj";
        if (month == 7 && day == 15) return "Shab-e-Barat";
        if (month == 8 && day == 1)  return "Ramadan begins";
        if (month == 8 && day == 27) return "Shab-e-Qadr";
        if (month == 9 && day == 1)  return "Eid ul-Fitr";
        if (month == 11 && day == 9) return "Day of Arafah";
        if (month == 11 && day == 10) return "Eid ul-Adha";
        return null;
    }

    // shortcut: dated festivals run to 2027 (UP and DoPT lists); add each new year's rows when the lists come out.
    private static final String[][] DATED = {
            {"2026-11-24","Guru Nanak Jayanti"},
            {"2027-01-14","Makar Sankranti"},
            {"2027-02-11","Basant Panchami"},
            {"2027-02-20","Sant Ravidas Jayanti"},
            {"2027-03-06","Maha Shivratri"},
            {"2027-03-22","Holika Dahan"},
            {"2027-03-23","Holi"},
            {"2027-03-26","Good Friday"},
            {"2027-04-07","Navratri begins"},
            {"2027-04-15","Ram Navami"},
            {"2027-04-19","Mahavir Jayanti"},
            {"2027-05-20","Buddha Purnima"},
            {"2027-08-17","Raksha Bandhan"},
            {"2027-08-24","Janmashtami"},
            {"2027-09-04","Ganesh Chaturthi"},
            {"2027-10-08","Maha Navami"},
            {"2027-10-09","Dussehra"},
            {"2027-10-18","Karwa Chauth"},
            {"2027-10-29","Diwali"},
            {"2027-10-30","Govardhan Puja"},
            {"2027-10-31","Bhai Dooj"},
            {"2027-11-04","Chhath Puja"},
            {"2027-11-14","Guru Nanak Jayanti"}
    };

    /** India's holiday or festival on that date (month1 is 1 to 12), or null; the every-year ones win. */
    static String holiday(int year, int month1, int day) {
        if (month1 == 1 && day == 26) return "Republic Day";
        if (month1 == 4 && day == 14) return "Ambedkar Jayanti";
        if (month1 == 8 && day == 15) return "Independence Day";
        if (month1 == 10 && day == 2) return "Gandhi Jayanti";
        if (month1 == 12 && day == 25) return "Christmas";

        String key = String.format(Locale.US, "%04d-%02d-%02d", year, month1, day);
        for (String[] entry : DATED) {
            if (entry[0].equals(key)) {
                return entry[1];
            }
        }
        return null;
    }

    /** 1 for an Islamic occasion on that day, 2 for a holiday or festival, 0 for neither. */
    static int kind(Calendar day, int hijriOffset) {
        Calendar noon = noon(day);
        if (islamic(noon.getTimeInMillis(), hijriOffset) != null) return 1;
        return holiday(noon.get(Calendar.YEAR), noon.get(Calendar.MONTH) + 1, noon.get(Calendar.DAY_OF_MONTH)) != null
                ? 2 : 0;
    }

    /**
     * Up to count occasions from today on, within 400 days: {"Dec 25", name, "Today" / "Tomorrow" / "in N days",
     * "i" Islamic or "h" holiday}. On a day with both, the Islamic one comes first.
     */
    static List<String[]> upcoming(Calendar today, int hijriOffset, int count) {
        List<String[]> out = new ArrayList<>();
        Calendar c = noon(today);
        SimpleDateFormat f = new SimpleDateFormat("MMM d", Locale.US);
        for (int n = 0; n < 400 && out.size() < count; n++, c.add(Calendar.DAY_OF_MONTH, 1)) {
            String when = n == 0 ? "Today" : n == 1 ? "Tomorrow" : "in " + n + " days";
            String i = islamic(c.getTimeInMillis(), hijriOffset);
            String h = holiday(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
            if (i != null) out.add(new String[]{f.format(c.getTime()), i, when, "i"});
            if (h != null && out.size() < count) out.add(new String[]{f.format(c.getTime()), h, when, "h"});
        }
        return out;
    }

    /** Midday of the day, clear of any change of date at midnight. */
    private static Calendar noon(Calendar day) {
        Calendar c = (Calendar) day.clone();
        c.set(Calendar.HOUR_OF_DAY, 12);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c;
    }
}
