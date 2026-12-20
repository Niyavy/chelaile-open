package org.chelaileopen.app.service;

import android.util.Log;

/** 超级岛诊断日志：logcat -s ChelaileIsland */
final class IslandLog {
    private IslandLog() {
    }

    static final String TAG = "ChelaileIsland";

    static void d(String msg) {
        try {
            Log.d(TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    static void e(String msg) {
        try {
            Log.e(TAG, msg);
        } catch (Throwable ignored) {
        }
    }
}
