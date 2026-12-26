package com.sarbojeet.caspior;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.text.TextUtils;

import androidx.core.content.ContextCompat;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

@CapacitorPlugin(name = "CaspiorAgent")
public class CaspiorAgentPlugin extends Plugin {

    private TextToSpeech pluginTts;
    private boolean pluginTtsReady = false;

    private final CaspiorAccessibilityService.ServiceEventListener serviceListener =
            new CaspiorAccessibilityService.ServiceEventListener() {
                @Override
                public void onStepResult(JSONObject payload) {
                    emitJsonEvent("onStepResult", payload);
                }

                @Override
                public void onBlocked(JSONObject payload) {
                    emitJsonEvent("onBlocked", payload);
                }

                @Override
                public void onStopped(JSONObject payload) {
                    emitJsonEvent("onStopped", payload);
                }
            };

    @Override
    public void load() {
        super.load();
        CaspiorAccessibilityService.setEventListener(serviceListener);
        try {
            pluginTts = new TextToSpeech(getContext(), status -> {
                if (status == TextToSpeech.SUCCESS && pluginTts != null) {
                    int r = pluginTts.setLanguage(new Locale("en", "IN"));
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                        pluginTts.setLanguage(Locale.US);
                    }
                    pluginTtsReady = true;
                }
            });
        } catch (Exception ignored) {
            pluginTtsReady = false;
        }
    }

    @Override
    protected void handleOnDestroy() {
        CaspiorAccessibilityService.setEventListener(null);
        if (pluginTts != null) {
            try {
                pluginTts.stop();
                pluginTts.shutdown();
            } catch (Exception ignored) {}
            pluginTts = null;
        }
        super.handleOnDestroy();
    }

    private void emitJsonEvent(String eventName, JSONObject payload) {
        try {
            JSObject jsObject = payload != null ? JSObject.fromJSONObject(payload) : new JSObject();
            notifyListeners(eventName, jsObject, true);
        } catch (JSONException e) {
            JSObject fallback = new JSObject();
            fallback.put("raw", payload != null ? payload.toString() : "{}");
            notifyListeners(eventName, fallback, true);
        }
    }

    private boolean isAccessibilityServiceEnabled(Context context) {
        try {
            int enabled = Settings.Secure.getInt(
                    context.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED,
                    0
            );
            if (enabled != 1) return false;
            String enabledServices = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );
            if (TextUtils.isEmpty(enabledServices)) return false;
            ComponentName expected = new ComponentName(context, CaspiorAccessibilityService.class);
            String full = expected.flattenToString();
            String shortName = expected.flattenToShortString();
            TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
            splitter.setString(enabledServices);
            while (splitter.hasNext()) {
                String component = splitter.next();
                if (component.equalsIgnoreCase(full) || component.equalsIgnoreCase(shortName)) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isIgnoringBatteryOptimizations(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isPackageInstalled(PackageManager pm, String pkg) {
        try {
            return pm.getLaunchIntentForPackage(pkg) != null;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Find ANY installed launchable app on the device by human-readable label or package name.
     */
    private String resolveInstalledPackage(Context context, String query) {
        if (TextUtils.isEmpty(query)) return null;
        String q = query.trim().toLowerCase();
        PackageManager pm = context.getPackageManager();

        // If caller already gave a package name
        if (q.contains(".") && isPackageInstalled(pm, query.trim())) {
            return query.trim();
        }

        // Common smart aliases
        String[][] aliases = new String[][]{
                {"youtube music", "com.google.android.apps.youtube.music"},
                {"yt music", "com.google.android.apps.youtube.music"},
                {"spotify", "com.spotify.music"},
                {"jiosaavn", "com.jio.media.jiobeats"},
                {"saavn", "com.jio.media.jiobeats"},
                {"wynk", "com.bsbportal.music"},
                {"gaana", "com.gaana"},
                {"youtube", "com.google.android.youtube"},
                {"chrome", "com.android.chrome"},
                {"google", "com.google.android.googlequicksearchbox"},
                {"whatsapp", "com.whatsapp"},
                {"instagram", "com.instagram.android"},
                {"insta", "com.instagram.android"},
                {"telegram", "org.telegram.messenger"},
                {"maps", "com.google.android.apps.maps"},
                {"play store", "com.android.vending"},
                {"gmail", "com.google.android.gm"},
                {"camera", "com.oplus.camera"},
                {"gallery", "com.coloros.gallery3d"},
                {"photos", "com.google.android.apps.photos"},
                {"calculator", "com.coloros.calculator"},
                {"clock", "com.coloros.alarmclock"},
                {"notes", "com.coloros.note"},
                {"files", "com.coloros.filemanager"},
                {"phone", "com.google.android.dialer"},
                {"dialer", "com.google.android.dialer"}
        };
        for (String[] pair : aliases) {
            if (q.equals(pair[0]) || q.contains(pair[0])) {
                if (isPackageInstalled(pm, pair[1])) return pair[1];
            }
        }

        // Search every installed launchable app label dynamically
        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
        String bestPkg = null;
        int bestScore = 0;
        for (ResolveInfo info : apps) {
            String label = String.valueOf(info.loadLabel(pm)).toLowerCase();
            String pkg = info.activityInfo.packageName;
            int score = 0;
            if (label.equals(q)) score = 100;
            else if (label.startsWith(q)) score = 80;
            else if (label.contains(q)) score = 60;
            else if (pkg.toLowerCase().contains(q)) score = 40;
            if (score > bestScore) {
                bestScore = score;
                bestPkg = pkg;
            }
        }
        return bestPkg;
    }

    /**
     * Pick the best installed music app automatically.
     */
    private String pickBestMusicApp(PackageManager pm) {
        List<String> candidates = Arrays.asList(
                "com.google.android.apps.youtube.music",
                "com.spotify.music",
                "com.jio.media.jiobeats",
                "com.bsbportal.music",
                "com.gaana",
                "com.amazon.mp3",
                "com.google.android.youtube"
        );
        for (String pkg : candidates) {
            if (isPackageInstalled(pm, pkg)) return pkg;
        }
        return null;
    }

    @PluginMethod
    public void checkPermissions(PluginCall call) {
        try {
            Context context = getContext();
            boolean accessibilityEnabled = isAccessibilityServiceEnabled(context);
            boolean serviceBound = CaspiorAccessibilityService.isRunning();
            boolean callPhoneGranted = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.CALL_PHONE
            ) == PackageManager.PERMISSION_GRANTED;
            boolean overlayGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                    || Settings.canDrawOverlays(context);
            boolean batteryIgnored = isIgnoringBatteryOptimizations(context);

            JSObject ret = new JSObject();
            ret.put("accessibilityEnabled", accessibilityEnabled);
            ret.put("accessibilityServiceConnected", serviceBound);
            ret.put("callPhoneGranted", callPhoneGranted);
            ret.put("overlayGranted", overlayGranted);
            ret.put("batteryOptimizationIgnored", batteryIgnored);
            ret.put("allReady", accessibilityEnabled && serviceBound);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Permissions check error: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void listInstalledApps(PluginCall call) {
        try {
            PackageManager pm = getContext().getPackageManager();
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
            JSArray arr = new JSArray();
            for (ResolveInfo info : apps) {
                JSObject obj = new JSObject();
                obj.put("label", String.valueOf(info.loadLabel(pm)));
                obj.put("packageName", info.activityInfo.packageName);
                arr.put(obj);
            }
            JSObject ret = new JSObject();
            ret.put("apps", arr);
            ret.put("count", arr.length());
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Apps list error: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void openAccessibilitySettings(PluginCall call) {
        try {
            Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(intent);
            JSObject ret = new JSObject();
            ret.put("opened", true);
            ret.put("message", "Accessibility settings khul gayi hain.");
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Accessibility settings nahi khul paayi: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void openApp(PluginCall call) {
        try {
            String packageName = call.getString("packageName");
            String appName = call.getString("appName");
            Context context = getContext();
            String resolved = !TextUtils.isEmpty(packageName)
                    ? (isPackageInstalled(context.getPackageManager(), packageName.trim()) ? packageName.trim() : resolveInstalledPackage(context, packageName))
                    : resolveInstalledPackage(context, appName);

            if (TextUtils.isEmpty(resolved)) {
                call.reject("App phone mein nahi mila: " + (!TextUtils.isEmpty(appName) ? appName : packageName));
                return;
            }
            Intent launchIntent = context.getPackageManager().getLaunchIntentForPackage(resolved);
            if (launchIntent == null) {
                call.reject("App launch nahi ho paya: " + resolved);
                return;
            }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(launchIntent);

            JSObject ret = new JSObject();
            ret.put("opened", true);
            ret.put("packageName", resolved);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("App launch error: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void searchInApp(PluginCall call) {
        try {
            String appName = call.getString("appName", "");
            String query = call.getString("query", "");
            boolean autoPlay = Boolean.TRUE.equals(call.getBoolean("autoPlay", false));
            Context context = getContext();
            PackageManager pm = context.getPackageManager();
            String target = appName != null ? appName.trim().toLowerCase() : "";
            String q = query != null ? query.trim() : "";

            // 1. Music smart router (picks best installed music app automatically!)
            if (target.equals("music") || target.contains("song") || target.contains("spotify")
                    || target.contains("youtube music") || target.contains("yt music")
                    || target.contains("jiosaavn") || target.contains("saavn")
                    || target.contains("wynk") || target.contains("gaana")) {
                String musicPkg = target.equals("music") || target.contains("song")
                        ? pickBestMusicApp(pm)
                        : resolveInstalledPackage(context, target);
                if (musicPkg == null) musicPkg = pickBestMusicApp(pm);

                if (musicPkg == null) {
                    call.reject("Phone mein koi music app nahi mila.");
                    return;
                }

                // Prefer direct play-from-search intent for instant music playback!
                Intent playIntent = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
                playIntent.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*");
                playIntent.putExtra("query", q);
                playIntent.setPackage(musicPkg);
                playIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

                boolean launched = false;
                if (pm.resolveActivity(playIntent, 0) != null) {
                    context.startActivity(playIntent);
                    launched = true;
                } else if (musicPkg.equals("com.google.android.apps.youtube.music")) {
                    Intent yt = new Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/search?q=" + Uri.encode(q)));
                    yt.setPackage(musicPkg);
                    yt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(yt);
                    launched = true;
                } else if (musicPkg.equals("com.spotify.music")) {
                    Intent sp = new Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:" + Uri.encode(q)));
                    sp.setPackage(musicPkg);
                    sp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(sp);
                    launched = true;
                } else if (musicPkg.equals("com.google.android.youtube")) {
                    Intent yt = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)));
                    yt.setPackage(musicPkg);
                    yt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(yt);
                    launched = true;
                } else {
                    Intent li = pm.getLaunchIntentForPackage(musicPkg);
                    if (li != null) {
                        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        context.startActivity(li);
                        launched = true;
                    }
                }

                JSObject ret = new JSObject();
                ret.put("ok", launched);
                ret.put("packageName", musicPkg);
                ret.put("query", q);
                ret.put("mode", "music");
                ret.put("autoPlay", autoPlay);
                ret.put("needsUiSearch", !launched);
                call.resolve(ret);
                return;
            }

            // 2. Chrome / Browser search
            if (target.contains("chrome") || target.contains("browser") || target.contains("web") || target.contains("google")) {
                String url = "https://www.google.com/search?q=" + Uri.encode(q);
                Intent web = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                web.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (isPackageInstalled(pm, "com.android.chrome")) {
                    web.setPackage("com.android.chrome");
                }
                context.startActivity(web);
                JSObject ret = new JSObject();
                ret.put("ok", true);
                ret.put("packageName", "com.android.chrome");
                ret.put("query", q);
                ret.put("url", url);
                ret.put("mode", "chrome");
                call.resolve(ret);
                return;
            }

            // 3. YouTube video search
            if (target.contains("youtube") || target.equals("yt")) {
                String url = "https://www.youtube.com/results?search_query=" + Uri.encode(q);
                Intent yt = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                yt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (isPackageInstalled(pm, "com.google.android.youtube")) {
                    yt.setPackage("com.google.android.youtube");
                }
                context.startActivity(yt);
                JSObject ret = new JSObject();
                ret.put("ok", true);
                ret.put("packageName", "com.google.android.youtube");
                ret.put("query", q);
                ret.put("mode", "youtube");
                call.resolve(ret);
                return;
            }

            // 4. Play Store search
            if (target.contains("play store") || target.contains("playstore")) {
                Intent ps = new Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(q)));
                ps.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(ps);
                JSObject ret = new JSObject();
                ret.put("ok", true);
                ret.put("packageName", "com.android.vending");
                ret.put("query", q);
                ret.put("mode", "playstore");
                call.resolve(ret);
                return;
            }

            // 5. Maps search
            if (target.contains("map")) {
                Intent mp = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(q)));
                mp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (isPackageInstalled(pm, "com.google.android.apps.maps")) {
                    mp.setPackage("com.google.android.apps.maps");
                }
                context.startActivity(mp);
                JSObject ret = new JSObject();
                ret.put("ok", true);
                ret.put("packageName", "com.google.android.apps.maps");
                ret.put("query", q);
                ret.put("mode", "maps");
                call.resolve(ret);
                return;
            }

            // 6. Any other installed app -> launch it and signal Accessibility to search inside
            String pkg = resolveInstalledPackage(context, target);
            if (pkg == null) {
                call.reject("App nahi mila: " + appName);
                return;
            }
            Intent li = pm.getLaunchIntentForPackage(pkg);
            if (li == null) {
                call.reject("App launch nahi ho paya: " + pkg);
                return;
            }
            li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(li);

            JSObject ret = new JSObject();
            ret.put("ok", true);
            ret.put("packageName", pkg);
            ret.put("query", q);
            ret.put("mode", "generic_app");
            ret.put("needsUiSearch", !TextUtils.isEmpty(q));
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Search in app error: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void openSystemSetting(PluginCall call) {
        try {
            String setting = call.getString("setting", "general");
            String key = setting != null ? setting.trim().toLowerCase() : "general";
            Context context = getContext();
            Intent intent;

            switch (key) {
                case "wifi":
                    intent = new Intent(Settings.ACTION_WIFI_SETTINGS);
                    break;
                case "bluetooth":
                    intent = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
                    break;
                case "display":
                    intent = new Intent(Settings.ACTION_DISPLAY_SETTINGS);
                    break;
                case "battery":
                    intent = new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS);
                    break;
                case "battery_optimization":
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                    } else {
                        intent = new Intent(Settings.ACTION_SETTINGS);
                    }
                    break;
                case "sound":
                    intent = new Intent(Settings.ACTION_SOUND_SETTINGS);
                    break;
                case "accessibility":
                    intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    break;
                case "overlay":
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        intent = new Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + context.getPackageName())
                        );
                    } else {
                        intent = new Intent(Settings.ACTION_SETTINGS);
                    }
                    break;
                case "app_info":
                    intent = new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + context.getPackageName())
                    );
                    break;
                case "storage":
                    intent = new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS);
                    break;
                case "network":
                case "mobile_data":
                case "data":
                    intent = new Intent(Settings.ACTION_DATA_ROAMING_SETTINGS);
                    break;
                case "general":
                default:
                    intent = new Intent(Settings.ACTION_SETTINGS);
                    break;
            }

            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);

            JSObject ret = new JSObject();
            ret.put("opened", true);
            ret.put("setting", key);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("System setting open nahi ho paayi: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void placeCall(PluginCall call) {
        try {
            String rawNumber = call.getString("number", "");
            boolean directCall = Boolean.TRUE.equals(call.getBoolean("directCall", false));
            boolean confirmed = Boolean.TRUE.equals(call.getBoolean("confirmed", false));

            String cleaned = rawNumber != null ? rawNumber.trim().replaceAll("[^\\d+]", "") : "";
            cleaned = cleaned.replaceAll("(?<!^)\\+", "");
            if (TextUtils.isEmpty(cleaned)) {
                call.reject("Valid phone number zaroori hai.");
                return;
            }

            Context context = getContext();
            boolean hasCallPerm = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.CALL_PHONE
            ) == PackageManager.PERMISSION_GRANTED;

            String action = (directCall && confirmed && hasCallPerm) ? Intent.ACTION_CALL : Intent.ACTION_DIAL;
            Intent callIntent = new Intent(action, Uri.parse("tel:" + cleaned));
            callIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(callIntent);

            JSObject ret = new JSObject();
            ret.put("started", true);
            ret.put("mode", Intent.ACTION_CALL.equals(action) ? "ACTION_CALL" : "ACTION_DIAL");
            ret.put("number", cleaned);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Call error: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void sendWhatsApp(PluginCall call) {
        try {
            String rawNumber = call.getString("number", "");
            String message = call.getString("message", "");

            String digits = rawNumber != null ? rawNumber.replaceAll("\\D", "") : "";
            if (digits.length() == 10 && digits.matches("^[6-9].*")) {
                digits = "91" + digits;
            }
            if (TextUtils.isEmpty(digits)) {
                call.reject("Valid phone number enter karein.");
                return;
            }

            String uriStr = "https://wa.me/" + digits;
            if (!TextUtils.isEmpty(message)) {
                uriStr += "?text=" + Uri.encode(message);
            }

            Context context = getContext();
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(uriStr));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);

            JSObject ret = new JSObject();
            ret.put("opened", true);
            ret.put("number", digits);
            ret.put("uri", uriStr);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("WhatsApp open error: " + e.getMessage(), e);
        }
    }


    @PluginMethod
    public void getScreenSnapshot(PluginCall call) {
        CaspiorAccessibilityService svc = CaspiorAccessibilityService.getInstance();
        if (svc == null) {
            JSObject err = new JSObject();
            err.put("ok", false);
            err.put("error", "Accessibility Service OFF hai. Settings -> Accessibility -> Caspior AI ON karo.");
            call.resolve(err);
            return;
        }
        JSONObject snap = svc.getScreenSnapshot();
        try {
            call.resolve(JSObject.fromJSONObject(snap));
        } catch (Exception e) {
            JSObject err = new JSObject();
            err.put("ok", false);
            err.put("error", e.getMessage());
            call.resolve(err);
        }
    }

    @PluginMethod
    public void performUiAction(PluginCall call) {
        try {
            Context context = getContext();
            if (!isAccessibilityServiceEnabled(context) || !CaspiorAccessibilityService.isRunning()) {
                call.reject("Caspior Accessibility Service ON nahi hai.");
                return;
            }

            String action = call.getString("action", "");
            String targetText = call.getString("targetText", "");
            String inputText = call.getString("inputText", "");
            String direction = call.getString("direction", "down");
            String viewId = call.getString("viewId", "");

            CaspiorAccessibilityService service = CaspiorAccessibilityService.getInstance();
            if (service == null) {
                call.reject("Accessibility Service abhi connected nahi hai.");
                return;
            }

            service.executeActionAsync(action, targetText, inputText, direction, viewId, result -> {
                try {
                    boolean ok = result.optBoolean("ok", false);
                    if (ok) {
                        call.resolve(JSObject.fromJSONObject(result));
                    } else {
                        call.reject(result.optString("message", "UI action fail ho gaya."));
                    }
                } catch (Exception ex) {
                    call.reject("Action result error: " + ex.getMessage(), ex);
                }
            });
        } catch (Exception e) {
            call.reject("UI action error: " + e.getMessage(), e);
        }
    }


    @PluginMethod
    public void listVoices(PluginCall call) {
        JSArray arr = new JSArray();
        try {
            if (pluginTts != null && pluginTtsReady && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                for (android.speech.tts.Voice v : pluginTts.getVoices()) {
                    if (v == null || v.getLocale() == null) continue;
                    String loc = v.getLocale().toLanguageTag();
                    if (loc.startsWith("hi") || loc.startsWith("en-IN") || loc.startsWith("en-US") || loc.startsWith("en-GB") || loc.startsWith("bn")) {
                        JSObject o = new JSObject();
                        o.put("name", v.getName());
                        o.put("lang", loc);
                        o.put("quality", v.getQuality());
                        arr.put(o);
                    }
                }
            }
        } catch (Exception ignored) {}
        JSObject ret = new JSObject();
        ret.put("voices", arr);
        call.resolve(ret);
    }

    @PluginMethod
    public void speakNative(PluginCall call) {
        try {
            String text = call.getString("text", "");
            String persona = call.getString("persona", "lyra");
            if (TextUtils.isEmpty(text)) {
                call.resolve(new JSObject().put("spoken", false));
                return;
            }
            String reqVoice = call.getString("voiceName", "");
            CaspiorOverlayService svc = CaspiorOverlayService.getInstance();
            if (svc != null && TextUtils.isEmpty(reqVoice)) {
                svc.speakOut(text);
                call.resolve(new JSObject().put("spoken", true).put("via", "overlay_tts"));
                return;
            }
            if (pluginTts != null && pluginTtsReady) {
                String voiceName = call.getString("voiceName", "");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && !TextUtils.isEmpty(voiceName)) {
                    try {
                        for (android.speech.tts.Voice v : pluginTts.getVoices()) {
                            if (voiceName.equals(v.getName())) {
                                pluginTts.setVoice(v);
                                break;
                            }
                        }
                    } catch (Exception ignored) {}
                }
                pluginTts.setPitch("lyra".equalsIgnoreCase(persona) ? 1.10f : 0.92f);
                pluginTts.speak(text.trim(), TextToSpeech.QUEUE_ADD, null, "cap_" + System.currentTimeMillis());
                call.resolve(new JSObject().put("spoken", true).put("via", "plugin_tts"));
                return;
            }
            call.resolve(new JSObject().put("spoken", false).put("via", "none"));
        } catch (Exception e) {
            call.reject("Speak error: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    @PluginMethod
    public void stopSpeech(PluginCall call) {
        try {
            if (pluginTts != null) {
                pluginTts.stop();
            }
            call.resolve(new JSObject().put("stopped", true));
        } catch (Exception e) {
            call.resolve(new JSObject().put("stopped", false));
        }
    }

    public void stopAll(PluginCall call) {
        try {
            if (pluginTts != null) {
                try { pluginTts.stop(); } catch (Exception ignored) {}
            }
            CaspiorAccessibilityService service = CaspiorAccessibilityService.getInstance();
            if (service != null) {
                service.stopAllActions("Stopped by user.");
            } else {
                JSONObject stoppedPayload = new JSONObject();
                stoppedPayload.put("stopped", true);
                stoppedPayload.put("reason", "Stopped by user.");
                emitJsonEvent("onStopped", stoppedPayload);
            }
            call.resolve(new JSObject().put("stopped", true));
        } catch (Exception e) {
            call.reject("StopAll error: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void startOverlay(PluginCall call) {
        try {
            Context context = getContext();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                Intent perm = new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + context.getPackageName())
                );
                perm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(perm);
                call.reject("Overlay permission OFF hai. Settings khul gayi hain — allow karke dobara bolo.");
                return;
            }
            String persona = call.getString("persona", "lyra");
            String title = call.getString("title", "lyra".equalsIgnoreCase(persona) ? "LYRA" : "CASPIOR");
            String status = call.getString("status", "Background Active");
            String speak = call.getString("speak", "");
            boolean goHome = Boolean.TRUE.equals(call.getBoolean("goHome", false));

            Intent svc = new Intent(context, CaspiorOverlayService.class);
            svc.putExtra("persona", persona);
            svc.putExtra("title", title);
            svc.putExtra("status", status);
            if (!TextUtils.isEmpty(speak)) svc.putExtra("speak", speak);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svc);
            } else {
                context.startService(svc);
            }

            if (goHome) {
                Intent home = new Intent(Intent.ACTION_MAIN);
                home.addCategory(Intent.CATEGORY_HOME);
                home.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(home);
            }

            JSObject ret = new JSObject();
            ret.put("started", true);
            ret.put("persona", persona);
            ret.put("message", "Floating hologram box home screen pe launch ho gaya!");
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Overlay launch error: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void updateOverlay(PluginCall call) {
        try {
            Context context = getContext();
            if (CaspiorOverlayService.getInstance() == null) {
                call.resolve(new JSObject().put("updated", false));
                return;
            }
            Intent svc = new Intent(context, CaspiorOverlayService.class);
            svc.setAction(CaspiorOverlayService.ACTION_UPDATE);
            String persona = call.getString("persona");
            String title = call.getString("title");
            String status = call.getString("status");
            String speak = call.getString("speak");
            if (persona != null) svc.putExtra("persona", persona);
            if (title != null) svc.putExtra("title", title);
            if (status != null) svc.putExtra("status", status);
            if (speak != null) svc.putExtra("speak", speak);
            context.startService(svc);
            call.resolve(new JSObject().put("updated", true));
        } catch (Exception e) {
            call.reject("Overlay update error: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void stopOverlay(PluginCall call) {
        try {
            Context context = getContext();
            Intent svc = new Intent(context, CaspiorOverlayService.class);
            context.stopService(svc);
            call.resolve(new JSObject().put("stopped", true));
        } catch (Exception e) {
            call.reject("Overlay stop error: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void scheduleTask(PluginCall call) {
        try {
            String title = call.getString("title", "").trim();
            String note = call.getString("note", "Tap to open Caspior AI and execute.");
            Long triggerAtMs = call.getLong("triggerAtMs", 0L);
            if (TextUtils.isEmpty(title) || triggerAtMs == null || triggerAtMs <= System.currentTimeMillis() + 2000L) {
                call.resolve(new JSObject().put("ok", false).put("error", "Valid title aur future date/time zaroori hai."));
                return;
            }
            Context ctx = getContext();
            String taskId = "task_" + System.currentTimeMillis();
            android.content.SharedPreferences prefs = ctx.getSharedPreferences("caspior_tasks", Context.MODE_PRIVATE);
            org.json.JSONArray arr = new org.json.JSONArray(prefs.getString("list", "[]"));
            JSONObject obj = new JSONObject();
            obj.put("id", taskId);
            obj.put("title", title);
            obj.put("note", note);
            obj.put("triggerAtMs", triggerAtMs);
            arr.put(obj);
            prefs.edit().putString("list", arr.toString()).apply();

            android.app.AlarmManager am = (android.app.AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            Intent it = new Intent(ctx, CaspiorTaskAlarmReceiver.class);
            it.putExtra("taskId", taskId);
            it.putExtra("title", title);
            it.putExtra("note", note);
            int pFlags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                pFlags |= android.app.PendingIntent.FLAG_IMMUTABLE;
            }
            android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(ctx, Math.abs(taskId.hashCode()), it, pFlags);
            if (am != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, triggerAtMs, pi);
                } else {
                    am.set(android.app.AlarmManager.RTC_WAKEUP, triggerAtMs, pi);
                }
            }
            call.resolve(new JSObject().put("ok", true).put("id", taskId).put("triggerAtMs", triggerAtMs));
        } catch (Exception e) {
            call.resolve(new JSObject().put("ok", false).put("error", e.getMessage()));
        }
    }

    @PluginMethod
    public void listScheduledTasks(PluginCall call) {
        try {
            Context ctx = getContext();
            android.content.SharedPreferences prefs = ctx.getSharedPreferences("caspior_tasks", Context.MODE_PRIVATE);
            org.json.JSONArray raw = new org.json.JSONArray(prefs.getString("list", "[]"));
            JSArray out = new JSArray();
            for (int i = 0; i < raw.length(); i++) {
                out.put(raw.getJSONObject(i));
            }
            call.resolve(new JSObject().put("ok", true).put("tasks", out));
        } catch (Exception e) {
            call.resolve(new JSObject().put("ok", false).put("tasks", new JSArray()));
        }
    }

    @PluginMethod
    public void cancelScheduledTask(PluginCall call) {
        try {
            String taskId = call.getString("id", "");
            Context ctx = getContext();
            android.content.SharedPreferences prefs = ctx.getSharedPreferences("caspior_tasks", Context.MODE_PRIVATE);
            org.json.JSONArray raw = new org.json.JSONArray(prefs.getString("list", "[]"));
            org.json.JSONArray keep = new org.json.JSONArray();
            for (int i = 0; i < raw.length(); i++) {
                JSONObject o = raw.getJSONObject(i);
                if (!taskId.equals(o.optString("id"))) keep.put(o);
            }
            prefs.edit().putString("list", keep.toString()).apply();

            android.app.AlarmManager am = (android.app.AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            Intent it = new Intent(ctx, CaspiorTaskAlarmReceiver.class);
            int pFlags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                pFlags |= android.app.PendingIntent.FLAG_IMMUTABLE;
            }
            android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(ctx, Math.abs(taskId.hashCode()), it, pFlags);
            if (am != null) am.cancel(pi);
            call.resolve(new JSObject().put("ok", true).put("id", taskId));
        } catch (Exception e) {
            call.resolve(new JSObject().put("ok", false).put("error", e.getMessage()));
        }
    }

}
