package com.daygrid.app;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(InAppUpdaterPlugin.class);
        registerPlugin(DayGridNativePlugin.class);
        super.onCreate(savedInstanceState);
        ReminderScheduler.ensureChannel(this);
    }
}
