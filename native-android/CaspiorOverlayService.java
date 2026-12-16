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
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.graphics.drawable.GradientDrawable;
import android.widget.LinearLayout;
import android.widget.TextView;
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
    private HologramOrbView overlayView;
    private WindowManager.LayoutParams params;
    private TextToSpeech tts;
    private SpeechRecognizer speechRecognizer;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean isListening = false;
    private String personaMode = "caspior";
    private int dockedSide = 0; // -1 = left edge hidden, 0 = full orb, 1 = right edge hidden
    private static volatile CaspiorOverlayService activeInstance = null;
    private volatile String activeTaskGoal = null;
    private volatile boolean taskPaused = false;
    private volatile boolean taskCancelled = false;
    private volatile String awaitingDecision = null; // "EXIT_OR_KEEP" | "PROACTIVE_CONFIRM"
    private volatile String pendingProactiveAction = null;
    private volatile String lastCrossAppMemory = "";
    private volatile long lastWindowCheckTs = 0;
    private LinearLayout quickWheelView = null;

    @Override
    public void onCreate() {
        super.onCreate();
        isRunning = true;
        activeInstance = this;
        createNotificationChannel();
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        nb.setContentTitle("Caspior AI Hologram")
          .setContentText("Tap orb to talk • Push to side edge to hide")
          .setSmallIcon(android.R.drawable.ic_btn_speak_now);
        startForeground(4048, nb.build());

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(new Locale("en", "IN"));
            }
        });

        setupOverlayOrb();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("persona")) {
            personaMode = intent.getStringExtra("persona");
            if (overlayView != null) {
                overlayView.setPersona(personaMode);
                overlayView.restartHologramIntro();
            }
        }
        return START_STICKY;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Caspior Hologram", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void dockToEdge(int side, int screenW) {
        dockedSide = side;
        params.width = 52;
        params.height = 140;
        params.x = (side < 0) ? 0 : (screenW - 52);
        overlayView.setDockedSide(side);
        windowManager.updateViewLayout(overlayView, params);
    }

    private void undockFromEdge(int screenW) {
        int prevSide = dockedSide;
        dockedSide = 0;
        params.width = 230;
        params.height = 230;
        params.x = (prevSide < 0) ? 70 : Math.max(0, screenW - 300);
        overlayView.setDockedSide(0);
        windowManager.updateViewLayout(overlayView, params);
    }

    private void setupOverlayOrb() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        int type = Build.VERSION.SDK_INT >= 26
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;

        params = new WindowManager.LayoutParams(
            230, 230, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 50;
        params.y = 350;

        overlayView = new HologramOrbView(this, personaMode);
        overlayView.setOnTouchListener(new View.OnTouchListener() {
            private int initX, initY;
            private float touchX, touchY;
            private long downTime;
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int screenW = Resources.getSystem().getDisplayMetrics().widthPixels;
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = params.x; initY = params.y;
                        touchX = event.getRawX(); touchY = event.getRawY();
                        downTime = System.currentTimeMillis();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dxMove = event.getRawX() - touchX;
                        if (dockedSide != 0) {
                            if ((dockedSide < 0 && dxMove > 28) || (dockedSide > 0 && dxMove < -28)) {
                                undockFromEdge(screenW);
                                initX = params.x;
                                touchX = event.getRawX();
                            } else {
                                params.y = initY + (int)(event.getRawY() - touchY);
                                windowManager.updateViewLayout(overlayView, params);
                            }
                            return true;
                        }
                        params.x = initX + (int) dxMove;
                        params.y = initY + (int)(event.getRawY() - touchY);
                        windowManager.updateViewLayout(overlayView, params);
                        return true;
                    case MotionEvent.ACTION_UP:
                        float dx = Math.abs(event.getRawX() - touchX);
                        float dy = Math.abs(event.getRawY() - touchY);
                        long dt = System.currentTimeMillis() - downTime;
                        if (dockedSide != 0) {
                            if (dx < 20 && dy < 20) {
                                undockFromEdge(screenW);
                            }
                            return true;
                        }
                        if (dx < 18 && dy < 18) {
                            if (dt > 520) {
                                showQuickWheel();
                            } else {
                                hideQuickWheel();
                                if (activeTaskGoal != null && !taskPaused) {
                                    taskPaused = true;
                                    speak("Ruk gaya hoon, bol?");
                                    mainHandler.postDelayed(() -> startVoiceListen(), 900);
                                } else {
                                    startVoiceListen();
                                }
                            }
                        } else {
                            hideQuickWheel();
                            // Push to left or right edge -> hide cleanly!
                            if (params.x <= 25) {
                                dockToEdge(-1, screenW);
                            } else if (params.x + params.width >= screenW - 25) {
                                dockToEdge(1, screenW);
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

    private void startVoiceListen() {
        if (isListening) return;
        mainHandler.post(() -> {
            try {
                if (speechRecognizer != null) speechRecognizer.destroy();
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
                speechRecognizer.setRecognitionListener(new RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle params) {
                        isListening = true;
                        if (overlayView != null) overlayView.setOrbState("LISTEN");
                    }
                    @Override public void onBeginningOfSpeech() {}
                    @Override public void onRmsChanged(float rmsdB) {}
                    @Override public void onBufferReceived(byte[] buffer) {}
                    @Override public void onEndOfSpeech() {
                        if (overlayView != null) overlayView.setOrbState("THINK");
                    }
                    @Override public void onError(int error) {
                        isListening = false;
                        if (overlayView != null) overlayView.setOrbState("ORB");
                    }
                    @Override public void onResults(Bundle results) {
                        isListening = false;
                        ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (list != null && !list.isEmpty()) {
                            handleBackgroundCommand(list.get(0));
                        } else if (overlayView != null) {
                            overlayView.setOrbState("ORB");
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
                if (overlayView != null) overlayView.setOrbState("ORB");
            }
        });
    }

    public static void onForegroundWindowChanged(String pkg) {
        CaspiorOverlayService svc = activeInstance;
        if (svc == null || !isRunning || svc.activeTaskGoal != null || svc.isListening || svc.awaitingDecision != null) return;
        long now = System.currentTimeMillis();
        if (now - svc.lastWindowCheckTs < 10000) return;
        svc.lastWindowCheckTs = now;
        svc.executor.execute(() -> {
            NyxAgentAccessibilityService acc = NyxAgentAccessibilityService.instance;
            if (acc == null) return;
            String screen = acc.getScreenText();
            if (screen.isEmpty() || "[PRIVACY_SHIELD_ACTIVE]".equals(screen)) return;
            String low = screen.toLowerCase();
            boolean riskyCue = low.contains("uninstall") || low.contains("delete permanently")
                || low.contains("clear all data") || low.contains("unknown sources")
                || low.contains("install anyway") || low.contains("lottery")
                || low.contains("account blocked") || low.contains("kyc suspended")
                || low.contains("won prize");
            boolean helpCue = low.contains("something went wrong") || low.contains("try again") || low.contains("no internet");
            if (!riskyCue && !helpCue) return;
            String prompt = "App package: " + pkg + "\nScreen text: " + (screen.length() > 1200 ? screen.substring(0, 1200) : screen) +
                "\nIf this looks genuinely risky (scam/accidental delete/uninstall) reply ONLY: RISK:<short Hinglish warning asking if you should block/pressBack>." +
                "\nIf user looks stuck and you can help reply ONLY: HELP:<short Hinglish offer asking permission>." +
                "\nOtherwise reply ONLY: OK";
            String res = svc.callGemini("You are Caspior Proactive Guardrail. Be ultra-brief (1 sentence Hinglish). Never guess.", prompt, null);
            if (res == null) return;
            if (res.startsWith("RISK:")) {
                svc.pendingProactiveAction = "pressBack";
                svc.awaitingDecision = "PROACTIVE_CONFIRM";
                svc.speak(res.substring(5).trim());
                svc.mainHandler.postDelayed(svc::startVoiceListen, 2200);
            } else if (res.startsWith("HELP:")) {
                svc.pendingProactiveAction = res.substring(5).trim();
                svc.awaitingDecision = "PROACTIVE_CONFIRM";
                svc.speak(svc.pendingProactiveAction);
                svc.mainHandler.postDelayed(svc::startVoiceListen, 2200);
            }
        });
    }

    public static void onSmartNotification(String pkg, String title, String text) {
        CaspiorOverlayService svc = activeInstance;
        if (svc == null || !isRunning || svc.isListening) return;
        String low = (title + " " + text).toLowerCase();
        if (low.contains("otp") || low.contains("pin") || low.contains("password") || low.contains("debited") || low.contains("credited")) {
            return; // Privacy shield: never send OTP/bank alerts to cloud
        }
        svc.executor.execute(() -> {
            String ans = svc.callGemini(
                "Filter Android notification for Sarbojeet. If promotional/spam/routine, reply ONLY: SKIP. If genuinely urgent (person message, meeting, delivery, missed call), reply ONLY 1 short Hinglish whisper.",
                "App: " + pkg + " | From: " + title + " | Msg: " + text,
                null
            );
            if (ans != null && !ans.trim().equalsIgnoreCase("SKIP") && !ans.trim().isEmpty()) {
                svc.speak(ans.trim());
            }
        });
    }

    private void returnToCaspiorApp() {
        taskCancelled = true;
        taskPaused = false;
        activeTaskGoal = null;
        awaitingDecision = null;
        hideQuickWheel();
        try {
            Intent appIntent = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (appIntent != null) {
                appIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                startActivity(appIntent);
            }
        } catch (Exception ignored) {}
        stopSelf();
    }

    private void showQuickWheel() {
        mainHandler.post(() -> {
            hideQuickWheel();
            int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
            quickWheelView = new LinearLayout(this);
            quickWheelView.setOrientation(LinearLayout.VERTICAL);
            quickWheelView.setPadding(18, 16, 18, 16);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xEE0F172A);
            bg.setCornerRadius(32f);
            bg.setStroke(2, 0xFF38BDF8);
            quickWheelView.setBackground(bg);

            String[] labels = {
                "📖 Screen Padho",
                activeTaskGoal != null ? (taskPaused ? "▶ Resume Task" : "⏸ Pause Task") : "🛑 Task Band",
                "🔄 " + ("lyra".equalsIgnoreCase(personaMode) ? "Caspior Mode" : "Lyra Mode"),
                "🏠 App Wapas"
            };
            for (int i = 0; i < labels.length; i++) {
                final int idx = i;
                TextView btn = new TextView(this);
                btn.setText(labels[i]);
                btn.setTextColor(Color.WHITE);
                btn.setTextSize(13f);
                btn.setPadding(16, 12, 16, 12);
                btn.setOnClickListener(v -> {
                    hideQuickWheel();
                    if (idx == 0) {
                        handleBackgroundCommand("screen par kya hai padh ke batao");
                    } else if (idx == 1) {
                        if (activeTaskGoal != null) {
                            taskPaused = !taskPaused;
                            speak(taskPaused ? "Task pause kar diya." : "Task resume kar diya.");
                        } else {
                            speak("Abhi koi task nahi chal raha.");
                        }
                    } else if (idx == 2) {
                        personaMode = "lyra".equalsIgnoreCase(personaMode) ? "caspior" : "lyra";
                        if (overlayView != null) overlayView.setPersona(personaMode);
                        speak("Switched to " + personaMode);
                    } else if (idx == 3) {
                        if (activeTaskGoal != null) {
                            taskPaused = true;
                            awaitingDecision = "EXIT_OR_KEEP";
                            speak("Main abhi " + activeTaskGoal + " chala raha hoon. Ye compulsory hai ya band karke app par wapas jaun?");
                            mainHandler.postDelayed(this::startVoiceListen, 2200);
                        } else {
                            returnToCaspiorApp();
                        }
                    }
                });
                quickWheelView.addView(btn);
            }

            int screenW = Resources.getSystem().getDisplayMetrics().widthPixels;
            WindowManager.LayoutParams wp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            );
            wp.gravity = Gravity.TOP | Gravity.START;
            wp.x = (params.x < screenW / 2) ? (params.x + 240) : Math.max(20, params.x - 320);
            wp.y = Math.max(80, params.y - 40);
            windowManager.addView(quickWheelView, wp);
        });
    }

    private void hideQuickWheel() {
        mainHandler.post(() -> {
            if (quickWheelView != null && windowManager != null) {
                try { windowManager.removeView(quickWheelView); } catch (Exception ignored) {}
                quickWheelView = null;
            }
        });
    }

    private void handleBackgroundCommand(String userText) {
        executor.execute(() -> {
            try {
                String low = userText.toLowerCase().trim();

                // 1. Pending decision handling (Exit-or-Keep or Proactive Confirm)
                if ("EXIT_OR_KEEP".equals(awaitingDecision)) {
                    awaitingDecision = null;
                    if (low.matches(".*\b(compulsory|poora|pura|chalu|zaroori|jaruri|chalne|haan|ha|yes|karo)\b.*")
                        && !low.matches(".*\b(band|nahi|nhi|wapas|vapas|stop|cancel|chhor|chhod)\b.*")) {
                        taskPaused = false;
                        speak("Theek hai Sarbojeet, task poora kar raha hoon.");
                    } else {
                        speak("Theek hai, task band karke app par wapas aa raha hoon.");
                        mainHandler.postDelayed(this::returnToCaspiorApp, 900);
                    }
                    return;
                }
                if ("PROACTIVE_CONFIRM".equals(awaitingDecision)) {
                    awaitingDecision = null;
                    String act = pendingProactiveAction;
                    pendingProactiveAction = null;
                    if (low.matches(".*\b(haan|ha|yes|karo|kar|rok|block|theek|ok)\b.*")) {
                        if ("pressBack".equals(act) && NyxAgentAccessibilityService.instance != null) {
                            NyxAgentAccessibilityService.instance.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
                            speak("Back karke rok diya Sarbojeet.");
                        } else if (act != null && !act.isEmpty()) {
                            runNativeBackgroundAgent(act);
                        }
                    } else {
                        speak("Theek hai, chhor diya.");
                    }
                    return;
                }

                // 2. Exit / Return to App Command
                if (low.matches(".*\b(wapas|vapas|bahar nikal|bahar aa|hologram off|hologram mode off|background off|band ho ja|apne app)\b.*")) {
                    if (activeTaskGoal != null) {
                        taskPaused = true;
                        awaitingDecision = "EXIT_OR_KEEP";
                        speak("Main abhi " + activeTaskGoal + " chala raha hoon Sarbojeet. Ye compulsory hai ya band karke app par wapas jaun?");
                        mainHandler.postDelayed(this::startVoiceListen, 2400);
                    } else {
                        speak("Theek hai, wapas app par aa raha hoon.");
                        mainHandler.postDelayed(this::returnToCaspiorApp, 800);
                    }
                    return;
                }

                // 3. Interrupt / Stop / Resume running task
                if (activeTaskGoal != null) {
                    if (low.matches(".*\b(ruk|stop|band|cancel|chhor|chhod)\b.*")) {
                        taskCancelled = true;
                        taskPaused = false;
                        speak("Task rok diya Sarbojeet.");
                        return;
                    }
                    if (low.matches(".*\b(resume|chalu|continue|aage)\b.*")) {
                        taskPaused = false;
                        speak("Aage badh raha hoon.");
                        return;
                    }
                }

                // 4. Read Screen / Cross-App Memory
                if (low.matches(".*\b(screen|kya likha|padh|read)\b.*") && !low.matches(".*\b(open|khol|search|call|bhej)\b.*")) {
                    NyxAgentAccessibilityService acc = NyxAgentAccessibilityService.instance;
                    if (acc == null) {
                        speak("Accessibility Service OFF hai Sarbojeet, Settings me ON karo.");
                        return;
                    }
                    String screen = acc.getScreenText();
                    if ("[PRIVACY_SHIELD_ACTIVE]".equals(screen)) {
                        speak("Privacy Shield ON hai kyunki ye banking ya password screen hai.");
                        return;
                    }
                    lastCrossAppMemory = screen.length() > 450 ? screen.substring(0, 450) : screen;
                    String ans = callGemini("Summarize this Android screen text in 1-2 short natural Hinglish lines.", screen, null);
                    speak(ans != null ? ans : "Screen par kuch clear text nahi mila.");
                    return;
                }

                // 5. Action / Multi-Step Agent
                boolean isAction = low.matches(".*\b(open|launch|khol|kholo|chalao|chala|search|play|baja|lagao|scroll|back|home|tap|click|type|likh|send|bhej|call|dial|phone|youtube|whatsapp|chrome|settings|instagram|spotify|maps|gmail)\b.*");
                if (isAction) {
                    if (NyxAgentAccessibilityService.instance != null) {
                        runNativeBackgroundAgent(userText);
                    } else {
                        boolean handled = false;
                        if (low.matches(".*\b(call|dial|phone)\b.*")) {
                            String target = low.replaceAll(".*\b(call|dial|phone)\b", "").replaceAll("\b(karo|lagao|ko|pe|par|please)\b", "").trim();
                            if (!target.isEmpty()) handled = makePhoneCall(target);
                        } else if (low.matches("^(open|launch|khol|kholo)\s+.*")) {
                            String app = low.replaceAll("^(open|launch|khol|kholo)\s+", "").trim();
                            if (!app.isEmpty()) handled = launchAppByName(app);
                        }
                        if (handled) {
                            speak("Kar diya Sarbojeet. Poora multi-step control ke liye Accessibility ON rakhna.");
                        } else {
                            speak("Accessibility Service OFF hai Sarbojeet. Settings me Caspior AI ko ON karo, tabhi main screen pe kaam kar paunga.");
                        }
                    }
                } else {
                    String sys = "You are Caspior (or Lyra if addressed as Lyra), Sarbojeet's background voice assistant on Android. Answer in crisp, natural Hinglish (Roman script, 1-3 short lines, no markdown). Recent screen context: " + lastCrossAppMemory;
                    String ans = callGemini(sys, userText, null);
                    speak(ans != null ? ans : "Network issue hai Sarbojeet, ek baar phir bolo.");
                }
            } finally {
                mainHandler.post(() -> {
                    if (overlayView != null) overlayView.setOrbState("ORB");
                });
            }
        });
    }

    private void runNativeBackgroundAgent(String goal) {
        NyxAgentAccessibilityService svc = NyxAgentAccessibilityService.instance;
        if (svc == null) {
            speak("Accessibility service ON nahi hai Sarbojeet.");
            return;
        }
        activeTaskGoal = goal;
        taskPaused = false;
        taskCancelled = false;
        speak("Kar raha hoon.");
        StringBuilder log = new StringBuilder();
        int scrW = Resources.getSystem().getDisplayMetrics().widthPixels;
        int scrH = Resources.getSystem().getDisplayMetrics().heightPixels;
        try {
            for (int step = 1; step <= 12; step++) {
                while (taskPaused && !taskCancelled) {
                    Thread.sleep(250);
                }
                if (taskCancelled) break;

                String screen = svc.getScreenText();
                if ("[PRIVACY_SHIELD_ACTIVE]".equals(screen)) {
                    speak("Banking ya password screen aa gayi hai, Privacy Shield ke liye yahin ruk raha hoon.");
                    break;
                }
                if (screen.length() > 2200) screen = screen.substring(0, 2200);
                if (!screen.isEmpty()) {
                    lastCrossAppMemory = screen.length() > 450 ? screen.substring(0, 450) : screen;
                }
                String prompt = "User Goal: \"" + goal + "\"\nStep: " + step + "/12\nScreen Resolution: " + scrW + "x" + scrH +
                    "\nCross-App Memory: " + lastCrossAppMemory +
                    "\nCompleted steps: " + log + "\nScreen Elements with [x,y] centers: " + screen +
                    "\n\nRULES:\n" +
                    "1. Finish the ENTIRE goal end-to-end. Do NOT stop halfway! (Example: YouTube search/play -> launchApp -> tapText/tapXY Search -> inputText query -> submitInput -> tapXY on top result; Calling -> makeCall with contact name or number.)\n" +
                    "2. Use [x,y] element coordinates with tapXY (\"x,y\") or tapText for clear text.\n" +
                    "3. If an app just launched and is still loading, use action \"wait\".\n" +
                    "4. Return ONLY ONE valid JSON object (no markdown): {\"action\":\"launchApp|makeCall|tapText|tapXY|inputText|submitInput|scroll|wait|pressBack|pressHome|done\",\"target\":\"app name, contact/number, button text, x,y coords, input text, or up/down\",\"status\":\"short Hinglish progress\"}";
                String raw = callGemini("You are Caspior Node+Coordinate Android Agent. You use UI element text and exact [x,y] pixel coordinates (NO screenshots). Complete the full user goal without stopping early. Output ONLY strict JSON.", prompt, null);
                if (raw == null || taskCancelled) break;
                try {
                    int s = raw.indexOf('{');
                    int e = raw.lastIndexOf('}');
                    if (s < 0 || e <= s) break;
                    JSONObject cmd = new JSONObject(raw.substring(s, e + 1));
                    String action = cmd.optString("action", "");
                    String target = cmd.optString("target", "");
                    String status = cmd.optString("status", "");
                    if ("done".equalsIgnoreCase(action)) {
                        speak(status.isEmpty() ? "Poora kaam ho gaya Sarbojeet!" : status);
                        break;
                    }
                    if ("wait".equalsIgnoreCase(action)) {
                        log.append("wait:ok; ");
                        Thread.sleep(2000);
                        continue;
                    }
                    boolean ok = executeStep(svc, action, target);
                    log.append(action).append("(").append(target).append("):").append(ok ? "ok" : "fail").append("; ");
                    if ("makeCall".equalsIgnoreCase(action) && ok) {
                        speak("Call laga diya Sarbojeet.");
                        break;
                    }
                    Thread.sleep("launchApp".equals(action) ? 2300 : 1400);
                } catch (Exception ex) {
                    break;
                }
            }
        } catch (InterruptedException ignored) {
        } finally {
            activeTaskGoal = null;
            taskPaused = false;
            taskCancelled = false;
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

    private String callGemini(String systemInstruction, String userPrompt, String base64Jpeg) {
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
                JSONArray userParts = new JSONArray().put(new JSONObject().put("text", userPrompt));
                if (base64Jpeg != null && !base64Jpeg.isEmpty()) {
                    JSONObject inlineData = new JSONObject();
                    inlineData.put("mime_type", "image/jpeg");
                    inlineData.put("data", base64Jpeg);
                    userParts.put(new JSONObject().put("inline_data", inlineData));
                }
                JSONObject userObj = new JSONObject();
                userObj.put("role", "user");
                userObj.put("parts", userParts);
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
        activeInstance = null;
        hideQuickWheel();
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

    private static class HologramOrbView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[] hx = new float[90];
        private final float[] hy = new float[90];
        private final float[] angle = new float[90];
        private long startTime;
        private float tick = 0f;
        private String orbState = "ORB";
        private boolean isLyra = false;
        private int dockedSide = 0;

        public HologramOrbView(Context ctx, String persona) {
            super(ctx);
            setPersona(persona);
            Random r = new Random(42);
            for (int i = 0; i < 90; i++) {
                angle[i] = r.nextFloat() * 6.283f;
                if (i < 55) {
                    float a = (i / 55f) * 6.283f;
                    float rad = 0.25f + r.nextFloat() * 0.25f;
                    hx[i] = (float) Math.cos(a) * rad;
                    hy[i] = -0.25f + (float) Math.sin(a) * rad * 1.15f;
                } else {
                    float t = ((i - 55) / 35f) * 3.1415f;
                    hx[i] = (float) Math.cos(t) * 0.65f;
                    hy[i] = 0.55f - (float) Math.sin(t) * 0.25f;
                }
            }
            textPaint.setColor(Color.WHITE);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(62f);
            textPaint.setFakeBoldText(true);
            restartHologramIntro();

            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(1000);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setInterpolator(new LinearInterpolator());
            anim.addUpdateListener(a -> {
                tick += 0.08f;
                invalidate();
            });
            anim.start();
        }

        public void setPersona(String persona) { isLyra = "lyra".equalsIgnoreCase(persona); }
        public void setOrbState(String st) { orbState = st; invalidate(); }
        public void setDockedSide(int side) { dockedSide = side; invalidate(); }
        public void restartHologramIntro() { startTime = System.currentTimeMillis(); }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            int c1 = isLyra ? Color.parseColor("#EC4899") : Color.parseColor("#06B6D4");
            int c2 = isLyra ? Color.parseColor("#A855F7") : Color.parseColor("#6366F1");

            if (dockedSide != 0) {
                // Sleek docked edge handle (hidden to the side, pull inward to restore!)
                p.setColor(Color.argb(195, 15, 23, 42));
                RectF rect = new RectF(dockedSide < 0 ? -18 : 6, 10, dockedSide < 0 ? getWidth() - 6 : getWidth() + 18, getHeight() - 10);
                c.drawRoundRect(rect, 26f, 26f, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(4f);
                p.setColor(c1);
                c.drawRoundRect(rect, 26f, 26f, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Color.WHITE);
                float lineX = dockedSide < 0 ? 18f : getWidth() - 18f;
                c.drawRoundRect(new RectF(lineX - 3, 42, lineX + 3, getHeight() - 42), 3f, 3f, p);
                return;
            }

            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            long elapsed = System.currentTimeMillis() - startTime;
            float morph = Math.max(0f, Math.min(1f, (elapsed - 2200f) / 900f));

            if ("LISTEN".equals(orbState)) c1 = Color.parseColor("#F43F5E");
            else if ("THINK".equals(orbState)) c1 = Color.parseColor("#F59E0B");

            p.setShader(new RadialGradient(cx, cy, cx * 0.92f,
                new int[]{ Color.argb(120, Color.red(c1), Color.green(c1), Color.blue(c1)), Color.TRANSPARENT },
                null, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, cx * 0.92f, p);
            p.setShader(null);

            if (morph > 0.05f) {
                int alpha = (int) (235 * morph);
                p.setColor(Color.argb(alpha, 10, 16, 36));
                c.drawCircle(cx, cy, 62f * morph, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(5f);
                p.setColor(Color.argb(alpha, Color.red(c1), Color.green(c1), Color.blue(c1)));
                c.drawCircle(cx, cy, 62f * morph, p);
                p.setStyle(Paint.Style.FILL);
            }

            for (int i = 0; i < 90; i++) {
                float holoX = cx + hx[i] * 78f + (float) Math.sin(tick + i) * 2.5f;
                float holoY = cy + hy[i] * 78f + (float) Math.cos(tick + i) * 2.5f;
                float orbAngle = angle[i] + tick * (0.4f + (i % 3) * 0.15f);
                float orbR = 66f + (i % 5) * 4.5f;
                float orbX = cx + (float) Math.cos(orbAngle) * orbR;
                float orbY = cy + (float) Math.sin(orbAngle) * orbR;

                float x = holoX * (1f - morph) + orbX * morph;
                float y = holoY * (1f - morph) + orbY * morph;
                p.setColor((i % 2 == 0) ? c1 : c2);
                p.setAlpha(morph < 0.9f ? 235 : 170);
                c.drawCircle(x, y, morph < 0.9f ? 3.2f : 2.3f, p);
            }

            if (morph > 0.4f) {
                textPaint.setAlpha((int) (255 * Math.min(1f, (morph - 0.4f) / 0.6f)));
                String label = "LISTEN".equals(orbState) ? "🎙" : ("THINK".equals(orbState) ? "⚡" : "C");
                c.drawText(label, cx, cy + 21f, textPaint);
            }
        }
    }
}
