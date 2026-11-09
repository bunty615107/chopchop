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

/**
 * Stays armed after the activity is gone. Two chops toggle the LED.
 * Origin OS can still freeze this unless Autostart and unrestricted battery are allowed.
 */
public class ChopService extends Service implements SensorEventListener {
    static final String PREFS = "chopchop";
    static final String KEY_ARMED = "armed";
    private static final int NOTE_ID = 7;
    private static final float THRESHOLD = 13f;
    private static final long WINDOW_MS = 820;
    private static final long MIN_GAP_MS = 150;
    private static final long COOLDOWN_MS = 480;
    private static final float LP = 0.42f;

    private SensorManager sensors;
    private PowerManager.WakeLock wakeLock;
    private CameraManager camera;
    private String cameraId;
    private boolean torchOn;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private float gx;
    private float gy;
    private float gz;
    private boolean gravityReady;
    private float filt;
    private float lastMag;
    private boolean rising;
    private int chops;
    private long firstChopAt;
    private long lastPeakAt;
    private long cooldownUntil;
    private final long[] recent = new long[6];
    private int recentCount;

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    static boolean wanted(Context context) {
        return prefs(context).getBoolean(KEY_ARMED, false);
    }

    static void start(Context context) {
        prefs(context).edit().putBoolean(KEY_ARMED, true).apply();
        Intent intent = new Intent(context, ChopService.class);
        context.startForegroundService(intent);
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
            camera.registerTorchCallback(new CameraManager.TorchCallback() {
                @Override
                public void onTorchModeChanged(String id, boolean enabled) {
                    if (id.equals(cameraId)) torchOn = enabled;
                }
            }, handler);
        }
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        if (power != null) {
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "chopchop:armed");
            wakeLock.setReferenceCounted(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) {
            stop(this);
            return START_NOT_STICKY;
        }
        promote();
        Sensor accel = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accel != null) {
            sensors.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME, handler);
        }
        if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        sensors.unregisterListener(this);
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
        float x = event.values[0];
        float y = event.values[1];
        float z = event.values[2];
        if (!gravityReady) {
            gx = x;
            gy = y;
            gz = z;
            gravityReady = true;
            return;
        }
        float a = 0.86f;
        gx = a * gx + (1f - a) * x;
        gy = a * gy + (1f - a) * y;
        gz = a * gz + (1f - a) * z;
        float lx = x - gx;
        float ly = y - gy;
        float lz = z - gz;
        float raw = (float) Math.hypot(Math.hypot(lx, ly), lz);
        filt = filt == 0f ? raw : LP * filt + (1f - LP) * raw;
        float mag = filt;
        float prev = lastMag;
        lastMag = mag;
        long now = event.timestamp / 1_000_000L;

        if (now < cooldownUntil) return;

        float gMag = (float) Math.hypot(Math.hypot(gx, gy), gz);
        if (gMag > 7f && mag < THRESHOLD * 0.45f && Math.abs(gz) / gMag > 0.88f) return;
        if (gz < -7.2f && mag < THRESHOLD * 0.7f) return;

        boolean candidate = mag > THRESHOLD;
        if (candidate && mag >= prev * 0.98f) rising = true;
        boolean falling = rising && mag < prev * 0.9f;
        if (candidate && (falling || mag > THRESHOLD * 1.32f)) {
            rising = false;
            onPeak(now);
        } else if (!candidate) {
            rising = false;
        }

        if (chops == 1 && now - firstChopAt > WINDOW_MS) chops = 0;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    private void onPeak(long now) {
        if (now - lastPeakAt < MIN_GAP_MS) return;
        pushRecent(now);
        if (recentCount >= 5) return;
        if (regularWalk()) return;
        lastPeakAt = now;
        if (chops == 0 || now - firstChopAt > WINDOW_MS) {
            chops = 1;
            firstChopAt = now;
            return;
        }
        chops = 0;
        firstChopAt = 0;
        cooldownUntil = now + COOLDOWN_MS;
        toggleTorch();
    }

    private void pushRecent(long now) {
        if (recentCount == recent.length) {
            System.arraycopy(recent, 1, recent, 0, recent.length - 1);
            recentCount--;
        }
        recent[recentCount++] = now;
        int keep = 0;
        for (int i = 0; i < recentCount; i++) {
            if (now - recent[i] < 1400) recent[keep++] = recent[i];
        }
        recentCount = keep;
    }

    private boolean regularWalk() {
        if (recentCount < 4) return false;
        for (int i = 1; i < recentCount; i++) {
            long gap = recent[i] - recent[i - 1];
            if (gap <= 280 || gap >= 720) return false;
        }
        return true;
    }

    private void toggleTorch() {
        if (camera == null || cameraId == null) return;
        boolean next = !torchOn;
        try {
            camera.setTorchMode(cameraId, next);
            torchOn = next;
        } catch (Exception ignored) {
            return;
        }
        Vibrator vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (vibrator != null && vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createOneShot(next ? 28 : 12, VibrationEffect.DEFAULT_AMPLITUDE));
        }
    }

    private String findFlash() {
        if (camera == null) return null;
        try {
            for (String id : camera.getCameraIdList()) {
                Boolean flash = camera.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (Boolean.TRUE.equals(flash)) return id;
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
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
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );
        Notification note = new Notification.Builder(this, "chop-armed")
                .setSmallIcon(R.drawable.ic_stat_torch)
                .setContentTitle("Chop is armed")
                .setContentText("Two chops toggle the flashlight. App can stay closed.")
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
