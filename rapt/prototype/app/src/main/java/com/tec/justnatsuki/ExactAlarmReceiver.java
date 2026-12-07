package com.tec.justnatsuki;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import androidx.core.app.NotificationManagerCompat;

/**
 * ExactAlarmReceiver - shows a scheduled notification when its alarm fires.
 */
public class ExactAlarmReceiver extends BroadcastReceiver {

    private static final String TAG = "JN_EXACT_ALARM";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !NotificationScheduler.ACTION_TRIGGER.equals(intent.getAction())) {
            return;
        }

        try {
            NotificationSpec spec = NotificationSpec.fromIntent(intent);

            // The alarm got here first: the WorkManager job would show it a second time
            NotificationScheduler.cancelWork(context, spec.jobTag);

            // Notifications disabled by the player: nothing to show
            if (!spec.hasMessage() || !NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                return;
            }

            NotificationHelper.showScheduled(context, spec);

        } catch (Exception e) {
            Log.e(TAG, "ExactAlarmReceiver error: " + e.getMessage());
        }
    }
}
