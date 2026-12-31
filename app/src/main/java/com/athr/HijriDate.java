package com.athr;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The Hijri date as Umm al-Qura computes it, not from a table of guessed month starts.
 * Android carries the calendar in its ICU data, so the conversion runs offline and the
 * month length of the day asked for is the one the calendar itself holds. The weekday and
 * the month name come out in Arabic, and the digits are Arabic-Indic like the rest of the app.
 */
public final class HijriDate {

    private HijriDate() {
    }

    /** «الخميس • ٢٢ رجب ١٤٤٨ هـ» for the given instant. */
    public static String format(long millis) {
        String weekday = new SimpleDateFormat("EEEE", new Locale("ar")).format(new Date(millis));
        int[] hijri = of(millis);
        String monthName = monthName(hijri[1]);
        return weekday + " • " + arabic(hijri[2]) + " " + monthName + " " + arabic(hijri[0])
                + " هـ";
    }

    /** Year, month (1-12) and day of the month in the Hijri calendar. */
    public static int[] of(long millis) {
        try {
            android.icu.util.IslamicCalendar cal = new android.icu.util.IslamicCalendar(
                    android.icu.util.TimeZone.getDefault(),
                    android.icu.util.ULocale.forLanguageTag("ar"));
            try {
                cal.setCalendarType(
                        android.icu.util.IslamicCalendar.CalendarType.ISLAMIC_UMALQURA);
            } catch (Throwable ignored) {
                // an ICU build without the Umm al-Qura type keeps its own Islamic calendar,
                // which is still a real conversion and never a lookup of guessed months
            }
            cal.setTimeInMillis(millis);
            return new int[]{
                    cal.get(android.icu.util.Calendar.YEAR),
                    cal.get(android.icu.util.Calendar.MONTH) + 1,
                    cal.get(android.icu.util.Calendar.DAY_OF_MONTH)};
        } catch (Throwable ignored) {
            return tabular(millis);
        }
    }

    /**
     * The arithmetic (tabular) Islamic calendar, used only if the device's ICU data cannot
     * be read at all. It can differ from Umm al-Qura by a day at a month boundary, which is
     * why it is the fallback and not the method.
     */
    private static int[] tabular(long millis) {
        TimeZone zone = TimeZone.getDefault();
        long local = millis + zone.getOffset(millis);
        long days = Math.floorDiv(local, 86400000L);
        long jd = days + 2440588L;
        long l0 = jd - 1948440 + 10632;
        long n = (l0 - 1) / 10631;
        l0 = l0 - 10631 * n + 354;
        long j = (Math.floorDiv(10985 - l0, 5316) * Math.floorDiv(50 * l0, 17719))
                + (Math.floorDiv(l0, 5670) * Math.floorDiv(43 * l0, 15238));
        l0 = l0 - (Math.floorDiv(30 - j, 15) * Math.floorDiv(17719 * j, 50))
                - (Math.floorDiv(j, 16) * Math.floorDiv(15238 * j, 43)) + 29;
        long month = Math.floorDiv(24 * l0, 709);
        long day = l0 - Math.floorDiv(709 * month, 24);
        long year = 30 * n + j - 30;
        return new int[]{(int) year, (int) month, (int) day};
    }

    private static final String[] MONTHS = {
            "محرم", "صفر", "ربيع الأول", "ربيع الآخر", "جمادى الأولى", "جمادى الآخرة",
            "رجب", "شعبان", "رمضان", "شوال", "ذو القعدة", "ذو الحجة"};

    private static String monthName(int month) {
        if (month < 1 || month > 12) {
            return "";
        }
        return MONTHS[month - 1];
    }

    private static String arabic(int value) {
        String digits = String.valueOf(value);
        StringBuilder out = new StringBuilder(digits.length());
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            out.append(c >= '0' && c <= '9' ? (char) ('\u0660' + (c - '0')) : c);
        }
        return out.toString();
    }
}
