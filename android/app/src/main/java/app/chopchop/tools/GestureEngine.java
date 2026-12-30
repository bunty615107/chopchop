package app.chopchop.tools;

/**
 * Closed-app chop, twist, and back-tap detector.
 * Two chops toggle the torch. A third chop inside the pair window fires SOS.
 */
public final class GestureEngine {
    public interface Listener {
        void onPair();
        void onTriple();
        void onTwist();
        void onBackTap();
    }

    static final float THRESHOLD = 13f;
    static final long WINDOW_MS = 640;
    static final long MIN_GAP_MS = 150;
    static final long COOLDOWN_MS = 480;
    static final long PAIR_WAIT_MS = 200;
    static final float LP = 0.42f;

    private final Listener listener;
    private boolean twistOn = true;
    private boolean backOn = true;
    private boolean tripleSos = true;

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
    private long pendingPairAt;
    private final long[] recent = new long[6];
    private int recentCount;
    private boolean twistArmed = true;
    private final long[] twistHits = new long[2];
    private int twistCount;
    private boolean tapArmed = true;
    private final long[] tapHits = new long[2];
    private int tapCount;
    private float spinDeg;

    public GestureEngine(Listener listener) {
        this.listener = listener;
    }

    public void setTwistOn(boolean on) {
        twistOn = on;
    }

    public void setBackOn(boolean on) {
        backOn = on;
    }

    public void setTripleSos(boolean on) {
        tripleSos = on;
    }

    public void onGyro(long now, float dxDeg, float dyDeg, float dzDeg) {
        spinDeg = Math.max(Math.abs(dxDeg), Math.max(Math.abs(dyDeg), Math.abs(dzDeg)));
        if (!twistOn || now < cooldownUntil) {
            flushPair(now);
            return;
        }
        float twist = Math.max(Math.abs(dyDeg), Math.abs(dzDeg));
        if (twist < 90f) twistArmed = true;
        if (!twistArmed || twist < 240f) {
            flushPair(now);
            return;
        }
        twistArmed = false;
        if (twistCount == twistHits.length) {
            twistHits[0] = twistHits[1];
            twistCount = 1;
        }
        twistHits[twistCount++] = now;
        int keep = 0;
        for (int i = 0; i < twistCount; i++) {
            if (now - twistHits[i] < 1100) twistHits[keep++] = twistHits[i];
        }
        twistCount = keep;
        if (twistCount >= 2) {
            twistCount = 0;
            chops = 0;
            pendingPairAt = 0;
            cooldownUntil = now + 800;
            listener.onTwist();
        }
        flushPair(now);
    }

    public void onAccel(long now, float x, float y, float z) {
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
        if (Math.abs(lz) < 4f) tapArmed = true;
        if (now < cooldownUntil) {
            flushPair(now);
            return;
        }

        if (backOn && spinDeg < 160f && Math.abs(lz) > 14f
                && Math.abs(lz) > Math.abs(lx) && Math.abs(lz) > Math.abs(ly)) {
            onTap(now, Math.abs(lz));
            return;
        }

        float gMag = (float) Math.hypot(Math.hypot(gx, gy), gz);
        if (gMag > 7f && mag < THRESHOLD * 0.45f && Math.abs(gz) / gMag > 0.88f) return;
        if (gz < -7.2f && mag < THRESHOLD * 0.7f) return;

        boolean candidate = mag > THRESHOLD;
        if (candidate && mag >= prev * 0.98f) rising = true;
        boolean falling = rising && mag < prev * 0.9f;
        // Count the falling edge even if this sample already dropped under the
        // threshold. A real second chop is often weaker than the first.
        if ((candidate && mag > THRESHOLD * 1.32f) || (falling && prev >= THRESHOLD)) {
            rising = false;
            onPeak(now);
        } else if (!candidate) {
            rising = false;
        }

        if (chops == 1 && now - firstChopAt > WINDOW_MS) chops = 0;
        flushPair(now);
    }

    public void flushPair(long now) {
        if (pendingPairAt == 0 || chops != 2) return;
        if (now - pendingPairAt < PAIR_WAIT_MS) return;
        pendingPairAt = 0;
        chops = 0;
        firstChopAt = 0;
        cooldownUntil = now + COOLDOWN_MS;
        listener.onPair();
    }

    private void onTap(long now, float z) {
        if (!tapArmed || z < 14f) return;
        tapArmed = false;
        if (tapCount == tapHits.length) {
            tapHits[0] = tapHits[1];
            tapCount = 1;
        }
        tapHits[tapCount++] = now;
        int keep = 0;
        for (int i = 0; i < tapCount; i++) {
            if (now - tapHits[i] < 520) tapHits[keep++] = tapHits[i];
        }
        tapCount = keep;
        if (tapCount >= 2) {
            tapCount = 0;
            chops = 0;
            pendingPairAt = 0;
            cooldownUntil = now + 600;
            listener.onBackTap();
        }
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
            pendingPairAt = 0;
            return;
        }
        chops++;
        if (chops == 2 && tripleSos) {
            pendingPairAt = now;
            return;
        }
        if (chops >= 3 && tripleSos) {
            chops = 0;
            firstChopAt = 0;
            pendingPairAt = 0;
            cooldownUntil = now + COOLDOWN_MS + 120;
            listener.onTriple();
            return;
        }
        chops = 0;
        firstChopAt = 0;
        pendingPairAt = 0;
        cooldownUntil = now + COOLDOWN_MS;
        listener.onPair();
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
}
