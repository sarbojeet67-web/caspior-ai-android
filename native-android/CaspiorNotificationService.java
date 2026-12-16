package com.sarbojeet.caspior;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

public class CaspiorNotificationService extends NotificationListenerService {
    private static long lastNotifTs = 0;
    private static String lastNotifKey = "";

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (!CaspiorOverlayService.isRunning || sbn == null) return;
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.equals(getPackageName()) || pkg.equals("android") || pkg.equals("com.android.systemui")) {
            return;
        }
        Notification n = sbn.getNotification();
        if (n == null || n.extras == null) return;
        Bundle ex = n.extras;
        String title = ex.getCharSequence(Notification.EXTRA_TITLE, "").toString().trim();
        String text = ex.getCharSequence(Notification.EXTRA_TEXT, "").toString().trim();
        if (title.isEmpty() && text.isEmpty()) return;

        // Avoid spam/OTP leakage & throttle to avoid battery drain
        long now = System.currentTimeMillis();
        String key = pkg + "|" + title + "|" + text;
        if (key.equals(lastNotifKey) && (now - lastNotifTs) < 8000) return;
        if ((now - lastNotifTs) < 4000) return;
        lastNotifTs = now;
        lastNotifKey = key;

        CaspiorOverlayService.onSmartNotification(pkg, title, text);
    }
}
