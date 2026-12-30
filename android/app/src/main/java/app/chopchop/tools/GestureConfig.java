package app.chopchop.tools;

/** Shared gesture preference values for the armed service and the WebView bridge. */
public final class GestureConfig {
    public static final String PREFS = "chopchop";
    public static final String KEY_ARMED = "armed";
    public static final String KEY_TWIST = "twist";
    public static final String KEY_BACK = "backtap";
    public static final String KEY_TARGET = "backTarget";
    public static final String KEY_SOS = "tripleSos";
    public static final String DEFAULT_TARGET = "camera";

    private GestureConfig() {}

    public static String cleanTarget(String target) {
        if ("torch".equals(target) || "light".equals(target) || "compass".equals(target)
                || "level".equals(target) || "lens".equals(target) || "camera".equals(target)) {
            return target;
        }
        return DEFAULT_TARGET;
    }

    public static String encode(boolean twist, boolean back, String target) {
        return (twist ? "1" : "0") + "," + (back ? "1" : "0") + "," + cleanTarget(target);
    }

    public static boolean isToolTarget(String target) {
        String clean = cleanTarget(target);
        return "light".equals(clean) || "compass".equals(clean)
                || "level".equals(clean) || "lens".equals(clean);
    }
}
