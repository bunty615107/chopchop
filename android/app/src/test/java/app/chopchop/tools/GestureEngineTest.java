package app.chopchop.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

public class GestureEngineTest {
    private RecordingListener listener;
    private GestureEngine engine;
    private long now;

    @Before
    public void setUp() {
        listener = new RecordingListener();
        engine = new GestureEngine(listener);
        now = 1_000;
        settleFaceUp();
    }

    @Test
    public void twoChopsToggleTheTorch() {
        chop();
        chop();
        rest(220);
        engine.flushPair(now + 20);
        assertEquals(1, listener.pairs);
        assertEquals(0, listener.triples);
    }

    @Test
    public void threeChopsFireSosInsteadOfAPair() {
        chop();
        chop();
        chop();
        engine.flushPair(now + 250);
        assertEquals(0, listener.pairs);
        assertEquals(1, listener.triples);
    }

    @Test
    public void chopsOutsideTheWindowDoNotToggle() {
        chop();
        rest(700);
        chop();
        engine.flushPair(now + 250);
        assertEquals(0, listener.pairs);
    }

    @Test
    public void walkingCadenceIsIgnored() {
        for (int i = 0; i < 6; i++) {
            chop();
            rest(560);
        }
        engine.flushPair(now + 250);
        assertEquals(0, listener.pairs);
        assertEquals(0, listener.triples);
    }

    @Test
    public void faceDownLockIgnoresWeakMotion() {
        settleFaceDown();
        chopWeak();
        rest(220);
        chopWeak();
        engine.flushPair(now + 250);
        assertEquals(0, listener.pairs);
    }

    @Test
    public void twoWristTwistsOpenTheCamera() {
        twist();
        rest(180);
        rearmTwist();
        twist();
        assertEquals(1, listener.twists);
    }

    @Test
    public void twistIgnoredWhenDisabled() {
        engine.setTwistOn(false);
        twist();
        rest(180);
        rearmTwist();
        twist();
        assertEquals(0, listener.twists);
    }

    @Test
    public void twoBackTapsLaunchTheChosenTool() {
        tapBack();
        rest(180);
        tapBack();
        assertEquals(1, listener.taps);
    }

    @Test
    public void backTapIgnoredWhenDisabled() {
        engine.setBackOn(false);
        tapBack();
        rest(180);
        tapBack();
        assertEquals(0, listener.taps);
    }

    @Test
    public void detectorHandlesABurstOfSamplesQuickly() {
        long start = System.nanoTime();
        for (int i = 0; i < 20_000; i++) {
            now += 20;
            engine.onAccel(now, 0.1f, 0.2f, 9.8f);
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        assertTrue("20k samples took " + elapsedMs + "ms", elapsedMs < 250);
    }

    private void settleFaceUp() {
        for (int i = 0; i < 25; i++) {
            sample(0f, 0f, 9.81f);
        }
    }

    private void settleFaceDown() {
        engine = new GestureEngine(listener);
        now = 1_000;
        for (int i = 0; i < 25; i++) {
            sample(0f, 0f, -9.81f);
        }
    }

    private void chop() {
        sample(0.2f, 36f, 9.81f);
        sample(0.1f, 28f, 9.81f);
        sample(0.1f, 16f, 9.81f);
        sample(0.1f, 13.5f, 9.81f);
        rest(90);
    }

    private void chopWeak() {
        sample(0.1f, 0.1f, -12f);
        rest(80);
        sample(0f, 0f, -9.81f);
    }

    private void tapBack() {
        sample(0.1f, 0.1f, 38f);
        sample(0.1f, 0.1f, 12f);
        rest(160);
    }

    private void twist() {
        now += 20;
        engine.onGyro(now, 10f, 260f, 20f);
    }

    private void rearmTwist() {
        now += 20;
        engine.onGyro(now, 4f, 20f, 4f);
    }

    private void rest(long ms) {
        long end = now + ms;
        while (now < end) {
            sample(0f, 0f, 9.81f);
        }
    }

    private void sample(float x, float y, float z) {
        now += 20;
        engine.onAccel(now, x, y, z);
        engine.onGyro(now, 2f, 2f, 2f);
    }

    private static final class RecordingListener implements GestureEngine.Listener {
        int pairs;
        int triples;
        int twists;
        int taps;

        @Override
        public void onPair() {
            pairs++;
        }

        @Override
        public void onTriple() {
            triples++;
        }

        @Override
        public void onTwist() {
            twists++;
        }

        @Override
        public void onBackTap() {
            taps++;
        }
    }
}
