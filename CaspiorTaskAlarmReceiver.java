package com.sarbojeet.caspior;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;

public class CaspiorTaskAlarmReceiver extends BroadcastReceiver {
    public static final String CHANNEL_ID = "caspior_scheduled_tasks";

    @Override
    public void onReceive(Context context, Intent intent) {
        String taskId = intent.getStringExtra("taskId");
        String title = intent.getStringExtra("title");
        if (title == null || title.trim().isEmpty()) {
            title = "Scheduled Caspior task due!";
        }
        String note = intent.getStringExtra("note");
        if (note == null || note.trim().isEmpty()) {
            note = "Tap to open Caspior AI and run this task.";
        }

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "Caspior Scheduled Tasks",
                    NotificationManager.IMPORTANCE_HIGH
            );
            ch.setDescription("Reminders and scheduled tasks from Caspior AI");
            nm.createNotificationChannel(ch);
        }

        Intent openIntent = new Intent(context, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        openIntent.putExtra("scheduledTaskId", taskId != null ? taskId : "");
        openIntent.putExtra("scheduledTaskTitle", title);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(
                context,
                taskId != null ? taskId.hashCode() : (int) System.currentTimeMillis(),
                openIntent,
                flags
        );

        NotificationCompat.Builder nb = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Caspior AI: " + title)
                .setContentText(note)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pi);

        nm.notify(taskId != null ? Math.abs(taskId.hashCode()) : (int) (System.currentTimeMillis() % 100000), nb.build());
    }
}
