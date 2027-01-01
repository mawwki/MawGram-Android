package local.mawgram.glass;

import android.animation.AnimatorSet;
import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.PixelCopy;
import android.view.View;
import android.widget.FrameLayout;

import com.exteragram.messenger.maw.MawGlass;
import com.exteragram.messenger.maw.MawConfig;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.ActionBarLayout;
import org.telegram.ui.ActionBar.INavigationLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** PixelCopy checks of committed GPU frames, independent of software View.draw(Canvas). */
public final class NavigationHardwareChecks {
    private static final int SENTINEL = Color.MAGENTA;
    private NavigationHardwareChecks() {}

    public static void run(Instrumentation test, Activity activity, FrameLayout host) throws Exception {
        check(Build.VERSION.SDK_INT >= 29, "hardware checks require frame-commit callbacks (API 29+)");
        int[] previousStyle = {0};
        boolean[] previousAnimations = {false};
        boolean[] previousStatic = {false};
        onMain(test, () -> {
            previousStyle[0] = MawGlass.currentStyleMode();
            previousAnimations[0] = SharedConfig.animationsEnabled();
            previousStatic[0] = MawConfig.boolValue("maw_opt_static_md3e");
            // Paired marker samples need the same wallpaper phase. Live motion is
            // checked separately by Task10IntegrationChecks with per-frame markers.
            MawConfig.setBool("maw_opt_static_md3e", true);
            MawGlass.setStyleMode(0);
            SharedConfig.setAnimationsEnabled(true);
        });
        ArrayList<String> failures = new ArrayList<>();
        try {
            for (boolean closing : new boolean[]{false, true}) {
                Fixture fixture = create(test, activity, host, closing);
                try {
                    for (float progress : NavigationChecks.SAMPLES) {
                        String label = "hardware-" + (closing ? "close-" : "open-") + progress;
                        onMain(test, () -> {
                            Method apply = ActionBarLayout.class.getDeclaredMethod(
                                    "applyMaterialTransition", boolean.class, float.class);
                            apply.setAccessible(true);
                            apply.invoke(fixture.route, !closing, progress);
                        });
                        float red = closing ? 1f - progress : progress;
                        int[] counts = markers(test, activity, fixture, label, red);
                        onMain(test, () -> NavigationChecks.checkLayers(fixture.route, progress, label));
                        if (red >= .1f && counts[1] < 100 || red <= .9f && counts[0] < 100) {
                            failures.add(label + ": page faded too soon, green="
                                    + counts[0] + " red=" + counts[1]);
                        }
                        if (red == 0f && counts[1] >= 60 || red == 1f && counts[0] >= 60) {
                            failures.add(label + ": retired page visible through transparent content");
                        }
                        if (counts[2] > 0) failures.add(label + ": host sentinel visible through page floor");
                    }
                } finally {
                    onMain(test, fixture::close);
                }
            }
            for (boolean resize : new boolean[]{false, true}) {
                Fixture fixture = create(test, activity, host, false);
                try {
                    onMain(test, () -> {
                        Method apply = ActionBarLayout.class.getDeclaredMethod(
                                "applyMaterialTransition", boolean.class, float.class);
                        apply.setAccessible(true);
                        apply.invoke(fixture.route, true, .15f);
                        if (resize) {
                            fixture.route.setLayoutParams(new FrameLayout.LayoutParams(280, 260));
                            fixture.layout(280, 260);
                        } else {
                            fixture.route.onPause();
                            fixture.route.onResume();
                        }
                    });
                    String label = "hardware-settled-" + (resize ? "resize" : "pause");
                    int[] counts = markers(test, activity, fixture, label, 1f);
                    if (counts[0] >= 60 || counts[1] < 100 || counts[2] > 0) {
                        failures.add(label + ": stale/transparent frame, green=" + counts[0]
                                + " red=" + counts[1] + " sentinel=" + counts[2]);
                    }
                    onMain(test, () -> {
                        check(!fixture.route.isTransitionAnimationInProgress(),
                                label + ": animator still owns route");
                        check(((View) field(fixture.route, "containerView")).getLayerType()
                                        == View.LAYER_TYPE_NONE,
                                label + ": cached hardware layer survived settlement");
                    });
                } finally {
                    onMain(test, fixture::close);
                }
            }
            check(failures.isEmpty(), "hardware navigation regressions: " + failures);
        } finally {
            onMain(test, () -> {
                MawGlass.setStyleMode(previousStyle[0]);
                SharedConfig.setAnimationsEnabled(previousAnimations[0]);
                MawConfig.setBool("maw_opt_static_md3e", previousStatic[0]);
            });
        }
    }

    private static Fixture create(Instrumentation test, Activity activity, FrameLayout host,
                                  boolean closing) throws Exception {
        Fixture[] result = {null};
        onMain(test, () -> {
            Fixture fixture = new Fixture(activity, host);
            result[0] = fixture;
            check(fixture.route.addFragmentToStack(fixture.oldPage), "hardware root rejected");
            check(fixture.route.presentFragment(new INavigationLayout.NavigationParams(fixture.newPage)
                    .setNoAnimation(closing)), "hardware top rejected");
            if (closing) fixture.route.closeLastFragment(true);
            AnimatorSet animation = (AnimatorSet) field(fixture.route, "currentAnimation");
            check(animation != null, "hardware material transition missing");
            animation.pause();
            fixture.layout(320, 320);
        });
        return result[0];
    }

    /** Compare opposite marker colors so even a translucent page can be measured over wallpaper. */
    private static int[] markers(Instrumentation test, Activity activity, Fixture fixture,
                                 String label, float redFraction) throws Exception {
        onMain(test, () -> fixture.invert(false));
        Bitmap visible = capture(test, activity, fixture.route, label, true);
        Bitmap inverted = null;
        try {
            save(test, visible, label);
            if (visible.getWidth() == 320) NavigationChecks.checkCoverage(visible, redFraction, label);
            onMain(test, () -> fixture.invert(true));
            inverted = capture(test, activity, fixture.route, label + "-inverted", true);
            save(test, inverted, label + "-inverted");
            if (inverted.getWidth() == 320)
                NavigationChecks.checkCoverage(inverted, 1f - redFraction, label + "-inverted");
            int green = 0, red = 0, sentinel = 0;
            for (int y = 60; y < Math.min(100, visible.getHeight()); y++) {
                for (int x = 40; x < Math.min(240, visible.getWidth()); x++) {
                    if (x > 80 && x < 200) continue;
                    int a = visible.getPixel(x, y), b = inverted.getPixel(x, y);
                    int dr = Color.red(a) - Color.red(b);
                    int dg = Color.green(a) - Color.green(b);
                    if (dg - dr > 18) green++;
                    if (dr - dg > 18) red++;
                    if (redFraction == 1f && dg - dr > 18 && green <= 4)
                        Log.i("MawChecks", label + " unexpected green at " + x + "," + y
                                + " visible=" + Integer.toHexString(a) + " inverted=" + Integer.toHexString(b));
                }
            }
            // This area is outside both markers. PixelCopy returns opaque window pixels,
            // therefore the unique layer beneath the route detects missing route opacity.
            for (int y = 235; y < Math.min(250, inverted.getHeight()); y++) {
                for (int x = 125; x < Math.min(175, inverted.getWidth()); x++) {
                    if (inverted.getPixel(x, y) == SENTINEL) sentinel++;
                }
            }
            Log.i("MawChecks", label + " green=" + green + " red=" + red + " sentinel=" + sentinel);
            return new int[]{green, red, sentinel};
        } finally {
            visible.recycle();
            if (inverted != null) inverted.recycle();
            onMain(test, () -> fixture.invert(false));
        }
    }

    private static Bitmap capture(Instrumentation test, Activity activity, View target,
                                  String label, boolean retryTimeout) throws Exception {
        CountDownLatch committed = new CountDownLatch(1);
        Rect bounds = new Rect();
        onMain(test, () -> {
            check(target.isHardwareAccelerated(), "fixture is not hardware accelerated");
            int[] origin = new int[2];
            target.getLocationInWindow(origin);
            bounds.set(origin[0], origin[1], origin[0] + target.getWidth(),
                    origin[1] + target.getHeight());
            target.getViewTreeObserver().registerFrameCommitCallback(committed::countDown);
            target.invalidate();
        });
        check(committed.await(5, TimeUnit.SECONDS), "GPU frame was not committed");
        Bitmap bitmap = Bitmap.createBitmap(bounds.width(), bounds.height(), Bitmap.Config.ARGB_8888);
        CountDownLatch copied = new CountDownLatch(1);
        int[] status = {-1};
        PixelCopy.request(activity.getWindow(), bounds, bitmap,
                result -> { status[0] = result; copied.countDown(); }, new Handler(Looper.getMainLooper()));
        if (!copied.await(5, TimeUnit.SECONDS) || status[0] != PixelCopy.SUCCESS) {
            bitmap.recycle();
            if (retryTimeout && status[0] == PixelCopy.ERROR_TIMEOUT) {
                // The animator remains paused at this sample. Wait for a new GPU
                // commit at the same progress before retrying the timed-out copy.
                Log.w("MawChecks", label + " PixelCopy timed out, repeating once after a new commit");
                return capture(test, activity, target, label, false);
            }
            throw new AssertionError(label + " PixelCopy failed: " + status[0]);
        }
        return bitmap;
    }

    private static void save(Instrumentation test, Bitmap bitmap, String label) throws Exception {
        File dir = new File(test.getTargetContext().getExternalFilesDir(null), "navigation");
        check(dir.isDirectory() || dir.mkdirs(), "cannot create hardware evidence directory");
        try (FileOutputStream out = new FileOutputStream(new File(dir, label + ".png"))) {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out), "cannot save GPU frame");
        }
    }

    private static final class Fixture {
        final FrameLayout host, floor;
        final ActionBarLayout route;
        final NavigationChecks.Page oldPage = new NavigationChecks.Page(true), newPage = new NavigationChecks.Page(false);
        Fixture(Activity activity, FrameLayout host) {
            this.host = host;
            floor = new FrameLayout(activity);
            floor.setBackgroundColor(SENTINEL);
            host.addView(floor, new FrameLayout.LayoutParams(320, 320));
            route = new ActionBarLayout(activity, false);
            route.setFragmentStack(new ArrayList<>());
            floor.addView(route, new FrameLayout.LayoutParams(320, 320));
            layout(320, 320);
        }
        void layout(int width, int height) {
            route.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            route.layout(0, 0, width, height);
        }
        void invert(boolean value) {
            oldPage.invert(value);
            newPage.invert(value);
        }
        void close() throws Exception {
            Method finish = ActionBarLayout.class.getDeclaredMethod("onAnimationEndCheck", boolean.class);
            finish.setAccessible(true);
            finish.invoke(route, true);
            route.removeAllFragments();
            host.removeView(floor);
        }
    }

    private interface Job { void run() throws Exception; }
    private static void onMain(Instrumentation test, Job job) throws Exception {
        Throwable[] failure = {null};
        test.runOnMainSync(() -> { try { job.run(); } catch (Throwable error) { failure[0] = error; } });
        if (failure[0] instanceof Exception) throw (Exception) failure[0];
        if (failure[0] instanceof Error) throw (Error) failure[0];
        if (failure[0] != null) throw new Exception(failure[0]);
    }
    private static Object field(Object owner, String name) throws Exception {
        Field field = ActionBarLayout.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
