package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentCallbacks2;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawGlass;
import com.exteragram.messenger.maw.MawMemoryCache;
import com.exteragram.messenger.maw.MawStudioBackdrop;

import org.telegram.ui.Components.SizeNotifierFrameLayout;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Full display composition, including the separate wallpaper Surface and the UI above it. */
public final class Task9IntegrationChecks {
    private static final int PREVIOUS = Color.MAGENTA;
    private static final int TELEGRAM = 0xff238453;
    private static final int FOREGROUND = 0xff00ffff;
    private static final int STUDIO = 0;
    private static final int APPEARING = 1;
    private static final int FADING_STATIC = 2;
    private static final float TRANSITION_ALPHA = .65f;
    private static final String STYLE = "maw_studio_bg_style";
    private static final String SPEED = "maw_studio_bg_speed";
    private static final String THEME = "maw_studio_bg_theme";
    private static final String ACCENT = "maw_studio_bg_accent";
    private static final String SMART_CACHE = "maw_smart_cache_enabled";

    private Task9IntegrationChecks() {}

    public static void run(Instrumentation test, Activity activity) throws Exception {
        check(Build.VERSION.SDK_INT >= 29, "Frame commit checks require API 29+");
        LinkedHashMap<String, Object> saved = new LinkedHashMap<>();
        FrameLayout[] holder = new FrameLayout[1];
        SizeNotifierFrameLayout[] content = new SizeNotifierFrameLayout[1];
        ViewTreeObserver.OnPreDrawListener[] legacy = new ViewTreeObserver.OnPreDrawListener[1];
        try {
            ui(test, () -> {
                for (String key : new String[]{"maw_glass", "maw_base_md3", "md3", "md3_rounded_selection",
                        "md3_floating_field", "md3_expressive", "maw_video_bg_enabled", "maw_glass_unified_bg",
                        STYLE, SPEED, THEME, SMART_CACHE}) {
                    saved.put(key, MawConfig.isBoolKey(key) ? MawConfig.boolValue(key) : MawConfig.intValue(key));
                }
                saved.put(ACCENT, MawConfig.stringValue(ACCENT));
                // This probe distinguishes missing pixels by sentinel colours. Dark
                // Studio legitimately includes near-black pixels; its composition is
                // checked against the actual buffer in Task10IntegrationChecks.
                MawConfig.setInt(THEME, 2);
                MawConfig.setString(ACCENT, "#7CC6E8");
                MawConfig.setBool("maw_video_bg_enabled", false);
                MawConfig.setBool("maw_glass_unified_bg", true);
                MawConfig.setInt(SPEED, 0);
                MawConfig.setInt(STYLE, 0);
                MawGlass.setStyleMode(MawGlass.STYLE_TELEGRAM);
                ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
                FrameLayout previous = holder[0] = new FrameLayout(activity);
                previous.setBackgroundColor(PREVIOUS);
                // Supply a per-chat wallpaper, just as ChatActivity's theme delegate does.
                // The base layout refreshes the app-wide wallpaper on every static draw.
                ColorDrawable wallpaper = new ColorDrawable(TELEGRAM);
                SizeNotifierFrameLayout chat = content[0] = new SizeNotifierFrameLayout(activity) {
                    @Override protected Drawable getNewDrawable() { return wallpaper; }
                    @Override protected boolean getNewDrawableMotion() { return false; }
                };
                chat.setBackgroundImage(wallpaper, false);
                View marker = new View(activity);
                marker.setBackgroundColor(FOREGROUND);
                chat.addView(marker, new FrameLayout.LayoutParams(48, 48, Gravity.CENTER));
                chat.setAlpha(TRANSITION_ALPHA);
                previous.addView(chat, new FrameLayout.LayoutParams(-1, -1));
                decor.addView(previous, new FrameLayout.LayoutParams(
                        decor.getWidth() * 3 / 4, decor.getHeight() * 2 / 3, Gravity.CENTER));
            });
            SizeNotifierFrameLayout chat = content[0];
            verifyDisplay(test, holder[0], FADING_STATIC, "static reference at the same alpha");
            for (int style : new int[]{1, 6}) {
                CountDownLatch ready = new CountDownLatch(1);
                AtomicInteger callbacks = new AtomicInteger();
                boolean[] onMain = new boolean[1];
                ui(test, () -> {
                    holder[0].setBackgroundColor(PREVIOUS);
                    chat.setAlpha(0f);
                    MawConfig.setInt(STYLE, style);
                    MawGlass.setStyleMode(0);
                    check(MawGlass.studioBackground(), "Studio disabled in the chat fixture");
                    chat.invalidateBackground();
                    Runnable presented = () -> {
                        onMain[0] = Looper.myLooper() == Looper.getMainLooper();
                        callbacks.incrementAndGet();
                        ready.countDown();
                    };
                    // Compile the same probe against the previous Full APK for the regression run.
                    try {
                        boolean pending = (boolean) MawStudioBackdrop.class
                                .getMethod("awaitStudioFrame", Runnable.class)
                                .invoke(chat.backgroundView, presented);
                        check(pending || callbacks.get() == 1, "Cold wallpaper skipped the first frame barrier");
                    } catch (NoSuchMethodException missing) {
                        // Baseline APK. Observe whether the old producer actually submitted a
                        // frame behind the transparent page, without forcing it to render.
                        ViewGroup backdrop = (ViewGroup) chat.backgroundView;
                        legacy[0] = () -> {
                            if (ready.getCount() != 0 && backdrop.getChildCount() == 1
                                    && backdrop.getChildAt(0) instanceof TextureView) {
                                TextureView texture = (TextureView) backdrop.getChildAt(0);
                                if (texture.isAvailable() && texture.getSurfaceTexture().getTimestamp() > 0) {
                                    presented.run();
                                }
                            }
                            return true;
                        };
                        backdrop.getViewTreeObserver().addOnPreDrawListener(legacy[0]);
                    }
                });
                check(ready.await(10, TimeUnit.SECONDS),
                        "First frame blocked by transparent ancestor, style " + style);
                ui(test, () -> {
                    check(chat.getAlpha() == 0f && onMain[0] && callbacks.get() == 1,
                            "Wrong first frame callback owner/count");
                    ViewGroup backdrop = (ViewGroup) chat.backgroundView;
                    check(backdrop.getChildCount() == 1 && StudioTarget.surface(StudioTarget.view(backdrop)).isValid(),
                            "First frame signaled without a valid wallpaper Surface");
                });
                verifyDisplay(test, holder[0], PREVIOUS, "hidden chat, style " + style);
                ui(test, () -> {
                    // The previous page stays opaque while the chat fades in above it.
                    chat.setAlpha(TRANSITION_ALPHA);
                    chat.setScaleX(.99f);
                    chat.setScaleY(.99f);
                });
                verifyDisplay(test, holder[0], APPEARING, "opening chat, style " + style);
                ui(test, () -> {
                    chat.setAlpha(1f);
                    chat.setScaleX(1f);
                    chat.setScaleY(1f);
                });
                verifyDisplay(test, holder[0], STUDIO, "visible chat, style " + style);
                if (style == 1) verifyTrim(test, holder[0], chat);
                ui(test, () -> {
                    MawConfig.setInt(STYLE, 0);
                    MawGlass.setStyleMode(MawGlass.STYLE_TELEGRAM);
                    chat.invalidateBackground();
                });
                verifyDisplay(test, holder[0], TELEGRAM, "static wallpaper after style " + style);
                ui(test, () -> check(((ViewGroup) chat.backgroundView).getChildCount() == 0,
                        "Retired Studio surface still attached after style " + style));
                check(callbacks.get() == 1, "Retired first frame callback invoked again");
            }
        } finally {
            ui(test, () -> {
                if (holder[0] != null && holder[0].getParent() instanceof ViewGroup) {
                    if (legacy[0] != null) {
                        holder[0].getViewTreeObserver().removeOnPreDrawListener(legacy[0]);
                    }
                    ((ViewGroup) holder[0].getParent()).removeView(holder[0]);
                }
                MawConfig.setValues(saved);
                MawGlass.syncMd3Palette();
                MawGlass.notifyStyleChanged();
            });
        }
    }

    @SuppressWarnings("deprecation")
    private static void verifyTrim(Instrumentation test, FrameLayout fixture, SizeNotifierFrameLayout chat)
            throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        ui(test, () -> {
            chat.setAlpha(0f);
            ViewGroup backdrop = (ViewGroup) chat.backgroundView;
            View previous = StudioTarget.view(backdrop);
            boolean smartCacheEnabled = MawConfig.smartCacheEnabled();
            MawConfig.setBool(SMART_CACHE, false);
            try {
                MawMemoryCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE);
                check(StudioTarget.surface(previous) == null || !StudioTarget.surface(previous).isValid(),
                        "Disabling smart cache left a background Surface alive under memory pressure");
            } finally {
                MawConfig.setBool(SMART_CACHE, smartCacheEnabled);
                MawMemoryCache.onForeground();
            }
            chat.invalidateBackground();
            boolean pending = (boolean) MawStudioBackdrop.class.getMethod("awaitStudioFrame", Runnable.class)
                    .invoke(backdrop, (Runnable) ready::countDown);
            check(pending, "Trimmed chat reused a stale first frame");
        });
        check(ready.await(10, TimeUnit.SECONDS), "No wallpaper after background trim");
        ui(test, () -> chat.setAlpha(1f));
        verifyDisplay(test, fixture, STUDIO, "restored chat after background trim");
    }

    private static void verifyDisplay(Instrumentation test, View fixture, int expected, String stage)
            throws Exception {
        int[] bounds = new int[4];
        CountDownLatch committed = new CountDownLatch(1);
        ui(test, () -> {
            fixture.getViewTreeObserver().registerFrameCommitCallback(committed::countDown);
            fixture.invalidate();
        });
        check(committed.await(5, TimeUnit.SECONDS), "No UI frame committed for " + stage);
        ui(test, () -> {
            fixture.getLocationOnScreen(bounds);
            bounds[2] = fixture.getWidth();
            bounds[3] = fixture.getHeight();
        });
        // Window PixelCopy omits separate SurfaceView layers. Inspect the final composition.
        Bitmap display = test.getUiAutomation().takeScreenshot();
        check(display != null, "Display capture failed for " + stage);
        try {
            int cx = bounds[0] + bounds[2] / 2, cy = bounds[1] + bounds[3] / 2;
            int marker = display.getPixel(cx, cy);
            int alpha = Math.round(255 * TRANSITION_ALPHA);
            int expectedMarker = expected == APPEARING || expected == FADING_STATIC ? Color.rgb(255 - alpha, alpha, 255)
                    : expected == PREVIOUS ? PREVIOUS : FOREGROUND;
            check(near(marker, expectedMarker),
                    "Incorrect foreground during " + stage + ", pixel=" + Integer.toHexString(marker));
            HashSet<Integer> colors = new HashSet<>();
            int samples = 0, incorrect = 0;
            StringBuilder mismatches = new StringBuilder();
            int reference = expected == FADING_STATIC ? Color.rgb(
                    255 - alpha + Math.round(Color.red(TELEGRAM) * TRANSITION_ALPHA),
                    Math.round(Color.green(TELEGRAM) * TRANSITION_ALPHA),
                    255 - alpha + Math.round(Color.blue(TELEGRAM) * TRANSITION_ALPHA)) : expected;
            for (int y = bounds[1] + 24; y < bounds[1] + bounds[3] - 24; y += 7) {
                for (int x = bounds[0] + 24; x < bounds[0] + bounds[2] - 24; x += 7) {
                    if (Math.abs(x - cx) < 32 && Math.abs(y - cy) < 32) continue;
                    int pixel = display.getPixel(x, y);
                    colors.add(pixel);
                    samples++;
                    boolean lostUnderlay = expected == APPEARING && (Color.red(pixel) < 255 - alpha - 3
                            || Color.blue(pixel) < 255 - alpha - 3 || Color.green(pixel) > alpha + 3);
                    if (expected == PREVIOUS || expected == TELEGRAM || expected == FADING_STATIC ? !near(pixel, reference)
                            : lostUnderlay || near(pixel, PREVIOUS) || near(pixel, Color.BLACK) || near(pixel, TELEGRAM)) {
                        incorrect++;
                        if (incorrect <= 8) mismatches.append(x).append('/').append(y).append('=')
                                .append(Integer.toHexString(pixel)).append(' ');
                    }
                }
            }
            if (incorrect > 0) android.util.Log.i("MawChecks", stage + " mismatches " + mismatches
                    + " globalDark=" + MawGlass.isDarkTheme() + " theme=" + MawConfig.intValue("maw_studio_bg_theme")
                    + " accent=" + MawConfig.stringValue("maw_studio_bg_accent"));
            check(samples > 100 && incorrect == 0 && (expected != STUDIO || colors.size() > 8),
                    stage + ": incorrect pixels=" + incorrect + "/" + samples + ", distinct=" + colors.size());
        } finally {
            display.recycle();
        }
    }

    private static boolean near(int a, int b) {
        return Math.abs(Color.red(a) - Color.red(b)) <= 3 && Math.abs(Color.green(a) - Color.green(b)) <= 3
                && Math.abs(Color.blue(a) - Color.blue(b)) <= 3;
    }

    private interface CheckedAction { void run() throws Exception; }

    private static void ui(Instrumentation test, CheckedAction action) throws Exception {
        Throwable[] problem = new Throwable[1];
        test.runOnMainSync(() -> {
            try { action.run(); } catch (Throwable error) { problem[0] = error; }
        });
        if (problem[0] != null) throw new Exception("Chat composition fixture", problem[0]);
    }

    private static void check(boolean condition, String error) {
        if (!condition) throw new AssertionError(error);
    }
}
