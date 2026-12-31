package com.athr;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.content.ContextCompat;

/** The alarm, and the phone restarting: both end in the next adhan being planned again. */
public class AdhanReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            AdhanScheduler.reschedule(context);
            return;
        }
        int prayer = intent == null ? -1 : intent.getIntExtra(AdhanScheduler.EXTRA_PRAYER, -1);
        if (prayer < 0) {
            prayer = PrayerTimes.DHUHR;
        }
        if (AdhanPrefs.enabled(context) && AdhanPrefs.soundsFor(context, prayer)) {
            Intent service = new Intent(context, AdhanService.class)
                    .putExtra(AdhanScheduler.EXTRA_PRAYER, prayer);
            ContextCompat.startForegroundService(context, service);
        }
        // whatever happened, the following prayer still needs its own alarm
        AdhanScheduler.reschedule(context);
    }
}
