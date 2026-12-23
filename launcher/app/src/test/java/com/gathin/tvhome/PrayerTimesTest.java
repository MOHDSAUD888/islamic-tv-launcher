package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PrayerTimesTest {

    @Test
    public void lucknowKarachiHanafiOrderAndRange() {
        double[] t = PrayerTimes.compute(2026, 12, 12, 26.85, 80.95, 5.5, PrayerTimes.ASR_HANAFI);
        assertEquals(6, t.length);
        for (int i = 1; i < t.length; i++) {
            assertTrue("Expected strictly increasing prayer times at index " + i, t[i] > t[i - 1]);
        }
        assertTrue(t[0] > 4.5 && t[0] < 6.0);   // Fajr
        assertTrue(t[2] > 11.5 && t[2] < 12.5); // Dhuhr
        assertTrue(t[4] > 16.8 && t[4] < 18.0); // Maghrib
    }

    @Test
    public void hanafiAsrIsLaterThanStandard() {
        double[] hanafi = PrayerTimes.compute(2026, 6, 21, 26.85, 80.95, 5.5, PrayerTimes.ASR_HANAFI);
        double[] shafi = PrayerTimes.compute(2026, 6, 21, 26.85, 80.95, 5.5, PrayerTimes.ASR_STANDARD);
        assertTrue(hanafi[3] > shafi[3] + 0.5);
        assertEquals(hanafi[2], shafi[2], 1e-6);
    }

    @Test
    public void calculationMethodsShiftFajrAndIsha() {
        double[] karachi = PrayerTimes.compute(2026, 3, 21, 26.85, 80.95, 5.5,
                PrayerTimes.ASR_HANAFI, PrayerTimes.angles(PrayerTimes.METHOD_KARACHI)[0],
                PrayerTimes.angles(PrayerTimes.METHOD_KARACHI)[1]);
        double[] isna = PrayerTimes.compute(2026, 3, 21, 26.85, 80.95, 5.5,
                PrayerTimes.ASR_HANAFI, PrayerTimes.angles(PrayerTimes.METHOD_ISNA)[0],
                PrayerTimes.angles(PrayerTimes.METHOD_ISNA)[1]);
        assertTrue(karachi[0] < isna[0]);
        assertTrue(karachi[5] > isna[5]);
    }
}
