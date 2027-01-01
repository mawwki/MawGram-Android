package local.mawgram.glass;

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
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarLayout;
import org.telegram.ui.ActionBar.BaseFragment;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;

/** Uses actual touch/back entry points and production springs, without advancing a frame. */
public final class NavigationSpringChecks {
    private NavigationSpringChecks() {}

    /** Isolates normal endpoint layer cleanup from the new owner-settlement entry point. */
    public static void runLayers(Instrumentation instrumentation, Activity activity, FrameLayout host)
            throws Exception {
        Throwable[] failure = {null};
        instrumentation.runOnMainSync(() -> {
            int previousStyle = MawGlass.currentStyleMode();
            TransitionAnimation previousTransition = ExteraConfig.getTransitionAnimation();
            try {
                MawGlass.setStyleMode(3);
                ExteraConfig.setTransitionAnimation(TransitionAnimation.SPRING);
                try (Fixture fixture = new Fixture(activity, host)) {
                    fixture.begin(false, true);
                    fixture.touch(MotionEvent.ACTION_UP, fixture.endX, 1000);
                    Object spring = get(fixture.route, "currentSpringAnimation");
                    check(spring != null && running(spring), "release did not start its real spring");
                    check(!(Boolean) get(fixture.route, "springIsBack"),
                            "gesture did not choose the committed endpoint");
                    // The existing listener selects the committed endpoint even on cancel.
                    // This invokes old onSlideAnimationEnd directly, without the new API.
                    cancel(spring);
                    check(fixture.route.getLastFragment() == fixture.root
                                    && fixture.top.destroyed == 1,
                            "spring callback did not commit its chosen endpoint");
                    View front = (View) get(fixture.route, "containerView");
                    View back = (View) get(fixture.route, "containerViewBack");
                    check(front.getLayerType() == View.LAYER_TYPE_NONE,
                            "committed endpoint retained the live container hardware layer");
                    check(back.getLayerType() == View.LAYER_TYPE_NONE,
                            "committed endpoint retained the retired container hardware layer");
                }
            } catch (Throwable error) {
                failure[0] = error;
            } finally {
                ExteraConfig.setTransitionAnimation(previousTransition);
                MawGlass.setStyleMode(previousStyle);
            }
        });
        if (failure[0] instanceof Exception) throw (Exception) failure[0];
        if (failure[0] instanceof Error) throw (Error) failure[0];
        if (failure[0] != null) throw new Exception(failure[0]);
    }

    public static void run(Instrumentation instrumentation, Activity activity, FrameLayout host)
            throws Exception {
        Throwable[] failure = {null};
        instrumentation.runOnMainSync(() -> {
            int previousStyle = MawGlass.currentStyleMode();
            TransitionAnimation previousTransition = ExteraConfig.getTransitionAnimation();
            ArrayList<String> failures = new ArrayList<>();
            try {
                MawGlass.setStyleMode(3);
                ExteraConfig.setTransitionAnimation(TransitionAnimation.SPRING);
                for (boolean predictive : new boolean[]{false, true}) {
                    for (boolean resize : new boolean[]{false, true}) {
                        for (boolean commit : new boolean[]{false, true}) {
                            String name = (predictive ? "back API" : "touch swipe")
                                    + (commit ? " commit" : " cancel")
                                    + (resize ? " resize" : " pause");
                            record(failures, name,
                                    () -> releasedSpring(activity, host, predictive, commit, resize));
                        }
                        String name = (predictive ? "back API" : "touch swipe")
                                + " unreleased" + (resize ? " resize" : " pause");
                        record(failures, name,
                                () -> unreleasedGesture(activity, host, predictive, resize));
                        if (!predictive) {
                            record(failures, "touch ACTION_CANCEL past threshold" + (resize ? " resize" : " pause"),
                                    () -> systemCancelledSwipe(activity, host, resize));
                        }
                    }
                }
                check(failures.isEmpty(), "spring navigation regressions: " + failures);
            } catch (Throwable error) {
                failure[0] = error;
            } finally {
                ExteraConfig.setTransitionAnimation(previousTransition);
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

    private static void releasedSpring(Activity activity, FrameLayout host, boolean predictive,
            boolean commit, boolean resize) throws Exception {
        try (Fixture fixture = new Fixture(activity, host)) {
            fixture.begin(predictive, commit);
            int rootResumes = fixture.root.resumes, rootPauses = fixture.root.pauses;
            int topPauses = fixture.top.pauses;
            if (predictive) {
                // No progress event: this production back path deliberately uses its spring
                // fallback rather than the separate predictive ValueAnimator implementation.
                if (commit) fixture.route.onBackInvoked();
                else fixture.route.onBackCancelled();
            } else {
                fixture.touch(MotionEvent.ACTION_UP, fixture.endX, 1000);
            }
            Object spring = get(fixture.route, "currentSpringAnimation");
            check(spring != null && running(spring), "release did not start its real spring");
            check((Boolean) get(fixture.route, "animationInProgress"), "spring did not own the route");
            check((Boolean) get(fixture.route, "springIsBack") == !commit,
                    "gesture chose the wrong endpoint");

            fixture.interrupt(resize);
            check(!running(spring), "interruption left the captured spring running");
            check(get(fixture.route, "currentSpringAnimation") == null,
                    "interruption retained the animation owner");
            fixture.assertSettled(commit);
            check(fixture.top.destroyed == (commit ? 1 : 0), "top destruction count is wrong");
            check(fixture.root.destroyed == 0, "remaining page was destroyed");
            check(fixture.top.slideEnds == 1 && fixture.root.slideEnds == 1,
                    "spring endpoint lifecycle must complete exactly once");
            check(fixture.top.pauses - topPauses == (commit || !resize ? 1 : 0),
                    "top pause count is wrong");
            check(fixture.root.pauses - rootPauses == (!commit || !resize ? 1 : 0),
                    "background pause count is wrong");
            check(fixture.root.resumes - rootResumes == (commit ? 1 : 0),
                    "remaining page resume count is wrong");

            String lifecycle = fixture.lifecycle();
            // The clear-before-cancel handoff must invoke completion once; subsequent
            // cancellation and owner settlement must not repeat that lifecycle boundary.
            cancel(spring);
            settle(fixture.route);
            settle(fixture.route);
            check(lifecycle.equals(fixture.lifecycle()), "settlement repeated endpoint lifecycle");
            fixture.assertSettled(commit);
        }
    }

    private static void systemCancelledSwipe(Activity activity, FrameLayout host, boolean resize)
            throws Exception {
        try (Fixture fixture = new Fixture(activity, host)) {
            // This is the same distance that commits on ACTION_UP in releasedSpring.
            fixture.begin(false, true);
            fixture.touch(MotionEvent.ACTION_CANCEL, fixture.endX, 1000);
            fixture.interrupt(resize);
            fixture.assertSettled(false);
            check(fixture.top.destroyed == 0 && fixture.root.destroyed == 0,
                    "system cancellation destroyed a page");
            check(fixture.top.slideEnds == 1 && fixture.root.slideEnds == 1,
                    "system cancellation must finish both slide lifecycles exactly once");
            check(fixture.root.isPaused() && fixture.top.isPaused() == !resize,
                    "system cancellation left the wrong page active");
            check(get(fixture.route, "velocityTracker") == null,
                    "system cancellation retained the gesture velocity tracker");
            String lifecycle = fixture.lifecycle();
            settle(fixture.route);
            check(lifecycle.equals(fixture.lifecycle()), "system cancellation repeated lifecycle");
        }
    }

    private static void unreleasedGesture(Activity activity, FrameLayout host, boolean predictive,
            boolean resize) throws Exception {
        try (Fixture fixture = new Fixture(activity, host)) {
            fixture.begin(predictive, false);
            check(get(fixture.route, "currentSpringAnimation") == null,
                    "unreleased fixture already owns a spring");
            fixture.interrupt(resize);
            fixture.assertSettled(false);
            check(fixture.top.destroyed == 0 && fixture.root.destroyed == 0,
                    "unreleased gesture destroyed a page");
            check(fixture.top.slideEnds == 1 && fixture.root.slideEnds == 1,
                    "unreleased gesture was not cancelled exactly once");
            check(fixture.root.isPaused(), "unreleased gesture left background resumed");
            check(fixture.top.isPaused() == !resize, "top pause state differs from owner visibility");
            String lifecycle = fixture.lifecycle();
            settle(fixture.route);
            check(lifecycle.equals(fixture.lifecycle()), "unreleased cancellation repeated lifecycle");
        }
    }

    private static final class Page extends BaseFragment {
        int resumes, pauses, destroyed, slideBegins, slideEnds;
        Page() { hasOwnBackground = true; }
        @Override public ActionBar createActionBar(Context context) { return null; }
        @Override public View createView(Context context) { return fragmentView = new View(context); }
        @Override public void onResume() { resumes++; super.onResume(); }
        @Override public void onPause() { pauses++; super.onPause(); }
        @Override public void onFragmentDestroy() { destroyed++; isFinished = true; }
        @Override public void prepareFragmentToSlide(boolean top, boolean begin) {
            if (begin) slideBegins++;
            else slideEnds++;
        }
        String lifecycle() {
            return resumes + "/" + pauses + "/" + destroyed + "/" + slideBegins + "/" + slideEnds;
        }
    }

    private static final class Fixture implements AutoCloseable {
        final FrameLayout host;
        final ActionBarLayout route;
        final Page root = new Page(), top = new Page();
        final long downTime = SystemClock.uptimeMillis();
        float endX;
        Fixture(Activity activity, FrameLayout host) {
            this.host = host;
            route = new ActionBarLayout(activity, false);
            route.setFragmentStack(new ArrayList<>());
            host.addView(route, new FrameLayout.LayoutParams(720, 960));
            layout(720, 960);
            check(route.addFragmentToStack(root), "root rejected");
            check(route.addFragmentToStack(top), "top rejected");
            layout(720, 960);
        }
        void begin(boolean predictive, boolean commit) throws Exception {
            if (predictive) {
                check(route.onBackStarted(8, 300), "back API gesture rejected");
            } else {
                touch(MotionEvent.ACTION_DOWN, 8, 0);
                touch(MotionEvent.ACTION_MOVE, 216, 100);
                endX = 216 + (commit ? 432 : 72);
                touch(MotionEvent.ACTION_MOVE, endX, 500);
            }
            layout(720, 960);
            check((Boolean) get(route, "startedTracking"), "gesture did not prepare the route");
            check(root.slideBegins == 1 && top.slideBegins == 1,
                    "gesture prepared lifecycle more than once");
            check(root.getFragmentView().getParent() == get(route, "containerViewBack"),
                    "gesture did not attach its background page");
        }
        void touch(int action, float x, long offset) {
            MotionEvent event = MotionEvent.obtain(downTime, downTime + offset, action, x, 300, 0);
            try { route.onTouchEvent(event); }
            finally { event.recycle(); }
        }
        void interrupt(boolean resize) {
            if (resize) layout(657, 873);
            else route.onPause();
        }
        void layout(int width, int height) {
            route.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            route.layout(0, 0, width, height);
        }
        void assertSettled(boolean commit) throws Exception {
            check(!(Boolean) get(route, "animationInProgress")
                            && !(Boolean) get(route, "startedTracking")
                            && !(Boolean) get(route, "predictiveBackInProgress")
                            && !(Boolean) get(route, "predictiveInput"),
                    "interruption retained a gesture owner");
            check(route.getLastFragment() == (commit ? root : top), "wrong settled top page");
            check(route.getFragmentStack().size() == (commit ? 1 : 2), "wrong settled stack size");
            View front = (View) get(route, "containerView");
            View back = (View) get(route, "containerViewBack");
            check((commit ? root : top).getFragmentView().getParent() == front,
                    "visible page is not attached to the live container");
            check((commit ? top : root).getFragmentView().getParent() == null,
                    "retired page remains attached");
            check(back.getVisibility() != View.VISIBLE, "background container is still visible");
            for (View view : new View[]{front, back}) {
                check(view.getTranslationX() == 0 && view.getTranslationY() == 0
                                && view.getScaleX() == 1 && view.getScaleY() == 1
                                && view.getAlpha() == 1,
                        "interruption retained a fractional transform");
                check(view.getLayerType() == View.LAYER_TYPE_NONE, "gesture hardware layer retained");
            }
        }
        String lifecycle() { return root.lifecycle() + ":" + top.lifecycle(); }
        @Override public void close() throws Exception {
            // Baseline failures must retire their real spring before removing the fixture.
            Object spring = get(route, "currentSpringAnimation");
            if (spring != null) {
                set(route, "currentSpringAnimation", null);
                cancel(spring);
            }
            if ((Boolean) get(route, "startedTracking")) {
                Method method = ActionBarLayout.class.getDeclaredMethod("onSlideAnimationEnd", boolean.class);
                method.setAccessible(true);
                method.invoke(route, true);
            }
            try { route.removeAllFragments(); }
            finally { host.removeView(route); }
        }
    }

    private static Object get(ActionBarLayout route, String name) throws Exception {
        Field field = ActionBarLayout.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(route);
    }
    private static void set(ActionBarLayout route, String name, Object value) throws Exception {
        Field field = ActionBarLayout.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(route, value);
    }
    private static boolean running(Object spring) throws Exception {
        return (Boolean) spring.getClass().getMethod("isRunning").invoke(spring);
    }
    private static void cancel(Object spring) throws Exception {
        spring.getClass().getMethod("cancel").invoke(spring);
    }
    private static void settle(ActionBarLayout route) throws Exception {
        try {
            ActionBarLayout.class.getMethod("finishNavigationTransition").invoke(route);
        } catch (NoSuchMethodException missingOnBaseline) {
            route.onPause();
        }
    }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
