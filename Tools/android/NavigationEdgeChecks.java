package local.mawgram.glass;

import android.animation.AnimatorSet;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import com.exteragram.messenger.ExteraConfig;
import com.exteragram.messenger.TransitionAnimation;
import com.exteragram.messenger.maw.MawGlass;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarLayout;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.INavigationLayout;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;

/** Deterministic checks for navigation settlement across stack restoration and delayed opens. */
public final class NavigationEdgeChecks {
    private NavigationEdgeChecks() {}

    public static void run(Instrumentation instrumentation, Activity activity, FrameLayout host)
            throws Exception {
        Throwable[] failure = {null};
        instrumentation.runOnMainSync(() -> {
            int previousStyle = MawGlass.currentStyleMode();
            boolean previousAnimations = SharedConfig.animationsEnabled();
            TransitionAnimation previousTransition = ExteraConfig.getTransitionAnimation();
            ArrayList<String> failures = new ArrayList<>();
            try {
                SharedConfig.setAnimationsEnabled(true);
                record(failures, "restore during close", () -> pendingClose(activity, host));
                record(failures, "delayed stock open", () -> delayedOpen(activity, host));
                ExteraConfig.setTransitionAnimation(TransitionAnimation.DEFAULT);
                record(failures, "late custom open", () -> lateCompletion(activity, host, true));
                record(failures, "late custom close", () -> lateCompletion(activity, host, false));
                record(failures, "stock ACTION_CANCEL past threshold",
                        () -> swipeThenPause(activity, host, MotionEvent.ACTION_CANCEL));
                record(failures, "child claims touch stream",
                        () -> swipeThenPause(activity, host, -1));
                record(failures, "stock ACTION_UP past threshold",
                        () -> swipeThenPause(activity, host, MotionEvent.ACTION_UP));
                check(failures.isEmpty(), "navigation edge regressions: " + failures);
            } catch (Throwable error) {
                failure[0] = error;
            } finally {
                ExteraConfig.setTransitionAnimation(previousTransition);
                SharedConfig.setAnimationsEnabled(previousAnimations);
                MawGlass.setStyleMode(previousStyle);
            }
        });
        if (failure[0] instanceof Exception) throw (Exception) failure[0];
        if (failure[0] instanceof Error) throw (Error) failure[0];
        if (failure[0] != null) throw new Exception(failure[0]);
    }

    private interface Case { void run() throws Exception; }

    private static void record(ArrayList<String> failures, String name, Case test) {
        try {
            test.run();
        } catch (Throwable error) {
            failures.add(name + ": " + error);
        }
    }

    private static void pendingClose(Activity activity, FrameLayout host) throws Exception {
        MawGlass.setStyleMode(0);
        try (Fixture fixture = new Fixture(activity, host)) {
            Page remaining = new Page(false), closing = new Page(false);
            check(fixture.route.addFragmentToStack(remaining), "root rejected");
            check(fixture.route.presentFragment(new INavigationLayout.NavigationParams(closing)
                    .setNoAnimation(true)), "closing page rejected");
            fixture.route.closeLastFragment(true);
            AnimatorSet animator = (AnimatorSet) get(fixture.route, "currentAnimation");
            check(animator != null && fixture.route.isTransitionAnimationInProgress(),
                    "fixture has no pending close");
            animator.pause();

            // showLastFragment derives its target while the old top is still in the stack.
            fixture.route.showLastFragment();
            settle(fixture.route);
            check(!fixture.route.isTransitionAnimationInProgress(), "close survived settlement");
            check(fixture.route.getLastFragment() == remaining, "closed screen remained on top");
            check(closing.destroyed == 1, "closed screen must be destroyed exactly once");
            check(remaining.getFragmentView().getParent() == get(fixture.route, "containerView"),
                    "remaining screen was not restored into the live container");
        }
    }

    private static void delayedOpen(Activity activity, FrameLayout host) throws Exception {
        MawGlass.setStyleMode(3);
        try (Fixture fixture = new Fixture(activity, host)) {
            check(fixture.route.addFragmentToStack(new Page(false)), "root rejected");
            check(fixture.route.presentFragment(new Page(true)), "delayed page rejected");
            Runnable delayed = (Runnable) get(fixture.route, "delayedOpenAnimationRunnable");
            check(delayed != null && ((Long) get(fixture.route, "materialDuration")) < 0,
                    "fixture has no pending stock open");

            // This private completion hook exists in the baseline APK as well as the fix.
            // It isolates cleanup from the newly added public lifecycle entry point.
            finish(fixture.route);
            check(get(fixture.route, "delayedOpenAnimationRunnable") == null,
                    "completed stock transition retained its delayed open callback");
            delayed.run();
            check(get(fixture.route, "currentAnimation") == null
                            && !fixture.route.isTransitionAnimationInProgress(),
                    "retired delayed callback started another transition");
        }
    }

    private static void lateCompletion(Activity activity, FrameLayout host, boolean opening) throws Exception {
        try (Fixture fixture = new Fixture(activity, host)) {
            ActionBarLayout route = fixture.route;
            Runnable[] previousCompletion = {null};
            Page custom = new Page(false) {
                @Override public AnimatorSet onCustomTransitionAnimation(boolean open, Runnable done) {
                    if (opening != open) return null;
                    previousCompletion[0] = done;
                    // A fragment can schedule its animator to start after the next layout.
                    return new AnimatorSet();
                }
            };
            check(route.addFragmentToStack(new Page(false)), "root rejected");
            check(route.presentFragment(new INavigationLayout.NavigationParams(custom)
                    .setNoAnimation(!opening)), "custom page rejected");
            if (!opening) route.closeLastFragment(true);
            check(previousCompletion[0] != null && route.isTransitionAnimationInProgress(),
                    "no custom transition");
            route.onPause();
            route.onResume();
            Page next = new Page(true);
            check(route.presentFragment(next), "next page rejected");
            Object pending = get(route, "delayedOpenAnimationRunnable");
            check(pending != null && route.isTransitionAnimationInProgress(), "no next transition");
            previousCompletion[0].run();
            check(route.isTransitionAnimationInProgress() && route.getLastFragment() == next
                            && pending == get(route, "delayedOpenAnimationRunnable"),
                    "retired custom animation completed the next transition");
            settle(route);
            check(!route.isTransitionAnimationInProgress() && route.getLastFragment() == next,
                    "current transition could not complete");
        }
    }

    private static void swipeThenPause(Activity activity, FrameLayout host, int action) throws Exception {
        try (Fixture fixture = new Fixture(activity, host)) {
            ActionBarLayout route = fixture.route;
            Page root = new Page(false), top = new Page(false);
            check(route.addFragmentToStack(root) && route.addFragmentToStack(top), "stack rejected");
            fixture.layout();
            long start = SystemClock.uptimeMillis();
            touch(route, start, 0, MotionEvent.ACTION_DOWN, 8);
            touch(route, start, 100, MotionEvent.ACTION_MOVE, 96);
            touch(route, start, 500, MotionEvent.ACTION_MOVE, 288);
            View front = (View) top.getFragmentView().getParent();
            check(route.isSwipeInProgress() && front.getTranslationX() > route.getWidth() / 2f,
                    "swipe did not pass the release threshold");

            // Android can cancel the touch stream before pausing the split-screen activity.
            if (action == -1) {
                route.requestDisallowInterceptTouchEvent(true);
            } else {
                touch(route, start, 1000, action, 288);
            }
            route.onPause();
            boolean commit = action == MotionEvent.ACTION_UP;
            check(route.getLastFragment() == (commit ? root : top)
                            && route.getFragmentStack().size() == (commit ? 1 : 2)
                            && top.destroyed == (commit ? 1 : 0) && root.destroyed == 0,
                    "wrong page after pause, top destroyed=" + top.destroyed);
            check(!route.isSwipeInProgress() && !route.isTransitionAnimationInProgress(),
                    "swipe survived pause");
            check((commit ? root : top).getFragmentView().getParent() == get(route, "containerView")
                            && (commit ? top : root).getFragmentView().getParent() == null,
                    "wrong view attached after pause");
            check(front.getTranslationX() == 0 && front.getLayerType() == View.LAYER_TYPE_NONE,
                    "swipe left a translated or accelerated layer");
        }
    }

    private static void touch(ActionBarLayout route, long start, long offset, int action, float x) {
        MotionEvent event = MotionEvent.obtain(start, start + offset, action, x, 240, 0);
        try { route.onTouchEvent(event); }
        finally { event.recycle(); }
    }

    private static class Page extends BaseFragment {
        final boolean delayed;
        int destroyed;
        Page(boolean delayed) { this.delayed = delayed; hasOwnBackground = true; }
        @Override public ActionBar createActionBar(Context context) { return null; }
        @Override public View createView(Context context) { return fragmentView = new View(context); }
        @Override public boolean needDelayOpenAnimation() { return delayed; }
        @Override public void onFragmentDestroy() { destroyed++; isFinished = true; }
    }

    private static void settle(ActionBarLayout route) throws Exception {
        try {
            // Compile and execute this fixture against an APK that predates the new API.
            ActionBarLayout.class.getMethod("finishNavigationTransition").invoke(route);
        } catch (NoSuchMethodException missingOnBaseline) {
            route.onPause();
        }
    }

    private static void finish(ActionBarLayout route) throws Exception {
        Method method = ActionBarLayout.class.getDeclaredMethod("onAnimationEndCheck", boolean.class);
        method.setAccessible(true);
        method.invoke(route, true);
    }

    private static Object get(ActionBarLayout route, String name) throws Exception {
        Field field = ActionBarLayout.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(route);
    }

    private static final class Fixture implements AutoCloseable {
        final FrameLayout host;
        final ActionBarLayout route;
        Fixture(Activity activity, FrameLayout host) {
            this.host = host;
            route = new ActionBarLayout(activity, false);
            route.setFragmentStack(new ArrayList<>());
            host.addView(route, new FrameLayout.LayoutParams(320, 480));
            layout();
        }
        void layout() {
            route.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY));
            route.layout(0, 0, 320, 480);
        }
        @Override public void close() throws Exception {
            // A failing baseline must not leave the scheduled callback behind for the next case.
            Runnable delayed = (Runnable) get(route, "delayedOpenAnimationRunnable");
            if (delayed != null) {
                AndroidUtilities.cancelRunOnUIThread(delayed);
                Field field = ActionBarLayout.class.getDeclaredField("delayedOpenAnimationRunnable");
                field.setAccessible(true);
                field.set(route, null);
            }
            try {
                finish(route);
                route.removeAllFragments();
            } finally {
                host.removeView(route);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
