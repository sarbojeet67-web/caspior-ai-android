package com.sarbojeet.caspior;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(CaspiorAgentPlugin.class);
        super.onCreate(savedInstanceState);
    }
}