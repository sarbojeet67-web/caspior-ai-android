package com.sarbojeet.caspior;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;

public class NyxAgentAccessibilityService extends AccessibilityService {
    public static NyxAgentAccessibilityService instance;
    public static volatile String lastActivePackage = "";

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event != null && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            CharSequence pkg = event.getPackageName();
            if (pkg != null) {
                String p = pkg.toString();
                if (!p.equals(getPackageName())) {
                    lastActivePackage = p;
                    CaspiorOverlayService.onForegroundWindowChanged(p);
                }
            }
        }
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        super.onDestroy();
        instance = null;
    }

    public boolean isSensitiveScreen() {
        String pkg = lastActivePackage != null ? lastActivePackage.toLowerCase() : "";
        if (pkg.contains("phonepe") || pkg.contains("paytm") || pkg.contains("paisa")
            || pkg.contains("upi") || pkg.contains("bhim") || pkg.contains("yono")
            || pkg.contains("imobile") || pkg.contains("hdfc") || pkg.contains("axis")
            || pkg.contains("kotak") || pkg.contains("cred") || pkg.contains("groww")
            || pkg.contains("zerodha") || pkg.contains("authenticator")) {
            return true;
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        return hasPasswordField(root, 0);
    }

    private boolean hasPasswordField(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 10) return false;
        if (node.isPassword()) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            if (hasPasswordField(node.getChild(i), depth + 1)) return true;
        }
        return false;
    }

    public boolean tapTextNode(String targetText) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || targetText == null) return false;
        String q = targetText.trim();
        if (q.isEmpty()) return false;
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(q);
        if (nodes != null && !nodes.isEmpty()) {
            for (AccessibilityNodeInfo node : nodes) {
                AccessibilityNodeInfo clickable = node;
                while (clickable != null && !clickable.isClickable()) {
                    clickable = clickable.getParent();
                }
                if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
            }
        }
        return tapByContentDescRecursive(root, q.toLowerCase(), 0);
    }

    private boolean tapByContentDescRecursive(AccessibilityNodeInfo node, String qLower, int depth) {
        if (node == null || depth > 14) return false;
        CharSequence cd = node.getContentDescription();
        CharSequence txt = node.getText();
        boolean match = (cd != null && cd.toString().toLowerCase().contains(qLower))
                     || (txt != null && txt.toString().toLowerCase().contains(qLower));
        if (match) {
            AccessibilityNodeInfo clickable = node;
            while (clickable != null && !clickable.isClickable()) {
                clickable = clickable.getParent();
            }
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (tapByContentDescRecursive(node.getChild(i), qLower, depth + 1)) return true;
        }
        return false;
    }

    public boolean inputTextToFocused(String text) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (focused == null) focused = findFirstEditable(root, 0);
        if (focused == null) return false;
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
    }

    private AccessibilityNodeInfo findFirstEditable(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 14) return null;
        if (node.isEditable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo res = findFirstEditable(node.getChild(i), depth + 1);
            if (res != null) return res;
        }
        return null;
    }

    public boolean submitFocusedInput() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (focused == null) focused = findFirstEditable(root, 0);
        if (focused == null) return false;
        if (Build.VERSION.SDK_INT >= 30) {
            if (focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId())) {
                return true;
            }
        }
        return tapTextNode("Search");
    }

    public boolean performTapXY(float x, float y) {
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription.Builder builder = new GestureDescription.Builder();
        builder.addStroke(new GestureDescription.StrokeDescription(path, 0, 60));
        return dispatchGesture(builder.build(), null, null);
    }

    public boolean performScroll(boolean forward) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        return performScrollRecursive(root, forward ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
    }

    private boolean performScrollRecursive(AccessibilityNodeInfo node, int action) {
        if (node == null) return false;
        if (node.isScrollable() && node.performAction(action)) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            if (performScrollRecursive(node.getChild(i), action)) return true;
        }
        return false;
    }

    public String getScreenText() {
        if (isSensitiveScreen()) return "[PRIVACY_SHIELD_ACTIVE]";
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return "";
        StringBuilder sb = new StringBuilder();
        collectText(root, sb, 0);
        return sb.toString().trim();
    }

    private void collectText(AccessibilityNodeInfo node, StringBuilder sb, int depth) {
        if (node == null || depth > 14 || sb.length() > 3800) return;
        if (node.isPassword()) return;
        CharSequence t = node.getText();
        CharSequence cd = node.getContentDescription();
        String label = (t != null && t.length() > 0) ? t.toString().trim()
                     : (cd != null && cd.length() > 0 ? cd.toString().trim() : "");
        if (!label.isEmpty()) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            int cx = r.centerX();
            int cy = r.centerY();
            if (cx >= 0 && cy >= 0) {
                sb.append(label).append(" [").append(cx).append(",").append(cy).append("] | ");
            } else {
                sb.append(label).append(" | ");
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collectText(node.getChild(i), sb, depth + 1);
        }
    }
}
