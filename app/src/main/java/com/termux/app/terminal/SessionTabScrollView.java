package com.termux.app.terminal;

import android.content.Context;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.widget.HorizontalScrollView;

/** Let narrow rows switch tabs on a fling, and wide rows scroll normally. */
public final class SessionTabScrollView extends HorizontalScrollView {
    private GestureDetector detector;

    public SessionTabScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected void onScrollChanged(int l, int t, int oldL, int oldT) {
        super.onScrollChanged(l, t, oldL, oldT);
        if (getParent() instanceof SessionTabBar) ((SessionTabBar) getParent()).invalidate();
    }

    void setSwipeListener(GestureDetector.SimpleOnGestureListener listener) {
        detector = new GestureDetector(getContext(), listener);
        detector.setIsLongpressEnabled(false);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (detector == null || getChildCount() == 0 || getChildAt(0).getWidth() > getWidth())
            return super.onInterceptTouchEvent(event);
        // Intercepting the fling sends CANCEL to the tab, avoiding a second selection on UP.
        return detector.onTouchEvent(event);
    }
}
