package com.zipgrab.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class AndroidBridge {
    private static final String TAG = "ZipGrabBridge";
    private final Context context;
    private volatile Uri lastSavedUri;
    private volatile String lastSavedPath;

    public AndroidBridge(Context context) {
        this.context = context.getApplicationContext();
    }

    public String getTempDir() {
        File dir = new File(context.getCacheDir(), "zipgrab_tmp");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir.getAbsolutePath();
    }

    public String getCacheDir() {
        File dir = new File(context.getCacheDir(), "xdg_cache");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir.getAbsolutePath();
    }

    public String getStagingDir() {
        File dir = new File(context.getFilesDir(), "staging");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir.getAbsolutePath();
    }

    public void setDownloadBusy(boolean busy, String statusText) {
        try {
            Intent intent = new Intent(context, DownloadService.class);
            if (busy) {
                intent.setAction(DownloadService.ACTION_START);
                intent.putExtra(DownloadService.EXTRA_TEXT, statusText);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent);
                } else {
                    context.startService(intent);
                }
            } else {
                context.stopService(intent);
            }
        } catch (Exception e) {
            Log.w(TAG, "Unable to update DownloadService", e);
        }
    }

    public void updateProgress(String statusText) {
        try {
            DownloadService.updateNotification(context, statusText);
        } catch (Exception e) {
            Log.w(TAG, "Unable to update progress notification", e);
        }
    }

    public String saveToDownloads(String srcPath, String fileName) {
        File srcFile = new File(srcPath);
        if (!srcFile.exists()) {
            return srcPath;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = context.getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
            values.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            values.put(MediaStore.Downloads.IS_PENDING, 1);

            Uri uri = null;
            try {
                uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri != null) {
                    try (InputStream in = new FileInputStream(srcFile);
                         OutputStream out = resolver.openOutputStream(uri)) {
                        if (out == null) {
                            throw new IOException("Null OutputStream from MediaStore");
                        }
                        copyStream(in, out);
                    }
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Downloads.IS_PENDING, 0);
                    resolver.update(uri, done, null, null);
                    srcFile.delete();
                    lastSavedUri = uri;
                    lastSavedPath = "Downloads/" + fileName;
                    return lastSavedPath;
                }
            } catch (Exception e) {
                Log.e(TAG, "MediaStore export failed", e);
                if (uri != null) {
                    try {
                        resolver.delete(uri, null, null);
                    } catch (Exception ignored) {
                    }
                }
            }
        } else {
            boolean hasPermission = context.checkSelfPermission(
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
            if (hasPermission) {
                File pubDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (pubDir != null && (pubDir.exists() || pubDir.mkdirs())) {
                    File dest = new File(pubDir, fileName);
                    try (InputStream in = new FileInputStream(srcFile);
                         OutputStream out = new FileOutputStream(dest)) {
                        copyStream(in, out);
                        srcFile.delete();
                        lastSavedUri = null;
                        lastSavedPath = dest.getAbsolutePath();
                        MediaScannerConnection.scanFile(
                                context,
                                new String[]{dest.getAbsolutePath()},
                                new String[]{"application/zip"},
                                (p, scannedUri) -> {
                                    if (scannedUri != null && "content".equals(scannedUri.getScheme())) {
                                        lastSavedUri = scannedUri;
                                    }
                                }
                        );
                        return lastSavedPath;
                    } catch (Exception e) {
                        Log.e(TAG, "Legacy public Downloads export failed", e);
                    }
                }
            }
        }

        File fallbackDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (fallbackDir != null && (fallbackDir.exists() || fallbackDir.mkdirs())) {
            File dest = new File(fallbackDir, fileName);
            try (InputStream in = new FileInputStream(srcFile);
                 OutputStream out = new FileOutputStream(dest)) {
                copyStream(in, out);
                srcFile.delete();
                lastSavedUri = null;
                lastSavedPath = dest.getAbsolutePath();
                return lastSavedPath;
            } catch (Exception e) {
                Log.e(TAG, "Fallback export failed", e);
            }
        }

        lastSavedUri = null;
        lastSavedPath = srcFile.getAbsolutePath();
        return lastSavedPath;
    }

    public Uri getLastSavedUri() {
        Uri uri = lastSavedUri;
        return (uri != null && "content".equals(uri.getScheme())) ? uri : null;
    }

    public String getLastSavedPath() {
        return lastSavedPath;
    }

    private static void copyStream(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        int read;
        while ((read = in.read(buf)) != -1) {
            out.write(buf, 0, read);
        }
        out.flush();
    }
}
