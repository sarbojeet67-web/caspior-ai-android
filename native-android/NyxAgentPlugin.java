package com.sarbojeet.caspior;

import android.Manifest;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.ContactsContract;
import android.provider.Settings;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.List;

@CapacitorPlugin(name = "NyxAgent")
public class NyxAgentPlugin extends Plugin {

    @PluginMethod
    public void isAccessibilityEnabled(PluginCall call) {
        JSObject ret = new JSObject();
        ret.put("enabled", NyxAgentAccessibilityService.instance != null);
        call.resolve(ret);
    }

    @PluginMethod
    public void startOverlay(PluginCall call) {
        android.content.Context ctx = getContext();
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(ctx)) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            JSObject ret = new JSObject();
            ret.put("ok", false);
            ret.put("needsPermission", true);
            call.resolve(ret);
            return;
        }
        Intent svcIntent = new Intent(ctx, CaspiorOverlayService.class);
        svcIntent.putExtra("persona", call.getString("persona", "caspior"));
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.startForegroundService(svcIntent);
        } else {
            ctx.startService(svcIntent);
        }
        if (getActivity() != null) {
            getActivity().moveTaskToBack(true);
        }
        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void stopOverlay(PluginCall call) {
        android.content.Context ctx = getContext();
        ctx.stopService(new Intent(ctx, CaspiorOverlayService.class));
        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void openAccessibilitySettings(PluginCall call) {
        Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(intent);
        call.resolve();
    }

    @PluginMethod
    public void makeCall(PluginCall call) {
        String query = call.getString("target", "");
        if (query == null || query.trim().isEmpty()) {
            query = call.getString("number", "");
        }
        if (query == null || query.trim().isEmpty()) {
            call.reject("Number ya contact name missing hai");
            return;
        }
        android.content.Context ctx = getContext();
        String num = query.replaceAll("[^0-9+]", "");
        boolean hasContacts = ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
        boolean hasCall = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;

        if (num.length() < 5) {
            if (!hasContacts) {
                if (getActivity() != null) {
                    ActivityCompat.requestPermissions(getActivity(), new String[]{ Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE }, 4102);
                }
                JSObject ret = new JSObject();
                ret.put("ok", false);
                ret.put("needsPermission", true);
                ret.put("msg", "Contacts aur Call permission allow karo, fir dubara bolo.");
                call.resolve(ret);
                return;
            }
            String qLower = query.trim().toLowerCase();
            try (Cursor c = ctx.getContentResolver().query(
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

        if (num.length() < 5) {
            JSObject ret = new JSObject();
            ret.put("ok", false);
            ret.put("msg", "Contact ya number nahi mila: " + query);
            call.resolve(ret);
            return;
        }

        if (!hasCall && getActivity() != null) {
            ActivityCompat.requestPermissions(getActivity(), new String[]{ Manifest.permission.CALL_PHONE }, 4103);
        }

        try {
            Intent intent = new Intent(hasCall ? Intent.ACTION_CALL : Intent.ACTION_DIAL, Uri.parse("tel:" + num));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            JSObject ret = new JSObject();
            ret.put("ok", true);
            ret.put("direct", hasCall);
            ret.put("number", num);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Call fail ho gaya: " + e.getMessage());
        }
    }

    @PluginMethod
    public void launchApp(PluginCall call) {
        String query = call.getString("app", "").trim().toLowerCase();
        if (query.isEmpty()) {
            call.reject("App name missing");
            return;
        }
        PackageManager pm = getContext().getPackageManager();
        String q = query;
        java.util.Map<String, String> known = new java.util.HashMap<>();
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
        for (java.util.Map.Entry<String, String> entry : known.entrySet()) {
            if (q.contains(entry.getKey())) {
                Intent li = pm.getLaunchIntentForPackage(entry.getValue());
                if (li != null) {
                    li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    getContext().startActivity(li);
                    JSObject ret = new JSObject(); ret.put("ok", true); call.resolve(ret); return;
                }
            }
        }
        Intent launch = pm.getLaunchIntentForPackage(query);
        if (launch == null) {
            List<ApplicationInfo> apps = pm.getInstalledApplications(PackageManager.GET_META_DATA);
            for (ApplicationInfo app : apps) {
                String label = pm.getApplicationLabel(app).toString().toLowerCase();
                if (label.contains(query) || app.packageName.toLowerCase().contains(query)) {
                    launch = pm.getLaunchIntentForPackage(app.packageName);
                    if (launch != null) break;
                }
            }
        }
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(launch);
            JSObject ret = new JSObject();
            ret.put("ok", true);
            call.resolve(ret);
        } else {
            call.reject("App not found: " + query);
        }
    }

    @PluginMethod
    public void tapText(PluginCall call) {
        String text = call.getString("text", "");
        if (NyxAgentAccessibilityService.instance == null) {
            call.reject("Accessibility service not enabled");
            return;
        }
        boolean ok = NyxAgentAccessibilityService.instance.tapTextNode(text);
        JSObject ret = new JSObject();
        ret.put("ok", ok);
        call.resolve(ret);
    }

    @PluginMethod
    public void inputText(PluginCall call) {
        String text = call.getString("text", "");
        if (NyxAgentAccessibilityService.instance == null) {
            call.reject("Accessibility service not enabled");
            return;
        }
        boolean ok = NyxAgentAccessibilityService.instance.inputTextToFocused(text);
        JSObject ret = new JSObject();
        ret.put("ok", ok);
        call.resolve(ret);
    }

    @PluginMethod
    public void tapXY(PluginCall call) {
        Float x = call.getFloat("x", 0f);
        Float y = call.getFloat("y", 0f);
        if (NyxAgentAccessibilityService.instance == null) {
            call.reject("Accessibility service not enabled");
            return;
        }
        boolean ok = NyxAgentAccessibilityService.instance.performTapXY(x, y);
        JSObject ret = new JSObject();
        ret.put("ok", ok);
        call.resolve(ret);
    }

    @PluginMethod
    public void submitInput(PluginCall call) {
        NyxAgentAccessibilityService svc = NyxAgentAccessibilityService.instance;
        if (svc == null) { call.reject("Accessibility Service is OFF."); return; }
        boolean ok = svc.submitFocusedInput();
        JSObject ret = new JSObject();
        ret.put("ok", ok);
        call.resolve(ret);
    }

    @PluginMethod
    public void scroll(PluginCall call) {
        boolean forward = call.getBoolean("forward", true);
        if (NyxAgentAccessibilityService.instance == null) {
            call.reject("Accessibility service not enabled");
            return;
        }
        boolean ok = NyxAgentAccessibilityService.instance.performScroll(forward);
        JSObject ret = new JSObject();
        ret.put("ok", ok);
        call.resolve(ret);
    }

    @PluginMethod
    public void readScreen(PluginCall call) {
        if (NyxAgentAccessibilityService.instance == null) {
            call.reject("Accessibility service not enabled");
            return;
        }
        String text = NyxAgentAccessibilityService.instance.getScreenText();
        JSObject ret = new JSObject();
        ret.put("text", text);
        call.resolve(ret);
    }

    @PluginMethod
    public void pressBack(PluginCall call) {
        if (NyxAgentAccessibilityService.instance == null) {
            call.reject("Accessibility service not enabled");
            return;
        }
        boolean ok = NyxAgentAccessibilityService.instance.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
        JSObject ret = new JSObject();
        ret.put("ok", ok);
        call.resolve(ret);
    }

    @PluginMethod
    public void pressHome(PluginCall call) {
        if (NyxAgentAccessibilityService.instance == null) {
            call.reject("Accessibility service not enabled");
            return;
        }
        boolean ok = NyxAgentAccessibilityService.instance.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
        JSObject ret = new JSObject();
        ret.put("ok", ok);
        call.resolve(ret);
    }
}
