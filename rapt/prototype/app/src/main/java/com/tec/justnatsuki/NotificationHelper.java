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
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.Person;
import androidx.core.app.RemoteInput;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;

import java.io.File;
import java.util.Collections;
import java.util.Locale;

/**
 * NotificationHelper - builds and shows the notifications of Just Natsuki.
 *
 * Ren'Py calls it through JNI (activity.rpy and the notifications framework of the mod).
 * The ones that have to arrive with the game closed are scheduled by NotificationScheduler,
 * which comes back here to show them.
 */
public class NotificationHelper {

    private static final String TAG = "JN_NOTIF";

    // Every notification goes to one of these channels. The general one is the first that existed
    public static final String CHANNEL_ID_GENERAL = "jn_channel_general";
    public static final String CHANNEL_ID_INTERACTIVE = "jn_channel_interactive";
    public static final String CHANNEL_ID_EVENTS = "jn_channel_events";

    // A plain notification replaces the previous plain one, and the same for the ones with a Reply
    // button and the scheduled ones (the follow-up replaces the message it answers)
    public static final int NOTIFICATION_ID = 1001;
    public static final int NOTIFICATION_ID_INTERACTIVE = 777;

    // Job tag conventions, shared with the Python side of the framework. They pick the channel
    public static final String TAG_HOLIDAY_PREFIX = "jn_holiday_";
    public static final String TAG_ALARM_SUFFIX = "#alarm";

    // Shortcut that makes notifications use the conversation layout
    private static final String CONVERSATION_SHORTCUT_ID = "jn_natsuki";

    private static final String ACCENT_COLOR = "#ffbce0";
    private static final long[] VIBRATION_PATTERN = { 0, 250, 250, 250 };
    private static final long SHORTCUT_HIDE_DELAY_MS = 3000;
    private static final int AVATAR_SIZE = 256;

    // The only folder the avatars of the submods can be read from
    private static final String PUBLIC_DIRECTORY = "Just Natsuki";

    private static final String KEY_TEXT_REPLY = "KEY_TEXT_REPLY";
    private static final int REPLY_REQUEST_CODE = 103;
    private static final String DEFAULT_REPLY_LABEL = "Reply";
    private static final String DEFAULT_REPLY_HINT = "Write your reply...";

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
                NotificationChannel channel = nm.getNotificationChannel(CHANNEL_ID_GENERAL);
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
        return showImmediateNotification(context, title, body, null);
    }

    /**
     * Same as above, with the avatar of a submod.
     *
     * @param imagePath Absolute path of the avatar, inside the Just Natsuki folder. Null for the default one
     */
    public static boolean showImmediateNotification(Context context, String title, String body, String imagePath) {
        if (!canNotify(context)) return false;
        return show(context, new NotificationSpec(title, body, null, null, null, 0, imagePath), NOTIFICATION_ID);
    }

    /**
     * Shows a notification right away, with a Reply button.
     *
     * @param replyAction Reply button as "Label|Hint"
     * @param followups JSON array of messages sent after the player replies, or null
     * @param followupDelay Seconds between the reply and each follow-up
     * @param jobTag Tag the follow-ups are scheduled with (and can be cancelled with)
     * @param imagePath Absolute path of the avatar, or null for the default one
     * @return true if it was posted
     */
    public static boolean showImmediateInteractiveNotification(Context context, String title, String body,
            String replyAction, String followups, int followupDelay, String jobTag, String imagePath) {
        if (!canNotify(context)) return false;
        return show(
            context,
            new NotificationSpec(title, body, replyAction, jobTag, followups, followupDelay, imagePath),
            NOTIFICATION_ID_INTERACTIVE);
    }

    /**
     * Shows a notification that was scheduled. The system doesn't need the game to be open for this.
     */
    static boolean showScheduled(Context context, NotificationSpec spec) {
        return show(context, spec, NOTIFICATION_ID_INTERACTIVE);
    }

    private static boolean show(Context context, NotificationSpec spec, int notificationId) {
        try {
            NotificationManager nm = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;

            createChannels(context, nm);
            nm.notify(notificationId, buildNotification(context, spec));
            hideConversationShortcut(context);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Failed to show the notification: " + e.getMessage());
            return false;
        }
    }

    private static Notification buildNotification(Context context, NotificationSpec spec) {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, getChannelId(spec))
            .setSmallIcon(getSmallIconId(context))
            .setColor(Color.parseColor(ACCENT_COLOR))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(getCategory(spec))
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

        setConversation(context, builder, spec);

        if (spec.isInteractive()) {
            addReplyAction(context, builder, spec);
        }

        return builder.build();
    }

    /**
     * The message as a conversation: Natsuki sends it to the player.
     */
    private static void setConversation(Context context, NotificationCompat.Builder builder, NotificationSpec spec) {
        Bitmap avatar = getAvatar(context, spec.imagePath);

        // Sender (Natsuki)
        Person.Builder senderBuilder = new Person.Builder()
            .setKey(CONVERSATION_SHORTCUT_ID)
            .setName(spec.title)
            .setImportant(true);
        if (avatar != null) {
            senderBuilder.setIcon(IconCompat.createWithBitmap(avatar));
        }
        Person sender = senderBuilder.build();

        // Receiver (the player)
        Person player = new Person.Builder().setName("You").build();

        builder.setStyle(new NotificationCompat.MessagingStyle(player)
            .setGroupConversation(false)
            .addMessage(spec.message, System.currentTimeMillis(), sender));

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
                        .setShortLabel(spec.title)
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
    }

    /**
     * The Reply button. NotificationActionReceiver gets the reply and sends the follow-ups.
     */
    private static void addReplyAction(Context context, NotificationCompat.Builder builder, NotificationSpec spec) {
        String label = DEFAULT_REPLY_LABEL;
        String hint = DEFAULT_REPLY_HINT;

        // "Label|Hint", or just the hint
        if (spec.replyAction.contains("|")) {
            String[] parts = spec.replyAction.split("\\|");
            if (parts.length >= 2) {
                label = parts[0];
                hint = parts[1];
            }
        } else {
            hint = spec.replyAction;
        }

        Intent replyIntent = spec.putInto(new Intent(context, NotificationActionReceiver.class))
            .setAction(NotificationActionReceiver.ACTION_REPLY)
            .putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, NOTIFICATION_ID_INTERACTIVE);

        // Mutable, as the system adds the reply to it
        PendingIntent replyPending = PendingIntent.getBroadcast(
            context, REPLY_REQUEST_CODE, replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);

        RemoteInput remoteInput = new RemoteInput.Builder(KEY_TEXT_REPLY).setLabel(hint).build();

        builder.addAction(new NotificationCompat.Action.Builder(
                0, getStyledText(label, Color.parseColor(ACCENT_COLOR)), replyPending)
            .addRemoteInput(remoteInput)
            .build());

        builder.setLocalOnly(true);
        builder.setOnlyAlertOnce(true);
    }

    /**
     * Interactive and farewell notifications go to the interactive channel, the holiday ones to the events
     * channel, and the rest to the general one.
     */
    private static String getChannelId(NotificationSpec spec) {
        if (spec.isInteractive()) return CHANNEL_ID_INTERACTIVE;
        if (spec.jobTag != null && spec.jobTag.startsWith(TAG_HOLIDAY_PREFIX)) return CHANNEL_ID_EVENTS;
        if (isAlarm(spec)) return CHANNEL_ID_INTERACTIVE;
        return CHANNEL_ID_GENERAL;
    }

    /**
     * Alarms and notifications with a Reply button use the alarm category: some vendors (Xiaomi)
     * silence the others when they arrive in the background, on a locked screen.
     */
    private static String getCategory(NotificationSpec spec) {
        return spec.isInteractive() || isAlarm(spec)
            ? NotificationCompat.CATEGORY_ALARM
            : NotificationCompat.CATEGORY_MESSAGE;
    }

    private static boolean isAlarm(NotificationSpec spec) {
        return spec.jobTag != null && spec.jobTag.endsWith(TAG_ALARM_SUFFIX);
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

    private static void createChannels(Context context, NotificationManager nm) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;

        boolean isSpanish = Locale.getDefault().getLanguage().equals("es");

        createChannel(context, nm, CHANNEL_ID_GENERAL,
            isSpanish ? "Notificaciones Generales" : "General Notifications",
            isSpanish ? "Avisos de Natsuki mientras estás en otras apps."
                : "Natsuki's notices while you are on other apps.");

        createChannel(context, nm, CHANNEL_ID_INTERACTIVE,
            isSpanish ? "Acciones y Respuestas" : "Interactive Actions",
            isSpanish ? "Despedidas y avisos a los que puedes responder."
                : "Farewells and notices you can reply to.");

        createChannel(context, nm, CHANNEL_ID_EVENTS,
            isSpanish ? "Eventos y Festividades" : "Events & Holidays",
            isSpanish ? "Avisos sobre días festivos, cumpleaños y fechas importantes."
                : "Alerts about holidays, birthdays, and important dates.");
    }

    private static void createChannel(Context context, NotificationManager nm, String id, String name, String description) {
        NotificationChannel channel = new NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription(description);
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
    static int getSmallIconId(Context context) {
        int iconId = getResourceId(context, "ic_stat_notification", "drawable");
        if (iconId == 0) iconId = getResourceId(context, "ic_stat_smoll", "drawable");
        return iconId != 0 ? iconId : android.R.drawable.sym_def_app_icon;
    }

    private static int getResourceId(Context context, String name, String type) {
        return context.getResources().getIdentifier(name, type, context.getPackageName());
    }

    /**
     * The picture of the sender, cut as a circle: the one a submod asks for, or else the logo of the mod.
     */
    private static Bitmap getAvatar(Context context, String imagePath) {
        try {
            Bitmap picture = loadSubmodAvatar(imagePath);
            if (picture == null) picture = loadDefaultAvatar(context);
            if (picture == null) return null;

            return getCircleBitmap(toSquare(picture));
        } catch (Exception e) {
            Log.w(TAG, "Failed to load the avatar: " + e.getMessage());
            return null;
        }
    }

    private static Bitmap loadDefaultAvatar(Context context) {
        int logoId = getResourceId(context, "ic_stat_large", "drawable");
        return logoId == 0 ? null : BitmapFactory.decodeResource(context.getResources(), logoId);
    }

    /**
     * Reads the avatar of a submod. It only reads inside the Just Natsuki folder, and only an image
     * of a size that makes sense for a notification.
     *
     * @return the picture, or null if there isn't a valid one
     */
    private static Bitmap loadSubmodAvatar(String imagePath) throws java.io.IOException {
        if (NotificationSpec.isBlank(imagePath)) return null;

        File publicDirectory = new File(Environment.getExternalStorageDirectory(), PUBLIC_DIRECTORY).getCanonicalFile();
        File image = new File(imagePath).getCanonicalFile();

        // Canonical paths leave out "..", so a submod can't point outside. The storage ignores the case
        String root = publicDirectory.getPath().toLowerCase(Locale.ROOT) + File.separator;
        if (!image.getPath().toLowerCase(Locale.ROOT).startsWith(root) || !image.isFile() || !image.canRead()) {
            Log.w(TAG, "Avatar ignored: " + imagePath);
            return null;
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(image.getPath(), bounds);

        // A picture of thousands of pixels would take a lot of memory for an avatar of 256
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = getSampleSize(bounds.outWidth, bounds.outHeight);
        return BitmapFactory.decodeFile(image.getPath(), options);
    }

    private static int getSampleSize(int width, int height) {
        int sampleSize = 1;
        while (width / (sampleSize * 2) >= AVATAR_SIZE && height / (sampleSize * 2) >= AVATAR_SIZE) {
            sampleSize *= 2;
        }
        return sampleSize;
    }

    /**
     * The center of the picture, as a square of the size of the avatar.
     */
    private static Bitmap toSquare(Bitmap picture) {
        int side = Math.min(picture.getWidth(), picture.getHeight());
        Bitmap square = Bitmap.createBitmap(
            picture, (picture.getWidth() - side) / 2, (picture.getHeight() - side) / 2, side, side);
        return Bitmap.createScaledBitmap(square, AVATAR_SIZE, AVATAR_SIZE, true);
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

    private static CharSequence getStyledText(String text, int color) {
        SpannableString styled = new SpannableString(text);
        styled.setSpan(new ForegroundColorSpan(color), 0, styled.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        return styled;
    }
}
