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
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.NinePatchDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.UnderlineSpan;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/**
 * PermissionGateActivity
 *
 * Pre-launch gateway activity (LAUNCHER) that requests mandatory external storage
 * and notification permissions, and installs the files of the original game from the
 * official DDLC zip the user provides, before the Ren'Py engine (PythonSDLActivity)
 * initializes. The app doesn't carry any of those files.
 *
 * Features:
 * - 100% solid pure black background (#000000) on window, root layout, and system bars.
 * - Consecutive permission workflow on "Aceptar": requests notifications immediately followed by storage.
 * - Screens: disclaimer, permissions, choose the DDLC zip, copy and restart (see {@link InstallerDDLC}).
 * - Dialogue textbox (mod_assets/panels/textbox.png) with fixed non-shifting layout and typewriter effect.
 * - Authentic mod buttons (mod_assets/buttons/hkb_idle_background.png and hkb_hover_background.png).
 * - Reliable audio engine for hover (button_hover_day.ogg) and click (button_click_day.ogg).
 */
public class PermissionGateActivity extends Activity {

    private static final String TAG = "PermissionGate";
    private static final int REQUEST_CODE_MANAGE_STORAGE = 1001;
    private static final int REQUEST_CODE_LEGACY_PERMISSIONS = 1002;
    private static final int REQUEST_CODE_POST_NOTIFICATIONS = 1003;
    private static final int REQUEST_CODE_DDLC_ZIP = 1004;

    // Where the user gets the official game, which this app doesn't carry
    private static final String DDLC_URL = "http://ddlc.moe";
    // Time the "installation complete" message stays before the app restarts
    private static final long RESTART_DELAY_MS = 2000;

    // Mod asset paths
    private static final String ASSET_TEXTBOX_MOD = "x-game/x-mod_assets/x-panels/x-textbox.png";
    private static final String ASSET_TEXTBOX_FALLBACK = "x-game/x-gui/x-textbox.png";
    private static final String ASSET_CHOICE_IDLE = "x-game/x-mod_assets/x-buttons/x-hkb_idle_background.png";
    private static final String ASSET_CHOICE_HOVER = "x-game/x-mod_assets/x-buttons/x-hkb_hover_background.png";
    // The font of the Spanish translation has more glyphs than the original one
    private static final String ASSET_FONT = "x-game/x-tl/x-spanish/x-mod_assets/x-fonts/x-natsuki.ttf";
    private static final String ASSET_SFX_HOVER = "x-game/x-mod_assets/x-buttons/x-sounds/x-button_hover_day.ogg";
    private static final String ASSET_SFX_CONFIRM = "x-game/x-mod_assets/x-buttons/x-sounds/x-button_click_day.ogg";

    // Text colors matching DDLC / Just Natsuki
    private static final int COLOR_CHOICE_IDLE = Color.parseColor("#e2d1d1");
    private static final int COLOR_CHOICE_HOVER = Color.parseColor("#FF8ED0");
    private static final int COLOR_TEXTBOX_TEXT = Color.parseColor("#ffffff");

    private boolean isRequestingStorage = false;
    private ResourceManager resourceManager;

    private SoundPool soundPool;
    private int soundHoverId = -1;
    private int soundConfirmId = -1;
    private File hoverSoundCacheFile = null;
    private File confirmSoundCacheFile = null;

    private Drawable drawableChoiceIdle;
    private Drawable drawableChoiceHover;
    private Typeface natsukiTypeface;

    private Handler typewriterHandler;
    private Runnable typewriterRunnable;
    private int typewriterIndex = 0;
    private String fullDialogueText = "";
    private TextView dialogueTextView;

    private boolean isSpanish = false;
    private float gateScale = 1.0f;
    private LinearLayout buttonContainer;

    // The screen being shown: its pages of dialogue and the buttons of the last one
    private String[] pages = new String[0];
    private int pageIndex = 0;
    private Choice[] pageChoices = new Choice[0];
    // Text of the link that opens the browser (inside the pages), if any
    private String pageLink = null;
    private int linkStart = -1;
    private int linkEnd = -1;
    // Runs once the current page is completely written
    private Runnable afterTyping = null;

    private boolean installing = false;
    private boolean pickerOpen = false;
    // The message over the file chooser of the system
    private Toast pickerHint;

    /** A button of a screen. */
    private static final class Choice {
        final String text;
        final Runnable action;

        Choice(String text, Runnable action) {
            this.text = text;
            this.action = action;
        }
    }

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

        // Force 100% solid pure black background on window
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            getWindow().setStatusBarColor(Color.BLACK);
            getWindow().setNavigationBarColor(Color.BLACK);
        }

        // Hide navigation and status bars for full immersive feeling
        hideSystemUI();

        // If the permission is already granted and the files of DDLC are installed, there is
        // nothing to ask: proceed immediately without displaying the gate
        if (hasStoragePermission() && isDdlcReady()) {
            createExternalStorageDirectories();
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
                proceedAfterPermissions();
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopPickerHint();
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

            soundHoverId = loadSoundReliably(ASSET_SFX_HOVER, true);
            soundConfirmId = loadSoundReliably(ASSET_SFX_CONFIRM, false);
        } catch (Exception e) {
            Log.w(TAG, "Failed to initialize SoundPool", e);
        }
    }

    /**
     * Loads sound into SoundPool reliably, caching compressed APK streams to disk when needed.
     */
    private int loadSoundReliably(String assetPath, boolean isHover) {
        if (soundPool == null) return -1;
        // First try standard AssetFileDescriptor
        try {
            AssetFileDescriptor afd = getAssets().openFd(assetPath);
            return soundPool.load(afd, 1);
        } catch (Exception e1) {
            // Fallback for compressed assets in APK: copy to cache directory
            try (InputStream is = getAssets().open(assetPath)) {
                File cacheFile = new File(getCacheDir(), "sfx_" + (isHover ? "hover.ogg" : "click.ogg"));
                try (FileOutputStream fos = new FileOutputStream(cacheFile)) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = is.read(buffer)) != -1) {
                        fos.write(buffer, 0, read);
                    }
                    fos.flush();
                }
                if (isHover) {
                    hoverSoundCacheFile = cacheFile;
                } else {
                    confirmSoundCacheFile = cacheFile;
                }
                return soundPool.load(cacheFile.getAbsolutePath(), 1);
            } catch (Exception e2) {
                Log.w(TAG, "Failed to load sound asset: " + assetPath, e2);
            }
        }
        return -1;
    }

    private void playSfx(int soundId, boolean isHover) {
        if (soundPool != null && soundId != -1) {
            int streamId = soundPool.play(soundId, 1.0f, 1.0f, 1, 0, 1.0f);
            if (streamId != 0) {
                return;
            }
        }
        // Fallback MediaPlayer playback if SoundPool stream was not ready
        File cacheFile = isHover ? hoverSoundCacheFile : confirmSoundCacheFile;
        if (cacheFile != null && cacheFile.exists()) {
            try {
                MediaPlayer mp = new MediaPlayer();
                mp.setDataSource(cacheFile.getAbsolutePath());
                mp.prepare();
                mp.setOnCompletionListener(MediaPlayer::release);
                mp.start();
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
        float scaleFactor = (float) dm.heightPixels / 720.0f;

        // Load custom Natsuki typeface if present
        try {
            natsukiTypeface = Typeface.createFromAsset(getAssets(), ASSET_FONT);
        } catch (Exception e) {
            Log.w(TAG, "Could not load natsuki.ttf from assets, using default sans-serif", e);
            natsukiTypeface = Typeface.SANS_SERIF;
        }

        drawableChoiceIdle = loadAssetDrawable(ASSET_CHOICE_IDLE);
        drawableChoiceHover = loadAssetDrawable(ASSET_CHOICE_HOVER);

        // Root container: fullscreen canvas with pure solid black background
        FrameLayout rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.BLACK);
        rootLayout.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        isSpanish = Locale.getDefault().getLanguage().equalsIgnoreCase("es");
        gateScale = scaleFactor;

        // 1. BUTTON CONTAINER (Lowered vertically for better visual balance)
        buttonContainer = new LinearLayout(this);
        buttonContainer.setOrientation(LinearLayout.VERTICAL);
        buttonContainer.setGravity(Gravity.CENTER_HORIZONTAL);

        FrameLayout.LayoutParams buttonParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
        );
        buttonParams.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
        // Position buttons lower down (~28% from top, matching Ren'Py choice layout)
        buttonParams.topMargin = (int) (180 * scaleFactor);
        buttonContainer.setLayoutParams(buttonParams);

        // The buttons of each screen are added by showPage()
        rootLayout.addView(buttonContainer);

        // 2. BOTTOM TEXTBOX CONTAINER (Strictly fixed width & height to prevent shifting)
        int tbWidth = (int) (816 * scaleFactor);
        int tbHeight = (int) (146 * scaleFactor);

        FrameLayout textboxContainer = new FrameLayout(this);
        FrameLayout.LayoutParams tbContainerParams = new FrameLayout.LayoutParams(tbWidth, tbHeight);
        tbContainerParams.gravity = Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM;
        tbContainerParams.bottomMargin = (int) (10 * scaleFactor);
        textboxContainer.setLayoutParams(tbContainerParams);

        // Textbox background image (from mod assets)
        ImageView textboxBg = new ImageView(this);
        Drawable tbDrawable = loadAssetDrawable(ASSET_TEXTBOX_MOD);
        if (tbDrawable == null) {
            tbDrawable = loadAssetDrawable(ASSET_TEXTBOX_FALLBACK);
        }
        if (tbDrawable != null) {
            textboxBg.setImageDrawable(tbDrawable);
            textboxBg.setScaleType(ImageView.ScaleType.FIT_XY);
        }
        textboxBg.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));
        textboxContainer.addView(textboxBg);

        // Dialogue text inside textbox
        dialogueTextView = new TextView(this);
        if (natsukiTypeface != null) {
            dialogueTextView.setTypeface(natsukiTypeface);
        }
        dialogueTextView.setTextColor(COLOR_TEXTBOX_TEXT);
        // Say text size matching native Ren'Py 22-23sp scaled
        dialogueTextView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22.0f * scaleFactor);
        dialogueTextView.setLineSpacing(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 3, dm), 1.0f);
        dialogueTextView.setShadowLayer(3.0f, 1.0f, 1.0f, Color.parseColor("#000000"));
        dialogueTextView.setGravity(Gravity.TOP | Gravity.START);
        dialogueTextView.setMaxLines(4);

        // Inner margins for the dialogue text inside the 816x146 box
        FrameLayout.LayoutParams tvParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        );
        tvParams.leftMargin = (int) (38 * scaleFactor);
        tvParams.rightMargin = (int) (38 * scaleFactor);
        tvParams.topMargin = (int) (18 * scaleFactor);
        tvParams.bottomMargin = (int) (14 * scaleFactor);
        dialogueTextView.setLayoutParams(tvParams);

        textboxContainer.addView(dialogueTextView);
        rootLayout.addView(textboxContainer);

        // A tap outside the buttons finishes the text, goes to the next page or opens the link
        rootLayout.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                onScreenTap(event.getRawX(), event.getRawY());
            }
            return true;
        });

        setContentView(rootLayout);

        // 3. DIALOGUE TEXT: the screens of the gate (see the "Screens" section below)
        showInitialScreen();
    }

    private View createChoiceButton(String text, Runnable onClick) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float scaleFactor = (float) dm.heightPixels / 720.0f;

        TextView button = new TextView(this);
        button.setText(text);
        if (natsukiTypeface != null) {
            button.setTypeface(natsukiTypeface);
        }
        button.setTextColor(COLOR_CHOICE_IDLE);
        button.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18.0f * scaleFactor);
        button.setGravity(Gravity.CENTER);

        if (drawableChoiceIdle != null) {
            button.setBackground(drawableChoiceIdle.getConstantState().newDrawable());
        }

        int btnWidth = (int) (400 * scaleFactor);
        int btnHeight = (int) (42 * scaleFactor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(btnWidth, btnHeight);
        button.setLayoutParams(lp);

        button.setOnTouchListener((v, event) -> {
            float x = event.getX();
            float y = event.getY();
            boolean isInside = (x >= 0 && x <= v.getWidth() && y >= 0 && y <= v.getHeight());

            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    playSfx(soundHoverId, true);
                    if (drawableChoiceHover != null) {
                        button.setBackground(drawableChoiceHover.getConstantState().newDrawable());
                    }
                    button.setTextColor(COLOR_CHOICE_HOVER);
                    break;

                case MotionEvent.ACTION_MOVE:
                    if (isInside) {
                        if (drawableChoiceHover != null) {
                            button.setBackground(drawableChoiceHover.getConstantState().newDrawable());
                        }
                        button.setTextColor(COLOR_CHOICE_HOVER);
                    } else {
                        if (drawableChoiceIdle != null) {
                            button.setBackground(drawableChoiceIdle.getConstantState().newDrawable());
                        }
                        button.setTextColor(COLOR_CHOICE_IDLE);
                    }
                    break;

                case MotionEvent.ACTION_UP:
                    if (drawableChoiceIdle != null) {
                        button.setBackground(drawableChoiceIdle.getConstantState().newDrawable());
                    }
                    button.setTextColor(COLOR_CHOICE_IDLE);
                    if (isInside) {
                        v.performClick();
                        if (onClick != null) {
                            onClick.run();
                        }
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
        if (typewriterHandler == null) {
            typewriterHandler = new Handler(Looper.getMainLooper());
        }
        // A previous page may still be writing
        if (typewriterRunnable != null) {
            typewriterHandler.removeCallbacks(typewriterRunnable);
        }
        typewriterIndex = 0;
        setDialogueText("");

        // Approximately 35 characters per second (~28ms per character)
        final long delayMillis = 28;

        typewriterRunnable = new Runnable() {
            @Override
            public void run() {
                if (typewriterIndex < fullDialogueText.length()) {
                    typewriterIndex++;
                    setDialogueText(fullDialogueText.substring(0, typewriterIndex));
                    typewriterHandler.postDelayed(this, delayMillis);
                } else {
                    runAfterTyping();
                }
            }
        };

        typewriterHandler.postDelayed(typewriterRunnable, 100);
    }

    /** Shows the text of the dialogue, with the link (if the page has one) underlined. */
    private void setDialogueText(String text) {
        SpannableString spannable = new SpannableString(text);
        int end = Math.min(linkEnd, text.length());
        if (linkStart >= 0 && end > linkStart) {
            spannable.setSpan(new UnderlineSpan(), linkStart, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        dialogueTextView.setText(spannable);
    }

    private boolean isTypingComplete() {
        return typewriterIndex >= fullDialogueText.length();
    }

    private void runAfterTyping() {
        Runnable action = afterTyping;
        afterTyping = null;
        if (action != null) {
            action.run();
        }
    }

    private void onScreenTap(float rawX, float rawY) {
        if (!isTypingComplete()) {
            typewriterHandler.removeCallbacks(typewriterRunnable);
            typewriterIndex = fullDialogueText.length();
            setDialogueText(fullDialogueText);
            runAfterTyping();
        } else if (!tryOpenLink(rawX, rawY) && pageIndex < pages.length - 1) {
            pageIndex++;
            showPage();
        }
    }

    /**
     * Opens the browser if the tap was on the link of the page.
     * The root view takes the touches, so the TextView can't handle the link by itself.
     */
    private boolean tryOpenLink(float rawX, float rawY) {
        if (linkStart < 0 || pageLink == null) {
            return false;
        }
        Layout layout = dialogueTextView.getLayout();
        if (layout == null) {
            return false;
        }

        int[] loc = new int[2];
        dialogueTextView.getLocationOnScreen(loc);
        float x = rawX - loc[0] - dialogueTextView.getTotalPaddingLeft();
        float y = rawY - loc[1] - dialogueTextView.getTotalPaddingTop();
        if (x < 0 || y < 0) {
            return false;
        }

        int line = layout.getLineForVertical((int) y);
        if (y > layout.getLineBottom(line) + 8 * gateScale || x > layout.getLineRight(line) + 16 * gateScale) {
            return false;
        }
        int offset = layout.getOffsetForHorizontal(line, x);
        if (offset < linkStart - 1 || offset > linkEnd) {
            return false;
        }

        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(pageLink)));
        } catch (Exception e) {
            Log.w(TAG, "Could not open " + pageLink, e);
        }
        return true;
    }

    private boolean hasStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        } else {
            int writePerm = checkCallingOrSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            int readPerm = checkCallingOrSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE);
            return (writePerm == PackageManager.PERMISSION_GRANTED) &&
                   (readPerm == PackageManager.PERMISSION_GRANTED);
        }
    }

    private boolean needsNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return checkCallingOrSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED;
        }
        return false;
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(new String[]{
                    Manifest.permission.POST_NOTIFICATIONS
            }, REQUEST_CODE_POST_NOTIFICATIONS);
        }
    }

    private void checkNotificationPermissionAndProceed() {
        if (needsNotificationPermission()) {
            requestNotificationPermission();
        } else {
            proceedAfterPermissions();
        }
    }

    /**
     * Executes consecutive permission requests when the user taps "Aceptar".
     * Notification permission is requested first (if needed on Android 13+),
     * and as soon as it completes, storage permission is immediately requested.
     */
    private void onAcceptClicked() {
        if (needsNotificationPermission()) {
            requestNotificationPermission();
        } else {
            requestStoragePermission();
        }
    }

    private void requestStoragePermission() {
        if (hasStoragePermission()) {
            createExternalStorageDirectories();
            checkNotificationPermissionAndProceed();
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                isRequestingStorage = true;
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, REQUEST_CODE_MANAGE_STORAGE);
            } catch (Exception e) {
                Intent fallback = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                startActivityForResult(fallback, REQUEST_CODE_MANAGE_STORAGE);
            }
        } else {
            requestPermissions(new String[]{
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    Manifest.permission.READ_EXTERNAL_STORAGE
            }, REQUEST_CODE_LEGACY_PERMISSIONS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == REQUEST_CODE_POST_NOTIFICATIONS) {
            // Notification response received, immediately proceed to storage permission
            if (!hasStoragePermission()) {
                requestStoragePermission();
            } else {
                proceedAfterPermissions();
            }
        } else if (requestCode == REQUEST_CODE_LEGACY_PERMISSIONS) {
            boolean allGranted = true;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }
            if (allGranted) {
                proceedAfterPermissions();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CODE_MANAGE_STORAGE) {
            if (hasStoragePermission()) {
                // Handled here, so onResume() doesn't do it a second time
                isRequestingStorage = false;
                proceedAfterPermissions();
            }
        } else if (requestCode == REQUEST_CODE_DDLC_ZIP) {
            pickerOpen = false;
            stopPickerHint();
            Uri zip = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
            if (zip != null) {
                startInstall(zip);
            } else {
                // Cancelled: offer the same choice again
                showPickerScreen(false);
            }
        }
    }

    // ------------------------------------------------------------------------------------
    // Screens: disclaimer -> permissions -> choose the DDLC zip -> copy -> restart
    // ------------------------------------------------------------------------------------

    private String t(String spanish, String english) {
        return isSpanish ? spanish : english;
    }

    /** Private folder of the app that holds the original files (kept when the app is updated). */
    private File internalGameDir() {
        return new File(getFilesDir(), "game");
    }

    private File publicGameDir() {
        return new File(new File(Environment.getExternalStorageDirectory(), getAppName()), "game");
    }

    /**
     * True when the four files of the original game are installed. The ones that someone
     * put by hand in the public game folder count too.
     */
    private boolean isDdlcReady() {
        if (InstallerDDLC.isInstalled(internalGameDir())) {
            return true;
        }
        return hasStoragePermission() && InstallerDDLC.hasFiles(publicGameDir());
    }

    /** Once the permissions are granted: ask for the game files if they are missing, or start. */
    private void proceedAfterPermissions() {
        createExternalStorageDirectories();
        if (isDdlcReady()) {
            launchPythonSDLActivity();
        } else {
            showPickerScreen(true);
        }
    }

    private void showInitialScreen() {
        if (!isDdlcReady()) {
            showDisclaimerScreen();
        } else {
            // The game files are there, only the permission is missing
            showPermissionsScreen();
        }
    }

    /** Message 1: disclaimer and where to get the game. */
    private void showDisclaimerScreen() {
        showDialogue(new String[] {
                t("Just Natsuki es una modificaci\u00f3n de fans para Doki Doki Literature Club y no est\u00e1 afiliada con Team Salvato.",
                        "Just Natsuki is a fan-made mod for Doki Doki Literature Club and is not affiliated with Team Salvato."),
                t("Este port para Android est\u00e1 pensado para jugarse \u00fanicamente tras haber completado el juego oficial, ya que contiene spoilers importantes.",
                        "This Android port is meant to be played only after completing the original game, since it contains major spoilers for it."),
                t("Siguiendo las directrices de propiedad intelectual de Team Salvato, esta aplicaci\u00f3n no incluye archivos del juego base ni los descarga por ti.",
                        "Following Team Salvato's IP guidelines, this app does not include the files of the base game, nor does it download them for you."),
                t("Para continuar debes aportar el zip de tu propia copia oficial, que puedes obtener gratis en: " + DDLC_URL,
                        "To continue, you must provide the zip of your own official copy, which you can get for free at: " + DDLC_URL)
        }, DDLC_URL,
                new Choice(t("Ya tengo DDLC", "I already have DDLC"), () -> {
                    // The storage permission goes first, as the files are copied right after
                    if (hasStoragePermission()) {
                        proceedAfterPermissions();
                    } else {
                        showPermissionsScreen();
                    }
                }),
                new Choice(t("Salir", "Exit"), this::exitApp));
    }

    /** Message 2: why the storage permission is needed. */
    private void showPermissionsScreen() {
        showDialogue(new String[] {
                t("Just Natsuki requiere permisos de almacenamiento para gestionar tus partidas, submods y regalos en la memoria externa. Sin este permiso, la aplicaci\u00f3n no puede iniciar.",
                        "Just Natsuki requires storage permissions to manage your save data, submods, and gifts in external storage. Without this permission, the application cannot start.")
        }, null,
                // Accept triggers consecutive actions: notifications first if needed, then storage
                new Choice(t("Aceptar", "Accept"), this::onAcceptClicked),
                new Choice(t("Denegar", "Deny"), this::exitApp));
    }

    /**
     * Asks for the DDLC zip. While the file chooser of the system is open the dialogue stays
     * empty. If the user cancels it, the buttons let them try again.
     */
    private void showPickerScreen(boolean openAutomatically) {
        if (installing || pickerOpen) {
            return;
        }

        if (openAutomatically) {
            showDialogue(new String[] { "" }, null);
            launchZipPicker();
            return;
        }

        showDialogue(new String[] {
                t("Para continuar necesitas el zip oficial de DDLC (ddlc-win.zip o ddlc-mac.zip).",
                        "To continue you need the official DDLC zip (ddlc-win.zip or ddlc-mac.zip).")
        }, null,
                new Choice(t("Elegir archivo", "Choose file"), this::launchZipPicker),
                new Choice(t("Salir", "Exit"), this::exitApp));
    }

    private String pickerMessage() {
        return t("Seleccione ddlc-win.zip o ddlc-mac.zip por favor.",
                "Please select ddlc-win.zip or ddlc-mac.zip.");
    }

    private void startPickerHint() {
        stopPickerHint();
        pickerHint = Toast.makeText(this, pickerMessage(), Toast.LENGTH_LONG);
        pickerHint.show();
    }

    private void stopPickerHint() {
        if (pickerHint != null) {
            pickerHint.cancel();
            pickerHint = null;
        }
    }

    private void launchZipPicker() {
        if (installing || pickerOpen || isFinishing()) {
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            // Some file managers don't call a zip application/zip, and would grey it out
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
                    "application/zip",
                    "application/x-zip-compressed",
                    "application/octet-stream"
            });

            Intent chooser = Intent.createChooser(intent, pickerMessage());
            pickerOpen = true;
            startPickerHint();
            startActivityForResult(chooser, REQUEST_CODE_DDLC_ZIP);
        } catch (Exception e) {
            pickerOpen = false;
            stopPickerHint();
            Log.w(TAG, "Could not open the file chooser", e);
            showPickerScreen(false);
        }
    }

    /** Copies the game files out of the zip in a thread, as it takes a few seconds. */
    private void startInstall(final Uri zip) {
        installing = true;
        showDialogue(new String[] {
                t("Estamos empaquetando todo, espere unos momentos por favor...",
                        "We are packing everything, please wait a moment...")
        }, null);

        final File gameDir = internalGameDir();
        new Thread(() -> {
            // The installer may open the zip more than once
            InstallerDDLC.Source source = () -> {
                InputStream in = getContentResolver().openInputStream(zip);
                if (in == null) {
                    throw new IOException("Can't open " + zip);
                }
                return in;
            };

            InstallerDDLC.Result result = InstallerDDLC.install(source, gameDir, null);
            if (InstallerDDLC.lastError != null) {
                Log.w(TAG, "DDLC install: " + result + ": " + InstallerDDLC.lastError);
            }
            runOnUiThread(() -> onInstallFinished(result));
        }, "ddlc-install").start();
    }

    private void onInstallFinished(InstallerDDLC.Result result) {
        installing = false;
        if (isFinishing()) {
            return;
        }

        switch (result) {
            case OK:
                showDialogue(new String[] { t("Instalaci\u00f3n completa.", "Installation complete.") }, null);
                // The game doesn't start in this run: the app restarts in a new process, and
                // the next run finds everything installed and starts the game
                afterTyping = () -> typewriterHandler.postDelayed(
                        () -> RestartActivity.restart(this), RESTART_DELAY_MS);
                break;
            case NO_SPACE:
                showRetryScreen(t("No hay espacio suficiente en el almacenamiento. Libera unos 250 MB y vuelve a intentarlo.",
                        "There is not enough storage space. Free about 250 MB and try again."));
                break;
            case WRITE_FAILED:
                showRetryScreen(t("No se pudieron guardar los archivos del juego. Reinicia tu dispositivo y vuelve a intentarlo.",
                        "The game files could not be saved. Restart your device and try again."));
                break;
            case UNREADABLE:
                showRetryScreen(t("No se pudo leer ese archivo. Si est\u00e1 en la nube, desc\u00e1rgalo primero a tu dispositivo.",
                        "That file could not be read. If it is in the cloud, download it to your device first."));
                break;
            default:
                showRetryScreen(t("Ese archivo no es un zip oficial de DDLC, o fue modificado. Desc\u00e1rgalo de nuevo desde: " + DDLC_URL,
                        "That file is not an official DDLC zip, or it was changed. Download it again from: " + DDLC_URL));
                break;
        }
    }

    private void showRetryScreen(String message) {
        showDialogue(new String[] { message }, DDLC_URL,
                new Choice(t("Elegir otro archivo", "Choose another file"), this::launchZipPicker),
                new Choice(t("Salir", "Exit"), this::exitApp));
    }

    /**
     * Shows a screen: pages of dialogue (a tap goes to the next one) and, on the last one,
     * the buttons.
     * @param link text inside the pages that opens the browser when tapped, or null
     */
    private void showDialogue(String[] newPages, String link, Choice... choices) {
        pages = newPages;
        pageIndex = 0;
        pageChoices = choices;
        pageLink = link;
        showPage();
    }

    private void showPage() {
        fullDialogueText = pages[pageIndex];
        afterTyping = null;

        linkStart = -1;
        linkEnd = -1;
        if (pageLink != null) {
            linkStart = fullDialogueText.indexOf(pageLink);
            if (linkStart >= 0) {
                linkEnd = linkStart + pageLink.length();
            }
        }

        buttonContainer.removeAllViews();
        if (pageIndex == pages.length - 1) {
            addChoiceButtons(pageChoices);
        }

        startTypewriterEffect();
    }

    private void addChoiceButtons(Choice[] choices) {
        for (int i = 0; i < choices.length; i++) {
            final Choice choice = choices[i];
            View button = createChoiceButton(choice.text, () -> {
                playSfx(soundConfirmId, false);
                choice.action.run();
            });
            if (i < choices.length - 1) {
                // Vertical spacing between buttons (14dp scaled)
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) button.getLayoutParams();
                lp.bottomMargin = (int) (14 * gateScale);
                button.setLayoutParams(lp);
            }
            buttonContainer.addView(button);
        }
    }

    private void createExternalStorageDirectories() {
        try {
            File extDir = Environment.getExternalStorageDirectory();
            String appDirName = getAppName();

            String[] dirsToCreate = new String[] {
                    "",
                    "characters",
                    "custom_music",
                    "custom_outfits",
                    "custom_wearables",
                    "log",

                    "game",
                    "game/saves",
                    "game/submods",
                    "game/python-packages",
                    "game/mod_assets",
                    "game/mod_assets/backgrounds",
                    "game/mod_assets/deco",
                    "game/mod_assets/games",
                    "game/mod_assets/props",

                    "game/mod_assets/natsuki",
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

            File basePublic = new File(extDir, appDirName);
            for (String sub : dirsToCreate) {
                File dir = new File(basePublic, sub);
                if (!dir.isDirectory() && !dir.mkdirs()) {
                    Log.w(TAG, "Could not create " + dir);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not create external directories", e);
        }
    }

    private void launchPythonSDLActivity() {
        try {
            Intent intent = new Intent(this, PythonSDLActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            finish();
        } catch (Exception e) {
            Log.e(TAG, "Failed to launch PythonSDLActivity", e);
        }
    }

    private void exitApp() {
        finishAffinity();
        System.exit(0);
    }
}
