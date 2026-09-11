package org.renpy.android;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.NinePatch;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.NinePatchDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.InputStream;
import java.util.Locale;

/**
 * PermissionGateActivity
 *
 * Pre-launch gateway activity (LAUNCHER) that requests mandatory external storage
 * and notification permissions before the Ren'Py engine (PythonSDLActivity) initializes.
 *
 * Features:
 * - Native fullscreen canvas without synthetic backgrounds.
 * - Dialogue textbox (textbox.png) with authentic typewriter text effect.
 * - DDLC/Just Natsuki styled choice buttons (choice_idle / choice_hover) with audio feedback.
 * - Fully localized UI strings (Spanish / English fallback).
 * - Safe fallback directory creation and robust Android 6 to 16 permission management.
 */
public class PermissionGateActivity extends Activity {

    private static final String TAG = "PermissionGate";
    private static final int REQUEST_CODE_MANAGE_STORAGE = 1001;
    private static final int REQUEST_CODE_LEGACY_PERMISSIONS = 1002;
    private static final int REQUEST_CODE_POST_NOTIFICATIONS = 1003;

    private static final String ASSET_TEXTBOX = "x-game/x-gui/x-textbox.png";
    private static final String ASSET_CHOICE_IDLE = "x-game/x-gui/x-button/x-choice_idle_background.png";
    private static final String ASSET_CHOICE_HOVER = "x-game/x-gui/x-button/x-choice_hover_background.png";
    private static final String ASSET_FONT = "x-game/x-mod_assets/x-fonts/x-natsuki.ttf";
    private static final String ASSET_SFX_HOVER = "x-game/x-mod_assets/x-sfx/x-select_hover.ogg";
    private static final String ASSET_SFX_CONFIRM = "x-game/x-mod_assets/x-sfx/x-select_confirm.ogg";

    // Text colors matching DDLC / Just Natsuki specifications
    private static final int COLOR_CHOICE_IDLE = Color.parseColor("#e2d1d1");
    private static final int COLOR_CHOICE_HOVER = Color.parseColor("#FF8ED0");
    private static final int COLOR_TEXTBOX_TEXT = Color.parseColor("#ffffff");

    private boolean isRequestingStorage = false;
    private ResourceManager resourceManager;

    private SoundPool soundPool;
    private int soundHoverId = -1;
    private int soundConfirmId = -1;

    private Drawable drawableChoiceIdle;
    private Drawable drawableChoiceHover;
    private Typeface natsukiTypeface;

    private Handler typewriterHandler;
    private Runnable typewriterRunnable;
    private int typewriterIndex = 0;
    private String fullDialogueText = "";
    private TextView dialogueTextView;

    private String getAppName() {
        if (resourceManager == null) {
            resourceManager = new ResourceManager(this);
        }
        String appName = resourceManager.getString("appName");
        if (appName == null || appName.isEmpty()) {
            appName = resourceManager.getString("app_name");
        }
        if (appName == null || appName.isEmpty()) {
            appName = "Just Natsuki";
        }
        return appName;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        resourceManager = new ResourceManager(this);

        // Keep screen on during permission gate
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // Hide navigation bars for full immersive feeling
        hideSystemUI();

        // If storage permission is already granted, proceed immediately without displaying the gate
        if (hasStoragePermission()) {
            checkNotificationPermissionAndProceed();
            return;
        }

        // Initialize audio engine and UI resources
        initAudio();
        buildPermissionGateUI();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUI();

        // Returning from Android 11+ system settings (MANAGE_EXTERNAL_STORAGE)
        if (isRequestingStorage) {
            isRequestingStorage = false;
            if (hasStoragePermission()) {
                checkNotificationPermissionAndProceed();
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (typewriterHandler != null && typewriterRunnable != null) {
            typewriterHandler.removeCallbacks(typewriterRunnable);
        }
        if (soundPool != null) {
            soundPool.release();
            soundPool = null;
        }
    }

    private void hideSystemUI() {
        try {
            View decorView = getWindow().getDecorView();
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            decorView.setSystemUiVisibility(flags);
        } catch (Exception ignored) {
        }
    }

    private void initAudio() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                soundPool = new SoundPool.Builder()
                        .setMaxStreams(4)
                        .setAudioAttributes(attrs)
                        .build();
            } else {
                soundPool = new SoundPool(4, AudioManager.STREAM_MUSIC, 0);
            }

            AssetManager am = getAssets();
            try {
                AssetFileDescriptor afdHover = am.openFd(ASSET_SFX_HOVER);
                soundHoverId = soundPool.load(afdHover, 1);
            } catch (Exception e) {
                Log.w(TAG, "Could not load hover SFX asset", e);
            }

            try {
                AssetFileDescriptor afdConfirm = am.openFd(ASSET_SFX_CONFIRM);
                soundConfirmId = soundPool.load(afdConfirm, 1);
            } catch (Exception e) {
                Log.w(TAG, "Could not load confirm SFX asset", e);
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to initialize SoundPool", e);
        }
    }

    private void playSfx(int soundId) {
        if (soundPool != null && soundId != -1) {
            try {
                soundPool.play(soundId, 1.0f, 1.0f, 1, 0, 1.0f);
            } catch (Exception ignored) {
            }
        }
    }

    private Drawable loadAssetDrawable(String assetPath) {
        try (InputStream is = getAssets().open(assetPath)) {
            Bitmap bitmap = BitmapFactory.decodeStream(is);
            if (bitmap != null) {
                byte[] chunk = bitmap.getNinePatchChunk();
                if (chunk != null && NinePatch.isNinePatchChunk(chunk)) {
                    return new NinePatchDrawable(getResources(), bitmap, chunk, null, null);
                }
                return new BitmapDrawable(getResources(), bitmap);
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not load asset bitmap: " + assetPath, e);
        }
        return null;
    }

    private void buildPermissionGateUI() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float scale = dm.density;

        // Load custom Natsuki typeface if present
        try {
            natsukiTypeface = Typeface.createFromAsset(getAssets(), ASSET_FONT);
        } catch (Exception e) {
            Log.w(TAG, "Could not load natsuki.ttf from assets, using default sans-serif", e);
            natsukiTypeface = Typeface.SANS_SERIF;
        }

        drawableChoiceIdle = loadAssetDrawable(ASSET_CHOICE_IDLE);
        drawableChoiceHover = loadAssetDrawable(ASSET_CHOICE_HOVER);

        // Root container: purely transparent/black canvas
        FrameLayout rootLayout = new FrameLayout(this);
        rootLayout.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        // 1. TOP BUTTON CONTAINER (Centered options: Accept / Deny)
        LinearLayout buttonContainer = new LinearLayout(this);
        buttonContainer.setOrientation(LinearLayout.VERTICAL);
        buttonContainer.setGravity(Gravity.CENTER_HORIZONTAL);

        FrameLayout.LayoutParams buttonParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
        );
        buttonParams.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
        buttonParams.topMargin = (int) (60 * scale);
        buttonContainer.setLayoutParams(buttonParams);

        boolean isSpanish = Locale.getDefault().getLanguage().equalsIgnoreCase("es");
        String acceptText = isSpanish ? "Aceptar" : "Accept";
        String denyText = isSpanish ? "Denegar" : "Deny";

        View acceptButton = createChoiceButton(acceptText, () -> {
            playSfx(soundConfirmId);
            requestStoragePermission();
        });

        View denyButton = createChoiceButton(denyText, () -> {
            playSfx(soundConfirmId);
            exitApp();
        });

        // Add spacing between buttons (14dp)
        LinearLayout.LayoutParams btnLayoutParam = (LinearLayout.LayoutParams) acceptButton.getLayoutParams();
        btnLayoutParam.bottomMargin = (int) (14 * scale);
        acceptButton.setLayoutParams(btnLayoutParam);

        buttonContainer.addView(acceptButton);
        buttonContainer.addView(denyButton);
        rootLayout.addView(buttonContainer);

        // 2. BOTTOM TEXTBOX CONTAINER
        FrameLayout textboxContainer = new FrameLayout(this);
        FrameLayout.LayoutParams tbContainerParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
        );
        tbContainerParams.gravity = Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM;
        tbContainerParams.bottomMargin = (int) (12 * scale);
        textboxContainer.setLayoutParams(tbContainerParams);

        // Background Image of the textbox
        ImageView textboxBg = new ImageView(this);
        Drawable tbDrawable = loadAssetDrawable(ASSET_TEXTBOX);
        if (tbDrawable != null) {
            textboxBg.setImageDrawable(tbDrawable);
            textboxBg.setScaleType(ImageView.ScaleType.FIT_CENTER);
            textboxBg.setAdjustViewBounds(true);
        }

        // Ren'Py default native width for the textbox is ~816px scaled
        int tbTargetWidth = (int) (816 * (dm.heightPixels / 720.0f));
        textboxBg.setLayoutParams(new FrameLayout.LayoutParams(tbTargetWidth, FrameLayout.LayoutParams.WRAP_CONTENT));
        textboxContainer.addView(textboxBg);

        // Dialogue text inside textbox
        dialogueTextView = new TextView(this);
        if (natsukiTypeface != null) {
            dialogueTextView.setTypeface(natsukiTypeface);
        }
        dialogueTextView.setTextColor(COLOR_TEXTBOX_TEXT);
        dialogueTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        dialogueTextView.setLineSpacing(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 4, getResources().getDisplayMetrics()), 1.0f);
        dialogueTextView.setShadowLayer(3.0f, 1.0f, 1.0f, Color.parseColor("#000000"));

        FrameLayout.LayoutParams tvParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
        );
        tvParams.leftMargin = (int) (36 * scale);
        tvParams.rightMargin = (int) (36 * scale);
        tvParams.topMargin = (int) (22 * scale);
        tvParams.bottomMargin = (int) (20 * scale);
        tvParams.gravity = Gravity.CENTER_VERTICAL;
        dialogueTextView.setLayoutParams(tvParams);

        textboxContainer.addView(dialogueTextView);
        rootLayout.addView(textboxContainer);

        setContentView(rootLayout);

        // 3. START TYPEWRITER ANIMATION
        if (isSpanish) {
            fullDialogueText = "Just Natsuki requiere permisos de almacenamiento para gestionar tus partidas, submods y regalos en la memoria externa. Sin este permiso, la aplicación no podrá iniciar. ¿Aceptas otorgar el acceso a los archivos?";
        } else {
            fullDialogueText = "Just Natsuki requires storage permissions to manage your save data, submods, and gifts in external storage. Without this permission, the application will not be able to start. Do you accept granting access to the files?";
        }

        startTypewriterEffect();
    }

    private View createChoiceButton(String text, Runnable onClick) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float scale = dm.density;

        TextView button = new TextView(this);
        button.setText(text);
        if (natsukiTypeface != null) {
            button.setTypeface(natsukiTypeface);
        }
        button.setTextColor(COLOR_CHOICE_IDLE);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        button.setGravity(Gravity.CENTER);

        if (drawableChoiceIdle != null) {
            button.setBackground(drawableChoiceIdle.getConstantState().newDrawable());
        }

        int btnWidth = (int) (420 * (dm.heightPixels / 720.0f));
        int btnHeight = (int) (44 * (dm.heightPixels / 720.0f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(btnWidth, btnHeight);
        button.setLayoutParams(lp);

        button.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    playSfx(soundHoverId);
                    if (drawableChoiceHover != null) {
                        button.setBackground(drawableChoiceHover.getConstantState().newDrawable());
                    }
                    button.setTextColor(COLOR_CHOICE_HOVER);
                    break;
                case MotionEvent.ACTION_UP:
                    if (drawableChoiceIdle != null) {
                        button.setBackground(drawableChoiceIdle.getConstantState().newDrawable());
                    }
                    button.setTextColor(COLOR_CHOICE_IDLE);
                    v.performClick();
                    if (onClick != null) {
                        onClick.run();
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    if (drawableChoiceIdle != null) {
                        button.setBackground(drawableChoiceIdle.getConstantState().newDrawable());
                    }
                    button.setTextColor(COLOR_CHOICE_IDLE);
                    break;
            }
            return true;
        });

        return button;
    }

    private void startTypewriterEffect() {
        typewriterHandler = new Handler(Looper.getMainLooper());
        typewriterIndex = 0;
        dialogueTextView.setText("");

        // Approximately 35 characters per second (~28ms per character)
        final long delayMillis = 28;

        typewriterRunnable = new Runnable() {
            @Override
            public void run() {
                if (typewriterIndex <= fullDialogueText.length()) {
                    dialogueTextView.setText(fullDialogueText.substring(0, typewriterIndex));
                    typewriterIndex++;
                    typewriterHandler.postDelayed(this, delayMillis);
                }
            }
        };

        typewriterHandler.post(typewriterRunnable);
    }

    /**
     * Checks whether storage permission has been granted based on Android version.
     */
    private boolean hasStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) { // Android 11+ (API 30+)
            return Environment.isExternalStorageManager();
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) { // Android 6 to 10 (API 23 to 29)
            return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
                   checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        } else {
            return true; // Android 5.x
        }
    }

    /**
     * Requests the appropriate storage permission according to the running Android version.
     */
    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) { // Android 11 to 16+
            try {
                isRequestingStorage = true;
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, REQUEST_CODE_MANAGE_STORAGE);
            } catch (Exception e) {
                Log.w(TAG, "Failed to open ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, using fallback generic intent", e);
                Intent fallback = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                startActivityForResult(fallback, REQUEST_CODE_MANAGE_STORAGE);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) { // Android 6 to 10
            requestPermissions(new String[]{
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
            }, REQUEST_CODE_LEGACY_PERMISSIONS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == REQUEST_CODE_LEGACY_PERMISSIONS) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                checkNotificationPermissionAndProceed();
            }
        } else if (requestCode == REQUEST_CODE_POST_NOTIFICATIONS) {
            // Notifications are optional and non-blocking; proceed regardless
            initStorageAndLaunch();
        }
    }

    /**
     * Checks and requests notification permission on Android 13+ (API 33+).
     */
    private void checkNotificationPermissionAndProceed() {
        if (Build.VERSION.SDK_INT >= 33) { // Android 13+
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQUEST_CODE_POST_NOTIFICATIONS);
                return;
            }
        }
        initStorageAndLaunch();
    }

    /**
     * Creates public directory layout and hands execution over to PythonSDLActivity.
     */
    private void initStorageAndLaunch() {
        String appName = getAppName();
        Log.i(TAG, "Permission granted. Initializing public storage layout for: " + appName);

        try {
            File basePublic = new File(Environment.getExternalStorageDirectory(), appName);

            // 1. Create .nomedia in mod root to prevent media scanner from indexing sprites
            if (basePublic.exists() || basePublic.mkdirs()) {
                File nomedia = new File(basePublic, ".nomedia");
                if (!nomedia.exists()) {
                    nomedia.createNewFile();
                }
            }

            // 2. Directory structure tailored for Just Natsuki
            String[] dirsToCreate = {
                // Root directories
                "characters",
                "custom_music",

                // Core game directories
                "game/saves",
                "game/Submods",
                "game/python-packages",

                // Decoration, backgrounds, and props
                "game/mod_assets/backgrounds",
                "game/mod_assets/deco",
                "game/mod_assets/props",

                // Natsuki spritepacks
                "game/mod_assets/natsuki/clothes",
                "game/mod_assets/natsuki/hair",
                "game/mod_assets/natsuki/accessory",
                "game/mod_assets/natsuki/headgear",
                "game/mod_assets/natsuki/eyewear",
                "game/mod_assets/natsuki/necklace",
                "game/mod_assets/natsuki/arms",
                "game/mod_assets/natsuki/face",
                "game/mod_assets/natsuki/facewear",
                "game/mod_assets/natsuki/sleeves",
                "game/mod_assets/natsuki/back",
                "game/mod_assets/natsuki/desk"
            };

            for (String dirPath : dirsToCreate) {
                File dir = new File(basePublic, dirPath);
                if (!dir.exists()) {
                    dir.mkdirs();
                }
            }

            Log.i(TAG, "Directories successfully initialized at: " + basePublic.getAbsolutePath());
        } catch (Exception e) {
            Log.e(TAG, "Non-fatal error while initializing public directories", e);
        }

        // 3. Launch Ren'Py core engine (PythonSDLActivity)
        Intent intent = new Intent(this, PythonSDLActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT);
        if (getIntent().getExtras() != null) {
            intent.putExtras(getIntent().getExtras());
        }

        startActivity(intent);
        overridePendingTransition(0, 0); // Seamless instant transition
        finish();
    }

    private void exitApp() {
        finishAffinity();
        System.exit(0);
    }
}
