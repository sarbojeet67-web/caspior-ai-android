package com.sarbojeet.caspior;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicBoolean;

public class CaspiorAccessibilityService extends AccessibilityService {

    public interface ServiceEventListener {
        void onStepResult(JSONObject payload);
        void onBlocked(JSONObject payload);
        void onStopped(JSONObject payload);
    }

    public interface ActionCallback {
        void onComplete(JSONObject result);
    }

    private static volatile CaspiorAccessibilityService instance;
    private static volatile ServiceEventListener eventListener;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    public static CaspiorAccessibilityService getInstance() {
        return instance;
    }

    public static boolean isRunning() {
        return instance != null;
    }

    public static void setEventListener(ServiceEventListener listener) {
        eventListener = listener;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        cancelled.set(false);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Passive observation only when explicit commands query the active window.
        // Zero background logging, zero screenshots, zero call recording.
    }

    @Override
    public void onInterrupt() {
        stopAllActions("Accessibility service interrupted by system.");
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (instance == this) {
            instance = null;
        }
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
    }

    public void stopAllActions(String reason) {
        cancelled.set(true);
        mainHandler.removeCallbacksAndMessages(null);
        JSONObject payload = new JSONObject();
        try {
            payload.put("stopped", true);
            payload.put("reason", reason != null ? reason : "Stopped.");
            payload.put("timestamp", System.currentTimeMillis());
        } catch (Exception ignored) {}
        emitStopped(payload);
    }

    public void executeActionAsync(
            final String action,
            final String targetText,
            final String inputText,
            final String direction,
            final String viewId,
            final ActionCallback callback
    ) {
        cancelled.set(false);
        mainHandler.post(() -> {
            if (cancelled.get()) {
                JSONObject aborted = buildResult(false, action, "Action cancel kar diya gaya.", null);
                emitStopped(aborted);
                if (callback != null) callback.onComplete(aborted);
                return;
            }
            JSONObject res = performActionInternal(action, targetText, inputText, direction, viewId);
            if (res.optBoolean("blocked", false)) {
                emitBlocked(res);
            } else {
                emitStepResult(res);
            }
            if (callback != null) callback.onComplete(res);
        });
    }

    private JSONObject performActionInternal(
            String action,
            String targetText,
            String inputText,
            String direction,
            String viewId
    ) {
        String normalized = action != null ? action.trim().toLowerCase() : "";

        // Global navigation actions do not require window node traversal
        if ("back".equals(normalized)) {
            boolean ok = performGlobalAction(GLOBAL_ACTION_BACK);
            return buildResult(ok, normalized, ok ? "Back action executed." : "Back action fail hua.", null);
        }
        if ("home".equals(normalized)) {
            boolean ok = performGlobalAction(GLOBAL_ACTION_HOME);
            return buildResult(ok, normalized, ok ? "Home screen open hua." : "Home action fail hua.", null);
        }
        if ("recents".equals(normalized)) {
            boolean ok = performGlobalAction(GLOBAL_ACTION_RECENTS);
            return buildResult(ok, normalized, ok ? "Recents view open hua." : "Recents action fail hua.", null);
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return buildResult(false, normalized, "Active screen window access nahi ho paaya.", null);
        }

        // Safety gate: block automation on sensitive password / PIN / payment screens
        String sensitiveReason = detectSensitiveScreen(root);
        if (sensitiveReason != null && !"inspect".equals(normalized)) {
            JSONObject blocked = buildResult(false, normalized, sensitiveReason, null);
            try {
                blocked.put("blocked", true);
            } catch (Exception ignored) {}
            return blocked;
        }

        switch (normalized) {
            case "click_text": {
                AccessibilityNodeInfo match = findNode(root, targetText, viewId, false);
                if (match == null) {
                    return buildResult(false, normalized, "Screen par '" + targetText + "' nahi mila.", null);
                }
                AccessibilityNodeInfo clickable = findClickableParent(match);
                if (clickable == null) {
                    return buildResult(false, normalized, "'" + targetText + "' mila par clickable nahi hai.", null);
                }
                boolean clicked = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                return buildResult(
                        clicked,
                        normalized,
                        clicked ? "Clicked '" + targetText + "'." : "Click action fail hua.",
                        describeNode(clickable)
                );
            }

            case "input_text": {
                if (inputText == null) {
                    return buildResult(false, normalized, "Input text missing hai.", null);
                }
                AccessibilityNodeInfo targetInput = findNode(root, targetText, viewId, true);
                if (targetInput == null) {
                    return buildResult(false, normalized, "Koi editable text box nahi mila.", null);
                }
                if (targetInput.isPassword()) {
                    JSONObject blocked = buildResult(false, normalized, "Password fields par auto-typing safety policy ke khilaf hai.", null);
                    try { blocked.put("blocked", true); } catch (Exception ignored) {}
                    return blocked;
                }
                targetInput.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, inputText);
                boolean setOk = targetInput.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                return buildResult(
                        setOk,
                        normalized,
                        setOk ? "Text enter ho gaya." : "Text input fail hua.",
                        describeNode(targetInput)
                );
            }

            case "scroll": {
                boolean forward = !"up".equalsIgnoreCase(direction) && !"backward".equalsIgnoreCase(direction);
                AccessibilityNodeInfo scrollable = findScrollableNode(root);
                boolean scrolled = false;
                if (scrollable != null) {
                    scrolled = scrollable.performAction(
                            forward ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    );
                }
                if (!scrolled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    scrolled = performSwipeScroll(forward);
                }
                return buildResult(
                        scrolled,
                        normalized,
                        scrolled ? ("Scrolled " + (forward ? "down" : "up") + ".") : "Screen scroll nahi ho paayi.",
                        null
                );
            }

            case "inspect": {
                JSONArray nodes = collectVisibleNodes(root, 35);
                JSONObject res = buildResult(true, normalized, "Visible nodes collected.", null);
                try {
                    res.put("nodes", nodes);
                } catch (Exception ignored) {}
                return res;
            }

            default:
                return buildResult(false, normalized, "Unknown UI action: " + action, null);
        }
    }

    private String detectSensitiveScreen(AccessibilityNodeInfo root) {
        Queue<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited < 120) {
            AccessibilityNodeInfo node = queue.poll();
            visited++;
            if (node == null) continue;

            if (node.isPassword()) {
                return "Safety Gate: Password field detected. Sensitive screens par automation paused hai.";
            }
            CharSequence txt = node.getText();
            if (txt != null) {
                String lower = txt.toString().toLowerCase();
                if (lower.contains("upi pin") || lower.contains("enter mpin") || lower.contains("cvv")) {
                    return "Safety Gate: Financial/PIN screen detected. User ko khud complete karna hoga.";
                }
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return null;
    }

    private AccessibilityNodeInfo findNode(
            AccessibilityNodeInfo root,
            String targetText,
            String viewId,
            boolean preferEditable
    ) {
        if (!TextUtils.isEmpty(viewId)) {
            List<AccessibilityNodeInfo> byId = root.findAccessibilityNodeInfosByViewId(viewId.trim());
            if (byId != null && !byId.isEmpty()) {
                return byId.get(0);
            }
        }

        String needle = targetText != null ? targetText.trim().toLowerCase() : "";
        Queue<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        AccessibilityNodeInfo firstEditable = null;

        while (!queue.isEmpty()) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null) continue;

            if (preferEditable && node.isEditable() && firstEditable == null) {
                firstEditable = node;
            }

            if (!TextUtils.isEmpty(needle)) {
                String text = node.getText() != null ? node.getText().toString().toLowerCase() : "";
                String desc = node.getContentDescription() != null ? node.getContentDescription().toString().toLowerCase() : "";
                String hint = "";
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.getHintText() != null) {
                    hint = node.getHintText().toString().toLowerCase();
                }

                boolean matched = text.contains(needle) || desc.contains(needle) || hint.contains(needle);
                if (matched && (!preferEditable || node.isEditable())) {
                    return node;
                }
            }

            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }

        return preferEditable ? firstEditable : null;
    }

    private AccessibilityNodeInfo findClickableParent(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        int depth = 0;
        while (current != null && depth < 6) {
            if (current.isClickable()) {
                return current;
            }
            current = current.getParent();
            depth++;
        }
        return null;
    }

    private AccessibilityNodeInfo findScrollableNode(AccessibilityNodeInfo root) {
        Queue<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null) continue;
            if (node.isScrollable()) {
                return node;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return null;
    }

    private boolean performSwipeScroll(boolean forward) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return false;
        }
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        float x = metrics.widthPixels * 0.5f;
        float startY = forward ? metrics.heightPixels * 0.72f : metrics.heightPixels * 0.30f;
        float endY = forward ? metrics.heightPixels * 0.28f : metrics.heightPixels * 0.72f;

        Path path = new Path();
        path.moveTo(x, startY);
        path.lineTo(x, endY);
        GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0, 260);
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
        return dispatchGesture(gesture, null, null);
    }

    private JSONArray collectVisibleNodes(AccessibilityNodeInfo root, int maxNodes) {
        JSONArray list = new JSONArray();
        Queue<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty() && list.length() < maxNodes) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null) continue;
            if (!node.isPassword() && (node.isClickable() || node.isEditable() || node.getText() != null)) {
                JSONObject item = describeNode(node);
                if (item != null) list.put(item);
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return list;
    }

    private JSONObject describeNode(AccessibilityNodeInfo node) {
        if (node == null) return null;
        JSONObject obj = new JSONObject();
        try {
            obj.put("text", node.getText() != null ? node.getText().toString() : "");
            obj.put("contentDesc", node.getContentDescription() != null ? node.getContentDescription().toString() : "");
            obj.put("clickable", node.isClickable());
            obj.put("editable", node.isEditable());
            obj.put("viewId", node.getViewIdResourceName() != null ? node.getViewIdResourceName() : "");
        } catch (Exception ignored) {}
        return obj;
    }

    private JSONObject buildResult(boolean ok, String action, String message, JSONObject nodeInfo) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("ok", ok);
            obj.put("action", action);
            obj.put("message", message);
            obj.put("timestamp", System.currentTimeMillis());
            if (nodeInfo != null) {
                obj.put("node", nodeInfo);
            }
        } catch (Exception ignored) {}
        return obj;
    }

    private void emitStepResult(JSONObject payload) {
        ServiceEventListener listener = eventListener;
        if (listener != null) listener.onStepResult(payload);
    }

    private void emitBlocked(JSONObject payload) {
        ServiceEventListener listener = eventListener;
        if (listener != null) listener.onBlocked(payload);
    }

    private void emitStopped(JSONObject payload) {
        ServiceEventListener listener = eventListener;
        if (listener != null) listener.onStopped(payload);
    }

    public JSONObject getScreenSnapshot() {
        JSONObject out = new JSONObject();
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                out.put("ok", false);
                out.put("error", "Active screen read nahi ho paayi — app foreground mein kholo.");
                return out;
            }
            String pkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
            JSONArray nodes = new JSONArray();
            Queue<AccessibilityNodeInfo> q = new ArrayDeque<>();
            q.add(root);
            int visited = 0;
            while (!q.isEmpty() && nodes.length() < 60 && visited < 220) {
                AccessibilityNodeInfo n = q.poll();
                visited++;
                if (n == null) continue;
                if (!n.isPassword()) {
                    String txt = n.getText() != null ? n.getText().toString().trim() : "";
                    String desc = n.getContentDescription() != null ? n.getContentDescription().toString().trim() : "";
                    if (n.isClickable() || n.isEditable() || !txt.isEmpty() || !desc.isEmpty()) {
                        JSONObject item = new JSONObject();
                        if (!txt.isEmpty()) item.put("text", txt.length() > 60 ? txt.substring(0, 60) : txt);
                        if (!desc.isEmpty()) item.put("desc", desc.length() > 60 ? desc.substring(0, 60) : desc);
                        if (n.isClickable()) item.put("click", true);
                        if (n.isEditable()) item.put("edit", true);
                        String vid = n.getViewIdResourceName() != null ? n.getViewIdResourceName() : "";
                        if (!vid.isEmpty()) {
                            int slash = vid.indexOf('/');
                            item.put("id", slash >= 0 ? vid.substring(slash + 1) : vid);
                        }
                        if (item.length() > 0) nodes.put(item);
                    }
                }
                for (int i = 0; i < n.getChildCount(); i++) {
                    AccessibilityNodeInfo c = n.getChild(i);
                    if (c != null) q.add(c);
                }
            }
            out.put("ok", true);
            out.put("packageName", pkg);
            out.put("nodes", nodes);
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("error", e.getMessage());
            } catch (Exception ignored) {}
        }
        return out;
    }

}
