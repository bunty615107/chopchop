package app.chopchop.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GestureConfigTest {
    @Test
    public void cleanTargetKeepsKnownTools() {
        assertEquals("camera", GestureConfig.cleanTarget("camera"));
        assertEquals("torch", GestureConfig.cleanTarget("torch"));
        assertEquals("light", GestureConfig.cleanTarget("light"));
        assertEquals("compass", GestureConfig.cleanTarget("compass"));
        assertEquals("level", GestureConfig.cleanTarget("level"));
        assertEquals("lens", GestureConfig.cleanTarget("lens"));
    }

    @Test
    public void cleanTargetRejectsInjectionAndUnknownValues() {
        assertEquals("camera", GestureConfig.cleanTarget(null));
        assertEquals("camera", GestureConfig.cleanTarget(""));
        assertEquals("camera", GestureConfig.cleanTarget("camera,torch"));
        assertEquals("camera", GestureConfig.cleanTarget("javascript:alert(1)"));
        assertEquals("camera", GestureConfig.cleanTarget("../light"));
    }

    @Test
    public void encodeUsesStableNativeBridgeFormat() {
        assertEquals("1,1,camera", GestureConfig.encode(true, true, "camera"));
        assertEquals("0,1,lens", GestureConfig.encode(false, true, "lens"));
        assertEquals("1,0,camera", GestureConfig.encode(true, false, "nope"));
    }

    @Test
    public void toolTargetsOpenChopChopRatherThanTheCameraApp() {
        assertTrue(GestureConfig.isToolTarget("light"));
        assertTrue(GestureConfig.isToolTarget("compass"));
        assertFalse(GestureConfig.isToolTarget("camera"));
        assertFalse(GestureConfig.isToolTarget("torch"));
    }
}
