package com.sarbojeet.caspior;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(CaspiorAgentPlugin.class);
        super.onCreate(savedInstanceState);
        handleAutoMicIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAutoMicIntent(intent);
    }

    private void handleAutoMicIntent(Intent intent) {
        if (intent == null || !intent.getBooleanExtra("auto_mic", false)) return;
        intent.removeExtra("auto_mic");
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                if (getBridge() != null && getBridge().getWebView() != null) {
                    getBridge().getWebView().evaluateJavascript(
                        "window.onCaspiorOverlayMicTap && window.onCaspiorOverlayMicTap();",
                        null
                    );
                }
            } catch (Exception ignored) {}
        }, 450);
    }
}
