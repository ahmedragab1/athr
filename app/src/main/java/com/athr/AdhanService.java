package com.athr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationCompat;
import androidx.core.content.res.ResourcesCompat;


/**
 * Plays the chosen recording at the prayer's time, as a foreground service so the phone does
 * not kill it while it sounds, and plans the next prayer before it stops.
 *
 * <p>No recording ships with the app. When the folder is empty the service simply stops: the
 * settings screen is where that is explained, not a silent failure here.
 */
public class AdhanService extends Service {

    static final String EXTRA_PRAYER = "prayer";
    private static final String CHANNEL = "adhan";
    private static final int NOTIFICATION_ID = 4713;
    /** A recording longer than this is treated as stuck, and the service stops itself. */
    private static final long MAX_LENGTH_MS = 10L * 60L * 1000L;

    private MediaPlayer player;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable stopAfter = new Runnable() {
        @Override
        public void run() {
            stopSelf();
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        int prayer = intent == null
                ? PrayerTimes.DHUHR
                : intent.getIntExtra(EXTRA_PRAYER, PrayerTimes.DHUHR);
        startForeground(NOTIFICATION_ID, notification(prayer));
        AdhanSource source = AdhanPrefs.recordingFor(this, prayer);
        if (source == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            AdhanSource.applyTo(player, this, source);
            player.setOnPreparedListener(MediaPlayer::start);
            player.setOnCompletionListener(mp -> stopSelf());
            player.setOnErrorListener((mp, what, extra) -> {
                stopSelf();
                return true;
            });
            player.prepareAsync();
        } catch (Throwable ignored) {
            stopSelf();
            return START_NOT_STICKY;
        }
        handler.postDelayed(stopAfter, MAX_LENGTH_MS);
        AdhanScheduler.reschedule(this);
        return START_NOT_STICKY;
    }

    private Notification notification(int prayer) {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "الأذان",
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("يشتغل وقت الصلاة");
            manager.createNotificationChannel(channel);
        }
        Intent open = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent content = PendingIntent.getActivity(this, 0, open, flags);
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_athr)
                .setLargeIcon(largeIcon())
                .setContentTitle("الأذان")
                .setContentText("حان الآن وقت صلاة " + PrayerTimes.NAMES[prayer])
                .setContentIntent(content)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build();
    }

    /**
     * The launcher icon as a bitmap for the notification's large icon, so the notification
     * carries the app's own art where there is room for colour, while the status bar gets the
     * flat arch that a small icon needs.
     */
    private Bitmap largeIcon() {
        try {
            Drawable drawable = ResourcesCompat.getDrawable(getResources(), R.mipmap.ic_launcher,
                    getTheme());
            if (drawable == null) {
                return null;
            }
            int size = drawable.getIntrinsicWidth() > 0 ? drawable.getIntrinsicWidth() : 192;
            Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
            drawable.draw(canvas);
            return bitmap;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(stopAfter);
        if (player != null) {
            try {
                player.stop();
            } catch (Throwable ignored) {
                // already finished
            }
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
