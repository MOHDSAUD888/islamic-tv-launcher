package com.gathin.tvhome;

/**
 * The five prayer times for a place and a day, from the sun's position alone: no network and no tables. The usual
 * astronomical method (as praytimes.org describes it): Dhuhr at solar noon, Fajr and Isha when the sun is a set
 * angle under the horizon, sunrise and Maghrib at 0.833 degrees (refraction and the sun's radius), and Asr when a
 * shadow is its object's length times a factor, plus its length at noon.
 */
final class PrayerTimes {

    /** Fajr and Isha angle of the University of Islamic Sciences, Karachi, the method in use across South Asia. */
    static final double KARACHI_ANGLE = 18;
    /** Supported calculation methods: Karachi (18/18), MWL (18/17), ISNA (15/15), Egyptian (19.5/17.5). */
    static final int METHOD_KARACHI = 0, METHOD_MWL = 1, METHOD_ISNA = 2, METHOD_EGYPT = 3;
    private static final double[][] METHOD_ANGLES = {{18, 18}, {18, 17}, {15, 15}, {19.5, 17.5}};
    private static final String[] METHOD_NAMES = {
            "Karachi (18° / 18°)", "MWL (18° / 17°)", "ISNA (15° / 15°)", "Egyptian (19.5° / 17.5°)"};
    /** Asr shadow factor: 2 in the Hanafi school, 1 in the others. */
    static final int ASR_HANAFI = 2, ASR_STANDARD = 1;

    private PrayerTimes() {
    }

    static double[] angles(int method) {
        return METHOD_ANGLES[Math.max(0, Math.min(METHOD_ANGLES.length - 1, method))];
    }

    static String methodName(int method) {
        return METHOD_NAMES[Math.max(0, Math.min(METHOD_NAMES.length - 1, method))];
    }

    static int methodCount() {
        return METHOD_NAMES.length;
    }

    /**
     * Local clock hours (0..24, fractional) of Fajr, sunrise, Dhuhr, Asr, Maghrib and Isha, in that order. month is
     * 1..12, tzHours the zone's offset from UTC on that day. Not for latitudes where the sun stays up or down.
     */
    static double[] compute(int year, int month, int day, double lat, double lon, double tzHours, int asrFactor) {
        return compute(year, month, day, lat, lon, tzHours, asrFactor, KARACHI_ANGLE, KARACHI_ANGLE);
    }

    static double[] compute(int year, int month, int day, double lat, double lon, double tzHours, int asrFactor,
            double fajrAngle, double ishaAngle) {
        int a = (14 - month) / 12, y = year + 4800 - a, m = month + 12 * a - 3;
        double jd = day + (153 * m + 2) / 5 + 365L * y + y / 4 - y / 100 + y / 400 - 32045 - 0.5 - lon / 360.0;
        double d = jd - 2451545.0;
        double g = Math.toRadians(mod(357.529 + 0.98560028 * d, 360));
        double q = mod(280.459 + 0.98564736 * d, 360);
        double l = Math.toRadians(mod(q + 1.915 * Math.sin(g) + 0.020 * Math.sin(2 * g), 360));
        double e = Math.toRadians(23.439 - 0.00000036 * d);
        double ra = mod(Math.toDegrees(Math.atan2(Math.cos(e) * Math.sin(l), Math.cos(l))), 360) / 15;
        double dec = Math.asin(Math.sin(e) * Math.sin(l));
        double eqt = q / 15 - ra;
        if (eqt > 12) eqt -= 24;
        if (eqt < -12) eqt += 24;
        double noon = 12 + tzHours - lon / 15 - eqt;
        double la = Math.toRadians(lat);
        double fajr = hourAngle(Math.sin(Math.toRadians(-fajrAngle)), la, dec);
        double isha = ishaAngle == fajrAngle ? fajr : hourAngle(Math.sin(Math.toRadians(-ishaAngle)), la, dec);
        double horizon = hourAngle(Math.sin(Math.toRadians(-0.833)), la, dec);
        double asr = hourAngle(Math.sin(Math.atan(1 / (asrFactor + Math.tan(Math.abs(la - dec))))), la, dec);
        return new double[]{noon - fajr, noon - horizon, noon, noon + asr, noon + horizon, noon + isha};
    }

    /** Hours between solar noon and the sun standing at the altitude whose sine is given. */
    private static double hourAngle(double sinAltitude, double lat, double dec) {
        double cos = (sinAltitude - Math.sin(lat) * Math.sin(dec)) / (Math.cos(lat) * Math.cos(dec));
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cos)))) / 15;
    }

    private static double mod(double v, double by) {
        double r = v % by;
        return r < 0 ? r + by : r;
    }
}
