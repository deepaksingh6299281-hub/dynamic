package com.island.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Turns the island back on after the phone restarts. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        boolean on = c.getSharedPreferences(Island.PREFS, Context.MODE_PRIVATE)
                .getBoolean("on", false);
        if (on) {
            try {
                c.startForegroundService(new Intent(c, IslandService.class));
            } catch (Exception ignored) {
            }
        }
    }
}
