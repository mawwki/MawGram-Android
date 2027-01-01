package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawGlass;

import java.util.LinkedHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A single cold request shared by more visible consumers than the old eight-entry queue. */
public final class GlassBackdropChecks {
    private GlassBackdropChecks() {}

    private static final class Probe extends View {
        CountDownLatch ready;
        Probe(Activity activity) { super(activity); }

        @Override public void invalidate() {
            super.invalidate();
            if (ready != null) {
                ready.countDown();
                ready = null;
            }
        }
    }

    public static void run(Instrumentation test, Activity activity) throws Exception {
        ViewGroup root = (ViewGroup) activity.getWindow().getDecorView();
        Probe[] consumers = new Probe[16];
        View[] panel = new View[1];
        LinkedHashMap<String, Object> saved = new LinkedHashMap<>();
        CountDownLatch ready = new CountDownLatch(consumers.length);
        CountDownLatch laidOut = new CountDownLatch(consumers.length);
        try {
            ui(test, () -> {
                for (String key : new String[]{"maw_glass", "maw_glass_unified_bg", "maw_video_bg_enabled"})
                    saved.put(key, MawConfig.boolValue(key));
                for (String key : new String[]{"maw_studio_bg_style", "maw_studio_bg_speed",
                        "maw_studio_bg_theme", "maw_glass_blur"})
                    saved.put(key, MawConfig.intValue(key));
                MawConfig.setBool("maw_glass", true);
                MawConfig.setBool("maw_glass_unified_bg", true);
                MawConfig.setBool("maw_video_bg_enabled", false);
                MawConfig.setInt("maw_studio_bg_style", 2);
                MawConfig.setInt("maw_studio_bg_speed", 0);
                MawConfig.setInt("maw_studio_bg_theme", 1);
                MawConfig.setInt("maw_glass_blur", 30);
                for (int i = 0; i < consumers.length; ++i) {
                    consumers[i] = new Probe(activity);
                    consumers[i].addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                        @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                int oldL, int oldT, int oldR, int oldB) {
                            if (r > l && b > t) {
                                v.removeOnLayoutChangeListener(this);
                                laidOut.countDown();
                            }
                        }
                    });
                    root.addView(consumers[i], new FrameLayout.LayoutParams(128, 128));
                }
            });
            // Continuous wallpaper animation may keep the looper busy indefinitely.
            if (!laidOut.await(10, TimeUnit.SECONDS))
                throw new AssertionError("Unmeasured glass consumers " + laidOut.getCount());
            ui(test, () -> {
                MawGlass.trimMemory();
                for (Probe view : consumers) {
                    view.ready = ready;
                    if (MawGlass.studioGlass(view) != null)
                        throw new AssertionError("Unexpected warm sample after trim");
                }
            });
            if (!ready.await(10, TimeUnit.SECONDS))
                throw new AssertionError("Missed " + ready.getCount() + " live glass consumers");
            ui(test, () -> {
                Bitmap sample = MawGlass.studioGlass(consumers[0]);
                if (sample == null || sample.isRecycled()) throw new AssertionError("Missing sample");
                for (Probe view : consumers) {
                    if (MawGlass.studioGlass(view) != sample) throw new AssertionError("Duplicate texture");
                }
                // A proportional resize keeps the same downsample dimensions but halves
                // the radius. Return before the worker publishes to exercise cancellation.
                int width = MawGlass.cachedReferenceWidth(), height = MawGlass.cachedReferenceHeight();
                CountDownLatch resized = new CountDownLatch(1);
                Probe owner = consumers[0];
                owner.ready = resized;
                if (MawGlass.getCachedWallpaperOrSchedule(width * 2, height * 2, true, null, owner) != sample
                        || MawGlass.studioGlass(owner) != sample || resized.getCount() != 0)
                    throw new AssertionError("Proportional resize missed or prior texture lost");
            });
            if (Build.VERSION.SDK_INT >= 31 && root.isHardwareAccelerated()) {
                boolean[] palette = {true};
                float[] opacity = {1f};
                ui(test, () -> {
                    panel[0] = new View(activity) {
                        private final RectF bounds = new RectF();

                        @Override protected void onDraw(Canvas canvas) {
                            canvas.drawColor(Color.MAGENTA);
                            bounds.set(0, 0, getWidth(), getHeight());
                            MawGlass.paintGlassBackdrop(canvas, this, bounds, 0f, opacity[0], palette[0]);
                        }
                    };
                    root.addView(panel[0], new FrameLayout.LayoutParams(-1, -1));
                });
                int night = readWindow(test, activity, root);
                ui(test, () -> { palette[0] = false; panel[0].invalidate(); });
                int alternate = readWindow(test, activity, root);
                if (Math.abs(night - alternate) > 1)
                    throw new AssertionError("Text palette recolours the raw blur " + night + " -> " + alternate);
                ui(test, () -> { opacity[0] = .5f; panel[0].invalidate(); });
                int faded = readWindow(test, activity, root);
                if (Math.abs(faded - (night + 170) / 2f) > 2)
                    throw new AssertionError("Shared fade opacity " + night + " -> " + faded);
                // Keep the child's display list: memory trim must rebuild the
                // shared alpha wrapper it already references, at the same identity.
                ui(test, MawGlass::trimMemory);
                int restored = readWindow(test, activity, root, false);
                if (Math.abs(restored - faded) > 1)
                    throw new AssertionError("Trim lost a retained fading consumer " + faded + " -> " + restored);
                // Background eviction releases the front. A newly published
                // bitmap must revive retained consumers before any child redraw.
                CountDownLatch rebuilt = new CountDownLatch(1);
                ui(test, () -> {
                    MawGlass.trimMemory(true);
                    consumers[0].ready = rebuilt;
                    if (MawGlass.studioGlass(consumers[0]) != null)
                        throw new AssertionError("Background trim retained the CPU front");
                });
                if (!rebuilt.await(10, TimeUnit.SECONDS)) throw new AssertionError("No front after background trim");
                int revived = readWindow(test, activity, root, false);
                if (Math.abs(revived - faded) > 1)
                    throw new AssertionError("Publication did not revive retained consumers " + faded + " -> " + revived);
                ui(test, () -> { opacity[0] = 1f; panel[0].invalidate(); });
                CountDownLatch changed = new CountDownLatch(1);
                ui(test, () -> {
                    MawConfig.setInt("maw_studio_bg_theme", 2);
                    consumers[0].ready = changed;
                    if (MawGlass.studioGlass(consumers[0]) != null) changed.countDown();
                });
                if (!changed.await(10, TimeUnit.SECONDS)) throw new AssertionError("Missing new palette");
                int day = readWindow(test, activity, root);
                if (Math.abs(night - day) < 10)
                    throw new AssertionError("Stationary child retained previous palette " + night + " -> " + day);
            }
            ui(test, () -> {
                ChatGlassChecks.verifyBackdrop(consumers[0]);
                draw(consumers[0]);
            });
        } finally {
            ui(test, () -> {
                if (panel[0] != null) root.removeView(panel[0]);
                for (Probe view : consumers) if (view != null) root.removeView(view);
                MawConfig.setValues(saved);
                MawGlass.invalidateCache();
            });
        }
    }

    /** Inspect the hardware composition after the window has advanced its shared node.
     * The second pass deliberately leaves the child's display list intact. */
    private static int readWindow(Instrumentation test, Activity activity, View root) throws Exception {
        return readWindow(test, activity, root, true);
    }

    private static int readWindow(Instrumentation test, Activity activity, View root,
                                  boolean updateProducer) throws Exception {
        CountDownLatch commit = new CountDownLatch(1);
        ui(test, () -> {
            if (updateProducer) MawGlass.updateGlassBackdrop(root);
            root.getViewTreeObserver().registerFrameCommitCallback(commit::countDown);
            root.invalidate();
        });
        if (!commit.await(10, TimeUnit.SECONDS)) throw new AssertionError("No hardware frame");
        Bitmap pixels = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888);
        CountDownLatch copied = new CountDownLatch(1);
        int[] status = {-1};
        ui(test, () -> PixelCopy.request(activity.getWindow(), pixels, result -> {
            status[0] = result;
            copied.countDown();
        }, new Handler(Looper.getMainLooper())));
        if (!copied.await(10, TimeUnit.SECONDS) || status[0] != PixelCopy.SUCCESS)
            throw new AssertionError("Reading hardware glass failed " + status[0]);
        try {
            int sum = 0;
            for (int y = 20; y < 100; ++y) {
                for (int x = 10; x < 70; ++x) {
                    int color = pixels.getPixel(x, y);
                    if (color == Color.MAGENTA) throw new AssertionError("Glass layer missing");
                    sum += Color.red(color) + Color.green(color) + Color.blue(color);
                }
            }
            return sum / (80 * 60 * 3);
        } finally {
            pixels.recycle();
        }
    }

    private static void draw(View view) {
        Bitmap bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            RectF rect = new RectF(8, 8, 120, 120);
            int save = canvas.getSaveCount();
            if (!MawGlass.paintGlassBackdrop(canvas, view, rect, 44f, .5f)
                    || Math.abs(Color.alpha(bitmap.getPixel(64, 64)) - 128) > 1
                    || bitmap.getPixel(10, 10) != 0)
                throw new AssertionError("Rounded clip or opacity");
            bitmap.eraseColor(0);
            Path path = new Path();
            path.addCircle(64, 64, 32, Path.Direction.CW);
            if (!MawGlass.paintGlassBackdrop(canvas, view, path)
                    || Color.alpha(bitmap.getPixel(64, 64)) != 255
                    || bitmap.getPixel(38, 38) != 0 || canvas.getSaveCount() != save)
                throw new AssertionError("Path clip or leaked canvas state");
            bitmap.eraseColor(0);
            MawConfig.setInt("maw_glass_blur", 0);
            if (MawGlass.paintGlassBackdrop(canvas, view, path)) throw new AssertionError("Blur disabled");
            MawConfig.setInt("maw_glass_blur", 30);
            MawConfig.setBool("maw_glass", false);
            if (MawGlass.paintGlassBackdrop(canvas, view, path) || bitmap.getPixel(64, 64) != 0)
                throw new AssertionError("Glass leaked into a different style");
        } finally {
            bitmap.recycle();
        }
    }

    private static void ui(Instrumentation test, Runnable action) {
        Throwable[] problem = {null};
        test.runOnMainSync(() -> {
            try { action.run(); } catch (Throwable error) { problem[0] = error; }
        });
        if (problem[0] != null) throw new AssertionError(problem[0]);
    }
}
