package com.island.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.WindowManager;

/**
 * Keeps the app alive and shows the island as a normal overlay when the
 * accessibility service is not turned on. When accessibility is on, that
 * service shows the island instead (so it also works on the lock screen).
 */
public class IslandService extends Service {

    static IslandService instance;
    private Island island;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        startForegroundNotif();
        maybeCreateOverlay();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        maybeCreateOverlay();
        return START_STICKY;
    }

    private void maybeCreateOverlay() {
        if (island != null) return;
        if (IslandAccessibility.instance != null) return;
        if (!Settings.canDrawOverlays(this)) return;
        island = new Island(this, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
        island.attach();
    }

    /** Accessibility took over: remove our copy. */
    static void releaseOverlay() {
        IslandService s = instance;
        if (s != null && s.island != null) {
            s.island.detach();
            s.island = null;
        }
    }

    /** Accessibility turned off: show our copy again. */
    static void restoreOverlay() {
        IslandService s = instance;
        if (s != null) s.maybeCreateOverlay();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (island != null) island.onConfigurationChanged(newConfig);
    }

    @Override
    public void onDestroy() {
        if (island != null) island.detach();
        island = null;
        instance = null;
        super.onDestroy();
    }

    private void startForegroundNotif() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                "island", "Island running", NotificationManager.IMPORTANCE_MIN));

        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(this, "island")
                .setContentTitle("Dynamic Island is on")
                .setContentText("Tap to change size and position")
                .setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, n);
        }
    }
}
