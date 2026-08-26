package pl.net.xtech.launcher.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import pl.net.xtech.launcher.R;
import pl.net.xtech.launcher.metric.EventLog;

/**
 * Does nothing but exist, to keep the launcher process out of the low memory killer's reach.
 *
 * The recorded exit that prompted this was LOW_MEMORY at FOREGROUND_SERVICE importance, so the
 * process was already fairly well protected when it died. This raises the floor rather than
 * fixing anything outright: a foreground service is the strongest claim an ordinary app can
 * make, and if the unit still kills the launcher under pressure then the answer is a smaller
 * footprint, not a higher priority.
 *
 * No notification is expected to appear. Since Android 13 a foreground service notification is
 * suppressed when POST_NOTIFICATIONS has not been granted, and this app never asks for it: the
 * service still counts as foreground, which is the only part that matters here.
 */
public class ResidentService extends Service {

    private static final String CHANNEL_ID = "resident";
    private static final int NOTIFICATION_ID = 1;

    public static void start(Context ctx) {
        Intent intent = new Intent(ctx, ResidentService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent);
            } else {
                ctx.startService(intent);
            }
        } catch (RuntimeException e) {
            // A background start throws on newer releases, and a foreground service type can
            // be refused outright. Neither is worth taking the launcher down for.
            EventLog.log("LIFECYCLE", "resident service refused: " + e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Has to happen promptly: the platform kills a service that claims the foreground and
        // then fails to post its notification within a few seconds.
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.resident_notification))
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOngoing(true)
                .setShowWhen(false)
                .build();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            createChannel();
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Android 14 requires a declared type on every foreground service. specialUse is
            // the one that fits: this exists to keep a home screen resident, which none of the
            // other types describe.
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        EventLog.log("LIFECYCLE", "resident service running");
        // Restarted by the platform if the process dies anyway, which is what re-establishes
        // the protection after the very kill it is meant to prevent.
        return START_STICKY;
    }

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null || nm.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.resident_channel), NotificationManager.IMPORTANCE_MIN);
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
