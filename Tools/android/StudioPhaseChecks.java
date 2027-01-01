package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawFrameClock;
import com.exteragram.messenger.maw.MawStudio;

import java.util.LinkedHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A preview has no SurfaceView. It must drive the shared phase even on legacy EGL. */
public final class StudioPhaseChecks {
    static void passiveReads() {
        // An unrelated animation (e.g. avatar frames) can publish a VSYNC
        // without a wallpaper tick. A snapshot must still use the last Studio frame.
        long now = MawFrameClock.nowNanos();
        try {
            MawFrameClock.beginFrame(now);
            float start = MawStudio.INSTANCE.phase();
            MawFrameClock.beginFrame(now + 16_000_000L);
            if (MawStudio.INSTANCE.phase() != start) {
                throw new AssertionError("An unrelated frame advanced the wallpaper during a snapshot");
            }
        } finally {
            MawFrameClock.beginFrame(now);
        }
    }

    public static void run(Instrumentation test, Activity activity) throws Exception {
        CountDownLatch moved = new CountDownLatch(1);
        LinkedHashMap<String, Object> saved = new LinkedHashMap<>();
        View[] preview = new View[1];
        try {
            test.runOnMainSync(() -> {
                for (String key : new String[]{"maw_anim_enabled", "maw_opt_static_md3e"}) {
                    saved.put(key, MawConfig.boolValue(key));
                }
                for (String key : new String[]{"maw_anim_intensity", "maw_studio_bg_speed"}) {
                    saved.put(key, MawConfig.intValue(key));
                }
                MawConfig.setBool("maw_anim_enabled", true);
                MawConfig.setBool("maw_opt_static_md3e", false);
                MawConfig.setInt("maw_anim_intensity", 2);
                MawConfig.setInt("maw_studio_bg_speed", 100);
                preview[0] = new View(activity) {
                    private float first = Float.NaN;
                    @Override protected void onDraw(Canvas canvas) {
                        MawStudio.INSTANCE.paintPreview(canvas, this, 1);
                        float current = MawStudio.INSTANCE.phase();
                        if (Float.isNaN(first)) first = current;
                        else if (first != current) moved.countDown();
                    }
                };
                ((ViewGroup) activity.getWindow().getDecorView()).addView(preview[0], 120, 160);
            });
            if (!moved.await(5, TimeUnit.SECONDS)) throw new AssertionError("Studio preview never advanced");
            Throwable[] error = {null};
            test.runOnMainSync(() -> {
                try { passiveReads(); } catch (AssertionError e) { error[0] = e; }
            });
            if (error[0] != null) throw new AssertionError(error[0]);
        } finally {
            test.runOnMainSync(() -> {
                if (preview[0] != null && preview[0].getParent() instanceof ViewGroup) {
                    ((ViewGroup) preview[0].getParent()).removeView(preview[0]);
                }
                MawConfig.setValues(saved);
            });
        }
    }
}
