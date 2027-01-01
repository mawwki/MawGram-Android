package local.mawgram.glass;

import android.animation.Animator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.telegram.messenger.SharedConfig;
import org.telegram.ui.RightSlidingDialogContainer;
import org.telegram.ui.SlidingTestContainer;
import org.telegram.ui.ActionBar.BaseFragment;

import java.lang.reflect.Field;
import java.util.ArrayList;

/** Deterministic lifecycle checks against the real sliding container in the target APK. */
public final class SlidingChecks {
    private SlidingChecks() {}

    public static void run(Instrumentation test, Activity activity, FrameLayout host) throws Exception {
        onMain(test, () -> staleOpeningCallbackCannotPreventClose(activity, host));
    }

    /** Kept separate so pause/resize regressions can be run before their production fix. */
    public static void runLifecycle(Instrumentation test, Activity activity, FrameLayout host) throws Exception {
        onMain(test, () -> {
            ArrayList<String> failures = new ArrayList<>();
            recordFailure(failures, "pause opening", () -> {
                try (Fixture fixture = new Fixture(activity, host)) {
                    fixture.present();
                    openAnimator(fixture.container).setCurrentFraction(0.5f);
                    fixture.container.onPause();
                    check(openAnimator(fixture.container) == null,
                            "pause retained an opening animator");
                    check(fixture.container.hasFragment() && progress(fixture.container) == 1f,
                            "pause did not settle the opened screen");
                    check(fixture.container.getFragmentView().getTranslationX() == 0f,
                            "pause retained a displaced opening screen");
                }
            });
            recordFailure(failures, "pause closing", () -> {
                try (Fixture fixture = new Fixture(activity, host)) {
                    TestFragment fragment = fixture.present();
                    openAnimator(fixture.container).end();
                    fixture.container.finishPreview();
                    openAnimator(fixture.container).setCurrentFraction(0.5f);
                    fixture.container.onPause();
                    check(!fixture.container.hasFragment() && fixture.container.getChildCount() == 0,
                            "pause retained the closing screen");
                    check(fragment.destroyCalls == 1, "pause must destroy the closing fragment once");
                }
            });
            recordFailure(failures, "resize opening", () -> {
                try (Fixture fixture = new Fixture(activity, host)) {
                    fixture.present();
                    openAnimator(fixture.container).setCurrentFraction(0.5f);
                    fixture.resize(fixture.width + 43, fixture.height - 51);
                    check(openAnimator(fixture.container) == null && progress(fixture.container) == 1f,
                            "resize retained an intermediate opening route");
                    check(fixture.container.getFragmentView().getTranslationX() == 0f,
                            "resize retained translation based on the old bounds");
                }
            });
            recordFailure(failures, "pause replacement", () -> {
                try (Fixture fixture = new Fixture(activity, host)) {
                    TestFragment old = fixture.present();
                    openAnimator(fixture.container).end();
                    TestFragment current = fixture.present();
                    fixture.container.onPause();
                    check(old.destroyCalls == 1 && old.getFragmentView().getParent() == null,
                            "pause retained the replaced screen");
                    check(fixture.container.getFragment() == current && current.destroyCalls == 0,
                            "pause destroyed the replacement screen");
                    check(fixture.container.getChildCount() == 1
                                    && current.getFragmentView().getTranslationX() == 0f,
                            "pause left overlapping replacement layers");
                }
            });
            recordFailure(failures, "present during close", () -> {
                try (Fixture fixture = new Fixture(activity, host)) {
                    TestFragment old = fixture.present();
                    openAnimator(fixture.container).end();
                    fixture.container.finishPreview();
                    ValueAnimator closing = openAnimator(fixture.container);
                    TestFragment current = fixture.present();
                    closing.end();
                    check(fixture.container.getFragment() == current && current.destroyCalls == 0,
                            "a previous close destroyed the newly presented screen");
                    check(old.destroyCalls == 1, "previous close did not retire its own fragment");
                }
            });
            recordFailure(failures, "pause unreleased drag",
                    () -> unreleasedDrag(activity, host, false));
            recordFailure(failures, "resize unreleased drag",
                    () -> unreleasedDrag(activity, host, true));
            recordFailure(failures, "system cancel past close threshold",
                    () -> dragPastThreshold(activity, host, MotionEvent.ACTION_CANCEL));
            recordFailure(failures, "release past close threshold",
                    () -> dragPastThreshold(activity, host, MotionEvent.ACTION_UP));
            check(failures.isEmpty(), "lifecycle regressions: " + failures);
        });
    }

    /** The same displacement commits only on release, never on system cancellation. */
    private static void dragPastThreshold(Activity activity, FrameLayout host, int action)
            throws Exception {
        try (Fixture fixture = new Fixture(activity, host)) {
            TestFragment fragment = fixture.present();
            SlidingTestContainer container = fixture.container;
            openAnimator(container).end();
            fixture.resize(fixture.width, fixture.height);
            int finishes = container.animationFinishes;
            long downTime = SystemClock.uptimeMillis();
            float y = fixture.height * 0.5f;
            float dragX = fixture.width * 0.9f;
            touch(container, downTime, 0, MotionEvent.ACTION_DOWN, 8, y);
            touch(container, downTime, 100, MotionEvent.ACTION_MOVE, fixture.width * 0.4f, y);
            touch(container, downTime, 500, MotionEvent.ACTION_MOVE, dragX, y);
            check((Boolean) value(container, "startedTracking")
                            && progress(container) > 0f && progress(container) < 2f / 3f,
                    "fixture did not cross the close threshold");
            touch(container, downTime, 550, action, dragX, y);
            ValueAnimator settle = openAnimator(container);
            if (settle != null) settle.end();
            if (action == MotionEvent.ACTION_CANCEL) {
                check(container.getFragment() == fragment && fragment.destroyCalls == 0,
                        "system cancellation committed a close and destroyed the original screen");
                check(progress(container) == 1f && container.getFragmentView().getTranslationX() == 0f
                                && (Boolean) value(container, "isOpenned"),
                        "system cancellation retained displaced geometry");
            } else {
                check(!container.hasFragment() && fragment.destroyCalls == 1 && progress(container) == 0f,
                        "ordinary release did not commit exactly one close");
            }
            check(container.animationFinishes == finishes + 1
                            && container.lastFinishBackward == (action == MotionEvent.ACTION_CANCEL),
                    "incorrect completion for the drag owner");
            check(openAnimator(container) == null && value(container, "velocityTracker") == null
                            && !(Boolean) value(container, "startedTracking")
                            && !(Boolean) value(container, "maybeStartTracking"),
                    "drag retained an animator or tracking state");
            if (action == MotionEvent.ACTION_CANCEL) {
                // The first move acquires the drag but does not provide any displacement
                // past its new origin. Release must not reuse the previous drag's distance.
                long nextDown = downTime + 1000;
                float activationX = fixture.width * 0.4f;
                touch(container, nextDown, 0, MotionEvent.ACTION_DOWN, 8, y);
                touch(container, nextDown, 500, MotionEvent.ACTION_MOVE, activationX, y);
                check((Boolean) value(container, "startedTracking"),
                        "fresh drag could not acquire tracking after cancellation");
                touch(container, nextDown, 1000, MotionEvent.ACTION_UP, activationX, y);
                ValueAnimator rebound = openAnimator(container);
                if (rebound != null) rebound.end();
                check(container.getFragment() == fragment && fragment.destroyCalls == 0
                                && progress(container) == 1f && container.lastFinishBackward
                                && container.animationFinishes == finishes + 2,
                        "fresh drag inherited displacement from the cancelled gesture");
            }
        }
    }

    private static void unreleasedDrag(Activity activity, FrameLayout host, boolean resize)
            throws Exception {
        try (Fixture fixture = new Fixture(activity, host)) {
            TestFragment fragment = fixture.present();
            openAnimator(fixture.container).end();
            fixture.resize(fixture.width, fixture.height);
            long downTime = SystemClock.uptimeMillis();
            float activationX = fixture.width * 0.4f;
            float dragX = activationX + fixture.width * 0.25f;
            touch(fixture.container, downTime, 0, MotionEvent.ACTION_DOWN, 8, fixture.height * 0.5f);
            touch(fixture.container, downTime, 100, MotionEvent.ACTION_MOVE,
                    activationX, fixture.height * 0.5f);
            touch(fixture.container, downTime, 500, MotionEvent.ACTION_MOVE,
                    dragX, fixture.height * 0.5f);
            check((Boolean) value(fixture.container, "startedTracking"),
                    "fixture did not begin its real drag");
            check(progress(fixture.container) > 0 && progress(fixture.container) < 1
                            && openAnimator(fixture.container) == null,
                    "fixture did not create a fractional drag without an animator");
            check(value(fixture.container, "velocityTracker") != null,
                    "fixture has no active velocity tracker");
            int finishedBeforeInterruption = fixture.container.animationFinishes;

            if (resize) fixture.resize(fixture.width + 43, fixture.height - 51);
            else fixture.container.onPause();

            check(progress(fixture.container) == 1f,
                    "unreleased drag did not return to the fully open endpoint after "
                            + (resize ? "resize" : "pause"));
            check(fixture.container.getFragment() == fragment && fragment.destroyCalls == 0,
                    "unreleased drag destroyed its original screen");
            check(fixture.container.getFragmentView().getParent() == fixture.container
                            && fixture.container.getFragmentView().getTranslationX() == 0f,
                    "unreleased drag retained displaced root geometry");
            check((Boolean) value(fixture.container, "isOpenned")
                            && !(Boolean) value(fixture.container, "startedTracking")
                            && !(Boolean) value(fixture.container, "maybeStartTracking"),
                    "unreleased drag retained stale tracking ownership");
            check(value(fixture.container, "velocityTracker") == null,
                    "unreleased drag retained its velocity tracker");
            check(((Float) value(fixture.container, "swipeBackX")) == 0f,
                    "unreleased drag retained displacement state");
            check(openAnimator(fixture.container) == null,
                    "unreleased drag settlement started a new asynchronous route");
            check(fixture.container.animationFinishes == finishedBeforeInterruption + 1
                            && fixture.container.lastFinishBackward,
                    "unreleased drag did not complete its owner's cancelled-close lifecycle");

            if (!resize) fixture.container.onResume();
            // Releasing the interrupted pointer later must not close the retained screen.
            touch(fixture.container, downTime, 1000, MotionEvent.ACTION_UP,
                    dragX, fixture.height * 0.5f);
            check(fixture.container.getFragment() == fragment && fragment.destroyCalls == 0
                            && progress(fixture.container) == 1f
                            && openAnimator(fixture.container) == null
                            && fixture.container.animationFinishes == finishedBeforeInterruption + 1,
                    "late release resurrected the interrupted drag");
        }
    }

    private static void touch(RightSlidingDialogContainer container, long downTime, long offset,
            int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downTime, downTime + offset, action, x, y, 0);
        try { container.onTouchEvent(event); }
        finally { event.recycle(); }
    }

    private static Object value(RightSlidingDialogContainer container, String name) throws Exception {
        Field field = RightSlidingDialogContainer.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(container);
    }

    private interface UiTask { void run() throws Exception; }

    private static void recordFailure(ArrayList<String> failures, String name, UiTask task) throws Exception {
        try {
            task.run();
        } catch (AssertionError failure) {
            failures.add(name + ": " + failure.getMessage());
        }
    }

    private static void onMain(Instrumentation test, UiTask task) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
            return;
        }
        Throwable[] failure = {null};
        test.runOnMainSync(() -> {
            try {
                task.run();
            } catch (Throwable error) {
                failure[0] = error;
            }
        });
        if (failure[0] instanceof Exception) throw (Exception) failure[0];
        if (failure[0] instanceof Error) throw (Error) failure[0];
        if (failure[0] != null) throw new Exception(failure[0]);
    }

    /**
     * A callback from an opening route may arrive after close has taken ownership.
     * It must not steal the closing animator or leave the fragment's views attached.
     */
    private static void staleOpeningCallbackCannotPreventClose(Activity activity, FrameLayout host)
            throws Exception {
        boolean previousAnimations = SharedConfig.animationsEnabled();
        SlidingTestContainer container = new SlidingTestContainer(activity);
        TestFragment fragment = new TestFragment();
        ValueAnimator opening = null;
        ValueAnimator closing = null;
        try {
            SharedConfig.setAnimationsEnabled(true);
            host.addView(container, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            int width = Math.max(320, host.getWidth());
            int height = Math.max(640, host.getHeight());
            container.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            container.layout(0, 0, width, height);

            container.presentFragment(null, fragment);
            check(container.hasFragment(), "fixture did not attach the real fragment");
            opening = openAnimator(container);
            check(opening != null, "fixture did not start its opening animator");
            ArrayList<Animator.AnimatorListener> staleCallbacks = new ArrayList<>(opening.getListeners());
            check(!staleCallbacks.isEmpty(), "opening animator has no completion callback");
            opening.setCurrentFraction(0.5f);

            container.finishPreview();
            closing = openAnimator(container);
            check(closing != null && closing != opening, "close did not acquire a new animator");

            // All operations share one main-loop turn: no frame scheduling or sleeps.
            // Capture before close so cancellation cannot erase the delayed callback fixture.
            for (Animator.AnimatorListener listener : staleCallbacks) {
                listener.onAnimationEnd(opening);
            }
            closing.end();

            check(!container.hasFragment(),
                    "stale opening completion prevented close from destroying its fragment");
            check(container.getChildCount() == 0,
                    "closed sliding fragment left screen layers attached");
            check(fragment.destroyCalls == 1,
                    "closed fragment must be destroyed exactly once; actual=" + fragment.destroyCalls);
        } finally {
            // Stop both handles even if production lost ownership of one of them.
            cancelFixtureAnimator(opening);
            cancelFixtureAnimator(closing);
            try {
                container.onDestroy();
            } finally {
                host.removeView(container);
                SharedConfig.setAnimationsEnabled(previousAnimations);
            }
        }
    }

    private static ValueAnimator openAnimator(RightSlidingDialogContainer container) throws Exception {
        Field field = RightSlidingDialogContainer.class.getDeclaredField("openAnimator");
        field.setAccessible(true);
        return (ValueAnimator) field.get(container);
    }

    private static float progress(RightSlidingDialogContainer container) throws Exception {
        Field field = RightSlidingDialogContainer.class.getDeclaredField("openedProgress");
        field.setAccessible(true);
        return field.getFloat(container);
    }

    private static final class Fixture implements AutoCloseable {
        final FrameLayout host;
        final SlidingTestContainer container;
        final boolean previousAnimations;
        final ArrayList<ValueAnimator> animators = new ArrayList<>();
        int width;
        int height;

        Fixture(Activity activity, FrameLayout host) {
            this.host = host;
            previousAnimations = SharedConfig.animationsEnabled();
            SharedConfig.setAnimationsEnabled(true);
            container = new SlidingTestContainer(activity);
            host.addView(container, new FrameLayout.LayoutParams(-1, -1));
            resize(Math.max(320, host.getWidth()), Math.max(640, host.getHeight()));
        }

        TestFragment present() throws Exception {
            TestFragment fragment = new TestFragment();
            container.presentFragment(null, fragment);
            ValueAnimator animator = openAnimator(container);
            if (animator != null && !animators.contains(animator)) animators.add(animator);
            return fragment;
        }

        void resize(int width, int height) {
            this.width = width;
            this.height = height;
            container.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            container.layout(0, 0, width, height);
        }

        @Override
        public void close() throws Exception {
            container.onTouchEvent(null);
            ValueAnimator current = openAnimator(container);
            if (current != null && !animators.contains(current)) animators.add(current);
            for (ValueAnimator animator : animators) cancelFixtureAnimator(animator);
            try {
                container.onDestroy();
            } finally {
                host.removeView(container);
                SharedConfig.setAnimationsEnabled(previousAnimations);
            }
        }
    }

    private static void cancelFixtureAnimator(ValueAnimator animator) {
        if (animator == null) return;
        animator.removeAllListeners();
        animator.removeAllUpdateListeners();
        animator.cancel();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("RightSliding: " + message);
    }

    private static final class TestFragment extends BaseFragment {
        int destroyCalls;

        @Override
        public View createView(Context context) {
            FrameLayout content = new FrameLayout(context);
            content.setBackgroundColor(0xff28435c);
            TextView label = new TextView(context);
            label.setText("Sliding lifecycle regression fixture");
            label.setTextColor(0xffffffff);
            content.addView(label);
            return fragmentView = content;
        }

        @Override
        public void onFragmentDestroy() {
            destroyCalls++;
            super.onFragmentDestroy();
        }
    }
}
