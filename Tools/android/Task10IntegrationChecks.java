package local.mawgram.glass;

import android.animation.AnimatorSet;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawGlass;
import com.exteragram.messenger.maw.MawStudio;
import com.exteragram.messenger.maw.MawStudioBackdrop;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarLayout;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.SizeNotifierFrameLayout;
import org.telegram.ui.TopicsFragment;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Cross-check the first EGL buffer and the complete Window + SurfaceFlinger composition. API 29+. */
public final class Task10IntegrationChecks {
    private static final String STYLE = "maw_studio_bg_style";
    private static final String SPEED = "maw_studio_bg_speed";
    private static final int PAGE = Color.MAGENTA;
    private final Instrumentation test;
    private final Activity activity;
    private final Field animation = ActionBarLayout.class.getDeclaredField("currentAnimation");
    private final Method transition = ActionBarLayout.class.getDeclaredMethod(
            "applyMaterialTransition", boolean.class, float.class);
    private ActionBarLayout route;
    private View frameTag;
    private int submission;
    private final int[] tagLocation = new int[2];
    private int tagColor;
    private final Rect bounds = new Rect();
    private Bitmap first;
    private boolean frozenCheck;

    private Task10IntegrationChecks(Instrumentation test, Activity activity) throws Exception {
        this.test = test;
        this.activity = activity;
        animation.setAccessible(true);
        transition.setAccessible(true);
    }

    public static void run(Instrumentation test, Activity activity) throws Exception {
        new Task10IntegrationChecks(test, activity).verify();
    }

    public static void runFrozen(Instrumentation test, Activity activity) throws Exception {
        // Navigation now keeps the common scene live instead of replacing it with a frozen sample.
        Task13Checks.run(test, activity, "motion13");
        new Task10IntegrationChecks(test, activity).verify();
    }

    public static void runCustom(Instrumentation test, Activity activity) throws Exception {
        Task10IntegrationChecks checks = new Task10IntegrationChecks(test, activity);
        checks.ui(() -> checks.verifyCustom(true));
        checks.ui(() -> checks.verifyCustom(false));
    }

    private static final class Previous extends BaseFragment {
        @Override public ActionBar createActionBar(Context context) { return null; }
        @Override public View createView(Context context) {
            fragmentView = new View(context);
            fragmentView.setBackgroundColor(PAGE);
            return fragmentView;
        }
    }

    // Leave the message loader out of the fixture, keeping the production background owner.
    private static class Chat extends ChatActivity {
        final ArrayList<String> openEvents = new ArrayList<>();
        SizeNotifierFrameLayout content;
        Chat() { super(new Bundle()); hasOwnBackground = true; }
        @Override public boolean onFragmentCreate() { return true; }
        @Override public ActionBar createActionBar(Context context) { return null; }
        @Override public View createView(Context context) {
            content = new SizeNotifierFrameLayout(context);
            content.setBackgroundImage(null, false);
            return fragmentView = content;
        }
        @Override public SizeNotifierFrameLayout getContentView() { return content; }
        @Override public void onResume() { isPaused = false; }
        @Override public void onPause() { isPaused = true; }
        @Override public void onBecomeFullyHidden() {}
        @Override public void onBecomeFullyVisible() {}
        @Override public void onRemoveFromParent() {}
        @Override public void onFragmentDestroy() { isFinished = true; }
        @Override public boolean needDelayOpenAnimation() { return false; }
        @Override public void onTransitionAnimationStart(boolean open, boolean back) { if (open) openEvents.add("start"); }
        @Override public void onTransitionAnimationEnd(boolean open, boolean back) { if (open) openEvents.add("end"); }
        @Override public void onTransitionAnimationProgress(boolean open, float progress) {}
        void checkOpenEvents(String stage, String... expected) {
            check(openEvents.equals(java.util.Arrays.asList(expected)), stage + " callbacks " + openEvents);
        }
    }

    private static final class Topics extends TopicsFragment {
        Topics() { super(new Bundle()); }
        @Override public boolean onFragmentCreate() { return true; }
        @Override public ActionBar createActionBar(Context context) { return null; }
        @Override public View createView(Context context) { return fragmentView = new View(context); }
        @Override public void onResume() { isPaused = false; }
        @Override public void onPause() { isPaused = true; }
        @Override public void onBecomeFullyHidden() {}
        @Override public void onFragmentDestroy() { isFinished = true; }
        @Override public void onTransitionAnimationStart(boolean open, boolean back) {}
        @Override public void onTransitionAnimationEnd(boolean open, boolean back) {}
    }

    private static final class TopicChat extends Chat {
        TopicChat() { setSwitchFromTopics(true); }
        @Override public ActionBar createActionBar(Context context) { return new ActionBar(context); }
        @Override public View createView(Context context) {
            contentView = new ChatActivityFragmentView(context, getParentLayout());
            return fragmentView = content = contentView;
        }
    }

    private static Field chatField(String name) throws Exception {
        Field field = ChatActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private void verifyCustom(boolean started) throws Exception {
        Field owner = chatField("fragmentTransition");
        Field switching = chatField("switchingFromTopics");
        boolean animations = SharedConfig.animationsEnabled();
        LinkedHashMap<String, Object> saved = new LinkedHashMap<>();
        for (String key : new String[]{"maw_anim_enabled", "maw_anim_intensity", "maw_opt_static_md3e", STYLE}) {
            saved.put(key, MawConfig.isBoolKey(key) ? MawConfig.boolValue(key) : MawConfig.intValue(key));
        }
        route = new ActionBarLayout(activity, false);
        route.setFragmentStack(new ArrayList<>());
        TopicChat chat = new TopicChat();
        Runnable launch = (Runnable) chatField("fragmentTransitionRunnable").get(chat);
        try {
            SharedConfig.setAnimationsEnabled(true);
            MawConfig.setBool("maw_anim_enabled", true);
            MawConfig.setBool("maw_opt_static_md3e", false);
            MawConfig.setInt("maw_anim_intensity", 1);
            MawConfig.setInt(STYLE, 0);
            check(route.addFragmentToStack(new Topics()), "Topics rejected");
            check(route.presentFragment(chat), "Topic chat rejected");
            // Stay on the same UI turn as presentFragment. The delayed message
            // callback has not had a chance to begin the custom animator yet.
            AnimatorSet pending = (AnimatorSet) owner.get(chat);
            check(pending != null && pending == animation.get(route) && !pending.isStarted()
                    && switching.getBoolean(chat), "Missing deferred topic animation");
            if (started) {
                // The message loader may release the delay before the timeout.
                AndroidUtilities.cancelRunOnUIThread(launch);
                launch.run();
                check(pending.isStarted(), "Topic animation did not start");
            }
            route.finishNavigationTransition();
            chat.checkOpenEvents("Settled topics", "start", "end");
            check(owner.get(chat) == null && !switching.getBoolean(chat) && !pending.isStarted(),
                    "Settled topic chat still owns " + (started ? "a started" : "a deferred") + " animation");
            launch.run();
            check(!pending.isStarted() && animation.get(route) == null && route.getLastFragment() == chat,
                    "Late topic callback restarted a retired transition");
            chat.checkOpenEvents("Late topic callback", "start", "end");
            Log.i("MawChecks", "Topic transition released, started=" + started);
        } finally {
            AndroidUtilities.cancelRunOnUIThread(launch);
            route.finishNavigationTransition();
            route.removeAllFragments();
            SharedConfig.setAnimationsEnabled(animations);
            MawConfig.setValues(saved);
        }
    }

    private interface Job { void run() throws Exception; }
    private void ui(Job job) throws Exception {
        Throwable[] failure = {null};
        test.runOnMainSync(() -> {
            try { job.run(); } catch (Throwable error) { failure[0] = error; }
        });
        if (failure[0] != null) throw new Exception("Chat integration", failure[0]);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private void commit(Job job) throws Exception {
        CountDownLatch drawn = new CountDownLatch(1);
        ui(() -> {
            job.run();
            // A frame commit indicates submission to the graphics queue. SurfaceFlinger
            // can still be presenting the previous buffer when takeScreenshot runs.
            tagColor = Color.rgb(24 + ((++submission * 71) % 208), 216, 40);
            frameTag.setBackgroundColor(tagColor);
            route.getViewTreeObserver().registerFrameCommitCallback(drawn::countDown);
            route.invalidate();
        });
        check(drawn.await(10, TimeUnit.SECONDS), "UI commit stalled");
        ui(() -> frameTag.getLocationOnScreen(tagLocation));
    }

    private void begin(Job navigation) throws Exception {
        // Pause the real animator before its first draw, including delayed starts after a cold swap.
        CountDownLatch started = new CountDownLatch(1);
        Throwable[] failure = {null};
        ViewTreeObserver.OnPreDrawListener listener = () -> {
            if (started.getCount() == 0) return true;
            try {
                AnimatorSet active = (AnimatorSet) animation.get(route);
                if (active == null && route.isTransitionAnimationInProgress()) return true;
                check(active != null, "Navigation ended before the first draw");
                active.pause();
            } catch (Throwable error) { failure[0] = error; }
            started.countDown();
            return true;
        };
        try {
            ui(() -> {
                route.getViewTreeObserver().addOnPreDrawListener(listener);
                navigation.run();
            });
            check(started.await(10, TimeUnit.SECONDS), "No navigation after first wallpaper swap");
            if (failure[0] != null) throw new Exception("Start", failure[0]);
        } finally {
            ui(() -> route.getViewTreeObserver().removeOnPreDrawListener(listener));
        }
    }

    private void readFirst(Chat chat, boolean returning) throws Exception {
        boolean[] common = {false};
        int[] geometry = new int[5];
        float[] referencePhase = new float[1];
        ui(() -> {
            MawStudioBackdrop backdrop = chat.getStudioBackdrop();
            if (backdrop.getChildCount() == 0) {
                common[0] = true;
                if (returning) chat.checkOpenEvents("First return frame", "start", "end", "start");
                else chat.checkOpenEvents("First frame", "start");
                check(!backdrop.awaitStudioFrame(() -> {}), "Opening exposed an unprepared window renderer");
                View root = route.getRootView();
                geometry[0] = root.getWidth(); geometry[1] = root.getHeight();
                geometry[2] = MawStudio.INSTANCE.style();
                geometry[3] = MawStudio.INSTANCE.accent(MawGlass.accentColor());
                geometry[4] = MawStudio.INSTANCE.dark(MawGlass.isDarkTheme()) ? 1 : 0;
                referencePhase[0] = MawStudio.INSTANCE.phase();
                check(route.getGlobalVisibleRect(bounds), "Navigation host invisible");
            }
        });
        if (common[0]) {
            // Independent GLSL rendering is the reference for the actual HWUI window pixels.
            first = com.exteragram.messenger.maw.MawStudioGl.INSTANCE.snapshot(geometry[0], geometry[1], geometry[2], geometry[3], geometry[4] != 0, referencePhase[0]);
            check(first != null, "No independent wallpaper reference");
            return;
        }
        CountDownLatch copied = new CountDownLatch(1);
        int[] status = {-1};
        ui(() -> {
            if (returning) chat.checkOpenEvents("First return frame", "start", "end", "start");
            else chat.checkOpenEvents("First frame", "start");
            MawStudioBackdrop backdrop = chat.getStudioBackdrop();
            if (frozenCheck) {
                MawConfig.setInt(SPEED, 100);
                float phase = MawStudio.INSTANCE.phase();
                MawStudio.INSTANCE.onFrame(System.nanoTime());
                MawStudio.INSTANCE.onFrame(System.nanoTime() + 33_000_000L);
                check(MawStudio.INSTANCE.phase() == phase, "Wallpaper advances during navigation");
                check((boolean) MawStudio.class.getMethod("hasTransitionFrame").invoke(MawStudio.INSTANCE),
                        "Wallpaper has no colour snapshot during navigation");
                MawConfig.setInt(SPEED, 0);
            }
            View surface = StudioTarget.view(backdrop);
            if (frozenCheck) {
                Field owner = surface.getClass().getDeclaredField("window");
                owner.setAccessible(true);
                Object window = owner.get(surface);
                Field requested = window.getClass().getDeclaredField("requested");
                requested.setAccessible(true);
                Object before = requested.get(window);
                Method draw = surface.getClass().getDeclaredMethod("drawCurrent");
                draw.setAccessible(true);
                draw.invoke(surface);
                draw.invoke(surface);
                check(before != null && requested.get(window) == before,
                        "Frozen wallpaper submitted another EGL frame");
                Object nested = new Object();
                MawStudio.beginTransition(nested);
                MawStudio.endTransition(nested);
                check(MawStudio.INSTANCE.transitionFrozen() && MawStudio.INSTANCE.hasTransitionFrame(),
                        "Nested transition released the navigation snapshot");
            }
            Rect buffer = StudioTarget.buffer(surface);
            View root = route.getRootView();
            int w = root.getWidth(), h = root.getHeight();
            check(!buffer.isEmpty() && Math.abs((long) buffer.width() * h - (long) buffer.height() * w) <= w + h,
                    "First buffer " + buffer + " does not match window " + w + "x" + h);
            int[] origin = new int[2];
            root.getLocationOnScreen(origin);
            check(origin[0] == 0 && origin[1] == 0, "Requires fullscreen activity");
            check(route.getGlobalVisibleRect(bounds), "Navigation host invisible");
            first = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            PixelCopy.request(StudioTarget.surface(surface), first, result -> {
                status[0] = result;
                copied.countDown();
            }, new Handler(Looper.getMainLooper()));
        });
        check(copied.await(10, TimeUnit.SECONDS) && status[0] == PixelCopy.SUCCESS,
                "Unreadable first swap, status=" + status[0]);
    }

    private static int error(int a, int b, int under, float alpha) {
        return Math.abs(a - Math.round(b * alpha + under * (1 - alpha)));
    }

    private Bitmap presentedFrame(String stage) {
        // Only the independent marker outside the test area determines the frame.
        // Inspect wallpaper pixels exactly once, on the first matching submission.
        long deadline = SystemClock.elapsedRealtime() + 10000;
        do {
            Bitmap display = test.getUiAutomation().takeScreenshot();
            check(display != null, "No composed frame for " + stage);
            int pixel = display.getPixel(tagLocation[0] + 12, tagLocation[1] + 12);
            if (Math.abs(Color.red(pixel) - Color.red(tagColor)) <= 3
                    && Math.abs(Color.green(pixel) - Color.green(tagColor)) <= 3
                    && Math.abs(Color.blue(pixel) - Color.blue(tagColor)) <= 3) return display;
            display.recycle();
            Log.i("MawChecks", stage + " observed earlier submission " + Integer.toHexString(pixel)
                    + " expected " + Integer.toHexString(tagColor));
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("Submission never presented for " + stage);
    }

    private void verifyDisplay(float alpha, String stage) {
        Bitmap display = presentedFrame(stage);
        try {
            long sum = 0;
            int samples = 0;
            HashSet<Integer> colors = new HashSet<>();
            // Sample in window coordinates. A chat-sized crop, stale style, or a second
            // backdrop under the fading chat changes the spatial correspondence.
            for (int y = bounds.top + bounds.height() / 8; y < bounds.bottom - bounds.height() / 8; y += 5) {
                for (int x = bounds.left + bounds.width() / 8; x < bounds.right - bounds.width() / 8; x += 5) {
                    int shown = display.getPixel(x, y), target = first.getPixel(x, y);
                    colors.add(target);
                    sum += error(Color.red(shown), Color.red(target), Color.red(PAGE), alpha)
                            + error(Color.green(shown), Color.green(target), Color.green(PAGE), alpha)
                            + error(Color.blue(shown), Color.blue(target), Color.blue(PAGE), alpha);
                    samples += 3;
                }
            }
            check(samples > 300 && colors.size() > 16, "Blank first wallpaper for " + stage);
            double mae = sum / (double) samples;
            String result = stage + " alpha=" + alpha + " wallpaper MAE=" + mae + " host=" + bounds;
            Log.i("MawChecks", result);
            check(mae < 6, result);
        } finally { display.recycle(); }
    }

    private void sample(boolean opening, float progress) throws Exception {
        commit(() -> transition.invoke(route, opening, progress));
        verifyDisplay(opening ? progress : 1f - progress,
                (opening ? "Open" : "Back") + " progress=" + progress);
    }

    private void coverAndReturn(Chat chat) throws Exception {
        // Move away from the first snapshot, then freeze at a new phase. A stale
        // backdrop from the previous entry must not replace the first live frame.
        CountDownLatch moved = new CountDownLatch(1);
        Choreographer.FrameCallback observe = new Choreographer.FrameCallback() {
            float start = Float.NaN;
            @Override public void doFrame(long nanos) {
                if (Float.isNaN(start)) start = MawStudio.INSTANCE.phase();
                double delta = MawStudio.INSTANCE.phase() - start;
                if (Math.abs(Math.IEEEremainder(delta, 2 * Math.PI)) >= .3) moved.countDown();
                else Choreographer.getInstance().postFrameCallback(this);
            }
        };
        ui(() -> {
            MawConfig.setInt(SPEED, 220);
            chat.content.invalidateBackground();
            Choreographer.getInstance().postFrameCallback(observe);
        });
        try {
            check(moved.await(10, TimeUnit.SECONDS), "Chat wallpaper never advanced");
        } finally {
            ui(() -> {
                Choreographer.getInstance().removeFrameCallback(observe);
                MawConfig.setInt(SPEED, 0);
            });
        }
        commit(() -> {
            check(route.presentFragment(new INavigationLayout.NavigationParams(new Previous()).setNoAnimation(true)),
                    "Cover rejected");
            check(chat.getStudioBackdrop().getChildCount() == 0, "Covered chat retained a surface");
        });
        verifyDisplay(0f, "Covered chat");
        begin(() -> route.closeLastFragment(true));
        Bitmap original = first;
        try {
            readFirst(chat, true);
            check(!original.sameAs(first), "Recreated chat restarted from old wallpaper phase");
        } finally { original.recycle(); }
        commit(() -> transition.invoke(route, false, .98f));
        verifyDisplay(.98f, "Return to chat");
        commit(route::finishNavigationTransition);
        verifyDisplay(1f, "Restored chat");
    }

    private void verifyResumed() throws Exception {
        if (!frozenCheck) return;
        ui(() -> {
            check(!MawStudio.INSTANCE.transitionFrozen() && !MawStudio.INSTANCE.hasTransitionFrame(),
                    "Completed navigation retained its snapshot or timeline owner");
            MawConfig.setInt(SPEED, 100);
            float before = MawStudio.INSTANCE.phase();
            long now = System.nanoTime();
            MawStudio.INSTANCE.onFrame(now);
            check(MawStudio.INSTANCE.phase() == before, "Resume sought ahead by elapsed transition time");
            MawStudio.INSTANCE.onFrame(now + 16_000_000L);
            check(MawStudio.INSTANCE.phase() != before, "Wallpaper did not resume after navigation");
            MawStudio.INSTANCE.onResume();
            MawConfig.setInt(SPEED, 0);
        });
    }

    private void exercise(boolean interrupt) throws Exception {
        Chat[] chats = new Chat[2];
        begin(() -> {
            if (interrupt) {
                // A different design is still waiting for its first layout when the user goes back.
                MawConfig.setInt(STYLE, 6);
                check(route.presentFragment(chats[0] = new Chat()), "Rapid chat rejected");
                chats[0].checkOpenEvents("Before first swap");
                route.finishNavigationTransition();
                // A synchronous settlement commits the chat even before the producer
                // has published a frame. ChatActivity sets fragmentOpened in start.
                chats[0].checkOpenEvents("Settled before first swap", "start", "end");
                check(route.getLastFragment() == chats[0] && !route.isTransitionAnimationInProgress()
                        && animation.get(route) == null, "Incomplete chat settlement");
                route.closeLastFragment(false);
                check(chats[0].getStudioBackdrop().getChildCount() == 0, "Retired producer still attached");
            }
            MawConfig.setInt(STYLE, 1);
            check(route.presentFragment(chats[1] = new Chat()), "Chat rejected after interrupt=" + interrupt);
        });
        Chat chat = chats[1];
        readFirst(chat, false);
        try {
            sample(true, 0f);
            sample(true, .32f);
            sample(true, .98f);
            commit(route::finishNavigationTransition);
            verifyResumed();
            verifyDisplay(1f, "Settled chat");
            if (!interrupt) coverAndReturn(chat);
            begin(() -> route.closeLastFragment(true));
            sample(false, .32f);
            commit(route::finishNavigationTransition);
            verifyDisplay(0f, "Restored previous page");
            ui(() -> {
                check(route.getLastFragment() instanceof Previous, "Wrong stack after back");
                check(chat.getStudioBackdrop().getChildCount() == 0, "Closed chat retained a surface");
                if (interrupt) {
                    chat.checkOpenEvents("Replacement chat", "start", "end");
                    chats[0].checkOpenEvents("Retired chat", "start", "end");
                } else {
                    chat.checkOpenEvents("Opened and restored chat", "start", "end", "start", "end");
                }
            });
        } finally {
            first.recycle();
            first = null;
        }
    }

    private void verify() throws Exception {
        LinkedHashMap<String, Object> saved = new LinkedHashMap<>();
        boolean animations = SharedConfig.animationsEnabled();
        try {
            commit(() -> {
                for (String key : new String[]{"maw_glass", "maw_base_md3", "md3", "md3_rounded_selection",
                        "md3_floating_field", "md3_expressive", "maw_video_bg_enabled", "maw_anim_enabled",
                        "maw_anim_intensity", "maw_opt_static_md3e", "maw_glass_unified_bg", STYLE, SPEED}) {
                    saved.put(key, MawConfig.isBoolKey(key) ? MawConfig.boolValue(key) : MawConfig.intValue(key));
                }
                SharedConfig.setAnimationsEnabled(true);
                MawGlass.setStyleMode(0);
                MawConfig.setBool("maw_video_bg_enabled", false);
                MawConfig.setBool("maw_anim_enabled", true);
                MawConfig.setBool("maw_opt_static_md3e", false);
                MawConfig.setBool("maw_glass_unified_bg", true);
                MawConfig.setInt("maw_anim_intensity", 1);
                MawConfig.setInt(STYLE, 1);
                MawConfig.setInt(SPEED, 0);
                route = new ActionBarLayout(activity, false);
                route.setFragmentStack(new ArrayList<>());
                ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
                frameTag = new View(activity);
                decor.addView(frameTag, new FrameLayout.LayoutParams(24, 24, Gravity.LEFT | Gravity.CENTER_VERTICAL));
                decor.addView(route, new FrameLayout.LayoutParams(
                        decor.getWidth() * 3 / 4, decor.getHeight() * 2 / 3, Gravity.CENTER));
                check(route.addFragmentToStack(new Previous()), "Root page rejected");
            });
            exercise(false);
            exercise(true);
        } finally {
            ui(() -> {
                if (frameTag != null && frameTag.getParent() instanceof ViewGroup)
                    ((ViewGroup) frameTag.getParent()).removeView(frameTag);
                if (route != null) {
                    route.finishNavigationTransition();
                    route.removeAllFragments();
                    if (route.getParent() instanceof ViewGroup) ((ViewGroup) route.getParent()).removeView(route);
                }
                SharedConfig.setAnimationsEnabled(animations);
                MawConfig.setValues(saved);
                MawGlass.syncMd3Palette();
                MawGlass.notifyStyleChanged();
            });
        }
    }
}
