package app.chopchop.tools;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;

/**
 * Stays armed after the activity is gone. Two chops toggle the LED.
 * A third chop fires SOS. Origin OS can still freeze this unless Autostart
 * and unrestricted battery are allowed.
 */
public class ChopService extends Service implements SensorEventListener, GestureEngine.Listener {
    static final String PREFS = GestureConfig.PREFS;
    static final String KEY_ARMED = GestureConfig.KEY_ARMED;
    static final String KEY_TWIST = GestureConfig.KEY_TWIST;
    static final String KEY_BACK = GestureConfig.KEY_BACK;
    static final String KEY_TARGET = GestureConfig.KEY_TARGET;
    static final String KEY_SOS = GestureConfig.KEY_SOS;
    private static final int NOTE_ID = 7;
    private static final long WAKE_MS = 10 * 60 * 1000L;
    private static final long AUTO_OFF_MS = 5 * 60 * 1000L;
    private static final long SOS_UNIT_MS = 180;

    private SensorManager sensors;
    private PowerManager.WakeLock wakeLock;
    private CameraManager camera;
    private CameraManager.TorchCallback torchCallback;
    private String cameraId;
    private boolean torchOn;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final GestureEngine engine = new GestureEngine(this);
    private long prefsAt;
    private boolean twistOn = true;
    private boolean backOn = true;
    private boolean tripleSos = true;
    private String backTarget = GestureConfig.DEFAULT_TARGET;
    private boolean sensorsRegistered;
    private int sosStep = -1;

    private final Runnable pairFlush = new Runnable() {
        @Override
        public void run() {
            engine.flushPair(android.os.SystemClock.elapsedRealtime());
        }
    };
    private final Runnable autoOff = new Runnable() {
        @Override
        public void run() {
            if (torchOn) setTorch(false);
        }
    };
    private final Runnable sosTick = new Runnable() {
        @Override
        public void run() {
            runSosStep();
        }
    };
    private final Runnable wakeRefresh = new Runnable() {
        @Override
        public void run() {
            holdWakeLock();
            handler.postDelayed(this, WAKE_MS / 2);
        }
    };

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    static boolean wanted(Context context) {
        return prefs(context).getBoolean(KEY_ARMED, false);
    }

    static void setTwist(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_TWIST, on).apply();
    }

    static void setBackTap(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_BACK, on).apply();
    }

    static void setBackTarget(Context context, String target) {
        prefs(context).edit().putString(KEY_TARGET, GestureConfig.cleanTarget(target)).apply();
    }

    static void setTripleSos(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_SOS, on).apply();
    }

    static String config(Context context) {
        SharedPreferences p = prefs(context);
        return GestureConfig.encode(
                p.getBoolean(KEY_TWIST, true),
                p.getBoolean(KEY_BACK, true),
                p.getString(KEY_TARGET, GestureConfig.DEFAULT_TARGET)
        );
    }

    static String cleanTarget(String target) {
        return GestureConfig.cleanTarget(target);
    }

    static void start(Context context) {
        prefs(context).edit().putBoolean(KEY_ARMED, true).apply();
        Intent intent = new Intent(context, ChopService.class);
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
        else context.startService(intent);
    }

    static void stop(Context context) {
        prefs(context).edit().putBoolean(KEY_ARMED, false).apply();
        context.stopService(new Intent(context, ChopService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        camera = (CameraManager) getSystemService(CAMERA_SERVICE);
        cameraId = findFlash();
        if (camera != null) {
            torchCallback = new CameraManager.TorchCallback() {
                @Override
                public void onTorchModeChanged(String id, boolean enabled) {
                    if (cameraId != null && cameraId.equals(id)) torchOn = enabled;
                }
            };
            camera.registerTorchCallback(torchCallback, handler);
        }
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        if (power != null) {
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "chopchop:armed");
            wakeLock.setReferenceCounted(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        promote();
        if (intent != null && "stop".equals(intent.getAction())) {
            prefs(this).edit().putBoolean(KEY_ARMED, false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!wanted(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        registerSensors();
        holdWakeLock();
        handler.removeCallbacks(wakeRefresh);
        handler.postDelayed(wakeRefresh, WAKE_MS / 2);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        stopSos();
        unregisterSensors();
        if (camera != null && torchCallback != null) {
            try {
                camera.unregisterTorchCallback(torchCallback);
            } catch (Exception ignored) {
            }
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        long now = event.timestamp / 1_000_000L;
        reloadPrefs(now);
        if (event.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            engine.onGyro(
                    now,
                    (float) Math.toDegrees(event.values[0]),
                    (float) Math.toDegrees(event.values[1]),
                    (float) Math.toDegrees(event.values[2])
            );
            return;
        }
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        engine.onAccel(now, event.values[0], event.values[1], event.values[2]);
        handler.removeCallbacks(pairFlush);
        handler.postDelayed(pairFlush, GestureEngine.PAIR_WAIT_MS + 30);
    }

    @Override
    public void onPair() {
        handler.removeCallbacks(pairFlush);
        stopSos();
        toggleTorch();
    }

    @Override
    public void onTriple() {
        handler.removeCallbacks(pairFlush);
        handler.removeCallbacks(autoOff);
        startSos();
    }

    @Override
    public void onTwist() {
        launch("camera");
    }

    @Override
    public void onBackTap() {
        if ("torch".equals(backTarget)) toggleTorch();
        else launch(backTarget);
    }

    private void registerSensors() {
        if (sensors == null) return;
        sensors.unregisterListener(this);
        Sensor accel = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accel != null) {
            sensors.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME, handler);
        }
        Sensor gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (gyro != null) {
            sensors.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME, handler);
        }
        sensorsRegistered = true;
    }

    private void unregisterSensors() {
        if (sensors != null && sensorsRegistered) {
            sensors.unregisterListener(this);
            sensorsRegistered = false;
        }
    }

    private void holdWakeLock() {
        if (wakeLock == null) return;
        if (wakeLock.isHeld()) wakeLock.release();
        wakeLock.acquire(WAKE_MS);
    }

    private void reloadPrefs(long now) {
        if (now - prefsAt < 1000) return;
        prefsAt = now;
        SharedPreferences p = prefs(this);
        twistOn = p.getBoolean(KEY_TWIST, true);
        backOn = p.getBoolean(KEY_BACK, true);
        tripleSos = p.getBoolean(KEY_SOS, true);
        backTarget = cleanTarget(p.getString(KEY_TARGET, GestureConfig.DEFAULT_TARGET));
        engine.setTwistOn(twistOn);
        engine.setBackOn(backOn);
        engine.setTripleSos(tripleSos);
        handler.removeCallbacks(pairFlush);
        handler.postDelayed(pairFlush, GestureEngine.PAIR_WAIT_MS + 20);
    }

    private void launch(String action) {
        buzz(18);
        Intent intent = new Intent(this, GestureActivity.class);
        intent.putExtra("action", action);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        boolean opened = false;
        try {
            startActivity(intent);
            opened = true;
        } catch (Exception ignored) {
            opened = false;
        }
        if (opened && Settings.canDrawOverlays(this)) return;
        PendingIntent open = PendingIntent.getActivity(
                this,
                3,
                intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel("chop-gesture") == null) {
            NotificationChannel channel = new NotificationChannel(
                    "chop-gesture",
                    "Gesture launch",
                    NotificationManager.IMPORTANCE_HIGH
            );
            channel.setDescription("Opens the camera or a tool after a twist or back tap.");
            nm.createNotificationChannel(channel);
        }
        String title = "camera".equals(action) ? "Twist — open camera" : "Back tap";
        Notification note = new Notification.Builder(this, "chop-gesture")
                .setSmallIcon(R.drawable.ic_stat_torch)
                .setContentTitle(title)
                .setContentText("Tap to open. Allow popups to skip this.")
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_ALARM)
                .setContentIntent(open)
                .setFullScreenIntent(open, true)
                .build();
        if (nm != null) nm.notify(8, note);
    }

    private void buzz(int ms) {
        Vibrator vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (vibrator != null && vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    private void toggleTorch() {
        setTorch(!torchOn);
    }

    private void setTorch(boolean on) {
        setTorch(on, true);
    }

    private void setTorch(boolean on, boolean haptic) {
        if (camera == null || cameraId == null) return;
        try {
            camera.setTorchMode(cameraId, on);
            torchOn = on;
        } catch (Exception ignored) {
            return;
        }
        handler.removeCallbacks(autoOff);
        if (on && sosStep < 0) handler.postDelayed(autoOff, AUTO_OFF_MS);
        if (haptic) buzz(on ? 28 : 12);
    }

    private void startSos() {
        stopSos();
        sosStep = 0;
        buzz(18);
        runSosStep();
    }

    private void stopSos() {
        sosStep = -1;
        handler.removeCallbacks(sosTick);
    }

    private void runSosStep() {
        if (sosStep < 0) return;
        // ... --- ...  with short gaps; 9 marks, then a longer gap, then loop.
        boolean[] on = {
                true, false, true, false, true, false,
                true, false, true, false, true, false,
                true, false, true, false, true, false
        };
        int[] dur = {
                1, 1, 1, 1, 1, 3,
                3, 1, 3, 1, 3, 3,
                1, 1, 1, 1, 1, 7
        };
        if (sosStep >= on.length) sosStep = 0;
        setTorch(on[sosStep], false);
        long wait = dur[sosStep] * SOS_UNIT_MS;
        sosStep++;
        handler.postDelayed(sosTick, wait);
    }

    private String findFlash() {
        if (camera == null) return null;
        String fallback = null;
        try {
            for (String id : camera.getCameraIdList()) {
                CameraCharacteristics chars = camera.getCameraCharacteristics(id);
                Boolean flash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (!Boolean.TRUE.equals(flash)) continue;
                Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) return id;
                if (fallback == null) fallback = id;
            }
        } catch (Exception ignored) {
            return fallback;
        }
        return fallback;
    }

    private void promote() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel("chop-armed") == null) {
            NotificationChannel channel = new NotificationChannel(
                    "chop-armed",
                    "Chop armed",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Double chop toggles the flashlight while ChopChop is closed.");
            nm.createNotificationChannel(channel);
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent content = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );
        Intent stop = new Intent(this, ChopService.class).setAction("stop");
        PendingIntent stopPi;
        if (Build.VERSION.SDK_INT >= 26) {
            stopPi = PendingIntent.getForegroundService(
                    this, 1, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
            );
        } else {
            stopPi = PendingIntent.getService(
                    this, 1, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
            );
        }
        Notification note = new Notification.Builder(this, "chop-armed")
                .setSmallIcon(R.drawable.ic_stat_torch)
                .setContentTitle("Chop is armed")
                .setContentText("Chop, twist, and back tap stay on with the app closed.")
                .setOngoing(true)
                .setContentIntent(content)
                .addAction(new Notification.Action.Builder(null, "Stop", stopPi).build())
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTE_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTE_ID, note);
        }
    }
}
