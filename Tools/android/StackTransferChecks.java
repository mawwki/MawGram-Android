package local.mawgram.glass;

import android.animation.AnimatorSet;
import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Point;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;
import com.exteragram.messenger.ExteraConfig;
import com.exteragram.messenger.utils.ui.TabletSplitUiHelper;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarLayout;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.DrawerLayoutContainer;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.SizeNotifierFrameLayout;
import org.telegram.ui.DialogsActivity;

/** Exercises the production pane-transfer transaction, without touching the activity's real stacks. */
public final class StackTransferChecks {
    private StackTransferChecks() {}

    private static final class Page extends BaseFragment {
        int created, destroyed, viewsCreated, pauses, resumes, removals;
        boolean fullyVisible, viewBindingsValid;
        Page() { hasOwnBackground = true; }
        @Override public boolean onFragmentCreate() { created++; return true; }
        @Override public ActionBar createActionBar(Context context) { return null; }
        @Override public View createView(Context context) {
            viewsCreated++;
            viewBindingsValid = true;
            return fragmentView = new View(context);
        }
        @Override public void onResume() { super.onResume(); resumes++; }
        @Override public void onPause() { super.onPause(); pauses++; }
        @Override public void onBecomeFullyVisible() { super.onBecomeFullyVisible(); fullyVisible = true; }
        @Override public void onBecomeFullyHidden() { super.onBecomeFullyHidden(); fullyVisible = false; }
        @Override public void onRemoveFromParent() { super.onRemoveFromParent(); removals++; viewBindingsValid = false; }
        @Override public void onFragmentDestroy() { destroyed++; isFinished = true; }
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Object get(Object owner, String name) throws Exception {
        return field(owner.getClass(), name).get(owner);
    }

    private static void set(Object owner, String name, Object value) throws Exception {
        field(owner.getClass(), name).set(owner, value);
    }

    // Let the test control AndroidUtilities.isTablet without persisting a device preference.
    private static final class AutomaticTabletMode implements AutoCloseable {
        private final Object pref;
        private final Field cache;
        private final int saved;

        AutomaticTabletMode() throws Exception {
            saved = ExteraConfig.getTabletMode();
            Field delegate = field(ExteraConfig.class, "tabletMode$delegate");
            pref = delegate.get(null);
            cache = field(delegate.getType(), "cache");
            cache.set(pref, 0);
        }

        @Override public void close() throws IllegalAccessException {
            cache.set(pref, saved);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private interface MainJob { void run() throws Exception; }

    private static void main(Instrumentation instrumentation, MainJob job) throws Exception {
        Throwable[] failure = {null};
        instrumentation.runOnMainSync(() -> {
            try { job.run(); } catch (Throwable error) { failure[0] = error; }
        });
        if (failure[0] != null) throw new Exception("main-thread check", failure[0]);
    }

    private static boolean hostResumed(Activity activity) throws Exception {
        Object lifecycle = Class.forName("androidx.lifecycle.LifecycleOwner")
                .getMethod("getLifecycle").invoke(activity);
        Object state = Class.forName("androidx.lifecycle.Lifecycle")
                .getMethod("getCurrentState").invoke(lifecycle);
        return "RESUMED".equals(String.valueOf(state));
    }

    private static void awaitHostState(Instrumentation instrumentation, Activity activity, boolean resumed) throws Exception {
        boolean[] matches = {false};
        for (int i = 0; i < 50; i++) {
            main(instrumentation, () -> {
                check(!activity.isDestroyed() && !activity.isFinishing(), "host was destroyed during lifecycle check");
                matches[0] = hostResumed(activity) == resumed;
            });
            if (matches[0]) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("host lifecycle did not become " + (resumed ? "RESUMED" : "paused"));
    }

    private static void finish(ActionBarLayout route) throws Exception {
        Method method = ActionBarLayout.class.getDeclaredMethod("onAnimationEndCheck", boolean.class);
        method.setAccessible(true);
        method.invoke(route, true);
    }

    private static ActionBarLayout route(Activity activity, FrameLayout host) {
        ActionBarLayout route = new ActionBarLayout(activity, false);
        route.setFragmentStack(new ArrayList<>());
        host.addView(route, new FrameLayout.LayoutParams(320, 480));
        route.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY));
        route.layout(0, 0, 320, 480);
        return route;
    }

    public static void run(Instrumentation instrumentation, Activity activity, FrameLayout host) throws Exception {
        runCases(instrumentation, activity, host, true);
    }

    public static void runLifecycle(Instrumentation instrumentation, Activity activity, FrameLayout host) throws Exception {
        runCases(instrumentation, activity, host, false);
        main(instrumentation, () -> tabletRebuild(activity));
    }

    /** Keep production pane classification, but don't start a message list or access an account. */
    private static final class DialogList extends DialogsActivity {
        int viewsCreated;
        DialogList() { super(new Bundle()); hasOwnBackground = true; }
        @Override public ActionBar createActionBar(Context context) { return null; }
        @Override public View createView(Context context) {
            viewsCreated++;
            return fragmentView = new View(context);
        }
        @Override public void onBecomeFullyHidden() {}
        @Override public void onBecomeFullyVisible() {}
        @Override public void onResume() { isPaused = false; }
        @Override public void onPause() { isPaused = true; }
        @Override public void setOpenedDialogId(long dialogId, long topicId) {}
    }

    private static final class Chat extends ChatActivity {
        int viewsCreated;
        Chat() { super(new Bundle()); hasOwnBackground = true; }
        @Override public ActionBar createActionBar(Context context) { return null; }
        @Override public View createView(Context context) {
            viewsCreated++;
            return fragmentView = new View(context);
        }
        @Override public void onBecomeFullyHidden() {}
        @Override public void onBecomeFullyVisible() {}
        @Override public void onRemoveFromParent() {}
        @Override public void onResume() { isPaused = false; }
        @Override public void onPause() { isPaused = true; }
    }

    /** Let LaunchActivity create and delegate the actual new panes in a detached drawer. */
    private static void tabletRebuild(Activity activity) throws Exception {
        String[] names = {"actionBarLayout", "rightActionBarLayout", "layersActionBarLayout",
                "drawerLayoutContainer", "launchLayout", "tabletSplit", "backgroundTablet", "shadowTablet",
                "mainFragmentsStack", "rightFragmentsStack", "layerFragmentsStack"};
        Object[] saved = new Object[names.length];
        for (int i = 0; i < names.length; i++) saved[i] = get(activity, names[i]);
        Field tablet = field(AndroidUtilities.class, "isTablet");
        Field wasTablet = field(AndroidUtilities.class, "wasTablet");
        Object oldTablet = tablet.get(null), oldWasTablet = wasTablet.get(null);
        boolean oldDisabled = SharedConfig.forceDisableTabletMode;
        int softInput = activity.getWindow().getAttributes().softInputMode;
        try (AutomaticTabletMode ignored = new AutomaticTabletMode()) {
            SharedConfig.forceDisableTabletMode = false;
            tablet.set(null, true);
            wasTablet.set(null, false);
            ActionBarLayout primary = new ActionBarLayout(activity, false);
            DialogList dialogs = new DialogList();
            Chat chat = new Chat();
            Page overlay = new Page();
            ArrayList<BaseFragment> stack = new ArrayList<>();
            stack.add(dialogs);
            stack.add(chat);
            stack.add(overlay);
            primary.setFragmentStack(stack);
            primary.showLastFragment();
            set(activity, "mainFragmentsStack", stack);
            set(activity, "rightFragmentsStack", new ArrayList<BaseFragment>());
            set(activity, "layerFragmentsStack", new ArrayList<BaseFragment>());
            set(activity, "actionBarLayout", primary);
            set(activity, "rightActionBarLayout", null);
            set(activity, "layersActionBarLayout", null);
            set(activity, "launchLayout", null);
            set(activity, "drawerLayoutContainer", new DrawerLayoutContainer(activity));

            Method changeMode = activity.getClass().getDeclaredMethod("invalidateTabletMode");
            changeMode.setAccessible(true);
            changeMode.invoke(activity);
            ActionBarLayout right = (ActionBarLayout) get(activity, "rightActionBarLayout");
            ActionBarLayout layers = (ActionBarLayout) get(activity, "layersActionBarLayout");
            check(primary.getLastFragment() == dialogs && right.getLastFragment() == chat
                            && layers.getLastFragment() == overlay,
                    "phone stack was not partitioned into main, right and layer panes");
            int mainCount = dialogs.viewsCreated, rightCount = chat.viewsCreated, layersCount = overlay.viewsCreated - 1;
            check(dialogs.getFragmentView().getParent() == get(primary, "containerView")
                            && chat.getFragmentView().getParent() == get(right, "containerView")
                            && overlay.getFragmentView().getParent() == get(layers, "containerView"),
                    "tablet rebuild did not attach the visible roots");

            // A later independent request must still propagate from layers to the other panes.
            Method rebuild = activity.getClass().getMethod("rebuildAllFragments", boolean.class);
            rebuild.invoke(activity, true);
            check(dialogs.viewsCreated == mainCount + 1 && chat.viewsCreated == rightCount + 1
                            && overlay.viewsCreated == layersCount + 2,
                    "explicit rebuild did not recreate each visible pane once");

            // Returning to a single pane must route subsequent rebuilds to its live owner.
            tablet.set(null, false);
            wasTablet.set(null, true);
            changeMode.invoke(activity);
            check(primary.getLastFragment() == overlay && overlay.viewsCreated == layersCount + 3
                            && overlay.getFragmentView().getParent() == get(primary, "containerView"),
                    "returning to phone mode did not rebuild the top page once");
            rebuild.invoke(activity, true);
            int phoneCount = overlay.viewsCreated - (layersCount + 3);
            check(mainCount == 1 && rightCount == 1 && layersCount == 1 && phoneCount == 1
                            && dialogs.viewsCreated == mainCount + 1 && chat.viewsCreated == rightCount + 1,
                    "expected one creation per visible pane: entering tablet main=" + mainCount
                            + ", right=" + rightCount + ", layers=" + layersCount
                            + "; explicit phone rebuild after leaving tablet=" + phoneCount);
        } finally {
            for (int i = 0; i < names.length; i++) set(activity, names[i], saved[i]);
            SharedConfig.forceDisableTabletMode = oldDisabled;
            tablet.set(null, oldTablet);
            wasTablet.set(null, oldWasTablet);
            activity.getWindow().setSoftInputMode(softInput);
        }
    }

    /** Reassigning the stack does not retire a screen that keeps its navigation owner. */
    public static void runRestore(Instrumentation instrumentation, Activity activity, FrameLayout host) throws Exception {
        Throwable[] failure = {null};
        instrumentation.runOnMainSync(() -> {
            try {
                for (boolean sameList : new boolean[]{true, false}) {
                    ActionBarLayout route = route(activity, host);
                    try {
                        Page active = new Page();
                        check(route.addFragmentToStack(active), "restore page rejected");
                        View originalRoot = active.getFragmentView();
                        route.setFragmentStack(sameList ? route.getFragmentStack() : new ArrayList<>(route.getFragmentStack()));
                        route.showLastFragment();
                        check(active.getParentLayout() == route, "restore changed navigation owner; sameList=" + sameList);
                        check(active.getFragmentView().getParent() == get(route, "containerView"),
                                "restored root is not in the live container; sameList=" + sameList);
                        check(active.viewBindingsValid,
                                "restore retired view bindings without rebuilding them; removals=" + active.removals + "; sameList=" + sameList);
                        check(active.getFragmentView() == originalRoot && active.viewsCreated == 1,
                                "same-owner restore unnecessarily rebuilt the active root; sameList=" + sameList);
                        check(active.removals == 0 && active.pauses == 0 && active.resumes == 1,
                                "same-owner restore retired the active lifecycle: removals=" + active.removals
                                        + " pauses=" + active.pauses + " resumes=" + active.resumes + "; sameList=" + sameList);
                        check(active.created == 1 && active.destroyed == 0 && !active.isFinished,
                                "same-owner restore recreated the fragment lifecycle; sameList=" + sameList);
                        check(active.fullyVisible && !active.isPaused(), "restored page is not active; sameList=" + sameList);
                    } finally {
                        finish(route);
                        route.removeAllFragments();
                        host.removeView(route);
                    }
                }
            } catch (Throwable error) { failure[0] = error; }
        });
        if (failure[0] != null) throw new Exception("same-owner stack restoration", failure[0]);
    }

    /** A real Activity pause remains authoritative while its navigation panes are repartitioned. */
    public static void runPausedTransfer(Instrumentation instrumentation, Activity activity, FrameLayout host) throws Exception {
        ActionBarLayout[] source = {null}, destination = {null};
        Page[] pages = {null, null};
        Application.ActivityLifecycleCallbacks callbacks = new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityPaused(Activity owner) {
                if (owner != activity) return;
                // These routes are fixture children, not the activity's real stacks. Dispatch
                // their owner's real callbacks just as LaunchActivity does for its panes.
                source[0].onPause();
                destination[0].onPause();
            }
            @Override public void onActivityResumed(Activity owner) {
                if (owner != activity) return;
                source[0].onResume();
                destination[0].onResume();
            }
            @Override public void onActivityCreated(Activity owner, Bundle state) {}
            @Override public void onActivityStarted(Activity owner) {}
            @Override public void onActivityStopped(Activity owner) {}
            @Override public void onActivitySaveInstanceState(Activity owner, Bundle state) {}
            @Override public void onActivityDestroyed(Activity owner) {}
        };
        boolean[] registered = {false};
        try {
            awaitHostState(instrumentation, activity, true);
            main(instrumentation, () -> {
                source[0] = route(activity, host);
                destination[0] = route(activity, host);
                check(source[0].addFragmentToStack(pages[0] = new Page()), "paused transfer root rejected");
                check(source[0].addFragmentToStack(pages[1] = new Page()), "paused transfer page rejected");
                activity.getApplication().registerActivityLifecycleCallbacks(callbacks);
                registered[0] = true;
                check(activity.moveTaskToBack(true), "host task could not be sent to background");
            });
            awaitHostState(instrumentation, activity, false);
            main(instrumentation, () -> {
                Page root = pages[0], moved = pages[1];
                check(moved.isPaused() && moved.pauses == 1, "real Activity pause did not reach fixture pane");
                check(moved.resumes == 1, "page resumed before the paused transfer");
                source[0].transferFragmentsTo(destination[0], 1);
                check(!hostResumed(activity), "host resumed during background transfer");
                check(moved.getParentLayout() == destination[0]
                                && moved.getFragmentView().getParent() == get(destination[0], "containerView"),
                        "background transfer did not install the destination root");
                check(moved.isPaused() && moved.resumes == 1,
                        "background transfer resumed destination before its Activity: resumes=" + moved.resumes);
                check(root.isPaused() && root.resumes == 1,
                        "background transfer resumed revealed source before its Activity: resumes=" + root.resumes);
            });
            main(instrumentation, () -> activity.startActivity(new Intent(Intent.ACTION_MAIN)
                    .setClassName(activity, activity.getClass().getName()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
            awaitHostState(instrumentation, activity, true);
            main(instrumentation, () -> {
                Page root = pages[0], moved = pages[1];
                check(!moved.isPaused() && moved.resumes == 2, "destination did not resume with its actual Activity");
                check(!root.isPaused() && root.resumes == 2, "revealed source did not resume with its actual Activity");
            });
        } finally {
            main(instrumentation, () -> {
                if (registered[0]) activity.getApplication().unregisterActivityLifecycleCallbacks(callbacks);
                for (ActionBarLayout route : new ActionBarLayout[]{source[0], destination[0]}) {
                    if (route == null) continue;
                    finish(route);
                    route.removeAllFragments();
                    host.removeView(route);
                }
                activity.startActivity(new Intent(Intent.ACTION_MAIN).setClassName(activity, activity.getClass().getName())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            });
            awaitHostState(instrumentation, activity, true);
        }
    }

    private static void runCases(Instrumentation instrumentation, Activity activity, FrameLayout host, boolean closingTransition) throws Exception {
        check(activity.getClass().getName().equals("org.telegram.ui.LaunchActivity"), "pane transfer requires LaunchActivity");
        Throwable[] failure = {null};
        // Save, substitute, invoke and restore within a single main-thread turn. Configuration,
        // queued animation callbacks and real activity navigation cannot observe the fixture.
        instrumentation.runOnMainSync(() -> {
            try {
                Object launch = activity;
                String[] names = {"actionBarLayout", "rightActionBarLayout", "backgroundTablet",
                        "tabletSplit", "tabletFullSize"};
                Object[] original = new Object[names.length];
                for (int i = 0; i < names.length; i++) original[i] = get(launch, names[i]);
                Field tablet = field(AndroidUtilities.class, "isTablet");
                Field wasTablet = field(AndroidUtilities.class, "wasTablet");
                Object oldTablet = tablet.get(null), oldWasTablet = wasTablet.get(null);
                boolean oldDisabled = SharedConfig.forceDisableTabletMode;
                boolean oldMultiwindow = AndroidUtilities.isInMultiwindow;
                Point oldSize = new Point(AndroidUtilities.displaySize);
                Method checkLayout = launch.getClass().getDeclaredMethod("checkLayout");
                checkLayout.setAccessible(true);
                try (AutomaticTabletMode ignored = new AutomaticTabletMode()) {
                    SharedConfig.forceDisableTabletMode = false;
                    tablet.set(null, true);
                    wasTablet.set(null, null);
                    AndroidUtilities.isInMultiwindow = true;
                    set(launch, "backgroundTablet", new SizeNotifierFrameLayout(activity));
                    set(launch, "tabletSplit", new TabletSplitUiHelper(host, new TabletSplitUiHelper.Callback() {
                        @Override public boolean canResize() { return false; }
                        @Override public void onResized() {}
                    }));
                    for (boolean splitting : new boolean[]{true, false}) {
                        ActionBarLayout main = route(activity, host), right = route(activity, host);
                        try {
                            set(launch, "actionBarLayout", main);
                            set(launch, "rightActionBarLayout", right);
                            set(launch, "tabletFullSize", splitting);
                            AndroidUtilities.displaySize.set(AndroidUtilities.dp(splitting ? 900 : 400), AndroidUtilities.dp(1000));
                            Page root = new Page(), remaining = new Page(), closing = new Page();
                            check(main.addFragmentToStack(root), "root rejected");
                            ActionBarLayout source = splitting ? main : right;
                            check(source.addFragmentToStack(remaining), "remaining rejected");
                            if (closingTransition) {
                                check(source.presentFragment(new INavigationLayout.NavigationParams(closing).setNoAnimation(true)), "closing page rejected");
                                source.closeLastFragment(true);
                                AnimatorSet animator = (AnimatorSet) get(source, "currentAnimation");
                                check(animator != null && source.isTransitionAnimationInProgress(), "close transition missing");
                                animator.pause();
                            }
                            checkLayout.invoke(launch);
                            ActionBarLayout destination = splitting ? right : main;
                            check(!source.isTransitionAnimationInProgress(), "old pane still owns transition after transfer; splitting=" + splitting);
                            if (closingTransition) {
                                check(closing.destroyed == 1, "closing page completed " + closing.destroyed + " times");
                                check(!destination.getFragmentStack().contains(closing), "closing page transferred before close committed");
                            } else {
                                check(remaining.destroyed == 0, "live pane transfer destroyed fragment " + remaining.destroyed + " times; splitting=" + splitting);
                                check(remaining.created == 1, "live pane transfer recreated fragment " + remaining.created + " times; splitting=" + splitting);
                                check(!remaining.isFinished, "live pane transfer left fragment finished; splitting=" + splitting);
                                check(remaining.viewBindingsValid, "live pane transfer reused bindings retired by onRemoveFromParent; splitting=" + splitting);
                                check(remaining.viewsCreated == 2, "pane-bound view was not reconstructed exactly once; splitting=" + splitting);
                                check(remaining.pauses == 1 && remaining.resumes == 2,
                                        "moved page lifecycle duplicated: pauses=" + remaining.pauses + " resumes=" + remaining.resumes + "; splitting=" + splitting);
                                check(remaining.fullyVisible && !remaining.isPaused(), "destination top is not active; splitting=" + splitting);
                                if (splitting) {
                                    check(root.fullyVisible && !root.isPaused(), "revealed source top is not active");
                                } else {
                                    check(!root.fullyVisible && root.isPaused(), "covered destination top remains active");
                                    check(root.pauses == 1, "covered destination top paused " + root.pauses + " times");
                                }
                            }
                            check(destination.getLastFragment() == remaining, "wrong destination top");
                            check(remaining.getParentLayout() == destination, "wrong destination owner");
                            check(remaining.getFragmentView().getParent() == get(destination, "containerView"), "destination root detached");
                            if (closingTransition) check(closing.getFragmentView() == null || closing.getFragmentView().getParent() == null, "closed root attached");
                            // A late completion from the retired transaction must be inert.
                            finish(source);
                            check(remaining.getParentLayout() == destination && closing.destroyed == (closingTransition ? 1 : 0),
                                    "retired transaction changed destination ownership");
                        } finally {
                            finish(main);
                            finish(right);
                            main.removeAllFragments();
                            right.removeAllFragments();
                            host.removeView(main);
                            host.removeView(right);
                        }
                    }
                } finally {
                    for (int i = 0; i < names.length; i++) set(launch, names[i], original[i]);
                    AndroidUtilities.displaySize.set(oldSize.x, oldSize.y);
                    AndroidUtilities.isInMultiwindow = oldMultiwindow;
                    SharedConfig.forceDisableTabletMode = oldDisabled;
                    tablet.set(null, oldTablet);
                    wasTablet.set(null, oldWasTablet);
                }
            } catch (Throwable error) { failure[0] = error; }
        });
        if (failure[0] != null) throw new Exception(closingTransition ? "pane transfer during close" : "pane transfer lifecycle", failure[0]);
    }
}
