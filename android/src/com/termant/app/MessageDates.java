package com.termant.app;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Calendar-aware message dates. Never substitutes a date for a legacy unknown. */
final class MessageDates {
    private MessageDates() { }

    static boolean sameDay(long a, long b) {
        Calendar x = Calendar.getInstance(), y = Calendar.getInstance();
        x.setTimeInMillis(a); y.setTimeInMillis(b);
        return x.get(Calendar.ERA) == y.get(Calendar.ERA)
                && x.get(Calendar.YEAR) == y.get(Calendar.YEAR)
                && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR);
    }

    static String label(long value, long now) {
        if (value <= 0) return "";
        if (sameDay(value, now)) return "Today";
        Calendar yesterday = Calendar.getInstance();
        yesterday.setTimeInMillis(now); yesterday.add(Calendar.DAY_OF_YEAR, -1);
        if (sameDay(value, yesterday.getTimeInMillis())) return "Yesterday";
        return new SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(new Date(value));
    }
}
