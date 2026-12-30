package com.daygrid.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String taskId = intent.getStringExtra(ReminderScheduler.EXTRA_TASK_ID);
        String taskName = intent.getStringExtra(ReminderScheduler.EXTRA_TASK_NAME);
        String timeStr = intent.getStringExtra(ReminderScheduler.EXTRA_TIME_STR);
        int reqCode = intent.getIntExtra(ReminderScheduler.EXTRA_REQ_CODE, 9001);
        boolean isSnooze = intent.getBooleanExtra(ReminderScheduler.EXTRA_IS_SNOOZE, false);

        if (taskName == null || taskName.trim().isEmpty()) {
            taskName = "DayGrid Task";
        }
        String subtitle = isSnooze
                ? "Snoozed reminder — tap to open DayGrid and mark it done."
                : ("Scheduled for " + (timeStr != null ? timeStr : "now") + " — tap to open DayGrid.");

        ReminderScheduler.showNotification(context, reqCode, "⏰ " + taskName, subtitle);

        if (!isSnooze) {
            ReminderScheduler.scheduleAll(context, taskId);
        }
    }
}
