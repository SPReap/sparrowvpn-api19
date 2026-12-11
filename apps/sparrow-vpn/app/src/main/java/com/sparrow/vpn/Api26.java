package com.sparrow.vpn;

import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;

/** Kept in its own class so old Android never loads these newer APIs. */
@TargetApi(26)
class Api26 {
    static Notification.Builder builder(Context c) {
        NotificationChannel ch = new NotificationChannel("vpn", "VPN", NotificationManager.IMPORTANCE_LOW);
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        return new Notification.Builder(c, "vpn");
    }
}
