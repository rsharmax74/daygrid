package com.daygrid.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;

@CapacitorPlugin(name = "InAppUpdater")
public class InAppUpdaterPlugin extends Plugin {

    private static final int MAX_REDIRECTS = 6;
    private static final int CONNECT_TIMEOUT_MS = 20000;
    private static final int READ_TIMEOUT_MS = 30000;
    private static final String APK_DIR = "updates";
    private static final String APK_NAME = "DayGrid-update.apk";

    private final AtomicBoolean isDownloading = new AtomicBoolean(false);
    private volatile boolean cancelRequested = false;
    private volatile File lastDownloadedApk = null;

    @PluginMethod
    public void getAppVersion(PluginCall call) {
        try {
            Context ctx = getContext();
            if (ctx == null) {
                call.reject("Context unavailable");
                return;
            }
            PackageManager pm = ctx.getPackageManager();
            String pkg = ctx.getPackageName();
            PackageInfo info;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                info = pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0));
            } else {
                info = pm.getPackageInfo(pkg, 0);
            }
            long versionCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode()
                    : (long) info.versionCode;
            JSObject res = new JSObject();
            res.put("versionCode", versionCode);
            res.put("versionName", info.versionName != null ? info.versionName : "1.0.0");
            res.put("packageName", pkg);
            call.resolve(res);
        } catch (Exception e) {
            call.reject("Could not read app version: " + e.getMessage());
        }
    }

    @PluginMethod
    public void canInstallPackages(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        boolean allowed = isInstallAllowed(ctx);
        JSObject res = new JSObject();
        res.put("allowed", allowed);
        call.resolve(res);
    }

    @PluginMethod
    public void openInstallPermissionSettings(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        JSObject res = new JSObject();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                Intent intent = new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + ctx.getPackageName())
                );
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
                res.put("opened", true);
                call.resolve(res);
            } catch (Exception e) {
                call.reject("Could not open install permission settings: " + e.getMessage());
            }
        } else {
            res.put("opened", false);
            call.resolve(res);
        }
    }

    @PluginMethod
    public void cancelDownload(PluginCall call) {
        cancelRequested = true;
        JSObject res = new JSObject();
        res.put("cancelled", true);
        call.resolve(res);
    }

    @PluginMethod
    public void installDownloaded(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        File apk = lastDownloadedApk;
        if (apk == null || !apk.exists()) {
            apk = new File(new File(ctx.getCacheDir(), APK_DIR), APK_NAME);
        }
        if (!apk.exists() || apk.length() < 1024 || !hasValidZipHeader(apk)) {
            call.reject("Downloaded APK not found or invalid", "NO_APK");
            return;
        }
        JSObject res = new JSObject();
        if (!isInstallAllowed(ctx)) {
            res.put("status", "permission_required");
            call.resolve(res);
            return;
        }
        try {
            launchInstaller(ctx, apk);
            emitProgress("installer_opened", 100, apk.length(), apk.length());
            res.put("status", "installer_opened");
            call.resolve(res);
        } catch (Exception e) {
            call.reject("Could not open Android installer: " + e.getMessage());
        }
    }

    @PluginMethod
    public void downloadAndInstall(PluginCall call) {
        final String urlStr = call.getString("url");
        if (urlStr == null || !urlStr.trim().toLowerCase().startsWith("https://")) {
            call.reject("Invalid HTTPS APK URL");
            return;
        }
        final Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        if (!isDownloading.compareAndSet(false, true)) {
            call.reject("Update download is already in progress");
            return;
        }

        cancelRequested = false;
        final String initialUrl = urlStr.trim();

        new Thread(() -> {
            HttpURLConnection conn = null;
            InputStream in = null;
            FileOutputStream out = null;
            File dir = new File(ctx.getCacheDir(), APK_DIR);
            File tmpApk = new File(dir, APK_NAME + ".tmp");
            File finalApk = new File(dir, APK_NAME);

            try {
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new IOException("Could not create update cache folder");
                }
                if (tmpApk.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tmpApk.delete();
                }

                emitProgress("connecting", 0, 0, -1);

                conn = openHttpsWithRedirects(initialUrl);
                int statusCode = conn.getResponseCode();
                if (statusCode < 200 || statusCode >= 300) {
                    throw new IOException("Server returned HTTP " + statusCode);
                }

                long totalBytes = conn.getContentLengthLong();
                in = new BufferedInputStream(conn.getInputStream());
                out = new FileOutputStream(tmpApk);

                byte[] buffer = new byte[16384];
                long downloaded = 0;
                int read;
                int lastPercent = -1;
                long lastEmitMs = 0;

                emitProgress("downloading", 0, 0, totalBytes);

                while ((read = in.read(buffer)) != -1) {
                    if (cancelRequested) {
                        closeQuietly(out);
                        out = null;
                        //noinspection ResultOfMethodCallIgnored
                        tmpApk.delete();
                        emitProgress("cancelled", 0, downloaded, totalBytes);
                        JSObject res = new JSObject();
                        res.put("status", "cancelled");
                        call.resolve(res);
                        return;
                    }
                    out.write(buffer, 0, read);
                    downloaded += read;

                    int percent = totalBytes > 0
                            ? (int) Math.min(100, (downloaded * 100L) / totalBytes)
                            : -1;
                    long now = System.currentTimeMillis();
                    if (now - lastEmitMs >= 120 || (percent >= 0 && percent != lastPercent)) {
                        emitProgress("downloading", percent, downloaded, totalBytes);
                        lastEmitMs = now;
                        lastPercent = percent;
                    }
                }

                out.flush();
                closeQuietly(out);
                out = null;

                if (downloaded < 1024) {
                    throw new IOException("Downloaded file is too small (" + downloaded + " bytes)");
                }
                if (totalBytes > 0 && downloaded != totalBytes) {
                    throw new IOException("Incomplete download (" + downloaded + "/" + totalBytes + " bytes)");
                }
                if (!hasValidZipHeader(tmpApk)) {
                    throw new IOException("Downloaded file is not a valid APK package");
                }

                if (finalApk.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    finalApk.delete();
                }
                if (!tmpApk.renameTo(finalApk)) {
                    copyFile(tmpApk, finalApk);
                    //noinspection ResultOfMethodCallIgnored
                    tmpApk.delete();
                }
                lastDownloadedApk = finalApk;
                emitProgress("downloaded", 100, downloaded, totalBytes > 0 ? totalBytes : downloaded);

                JSObject res = new JSObject();
                res.put("downloadedBytes", downloaded);
                if (!isInstallAllowed(ctx)) {
                    emitProgress("permission_required", 100, downloaded, totalBytes > 0 ? totalBytes : downloaded);
                    res.put("status", "permission_required");
                    call.resolve(res);
                    return;
                }

                launchInstaller(ctx, finalApk);
                emitProgress("installer_opened", 100, downloaded, totalBytes > 0 ? totalBytes : downloaded);
                res.put("status", "installer_opened");
                call.resolve(res);

            } catch (Exception e) {
                closeQuietly(out);
                out = null;
                if (tmpApk.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tmpApk.delete();
                }
                String msg = e.getMessage() != null ? e.getMessage() : "Download failed";
                emitProgress("error", -1, 0, -1);
                call.reject(msg);
            } finally {
                closeQuietly(out);
                closeQuietly(in);
                if (conn != null) {
                    conn.disconnect();
                }
                isDownloading.set(false);
            }
        }, "DayGridUpdater").start();
    }

    private HttpURLConnection openHttpsWithRedirects(String startUrl) throws IOException {
        String current = startUrl;
        for (int i = 0; i < MAX_REDIRECTS; i++) {
            if (!current.toLowerCase().startsWith("https://")) {
                throw new IOException("Blocked non-HTTPS redirect");
            }
            URL url = URI.create(current).toURL();
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "DayGrid-Android-Updater/1.0");
            conn.setRequestProperty("Accept-Encoding", "identity");

            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.trim().isEmpty()) {
                    throw new IOException("Redirect missing Location header");
                }
                current = URI.create(current).resolve(loc.trim()).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects while downloading APK");
    }

    private boolean isInstallAllowed(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return ctx.getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    private void launchInstaller(Context ctx, File apkFile) {
        Uri apkUri = UpdateFileProvider.getUriForFile(
                ctx,
                ctx.getPackageName() + ".updateprovider",
                apkFile
        );
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ctx.startActivity(intent);
    }

    private boolean hasValidZipHeader(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] header = new byte[4];
            int n = fis.read(header);
            return n == 4
                    && header[0] == 0x50
                    && header[1] == 0x4B
                    && header[2] == 0x03
                    && header[3] == 0x04;
        } catch (IOException e) {
            return false;
        }
    }

    private void copyFile(File src, File dst) throws IOException {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
            out.flush();
        }
    }

    private void closeQuietly(java.io.Closeable c) {
        if (c != null) {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void emitProgress(String status, int percent, long downloadedBytes, long totalBytes) {
        JSObject data = new JSObject();
        data.put("status", status);
        data.put("percent", percent);
        data.put("downloadedBytes", downloadedBytes);
        data.put("totalBytes", totalBytes);
        notifyListeners("updateProgress", data);
    }
}
