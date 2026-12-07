package com.tec.justnatsuki;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationManagerCompat;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

/**
 * NotificationWorker - the backup of the alarm. WorkManager runs it after a reboot, or when
 * the system doesn't allow exact alarms.
 */
public class NotificationWorker extends Worker {

    private static final String TAG = "JN_WORKER";
    private static final int MAX_RETRIES = 3;

    public NotificationWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();

        NotificationSpec spec = NotificationSpec.fromData(getInputData());

        // Notifications disabled by the player: nothing to show, and trying again won't change it
        if (!spec.hasMessage() || !NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return Result.success();
        }

        try {
            // The job got here first: the alarm would show it a second time
            NotificationScheduler.cancelAlarm(context, spec.jobTag);

            if (NotificationHelper.showScheduled(context, spec)) {
                return Result.success();
            }

        } catch (Exception e) {
            Log.e(TAG, "NotificationWorker error: " + e.getMessage());
        }

        // Retried with backoff, but not forever
        return getRunAttemptCount() < MAX_RETRIES ? Result.retry() : Result.failure();
    }
}
