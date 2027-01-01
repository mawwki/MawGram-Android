package local.mawgram.glass;

import android.animation.AnimatorSet;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import com.exteragram.messenger.maw.MawGlass;
import com.exteragram.messenger.maw.MawMotion;

import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarLayout;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.ViewPagerFixed;
import org.telegram.ui.ViewPagerActivity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;

/** Check actual pager pixels over a blue wallpaper, including the old gap at 32%. */
public final class TabTransitionChecks {
    private static final int SIZE = 400;

    private static final class Pager extends ViewPagerActivity {
        @Override protected int getStartPosition() { return 0; }
        @Override protected int getFragmentsCount() { return 3; }
        @Override protected BaseFragment createBaseFragmentAt(int position) {
            return new BaseFragment() {
                { hasOwnBackground = true; }
                @Override public ActionBar createActionBar(Context context) { return null; }
                @Override public View createView(Context context) {
                    fragmentView = new View(context);
                    if (position != 1) fragmentView.setBackgroundColor(position == 0 ? Color.RED : Color.GREEN);
                    return fragmentView;
                }
            };
        }
        ViewPagerFixed pages() { return viewPager; }
    }

    public static void run(Instrumentation test, Activity activity) throws Exception {
        Throwable[] failure = {null};
        test.runOnMainSync(() -> {
            int previous = MawGlass.currentStyleMode();
            try {
                MawGlass.setStyleMode(MawGlass.STYLE_GLASS_MD3E);
                exercise(activity);
            } catch (Throwable t) {
                failure[0] = t;
            } finally {
                MawGlass.setStyleMode(previous);
            }
        });
        if (failure[0] != null) throw new Exception("tab composition", failure[0]);
    }

    private static void exercise(Activity activity) throws Exception {
        ActionBarLayout route = new ActionBarLayout(activity, false);
        route.setFragmentStack(new ArrayList<>());
        ViewGroup root = (ViewGroup) activity.getWindow().getDecorView();
        root.addView(route, new ViewGroup.LayoutParams(SIZE, SIZE));
        Bitmap bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        try {
            Pager screen = new Pager();
            check(route.addFragmentToStack(screen), "pager rejected");
            layout(route);
            ViewPagerFixed pager = screen.pages();
            Method frame = ViewPagerFixed.class.getDeclaredMethod("applyPageTransition", float.class);
            frame.setAccessible(true);
            for (int target : new int[]{2, 0}) {
                check(pager.scrollToPosition(target), "tap rejected");
                ValueAnimator tap = (ValueAnimator) field(pager, "manualScrolling");
                tap.pause();
                layout(route);
                for (float p : new float[]{.32f, .5f, .02f, .98f}) {
                    frame.invoke(pager, p);
                    coverage(pager, bitmap, target == 2 ? p : 1f - p);
                    check(pager.getPositionVisibility(1) == 0f, "intermediate page activated");
                }
                // Resize between animation callbacks, while the previous parallax is still applied.
                layout(pager, SIZE / 2);
                View under = pager.getCurrentView();
                check(Math.abs(Math.abs(under.getTranslationX()) - under.getWidth() * .018f * pager.getNextPositionAlpha()) < .001f,
                        "stale parallax on resize");
                layout(pager);
                tap.setCurrentFraction(.15f);
                float expected = MawMotion.transitionInterpolator(true).getInterpolation(.15f);
                check(Math.abs(pager.getNextPositionAlpha() - expected) < .0001f, "tap easing drift");
                tap.end();
                settled(pager, target);
            }

            // A partly transparent tab owns its wallpaper while it covers the previous page.
            pager.scrollToPosition(1);
            ValueAnimator tap = (ValueAnimator) field(pager, "manualScrolling");
            tap.pause();
            layout(route);
            frame.invoke(pager, 1f);
            bitmap.eraseColor(Color.TRANSPARENT);
            pager.getViewPages()[1].draw(new Canvas(bitmap));
            check(Color.alpha(bitmap.getPixel(200, 200)) == 255, "previous page visible through glass");
            tap.end();
            settled(pager, 1);

            // Reverse a drag before release and interrupt its return animation.
            touch(pager, MotionEvent.ACTION_DOWN, 395, 0);
            touch(pager, MotionEvent.ACTION_MOVE, 280, 100);
            layout(route);
            touch(pager, MotionEvent.ACTION_MOVE, 152, 200);
            checkProgress(pager, .32f);
            touch(pager, MotionEvent.ACTION_MOVE, 240, 300);
            checkProgress(pager, .10f);
            touch(pager, MotionEvent.ACTION_CANCEL, 240, 400);
            AnimatorSet returning = (AnimatorSet) field(pager, "tabsAnimation");
            returning.pause();
            float before = pager.getNextPositionAlpha();
            touch(pager, MotionEvent.ACTION_DOWN, 395, 500);
            checkProgress(pager, before);
            touch(pager, MotionEvent.ACTION_CANCEL, 395, 600);
            ((AnimatorSet) field(pager, "tabsAnimation")).end();
            settled(pager, 1);

            // Re-selecting the source must reverse from the existing blend.
            pager.scrollToPosition(2);
            tap = (ValueAnimator) field(pager, "manualScrolling");
            tap.pause();
            layout(route);
            tap.setCurrentFraction(.1f);
            before = pager.getNextPositionAlpha();
            check(pager.scrollToPosition(1), "source tab request ignored");
            checkProgress(pager, before);
            tap.end();
            settled(pager, 1);

            // Rebinding a page while a finger is still down must retire the drag.
            touch(pager, MotionEvent.ACTION_DOWN, 395, 700);
            touch(pager, MotionEvent.ACTION_MOVE, 280, 800);
            layout(route);
            touch(pager, MotionEvent.ACTION_MOVE, 152, 900);
            checkProgress(pager, .32f);
            pager.setPosition(0);
            settled(pager, 0);

            // Neighboring styles keep their normal, edge-to-edge horizontal slide.
            for (int style : new int[]{MawGlass.STYLE_TELEGRAM, MawGlass.STYLE_BASE_MD3}) {
                MawGlass.setStyleMode(style);
                int target = pager.getCurrentPosition() == 0 ? 2 : 0;
                pager.scrollToPosition(target);
                tap = (ValueAnimator) field(pager, "manualScrolling");
                tap.pause();
                layout(route);
                tap.setCurrentFraction(.1f);
                View[] pages = pager.getViewPages();
                check(pages[0].getAlpha() == 1f && pages[1].getAlpha() == 1f
                        && pages[0].getScaleX() == 1f && pages[1].getScaleX() == 1f
                        && Math.abs(pages[1].getX() - pages[0].getX()) == SIZE, "stock slide changed");
                tap.end();
                settled(pager, target);
            }
        } finally {
            route.removeAllFragments();
            root.removeView(route);
            bitmap.recycle();
        }
    }

    private static void coverage(ViewPagerFixed pager, Bitmap bitmap, float green) {
        bitmap.eraseColor(Color.TRANSPARENT);
        // The content host owns the full-size floor around receding pages.
        ((View) pager.getParent()).draw(new Canvas(bitmap));
        for (int x : new int[]{0, 200, 399}) for (int y : new int[]{0, 200, 399}) {
            int c = bitmap.getPixel(x, y);
            check(Color.alpha(c) == 255, "transparent page floor at " + x + "," + y + " color=" + Integer.toHexString(c));
        }
        int center = bitmap.getPixel(200, 200);
        check(Math.abs(Color.green(center) - green * 255f) <= 2f, "wrong page order or opacity");
    }

    private static void checkProgress(ViewPagerFixed pager, float expected) {
        View[] pages = pager.getViewPages();
        check(pages[0].getAlpha() == 1f && Math.abs(pages[1].getAlpha() - expected) < .001f, "drag opacity");
        check(Math.abs(pages[1].getScaleX() - (.98f + .02f * expected)) < .001f, "incoming drag scale");
        check(Math.abs(pages[0].getScaleX() - (1f - .02f * expected)) < .001f, "outgoing drag scale");
        check(Math.abs(pager.getNextPositionAlpha() - expected) < .001f, "drag progress");
    }

    private static void settled(ViewPagerFixed pager, int position) {
        View current = pager.getCurrentView();
        check(pager.getCurrentPosition() == position && pager.getViewPages()[1] == null
                && current.getTranslationX() == 0f && current.getScaleX() == 1f && current.getScaleY() == 1f
                && current.getAlpha() == 1f && current.getBackground() == null
                && current.getLayerType() == View.LAYER_TYPE_NONE && !pager.isPageTransitionRunning(),
                "unsettled pager at " + position);
    }

    private static void touch(ViewPagerFixed pager, int action, float x, long time) {
        MotionEvent event = MotionEvent.obtain(0, time, action, x, 200, 0);
        try { pager.onTouchEvent(event); } finally { event.recycle(); }
    }

    private static Object field(ViewPagerFixed pager, String name) throws Exception {
        Field f = ViewPagerFixed.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(pager);
    }

    private static void layout(View view) {
        layout(view, SIZE);
    }

    private static void layout(View view, int width) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(SIZE, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, SIZE);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
