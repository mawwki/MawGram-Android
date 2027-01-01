package local.mawgram.glass;

import android.animation.AnimatorSet;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;

import com.exteragram.messenger.maw.MawGlass;
import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawStudioBackdrop;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarLayout;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.SizeNotifierFrameLayout;

import java.lang.reflect.Field;
import java.util.ArrayList;

/** Hold the producer deterministically while navigation and the message loader make progress. */
public final class FirstFrameChecks {
    private static final class Backdrop extends MawStudioBackdrop {
        boolean live = true;
        boolean ready;
        Runnable waiting;

        Backdrop(Context context) { super(context); }

        public boolean usesStudioSurface() { return live; }
        public boolean awaitStudioFrame(Runnable callback) {
            if (!live || ready) return false;
            check(waiting == null, "two listeners on one backdrop");
            waiting = callback;
            return true;
        }
        public void cancelStudioFrame(Runnable callback) {
            if (waiting == callback) waiting = null;
        }
        void publish() {
            ready = true;
            Runnable listener = waiting;
            waiting = null;
            if (listener != null) listener.run();
        }
    }

    private static final class Page extends BaseFragment {
        int starts, ends;
        @Override public ActionBar createActionBar(Context context) { return null; }
        @Override public View createView(Context context) { return fragmentView = new View(context); }
        @Override public void onTransitionAnimationStart(boolean open, boolean backward) {
            super.onTransitionAnimationStart(open, backward);
            if (!open && !backward) starts++;
        }
        @Override public void onTransitionAnimationEnd(boolean open, boolean backward) {
            super.onTransitionAnimationEnd(open, backward);
            if (!open && !backward) ends++;
        }
    }

    private static final class Chat extends ChatActivity {
        final Backdrop backdrop;
        final boolean load;
        AnimatorSet custom;
        int starts, ends, customRequests;
        SizeNotifierFrameLayout root;

        Chat(Context context, boolean load) {
            super(new Bundle());
            hasOwnBackground = true;
            backdrop = new Backdrop(context);
            this.load = load;
        }

        @Override public boolean onFragmentCreate() { return true; }
        @Override public ActionBar createActionBar(Context context) { return null; }
        @Override public View createView(Context context) {
            root = new SizeNotifierFrameLayout(context);
            root.addView(root.backgroundView = backdrop);
            return fragmentView = root;
        }
        @Override public SizeNotifierFrameLayout getContentView() { return root; }
        @Override public void onResume() { isPaused = false; }
        @Override public void onPause() { isPaused = true; }
        @Override public void onBecomeFullyHidden() {}
        @Override public void onBecomeFullyVisible() {}
        @Override public void onRemoveFromParent() {}
        @Override public void onFragmentDestroy() { isFinished = true; }
        @Override public boolean needDelayOpenAnimation() { return load; }
        @Override public AnimatorSet onCustomTransitionAnimation(boolean open, Runnable callback) {
            if (open) customRequests++;
            return open ? custom : null;
        }
        @Override public void onTransitionAnimationStart(boolean open, boolean backward) { if (open) starts++; }
        @Override public void onTransitionAnimationEnd(boolean open, boolean backward) {
            if (open) {
                if (!backward) check(starts == ends + 1,
                        "open ended without a matching start: starts=" + starts + " ends=" + ends);
                ends++;
            }
        }
        @Override public void onTransitionAnimationProgress(boolean open, float progress) {}
    }

    public static void run(Instrumentation test, Activity activity, FrameLayout host) throws Exception {
        Throwable[] failure = {null};
        test.runOnMainSync(() -> {
            int mode = MawGlass.currentStyleMode();
            boolean animations = SharedConfig.animationsEnabled();
            try {
                MawGlass.setStyleMode(0);
                SharedConfig.setAnimationsEnabled(true);
                verifyColdDrawable(activity);
                for (String scenario : new String[]{"cold", "data-first", "frame-first", "recreated",
                        "cancel", "cancel-alpha", "cancel-data", "cancel-recreated", "cancel-ime", "custom",
                        "clear", "ready", "static", "alpha", "preview-cancel", "preview-data",
                        "preview-ime", "no-animation"}) {
                    exercise(activity, host, scenario);
                }
                for (boolean interrupt : new boolean[]{false, true}) returnToChat(activity, host, interrupt);
            } catch (Throwable t) {
                failure[0] = t;
            } finally {
                SharedConfig.setAnimationsEnabled(animations);
                MawGlass.setStyleMode(mode);
            }
        });
        if (failure[0] != null) throw new Exception("opening chat before first wallpaper frame", failure[0]);
    }

    // An ordinary pop reattaches a previously detached chat with a new producer.
    private static void returnToChat(Activity activity, FrameLayout host, boolean interrupt) throws Exception {
        ActionBarLayout route = new ActionBarLayout(activity, false);
        route.setFragmentStack(new ArrayList<>());
        host.addView(route, new FrameLayout.LayoutParams(320, 480));
        try {
            route.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY));
            route.layout(0, 0, 320, 480);
            Chat chat = new Chat(activity, false);
            check(route.addFragmentToStack(chat) && route.addFragmentToStack(new Page()), "stack rejected");
            int starts = chat.starts, ends = chat.ends;
            route.closeLastFragment(true);
            Runnable ready = chat.backdrop.waiting;
            check(ready != null && get(route, "currentAnimation") == null
                            && route.containerView.getAlpha() == 0f && route.containerViewBack.getAlpha() == 1f,
                    "returning chat exposed before its new surface produced a frame");
            if (interrupt) {
                route.startActivityForResult(null, 0);
                check(chat.backdrop.waiting == null, "returning chat retained a frame callback");
                ready.run();
            } else {
                chat.backdrop.publish();
                check(get(route, "currentAnimation") != null
                                && route.containerView.getLayerType() == View.LAYER_TYPE_NONE,
                        "returning chat did not start on its live wallpaper frame");
                route.finishNavigationTransition();
            }
            check(route.getLastFragment() == chat && chat.starts == starts + 1 && chat.ends == ends + 1
                            && route.containerView.getAlpha() == 1f && route.containerView.getScaleX() == 1f
                            && get(route, "currentAnimation") == null && !route.isTransitionAnimationInProgress(),
                    "returning chat failed to settle after frame or interruption");
        } finally {
            route.finishNavigationTransition();
            route.removeAllFragments();
            host.removeView(route);
        }
    }

    private static void verifyColdDrawable(Activity activity) {
        int style = MawConfig.intValue("maw_studio_bg_style");
        boolean video = MawConfig.boolValue("maw_video_bg_enabled");
        try {
            MawConfig.setBool("maw_video_bg_enabled", false);
            MawConfig.setInt("maw_studio_bg_style", 1);
            check(MawGlass.studioBackground(), "missing Studio configuration");
            SizeNotifierFrameLayout content = new SizeNotifierFrameLayout(activity);
            content.setBackgroundImage(null, false);
            View owner = content.backgroundView;
            check(owner instanceof MawStudioBackdrop, "Studio has no owner before Telegram drawable loads");
            ColorDrawable loaded = new ColorDrawable(0xff345678);
            content.setBackgroundImage(loaded, false);
            check(content.backgroundView == owner && content.getChildCount() == 1
                    && content.getBackgroundImage() == loaded, "loaded drawable replaced the live owner");
        } finally {
            MawConfig.setInt("maw_studio_bg_style", style);
            MawConfig.setBool("maw_video_bg_enabled", video);
        }
    }

    private static void exercise(Activity activity, FrameLayout host, String scenario) throws Exception {
        ActionBarLayout route = new ActionBarLayout(activity, false);
        route.setFragmentStack(new ArrayList<>());
        host.addView(route, new FrameLayout.LayoutParams(320, 480));
        try {
            route.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY));
            route.layout(0, 0, 320, 480);
            boolean alpha = scenario.endsWith("alpha");
            boolean preview = scenario.startsWith("preview-");
            boolean noAnimation = "no-animation".equals(scenario);
            Page page = new Page();
            if (alpha) route.setUseAlphaAnimations(true);
            else check(route.addFragmentToStack(page), "root rejected");
            Chat chat = new Chat(activity, scenario.endsWith("-first") || scenario.endsWith("recreated")
                    || scenario.endsWith("-data") || "custom".equals(scenario));
            if ("custom".equals(scenario)) chat.custom = new AnimatorSet();
            chat.backdrop.live = !"static".equals(scenario);
            chat.backdrop.ready = "ready".equals(scenario);
            check(route.presentFragment(new INavigationLayout.NavigationParams(chat)
                    .setNoAnimation(noAnimation).setPreview(preview)), "chat rejected");
            View front = (View) get(route, "containerView");
            if (noAnimation) {
                check(chat.starts == 1 && chat.ends == 1 && chat.backdrop.waiting == null
                        && front.getAlpha() == 1f, "non-animated navigation stalled");
                return;
            }
            if (chat.backdrop.live && !chat.backdrop.ready) {
                check(get(route, "currentAnimation") == null && chat.starts == 0 && chat.customRequests == 0,
                        scenario + " chat started before first wallpaper frame, layer=" + front.getLayerType());
                check(front.getAlpha() == 0f && route.isTransitionAnimationInProgress(),
                        scenario + " waiting chat should be attached at zero alpha");
                if ("cold".equals(scenario)) {
                    Field start = ActionBarLayout.class.getDeclaredField("transitionAnimationStartTime");
                    start.setAccessible(true);
                    start.setLong(route, System.currentTimeMillis() - 2000);
                    check(route.checkTransitionAnimation() && chat.ends == 0 && front.getAlpha() == 0f,
                            "animation watchdog bypassed slow first frame");
                }
                if ("data-first".equals(scenario)) {
                    route.resumeDelayedFragmentAnimation();
                    check(get(route, "currentAnimation") == null && chat.starts == 0, "message data bypassed frame");
                }
                Runnable late = chat.backdrop.waiting;
                if ("clear".equals(scenario)) {
                    check(late != null, "missing frame request before stack clear");
                    route.removeAllFragments();
                    late.run();
                    check(chat.starts == 1 && chat.ends == 1 && chat.customRequests == 0
                            && chat.backdrop.waiting == null && route.getFragmentStack().isEmpty()
                            && !route.isTransitionAnimationInProgress(), "frame request outlived its stack");
                    return;
                }
                if (preview) {
                    check(late != null, "preview never requested a frame");
                    Runnable deferred = null;
                    if ("preview-data".equals(scenario)) {
                        chat.backdrop.publish();
                        deferred = (Runnable) get(route, "delayedOpenAnimationRunnable");
                        check(deferred != null && chat.starts == 0, "preview bypassed pending data");
                    } else if ("preview-ime".equals(scenario)) {
                        setKeyboardVisible(front, true);
                        chat.backdrop.publish();
                        setKeyboardVisible(front, false);
                        deferred = (Runnable) get(route, "waitingForKeyboardCloseRunnable");
                        check(deferred != null && chat.starts == 1, "preview bypassed keyboard resize");
                    }
                    route.finishPreviewFragment();
                    check(!route.isTransitionAnimationInProgress() && chat.backdrop.waiting == null
                            && get(route, "onOpenAnimationEndRunnable") == null
                            && get(route, "delayedOpenAnimationRunnable") == null
                            && get(route, "waitingForKeyboardCloseRunnable") == null,
                            scenario + " dismissed preview retained its open callbacks");
                    late.run();
                    if (deferred != null) deferred.run();
                    check(chat.starts == 1 && chat.ends == 1 && chat.customRequests == 0
                            && route.getLastFragment() == page && get(route, "currentAnimation") == null,
                            scenario + " dismissed preview started after late callback");
                    return;
                }
                if (scenario.startsWith("cancel")) {
                    check(late != null, "no first-frame request");
                    if (chat.load) {
                        chat.backdrop.publish();
                        check(chat.starts == 0 && get(route, "delayedOpenAnimationRunnable") != null,
                                "frame bypassed pending data");
                        if ("cancel-recreated".equals(scenario)) {
                            chat.backdrop.ready = false;
                            route.resumeDelayedFragmentAnimation();
                            late = chat.backdrop.waiting;
                            check(late != null && chat.starts == 0, "missing request after data load");
                        }
                    } else if ("cancel-ime".equals(scenario)) {
                        setKeyboardVisible(front, true);
                        chat.backdrop.publish();
                        setKeyboardVisible(front, false);
                        chat.backdrop.ready = false;
                        ((Runnable) get(route, "waitingForKeyboardCloseRunnable")).run();
                        late = chat.backdrop.waiting;
                        check(late != null && chat.starts == 1, "missing request after keyboard resize");
                    }
                    int requests = chat.customRequests;
                    route.finishNavigationTransition();
                    check(chat.starts == 1 && chat.ends == 1 && chat.backdrop.waiting == null
                            && chat.customRequests == requests && get(route, "currentAnimation") == null
                            && !route.isTransitionAnimationInProgress(),
                            scenario + " failed to commit open before first frame");
                    check(alpha || page.starts == 1 && page.ends == 1,
                            scenario + " unbalanced previous page callbacks");
                    check(route.presentFragment(new Page()), "next page rejected");
                    Object next = get(route, "currentAnimation");
                    late.run();
                    check(next != null && get(route, "currentAnimation") == next && chat.starts == 1
                            && chat.ends == 1 && chat.customRequests == requests,
                            scenario + " retired frame stole next transition");
                    return;
                }
                chat.backdrop.publish();
                if ("frame-first".equals(scenario) || "recreated".equals(scenario)) {
                    check(get(route, "currentAnimation") == null && chat.starts == 0, "frame bypassed message data");
                    chat.backdrop.ready = !"recreated".equals(scenario);
                    route.resumeDelayedFragmentAnimation();
                    if ("recreated".equals(scenario)) {
                        late.run();
                        check(chat.backdrop.waiting != null && chat.starts == 0
                                && get(route, "currentAnimation") == null, "recreated surface reused stale frame");
                        chat.backdrop.publish();
                    }
                }
                if (late != null) late.run();
            }
            AnimatorSet animation = (AnimatorSet) get(route, "currentAnimation");
            check(animation != null && chat.starts == 1, scenario + " expected exactly one start");
            if (chat.custom != null) {
                check(animation == chat.custom && chat.customRequests == 1 && chat.ends == 0,
                        "custom animator did not own the open");
            }
            if (chat.backdrop.live) {
                check(front.getLayerType() == View.LAYER_TYPE_NONE && route.getLayerType() == View.LAYER_TYPE_NONE,
                        "cached live surface");
            } else {
                check(chat.backdrop.waiting == null, "static wallpaper acquired a frame callback");
            }
            route.finishNavigationTransition();
            check(chat.ends == 1 && !route.isTransitionAnimationInProgress(), scenario + " settlement");
        } finally {
            route.finishNavigationTransition();
            route.removeAllFragments();
            host.removeView(route);
        }
    }

    private static void setKeyboardVisible(View front, boolean visible) throws Exception {
        Field keyboard = ActionBarLayout.LayoutContainer.class.getDeclaredField("isKeyboardVisible");
        keyboard.setAccessible(true);
        keyboard.setBoolean(front, visible);
    }

    private static Object get(ActionBarLayout route, String name) throws Exception {
        Field field = ActionBarLayout.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(route);
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
