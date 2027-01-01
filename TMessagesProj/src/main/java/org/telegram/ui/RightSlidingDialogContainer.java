package org.telegram.ui;

import static org.telegram.ui.ActionBar.ActionBarLayout.findScrollingChild;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.Log;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import com.exteragram.messenger.maw.MawTransition;
import com.exteragram.messenger.utils.AppUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.AnimationNotificationsLocker;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.CubicBezierInterpolator;

public abstract class RightSlidingDialogContainer extends FrameLayout {

    BaseFragment currentFragment;
    View currentFragmentView;
    View currentFragmentFullscreenView;
    ActionBar currentActionBarView;

    float openedProgress = 0;
    boolean isOpenned;
    ValueAnimator openAnimator;
    private AnimationNotificationsLocker notificationsLocker = new AnimationNotificationsLocker();
    private int currentAccount = UserConfig.selectedAccount;
    public static long fragmentDialogId;
    boolean isPaused;
    public int fragmentViewPadding;
    private boolean replaceAnimationInProgress;
    INavigationLayout navigationLayout;

    public RightSlidingDialogContainer(@NonNull Context context) {
        super(context);
    }

    public void presentFragment(INavigationLayout navigationLayout, BaseFragment fragment) {
        if (isPaused) {
            return;
        }
        this.navigationLayout = navigationLayout;
        if (fragment.onFragmentCreate()) {
            settleAnimations();
            fragment.setInPreviewMode(true);
            fragment.setParentLayout(navigationLayout);
            View view = fragment.performCreateView(getContext());

            fragment.onResume();
            addView(currentFragmentView = view);
            BaseFragment oldFragment = currentFragment;
            if (fragment instanceof BaseFragmentWithFullscreen) {
                currentFragmentFullscreenView = ((BaseFragmentWithFullscreen) fragment).getFullscreenView();
                addView(currentFragmentFullscreenView);
            }
            currentFragment = fragment;
            fragment.setPreviewDelegate(this::finishPreview);
            ViewCompat.requestApplyInsets(this);

            fragmentDialogId = 0;
            if (currentFragment instanceof TopicsFragment) {
                fragmentDialogId = -((TopicsFragment) currentFragment).chatId;
            }
            if (fragment.getActionBar() != null) {
                addView(currentActionBarView = fragment.getActionBar());
                currentActionBarView.listenToBackgroundUpdate(this::invalidate);
            }


            if (oldFragment != null) {
                animateReplace(oldFragment);
            } else if (!isOpenned) {
                isOpenned = true;
                if (!SharedConfig.animationsEnabled()) {
                    openAnimationStarted(true);
                    fragment.onTransitionAnimationStart(true, false);
                    fragment.onTransitionAnimationEnd(true, false);
                    openedProgress = 1f;
                    updateOpenAnimationProgress();
                    openAnimationFinished(false);
                    return;
                }
                notificationsLocker.lock();
                openAnimator = ValueAnimator.ofFloat(0, 1f);
                openedProgress = 0;
                openAnimationStarted(true);
                updateOpenAnimationProgress();
                fragment.onTransitionAnimationStart(true, false);
                openAnimator.addUpdateListener(animation -> {
                    if (animation != openAnimator) return;
                    openedProgress = (float) animation.getAnimatedValue();
                    updateOpenAnimationProgress();
                });
                openAnimator.addListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (animation != openAnimator) {
                            return;
                        }
                        openAnimator = null;
                        notificationsLocker.unlock();
                        fragment.onTransitionAnimationEnd(true, false);
                        openedProgress = 1f;
                        updateOpenAnimationProgress();
                        openAnimationFinished(false);
                    }
                });
                openAnimator.setDuration(250);
                openAnimator.setInterpolator(CubicBezierInterpolator.DEFAULT);
                openAnimator.setStartDelay(SharedConfig.getDevicePerformanceClass() >= SharedConfig.PERFORMANCE_CLASS_HIGH ? 50 : 150);
                openAnimator.start();
            }

        }
    }

    SpringAnimation replaceAnimation;
    float replaceProgress;
    BaseFragment replacingFragment;

    private void animateReplace(BaseFragment oldFragment) {
        BaseFragment currentFragment = this.currentFragment;

        if (!SharedConfig.animationsEnabled()) {
            currentFragment.onTransitionAnimationStart(true, false);
            currentFragment.onTransitionAnimationEnd(true, false);
            setReplaceProgress(oldFragment, currentFragment, 1f);
            replaceAnimationInProgress = false;
            replacingFragment = null;
            removeReplacedFragment(oldFragment);
            notificationsLocker.unlock();
            return;
        }
        currentFragment.onTransitionAnimationStart(true, false);
        replacingFragment = oldFragment;
        replaceAnimationInProgress = true;
        notificationsLocker.lock();
        replaceAnimation = new SpringAnimation(new FloatValueHolder(0f));
        replaceAnimation.setSpring(new SpringForce(1000f)
                .setStiffness(400f)
                .setDampingRatio(1f));

        replaceProgress = 0f;
        setReplaceProgress(oldFragment, currentFragment, replaceProgress);
        replaceAnimation.addUpdateListener((animation, value, velocity) -> {
            if (animation != replaceAnimation) return;
            replaceProgress = value / 1000f;
            invalidate();
        });
        replaceAnimation.addEndListener((animation, canceled, value, velocity) -> {
            if (animation != replaceAnimation) {
                return;
            }
            replaceAnimation = null;
            completeReplace(oldFragment, currentFragment);
        });
        replaceAnimation.start();
    }

    private void settleReplaceAnimation() {
        if (replaceAnimation == null) return;
        SpringAnimation animation = replaceAnimation;
        BaseFragment oldFragment = replacingFragment;
        BaseFragment fragment = currentFragment;
        replaceAnimation = null;
        animation.cancel();
        completeReplace(oldFragment, fragment);
    }

    private void completeReplace(BaseFragment oldFragment, BaseFragment fragment) {
        replaceProgress = 1f;
        replaceAnimationInProgress = false;
        replacingFragment = null;
        setReplaceProgress(oldFragment, fragment, 1f);
        removeReplacedFragment(oldFragment);
        notificationsLocker.unlock();
        updateOpenAnimationProgress();
        fragment.onTransitionAnimationEnd(true, false);
    }

    private void settleAnimations() {
        if (openAnimator != null) {
            openAnimator.end();
        }
        settleReplaceAnimation();
        cancelDrag();
    }

    private void releaseDrag() {
        maybeStartTracking = false;
        startedTracking = false;
        swipeBackX = 0;
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void cancelDrag() {
        // Only an acquired drag has frozen the parent's list and needs a completion.
        final boolean wasDragging = startedTracking;
        releaseDrag();
        if (wasDragging && hasFragment()) {
            isOpenned = true;
            openedProgress = 1f;
            updateOpenAnimationProgress();
            openAnimationFinished(true);
        }
    }

    private void removeReplacedFragment(BaseFragment fragment) {
        fragment.onPause();
        fragment.setPreviewDelegate(null);
        if (fragment.getActionBar() != null) {
            fragment.getActionBar().listenToBackgroundUpdate(null);
            removeView(fragment.getActionBar());
        }
        if (fragment instanceof BaseFragmentWithFullscreen) {
            removeView(((BaseFragmentWithFullscreen) fragment).getFullscreenView());
        }
        removeView(fragment.getFragmentView());
        fragment.onFragmentDestroy();
    }

    private void setReplaceProgress(BaseFragment oldFragment, BaseFragment currentFragment, float p) {
        if (oldFragment == null && currentFragment == null) {
            return;
        }
        int width;
        if (oldFragment != null) {
            width = oldFragment.getFragmentView().getMeasuredWidth();
        } else {
            width = currentFragment.getFragmentView().getMeasuredWidth();
        }
        if (oldFragment != null) {
            if (oldFragment.getFragmentView() != null) {
                oldFragment.getFragmentView().setAlpha(1f - p);
                oldFragment.getFragmentView().setTranslationX(width * 0.6f * p);
            }
            oldFragment.setPreviewOpenedProgress(MawTransition.tabAlpha(p, false));
        }

        if (currentFragment != null) {
            if (currentFragment.getFragmentView() != null) {
                currentFragment.getFragmentView().setAlpha(1f);
                currentFragment.getFragmentView().setTranslationX(width * (1f - p));
            }
            currentFragment.setPreviewReplaceProgress(MawTransition.tabAlpha(p, true));
        }
    }

    protected void updateOpenAnimationProgress() {
        if (replaceAnimationInProgress || !hasFragment()) {
            return;
        }
        setOpenProgress(openedProgress);
        if (currentFragmentView != null) {
            currentFragmentView.setTranslationX((getMeasuredWidth() - AndroidUtilities.dp(getRightPaddingSize())) * (1f - openedProgress));
        }
        if (currentActionBarView != null) {
            currentActionBarView.setTranslationX(AndroidUtilities.dp(48) * (1f - openedProgress));
        }
        if (currentFragment != null) {
            currentFragment.setPreviewOpenedProgress(MawTransition.tabAlpha(openedProgress, true));
        }
        invalidate();
    }

    int lastSize;

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int stausBarHeight = getOccupyStatusbar() ?  AndroidUtilities.statusBarHeight : 0;
        if (currentFragmentView != null) {
            LayoutParams layoutParams = (LayoutParams) currentFragmentView.getLayoutParams();
            layoutParams.leftMargin = AndroidUtilities.dp(getRightPaddingSize());
            layoutParams.topMargin = ActionBar.getCurrentActionBarHeight() + stausBarHeight + fragmentViewPadding;
        }
        if (currentActionBarView != null) {
            LayoutParams layoutParams = (LayoutParams) currentActionBarView.getLayoutParams();
            layoutParams.topMargin = stausBarHeight;
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int size = getMeasuredHeight() + getMeasuredWidth() << 16;
        if (lastSize != size) {
            lastSize = size;
            updateOpenAnimationProgress();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (oldw > 0 && oldh > 0 && (w != oldw || h != oldh)) {
            settleAnimations();
        }
    }

    void setOpenProgress(float progress) {

    }

    public boolean hasFragment() {
        return currentFragment != null;
    }

    public void finishPreview() {
        if (!isOpenned) {
            return;
        }
        openAnimationStarted(false);
        finishPreviewInernal();
    }

    public void finishPreviewInernal() {
        settleReplaceAnimation();
        cancelOpenAnimation();
        isOpenned = false;
        if (!SharedConfig.animationsEnabled()) {
            openedProgress = 0;
            updateOpenAnimationProgress();
            destroyCurrentFragment();

            openAnimationFinished(false);

            return;
        }
        notificationsLocker.lock();
        openAnimator = ValueAnimator.ofFloat(openedProgress, 0);
        openAnimator.addUpdateListener(animation -> {
            if (animation != openAnimator) return;
            openedProgress = (float) animation.getAnimatedValue();
            updateOpenAnimationProgress();
        });
        openAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animation != openAnimator) {
                    return;
                }
                openAnimator = null;
                openedProgress = 0;
                updateOpenAnimationProgress();
                notificationsLocker.unlock();
                destroyCurrentFragment();

                openAnimationFinished(false);

            }
        });
        openAnimator.setDuration(250);
        openAnimator.setInterpolator(CubicBezierInterpolator.DEFAULT);
        openAnimator.start();
    }

    private void cancelOpenAnimation() {
        if (openAnimator == null) return;
        ValueAnimator animator = openAnimator;
        openAnimator = null;
        animator.cancel();
        notificationsLocker.unlock();
    }

    private void destroyCurrentFragment() {
        if (currentFragment == null) {
            return;
        }
        currentFragment.onPause();
        currentFragment.onFragmentDestroy();
        currentFragment.setPreviewDelegate(null);
        if (currentActionBarView != null) {
            currentActionBarView.listenToBackgroundUpdate(null);
        }
        removeAllViews();
        currentFragment = null;
        currentFragmentView = null;
        currentFragmentFullscreenView = null;
        currentActionBarView = null;
        fragmentDialogId = 0;
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.needCheckSystemBarColors);
    }

    public interface BaseFragmentWithFullscreen {
        View getFullscreenView();
    }

    private int startedTrackingPointerId;
    private boolean maybeStartTracking;
    protected boolean startedTracking;
    private int startedTrackingX;
    private int startedTrackingY;
    private VelocityTracker velocityTracker;
    public boolean enabled = true;
    float swipeBackX;

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        return onTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (ev == null || ev.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            cancelDrag();
            return false;
        }
        if (navigationLayout != null && navigationLayout.isInPreviewMode()) {
            return false;
        }
        if (hasFragment() && enabled) {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                startedTrackingPointerId = ev.getPointerId(0);
                maybeStartTracking = true;
                startedTrackingX = (int) ev.getX();
                startedTrackingY = (int) ev.getY();
                if (velocityTracker != null) {
                    velocityTracker.clear();
                }
            } else if (ev.getAction() == MotionEvent.ACTION_MOVE && ev.getPointerId(0) == startedTrackingPointerId) {
                if (velocityTracker == null) {
                    velocityTracker = VelocityTracker.obtain();
                }
                int dx = Math.max(0, (int) (ev.getX() - startedTrackingX));
                int dy = Math.abs((int) ev.getY() - startedTrackingY);
                velocityTracker.addMovement(ev);
                if (maybeStartTracking && !startedTracking && dx >= AndroidUtilities.getPixelsInCM(.15f, true) && Math.abs(dx) / 3 > dy) {
//                    BaseFragment currentFragment = fragmentsStack.get(fragmentsStack.size() - 1);
                    if (findScrollingChild(this, ev.getX(), ev.getY()) == null) {
                        prepareForMoving(ev);
                    } else {
                        maybeStartTracking = false;
                    }
                } else if (startedTracking) {
//                    if (!beginTrackingSent) {
//                        if (parentActivity.getCurrentFocus() != null) {
//                            AndroidUtilities.hideKeyboard(parentActivity.getCurrentFocus());
//                        }
//                        BaseFragment currentFragment = fragmentsStack.get(fragmentsStack.size() - 1);
//                        currentFragment.onBeginSlide();
//                        beginTrackingSent = true;
//                    }
//                    containerView.setTranslationX(dx);
                    swipeBackX = dx;
                    openedProgress = Utilities.clamp(1f - swipeBackX / getMeasuredWidth(), 1f, 0);
                    updateOpenAnimationProgress();
//                    setInnerTranslationX(dx);
                }
            } else if (ev.getPointerId(0) == startedTrackingPointerId && (ev.getAction() == MotionEvent.ACTION_UP || ev.getAction() == MotionEvent.ACTION_POINTER_UP)) {
                if (velocityTracker == null) {
                    velocityTracker = VelocityTracker.obtain();
                }
                velocityTracker.computeCurrentVelocity(1000);

                if (startedTracking) {
                    float x = swipeBackX;
                    float velX = velocityTracker.getXVelocity();
                    float velY = velocityTracker.getYVelocity();
                    final boolean backAnimation = x < getMeasuredWidth() / 3.0f && (velX < AppUtils.getSwipeVelocity() || velX < velY);

                    if (!backAnimation) {
                        finishPreviewInernal();
                    } else {
                        cancelOpenAnimation();
                        openAnimator = ValueAnimator.ofFloat(openedProgress, 1f);
                        openAnimator.addUpdateListener(animation -> {
                            if (animation != openAnimator) return;
                            openedProgress = (float) animation.getAnimatedValue();
                            updateOpenAnimationProgress();
                        });
                        openAnimator.addListener(new AnimatorListenerAdapter() {
                            @Override
                            public void onAnimationEnd(Animator animation) {
                                if (animation != openAnimator) {
                                    return;
                                }
                                openAnimator = null;
                                openAnimationFinished(true);
                            }
                        });
                        openAnimator.setDuration(250);
                        openAnimator.setInterpolator(CubicBezierInterpolator.DEFAULT);
                        openAnimator.start();
                    }
                }
                releaseDrag();
            }
            return startedTracking;
        }
        return false;
    }

    private void prepareForMoving(MotionEvent ev) {
        maybeStartTracking = false;
        startedTracking = true;
        startedTrackingX = (int) ev.getX();
        openAnimationStarted(false);
    }

    float currentTop;
    public void setCurrentTop(int top) {
        currentTop = top;
        if (currentFragmentView != null) {
            currentFragmentView.setTranslationY(top - currentFragmentView.getTop() + fragmentViewPadding);
        }
        if (currentFragmentFullscreenView != null) {
            currentFragmentFullscreenView.setTranslationY(top - currentFragmentFullscreenView.getTop());
        }
    }

    public void openAnimationFinished(boolean backward) {

    }

    abstract boolean getOccupyStatusbar();

    public void openAnimationStarted(boolean open) {

    }

    public long getCurrentFragmetDialogId() {
        return fragmentDialogId;
    }

    public static int getRightPaddingSize() {
        return SharedConfig.useThreeLinesLayout ? 74 : 76;
    }

    public View getFragmentView() {
        return currentFragmentView;
    }

    public void onPause() {
        isPaused = true;
        settleAnimations();
        if (currentFragment != null) {
            currentFragment.onPause();
        }
    }

    public void onResume() {
        isPaused = false;
        if (currentFragment != null) {
            currentFragment.onResume();
        }
    }

    public void onDestroy() {
        cancelOpenAnimation();
        if (replaceAnimation != null) {
            SpringAnimation animation = replaceAnimation;
            replaceAnimation = null;
            animation.cancel();
        }
        if (replacingFragment != null) {
            replacingFragment.onPause();
            replacingFragment.onFragmentDestroy();
            replacingFragment = null;
        }
        replaceAnimationInProgress = false;
        isOpenned = false;
        destroyCurrentFragment();
        notificationsLocker.unlock();
    }

    public BaseFragment getFragment() {
        return currentFragment;
    }

    private Paint actionModePaint;

    @Override
    protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
        if (child == currentActionBarView && currentActionBarView.getActionMode() != null && currentActionBarView.getActionMode().getAlpha() == 1f) {
            return true;
        }
        return super.drawChild(canvas, child, drawingTime);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (replaceAnimationInProgress) {
            setReplaceProgress(replacingFragment, currentFragment, replaceProgress);
            invalidate();
        }
        super.dispatchDraw(canvas);
        // Direct Canvas draws bypass View.alpha. Honour the same fade as the normal header.
        final float headerAlpha = currentActionBarView != null ? currentActionBarView.getAlpha() : 0f;
        final float selection = currentActionBarView != null && currentActionBarView.getActionMode() != null
                ? currentActionBarView.getActionMode().getAlpha() : 0f;
        final float alpha = headerAlpha * Math.max(selection, currentActionBarView == null ? 0f : currentActionBarView.searchFieldVisibleAlpha);
        if (currentFragment != null && currentActionBarView != null && alpha > 0) {
            if (actionModePaint == null) {
                actionModePaint = new Paint();
            }
            actionModePaint.setColor(Theme.getColor(Theme.key_actionBarActionModeDefault));
            if (alpha == 1) {
                canvas.save();
            } else {
                canvas.saveLayerAlpha(0, 0, getMeasuredWidth(), currentTop, (int) (255 * alpha), Canvas.ALL_SAVE_FLAG);
            }
            canvas.drawRect(0, 0, getMeasuredWidth(), currentTop, actionModePaint);

            canvas.translate(currentActionBarView.getX(), currentActionBarView.getY());

            canvas.save();
            canvas.translate(currentActionBarView.getBackButton().getX(),  currentActionBarView.getBackButton().getY());
            currentActionBarView.getBackButton().draw(canvas);
            canvas.restore();

            if (currentActionBarView.getActionMode() != null) {
                if (alpha != headerAlpha * selection) {
                    currentActionBarView.draw(canvas);
                    canvas.saveLayerAlpha(0, 0, getMeasuredWidth(), currentTop, (int) (255 * currentActionBarView.getActionMode().getAlpha()), Canvas.ALL_SAVE_FLAG);
                    currentActionBarView.getActionMode().draw(canvas);
                    canvas.restore();
                } else {
                    currentActionBarView.getActionMode().draw(canvas);
                }
            } else {
                currentActionBarView.draw(canvas);
            }
            canvas.restore();
            invalidate();
        }
    }

    public boolean isActionModeShowed() {
        return currentFragment != null && currentActionBarView != null && currentActionBarView.isActionModeShowed();
    }

    public void setFragmentViewPadding(int fragmentViewPadding) {
        this.fragmentViewPadding = fragmentViewPadding;
    }

    public void setTransitionPaddingBottom(int transitionPadding) {
        if (currentFragment instanceof TopicsFragment) {
            ((TopicsFragment)currentFragment).setTransitionPadding(transitionPadding);
        }
    }

    @Override
    public void removeViewInLayout(View view) {
        super.removeViewInLayout(view);
        if (view == currentFragmentView) {
            finishPreview();
        }
    }

    @Override
    public void removeView(View view) {
        super.removeView(view);
        if (view == currentFragmentView) {
            finishPreview();
        }
    }
}
