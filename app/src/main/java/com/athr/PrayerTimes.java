package com.athr;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Prayer times by the Egyptian General Authority of Survey, the method the published
 * Egyptian tables are built on: Fajr at 19.5 degrees below the horizon, Isha at 17.5,
 * sunrise and Maghrib at the sun's centre 0.833 below it, Asr at one shadow length.
 * No extra margins and no per-prayer offsets; the result is rounded to the nearest minute.
 *
 * <p>The solar equations are the standard ones. The result is in the device's own zone,
 * read for that date, so Egypt's summer time (UTC+3 from the last Friday of April to the
 * last Thursday of October) follows the phone and is never a fixed offset here.
 */
public final class PrayerTimes {

    public static final int FAJR = 0;
    public static final int SUNRISE = 1;
    public static final int DHUHR = 2;
    public static final int ASR = 3;
    public static final int MAGHRIB = 4;
    public static final int ISHA = 5;

    /** The names in the order above, as the app prints them. */
    public static final String[] NAMES = {"الفجر", "الشروق", "الظهر", "العصر", "المغرب", "العشاء"};

    private static final double FAJR_ANGLE = 19.5;
    private static final double ISHA_ANGLE = 17.5;
    private static final double HORIZON = 0.833;
    private static final double ASR_SHADOW = 1.0;
    private static final double DEG = Math.PI / 180.0;

    private PrayerTimes() {
    }

    /**
     * Minutes from local midnight for the six times, in the order of the constants above.
     *
     * @param lat  latitude, north positive
     * @param lng  longitude, east positive
     * @param year the Gregorian year of the local date
     * @param month the Gregorian month, 1 for January
     * @param day   the day of the month
     */
    public static int[] forDay(double lat, double lng, int year, int month, int day) {
        TimeZone zone = TimeZone.getDefault();
        Calendar probe = Calendar.getInstance(zone);
        probe.clear();
        probe.set(year, month - 1, day, 12, 0, 0);
        double tz = zone.getOffset(probe.getTimeInMillis()) / 3600000.0;

        double jd = julian(year, month, day) - lng / (15.0 * 24.0);

        double[] hours = new double[6];
        hours[FAJR] = angleTime(jd, lat, FAJR_ANGLE, 5.0 / 24.0, true);
        hours[SUNRISE] = angleTime(jd, lat, HORIZON, 6.0 / 24.0, true);
        hours[DHUHR] = midDay(jd, 12.0 / 24.0);
        hours[ASR] = asrTime(jd, lat, 13.0 / 24.0);
        hours[MAGHRIB] = angleTime(jd, lat, HORIZON, 18.0 / 24.0, false);
        hours[ISHA] = angleTime(jd, lat, ISHA_ANGLE, 18.0 / 24.0, false);

        int[] out = new int[6];
        for (int i = 0; i < 6; i++) {
            double local = fixHour(hours[i] + tz - lng / 15.0);
            int minutes = (int) Math.round(local * 60.0);
            if (minutes >= 24 * 60) {
                minutes -= 24 * 60;
            }
            out[i] = minutes;
        }
        return out;
    }

    /** The instant a minute-from-midnight falls on, for the local date given. */
    public static long instant(int year, int month, int day, int minutesFromMidnight) {
        Calendar cal = Calendar.getInstance();
        cal.clear();
        cal.set(year, month - 1, day, 0, 0, 0);
        cal.add(Calendar.MINUTE, minutesFromMidnight);
        return cal.getTimeInMillis();
    }

    // ------------------------------------------------------------------ solar position

    private static double julian(int year, int month, int day) {
        int y = year;
        int m = month;
        if (m <= 2) {
            y -= 1;
            m += 12;
        }
        double a = Math.floor(y / 100.0);
        double b = 2 - a + Math.floor(a / 4.0);
        return Math.floor(365.25 * (y + 4716)) + Math.floor(30.6001 * (m + 1))
                + day + b - 1524.5;
    }

    /** Declination in degrees and the equation of time in hours, for a Julian day. */
    private static double[] sunPosition(double jd) {
        double d = jd - 2451545.0;
        double g = fixAngle(357.529 + 0.98560028 * d);
        double q = fixAngle(280.459 + 0.98564736 * d);
        double l = fixAngle(q + 1.915 * sin(g) + 0.020 * sin(2 * g));
        double e = 23.439 - 0.00000036 * d;
        double ra = fixHour(Math.atan2(cos(e) * sin(l), cos(l)) / DEG / 15.0);
        double decl = Math.asin(sin(e) * sin(l)) / DEG;
        double eqt = q / 15.0 - ra;
        return new double[]{decl, eqt};
    }

    private static double midDay(double jd, double portion) {
        return fixHour(12.0 - sunPosition(jd + portion)[1]);
    }

    private static double angleTime(double jd, double lat, double angle, double portion,
                                    boolean beforeNoon) {
        double decl = sunPosition(jd + portion)[0];
        double noon = midDay(jd, portion);
        double numerator = -sin(angle) - sin(decl) * sin(lat);
        double denominator = cos(decl) * cos(lat);
        double ratio = numerator / denominator;
        if (ratio > 1.0) {
            ratio = 1.0;
        } else if (ratio < -1.0) {
            ratio = -1.0;
        }
        double v = Math.acos(ratio) / DEG / 15.0;
        return noon + (beforeNoon ? -v : v);
    }

    private static double asrTime(double jd, double lat, double portion) {
        double decl = sunPosition(jd + portion)[0];
        double angle = -Math.atan(1.0 / (ASR_SHADOW + tan(Math.abs(lat - decl)))) / DEG;
        return angleTime(jd, lat, angle, portion, false);
    }

    // ------------------------------------------------------------------ trigonometry

    private static double sin(double degrees) {
        return Math.sin(degrees * DEG);
    }

    private static double cos(double degrees) {
        return Math.cos(degrees * DEG);
    }

    private static double tan(double degrees) {
        return Math.tan(degrees * DEG);
    }

    private static double fixAngle(double a) {
        return fix(a, 360.0);
    }

    private static double fixHour(double a) {
        return fix(a, 24.0);
    }

    private static double fix(double a, double b) {
        double r = a - b * Math.floor(a / b);
        return r < 0 ? r + b : r;
    }
}
