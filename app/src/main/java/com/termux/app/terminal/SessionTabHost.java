package com.termux.app.terminal;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.LinearLayout;

import com.termux.R;
import com.termux.view.TerminalView;

/** The tab row takes space above the terminal only while expanded. */
public final class SessionTabHost extends LinearLayout {
    private final float density;
    private SessionTabs tabs;
    private TabSwipe swipe;
    private boolean consumed, rejected;

    public SessionTabHost(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
    }

    void attach(SessionTabs tabs) {
        this.tabs = tabs;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            consumed = rejected = false;
            swipe = null;
        }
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
                tabs.setOpen(result == TabSwipe.Result.SHOW);
                return true;
            }
        }
        return super.dispatchTouchEvent(e);
    }
}
