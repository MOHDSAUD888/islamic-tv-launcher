package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class EventsTest {

    @Test
    public void everyYearHolidaysNeedNoTable() {
        assertEquals("Republic Day", Events.holiday(2031, 1, 26));
        assertEquals("Christmas", Events.holiday(2026, 12, 25));
    }

    @Test
    public void datedFestivalsOnlyOnTheirDay() {
        assertEquals("Diwali", Events.holiday(2027, 10, 29));
        assertNull(Events.holiday(2028, 10, 29));
        assertNull(Events.holiday(2027, 10, 28));
    }
}
