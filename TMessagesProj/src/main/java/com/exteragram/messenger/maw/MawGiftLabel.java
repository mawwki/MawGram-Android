package com.exteragram.messenger.maw;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.Components.RecyclerListView;

/** Compact and multi-line names. Reserve the icon space but position the art against the actual line. */
public class MawGiftLabel extends TextView implements RecyclerListView.HitTestable {
    private final MawGiftBinding gift = new MawGiftBinding(this, this::refreshGift);

    public MawGiftLabel(Context context) {
        super(context);
    }

    public void bindGift(int account, long peer, int sizePx) {
        if (gift.bind(account, peer, sizePx)) refreshGift();
    }

    private static Drawable spacer(int width, int height) {
        if (width == 0) return null;
        ColorDrawable blank = new ColorDrawable(0);
        blank.setBounds(0, 0, width, height);
        return blank;
    }

    private void refreshGift() {
        int h = gift.drawable() == null ? 0 : gift.drawable().getIntrinsicHeight();
        setCompoundDrawablePadding(0);
        setCompoundDrawables(spacer(gift.leadingWidth(), h), null, spacer(gift.width(), h), null);
        requestLayout();
        invalidate();
    }

    @Override public boolean hasClickableNodeAt(float x, float y) {
        return isClickable() || gift.hitsBadge(x, y);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        return gift.touch(event) || super.onTouchEvent(event);
    }

    @Override public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (gift != null) gift.describe(info);
    }

    @Override public boolean performAccessibilityAction(int action, android.os.Bundle args) {
        return gift.perform(action) || super.performAccessibilityAction(action, args);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Layout layout = getLayout();
        if (TextUtils.isEmpty(getText()) || layout == null || layout.getLineCount() == 0) return;
        gift.visible();
        Drawable end = gift.drawable();
        if (end == null) return;
        int h = end.getIntrinsicHeight();
        int top = Math.max(0, Math.min(getHeight() - h, getTotalPaddingTop() + (layout.getLineBottom(0) - h) / 2));
        int textX = getCompoundPaddingLeft();
        Drawable start = gift.leading();
        if (start != null) {
            int x = Math.max(0, textX + Math.round(layout.getLineLeft(0)) - gift.leadingWidth());
            start.setBounds(x, top, x + h, top + h);
            start.draw(canvas);
        }
        int right = Math.min(getWidth() - end.getIntrinsicWidth(), textX + Math.round(layout.getLineRight(0)) + AndroidUtilities.dp(3));
        end.setBounds(right, top, right + end.getIntrinsicWidth(), top + h);
        end.draw(canvas);
    }
}
