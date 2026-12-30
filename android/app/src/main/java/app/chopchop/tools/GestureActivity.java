package app.chopchop.tools;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.WindowManager;

/** Turns the screen on, then opens the camera or ChopChop. Started by the armed service. */
public class GestureActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            );
        }
        String action = getIntent().getStringExtra("action");
        if ("torch".equals(action)) action = "light";
        if ("camera".equals(action)) {
            Intent camera = new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
            camera.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(camera);
            } catch (Exception ignored) {
                // No camera activity on this build.
            }
        } else if (action != null) {
            Intent app = new Intent(this, MainActivity.class);
            app.putExtra("tool", action);
            app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(app);
        }
        finish();
    }
}
