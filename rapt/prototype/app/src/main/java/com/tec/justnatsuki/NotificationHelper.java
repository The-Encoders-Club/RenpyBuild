package com.tec.justnatsuki;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.Person;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;

import java.util.Collections;
import java.util.Locale;

/**
 * NotificationHelper - shows the notifications of Just Natsuki.
 *
 * Ren'Py calls it through JNI (activity.rpy). The mod only sends notifications while the game
 * is running, so there is nothing to schedule: they are all posted right away.
 */
public class NotificationHelper {

    private static final String TAG = "JN_NOTIF";

    public static final String CHANNEL_ID = "jn_channel_general";
    public static final int NOTIFICATION_ID = 1001;

    // Shortcut that makes notifications use the conversation layout
    private static final String CONVERSATION_SHORTCUT_ID = "jn_natsuki";

    private static final String ACCENT_COLOR = "#ffbce0";
    private static final long[] VIBRATION_PATTERN = { 0, 250, 250, 250 };
    private static final long SHORTCUT_HIDE_DELAY_MS = 3000;
    private static final int AVATAR_SIZE = 256;

    /**
     * Whether a notification would actually reach the player: notifications allowed for the app
     * and the channel not blocked.
     */
    public static boolean canNotify(Context context) {
        if (context == null) return false;
        try {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                return false;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationManager nm = (NotificationManager)
                    context.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm == null) return false;
                NotificationChannel channel = nm.getNotificationChannel(CHANNEL_ID);
                // It doesn't exist yet before the first notification
                return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
            }
            return true;
        } catch (Exception e) {
            Log.w(TAG, "canNotify failed: " + e.getMessage());
            return false;
        }
    }

    /**
     * Shows a notification right away. Each one replaces the previous one.
     *
     * @param context Application context or Activity
     * @param title Sender (Natsuki)
     * @param body Message
     * @return true if it was posted
     */
    public static boolean showImmediateNotification(Context context, String title, String body) {
        if (!canNotify(context)) return false;
        try {
            NotificationManager nm = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;

            createChannel(context, nm);
            nm.notify(NOTIFICATION_ID, buildNotification(context, title, body));
            hideConversationShortcut(context);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "showImmediateNotification failed: " + e.getMessage());
            return false;
        }
    }

    private static Notification buildNotification(Context context, String title, String body) {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(getSmallIconId(context))
            .setColor(Color.parseColor(ACCENT_COLOR))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true);

        // Before Android 8 there are no channels: sound and vibration belong to the notification
        Uri sound = getSoundUri(context);
        if (sound != null) {
            builder.setSound(sound);
        } else {
            builder.setDefaults(Notification.DEFAULT_SOUND);
        }
        builder.setVibrate(VIBRATION_PATTERN);

        Intent launchIntent = getLaunchIntent(context);
        if (launchIntent != null) {
            launchIntent.setFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            builder.setContentIntent(PendingIntent.getActivity(
                context, 0, launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        }

        Bitmap avatar = getAvatar(context);

        // Sender (Natsuki)
        Person.Builder senderBuilder = new Person.Builder()
            .setKey(CONVERSATION_SHORTCUT_ID)
            .setName(title)
            .setImportant(true);
        if (avatar != null) {
            senderBuilder.setIcon(IconCompat.createWithBitmap(avatar));
        }
        Person sender = senderBuilder.build();

        // Receiver (the player)
        Person player = new Person.Builder().setName("You").build();

        builder.setStyle(new NotificationCompat.MessagingStyle(player)
            .setGroupConversation(false)
            .addMessage(body, System.currentTimeMillis(), sender));

        // Conversation layout: Android only shows MessagingStyle notifications as a
        // conversation (one big avatar with the app badge, no header) when they're
        // linked to a long-lived shortcut
        try {
            Intent shortcutIntent = getLaunchIntent(context);
            if (shortcutIntent != null) {
                if (shortcutIntent.getAction() == null) {
                    shortcutIntent.setAction(Intent.ACTION_MAIN);
                }

                ShortcutInfoCompat.Builder shortcutBuilder =
                    new ShortcutInfoCompat.Builder(context, CONVERSATION_SHORTCUT_ID)
                        .setShortLabel(title)
                        .setLongLived(true)
                        .setPerson(sender)
                        .setIntent(shortcutIntent);
                if (avatar != null) {
                    shortcutBuilder.setIcon(IconCompat.createWithBitmap(avatar));
                }

                ShortcutInfoCompat shortcut = shortcutBuilder.build();
                ShortcutManagerCompat.pushDynamicShortcut(context, shortcut);
                builder.setShortcutInfo(shortcut);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to set up the conversation shortcut: " + e.getMessage());
        }

        return builder.build();
    }

    /**
     * The conversation shortcut stays cached by the system while the notification exists,
     * so once it's posted we hide it from the launcher's long-press menu.
     * This is delayed because the system processes the notification asynchronously.
     */
    private static void hideConversationShortcut(Context context) {
        final Context appContext = context.getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                ShortcutManagerCompat.removeDynamicShortcuts(
                    appContext, Collections.singletonList(CONVERSATION_SHORTCUT_ID));
            } catch (Exception e) {
                Log.e(TAG, "Failed to hide the conversation shortcut: " + e.getMessage());
            }
        }, SHORTCUT_HIDE_DELAY_MS);
    }

    private static void createChannel(Context context, NotificationManager nm) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;

        boolean isSpanish = Locale.getDefault().getLanguage().equals("es");
        NotificationChannel channel = new NotificationChannel(
            CHANNEL_ID,
            isSpanish ? "Notificaciones Generales" : "General Notifications",
            NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription(isSpanish
            ? "Avisos de Natsuki mientras estás en otras apps."
            : "Natsuki's notices while you are on other apps.");
        channel.setLockscreenVisibility(NotificationCompat.VISIBILITY_PUBLIC);

        Uri sound = getSoundUri(context);
        if (sound != null) {
            channel.setSound(sound, new AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .build());
        }

        channel.enableVibration(true);
        channel.setVibrationPattern(VIBRATION_PATTERN);
        channel.enableLights(true);

        // Creating a channel that already exists only updates its name and description
        nm.createNotificationChannel(channel);
    }

    private static Intent getLaunchIntent(Context context) {
        return context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
    }

    /**
     * res/raw/notif, by name: the channel keeps this address, and resource ids can change between builds.
     */
    private static Uri getSoundUri(Context context) {
        if (getResourceId(context, "notif", "raw") == 0) return null;
        return Uri.parse("android.resource://" + context.getPackageName() + "/raw/notif");
    }

    /**
     * Status bar icon and conversation badge: a white silhouette, as Android tints it.
     * Some vendors (Xiaomi) show the app icon instead.
     */
    private static int getSmallIconId(Context context) {
        int iconId = getResourceId(context, "ic_stat_notification", "drawable");
        if (iconId == 0) iconId = getResourceId(context, "ic_stat_smoll", "drawable");
        return iconId != 0 ? iconId : android.R.drawable.sym_def_app_icon;
    }

    private static int getResourceId(Context context, String name, String type) {
        return context.getResources().getIdentifier(name, type, context.getPackageName());
    }

    /** The picture of the sender: the logo of the mod, cut as a circle. */
    private static Bitmap getAvatar(Context context) {
        int logoId = getResourceId(context, "ic_stat_large", "drawable");
        if (logoId == 0) return null;
        try {
            Bitmap logo = BitmapFactory.decodeResource(context.getResources(), logoId);
            if (logo == null) return null;
            return getCircleBitmap(Bitmap.createScaledBitmap(logo, AVATAR_SIZE, AVATAR_SIZE, true));
        } catch (Exception e) {
            Log.w(TAG, "Failed to load the avatar: " + e.getMessage());
            return null;
        }
    }

    private static Bitmap getCircleBitmap(Bitmap bitmap) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        Bitmap output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        final Paint paint = new Paint();
        final Rect rect = new Rect(0, 0, width, height);
        paint.setAntiAlias(true);
        canvas.drawARGB(0, 0, 0, 0);
        paint.setColor(0xff424242);
        canvas.drawCircle(width / 2.0f, height / 2.0f, Math.min(width, height) / 2.0f, paint);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        canvas.drawBitmap(bitmap, rect, rect, paint);
        return output;
    }
}
