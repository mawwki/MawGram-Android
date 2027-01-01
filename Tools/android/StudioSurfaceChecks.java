package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentCallbacks2;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;
import android.view.PixelCopy;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawFrameClock;
import com.exteragram.messenger.maw.MawGlass;
import com.exteragram.messenger.maw.MawMemoryCache;
import com.exteragram.messenger.maw.MawStudioBackdrop;
import com.exteragram.messenger.maw.MawStudioGl;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import kotlin.Unit;

/** Exercise the EGL producer separately from final Window + SurfaceFlinger composition. */
public final class StudioSurfaceChecks {
    private static final String STYLE = "maw_studio_bg_style";
    private static final String SPEED = "maw_studio_bg_speed";
    private static final String ACCENT = "maw_studio_bg_accent";
    private static final String THEME = "maw_studio_bg_theme";
    private final Instrumentation test;
    private final Activity activity;
    private final Bundle result;
    private MawStudioBackdrop backdrop;
    private final Rect lastBuffer = new Rect();

    private StudioSurfaceChecks(Instrumentation test, Activity activity, Bundle result) {
        this.test = test;
        this.activity = activity;
        this.result = result;
    }

    public static void run(Instrumentation test, Activity activity, Bundle result) throws Exception {
        new StudioSurfaceChecks(test, activity, result).verify();
    }

    /** Keep real SurfaceView/Window checks independent of ImageReader interoperability. */
    public static void runWindow(Instrumentation test, Activity activity, Bundle result) throws Exception {
        new StudioSurfaceChecks(test, activity, result).verifyWindow();
    }

    private interface Job { void run() throws Exception; }

    private void ui(Job job) throws Exception {
        Throwable[] problem = {null};
        test.runOnMainSync(() -> {
            try { job.run(); } catch (Throwable error) { problem[0] = error; }
        });
        if (problem[0] != null) throw new Exception("Studio wallpaper", problem[0]);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private View surface() {
        return StudioTarget.view(backdrop);
    }

    private void frames(int count) throws Exception {
        CountDownLatch latch = new CountDownLatch(count);
        ui(() -> Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override public void doFrame(long nanos) {
                latch.countDown();
                if (latch.getCount() > 0) Choreographer.getInstance().postFrameCallback(this);
            }
        }));
        check(latch.await(10, TimeUnit.SECONDS), "Display callback stalled");
    }

    private void configure(int style, int theme, String accent) throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        ui(() -> {
            MawConfig.setInt(STYLE, style);
            MawConfig.setInt(THEME, theme);
            MawConfig.setString(ACCENT, accent);
            backdrop.invalidate();
            Runnable callback = ready::countDown;
            boolean pending = (boolean) MawStudioBackdrop.class.getMethod("awaitStudioFrame", Runnable.class)
                    .invoke(backdrop, callback);
            if (!pending) callback.run();
        });
        check(ready.await(10, TimeUnit.SECONDS), "First swap stalled for Studio " + style);
        ui(() -> check(StudioTarget.surface(surface()) != null && StudioTarget.surface(surface()).isValid(), "Invalid EGL target"));
    }

    /** The Surface can be recreated while its View stays attached to the same window. */
    private void verifyClockLifecycle() throws Exception {
        class Probe extends View implements MawFrameClock.Renderer {
            long last;
            int count;
            Probe() { super(activity); }
            @Override public void renderFrame(long time) {
                last = time;
                count++;
            }
        }
        ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
        Probe[] probe = new Probe[1];
        try {
            ui(() -> decor.addView(probe[0] = new Probe(), new FrameLayout.LayoutParams(16, 16)));
            frames(2);
            ui(() -> {
                MawFrameClock.request(probe[0]);
                MawFrameClock.cancel(probe[0]);
            });
            frames(2);
            ui(() -> {
                check(probe[0].count == 0, "Retired Surface received a frame");
                MawFrameClock.request(probe[0]);
                MawFrameClock.request(probe[0]);
            });
            frames(2);
            ui(() -> check(probe[0].count == 1 && probe[0].last > 0, "Expected one VSYNC on reattach"));
        } finally {
            ui(() -> { if (probe[0] != null) decor.removeView(probe[0]); });
        }
    }

    private Bitmap copySurface() throws Exception {
        int[] code = {-1};
        Bitmap image = Bitmap.createBitmap(108, 228, Bitmap.Config.ARGB_8888);
        CountDownLatch copied = new CountDownLatch(1);
        Rect previous = new Rect(lastBuffer);
        ui(() -> {
            View target = surface();
            lastBuffer.set(StudioTarget.buffer(target));
            Runnable read = () -> PixelCopy.request(StudioTarget.surface(target), image, status -> {
                code[0] = status;
                copied.countDown();
            }, new Handler(Looper.getMainLooper()));
            // Adaptive resolution can replace the buffer between samples. A display
            // VSYNC does not guarantee that EGL has swapped at the new size yet.
            // Hidden samples must remain passive so the test can detect a running producer.
            if (backdrop.getAlpha() > 0f && !previous.isEmpty() && !previous.equals(lastBuffer)
                    && (boolean) MawStudioBackdrop.class.getMethod("awaitStudioFrame", Runnable.class)
                    .invoke(backdrop, read)) return;
            read.run();
        });
        check(copied.await(5, TimeUnit.SECONDS) && code[0] == PixelCopy.SUCCESS,
                "Cannot read Studio Surface, code=" + code[0] + ", buffers=" + previous + " -> " + lastBuffer);
        return image;
    }

    private int fingerprint() throws Exception {
        Bitmap image = copySurface();
        try {
            HashSet<Integer> colors = new HashSet<>();
            int hash = 1;
            for (int y = 4; y < image.getHeight(); y += 7) {
                for (int x = 4; x < image.getWidth(); x += 7) {
                    int pixel = image.getPixel(x, y);
                    colors.add(pixel);
                    hash = hash * 31 + pixel;
                }
            }
            check(colors.size() > 8, "Empty Studio frame");
            return hash;
        } finally { image.recycle(); }
    }

    private void confirmUnchangedSurface() throws Exception {
        CountDownLatch restored = new CountDownLatch(1);
        ui(() -> {
            View view = surface();
            int width = view instanceof android.view.TextureView ? view.getWidth() : StudioTarget.buffer(view).width();
            int height = view instanceof android.view.TextureView ? view.getHeight() : StudioTarget.buffer(view).height();
            android.util.Log.i("MawChecks", "repeat-size before " + surfaceState());
            check(!backdrop.awaitStudioFrame(() -> {}), "Wallpaper was not ready before repeated size callback: " + surfaceState());
            StudioTarget.changed(view, width, height);
            android.util.Log.i("MawChecks", "repeat-size after " + surfaceState());
            boolean pending = (boolean) MawStudioBackdrop.class.getMethod("awaitStudioFrame", Runnable.class)
                    .invoke(backdrop, (Runnable) () -> {});
            check(!pending, "Repeat size callback discarded the stationary wallpaper");
            // A stale resize is superseded before the native surface actually changes.
            StudioTarget.changed(view, width + 1, height);
            check(backdrop.awaitStudioFrame(restored::countDown), "Obsolete size exposed during navigation");
            StudioTarget.changed(view, width, height);
        });
        check(restored.await(10, TimeUnit.SECONDS), "Lost stationary frame when resize reversed");
    }

    private void verifyStationaryResolution() throws Exception {
        int[] extent = new int[2];
        ui(() -> {
            extent[0] = StudioTarget.buffer(surface()).width();
            extent[1] = StudioTarget.buffer(surface()).height();
        });
        for (int i = 0; i < 9; i++) {
            frames(12);
            configure(i % 2 + 1, 2, "#7CC6E8");
            ui(() -> {
                android.util.Log.i("MawChecks", "stationary style " + surfaceState());
                check(StudioTarget.buffer(surface()).width() == extent[0]
                                && StudioTarget.buffer(surface()).height() == extent[1],
                        "Stationary design switches reduced wallpaper resolution: " + surfaceState());
            });
        }
        configure(1, 2, "#7CC6E8");
        result.putString("stationary-resolution", "9 design swaps at speed zero retain the original buffer size");
    }

    private String surfaceState() throws Exception {
        Object target = surface();
        StringBuilder state = new StringBuilder();
        for (String name : new String[]{"targetWidth", "targetHeight", "bufferWidth", "bufferHeight", "frontStyle"}) {
            java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            state.append(name).append('=').append(field.get(target)).append(' ');
        }
        return state + "holder=" + StudioTarget.buffer(surface());
    }

    /** The native producer can already have a different extent from the last layout request. */
    private void verifyFirstViewport() throws Exception {
        int cold = firstFrameHash(192, 288);
        ui(() -> MawStudioGl.INSTANCE.trimMemory(false));
        check(cold == firstFrameHash(96, 144), "First frame was scaled or cropped before layout settled");
        result.putString("studio-viewport", "First and settled 96x144 EGL pixels match after navigation trim");
    }

    private int firstFrameHash(int requestWidth, int requestHeight) throws Exception {
        MawStudioGl.Window[] producer = new MawStudioGl.Window[1];
        int[] size = new int[2];
        CountDownLatch swapped = new CountDownLatch(1);
        try (ImageReader reader = ImageReader.newInstance(96, 144, PixelFormat.RGBA_8888, 2)) {
            try {
                ui(() -> {
                    producer[0] = new MawStudioGl.Window(reader.getSurface(), () -> {
                        swapped.countDown();
                        return Unit.INSTANCE;
                    }, (width, height, style, accent, dark, phase) -> {
                        size[0] = width;
                        size[1] = height;
                        swapped.countDown();
                        return Unit.INSTANCE;
                    });
                    producer[0].draw(requestWidth, requestHeight, 1, 0xff7cc6e8, false, 0f);
                });
                check(swapped.await(10, TimeUnit.SECONDS), "First viewport never presented");
                check(size[0] == 96 && size[1] == 144,
                        "First swap used stale layout " + size[0] + "x" + size[1] + " for a 96x144 Surface");
                try (Image image = reader.acquireNextImage()) {
                    check(image != null, "First swap signaled without an image");
                    Image.Plane plane = image.getPlanes()[0];
                    ByteBuffer bytes = plane.getBuffer();
                    HashSet<Integer> colors = new HashSet<>();
                    int hash = 1;
                    for (int y = 2; y < image.getHeight(); y += 5) {
                        for (int x = 2; x < image.getWidth(); x += 5) {
                            int pixel = bytes.getInt(y * plane.getRowStride() + x * plane.getPixelStride());
                            colors.add(pixel);
                            hash = hash * 31 + pixel;
                        }
                    }
                    String details = "request=" + requestWidth + "x" + requestHeight
                            + " image=" + image.getWidth() + "x" + image.getHeight()
                            + " format=" + image.getFormat() + " crop=" + image.getCropRect()
                            + " timestamp=" + image.getTimestamp()
                            + " rowStride=" + plane.getRowStride() + " pixelStride=" + plane.getPixelStride()
                            + " buffer=" + bytes.position() + "/" + bytes.limit()
                            + " colors=" + colors.size() + " samples="
                            + colors.stream().limit(8).map(Integer::toHexString)
                                    .collect(java.util.stream.Collectors.joining(","));
                    android.util.Log.i("MawChecks", "First EGL buffer " + details);
                    check(colors.size() > 8, "Missing pixels in first EGL buffer: " + details);
                    return hash;
                }
            } finally {
                ui(() -> { if (producer[0] != null) producer[0].close(); });
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void pendingNavigation(boolean trim) throws Exception {
        CountDownLatch resumed = new CountDownLatch(1);
        ui(() -> {
            backdrop.setAlpha(0f);
            MawConfig.setInt(STYLE, trim ? 2 : 3);
            boolean pending = (boolean) MawStudioBackdrop.class.getMethod("awaitStudioFrame", Runnable.class)
                    .invoke(backdrop, (Runnable) resumed::countDown);
            check(pending, "Stale style returned while opening the chat");
            if (trim) {
                MawMemoryCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE);
                MawMemoryCache.onForeground();
            } else {
                MawConfig.setInt(STYLE, 0);
            }
            backdrop.invalidate();
        });
        check(resumed.await(10, TimeUnit.SECONDS), "Navigation blocked by " + (trim ? "trim" : "style switch"));
        ui(() -> {
            if (trim) check(StudioTarget.surface(surface()) != null && StudioTarget.surface(surface()).isValid(), "Premature callback on trim");
            else check(backdrop.getChildCount() == 0, "Disabled surface retained");
        });
    }

    private void verifyGeometry() {
        View target = surface();
        Matrix global = new Matrix(), root = new Matrix(), inverse = new Matrix();
        target.transformMatrixToGlobal(global);
        // The View hierarchy transform omits the separate RenderNode animation
        // matrix. Apply the actual local correction before mapping to window space.
        Matrix animation = target.getAnimationMatrix();
        if (animation != null) global.preConcat(animation);
        target.getRootView().transformMatrixToGlobal(root);
        check(root.invert(inverse), "Singular root");
        global.postConcat(inverse);
        float[] p = {0,0,target.getWidth(),0,0,target.getHeight(),target.getWidth(),target.getHeight()};
        global.mapPoints(p);
        float w = target.getRootView().getWidth(), h = target.getRootView().getHeight();
        float[] expected = {0,0,w,0,0,h,w,h};
        for (int i = 0; i < p.length; i++)
            check(Math.abs(p[i] - expected[i]) < 2f, "Unanchored surface at " + i + " = " + p[i]);
    }

    private Bitmap display() throws Exception {
        CountDownLatch commit = new CountDownLatch(1);
        ui(() -> {
            backdrop.getViewTreeObserver().registerFrameCommitCallback(commit::countDown);
            backdrop.invalidate();
        });
        check(commit.await(5, TimeUnit.SECONDS), "No committed display frame");
        Bitmap output = test.getUiAutomation().takeScreenshot();
        check(output != null, "Display unavailable");
        return output;
    }

    private void transforms() throws Exception {
        Bitmap fixed = display();
        try {
            ui(() -> {
                verifyGeometry();
                backdrop.setRotation(7f);
                backdrop.setScaleX(.93f);
                backdrop.setScaleY(1.04f);
                backdrop.setTranslationX(22);
                backdrop.setTranslationY(36);
            });
            frames(3);
            ui(this::verifyGeometry);
            Bitmap rotated = display();
            try {
                long error = 0;
                int samples = 0;
                HashSet<Integer> colors = new HashSet<>();
                for (int y = 250; y < Math.min(700, fixed.getHeight() - 20); y += 5) {
                    for (int x = 200; x < Math.min(350, fixed.getWidth() - 20); x += 5) {
                        int a = fixed.getPixel(x, y), b = rotated.getPixel(x, y);
                        error += Math.abs(Color.red(a)-Color.red(b)) + Math.abs(Color.green(a)-Color.green(b))
                                + Math.abs(Color.blue(a)-Color.blue(b));
                        samples += 3;
                        colors.add(a);
                    }
                }
                double mae = error / (double) samples;
                result.putString("surface-pixels", "Window-aligned pixels after rotation, scale and translation. MAE=" + mae);
                check(colors.size() > 8 && samples > 100 && mae < 4.0, "Transformed wallpaper MAE=" + mae);
            } finally { rotated.recycle(); }
        } finally { fixed.recycle(); }
    }

    private void verify() throws Exception {
        verifyFirstViewport();
        verifyWindow();
    }

    private void verifyWindow() throws Exception {
        verifyClockLifecycle();
        LinkedHashMap<String,Object> saved = new LinkedHashMap<>();
        try {
            ui(() -> {
                for (String key : new String[]{"maw_glass", "maw_base_md3", "md3", "md3_rounded_selection",
                        "md3_floating_field", "md3_expressive", "maw_video_bg_enabled",
                        "maw_anim_enabled", "maw_opt_static_md3e"})
                    saved.put(key, MawConfig.boolValue(key));
                for (String key : new String[]{STYLE, SPEED, THEME}) saved.put(key, MawConfig.intValue(key));
                saved.put(ACCENT, MawConfig.stringValue(ACCENT));
                MawGlass.setStyleMode(0);
                MawConfig.setBool("maw_video_bg_enabled", false);
                MawConfig.setBool("maw_anim_enabled", true);
                MawConfig.setBool("maw_opt_static_md3e", false);
                MawConfig.setInt(SPEED, 0);
                MawConfig.setInt(STYLE, 1);
                backdrop = new MawStudioBackdrop(activity) {
                    @Override protected void onDraw(Canvas canvas) { useStudioTexture(canvas, true); }
                };
                ((ViewGroup)activity.getWindow().getDecorView()).addView(backdrop, new FrameLayout.LayoutParams(432,960));
            });
            frames(4);
            ui(this::surface);
            HashSet<Integer> styles = new HashSet<>();
            for (int i = 1; i <= 6; i++) {
                configure(i, 2, "#7CC6E8");
                styles.add(fingerprint());
            }
            check(styles.size() == 6, "Stale Studio design after switch");
            configure(1, 1, "#E88B6A");
            int dark = fingerprint();
            check(!styles.contains(dark), "Custom accent and theme did not reach EGL");
            configure(1, 2, "#7CC6E8");
            verifyStationaryResolution();
            confirmUnchangedSurface();
            transforms();
            result.putString("backdrop", "6/6 distinct SurfaceView wallpapers, theme and accent changed");
            ui(() -> {
                backdrop.setScaleX(1); backdrop.setScaleY(1); backdrop.setRotation(0);
                backdrop.setTranslationX(0); backdrop.setTranslationY(0);
                MawConfig.setInt(SPEED, 100);
                backdrop.invalidate();
            });
            int moving = fingerprint();
            frames(25);
            check(moving != fingerprint(), "Animation stopped");
            ui(() -> backdrop.setAlpha(0f));
            frames(15);
            int hidden = fingerprint();
            frames(25);
            check(hidden == fingerprint(), "Hidden producer still drawing");
            ui(() -> { backdrop.setAlpha(1f); backdrop.invalidate(); });
            frames(25);
            check(hidden != fingerprint(), "Producer did not wake");
            result.putString("surface", "GLES2 swaps active, paused at zero opacity, resumed");
            pendingNavigation(true);
            pendingNavigation(false);
        } finally {
            ui(() -> {
                if (backdrop != null && backdrop.getParent() instanceof ViewGroup)
                    ((ViewGroup)backdrop.getParent()).removeView(backdrop);
                MawConfig.setValues(saved);
                MawGlass.syncMd3Palette();
            });
        }
    }
}
