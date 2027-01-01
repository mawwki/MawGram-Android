package org.telegram.ui;

import android.content.Context;

/** Test-only access to the package-private abstract status-bar contract. */
public final class SlidingTestContainer extends RightSlidingDialogContainer {
    public int animationStarts;
    public int animationFinishes;
    public boolean lastFinishBackward;

    public SlidingTestContainer(Context context) {
        super(context);
    }

    @Override
    boolean getOccupyStatusbar() {
        return false;
    }

    @Override
    public void openAnimationStarted(boolean open) {
        animationStarts++;
    }

    @Override
    public void openAnimationFinished(boolean backward) {
        animationFinishes++;
        lastFinishBackward = backward;
    }
}
