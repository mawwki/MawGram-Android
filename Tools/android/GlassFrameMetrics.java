package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.FrameMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawGlass;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Window rendering costs under a fixed workload. Frame budgets do not imply display FPS. */
public final class GlassFrameMetrics implements Window.OnFrameMetricsAvailableListener {
    private static final int SAMPLES = 60;
    private final long[] durations = new long[SAMPLES];
    private final long[] uiDraw = new long[SAMPLES];
    private final long[] sync = new long[SAMPLES];
    private final long[] gpu = new long[SAMPLES];
    private final long[] delay = new long[SAMPLES];
    private final long[] commands = new long[SAMPLES];
    private final long[] swap = new long[SAMPLES];
    private final long[] vsyncIntervals = new long[SAMPLES - 1];
    private final CountDownLatch complete = new CountDownLatch(SAMPLES);
    private long lastVsync, firstReport, lastReport;
    private int count, dropped;
    private boolean lenses;

    @Override public void onFrameMetricsAvailable(Window window, FrameMetrics metrics, int skipped) {
        if (count == SAMPLES) return;
        dropped += skipped;
        long duration = metrics.getMetric(FrameMetrics.TOTAL_DURATION);
        if (duration <= 0 || metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1) return;
        // FrameMetrics is reused by Android. Copy each value during this callback.
        // These are elapsed stages of a pipeline, not additive CPU or GPU times.
        lastReport = System.nanoTime();
        if (count == 0) firstReport = lastReport;
        long layout = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION);
        long draw = metrics.getMetric(FrameMetrics.DRAW_DURATION);
        uiDraw[count] = layout < 0 || draw < 0 ? -1 : layout + draw;
        sync[count] = metrics.getMetric(FrameMetrics.SYNC_DURATION);
        gpu[count] = Build.VERSION.SDK_INT >= 31 ? metrics.getMetric(FrameMetrics.GPU_DURATION) : -1;
        delay[count] = metrics.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION);
        commands[count] = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION);
        swap[count] = metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION);
        // Frame starts may be closer together than their end-to-end latencies.
        long vsync = Build.VERSION.SDK_INT >= 26 ? metrics.getMetric(FrameMetrics.VSYNC_TIMESTAMP) : -1;
        if (count > 0) vsyncIntervals[count - 1] = lastVsync > 0 && vsync > lastVsync ? vsync - lastVsync : -1;
        lastVsync = vsync;
        durations[count++] = duration;
        complete.countDown();
    }

    private static String percentiles(String label, long[] nanos) {
        int n = 0;
        for (long value : nanos) if (value >= 0) nanos[n++] = value;
        if (n == 0) return label + " unavailable";
        Arrays.sort(nanos, 0, n);
        return String.format(Locale.US, "%s p50 %.2f ms p95 %.2f ms%s", label,
                nanos[(n - 1) / 2] / 1e6, nanos[(95 * n - 1) / 100] / 1e6,
                n == nanos.length ? "" : " (n=" + n + ")");
    }

    private String summary(float hz) {
        int fits60 = 0, fits120 = 0;
        for (long nanos : durations) {
            if (nanos <= 1_000_000_000L / 60) fits60++;
            if (nanos <= 1_000_000_000L / 120) fits120++;
        }
        return String.format(Locale.US,
                "Studio + 12 %s, display %.1f Hz, %s, within 16.67 ms %d/%d, within 8.33 ms %d/%d, " +
                "lost metric reports %d, first-to-last report %.2f s, %s, %s, %s, %s, %s, %s, %s",
                lenses ? "lenses" : "panels", hz, percentiles("Window", durations), fits60, count, fits120, count, dropped,
                (lastReport - firstReport) / 1e9, percentiles("UI layout+draw", uiDraw),
                percentiles("sync", sync), percentiles("GPU", gpu), percentiles("unknown delay", delay),
                percentiles("command issue", commands), percentiles("swap", swap),
                percentiles("frame start interval", vsyncIntervals));
    }

    private static final class Scene extends View {
        private final RectF card = new RectF();
        private final android.graphics.Path path = new android.graphics.Path();
        private final android.graphics.Paint tint = new android.graphics.Paint(3);
        private final boolean lenses;
        private final CountDownLatch warm = new CountDownLatch(8);
        private int frame;
        Scene(Activity activity, boolean lenses) { super(activity); this.lenses = lenses; }

        @Override protected void onDraw(Canvas canvas) {
            MawGlass.paintUnifiedWindowBackground(canvas, this);
            float pitch = getHeight() / 12f;
            float margin = pitch * .08f;
            float offset = (float) Math.sin(frame++ * .1) * margin;
            for (int i = 0; i < 12; i++) {
                float top = pitch * i + offset;
                card.set(margin, top + margin, getWidth() - margin, top + pitch - margin);
                if (lenses) {
                    float r = pitch * .18f;
                    path.rewind();path.addRoundRect(card,r,r,android.graphics.Path.Direction.CW);
                    MawGlass.paintBubbleBackdrop(canvas,this,path,card,r,r,r,r,1f,MawGlass.isDarkTheme());
                    tint.setColor(MawGlass.glassBubbleColor(MawGlass.isDarkTheme(),i%2==0,false));
                    canvas.drawPath(path,tint);
                    MawGlass.paintGlassRim(canvas,path,card,1f,MawGlass.isDarkTheme());
                } else MawGlass.paintGlassPanel(canvas, this, card, pitch * .18f);
            }
            warm.countDown();
            postInvalidateOnAnimation();
        }
    }

    private static void ui(Instrumentation test, Runnable job) {
        Throwable[] error = {null};
        test.runOnMainSync(() -> {
            try { job.run(); } catch (Throwable failure) { error[0] = failure; }
        });
        if (error[0] != null) throw new AssertionError(error[0]);
    }

    public static String run(Instrumentation test, Activity activity) throws Exception {
        return run(test,activity,false);
    }

    public static String runLens(Instrumentation test, Activity activity) throws Exception {
        return run(test,activity,true);
    }

    private static String run(Instrumentation test, Activity activity, boolean lenses) throws Exception {
        LinkedHashMap<String,Object> saved = new LinkedHashMap<>();
        GlassFrameMetrics metrics = new GlassFrameMetrics();
        metrics.lenses = lenses;
        HandlerThread thread = new HandlerThread("GlassMetrics");
        Scene[] scene = new Scene[1];
        float[] refresh = {0f};
        Window window = activity.getWindow();
        thread.start();
        try {
            ui(test, () -> {
                BackdropAnchorChecks.run(activity);
                LinkedHashMap<String,Object> options = new LinkedHashMap<>();
                options.put("maw_glass", true);
                options.put("maw_base_md3", false);
                options.put("md3", true);
                options.put("maw_glass_unified_bg", true);
                options.put("maw_glass_border", true);
                options.put("maw_video_bg_enabled", false);
                options.put("maw_anim_enabled", true);
                options.put("maw_opt_static_md3e", false);
                options.put("maw_studio_bg_speed", 100);
                options.put("maw_studio_bg_style", 1);
                options.put("maw_glass_blur", 24);
                options.forEach((key, value) -> saved.put(key, value instanceof Boolean
                        ? MawConfig.boolValue(key) : MawConfig.intValue(key)));
                MawConfig.setValues(options);
                if (!MawGlass.studioBackground()) throw new AssertionError("Studio not selected");
                scene[0] = new Scene(activity,lenses);
                ((ViewGroup) window.getDecorView()).addView(scene[0], -1, -1);
                refresh[0] = scene[0].getDisplay().getRefreshRate();
            });
            if (!scene[0].warm.await(15, TimeUnit.SECONDS)) throw new AssertionError("scene did not draw");
            if (lenses && Build.VERSION.SDK_INT >= 33) {
                java.lang.reflect.Method ready = Class.forName("com.exteragram.messenger.maw.style.GlassLens").getMethod("ready");
                boolean[] prepared = {false};
                long deadline = android.os.SystemClock.elapsedRealtime() + 15000;
                while (!prepared[0] && android.os.SystemClock.elapsedRealtime() < deadline) {
                    ui(test, () -> {
                        try { prepared[0] = (Boolean) ready.invoke(null) && MawGlass.cachedReferenceWidth() > 0; }
                        catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                    });
                    if (!prepared[0]) Thread.sleep(10);
                }
                if (!prepared[0]) throw new AssertionError("Lens metrics would measure an unprepared fallback");
            }
            ui(test, () -> window.addOnFrameMetricsAvailableListener(metrics, new Handler(thread.getLooper())));
            try {
                // Keep the sample size identical even on software-rendered emulators.
                // Frame budgets are measured from the reports, independently of this watchdog.
                if (!metrics.complete.await(90, TimeUnit.SECONDS))
                    throw new AssertionError("timed out after " + metrics.count + " frame metrics");
            } finally {
                ui(test, () -> window.removeOnFrameMetricsAvailableListener(metrics));
            }
            return metrics.summary(refresh[0]);
        } finally {
            thread.quitSafely();
            ui(test, () -> {
                if (scene[0] != null && scene[0].getParent() instanceof ViewGroup)
                    ((ViewGroup) scene[0].getParent()).removeView(scene[0]);
                MawConfig.setValues(saved);
            });
        }
    }
}
