package com.athr;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;

/**
 * Puts the next adhan on the system alarm clock, so it sounds with the app closed.
 *
 * <p>From Android 12 an app must be allowed to schedule exact alarms; when it is not, the
 * alarm is still set, inexactly, and the settings screen says so rather than letting the
 * adhan arrive late and unexplained.
 */
public final class AdhanScheduler {

    static final String ACTION_ADHAN = "com.athr.action.ADHAN";
    static final String EXTRA_PRAYER = "prayer";
    private static final int REQUEST_CODE = 4712;

    private AdhanScheduler() {
    }

    static boolean canScheduleExact(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return true;
        }
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        return manager != null && manager.canScheduleExactAlarms();
    }

    /** The next prayer that has sound turned on and still lies ahead; 0 if there is none. */
    static long nextTrigger(Context context) {
        if (!AdhanPrefs.enabled(context)) {
            return 0L;
        }
        double lat = AdhanPrefs.latitude(context);
        double lng = AdhanPrefs.longitude(context);
        long now = System.currentTimeMillis();
        for (int dayOffset = 0; dayOffset <= 1; dayOffset++) {
            Calendar day = Calendar.getInstance();
            day.add(Calendar.DAY_OF_MONTH, dayOffset);
            int[] minutes = PrayerTimes.forDay(lat, lng, day.get(Calendar.YEAR),
                    day.get(Calendar.MONTH) + 1, day.get(Calendar.DAY_OF_MONTH));
            long best = 0L;
            for (int prayer : AdhanPrefs.PRAYERS) {
                if (!AdhanPrefs.soundsFor(context, prayer)) {
                    continue;
                }
                long at = PrayerTimes.instant(day.get(Calendar.YEAR), day.get(Calendar.MONTH) + 1,
                        day.get(Calendar.DAY_OF_MONTH), minutes[prayer]);
                if (at > now + 2000L && (best == 0L || at < best)) {
                    best = at;
                }
            }
            if (best != 0L) {
                return best;
            }
        }
        return 0L;
    }

    /** Sets (or clears) the single alarm that carries the next adhan. */
    static void reschedule(Context context) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) {
            return;
        }
        PendingIntent pending = pending(context);
        manager.cancel(pending);
        long at = nextTrigger(context);
        if (at == 0L) {
            return;
        }
        boolean exact = canScheduleExact(context);
        try {
            if (exact) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending);
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending);
            }
        } catch (SecurityException ignored) {
            // the permission was taken away between the check and the call: set it inexactly
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending);
            exact = false;
        }
        AdhanPrefs.prefs(context).edit().putBoolean(AdhanPrefs.KEY_SCHEDULED_EXACT, exact).apply();
    }

    static void cancel(Context context) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager != null) {
            manager.cancel(pending(context));
        }
    }

    private static PendingIntent pending(Context context) {
        Intent intent = new Intent(context, AdhanReceiver.class).setAction(ACTION_ADHAN);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags);
    }
}
