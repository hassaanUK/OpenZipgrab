package com.zipgrab.app;

import android.content.Context;
import android.util.Log;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

public final class ServerManager {
    private static final String TAG = "ZipGrabServer";
    private static final Object LOCK = new Object();
    private static boolean starting = false;
    private static volatile int serverPort = -1;
    private static volatile String startupError = null;
    private static volatile AndroidBridge bridge;

    private ServerManager() {}

    public static void startAsync(Context context) {
        final Context appContext = context.getApplicationContext();
        synchronized (LOCK) {
            if (starting || serverPort > 0) {
                return;
            }
            starting = true;
            startupError = null;
            if (bridge == null) {
                bridge = new AndroidBridge(appContext);
            }
        }

        Thread t = new Thread(() -> {
            try {
                if (!Python.isStarted()) {
                    Python.start(new AndroidPlatform(appContext));
                }
                Python py = Python.getInstance();
                PyObject mod = py.getModule("zipgrab_app");
                int port = mod.callAttr("start_server", bridge).toInt();
                serverPort = port;
                Log.i(TAG, "ZipGrab Python HTTP server started on port " + port);
            } catch (Throwable e) {
                Log.e(TAG, "Failed to start ZipGrab server", e);
                startupError = e.getMessage() != null ? e.getMessage() : e.toString();
            } finally {
                synchronized (LOCK) {
                    starting = false;
                    LOCK.notifyAll();
                }
            }
        }, "ZipGrab-ServerInit");
        t.setDaemon(true);
        t.start();
    }

    public static int getPort() {
        return serverPort;
    }

    public static String getStartupError() {
        return startupError;
    }

    public static AndroidBridge getBridge() {
        return bridge;
    }
}
