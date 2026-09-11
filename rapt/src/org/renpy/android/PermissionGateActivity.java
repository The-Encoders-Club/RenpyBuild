package org.renpy.android;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.util.Log;

import java.io.File;

/**
 * PermissionGateActivity
 *
 * Pre-launch gateway activity (LAUNCHER) that guarantees full access to external
 * storage and notifications before the Ren'Py engine (PythonSDLActivity) initializes.
 *
 * Supports Android 6 (API 23) through Android 16 (API 36+).
 * Triggers native system dialogs directly without custom interstitial popups.
 */
public class PermissionGateActivity extends Activity {

    private static final String TAG = "PermissionGate";
    private static final int REQUEST_CODE_MANAGE_STORAGE = 1001;
    private static final int REQUEST_CODE_LEGACY_PERMISSIONS = 1002;
    private static final int REQUEST_CODE_POST_NOTIFICATIONS = 1003;

    private boolean isRequestingStorage = false;
    private ResourceManager resourceManager;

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

        checkAndRequestPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Returning from Android 11+ system settings (MANAGE_EXTERNAL_STORAGE)
        if (isRequestingStorage) {
            isRequestingStorage = false;
            if (hasStoragePermission()) {
                checkNotificationPermissionAndProceed();
            } else {
                // If user returns without granting permission, do not kill the app abruptly.
                // Re-prompt so the user can grant permission without crashing.
                requestStoragePermission();
            }
        }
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
     * Initiates the sequential permission check flow.
     */
    private void checkAndRequestPermissions() {
        if (hasStoragePermission()) {
            checkNotificationPermissionAndProceed();
        } else {
            requestStoragePermission();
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
            } else {
                exitApp();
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
