package com.termant.app;

import java.util.Calendar;
import java.util.TimeZone;

/** Date boundaries must follow the phone's calendar, including DST and New Year. */
public final class MessageDatesTest {
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    private static long at(int year, int month, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance(); c.clear(); c.set(year, month - 1, day, hour, minute); return c.getTimeInMillis();
    }
    public static void main(String[] args) {
        TimeZone old = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            long now = at(2025, 3, 10, 0, 30), yesterday = at(2025, 3, 9, 0, 30);
            check("".equals(MessageDates.label(0, now)), "unknown legacy date must be blank");
            check("Today".equals(MessageDates.label(now, now)), "today");
            check("Yesterday".equals(MessageDates.label(yesterday, now)), "DST yesterday");
            check(!MessageDates.sameDay(now, yesterday), "day boundary");
            check("Yesterday".equals(MessageDates.label(at(2024, 12, 31, 23, 0), at(2025, 1, 1, 0, 5))), "year boundary");
            check("1 Jan 2024".equals(MessageDates.label(at(2024, 1, 1, 10, 0), now)), "older date");
        } finally { TimeZone.setDefault(old); }
        System.out.println("Message date boundaries: PASS");
    }
}
