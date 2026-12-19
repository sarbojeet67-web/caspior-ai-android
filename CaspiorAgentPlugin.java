package com.sarbojeet.caspior;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;

import androidx.core.content.ContextCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONException;
import org.json.JSONObject;

@CapacitorPlugin(name = "CaspiorAgent")
public class CaspiorAgentPlugin extends Plugin {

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
    }

    @Override
    protected void handleOnDestroy() {
        CaspiorAccessibilityService.setEventListener(null);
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
            if (enabled != 1) {
                return false;
            }
            String enabledServices = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );
            if (TextUtils.isEmpty(enabledServices)) {
                return false;
            }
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
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (Exception e) {
            return false;
        }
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
            call.reject("Permissions check karne mein error aaya: " + e.getMessage(), e);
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
            ret.put("message", "Accessibility settings khul gayi hain. 'Caspior AI' ko manually ON karein.");
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Accessibility settings nahi khul paayi: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void openApp(PluginCall call) {
        try {
            String packageName = call.getString("packageName");
            if (TextUtils.isEmpty(packageName)) {
                call.reject("App open karne ke liye packageName zaroori hai.");
                return;
            }
            PackageManager pm = getContext().getPackageManager();
            Intent launchIntent = pm.getLaunchIntentForPackage(packageName.trim());
            if (launchIntent == null) {
                call.reject("App installed nahi mila ya launch permission restricted hai: " + packageName);
                return;
            }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(launchIntent);

            JSObject ret = new JSObject();
            ret.put("opened", true);
            ret.put("packageName", packageName.trim());
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("App launch karne mein dikkat aayi: " + e.getMessage(), e);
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
                call.reject("Call lagane ke liye valid phone number zaroori hai.");
                return;
            }

            Context context = getContext();
            boolean hasCallPerm = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.CALL_PHONE
            ) == PackageManager.PERMISSION_GRANTED;

            String action = Intent.ACTION_DIAL;
            if (directCall) {
                if (!confirmed) {
                    call.reject("Direct call ke liye user confirmation zaroori hai.");
                    return;
                }
                if (!hasCallPerm) {
                    call.reject("CALL_PHONE permission missing hai. Dialer mode use karein ya permission allow karein.");
                    return;
                }
                action = Intent.ACTION_CALL;
            }

            Intent callIntent = new Intent(action, Uri.parse("tel:" + cleaned));
            callIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(callIntent);

            JSObject ret = new JSObject();
            ret.put("started", true);
            ret.put("mode", Intent.ACTION_CALL.equals(action) ? "ACTION_CALL" : "ACTION_DIAL");
            ret.put("number", cleaned);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Call start karne mein error aaya: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void sendWhatsApp(PluginCall call) {
        try {
            String rawNumber = call.getString("number", "");
            String message = call.getString("message", "");
            boolean confirmed = Boolean.TRUE.equals(call.getBoolean("confirmed", false));

            if (!confirmed) {
                call.reject("WhatsApp chat kholne se pehle user confirmation zaroori hai.");
                return;
            }

            String digits = rawNumber != null ? rawNumber.replaceAll("\\D", "") : "";
            if (digits.length() == 10 && digits.matches("^[6-9].*")) {
                digits = "91" + digits;
            }
            if (TextUtils.isEmpty(digits)) {
                call.reject("WhatsApp ke liye valid phone number enter karein.");
                return;
            }

            String uriStr = "https://wa.me/" + digits;
            if (!TextUtils.isEmpty(message)) {
                uriStr += "?text=" + Uri.encode(message);
            }

            Context context = getContext();
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(uriStr));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            PackageManager pm = context.getPackageManager();
            if (pm.resolveActivity(intent, 0) == null) {
                call.reject("WhatsApp ya browser intent handle karne wala koi app nahi mila.");
                return;
            }

            context.startActivity(intent);

            JSObject ret = new JSObject();
            ret.put("opened", true);
            ret.put("number", digits);
            ret.put("uri", uriStr);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("WhatsApp open karne mein error aaya: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void performUiAction(PluginCall call) {
        try {
            Context context = getContext();
            if (!isAccessibilityServiceEnabled(context) || !CaspiorAccessibilityService.isRunning()) {
                call.reject("Caspior Accessibility Service ON nahi hai. Pehle Accessibility Settings mein jaakar enable karein.");
                return;
            }

            String action = call.getString("action", "");
            String targetText = call.getString("targetText", "");
            String inputText = call.getString("inputText", "");
            String direction = call.getString("direction", "down");
            String viewId = call.getString("viewId", "");

            if (TextUtils.isEmpty(action)) {
                call.reject("UI action specify karna zaroori hai (click_text, input_text, scroll, back, home, recents).");
                return;
            }

            CaspiorAccessibilityService service = CaspiorAccessibilityService.getInstance();
            if (service == null) {
                call.reject("Accessibility Service abhi connected nahi hai. Dobara try karein.");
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
                    call.reject("Action result parse karne mein error: " + ex.getMessage(), ex);
                }
            });
        } catch (Exception e) {
            call.reject("UI action execute karne mein error aaya: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void stopAll(PluginCall call) {
        try {
            CaspiorAccessibilityService service = CaspiorAccessibilityService.getInstance();
            if (service != null) {
                service.stopAllActions("User or safety gate stopped execution.");
            } else {
                JSONObject stoppedPayload = new JSONObject();
                stoppedPayload.put("stopped", true);
                stoppedPayload.put("reason", "Stopped by user (service inactive).");
                emitJsonEvent("onStopped", stoppedPayload);
            }

            JSObject ret = new JSObject();
            ret.put("stopped", true);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("StopAll execute karne mein error aaya: " + e.getMessage(), e);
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
            String title = call.getString("title", "CASPIOR AGENT");
            String status = call.getString("status", "Background Active");
            Intent svc = new Intent(context, CaspiorOverlayService.class);
            svc.putExtra("title", title);
            svc.putExtra("status", status);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svc);
            } else {
                context.startService(svc);
            }
            JSObject ret = new JSObject();
            ret.put("started", true);
            ret.put("message", "Floating hologram box home screen pe launch ho gaya!");
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Overlay launch error: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void stopOverlay(PluginCall call) {
        try {
            Context context = getContext();
            Intent svc = new Intent(context, CaspiorOverlayService.class);
            context.stopService(svc);
            JSObject ret = new JSObject();
            ret.put("stopped", true);
            ret.put("message", "Floating hologram box band ho gaya.");
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Overlay stop error: " + e.getMessage(), e);
        }
    }
}
