package com.sarbojeet.caspior;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;
import java.util.Random;

public class CaspiorOverlayService extends Service {
    public static final String ACTION_STOP = "com.sarbojeet.caspior.STOP_OVERLAY";
    public static final String ACTION_UPDATE = "com.sarbojeet.caspior.UPDATE_OVERLAY";
    public static final String ACTION_SPEAK = "com.sarbojeet.caspior.SPEAK_OVERLAY";
    private static final String CHANNEL_ID = "caspior_overlay_channel";
    private static final int NOTIF_ID = 4107;

    private WindowManager windowManager;
    private LinearLayout rootBox;
    private HoloParticleView holoView;
    private TextView titleView;
    private TextView statusView;
    private WindowManager.LayoutParams params;
    private String currentPersona = "lyra";
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private volatile boolean isSpeaking = false;
    private static CaspiorOverlayService instance;

    public static CaspiorOverlayService getInstance() {
        return instance;
    }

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
    public void onCreate() {
        super.onCreate();
        instance = this;
        initTts();
    }

    private void initTts() {
        try {
            tts = new TextToSpeech(this, status -> {
                if (status == TextToSpeech.SUCCESS && tts != null) {
                    int r = tts.setLanguage(new Locale("en", "IN"));
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts.setLanguage(Locale.US);
                    }
                    tts.setSpeechRate(1.02f);
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override
                        public void onStart(String utteranceId) {
                            isSpeaking = true;
                            if (holoView != null) holoView.setSpeaking(true);
                        }

                        @Override
                        public void onDone(String utteranceId) {
                            isSpeaking = false;
                            if (holoView != null) holoView.setSpeaking(false);
                        }

                        @Override
                        public void onError(String utteranceId) {
                            isSpeaking = false;
                            if (holoView != null) holoView.setSpeaking(false);
                        }
                    });
                    ttsReady = true;
                }
            });
        } catch (Exception ignored) {
            ttsReady = false;
        }
    }

    public void speakOut(String text) {
        if (text == null || text.trim().isEmpty()) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            if (tts != null && ttsReady) {
                try {
                    if ("lyra".equalsIgnoreCase(currentPersona)) {
                        tts.setPitch(1.12f);
                    } else {
                        tts.setPitch(0.92f);
                    }
                    tts.speak(text.trim(), TextToSpeech.QUEUE_ADD, null, "caspior_" + System.currentTimeMillis());
                } catch (Exception ignored) {}
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }

        if (intent != null && ACTION_SPEAK.equals(intent.getAction())) {
            String speakText = intent.getStringExtra("text");
            if (speakText != null) speakOut(speakText);
            if (rootBox != null) return START_STICKY;
        }

        startForegroundSafe();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        String persona = intent != null ? intent.getStringExtra("persona") : null;
        if (persona != null && !persona.trim().isEmpty()) {
            currentPersona = persona.trim().toLowerCase();
        }
        String title = intent != null ? intent.getStringExtra("title") : null;
        String status = intent != null ? intent.getStringExtra("status") : null;
        String speakText = intent != null ? intent.getStringExtra("speak") : null;
        boolean isUpdate = intent != null && ACTION_UPDATE.equals(intent.getAction());

        if (rootBox == null) {
            createOverlayView(
                    title != null ? title : ("lyra".equals(currentPersona) ? "LYRA" : "CASPIOR"),
                    status != null ? status : "Background Active"
            );
        } else {
            applyPersonaTheme(currentPersona, !isUpdate);
            if (titleView != null && title != null) titleView.setText(title);
            if (statusView != null && status != null) statusView.setText(status);
        }

        if (speakText != null && !speakText.trim().isEmpty()) {
            speakOut(speakText);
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
                    .setContentText("Background hologram active on screen")
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .addAction(new Notification.Action.Builder(null, "Stop", stopPending).build())
                    .setOngoing(true)
                    .build();
            startForeground(NOTIF_ID, notif);
        }
    }

    private Bitmap loadPersonaBitmap(String persona) {
        try {
            String resName = "lyra".equalsIgnoreCase(persona) ? "hologram_lyra" : "hologram_caspior";
            int resId = getResources().getIdentifier(resName, "drawable", getPackageName());
            if (resId != 0) {
                return BitmapFactory.decodeResource(getResources(), resId);
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void applyPersonaTheme(String persona, boolean replayIntro) {
        boolean isLyra = "lyra".equalsIgnoreCase(persona);
        if (rootBox != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#E6020409"));
            bg.setCornerRadius(dp(22));
            bg.setStroke(dp(2), Color.parseColor(isLyra ? "#CCEC4899" : "#CC38BDF8"));
            rootBox.setBackground(bg);
        }
        if (titleView != null) {
            titleView.setTextColor(Color.parseColor(isLyra ? "#FBCFE8" : "#BAE6FD"));
        }
        if (holoView != null) {
            holoView.setPersona(persona, loadPersonaBitmap(persona), replayIntro);
        }
    }

    private void createOverlayView(String title, String status) {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (windowManager == null) return;

        rootBox = new LinearLayout(this);
        rootBox.setOrientation(LinearLayout.VERTICAL);
        rootBox.setGravity(Gravity.CENTER_HORIZONTAL);
        rootBox.setPadding(dp(8), dp(8), dp(8), dp(8));

        // Exact square hologram canvas: particles swirl first -> morph into exact Lyra/Caspior image
        holoView = new HoloParticleView(this);
        LinearLayout.LayoutParams hvParams = new LinearLayout.LayoutParams(dp(116), dp(116));
        rootBox.addView(holoView, hvParams);

        titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        titleView.setGravity(Gravity.CENTER);
        titleView.setPadding(0, dp(3), 0, 0);
        rootBox.addView(titleView);

        statusView = new TextView(this);
        statusView.setText(status);
        statusView.setTextColor(Color.parseColor("#CBD5E1"));
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        statusView.setGravity(Gravity.CENTER);
        statusView.setMaxLines(2);
        statusView.setPadding(dp(2), dp(1), dp(2), dp(4));
        rootBox.addView(statusView);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);

        TextView openBtn = new TextView(this);
        openBtn.setText("Open");
        openBtn.setTextColor(Color.WHITE);
        openBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        openBtn.setPadding(dp(9), dp(3), dp(9), dp(3));
        GradientDrawable obg = new GradientDrawable();
        obg.setColor(Color.parseColor("#660EA5E9"));
        obg.setCornerRadius(dp(9));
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
        stopBtn.setTextColor(Color.parseColor("#FECDD3"));
        stopBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        stopBtn.setPadding(dp(9), dp(3), dp(9), dp(3));
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(Color.parseColor("#66F43F5E"));
        sbg.setCornerRadius(dp(9));
        stopBtn.setBackground(sbg);
        stopBtn.setOnClickListener(v -> stopSelf());
        btnRow.addView(stopBtn);

        rootBox.addView(btnRow);

        applyPersonaTheme(currentPersona, true);

        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        params = new WindowManager.LayoutParams(
                dp(136),
                dp(178),
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = dp(14);
        params.y = dp(120);

        rootBox.setOnTouchListener(new View.OnTouchListener() {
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
                        if (windowManager != null && rootBox != null) {
                            windowManager.updateViewLayout(rootBox, params);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        windowManager.addView(rootBox, params);
        if (holoView != null) holoView.startLoop();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        instance = null;
        if (holoView != null) {
            holoView.stopLoop();
            holoView = null;
        }
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {}
            tts = null;
        }
        if (windowManager != null && rootBox != null) {
            try {
                windowManager.removeView(rootBox);
            } catch (Exception ignored) {}
            rootBox = null;
        }
    }

    /**
     * Custom native Canvas view:
     * 1) Fine particles swirl & converge inside rounded-square box (0 -> 1.9s)
     * 2) Smoothly morphs/reveals the EXACT Lyra or Caspior dot-hologram portrait (1.9 -> 2.8s)
     * 3) Holds crisp sharp portrait with gentle breathing/speaking pulse (ZERO blue scanlines!)
     */
    private static class HoloParticleView extends View {
        private static final int PARTICLE_COUNT = 220;
        private final float[] px = new float[PARTICLE_COUNT];
        private final float[] py = new float[PARTICLE_COUNT];
        private final float[] ang = new float[PARTICLE_COUNT];
        private final float[] rad = new float[PARTICLE_COUNT];
        private final float[] sz = new float[PARTICLE_COUNT];
        private final float[] spd = new float[PARTICLE_COUNT];
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint imgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Path clipPath = new Path();
        private final RectF bounds = new RectF();
        private final Handler handler = new Handler(Looper.getMainLooper());
        private Bitmap hologramBitmap;
        private boolean isLyra = true;
        private boolean speaking = false;
        private boolean running = false;
        private long startTimeMs = 0;

        private final Runnable frameRunnable = new Runnable() {
            @Override
            public void run() {
                if (!running) return;
                invalidate();
                handler.postDelayed(this, 33); // ~30 fps lightweight on home screen
            }
        };

        HoloParticleView(Context ctx) {
            super(ctx);
            Random rnd = new Random();
            for (int i = 0; i < PARTICLE_COUNT; i++) {
                ang[i] = rnd.nextFloat() * (float) (Math.PI * 2);
                rad[i] = 0.25f + rnd.nextFloat() * 0.85f;
                sz[i] = 1.4f + rnd.nextFloat() * 2.2f;
                spd[i] = 0.9f + rnd.nextFloat() * 1.4f;
                px[i] = rnd.nextFloat();
                py[i] = rnd.nextFloat();
            }
        }

        void setPersona(String persona, Bitmap bmp, boolean replayIntro) {
            this.isLyra = "lyra".equalsIgnoreCase(persona);
            this.hologramBitmap = bmp;
            if (replayIntro || startTimeMs == 0) {
                startTimeMs = System.currentTimeMillis();
            }
            invalidate();
        }

        void setSpeaking(boolean speaking) {
            this.speaking = speaking;
        }

        void startLoop() {
            if (running) return;
            running = true;
            if (startTimeMs == 0) startTimeMs = System.currentTimeMillis();
            handler.post(frameRunnable);
        }

        void stopLoop() {
            running = false;
            handler.removeCallbacks(frameRunnable);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            float corner = Math.min(w, h) * 0.16f;
            bounds.set(0, 0, w, h);
            clipPath.reset();
            clipPath.addRoundRect(bounds, corner, corner, Path.Direction.CW);

            canvas.save();
            canvas.clipPath(clipPath);
            // Pure obsidian background matching exact dot-portrait backdrop
            canvas.drawColor(Color.parseColor("#020409"));

            float elapsed = (System.currentTimeMillis() - startTimeMs) / 1000f;
            float cx = w * 0.5f;
            float cy = h * 0.5f;

            // Phase progress:
            // 0.0 -> 1.8s : fine particles swirl & converge into center face silhouette
            // 1.4 -> 2.6s : exact Lyra/Caspior dot hologram fades in crisply as particles settle
            float converge = Math.min(1f, Math.max(0f, elapsed / 1.8f));
            float smoothConv = 1f - (1f - converge) * (1f - converge);
            float imgAlpha = Math.min(1f, Math.max(0f, (elapsed - 1.35f) / 1.15f));
            float particleAlpha = 1f - Math.min(1f, Math.max(0f, (elapsed - 1.8f) / 0.9f));

            // Draw exact sharp hologram bitmap with subtle breathing/speaking scale
            if (hologramBitmap != null && imgAlpha > 0.01f) {
                float pulse = speaking
                        ? (1f + 0.032f * (float) Math.abs(Math.sin(elapsed * 8.5f)))
                        : (1f + 0.012f * (float) Math.sin(elapsed * 2.2f));
                float drawW = w * pulse;
                float drawH = h * pulse;
                RectF dst = new RectF(cx - drawW * 0.5f, cy - drawH * 0.5f, cx + drawW * 0.5f, cy + drawH * 0.5f);
                imgPaint.setAlpha(Math.round(imgAlpha * 255));
                canvas.drawBitmap(hologramBitmap, null, dst, imgPaint);
            }

            // Draw converging fine particles (intro morph phase)
            if (particleAlpha > 0.02f) {
                int baseR = isLyra ? 244 : 56;
                int baseG = isLyra ? 114 : 189;
                int baseB = isLyra ? 182 : 248;
                for (int i = 0; i < PARTICLE_COUNT; i++) {
                    float theta = ang[i] + elapsed * spd[i] * (2.6f - smoothConv * 1.4f);
                    float maxR = Math.min(w, h) * 0.52f;
                    float targetR = maxR * (0.14f + 0.24f * rad[i]);
                    float currentR = (maxR * (0.55f + 0.55f * rad[i])) * (1f - smoothConv) + targetR * smoothConv;
                    float x = cx + (float) Math.cos(theta) * currentR;
                    float y = cy + (float) Math.sin(theta) * currentR;
                    int a = Math.round(particleAlpha * (i % 3 == 0 ? 255 : 195));
                    if (i % 4 == 0) {
                        paint.setColor(Color.argb(a, 240, 249, 255));
                    } else {
                        paint.setColor(Color.argb(a, baseR, baseG, baseB));
                    }
                    canvas.drawRect(x - sz[i] * 0.5f, y - sz[i] * 0.5f, x + sz[i] * 0.5f, y + sz[i] * 0.5f, paint);
                }
            }

            canvas.restore();
        }
    }
}
