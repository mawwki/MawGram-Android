package org.telegram.ui.Components;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;

/** Host for SDK views. Android LayoutParams are pixels; an explicit SDK height is in dp. */
public class PluginViewLayout extends FrameLayout {
    private boolean constrainChild = true;

    protected boolean constrainsChild() {
        return constrainChild;
    }

    void setConstrainChild(boolean enabled) {
        constrainChild = enabled;
    }

    public PluginViewLayout(Context context) {
        super(context);
    }

    public static FrameLayout.LayoutParams params(View view, int width, int heightDp, int gravity) {
        ViewGroup.LayoutParams source = view.getLayoutParams();
        FrameLayout.LayoutParams params;
        if (source instanceof ViewGroup.MarginLayoutParams margins) {
            params = new FrameLayout.LayoutParams(margins);
        } else if (source != null) {
            params = new FrameLayout.LayoutParams(source);
        } else {
            params = new FrameLayout.LayoutParams(width, LayoutParams.WRAP_CONTENT);
        }
        if (source instanceof FrameLayout.LayoutParams frame && frame.gravity != -1) {
            gravity = frame.gravity;
        } else if (source instanceof LinearLayout.LayoutParams linear && linear.gravity != -1) {
            gravity = linear.gravity;
        }
        params.gravity = gravity;
        if (params.width == 0 && source instanceof LinearLayout.LayoutParams linear && linear.weight > 0) {
            params.width = width;
        }
        if (heightDp > 0) {
            params.height = AndroidUtilities.dp(heightDp);
        } else if (params.height == LayoutParams.MATCH_PARENT || params.height == 0) {
            // A scrolling list/alert has no definite parent height to match.
            params.height = LayoutParams.WRAP_CONTENT;
        }
        return params;
    }

    public static PluginViewLayout wrap(View child, int heightDp, int gravity) {
        FrameLayout.LayoutParams params = params(child, LayoutParams.MATCH_PARENT, heightDp, gravity);
        AndroidUtilities.removeFromParent(child);
        PluginViewLayout frame = new PluginViewLayout(child.getContext());
        frame.addView(child, params);
        return frame;
    }

    @Override protected void measureChildWithMargins(View child, int parentWidth, int usedWidth, int parentHeight, int usedHeight) {
        LayoutParams lp = (LayoutParams) child.getLayoutParams();
        int available = Math.max(0, MeasureSpec.getSize(parentWidth) - getPaddingLeft() - getPaddingRight()
                - lp.leftMargin - lp.rightMargin - usedWidth);
        if (constrainChild && lp.width > available && MeasureSpec.getMode(parentWidth) != MeasureSpec.UNSPECIFIED) {
            // Keep the requested width intact so it can be restored in a wider window.
            int height = getChildMeasureSpec(parentHeight, getPaddingTop() + getPaddingBottom()
                    + lp.topMargin + lp.bottomMargin + usedHeight, lp.height);
            child.measure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.EXACTLY), height);
        } else {
            super.measureChildWithMargins(child, parentWidth, usedWidth, parentHeight, usedHeight);
        }
    }
}
