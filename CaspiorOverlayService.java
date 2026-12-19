package com.sarbojeet.caspior;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

public class CaspiorOverlayService extends Service {
    public static final String ACTION_STOP = "com.sarbojeet.caspior.STOP_OVERLAY";
    private static final String CHANNEL_ID = "caspior_overlay_channel";
    private static final int NOTIF_ID = 4107;

    private WindowManager windowManager;
    private View overlayView;
    private TextView statusView;
    private WindowManager.LayoutParams params;

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForegroundSafe();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        String title = intent != null ? intent.getStringExtra("title") : null;
        String status = intent != null ? intent.getStringExtra("status") : null;
        if (overlayView == null) {
            createOverlayView(title != null ? title : "CASPIOR AGENT", status != null ? status : "Background Active");
        } else if (statusView != null && status != null) {
            statusView.setText(status);
        }
        return START_STICKY;
    }

    private void startForegroundSafe() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "Caspior Agent Overlay",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);

            Intent stopIntent = new Intent(this, CaspiorOverlayService.class);
            stopIntent.setAction(ACTION_STOP);
            PendingIntent stopPending = PendingIntent.getService(
                    this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
            );

            Notification notif = new Notification.Builder(this, CHANNEL_ID)
                    .setContentTitle("Caspior AI Agent")
                    .setContentText("Floating hologram box active on screen")
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .addAction(new Notification.Action.Builder(
                            null, "Stop", stopPending
                    ).build())
                    .setOngoing(true)
                    .build();
            startForeground(NOTIF_ID, notif);
        }
    }

    private void createOverlayView(String title, String status) {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (windowManager == null) return;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(12), dp(12), dp(12), dp(12));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#D9040814"));
        bg.setCornerRadius(dp(22));
        bg.setStroke(dp(2), Color.parseColor("#8038BDF8"));
        box.setBackground(bg);

        TextView orb = new TextView(this);
        orb.setText("◉");
        orb.setTextColor(Color.parseColor("#38BDF8"));
        orb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        orb.setGravity(Gravity.CENTER);
        box.addView(orb);

        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextColor(Color.parseColor("#E0F2FE"));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        titleView.setGravity(Gravity.CENTER);
        box.addView(titleView);

        statusView = new TextView(this);
        statusView.setText(status);
        statusView.setTextColor(Color.parseColor("#F472B6"));
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(0, dp(2), 0, dp(6));
        box.addView(statusView);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);

        TextView openBtn = new TextView(this);
        openBtn.setText("Open");
        openBtn.setTextColor(Color.WHITE);
        openBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        openBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        GradientDrawable obg = new GradientDrawable();
        obg.setColor(Color.parseColor("#400EA5E9"));
        obg.setCornerRadius(dp(10));
        openBtn.setBackground(obg);
        openBtn.setOnClickListener(v -> {
            Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(launch);
            }
        });

        View spacer = new View(this);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(6), dp(1));
        btnRow.addView(openBtn);
        btnRow.addView(spacer, sp);

        TextView stopBtn = new TextView(this);
        stopBtn.setText("Close");
        stopBtn.setTextColor(Color.parseColor("#FDA4AF"));
        stopBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        stopBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(Color.parseColor("#40F43F5E"));
        sbg.setCornerRadius(dp(10));
        stopBtn.setBackground(sbg);
        stopBtn.setOnClickListener(v -> stopSelf());
        btnRow.addView(stopBtn);

        box.addView(btnRow);

        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        params = new WindowManager.LayoutParams(
                dp(128),
                dp(128),
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = dp(16);
        params.y = dp(140);

        box.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = params.x;
                        initialY = params.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        params.x = initialX + Math.round(initialTouchX - event.getRawX());
                        params.y = initialY + Math.round(event.getRawY() - initialTouchY);
                        if (windowManager != null && overlayView != null) {
                            windowManager.updateViewLayout(overlayView, params);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        overlayView = box;
        windowManager.addView(overlayView, params);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (windowManager != null && overlayView != null) {
            try {
                windowManager.removeView(overlayView);
            } catch (Exception ignored) {}
            overlayView = null;
        }
    }
}
