package app.chopchop.tools;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import androidx.webkit.WebViewAssetLoader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final int PERMS = 41;
    private static final int NOTIF = 42;
    private WebView webView;
    private boolean pendingArm;
    private String pendingTool;
    private int toolTries;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setDatabaseEnabled(true);
        settings.setGeolocationEnabled(true);
        settings.setAllowFileAccess(false);
        webView.addJavascriptInterface(new ChopBridge(), "ChopNative");

        WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return loader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                deliverTool();
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> request.grant(request.getResources()));
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }
        });

        if (needsRuntimePerms()) {
            requestPermissions(runtimePerms(), PERMS);
        } else {
            openApp();
        }
        takeTool(getIntent());
    }

    private String[] runtimePerms() {
        List<String> perms = new ArrayList<>();
        perms.add(Manifest.permission.CAMERA);
        perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
        perms.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS);
        return perms.toArray(new String[0]);
    }

    private boolean needsRuntimePerms() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return true;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return true;
        return Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED;
    }

    private void openApp() {
        webView.loadUrl("https://appassets.androidplatform.net/index.html");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        takeTool(intent);
        deliverTool();
    }

    private void takeTool(Intent intent) {
        if (intent == null) return;
        String tool = intent.getStringExtra("tool");
        if ("light".equals(tool) || "compass".equals(tool) || "level".equals(tool) || "lens".equals(tool)) {
            pendingTool = tool;
            toolTries = 0;
        }
    }

    private void deliverTool() {
        if (pendingTool == null || webView == null) return;
        String tool = pendingTool;
        webView.evaluateJavascript(
                "(function(){var fn=window.__chopOpen;if(typeof fn==='function'){fn('" + tool + "');return true}return false})()",
                value -> {
                    if ("true".equals(value)) {
                        pendingTool = null;
                        toolTries = 0;
                    } else if (pendingTool != null && toolTries < 12) {
                        toolTries++;
                        webView.postDelayed(this::deliverTool, 300);
                    }
                }
        );
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == PERMS) openApp();
        if ((code == PERMS || code == NOTIF) && pendingArm && canNotify()) {
            pendingArm = false;
            ChopService.start(this);
            askUnrestrictedBattery();
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    private boolean canNotify() {
        if (Build.VERSION.SDK_INT < 33) return true;
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private void askOverlay() {
        if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) return;
        try {
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())
            );
            startActivity(intent);
        } catch (Exception ignored) {
            Toast.makeText(this, "Allow ChopChop to display over other apps", Toast.LENGTH_LONG).show();
        }
    }

    private void askUnrestrictedBattery() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        if (power == null || power.isIgnoringBatteryOptimizations(getPackageName())) return;
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception ignored) {
            // Origin OS may hide this dialog. The keep-alive button covers it.
        }
    }

    private void openOriginKeepAlive() {
        String[][] screens = {
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"},
                {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.PurviewTabActivity"},
                {"com.iqoo.powersaving", "com.iqoo.powersaving.fuelgauge.PowerRankActivity"},
        };
        for (String[] screen : screens) {
            try {
                Intent intent = new Intent();
                intent.setComponent(new ComponentName(screen[0], screen[1]));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return;
            } catch (Exception ignored) {
                // Try the next Origin OS screen.
            }
        }
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception ignored) {
            Toast.makeText(this, "Open Settings, search Autostart, allow ChopChop", Toast.LENGTH_LONG).show();
        }
    }

    private final class ChopBridge {
        @JavascriptInterface
        public boolean available() {
            return true;
        }

        @JavascriptInterface
        public boolean isArmed() {
            return ChopService.wanted(MainActivity.this);
        }

        @JavascriptInterface
        public boolean armChop(boolean on) {
            runOnUiThread(() -> {
                if (!on) {
                    pendingArm = false;
                    ChopService.stop(MainActivity.this);
                    return;
                }
                if (!canNotify()) {
                    pendingArm = true;
                    if (Build.VERSION.SDK_INT >= 33) {
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIF);
                    }
                    return;
                }
                ChopService.start(MainActivity.this);
                askUnrestrictedBattery();
                askOverlay();
            });
            return true;
        }

        @JavascriptInterface
        public boolean setTwist(boolean on) {
            ChopService.setTwist(MainActivity.this, on);
            return true;
        }

        @JavascriptInterface
        public boolean setBackTap(boolean on) {
            ChopService.setBackTap(MainActivity.this, on);
            return true;
        }

        @JavascriptInterface
        public boolean setBackTarget(String target) {
            ChopService.setBackTarget(MainActivity.this, target);
            return true;
        }

        @JavascriptInterface
        public String gestureConfig() {
            return ChopService.config(MainActivity.this);
        }

        @JavascriptInterface
        public boolean openOverlay() {
            runOnUiThread(() -> askOverlay());
            return true;
        }

        @JavascriptInterface
        public boolean openKeepAlive() {
            runOnUiThread(() -> openOriginKeepAlive());
            return true;
        }

        @JavascriptInterface
        public boolean openCamera() {
            runOnUiThread(() -> {
                Intent intent = new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
                if (intent.resolveActivity(getPackageManager()) != null) startActivity(intent);
            });
            return true;
        }

        @JavascriptInterface
        public boolean setQuiet(boolean on) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return false;
            if (!nm.isNotificationPolicyAccessGranted()) {
                runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)));
                return false;
            }
            nm.setInterruptionFilter(on
                    ? NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    : NotificationManager.INTERRUPTION_FILTER_ALL);
            return true;
        }

        @JavascriptInterface
        public boolean screenshot() {
            runOnUiThread(() -> {
                if (webView.getWidth() < 2 || webView.getHeight() < 2) return;
                Bitmap bitmap = Bitmap.createBitmap(webView.getWidth(), webView.getHeight(), Bitmap.Config.ARGB_8888);
                webView.draw(new Canvas(bitmap));
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, "chopchop-" + System.currentTimeMillis() + ".png");
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                if (Build.VERSION.SDK_INT >= 29) {
                    values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ChopChop");
                    values.put(MediaStore.Images.Media.IS_PENDING, 1);
                }
                Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) return;
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) return;
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                    if (Build.VERSION.SDK_INT >= 29) {
                        values.clear();
                        values.put(MediaStore.Images.Media.IS_PENDING, 0);
                        getContentResolver().update(uri, values, null, null);
                    }
                    Toast.makeText(MainActivity.this, "Saved to Pictures", Toast.LENGTH_SHORT).show();
                } catch (Exception ignored) {
                    getContentResolver().delete(uri, null, null);
                } finally {
                    bitmap.recycle();
                }
            });
            return true;
        }
    }
}
