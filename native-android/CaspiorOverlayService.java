package com.sarbojeet.caspior;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.ContactsContract;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CaspiorOverlayService extends Service {
    public static boolean isRunning = false;
    private static final String CHANNEL_ID = "caspior_overlay_ch";
    private static final String PROXY_URL = "https://nyx-lyra-api.sanju-ai.workers.dev";
    private static final String[] MODELS = {
        "gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-3.8-flash", "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.0-flash"
    };

    private WindowManager windowManager;
    private HologramFaceView overlayView;
    private WindowManager.LayoutParams params;
    private TextToSpeech tts;
    private SpeechRecognizer speechRecognizer;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean isListening = false;
    private boolean isCommandMode = false;
    private boolean wakeWordEnabled = true;
    private boolean faceExpanded = true;
    private String personaMode = "caspior";
    private volatile boolean taskCancelled = false;
    private volatile String activeTaskGoal = null;

    @Override
    public void onCreate() {
        super.onCreate();
        isRunning = true;
        createNotificationChannel();
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        nb.setContentTitle("Caspior Agent Active")
          .setContentText("Say 'Hey Caspior' or tap face • Hold to return to app")
          .setSmallIcon(android.R.drawable.ic_btn_speak_now);
        startForeground(4048, nb.build());

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(new Locale("en", "IN"));
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {
                        mainHandler.post(() -> { if (overlayView != null) overlayView.setOrbState("SPEAK"); });
                    }
                    @Override public void onDone(String id) {
                        mainHandler.post(() -> {
                            if (overlayView != null) overlayView.setOrbState("IDLE");
                            if (wakeWordEnabled && isRunning && activeTaskGoal == null) {
                                scheduleWakeListen(700);
                            }
                        });
                    }
                    @Override public void onError(String id) {
                        mainHandler.post(() -> { if (overlayView != null) overlayView.setOrbState("IDLE"); });
                    }
                });
            }
        });

        setupOverlayFace();
        scheduleWakeListen(1200);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("persona")) {
            personaMode = intent.getStringExtra("persona");
            if (overlayView != null) {
                overlayView.setPersona(personaMode);
            }
        }
        setFaceExpanded(true);
        return START_STICKY;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Caspior Agent", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void setFaceExpanded(boolean expanded) {
        mainHandler.post(() -> {
            if (overlayView == null || windowManager == null) return;
            faceExpanded = expanded;
            int screenW = Resources.getSystem().getDisplayMetrics().widthPixels;
            int screenH = Resources.getSystem().getDisplayMetrics().heightPixels;
            if (expanded) {
                int size = (int) (Math.min(screenW, screenH) * 0.72f);
                params.width = size;
                params.height = size;
                params.x = (screenW - size) / 2;
                params.y = (screenH - size) / 2 - 40;
            } else {
                // Compact top-right badge so app buttons underneath are never blocked
                int mini = 136;
                params.width = mini;
                params.height = mini;
                params.x = screenW - mini - 24;
                params.y = 140;
            }
            overlayView.setMiniMode(!expanded);
            try { windowManager.updateViewLayout(overlayView, params); } catch (Exception ignored) {}
        });
    }

    private void setupOverlayFace() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        int type = Build.VERSION.SDK_INT >= 26
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;

        int screenW = Resources.getSystem().getDisplayMetrics().widthPixels;
        int screenH = Resources.getSystem().getDisplayMetrics().heightPixels;
        int size = (int) (Math.min(screenW, screenH) * 0.72f);

        params = new WindowManager.LayoutParams(
            size, size, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = (screenW - size) / 2;
        params.y = (screenH - size) / 2 - 40;

        overlayView = new HologramFaceView(this, personaMode);
        overlayView.setOnTouchListener(new View.OnTouchListener() {
            private int initX, initY;
            private float touchX, touchY;
            private long downTime;
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = params.x; initY = params.y;
                        touchX = event.getRawX(); touchY = event.getRawY();
                        downTime = System.currentTimeMillis();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        params.x = initX + (int) (event.getRawX() - touchX);
                        params.y = initY + (int) (event.getRawY() - touchY);
                        try { windowManager.updateViewLayout(overlayView, params); } catch (Exception ignored) {}
                        return true;
                    case MotionEvent.ACTION_UP:
                        float dx = Math.abs(event.getRawX() - touchX);
                        float dy = Math.abs(event.getRawY() - touchY);
                        long dt = System.currentTimeMillis() - downTime;
                        if (dx < 20 && dy < 20) {
                            if (dt > 800) {
                                returnToCaspiorApp();
                            } else {
                                if (activeTaskGoal != null) {
                                    taskCancelled = true;
                                    speak("Ruk gaya Sarbojeet.");
                                } else {
                                    setFaceExpanded(true);
                                    startVoiceListen(true);
                                }
                            }
                        }
                        return true;
                }
                return false;
            }
        });

        windowManager.addView(overlayView, params);
    }

    private void speak(String text) {
        mainHandler.post(() -> {
            if (tts != null && text != null && !text.isEmpty()) {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "caspior_bg");
            }
        });
    }

    private void scheduleWakeListen(long delayMs) {
        if (!wakeWordEnabled || !isRunning) return;
        mainHandler.postDelayed(() -> {
            if (isRunning && !isListening && activeTaskGoal == null) {
                startVoiceListen(false);
            }
        }, delayMs);
    }

    private void startVoiceListen(boolean commandMode) {
        if (isListening || !isRunning) return;
        isCommandMode = commandMode;
        mainHandler.post(() -> {
            try {
                if (speechRecognizer != null) speechRecognizer.destroy();
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
                speechRecognizer.setRecognitionListener(new RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle params) {
                        isListening = true;
                        if (overlayView != null && commandMode) overlayView.setOrbState("LISTEN");
                    }
                    @Override public void onBeginningOfSpeech() {}
                    @Override public void onRmsChanged(float rmsdB) {
                        if (overlayView != null && commandMode) overlayView.setAudioLevel(rmsdB);
                    }
                    @Override public void onBufferReceived(byte[] buffer) {}
                    @Override public void onEndOfSpeech() {
                        if (overlayView != null && commandMode) overlayView.setOrbState("THINK");
                    }
                    @Override public void onError(int error) {
                        isListening = false;
                        if (overlayView != null) overlayView.setOrbState("IDLE");
                        if (wakeWordEnabled && isRunning && activeTaskGoal == null) {
                            scheduleWakeListen(1200);
                        }
                    }
                    @Override public void onResults(Bundle results) {
                        isListening = false;
                        ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (list != null && !list.isEmpty()) {
                            String heard = list.get(0).trim();
                            String low = heard.toLowerCase();
                            if (!isCommandMode) {
                                // Wake word check: "Hey Caspior" / "Caspior" / "Hey Lyra"
                                if (low.contains("hey caspior") || low.contains("caspior") || low.contains("hey capsior") || low.contains("hey lyra")) {
                                    setFaceExpanded(true);
                                    String afterWake = low.replaceAll(".*(hey\\s+caspior|hey\\s+capsior|caspior|hey\\s+lyra)\\s*", "").trim();
                                    if (afterWake.length() >= 3) {
                                        handleSingleAgentCommand(afterWake);
                                    } else {
                                        speak("Haan Sarbojeet, bol?");
                                    }
                                    return;
                                }
                                // Not wake word -> quietly go back to wake listening
                                scheduleWakeListen(800);
                                return;
                            }
                            handleSingleAgentCommand(heard);
                        } else if (wakeWordEnabled && isRunning && activeTaskGoal == null) {
                            scheduleWakeListen(800);
                        }
                    }
                    @Override public void onPartialResults(Bundle partialResults) {}
                    @Override public void onEvent(int eventType, Bundle params) {}
                });
                Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
                speechRecognizer.startListening(i);
            } catch (Exception e) {
                isListening = false;
                scheduleWakeListen(1800);
            }
        });
    }

    private void returnToCaspiorApp() {
        taskCancelled = true;
        activeTaskGoal = null;
        wakeWordEnabled = false;
        try {
            Intent appIntent = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (appIntent != null) {
                appIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                startActivity(appIntent);
            }
        } catch (Exception ignored) {}
        stopSelf();
    }

    private void handleSingleAgentCommand(String userText) {
        executor.execute(() -> {
            try {
                String low = userText.toLowerCase().trim();
                if (low.matches(".*\\b(wapas|vapas|bahar nikal|hologram off|background off|band ho ja|apne app)\\b.*")) {
                    speak("Theek hai, app par wapas aa raha hoon.");
                    mainHandler.postDelayed(this::returnToCaspiorApp, 700);
                    return;
                }
                if (low.matches(".*\\b(chhota ho ja|side me|minimize|hide)\\b.*")) {
                    setFaceExpanded(false);
                    speak("Side me aa gaya.");
                    return;
                }

                boolean isAction = low.matches(".*\\b(open|launch|khol|kholo|chalao|chala|search|play|baja|lagao|scroll|back|home|tap|click|type|likh|send|bhej|call|dial|phone|youtube|whatsapp|chrome|settings|instagram|spotify|maps|gmail|screen|padh|read)\\b.*");
                if (isAction) {
                    if (NyxAgentAccessibilityService.instance != null) {
                        runSingleNativeAgent(userText);
                    } else {
                        boolean handled = false;
                        if (low.matches(".*\\b(call|dial|phone)\\b.*")) {
                            String target = low.replaceAll(".*\\b(call|dial|phone)\\b", "").replaceAll("\\b(karo|lagao|ko|pe|par|please)\\b", "").trim();
                            if (!target.isEmpty()) handled = makePhoneCall(target);
                        } else if (low.matches("^(open|launch|khol|kholo)\\s+.*")) {
                            String app = low.replaceAll("^(open|launch|khol|kholo)\\s+", "").trim();
                            if (!app.isEmpty()) handled = launchAppByName(app);
                        }
                        if (handled) {
                            speak("Kar diya Sarbojeet. App ke andar kaam ke liye Accessibility ON kar lena.");
                        } else {
                            speak("Accessibility Service OFF hai Sarbojeet. Settings me Caspior AI ON karo, tabhi app ke andar kaam kar paunga.");
                        }
                    }
                } else {
                    String sys = "You are Caspior, Sarbojeet's sharp, loyal, male AI co-pilot. Speak in short, clear masculine Hinglish (Roman script, 1-2 lines).";
                    String ans = callGemini(sys, userText);
                    speak(ans != null ? ans : "Network issue hai Sarbojeet, ek baar phir bol.");
                }
            } finally {
                mainHandler.post(() -> {
                    if (overlayView != null) overlayView.setOrbState("IDLE");
                });
            }
        });
    }

    private void runSingleNativeAgent(String goal) {
        NyxAgentAccessibilityService svc = NyxAgentAccessibilityService.instance;
        if (svc == null) {
            speak("Accessibility Service OFF hai Sarbojeet.");
            return;
        }
        activeTaskGoal = goal;
        taskCancelled = false;
        // Shrink face to top-right while interacting inside apps so buttons aren't blocked!
        setFaceExpanded(false);
        speak("Kar raha hoon.");
        StringBuilder log = new StringBuilder();
        int scrW = Resources.getSystem().getDisplayMetrics().widthPixels;
        int scrH = Resources.getSystem().getDisplayMetrics().heightPixels;
        try {
            for (int step = 1; step <= 10; step++) {
                if (taskCancelled) break;
                String screen = svc.getScreenText();
                if ("[PRIVACY_SHIELD_ACTIVE]".equals(screen)) {
                    speak("Banking ya password screen hai, yahin ruk raha hoon.");
                    break;
                }
                if (screen.length() > 2200) screen = screen.substring(0, 2200);
                String prompt = "User Goal: \"" + goal + "\"\nStep: " + step + "/10\nScreen: " + scrW + "x" + scrH +
                    "\nDone so far: " + log + "\nUI Elements [x,y]: " + screen +
                    "\n\nRULES:\n1. Complete the goal end-to-end inside any app.\n" +
                    "2. Use launchApp, makeCall, tapText, tapXY (\"x,y\"), inputText, submitInput, scroll, wait, pressBack, pressHome, or done.\n" +
                    "3. Output ONLY strict JSON: {\"action\":\"...\",\"target\":\"...\",\"status\":\"short Hinglish line\"}";
                String raw = callGemini("You are Caspior, one single clean Android agent. Output ONLY strict JSON.", prompt);
                if (raw == null || taskCancelled) break;
                int s = raw.indexOf('{');
                int e = raw.lastIndexOf('}');
                if (s < 0 || e <= s) break;
                JSONObject cmd = new JSONObject(raw.substring(s, e + 1));
                String action = cmd.optString("action", "");
                String target = cmd.optString("target", "");
                String status = cmd.optString("status", "");
                if ("done".equalsIgnoreCase(action)) {
                    speak(status.isEmpty() ? "Kaam ho gaya Sarbojeet." : status);
                    break;
                }
                if ("wait".equalsIgnoreCase(action)) {
                    log.append("wait:ok; ");
                    Thread.sleep(1800);
                    continue;
                }
                boolean ok = executeStep(svc, action, target);
                log.append(action).append("(").append(target).append("):").append(ok ? "ok" : "fail").append("; ");
                if ("makeCall".equalsIgnoreCase(action) && ok) {
                    speak("Call laga diya Sarbojeet.");
                    break;
                }
                Thread.sleep("launchApp".equals(action) ? 2200 : 1200);
            }
        } catch (Exception ignored) {
        } finally {
            activeTaskGoal = null;
            taskCancelled = false;
            setFaceExpanded(true);
            scheduleWakeListen(1000);
        }
    }

    private boolean executeStep(NyxAgentAccessibilityService svc, String action, String target) {
        switch (action) {
            case "launchApp": return launchAppByName(target);
            case "makeCall": return makePhoneCall(target);
            case "tapText": return svc.tapTextNode(target);
            case "tapXY":
                try {
                    String[] xy = target.replaceAll("[^0-9.,]", "").split(",");
                    if (xy.length >= 2) {
                        return svc.performTapXY(Float.parseFloat(xy[0]), Float.parseFloat(xy[1]));
                    }
                } catch (Exception ignored) {}
                return false;
            case "inputText": return svc.inputTextToFocused(target);
            case "submitInput": return svc.submitFocusedInput();
            case "scroll": return svc.performScroll(!"up".equalsIgnoreCase(target));
            case "pressBack": return svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
            case "pressHome": return svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
            default: return false;
        }
    }

    private boolean makePhoneCall(String query) {
        if (query == null || query.trim().isEmpty()) return false;
        String num = query.replaceAll("[^0-9+]", "");
        if (num.length() < 5 && checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            String qLower = query.trim().toLowerCase();
            try (Cursor c = getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER },
                null, null, null)) {
                if (c != null) {
                    while (c.moveToNext()) {
                        String name = c.getString(0);
                        String ph = c.getString(1);
                        if (name != null && name.toLowerCase().contains(qLower) && ph != null) {
                            num = ph.replaceAll("[^0-9+]", "");
                            break;
                        }
                    }
                }
            } catch (Exception ignored) {}
        }
        if (num.length() < 5) return false;
        try {
            boolean canDirect = checkSelfPermission(android.Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;
            Intent intent = new Intent(canDirect ? Intent.ACTION_CALL : Intent.ACTION_DIAL, Uri.parse("tel:" + num));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean launchAppByName(String appName) {
        if (appName == null) return false;
        String q = appName.trim().toLowerCase();
        PackageManager pm = getPackageManager();
        Map<String, String> known = new HashMap<>();
        known.put("youtube", "com.google.android.youtube");
        known.put("yt", "com.google.android.youtube");
        known.put("whatsapp", "com.whatsapp");
        known.put("chrome", "com.android.chrome");
        known.put("instagram", "com.instagram.android");
        known.put("spotify", "com.spotify.music");
        known.put("telegram", "org.telegram.messenger");
        known.put("gmail", "com.google.android.gm");
        known.put("maps", "com.google.android.apps.maps");
        known.put("settings", "com.android.settings");

        for (Map.Entry<String, String> entry : known.entrySet()) {
            if (q.contains(entry.getKey())) {
                Intent li = pm.getLaunchIntentForPackage(entry.getValue());
                if (li != null) {
                    li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(li);
                    return true;
                }
            }
        }
        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
        for (ResolveInfo ri : apps) {
            String label = ri.loadLabel(pm).toString().toLowerCase();
            if (label.equals(q) || label.contains(q)) {
                Intent li = pm.getLaunchIntentForPackage(ri.activityInfo.packageName);
                if (li != null) {
                    li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(li);
                    return true;
                }
            }
        }
        return false;
    }

    private String callGemini(String systemInstruction, String userPrompt) {
        for (String model : MODELS) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(PROXY_URL);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("X-Nyx-App", "1");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                conn.setDoOutput(true);

                JSONObject body = new JSONObject();
                JSONObject sysObj = new JSONObject();
                sysObj.put("parts", new JSONArray().put(new JSONObject().put("text", systemInstruction)));
                body.put("system_instruction", sysObj);
                JSONObject userObj = new JSONObject();
                userObj.put("role", "user");
                userObj.put("parts", new JSONArray().put(new JSONObject().put("text", userPrompt)));
                body.put("contents", new JSONArray().put(userObj));

                try (OutputStream os = conn.getOutputStream()) {
                    JSONObject wrapper = new JSONObject();
                    wrapper.put("model", model);
                    wrapper.put("payload", body);
                    os.write(wrapper.toString().getBytes("UTF-8"));
                }
                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    JSONObject resp = new JSONObject(sb.toString());
                    String txt = resp.getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                    if (txt != null && !txt.trim().isEmpty()) return txt.trim();
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        wakeWordEnabled = false;
        if (overlayView != null && windowManager != null) {
            try { windowManager.removeView(overlayView); } catch (Exception ignored) {}
        }
        if (speechRecognizer != null) {
            try { speechRecognizer.destroy(); } catch (Exception ignored) {}
        }
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Exception ignored) {}
        }
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    /**
     * Fine-Particle Hologram Virtual Face of Caspior (auto-shrinks to mini badge inside apps)
     */
    private static class HologramFaceView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<float[]> faceParticles = new ArrayList<>(); // {nx, ny, type, phase, size}
        private String persona;
        private String orbState = "IDLE"; // IDLE, LISTEN, THINK, SPEAK
        private boolean miniMode = false;
        private float t = 0f;
        private float audioLevel = 0f;

        public HologramFaceView(Context ctx, String persona) {
            super(ctx);
            this.persona = persona;
            buildFaceParticles();
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(2400);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setInterpolator(new LinearInterpolator());
            anim.addUpdateListener(a -> {
                t += 0.045f;
                audioLevel *= 0.88f;
                invalidate();
            });
            anim.start();
        }

        private void buildFaceParticles() {
            Random r = new Random(42);
            // 1. Face silhouette oval (90 fine particles)
            for (int i = 0; i < 90; i++) {
                double ang = (2 * Math.PI * i) / 90.0;
                float rx = 0.34f + (r.nextFloat() - 0.5f) * 0.025f;
                float ry = 0.43f + (r.nextFloat() - 0.5f) * 0.025f;
                faceParticles.add(new float[]{(float) (Math.cos(ang) * rx), (float) (Math.sin(ang) * ry), 0f, r.nextFloat() * 6.28f, 2.2f + r.nextFloat() * 1.4f});
            }
            // 2. Forehead & jaw ambient mesh (70 fine dust particles)
            for (int i = 0; i < 70; i++) {
                float a = r.nextFloat() * 6.283f;
                float rad = r.nextFloat() * 0.30f;
                faceParticles.add(new float[]{(float) (Math.cos(a) * rad), (float) (Math.sin(a) * rad * 1.18f), 0f, r.nextFloat() * 6.28f, 1.3f + r.nextFloat() * 1.2f});
            }
            // 3. Left & right glowing eyes (24 each)
            for (int side = -1; side <= 1; side += 2) {
                for (int i = 0; i < 24; i++) {
                    double a = (2 * Math.PI * i) / 24.0;
                    float ex = side * 0.135f + (float) Math.cos(a) * 0.055f;
                    float ey = -0.08f + (float) Math.sin(a) * 0.026f;
                    faceParticles.add(new float[]{ex, ey, 1f, r.nextFloat() * 6.28f, 2.8f});
                }
                // Eye core pupil dot
                faceParticles.add(new float[]{side * 0.135f, -0.08f, 1f, 0f, 5.2f});
                // Brows
                for (int i = 0; i < 12; i++) {
                    float bx = side * (0.075f + (i / 11f) * 0.12f);
                    float by = -0.155f - (float) Math.sin((i / 11f) * Math.PI) * 0.022f;
                    faceParticles.add(new float[]{bx, by, 2f, r.nextFloat() * 6.28f, 2.2f});
                }
            }
            // 4. Nose bridge (10 particles)
            for (int i = 0; i < 10; i++) {
                float ny = -0.04f + (i / 9f) * 0.14f;
                faceParticles.add(new float[]{0f, ny, 2f, r.nextFloat() * 6.28f, 1.9f});
            }
            // 5. Speaking mouth arc (30 particles)
            for (int i = 0; i < 30; i++) {
                float u = (i / 29f) * 2f - 1f;
                float mx = u * 0.12f;
                float my = 0.19f + (1f - u * u) * 0.015f;
                faceParticles.add(new float[]{mx, my, 3f, u, 2.5f});
            }
        }

        public void setPersona(String persona) { this.persona = persona; invalidate(); }
        public void setOrbState(String state) { this.orbState = state; invalidate(); }
        public void setMiniMode(boolean mini) { this.miniMode = mini; invalidate(); }
        public void setAudioLevel(float rms) { this.audioLevel = Math.max(0f, Math.min(1f, (rms + 2f) / 12f)); }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float cx = w / 2f;
            float cy = h / 2f;
            float scale = Math.min(w, h);
            boolean isLyra = "lyra".equalsIgnoreCase(persona);
            int primary = isLyra ? Color.rgb(244, 114, 182) : Color.rgb(56, 189, 248);
            int accent = isLyra ? Color.rgb(192, 132, 252) : Color.rgb(34, 211, 238);

            // Soft holographic backdrop aura
            p.setShader(new RadialGradient(cx, cy, scale * 0.48f,
                miniMode ? Color.argb(140, 10, 20, 35) : Color.argb(115, 8, 18, 32),
                Color.TRANSPARENT, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, scale * 0.48f, p);
            p.setShader(null);

            if (miniMode) {
                // Clean compact glowing ring + minimal "C" inside apps
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(4f);
                p.setColor(primary);
                canvas.drawCircle(cx, cy, scale * 0.36f, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Color.WHITE);
                p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(scale * 0.40f);
                canvas.drawText(isLyra ? "L" : "C", cx, cy + scale * 0.14f, p);
                return;
            }

            float speakAmp = "SPEAK".equals(orbState) ? (0.045f + (float) Math.abs(Math.sin(t * 4.5f)) * 0.055f)
                           : ("LISTEN".equals(orbState) ? (0.02f + audioLevel * 0.05f) : 0f);
            float blink = (Math.sin(t * 0.9f) > 0.97f) ? 0.15f : 1f;
            float thinkSpin = "THINK".equals(orbState) ? 0.025f : 0.008f;

            for (float[] pt : faceParticles) {
                float nx = pt[0];
                float ny = pt[1];
                int type = (int) pt[2];
                float phase = pt[3];
                float sz = pt[4];

                // Gentle alive breathing shimmer
                nx += (float) Math.sin(t * 1.4f + phase) * thinkSpin;
                ny += (float) Math.cos(t * 1.1f + phase) * thinkSpin;

                if (type == 1) {
                    // Eye blink squeeze
                    ny = -0.08f + (ny + 0.08f) * blink;
                } else if (type == 3) {
                    // Mouth animation when speaking / listening
                    float u = phase;
                    float wave = (float) Math.sin(t * 6f + u * 4f) * speakAmp * (1f - u * u);
                    ny += wave;
                }

                float px = cx + nx * scale;
                float py = cy + ny * scale;
                float alpha = (type == 1 || type == 3) ? 245 : (145 + (float) Math.sin(t * 2f + phase) * 65);
                p.setStyle(Paint.Style.FILL);
                p.setColor(type == 1 ? Color.WHITE : (type == 3 ? accent : primary));
                p.setAlpha((int) Math.max(60, Math.min(255, alpha)));
                canvas.drawCircle(px, py, sz * (scale / 360f), p);
            }
            p.setAlpha(255);
        }
    }
}
