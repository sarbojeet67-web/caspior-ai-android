package com.sarbojeet.caspior;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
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
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CaspiorOverlayService extends Service {
    public static boolean isRunning = false;
    private static final String CHANNEL_ID = "caspior_overlay_ch";
    private static final String PROXY_URL = "https://nyx-lyra-api.sanju-ai.workers.dev";
    private static final String[] MODELS = {
        "gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.0-flash"
    };

    private WindowManager windowManager;
    private View overlayView;
    private TextView orbText;
    private GradientDrawable orbBg;
    private WindowManager.LayoutParams params;
    private TextToSpeech tts;
    private SpeechRecognizer speechRecognizer;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean isListening = false;

    @Override
    public void onCreate() {
        super.onCreate();
        isRunning = true;
        createNotificationChannel();
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        nb.setContentTitle("Caspior AI Hologram")
          .setContentText("Tap glowing orb on screen to talk or run agent")
          .setSmallIcon(android.R.drawable.ic_btn_speak_now);
        startForeground(4048, nb.build());

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(new Locale("en", "IN"));
            }
        });

        setupOverlayOrb();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Caspior Hologram", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void setupOverlayOrb() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        int type = Build.VERSION.SDK_INT >= 26
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;

        params = new WindowManager.LayoutParams(
            170, 170, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 60;
        params.y = 380;

        FrameLayout container = new FrameLayout(this);
        orbBg = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{ Color.parseColor("#06B6D4"), Color.parseColor("#8B5CF6") }
        );
        orbBg.setShape(GradientDrawable.OVAL);
        orbBg.setStroke(5, Color.parseColor("#E0F2FE"));

        orbText = new TextView(this);
        orbText.setText("C");
        orbText.setTextColor(Color.WHITE);
        orbText.setTextSize(22);
        orbText.setGravity(Gravity.CENTER);
        orbText.setBackground(orbBg);

        container.addView(orbText, new FrameLayout.LayoutParams(160, 160, Gravity.CENTER));
        overlayView = container;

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
                        params.x = initX + (int)(event.getRawX() - touchX);
                        params.y = initY + (int)(event.getRawY() - touchY);
                        windowManager.updateViewLayout(overlayView, params);
                        return true;
                    case MotionEvent.ACTION_UP:
                        float dx = Math.abs(event.getRawX() - touchX);
                        float dy = Math.abs(event.getRawY() - touchY);
                        long dt = System.currentTimeMillis() - downTime;
                        if (dx < 15 && dy < 15) {
                            if (dt > 1100) {
                                Toast.makeText(CaspiorOverlayService.this, "Caspior Hologram closed", Toast.LENGTH_SHORT).show();
                                stopSelf();
                            } else {
                                startVoiceListen();
                            }
                        }
                        return true;
                }
                return false;
            }
        });

        windowManager.addView(overlayView, params);
    }

    private void setOrbState(String label, int c1, int c2) {
        mainHandler.post(() -> {
            if (orbText != null && orbBg != null) {
                orbText.setText(label);
                orbBg.setColors(new int[]{ c1, c2 });
            }
        });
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
                        setOrbState("🎙️", Color.parseColor("#EC4899"), Color.parseColor("#06B6D4"));
                    }
                    @Override public void onBeginningOfSpeech() {}
                    @Override public void onRmsChanged(float rmsdB) {}
                    @Override public void onBufferReceived(byte[] buffer) {}
                    @Override public void onEndOfSpeech() {
                        setOrbState("⚡", Color.parseColor("#F59E0B"), Color.parseColor("#8B5CF6"));
                    }
                    @Override public void onError(int error) {
                        isListening = false;
                        setOrbState("C", Color.parseColor("#06B6D4"), Color.parseColor("#8B5CF6"));
                    }
                    @Override public void onResults(Bundle results) {
                        isListening = false;
                        ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (list != null && !list.isEmpty()) {
                            handleBackgroundCommand(list.get(0));
                        } else {
                            setOrbState("C", Color.parseColor("#06B6D4"), Color.parseColor("#8B5CF6"));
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
                setOrbState("C", Color.parseColor("#06B6D4"), Color.parseColor("#8B5CF6"));
            }
        });
    }

    private void handleBackgroundCommand(String userText) {
        executor.execute(() -> {
            try {
                String low = userText.toLowerCase();
                boolean isAction = low.matches(".*\\b(open|launch|khol|kholo|chalao|chala|search|play|baja|scroll|back|home|tap|click|type|likh|youtube|whatsapp|chrome|settings|instagram)\\b.*");
                if (isAction && NyxAgentAccessibilityService.instance != null) {
                    runNativeBackgroundAgent(userText);
                } else {
                    String sys = "You are Caspior (or Lyra if addressed as Lyra), Sarbojeet's background voice assistant on Android. Answer in crisp, natural Hinglish (Roman script, 1-3 short lines, no markdown).";
                    String ans = callGemini(sys, userText);
                    speak(ans != null ? ans : "Network issue hai Sarbojeet, ek baar phir bolo.");
                }
            } finally {
                setOrbState("C", Color.parseColor("#06B6D4"), Color.parseColor("#8B5CF6"));
            }
        });
    }

    private void runNativeBackgroundAgent(String goal) {
        NyxAgentAccessibilityService svc = NyxAgentAccessibilityService.instance;
        if (svc == null) {
            speak("Accessibility service ON nahi hai Sarbojeet.");
            return;
        }
        speak("Kar raha hoon.");
        StringBuilder log = new StringBuilder();
        for (int step = 1; step <= 6; step++) {
            String screen = svc.getScreenText();
            if (screen.length() > 1600) screen = screen.substring(0, 1600);
            String prompt = "Goal: \"" + goal + "\"\nStep: " + step + "/6\nPrevious: " + log + "\nScreen: " + screen +
                "\nReturn ONLY ONE valid JSON object (no markdown): {\"action\":\"launchApp|tapText|inputText|submitInput|scroll|pressBack|pressHome|done\",\"target\":\"app name or button text or input text or down/up\",\"status\":\"short Hinglish status\"}";
            String raw = callGemini("You are an Android UI automation agent. Output ONLY strict JSON.", prompt);
            if (raw == null) break;
            try {
                int s = raw.indexOf('{');
                int e = raw.lastIndexOf('}');
                if (s < 0 || e <= s) break;
                JSONObject cmd = new JSONObject(raw.substring(s, e + 1));
                String action = cmd.optString("action", "");
                String target = cmd.optString("target", "");
                String status = cmd.optString("status", "");
                if ("done".equalsIgnoreCase(action)) {
                    speak(status.isEmpty() ? "Ho gaya Sarbojeet!" : status);
                    break;
                }
                boolean ok = executeStep(svc, action, target);
                log.append(action).append("(").append(target).append("):").append(ok ? "ok" : "fail").append("; ");
                Thread.sleep(1600);
            } catch (Exception ex) {
                break;
            }
        }
    }

    private boolean executeStep(NyxAgentAccessibilityService svc, String action, String target) {
        switch (action) {
            case "launchApp": return launchAppByName(target);
            case "tapText": return svc.tapTextNode(target);
            case "inputText": return svc.inputTextToFocused(target);
            case "submitInput": return svc.submitFocusedInput();
            case "scroll": return svc.performScroll(!"up".equalsIgnoreCase(target));
            case "pressBack": return svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
            case "pressHome": return svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
            default: return false;
        }
    }

    private boolean launchAppByName(String appName) {
        if (appName == null) return false;
        String q = appName.trim().toLowerCase();
        PackageManager pm = getPackageManager();
        for (android.content.pm.ApplicationInfo app : pm.getInstalledApplications(0)) {
            String label = pm.getApplicationLabel(app).toString().toLowerCase();
            if (label.equals(q) || label.contains(q)) {
                Intent li = pm.getLaunchIntentForPackage(app.packageName);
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
}
