package com.myanimeworld.app;

import android.view.View;

/** A screen hosted by MainActivity (tab root or pushed detail). */
public abstract class BaseScreen {
    protected final MainActivity act;
    private View rootView;
    private boolean built;

    protected BaseScreen(MainActivity act) {
        this.act = act;
    }

    protected abstract View build();

    public View view() {
        if (!built) {
            rootView = build();
            built = true;
        }
        return rootView;
    }

    /** Called every time the screen becomes visible (tab switch, push, pop back). */
    public void onShow() {}

    /** Called when the screen stops being visible or is removed. */
    public void onHide() {}

    /** Return true if the screen handled the back press itself. */
    public boolean onBack() { return false; }

    /** Called once when the screen is popped for good. */
    public void destroy() {}

    protected MainActivity act() { return act; }
}
