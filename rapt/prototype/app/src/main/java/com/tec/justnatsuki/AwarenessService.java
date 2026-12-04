package com.tec.justnatsuki;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AwarenessService - Static utility for querying UsageStatsManager.
 *
 * This is NOT an Android Service. Ren'Py calls it through JNI to know which app is in the
 * foreground (the activity detection of Just Natsuki on Android).
 */
public class AwarenessService {

    private static final String TAG = "JN_AWARENESS";
    private static final long LOOKBACK_MS = 15 * 60 * 1000L;

    /**
     * Whether the app has been granted Usage Access (PACKAGE_USAGE_STATS).
     * This is a "special" permission that must be enabled in the system settings.
     */
    public static boolean hasUsagePermission(Context context) {
        try {
            AppOpsManager aom = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            int mode = aom.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            Log.w(TAG, "hasUsagePermission check failed: " + e.getMessage());
            return false;
        }
    }

    /** Opens the system screen of the Usage Access permission. */
    public static void requestUsagePermission(Context context) {
        try {
            Intent intent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "requestUsagePermission failed: " + e.getMessage());
        }
    }

    /**
     * The package name of the app the player is using besides this one.
     *
     * @param context Application context or Activity
     * @return Package name, or null if there is none or there is no permission
     */
    public static String getForegroundPackage(Context context) {
        if (context == null || !hasUsagePermission(context)) {
            return null;
        }
        try {
            UsageStatsManager usm = (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) {
                return null;
            }

            long now = System.currentTimeMillis();
            long startTime = now - LOOKBACK_MS;

            UsageEvents events = usm.queryEvents(startTime, now);
            if (events == null) {
                return null;
            }

            UsageEvents.Event event = new UsageEvents.Event();
            String ownPackage = context.getPackageName();
            Map<String, Long> activeForeground = new HashMap<>();

            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                String pkg = event.getPackageName();
                if (isIgnored(pkg, ownPackage)) {
                    continue;
                }

                int type = event.getEventType();
                if (type == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    activeForeground.put(pkg, event.getTimeStamp());
                } else if (type == UsageEvents.Event.MOVE_TO_BACKGROUND) {
                    activeForeground.remove(pkg);
                }
            }

            String currentForeground = null;
            long latest = 0;
            for (Map.Entry<String, Long> entry : activeForeground.entrySet()) {
                if (entry.getValue() >= latest) {
                    latest = entry.getValue();
                    currentForeground = entry.getKey();
                }
            }

            // Fallback for an app opened before the lookback window: the most recently used one
            if (currentForeground == null) {
                currentForeground = getLastUsedPackage(usm, ownPackage, startTime, now);
            }

            return currentForeground;
        } catch (Exception e) {
            Log.e(TAG, "getForegroundPackage failed: " + e.getMessage());
            return null;
        }
    }

    private static String getLastUsedPackage(UsageStatsManager usm, String ownPackage, long startTime, long now) {
        List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, startTime, now);
        if (stats == null) {
            return null;
        }

        String lastPackage = null;
        long latest = 0;
        for (UsageStats usage : stats) {
            String pkg = usage.getPackageName();
            if (!isIgnored(pkg, ownPackage) && usage.getLastTimeUsed() > latest) {
                latest = usage.getLastTimeUsed();
                lastPackage = pkg;
            }
        }
        return lastPackage;
    }

    private static boolean isIgnored(String pkg, String ownPackage) {
        return pkg == null || pkg.equals(ownPackage) || pkg.startsWith("com.android.systemui");
    }
}
