package com.tec.justnatsuki;

import android.content.Intent;
import android.util.Log;

import androidx.work.Data;

import org.json.JSONArray;

/**
 * NotificationSpec - everything needed to build one notification.
 *
 * It travels as intent extras (alarm and reply) or as WorkManager data (backup), so the same
 * notification can be rebuilt by whichever path fires first. It never changes once created.
 */
final class NotificationSpec {

    private static final String TAG = "JN_NOTIF_SPEC";

    static final String DEFAULT_TITLE = "Natsuki";

    private static final String KEY_TITLE = "title";
    private static final String KEY_MESSAGE = "message";
    private static final String KEY_REPLY_ACTION = "reply_action";
    private static final String KEY_JOB_TAG = "job_tag";
    private static final String KEY_FOLLOWUPS = "followups";
    private static final String KEY_FOLLOWUP_DELAY = "followup_delay";
    private static final String KEY_IMAGE_PATH = "image_path";

    /** Sender shown in the notification. Never empty. */
    final String title;

    final String message;

    /** Reply button as "Label|Hint". Empty when the notification has no Reply button. */
    final String replyAction;

    /** Identifies the notification when it's scheduled, so it can be replaced or cancelled. */
    final String jobTag;

    /** JSON array of the messages sent, one after another, when the player replies. */
    final String followups;

    /** Seconds between the reply and each follow-up. */
    final int followupDelay;

    /** Absolute path of the avatar, inside the public folder of the game. */
    final String imagePath;

    NotificationSpec(String title, String message, String replyAction, String jobTag,
            String followups, int followupDelay, String imagePath) {
        this.title = isBlank(title) ? DEFAULT_TITLE : title;
        this.message = message;
        this.replyAction = replyAction == null ? "" : replyAction;
        this.jobTag = jobTag;
        this.followups = followups;
        this.followupDelay = followupDelay;
        this.imagePath = imagePath;
    }

    boolean isInteractive() {
        return !isBlank(replyAction);
    }

    boolean hasMessage() {
        return !isBlank(message);
    }

    /**
     * The notification that comes after the player replies to this one.
     *
     * @return the next follow-up, or null if this notification can't be replied to or there are no more
     */
    NotificationSpec nextFollowup() {
        if (!isInteractive() || isBlank(followups) || followupDelay <= 0) return null;

        try {
            JSONArray queue = new JSONArray(followups);
            if (queue.length() == 0) return null;

            JSONArray remaining = new JSONArray();
            for (int i = 1; i < queue.length(); i++) {
                remaining.put(queue.getString(i));
            }

            return new NotificationSpec(
                title, queue.getString(0), replyAction, jobTag,
                remaining.toString(), followupDelay, imagePath);

        } catch (Exception e) {
            Log.e(TAG, "Invalid follow-ups: " + e.getMessage());
            return null;
        }
    }

    Intent putInto(Intent intent) {
        return intent
            .putExtra(KEY_TITLE, title)
            .putExtra(KEY_MESSAGE, message)
            .putExtra(KEY_REPLY_ACTION, replyAction)
            .putExtra(KEY_JOB_TAG, jobTag)
            .putExtra(KEY_FOLLOWUPS, followups)
            .putExtra(KEY_FOLLOWUP_DELAY, followupDelay)
            .putExtra(KEY_IMAGE_PATH, imagePath);
    }

    static NotificationSpec fromIntent(Intent intent) {
        return new NotificationSpec(
            intent.getStringExtra(KEY_TITLE),
            intent.getStringExtra(KEY_MESSAGE),
            intent.getStringExtra(KEY_REPLY_ACTION),
            intent.getStringExtra(KEY_JOB_TAG),
            intent.getStringExtra(KEY_FOLLOWUPS),
            intent.getIntExtra(KEY_FOLLOWUP_DELAY, 0),
            intent.getStringExtra(KEY_IMAGE_PATH));
    }

    Data toData() {
        return new Data.Builder()
            .putString(KEY_TITLE, title)
            .putString(KEY_MESSAGE, message)
            .putString(KEY_REPLY_ACTION, replyAction)
            .putString(KEY_JOB_TAG, jobTag)
            .putString(KEY_FOLLOWUPS, followups)
            .putInt(KEY_FOLLOWUP_DELAY, followupDelay)
            .putString(KEY_IMAGE_PATH, imagePath)
            .build();
    }

    static NotificationSpec fromData(Data data) {
        return new NotificationSpec(
            data.getString(KEY_TITLE),
            data.getString(KEY_MESSAGE),
            data.getString(KEY_REPLY_ACTION),
            data.getString(KEY_JOB_TAG),
            data.getString(KEY_FOLLOWUPS),
            data.getInt(KEY_FOLLOWUP_DELAY, 0),
            data.getString(KEY_IMAGE_PATH));
    }

    static boolean isBlank(String text) {
        return text == null || text.trim().isEmpty();
    }
}
