package com.tec.justnatsuki;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;

import java.util.concurrent.TimeUnit;

/**
 * NotificationScheduler - schedules notifications that arrive even when the game is closed.
 *
 * Ren'Py calls it through JNI (the notifications framework of the mod).
 *
 * Every notification is scheduled twice:
 *   1. An alarm clock at the exact time (ExactAlarmReceiver), if the system allows exact alarms.
 *   2. A WorkManager job with the same delay (NotificationWorker). It survives a reboot, which
 *      deletes the alarms, and covers the case where exact alarms are not allowed.
 * Whichever fires first cancels the other, so the player gets the notification once.
 */
public final class NotificationScheduler {

    private static final String TAG = "JN_SCHEDULER";

    static final String ACTION_TRIGGER = "com.tec.justnatsuki.ACTION_TRIGGER_NOTIF";

    private static final String DEFAULT_JOB = "jn_notification_job";

    private NotificationScheduler() {
    }

    /**
     * Schedules a notification. Scheduling with a tag that is already pending replaces it.
     *
     * @param delaySeconds Seconds from now until it is shown
     * @param jobTag Identifies the notification, to replace or cancel it
     * @param replyAction Reply button as "Label|Hint", or empty if it has none
     * @param followups JSON array of messages sent after the player replies, or null
     * @param followupDelay Seconds between the reply and each follow-up
     * @param imagePath Absolute path of the avatar, or null for the default one
     * @return true if it was scheduled
     */
    public static boolean schedule(Context context, String title, String message,
            String replyAction, int delaySeconds, String jobTag,
            String followups, int followupDelay, String imagePath) {
        return scheduleSpec(
            context,
            new NotificationSpec(title, message, replyAction, jobTag, followups, followupDelay, imagePath),
            delaySeconds);
    }

    static boolean scheduleSpec(Context context, NotificationSpec spec, int delaySeconds) {
        if (context == null || !spec.hasMessage()) return false;

        String name = getUniqueName(spec.jobTag);
        int delay = Math.max(0, delaySeconds);

        try {
            scheduleAlarm(context, spec, name, delay);

            // Replaces the job of the previous schedule with the same tag
            WorkManager.getInstance(context).enqueueUniqueWork(
                name,
                ExistingWorkPolicy.REPLACE,
                new OneTimeWorkRequest.Builder(NotificationWorker.class)
                    .setInputData(spec.toData())
                    .setInitialDelay(delay, TimeUnit.SECONDS)
                    .addTag(name)
                    .build());
            return true;

        } catch (Exception e) {
            Log.e(TAG, "Failed to schedule '" + name + "': " + e.getMessage());
            return false;
        }
    }

    /**
     * Cancels a scheduled notification (both the alarm and the job). Does nothing if it isn't pending.
     */
    public static void cancel(Context context, String jobTag) {
        if (context == null) return;

        String name = getUniqueName(jobTag);
        try {
            cancelWork(context, name);
            cancelAlarm(context, name);
        } catch (Exception e) {
            Log.e(TAG, "Failed to cancel '" + name + "': " + e.getMessage());
        }
    }

    static void cancelWork(Context context, String jobTag) {
        WorkManager.getInstance(context).cancelUniqueWork(getUniqueName(jobTag));
    }

    static void cancelAlarm(Context context, String jobTag) {
        String name = getUniqueName(jobTag);
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pending = getAlarmIntent(context, name, null, PendingIntent.FLAG_NO_CREATE);

        if (pending != null && alarms != null) {
            alarms.cancel(pending);
            pending.cancel();
        }
    }

    private static void scheduleAlarm(Context context, NotificationSpec spec, String name, int delaySeconds) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) {
            // The WorkManager job still delivers it, only less precisely. An alarm left by an
            // earlier schedule would fire at the old time, so it goes away
            cancelAlarm(context, name);
            return;
        }

        PendingIntent trigger = getAlarmIntent(context, name, spec, PendingIntent.FLAG_UPDATE_CURRENT);

        // What the system opens when the player taps the next alarm in the status bar or the lock screen
        PendingIntent show = null;
        Intent launchIntent = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        if (launchIntent != null) {
            launchIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            show = PendingIntent.getActivity(
                context, name.hashCode() + 1, launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        }

        long triggerTime = System.currentTimeMillis() + delaySeconds * 1000L;
        alarms.setAlarmClock(new AlarmManager.AlarmClockInfo(triggerTime, show), trigger);
    }

    /**
     * The intent the alarm of a notification sends. Alarms are told apart by their request code,
     * so the same name always gives the same alarm.
     *
     * @param spec What to put in the intent, or null to only find the alarm
     */
    private static PendingIntent getAlarmIntent(Context context, String name, NotificationSpec spec, int flags) {
        Intent intent = new Intent(context, ExactAlarmReceiver.class).setAction(ACTION_TRIGGER);

        if (spec != null) {
            spec.putInto(intent);
            // Delivers the wake-up with foreground priority, so the system doesn't hold it back
            intent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        }

        return PendingIntent.getBroadcast(context, name.hashCode(), intent, flags | PendingIntent.FLAG_IMMUTABLE);
    }

    private static String getUniqueName(String jobTag) {
        return NotificationSpec.isBlank(jobTag) ? DEFAULT_JOB : jobTag;
    }
}
