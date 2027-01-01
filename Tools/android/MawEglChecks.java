package local.mawgram.glass;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.media.ImageReader;
import android.os.Looper;
import android.view.Choreographer;
import android.view.Surface;
import android.view.View;

import com.exteragram.messenger.maw.MawStudioGl;
import com.exteragram.messenger.maw.StudioResolution;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import kotlin.Unit;

/** A paused wallpaper may have no later VSYNC on which to retry a lost update. */
public final class MawEglChecks {
    public static void run(Instrumentation test) throws Exception {
        for (int style = 1; style <= 6; style++) {
            verify(test, style, false);
            verify(test, style, true);
        }
        verifyOffscreen(test);
    }

    private static void verifyOffscreen(Instrumentation test) throws Exception {
        View[] owner = {null};
        test.runOnMainSync(() -> owner[0] = new View(test.getTargetContext()));
        try {
            Bitmap first = render(test, owner[0], 0xff113388);
            int generation = first.getGenerationId();
            render(test, owner[0], 0xff554433);
            Bitmap third = render(test, owner[0], 0xff772233);
            if (first == third || first.isRecycled() || first.getGenerationId() != generation) {
                throw new AssertionError("Displayed EGL bitmap overwritten by later swap");
            }
            // The owner is detached. A foreground trim must evict its front immediately.
            test.runOnMainSync(() -> MawStudioGl.INSTANCE.trimMemory(false));
            if (render(test, owner[0], 0xff772233) == third) {
                throw new AssertionError("Detached EGL owner retained its front after trim");
            }
        } finally {
            test.runOnMainSync(() -> MawStudioGl.INSTANCE.trimMemory(false));
        }
    }

    private static Bitmap render(Instrumentation test, View view, int accent) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        Bitmap[] front = {null};
        Canvas recorder = new Canvas() {
            @Override public void drawBitmap(Bitmap bitmap, Rect src, RectF dst, Paint paint) {
                front[0] = bitmap;
            }
        };
        StudioResolution resolution = new StudioResolution();
        Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
            @Override public void doFrame(long time) {
                if (MawStudioGl.INSTANCE.draw(recorder, 96, 144, accent, false, 1, 0, view,
                        MawStudioGl.PREVIEW, resolution, true)) {
                    done.countDown();
                } else {
                    Choreographer.getInstance().postFrameCallback(this);
                }
            }
        };
        test.runOnMainSync(() -> Choreographer.getInstance().postFrameCallback(frame));
        try {
            if (!done.await(10, TimeUnit.SECONDS) || front[0] == null) {
                throw new AssertionError("Missing offscreen EGL frame");
            }
            return front[0];
        } finally {
            test.runOnMainSync(() -> Choreographer.getInstance().removeFrameCallback(frame));
        }
    }

    private static void verify(Instrumentation test, int style, boolean destroyDuringSubmit) throws Exception {
        int width = 96, height = 144;
        int first = 0xff4488cc, last = 0xffaa4422;
        CountDownLatch done = new CountDownLatch(1);
        ArrayList<Integer> shown = new ArrayList<>();
        MawStudioGl.Window[] window = { null };
        // Each reader owns the Surface and can accept both swaps without a UI consumer.
        try (ImageReader reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)) {
            Surface surface = reader.getSurface();
            try {
                test.runOnMainSync(() -> {
                    window[0] = new MawStudioGl.Window(surface, () -> {
                        shown.add(0);
                        done.countDown();
                        return Unit.INSTANCE;
                    }, (w, h, design, accent, dark, phase) -> {
                        boolean valid = Looper.myLooper() == Looper.getMainLooper() &&
                                w == width && h == height && design == style && dark == (accent == last)
                                && phase == (accent == last ? .75f : .25f);
                        shown.add(valid ? accent : -1);
                        if (accent == last) done.countDown();
                        return Unit.INSTANCE;
                    });
                    window[0].draw(width, height, style, first, false, .25f);
                    window[0].draw(width, height, style, 0xff339977, false, .5f);
                    window[0].draw(width, height, style, last, true, .75f);
                    if (destroyDuringSubmit) window[0].close();
                });
                if (!destroyDuringSubmit && !done.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("Missing last EGL swap for Studio " + style);
                }
            } finally {
                test.runOnMainSync(() -> {
                    window[0].close();
                    window[0].close();
                    window[0].draw(width, height, style, 0xff112233, true, 1f);
                });
            }
            // close() has drained EGL. Run past any publication queued by its final swap.
            test.runOnMainSync(() -> {});
            if (!surface.isValid()) throw new AssertionError("EGL released the caller's Surface");
            if (destroyDuringSubmit ? !shown.isEmpty() : !shown.equals(Arrays.asList(first, last))) {
                throw new AssertionError("Unexpected EGL callbacks for Studio " + style + " " + shown);
            }
        }
    }
}
