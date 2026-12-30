package com.daygrid.app;

import android.Manifest;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;

public final class ReminderScheduler {

    public static final String CHANNEL_ID = "daygrid_reminders_v1";
    public static final String PREFS_NAME = "daygrid_reminders";
    public static final String KEY_TASKS_JSON = "reminders_json";
    public static final String KEY_DONE_IDS_JSON = "done_today_ids_json";
    public static final String KEY_DONE_DATE = "done_today_date";
    public static final String KEY_ALARM_CODES = "scheduled_alarm_codes";

    public static final String EXTRA_TASK_ID = "taskId";
    public static final String EXTRA_TASK_NAME = "taskName";
    public static final String EXTRA_TIME_STR = "timeStr";
    public static final String EXTRA_REQ_CODE = "reqCode";
    public static final String EXTRA_IS_SNOOZE = "isSnooze";

    private ReminderScheduler() {
    }

    public static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return;

        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Task Reminders",
                NotificationManager.IMPORTANCE_HIGH
        );
        channel.setDescription("Scheduled DayGrid habit and task reminder alerts");
        channel.enableVibration(true);
        channel.setVibrationPattern(new long[]{0, 250, 150, 250});
        channel.enableLights(true);
        channel.setLockscreenVisibility(NotificationCompat.VISIBILITY_PUBLIC);

        Uri defaultSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        if (defaultSound != null) {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            channel.setSound(defaultSound, attrs);
        }

        nm.createNotificationChannel(channel);
    }

    public static void saveTasksAndReschedule(Context ctx, String tasksJson, String doneIdsJson, String doneDate) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putString(KEY_TASKS_JSON, tasksJson != null ? tasksJson : "[]")
                .putString(KEY_DONE_IDS_JSON, doneIdsJson != null ? doneIdsJson : "[]")
                .putString(KEY_DONE_DATE, doneDate != null ? doneDate : "")
                .apply();
        scheduleAll(ctx, null);
    }

    public static int scheduleAll(Context ctx, String skipTodayTaskId) {
        ensureChannel(ctx);
        cancelAll(ctx);

        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return 0;

        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String tasksJson = prefs.getString(KEY_TASKS_JSON, "[]");
        String doneIdsJson = prefs.getString(KEY_DONE_IDS_JSON, "[]");
        String savedDate = prefs.getString(KEY_DONE_DATE, "");

        Calendar now = Calendar.getInstance();
        String todayStr = String.format(
                java.util.Locale.US,
                "%04d-%02d-%02d",
                now.get(Calendar.YEAR),
                now.get(Calendar.MONTH) + 1,
                now.get(Calendar.DAY_OF_MONTH)
        );

        Set<String> doneToday = new HashSet<>();
        if (todayStr.equals(savedDate)) {
            try {
                JSONArray doneArr = new JSONArray(doneIdsJson);
                for (int i = 0; i < doneArr.length(); i++) {
                    String id = doneArr.optString(i, "");
                    if (!id.isEmpty()) doneToday.add(id);
                }
            } catch (Exception ignored) {
            }
        }
        if (skipTodayTaskId != null && !skipTodayTaskId.isEmpty()) {
            doneToday.add(skipTodayTaskId);
        }

        Set<Integer> usedCodes = new HashSet<>();
        StringBuilder savedCodes = new StringBuilder();
        int scheduledCount = 0;

        try {
            JSONArray arr = new JSONArray(tasksJson);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject task = arr.optJSONObject(i);
                if (task == null) continue;
                JSONObject rem = task.optJSONObject("reminder");
                if (rem == null || !rem.optBoolean("enabled", false)) continue;

                String taskId = task.optString("id", "task_" + i);
                String taskName = task.optString("name", "DayGrid Task");
                String timeStr = rem.optString("time", "09:00");
                String schedule = task.optString("schedule", "daily");
                JSONArray customDays = task.optJSONArray("customDays");

                long triggerMs = computeNextTriggerMs(now, timeStr, schedule, customDays, doneToday.contains(taskId));
                if (triggerMs <= 0) continue;

                int reqCode = Math.abs((taskId.hashCode() & 0x0FFFFFFF)) + 1000;
                while (usedCodes.contains(reqCode)) {
                    reqCode++;
                }
                usedCodes.add(reqCode);

                Intent intent = new Intent(ctx, ReminderReceiver.class);
                intent.putExtra(EXTRA_TASK_ID, taskId);
                intent.putExtra(EXTRA_TASK_NAME, taskName);
                intent.putExtra(EXTRA_TIME_STR, timeStr);
                intent.putExtra(EXTRA_REQ_CODE, reqCode);
                intent.putExtra(EXTRA_IS_SNOOZE, false);

                PendingIntent pi = PendingIntent.getBroadcast(
                        ctx,
                        reqCode,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                );

                setAlarmCompat(am, triggerMs, pi);
                if (savedCodes.length() > 0) savedCodes.append(",");
                savedCodes.append(reqCode);
                scheduledCount++;
            }
        } catch (Exception ignored) {
        }

        prefs.edit().putString(KEY_ALARM_CODES, savedCodes.toString()).apply();
        return scheduledCount;
    }

    public static void scheduleSnooze(Context ctx, String taskId, String taskName, long delayMs) {
        ensureChannel(ctx);
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        int reqCode = (Math.abs((taskId.hashCode() & 0x0FFFFFFF)) + 50000);
        Intent intent = new Intent(ctx, ReminderReceiver.class);
        intent.putExtra(EXTRA_TASK_ID, taskId);
        intent.putExtra(EXTRA_TASK_NAME, taskName);
        intent.putExtra(EXTRA_TIME_STR, "Snoozed");
        intent.putExtra(EXTRA_REQ_CODE, reqCode);
        intent.putExtra(EXTRA_IS_SNOOZE, true);

        PendingIntent pi = PendingIntent.getBroadcast(
                ctx,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        long triggerMs = System.currentTimeMillis() + Math.max(5000L, delayMs);
        setAlarmCompat(am, triggerMs, pi);
    }

    private static void setAlarmCompat(AlarmManager am, long triggerMs, PendingIntent pi) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi);
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi);
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, triggerMs, pi);
            }
        } catch (SecurityException se) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, triggerMs, pi);
            }
        }
    }

    public static void cancelAll(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String codesStr = prefs.getString(KEY_ALARM_CODES, "");
        if (codesStr == null || codesStr.isEmpty()) return;

        String[] parts = codesStr.split(",");
        for (String p : parts) {
            try {
                int reqCode = Integer.parseInt(p.trim());
                Intent intent = new Intent(ctx, ReminderReceiver.class);
                PendingIntent pi = PendingIntent.getBroadcast(
                        ctx,
                        reqCode,
                        intent,
                        PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE
                );
                if (pi != null) {
                    am.cancel(pi);
                    pi.cancel();
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static long computeNextTriggerMs(
            Calendar now,
            String timeStr,
            String schedule,
            JSONArray customDays,
            boolean skipToday
    ) {
        int hour = 9;
        int minute = 0;
        if (timeStr != null && timeStr.matches("^\\d{2}:\\d{2}$")) {
            String[] hm = timeStr.split(":");
            hour = Math.max(0, Math.min(23, Integer.parseInt(hm[0])));
            minute = Math.max(0, Math.min(59, Integer.parseInt(hm[1])));
        }

        long nowMs = now.getTimeInMillis();
        for (int offset = 0; offset <= 7; offset++) {
            if (offset == 0 && skipToday) continue;

            Calendar candidate = (Calendar) now.clone();
            candidate.add(Calendar.DAY_OF_YEAR, offset);
            candidate.set(Calendar.HOUR_OF_DAY, hour);
            candidate.set(Calendar.MINUTE, minute);
            candidate.set(Calendar.SECOND, 0);
            candidate.set(Calendar.MILLISECOND, 0);

            if (candidate.getTimeInMillis() <= nowMs + 15000L) {
                continue;
            }

            // Convert Java Calendar day (1=Sun..7=Sat) to JS getDay() (0=Sun..6=Sat)
            int jsDow = candidate.get(Calendar.DAY_OF_WEEK) - 1;
            if (isScheduledOn(schedule, customDays, jsDow)) {
                return candidate.getTimeInMillis();
            }
        }
        return -1L;
    }

    private static boolean isScheduledOn(String schedule, JSONArray customDays, int jsDow) {
        if ("weekdays".equals(schedule)) return jsDow >= 1 && jsDow <= 5;
        if ("weekends".equals(schedule)) return jsDow == 0 || jsDow == 6;
        if ("custom".equals(schedule) && customDays != null && customDays.length() > 0) {
            for (int i = 0; i < customDays.length(); i++) {
                if (customDays.optInt(i, -1) == jsDow) return true;
            }
            return false;
        }
        return true;
    }

    public static boolean hasNotificationPermission(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    public static boolean canExactAlarm(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            return am != null && am.canScheduleExactAlarms();
        }
        return true;
    }

    public static void showNotification(Context ctx, int notifId, String title, String message) {
        ensureChannel(ctx);
        if (!hasNotificationPermission(ctx)) return;

        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        Intent openIntent = new Intent(ctx, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(
                ctx,
                notifId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setContentIntent(contentPi);

        nm.notify(notifId, builder.build());
    }
}
