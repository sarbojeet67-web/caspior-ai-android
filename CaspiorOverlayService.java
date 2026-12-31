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
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;
import java.util.Random;

/**
 * Caspior AI — Dynamic Island Pill Overlay (Style 2)
 * Top-notch sleek horizontal glass pill featuring:
 *  - Circular live particle hologram of real Caspior / Lyra portrait
 *  - Animated audio equalizer bars
 *  - Compact live status text + 1-tap open app + '×' close
 */
public class CaspiorOverlayService extends Service {
    public static final String ACTION_STOP = "com.sarbojeet.caspior.STOP_OVERLAY";
    public static final String ACTION_UPDATE = "com.sarbojeet.caspior.UPDATE_OVERLAY";
    public static final String ACTION_SPEAK = "com.sarbojeet.caspior.SPEAK_OVERLAY";
    private static final String CHANNEL_ID = "caspior_overlay_channel";
    private static final int NOTIF_ID = 4107;

    private WindowManager windowManager;
    private LinearLayout rootPill;
    private HoloCircleView holoView;
    private EqualizerView eqView;
    private TextView titleView;
    private TextView statusView;
    private WindowManager.LayoutParams params;
    private String currentPersona = "jarvis";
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
                            if (eqView != null) eqView.setSpeaking(true);
                        }

                        @Override
                        public void onDone(String utteranceId) {
                            isSpeaking = false;
                            if (holoView != null) holoView.setSpeaking(false);
                            if (eqView != null) eqView.setSpeaking(false);
                        }

                        @Override
                        public void onError(String utteranceId) {
                            isSpeaking = false;
                            if (holoView != null) holoView.setSpeaking(false);
                            if (eqView != null) eqView.setSpeaking(false);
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
                    tts.setPitch("lyra".equalsIgnoreCase(currentPersona) ? 1.12f : 0.92f);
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
            if (rootPill != null) return START_STICKY;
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

        if (rootPill == null) {
            createDynamicIslandOverlay(
                    title != null ? title : ("lyra".equals(currentPersona) ? "Lyra" : "Caspior"),
                    status != null ? status : "Tap to talk"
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
                    "Caspior Dynamic Island",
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
                    .setContentTitle("Caspior AI Active")
                    .setContentText("Dynamic Island hologram overlay running")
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
        if (rootPill != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#EB03060E"));
            bg.setCornerRadius(dp(30));
            bg.setStroke(dp(1), Color.parseColor(isLyra ? "#D9EC4899" : "#D938BDF8"));
            rootPill.setBackground(bg);
        }
        if (titleView != null) {
            titleView.setTextColor(Color.parseColor(isLyra ? "#FBCFE8" : "#BAE6FD"));
        }
        if (holoView != null) {
            holoView.setPersona(persona, loadPersonaBitmap(persona), replayIntro);
        }
        if (eqView != null) {
            eqView.setPersona(isLyra);
        }
    }

    private void openMainApp() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch != null) {
            launch.putExtra("auto_mic", true);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(launch);
        }
    }

    private void createDynamicIslandOverlay(String title, String status) {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (windowManager == null) return;

        rootPill = new LinearLayout(this);
        rootPill.setOrientation(LinearLayout.HORIZONTAL);
        rootPill.setGravity(Gravity.CENTER_VERTICAL);
        rootPill.setPadding(dp(7), dp(6), dp(9), dp(6));

        // LEFT: Circular real live particle hologram
        holoView = new HoloCircleView(this);
        LinearLayout.LayoutParams hvParams = new LinearLayout.LayoutParams(dp(42), dp(42));
        rootPill.addView(holoView, hvParams);

        // CENTER: Compact title + equalizer + live status
        LinearLayout centerCol = new LinearLayout(this);
        centerCol.setOrientation(LinearLayout.VERTICAL);
        centerCol.setPadding(dp(9), 0, dp(6), 0);
        LinearLayout.LayoutParams ccParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        titleView.setSingleLine(true);
        topRow.addView(titleView);

        View eqGap = new View(this);
        topRow.addView(eqGap, new LinearLayout.LayoutParams(dp(6), dp(1)));

        eqView = new EqualizerView(this);
        topRow.addView(eqView, new LinearLayout.LayoutParams(dp(48), dp(14)));

        centerCol.addView(topRow);

        statusView = new TextView(this);
        statusView.setText(status);
        statusView.setTextColor(Color.parseColor("#CBD5E1"));
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        statusView.setSingleLine(true);
        statusView.setEllipsize(TextUtils.TruncateAt.END);
        statusView.setPadding(0, dp(1), 0, 0);
        centerCol.addView(statusView);

        rootPill.addView(centerCol, ccParams);

        // RIGHT: Minimal circular '×' close button
        TextView closeBtn = new TextView(this);
        closeBtn.setText("×");
        closeBtn.setTextColor(Color.parseColor("#E2E8F0"));
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        closeBtn.setGravity(Gravity.CENTER);
        GradientDrawable cbg = new GradientDrawable();
        cbg.setColor(Color.parseColor("#33FFFFFF"));
        cbg.setCornerRadius(dp(14));
        closeBtn.setBackground(cbg);
        closeBtn.setOnClickListener(v -> stopSelf());
        LinearLayout.LayoutParams cbParams = new LinearLayout.LayoutParams(dp(26), dp(26));
        rootPill.addView(closeBtn, cbParams);

        applyPersonaTheme(currentPersona, true);

        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        params = new WindowManager.LayoutParams(
                dp(276),
                dp(56),
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.x = 0;
        params.y = dp(38); // Positioned sleekly right beneath top camera/status bar

        rootPill.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;
            private long downTime = 0;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = params.x;
                        initialY = params.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        downTime = System.currentTimeMillis();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        params.x = initialX + Math.round(event.getRawX() - initialTouchX);
                        params.y = Math.max(dp(16), initialY + Math.round(event.getRawY() - initialTouchY));
                        if (windowManager != null && rootPill != null) {
                            windowManager.updateViewLayout(rootPill, params);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        float moved = Math.abs(event.getRawX() - initialTouchX) + Math.abs(event.getRawY() - initialTouchY);
                        if (moved < dp(8) && (System.currentTimeMillis() - downTime) < 300) {
                            openMainApp();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        windowManager.addView(rootPill, params);
        if (holoView != null) holoView.startLoop();
        if (eqView != null) eqView.startLoop();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        instance = null;
        if (holoView != null) { holoView.stopLoop(); holoView = null; }
        if (eqView != null) { eqView.stopLoop(); eqView = null; }
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Exception ignored) {}
            tts = null;
        }
        if (windowManager != null && rootPill != null) {
            try { windowManager.removeView(rootPill); } catch (Exception ignored) {}
            rootPill = null;
        }
    }

    /**
     * Circular real hologram portrait view with converging particles + live speaking ring.
     */
    private static class HoloCircleView extends View {
        private static final int PARTICLE_COUNT = 72;
        private final float[] ang = new float[PARTICLE_COUNT];
        private final float[] rad = new float[PARTICLE_COUNT];
        private final float[] spd = new float[PARTICLE_COUNT];
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint imgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Path clipPath = new Path();
        private final Handler handler = new Handler(Looper.getMainLooper());
        private Bitmap hologramBitmap;
        private boolean isLyra = false;
        private boolean speaking = false;
        private boolean running = false;
        private long startMs = 0;

        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!running) return;
                invalidate();
                handler.postDelayed(this, 36);
            }
        };

        HoloCircleView(Context ctx) {
            super(ctx);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(3.0f);
            Random rnd = new Random();
            for (int i = 0; i < PARTICLE_COUNT; i++) {
                ang[i] = rnd.nextFloat() * (float) (Math.PI * 2);
                rad[i] = 0.25f + rnd.nextFloat() * 0.72f;
                spd[i] = 1.0f + rnd.nextFloat() * 1.6f;
            }
        }

        void setPersona(String persona, Bitmap bmp, boolean replay) {
            this.isLyra = "lyra".equalsIgnoreCase(persona);
            this.hologramBitmap = bmp;
            if (replay || startMs == 0) startMs = System.currentTimeMillis();
            invalidate();
        }

        void setSpeaking(boolean speaking) { this.speaking = speaking; }

        void startLoop() {
            if (running) return;
            running = true;
            if (startMs == 0) startMs = System.currentTimeMillis();
            handler.post(tick);
        }

        void stopLoop() {
            running = false;
            handler.removeCallbacks(tick);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w * 0.5f, cy = h * 0.5f;
            float r = Math.min(w, h) * 0.45f;
            float elapsed = (System.currentTimeMillis() - startMs) / 1000f;

            float conv = Math.min(1f, elapsed / 1.4f);
            float imgAlpha = Math.min(1f, Math.max(0f, (elapsed - 0.9f) / 0.8f));
            float pAlpha = 1f - Math.min(1f, Math.max(0f, (elapsed - 1.3f) / 0.7f));

            clipPath.reset();
            clipPath.addCircle(cx, cy, r, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clipPath);
            canvas.drawColor(Color.parseColor("#020409"));

            if (hologramBitmap != null && imgAlpha > 0.01f) {
                float pulse = speaking ? (1f + 0.055f * (float) Math.abs(Math.sin(elapsed * 9.0f))) : (1f + 0.018f * (float) Math.sin(elapsed * 2.4f));
                float dw = w * pulse, dh = h * pulse;
                RectF dst = new RectF(cx - dw * 0.5f, cy - dh * 0.5f, cx + dw * 0.5f, cy + dh * 0.5f);
                imgPaint.setAlpha(Math.round(imgAlpha * 255));
                canvas.drawBitmap(hologramBitmap, null, dst, imgPaint);
            }

            if (pAlpha > 0.02f) {
                int br = isLyra ? 249 : 125;
                int bg = isLyra ? 168 : 211;
                int bb = isLyra ? 212 : 252;
                paint.setColor(Color.argb(Math.round(pAlpha * 230), br, bg, bb));
                for (int i = 0; i < PARTICLE_COUNT; i++) {
                    float th = ang[i] + elapsed * spd[i] * 1.9f;
                    float cr = r * (0.85f * (1f - conv) + 0.25f * rad[i] * conv);
                    float x = cx + (float) Math.cos(th) * cr;
                    float y = cy + (float) Math.sin(th) * cr;
                    canvas.drawCircle(x, y, (i % 3 == 0) ? 1.8f : 1.1f, paint);
                }
            }
            canvas.restore();

            // Thin glowing outer ring
            float rp = speaking ? (0.65f + 0.35f * (float) Math.abs(Math.sin(elapsed * 8.0f))) : 0.78f;
            ringPaint.setColor(isLyra
                    ? Color.argb(Math.round(rp * 230), 236, 72, 153)
                    : Color.argb(Math.round(rp * 230), 56, 189, 248));
            canvas.drawCircle(cx, cy, r + 1.5f, ringPaint);
        }
    }

    /**
     * Sleek live animated equalizer wave bars inside the Dynamic Island pill.
     */
    private static class EqualizerView extends View {
        private static final int BARS = 9;
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Handler handler = new Handler(Looper.getMainLooper());
        private boolean isLyra = false;
        private boolean speaking = false;
        private boolean running = false;
        private float t = 0f;

        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!running) return;
                t += speaking ? 0.26f : 0.08f;
                invalidate();
                handler.postDelayed(this, 45);
            }
        };

        EqualizerView(Context ctx) {
            super(ctx);
            barPaint.setStrokeCap(Paint.Cap.ROUND);
        }

        void setPersona(boolean isLyra) { this.isLyra = isLyra; invalidate(); }
        void setSpeaking(boolean speaking) { this.speaking = speaking; }
        void startLoop() { if (!running) { running = true; handler.post(tick); } }
        void stopLoop() { running = false; handler.removeCallbacks(tick); }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float gap = w / (BARS + 1);
            barPaint.setStrokeWidth(Math.max(2.5f, gap * 0.42f));
            barPaint.setColor(isLyra ? Color.parseColor("#F9A8D4") : Color.parseColor("#7DD3FC"));
            for (int i = 0; i < BARS; i++) {
                float amp = speaking
                        ? (0.28f + 0.72f * (float) Math.abs(Math.sin(t + i * 0.65f)))
                        : (0.18f + 0.24f * (float) Math.abs(Math.sin(t + i * 0.55f)));
                float bh = Math.max(3f, h * amp);
                float x = gap * (i + 1);
                float cy = h * 0.5f;
                canvas.drawLine(x, cy - bh * 0.5f, x, cy + bh * 0.5f, barPaint);
            }
        }
    }
}
