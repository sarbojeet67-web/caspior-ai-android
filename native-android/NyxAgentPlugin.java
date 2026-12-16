package com.sarbojeet.caspior;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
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
    public void launchApp(PluginCall call) {
        String query = call.getString("app", "").trim().toLowerCase();
        if (query.isEmpty()) {
            call.reject("App name missing");
            return;
        }
        PackageManager pm = getContext().getPackageManager();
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
