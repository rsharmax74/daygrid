package com.daygrid.app;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Base64;

import androidx.core.app.NotificationManagerCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

@CapacitorPlugin(
        name = "DayGridNative",
        permissions = {
                @Permission(
                        strings = { Manifest.permission.POST_NOTIFICATIONS },
                        alias = "notifications"
                )
        }
)
public class DayGridNativePlugin extends Plugin {

    @PluginMethod
    public void saveFile(PluginCall call) {
        String rawName = call.getString("filename");
        String mimeType = call.getString("mimeType", "application/octet-stream");
        String base64Data = call.getString("base64Data");

        if (rawName == null || rawName.trim().isEmpty()) {
            call.reject("Missing filename");
            return;
        }
        if (base64Data == null || base64Data.isEmpty()) {
            call.reject("Missing file data");
            return;
        }

        final String safeName = sanitizeFilename(rawName.trim());
        final String safeMime = (mimeType != null && !mimeType.trim().isEmpty())
                ? mimeType.trim()
                : "application/octet-stream";

        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }

        try {
            byte[] bytes = Base64.decode(base64Data, Base64.DEFAULT);
            if (bytes == null || bytes.length == 0) {
                call.reject("Decoded file is empty");
                return;
            }

            // Always write a shareable copy in cache/exports so Share/Open works cleanly on all Android versions
            File cacheDir = new File(ctx.getCacheDir(), "exports");
            if (!cacheDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                cacheDir.mkdirs();
            }
            File cacheFile = new File(cacheDir, safeName);
            try (FileOutputStream cfos = new FileOutputStream(cacheFile)) {
                cfos.write(bytes);
                cfos.flush();
            }

            String savedLocation;
            String savedUriStr = "";

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver resolver = ctx.getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                values.put(MediaStore.Downloads.MIME_TYPE, safeMime);
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/DayGrid");
                values.put(MediaStore.Downloads.IS_PENDING, 1);

                Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    throw new IOException("Could not create file in Downloads/DayGrid");
                }
                try (OutputStream os = resolver.openOutputStream(uri)) {
                    if (os == null) throw new IOException("Could not open output stream");
                    os.write(bytes);
                    os.flush();
                } catch (Exception writeErr) {
                    resolver.delete(uri, null, null);
                    throw writeErr;
                }
                ContentValues doneValues = new ContentValues();
                doneValues.put(MediaStore.Downloads.IS_PENDING, 0);
                resolver.update(uri, doneValues, null, null);

                savedLocation = "Downloads/DayGrid/" + safeName;
                savedUriStr = uri.toString();
            } else {
                File dlDir = new File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "DayGrid"
                );
                if (!dlDir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    dlDir.mkdirs();
                }
                File outFile = new File(dlDir, safeName);
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    fos.write(bytes);
                    fos.flush();
                }
                savedLocation = "Downloads/DayGrid/" + safeName;
                savedUriStr = Uri.fromFile(outFile).toString();
            }

            JSObject res = new JSObject();
            res.put("saved", true);
            res.put("filename", safeName);
            res.put("displayPath", savedLocation);
            res.put("uri", savedUriStr);
            res.put("cacheFile", safeName);
            res.put("bytes", bytes.length);
            call.resolve(res);
        } catch (Exception e) {
            call.reject("Could not save file: " + (e.getMessage() != null ? e.getMessage() : "Unknown error"));
        }
    }

    @PluginMethod
    public void shareFile(PluginCall call) {
        String rawName = call.getString("filename");
        String mimeType = call.getString("mimeType", "application/octet-stream");
        String base64Data = call.getString("base64Data");
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        if (rawName == null || rawName.trim().isEmpty()) {
            call.reject("Missing filename");
            return;
        }
        String safeName = sanitizeFilename(rawName.trim());

        try {
            File cacheDir = new File(ctx.getCacheDir(), "exports");
            if (!cacheDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                cacheDir.mkdirs();
            }
            File cacheFile = new File(cacheDir, safeName);
            if (base64Data != null && !base64Data.isEmpty()) {
                byte[] bytes = Base64.decode(base64Data, Base64.DEFAULT);
                try (FileOutputStream fos = new FileOutputStream(cacheFile)) {
                    fos.write(bytes);
                    fos.flush();
                }
            }
            if (!cacheFile.exists()) {
                call.reject("Exported file not found");
                return;
            }

            Uri contentUri = UpdateFileProvider.getUriForFile(
                    ctx,
                    ctx.getPackageName() + ".updateprovider",
                    cacheFile
            );
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType(mimeType != null && !mimeType.trim().isEmpty() ? mimeType : "*/*");
            share.putExtra(Intent.EXTRA_STREAM, contentUri);
            share.putExtra(Intent.EXTRA_SUBJECT, safeName);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            Intent chooser = Intent.createChooser(share, "Share or Save " + safeName);
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(chooser);

            JSObject res = new JSObject();
            res.put("shared", true);
            call.resolve(res);
        } catch (Exception e) {
            call.reject("Could not share file: " + (e.getMessage() != null ? e.getMessage() : "Unknown error"));
        }
    }

    @PluginMethod
    public void getNotificationStatus(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        boolean permGranted = ReminderScheduler.hasNotificationPermission(ctx);
        boolean systemEnabled = NotificationManagerCompat.from(ctx).areNotificationsEnabled();
        boolean exactAllowed = ReminderScheduler.canExactAlarm(ctx);

        JSObject res = new JSObject();
        res.put("granted", permGranted && systemEnabled);
        res.put("systemEnabled", systemEnabled);
        res.put("exactAlarmAllowed", exactAllowed);
        call.resolve(res);
    }

    @PluginMethod
    public void requestNotificationPermission(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        ReminderScheduler.ensureChannel(ctx);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            boolean enabled = NotificationManagerCompat.from(ctx).areNotificationsEnabled();
            JSObject res = new JSObject();
            res.put("granted", enabled);
            res.put("exactAlarmAllowed", ReminderScheduler.canExactAlarm(ctx));
            call.resolve(res);
            return;
        }
        if (getPermissionState("notifications") == PermissionState.GRANTED) {
            boolean enabled = NotificationManagerCompat.from(ctx).areNotificationsEnabled();
            JSObject res = new JSObject();
            res.put("granted", enabled);
            res.put("exactAlarmAllowed", ReminderScheduler.canExactAlarm(ctx));
            call.resolve(res);
            return;
        }
        requestPermissionForAlias("notifications", call, "notificationPermCallback");
    }

    @PermissionCallback
    private void notificationPermCallback(PluginCall call) {
        Context ctx = getContext();
        boolean granted = getPermissionState("notifications") == PermissionState.GRANTED
                && (ctx == null || NotificationManagerCompat.from(ctx).areNotificationsEnabled());
        JSObject res = new JSObject();
        res.put("granted", granted);
        res.put("exactAlarmAllowed", ctx != null && ReminderScheduler.canExactAlarm(ctx));
        call.resolve(res);
    }

    @PluginMethod
    public void openNotificationSettings(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        try {
            Intent intent = new Intent();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                intent.setAction(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName());
            } else {
                intent.setAction(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(Uri.parse("package:" + ctx.getPackageName()));
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            JSObject res = new JSObject();
            res.put("opened", true);
            call.resolve(res);
        } catch (Exception e) {
            call.reject("Could not open notification settings: " + e.getMessage());
        }
    }

    @PluginMethod
    public void openExactAlarmSettings(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                Intent intent = new Intent(
                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + ctx.getPackageName())
                );
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
                JSObject res = new JSObject();
                res.put("opened", true);
                call.resolve(res);
                return;
            } catch (Exception e) {
                call.reject("Could not open exact alarm settings: " + e.getMessage());
                return;
            }
        }
        JSObject res = new JSObject();
        res.put("opened", false);
        call.resolve(res);
    }

    @PluginMethod
    public void syncReminders(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        String tasksJson = call.getString("tasksJson", "[]");
        String doneIdsJson = call.getString("doneIdsJson", "[]");
        String doneDate = call.getString("doneDate", "");

        ctx.getSharedPreferences(ReminderScheduler.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(ReminderScheduler.KEY_TASKS_JSON, tasksJson != null ? tasksJson : "[]")
                .putString(ReminderScheduler.KEY_DONE_IDS_JSON, doneIdsJson != null ? doneIdsJson : "[]")
                .putString(ReminderScheduler.KEY_DONE_DATE, doneDate != null ? doneDate : "")
                .apply();
        int count = ReminderScheduler.scheduleAll(ctx, null);

        JSObject res = new JSObject();
        res.put("scheduled", count);
        res.put("exactAlarmAllowed", ReminderScheduler.canExactAlarm(ctx));
        res.put("notificationsEnabled", ReminderScheduler.hasNotificationPermission(ctx)
                && NotificationManagerCompat.from(ctx).areNotificationsEnabled());
        call.resolve(res);
    }

    @PluginMethod
    public void scheduleSnooze(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        String taskId = call.getString("taskId", "snooze");
        String taskName = call.getString("taskName", "DayGrid Task");
        long delayMs = call.getLong("delayMs", 300000L);
        ReminderScheduler.scheduleSnooze(ctx, taskId, taskName, delayMs);
        JSObject res = new JSObject();
        res.put("scheduled", true);
        call.resolve(res);
    }

    @PluginMethod
    public void sendTestNotification(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        ReminderScheduler.ensureChannel(ctx);
        if (!ReminderScheduler.hasNotificationPermission(ctx)
                || !NotificationManagerCompat.from(ctx).areNotificationsEnabled()) {
            JSObject res = new JSObject();
            res.put("sent", false);
            res.put("reason", "permission_denied");
            call.resolve(res);
            return;
        }
        String title = call.getString("title", "⏰ DayGrid Test Reminder");
        String message = call.getString("message", "Notifications are working! Task reminders will pop up even when DayGrid is closed.");
        ReminderScheduler.showNotification(ctx, 99999, title, message);
        JSObject res = new JSObject();
        res.put("sent", true);
        call.resolve(res);
    }

    private String sanitizeFilename(String name) {
        String clean = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (clean.isEmpty()) return "DayGrid-Export";
        if (clean.length() > 100) clean = clean.substring(clean.length() - 100);
        return clean;
    }
}
