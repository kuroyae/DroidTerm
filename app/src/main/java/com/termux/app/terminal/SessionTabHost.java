package com.termux.app.terminal;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.widget.LinearLayout;

import com.termux.R;
import com.termux.view.TerminalView;

/** The tab row takes space above the terminal only while expanded. */
public final class SessionTabHost extends LinearLayout {
    private final float density;
    private SessionTabs tabs;
    private SessionStripView strip;
    private VelocityTracker velocity;
    private float lastX;
    private TabSwipe swipe;
    private boolean consumed, rejected, panning;

    public SessionTabHost(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
    }

    void attach(SessionTabs tabs, SessionStripView strip) {
        this.tabs = tabs;
        this.strip = strip;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            consumed = rejected = false;
            swipe = null;
        }
        if (panning) pan(e);
        if (consumed) return true;
        if (action == MotionEvent.ACTION_POINTER_DOWN && !rejected && tabs != null) {
            TerminalView terminal = findViewById(R.id.terminal_view);
            if (e.getPointerCount() != 2 || terminal.isSelectingText() ||
                e.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER ||
                e.getToolType(1) != MotionEvent.TOOL_TYPE_FINGER) {
                rejected = true;
                swipe = null;
            } else {
                swipe = new TabSwipe(e.getX(0) / density, e.getY(0) / density,
                    e.getX(1) / density, e.getY(1) / density);
            }
        }
        if (action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_CANCEL) {
            rejected = true;
            swipe = null;
        }
        if (action == MotionEvent.ACTION_MOVE && swipe != null && e.getPointerCount() == 2) {
            TabSwipe.Result result = swipe.move(e.getX(0) / density, e.getY(0) / density,
                e.getX(1) / density, e.getY(1) / density);
            if (result == TabSwipe.Result.WAIT) return true;
            swipe = null;
            if (result != TabSwipe.Result.PASS) {
                // End the original touch stream without generating a tap or fling on lift.
                MotionEvent cancel = MotionEvent.obtain(e);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                consumed = true;
                if (result == TabSwipe.Result.PAN) {
                    panning = strip.beginDrag();
                    if (!panning) return true;
                    lastX = middle(e);
                    velocity = VelocityTracker.obtain();
                    velocity.addMovement(e);
                } else {
                    tabs.swipe(result == TabSwipe.Result.SHOW);
                }
                return true;
            }
        }
        return super.dispatchTouchEvent(e);
    }

    /** Drag the strip until either finger lifts. */
    private void pan(MotionEvent e) {
        velocity.addMovement(e);
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_MOVE) {
            float x = middle(e);
            strip.dragBy(x - lastX);
            lastX = x;
        } else {
            velocity.computeCurrentVelocity(1000);
            float speed = action == MotionEvent.ACTION_CANCEL ? 0 : velocity.getXVelocity(e.getPointerId(0));
            velocity.recycle();
            velocity = null;
            panning = false;
            strip.endDrag(speed);
        }
    }

    private static float middle(MotionEvent e) {
        return (e.getX(0) + e.getX(1)) / 2;
    }
}
