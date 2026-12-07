package com.tec.justnatsuki;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import androidx.core.app.NotificationCompat;

/**
 * NotificationActionReceiver - handles the player replying to a notification.
 */
public class NotificationActionReceiver extends BroadcastReceiver {

    private static final String TAG = "JN_ACTION_RCV";

    static final String ACTION_REPLY = "com.tec.justnatsuki.ACTION_REPLY";

    static final String EXTRA_NOTIFICATION_ID = "notification_id";

    /** How long the confirmation that replaces the notification stays. */
    private static final long CONFIRMATION_TIMEOUT_MS = 1500;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_REPLY.equals(intent.getAction())) {
            return;
        }

        try {
            clearReplyProgress(context, intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1));

            // The reply itself is not used: it only starts the follow-ups, one after another
            NotificationSpec followup = NotificationSpec.fromIntent(intent).nextFollowup();
            if (followup != null) {
                NotificationScheduler.scheduleSpec(context, followup, followup.followupDelay);
            }

        } catch (Exception e) {
            Log.e(TAG, "NotificationActionReceiver error: " + e.getMessage());
        }
    }

    /**
     * Android keeps showing the reply as being sent until the app updates the notification, so it's
     * replaced by an empty and silent one that goes away on its own.
     */
    private static void clearReplyProgress(Context context, int notificationId) {
        if (notificationId == -1) return;

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        nm.notify(notificationId, new NotificationCompat.Builder(context, NotificationHelper.CHANNEL_ID_INTERACTIVE)
            .setSmallIcon(NotificationHelper.getSmallIconId(context))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setTimeoutAfter(CONFIRMATION_TIMEOUT_MS)
            .build());
    }
}
