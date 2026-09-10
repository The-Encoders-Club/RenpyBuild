package org.renpy.android;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.util.Log;

import java.io.File;
import java.io.IOException;

/**
 * PermissionGateActivity
 *
 * Actividad previa de enlace (LAUNCHER) que garantiza el acceso total al
 * almacenamiento externo y notificaciones antes de que el motor Ren'Py (PythonSDLActivity) se inicialice.
 *
 * Cubre desde Android 6 (API 23) hasta Android 16 (API 36+).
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

        checkAndRequestPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Al retornar de los ajustes de Android 11+ (MANAGE_EXTERNAL_STORAGE)
        if (isRequestingStorage) {
            isRequestingStorage = false;
            if (hasStoragePermission()) {
                checkNotificationPermissionAndProceed();
            } else {
                showPermissionDeniedDialog();
            }
        }
    }

    /**
     * Verifica si se tiene el permiso de almacenamiento según la versión de Android.
     */
    private boolean hasStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) { // Android 11+ (API 30+)
            return Environment.isExternalStorageManager();
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) { // Android 6 a 10 (API 23 a 29)
            return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
                   checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        } else {
            return true; // Android 5.x
        }
    }

    /**
     * Inicia la comprobación secuencial de permisos.
     */
    private void checkAndRequestPermissions() {
        if (hasStoragePermission()) {
            checkNotificationPermissionAndProceed();
        } else {
            showPermissionExplanationDialog();
        }
    }

    /**
     * Muestra el diálogo que explica la necesidad del permiso de almacenamiento.
     */
    private void showPermissionExplanationDialog() {
        String appName = getAppName();
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Permiso de Almacenamiento");
        builder.setMessage(appName + " requiere acceso al almacenamiento para:\n\n" +
                "• Cargar y guardar tus partidas de forma segura.\n" +
                "• Leer regalos y archivos de personajes (.nats/.gift).\n" +
                "• Permitir el uso de canciones personalizadas, spritepacks y submods.\n\n" +
                "Por favor, concede el permiso en la siguiente pantalla.");

        builder.setCancelable(false);
        builder.setPositiveButton("Continuar", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                requestStoragePermission();
            }
        });

        builder.setNegativeButton("Salir", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                exitApp();
            }
        });

        builder.create().show();
    }

    /**
     * Solicita el permiso de almacenamiento adecuado según la versión de Android.
     */
    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) { // Android 11 a 16+
            try {
                isRequestingStorage = true;
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, REQUEST_CODE_MANAGE_STORAGE);
            } catch (Exception e) {
                Log.w(TAG, "Fallo al abrir ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, usando intent generico", e);
                Intent fallback = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                startActivityForResult(fallback, REQUEST_CODE_MANAGE_STORAGE);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) { // Android 6 a 10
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
                showPermissionDeniedDialog();
            }
        } else if (requestCode == REQUEST_CODE_POST_NOTIFICATIONS) {
            // Concedidas o denegadas, las notificaciones no son bloqueantes; procedemos
            initStorageAndLaunch();
        }
    }

    /**
     * Comprueba y solicita permiso de notificaciones en Android 13+ (API 33+).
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
     * Diálogo mostrado si el usuario deniega el permiso de almacenamiento.
     */
    private void showPermissionDeniedDialog() {
        String appName = getAppName();
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Permiso No Concedido");
        builder.setMessage("Sin acceso al almacenamiento, " + appName + " no puede guardar tu progreso ni cargar contenido.\n\n" +
                "La aplicacion se cerrara.");

        builder.setCancelable(false);
        builder.setPositiveButton("Reintentar", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                requestStoragePermission();
            }
        });

        builder.setNegativeButton("Salir", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                exitApp();
            }
        });

        builder.create().show();
    }

    /**
     * Crea toda la estructura pública del juego y transfiere el control a PythonSDLActivity.
     */
    private void initStorageAndLaunch() {
        String appName = getAppName();
        Log.i(TAG, "Permiso concedido. Inicializando estructura publica para: " + appName);

        try {
            File basePublic = new File(Environment.getExternalStorageDirectory(), appName);

            // 1. Archivo .nomedia en la raiz del mod para evitar que la galeria se llene de sprites
            basePublic.mkdirs();
            File nomedia = new File(basePublic, ".nomedia");
            if (!nomedia.exists()) {
                nomedia.createNewFile();
            }

            // 2. Estructura adaptada para Just Natsuki
            String[] dirsToCreate = {
                // Directorios raiz
                "characters",
                "custom_music",

                // Directorios core de juego
                "game/saves",
                "game/Submods",
                "game/python-packages",

                // Decoracion, fondos y objetos
                "game/mod_assets/backgrounds",
                "game/mod_assets/deco",
                "game/mod_assets/props",

                // Spritepacks de Natsuki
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

            Log.i(TAG, "Directorios creados exitosamente en: " + basePublic.getAbsolutePath());
        } catch (Exception e) {
            Log.e(TAG, "Error no fatal al crear directorios publicos", e);
        }

        // 3. Iniciar el motor Ren'Py (PythonSDLActivity)
        Intent intent = new Intent(this, PythonSDLActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT);
        if (getIntent().getExtras() != null) {
            intent.putExtras(getIntent().getExtras());
        }

        startActivity(intent);
        overridePendingTransition(0, 0); // Transicion instantanea sin parpadeo
        finish();
    }

    private void exitApp() {
        finishAffinity();
        System.exit(0);
    }
}
