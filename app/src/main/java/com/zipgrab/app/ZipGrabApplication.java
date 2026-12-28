package com.zipgrab.app;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Build;
import com.chaquo.python.android.PyApplication;

public class ZipGrabApplication extends PyApplication {
    public static final String CHANNEL_ID = "zipgrab_downloads";

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        ZipGrabEngine.INSTANCE.initAsync(this);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.channel_downloads),
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Background progress for ZipGrab video downloads");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }
}
