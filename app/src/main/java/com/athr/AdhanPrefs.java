package com.athr;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What the adhan settings remember: whether it sounds, which recording each prayer uses, and
 * where the phone was when the times were last worked out. The audio itself is never bundled:
 * the files live in a folder the user fills, and an empty folder is a state the settings say
 * out loud rather than hide.
 */
public final class AdhanPrefs {

    static final String PREFS = "athr";
    static final String KEY_ENABLED = "adhan_enabled";
    static final String KEY_MUEZZIN = "adhan_muezzin";
    static final String KEY_FAJR_MUEZZIN = "adhan_fajr_muezzin";
    static final String KEY_LAT = "prayer_lat";
    static final String KEY_LNG = "prayer_lng";
    static final String KEY_PLACE = "prayer_place";
    static final String KEY_SCHEDULED_EXACT = "adhan_scheduled_exact";

    /** The five prayers that can sound. Sunrise is not one of them. */
    static final int[] PRAYERS = {
            PrayerTimes.FAJR, PrayerTimes.DHUHR, PrayerTimes.ASR, PrayerTimes.MAGHRIB,
            PrayerTimes.ISHA};

    private AdhanPrefs() {
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, false);
    }

    static void setEnabled(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_ENABLED, on).apply();
    }

    static boolean soundsFor(Context context, int prayerIndex) {
        return prefs(context).getBoolean("adhan_on_" + prayerIndex, true);
    }

    static void setSoundsFor(Context context, int prayerIndex, boolean on) {
        prefs(context).edit().putBoolean("adhan_on_" + prayerIndex, on).apply();
    }

    /** The folder the user drops recordings into. */
    static File folder(Context context) {
        File external = context.getExternalFilesDir("adhan");
        if (external != null) {
            return external;
        }
        return new File(context.getFilesDir(), "adhan");
    }

    /** Every recording present, by file name, sorted so the list is stable between openings. */
    static List<File> recordings(Context context) {
        List<File> found = new ArrayList<>();
        File dir = folder(context);
        File[] files = dir.listFiles();
        if (files == null) {
            return found;
        }
        for (File file : files) {
            String name = file.getName().toLowerCase(Locale.US);
            if (!file.isFile()) {
                continue;
            }
            if (name.endsWith(".mp3") || name.endsWith(".m4a") || name.endsWith(".aac")
                    || name.endsWith(".ogg") || name.endsWith(".wav")) {
                found.add(file);
            }
        }
        found.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return found;
    }

    /** The recording chosen for a prayer, or the one recording there is, or null. */
    static File recordingFor(Context context, int prayerIndex) {
        String name = prefs(context).getString(
                prayerIndex == PrayerTimes.FAJR ? KEY_FAJR_MUEZZIN : KEY_MUEZZIN, "");
        List<File> all = recordings(context);
        if (name != null && !name.isEmpty()) {
            for (File file : all) {
                if (file.getName().equals(name)) {
                    return file;
                }
            }
        }
        return all.isEmpty() ? null : all.get(0);
    }

    static String recordingName(Context context, int prayerIndex) {
        File file = recordingFor(context, prayerIndex);
        return file == null ? "" : file.getName();
    }

    static void setRecording(Context context, int prayerIndex, String fileName) {
        prefs(context).edit().putString(
                prayerIndex == PrayerTimes.FAJR ? KEY_FAJR_MUEZZIN : KEY_MUEZZIN, fileName)
                .apply();
    }

    static double latitude(Context context) {
        return Double.longBitsToDouble(prefs(context).getLong(KEY_LAT,
                Double.doubleToLongBits(30.0444)));
    }

    static double longitude(Context context) {
        return Double.longBitsToDouble(prefs(context).getLong(KEY_LNG,
                Double.doubleToLongBits(31.2357)));
    }

    static void setPlace(Context context, double lat, double lng, String place) {
        prefs(context).edit()
                .putLong(KEY_LAT, Double.doubleToRawLongBits(lat))
                .putLong(KEY_LNG, Double.doubleToRawLongBits(lng))
                .putString(KEY_PLACE, place == null ? "" : place)
                .apply();
    }
}
