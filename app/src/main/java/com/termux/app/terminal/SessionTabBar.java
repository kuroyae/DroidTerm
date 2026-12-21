package com.termux.app.terminal;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;

/** One continuous surface with a moving opening onto the terminal or wallpaper. */
public final class SessionTabBar extends LinearLayout {
    static final PathInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);
    static final int MOVE_MS = 210;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path surface = new Path();
    private final ValueAnimator motion = ValueAnimator.ofFloat(0f, 1f);
    private final float dp;
    private SessionTabScrollView scroll;
    private View selected;
    private float left, right, fromLeft, fromRight;
    private int targetLeft, targetRight;
    private boolean positioned;

    public SessionTabBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        motion.setDuration(MOVE_MS);
        motion.setInterpolator(EASE);
        motion.addUpdateListener(animation -> {
            float f = animation.getAnimatedFraction();
            left = fromLeft + (targetLeft - fromLeft) * f;
            right = fromRight + (targetRight - fromRight) * f;
            invalidate();
        });
    }

    boolean canAnimateTabs() {
        return isLaidOut() && isShown() && getAlpha() == 1f &&
            (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled());
    }

    void clearSelection() {
        selected = null;
        resetMotion();
    }

    void select(SessionTabScrollView scroll, View tab, int color, int terminal) {
        this.scroll = scroll;
        paint.setColor(color);
        setBackgroundColor(terminal);
        if (selected != tab) {
            selected = tab;
            requestLayout();
        }
        invalidate();
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (selected == null || selected.getWidth() == 0) {
            resetMotion();
            return;
        }
        moveTo(selected.getLeft(), selected.getRight(), !changed && canAnimateTabs());
    }

    private void moveTo(int start, int end, boolean animate) {
        if (positioned && start == targetLeft && end == targetRight) return;
        motion.cancel();
        targetLeft = start;
        targetRight = end;
        if (positioned && animate) {
            // Retarget from the displayed position, including rapid taps mid-flight.
            fromLeft = left;
            fromRight = right;
            motion.setCurrentPlayTime(0);
            motion.start();
        } else {
            left = start;
            right = end;
        }
        positioned = true;
        invalidate();
    }

    private void resetMotion() {
        motion.cancel();
        positioned = false;
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        resetMotion();
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (!positioned) {
            canvas.drawRect(0, 0, w, h, paint);
            return;
        }
        // Keep the opening in strip coordinates and clip it before the fixed actions.
        int edge = scroll.getRight();
        int offset = scroll.getLeft() - scroll.getScrollX();
        // Clip both left curves as the first tab settles flush against the edge.
        // Use strip coordinates so scrolling other tabs past the edge preserves their curves.
        float overhang = Math.max(0f, (SessionTabView.FLARE_DP + SessionTabView.TOP_RADIUS_DP) * dp - left);
        float x = left + offset - overhang, width = right - left + overhang;
        int top = getPaddingTop();
        surface.rewind();
        surface.moveTo(Math.min(0, x), 0);
        surface.lineTo(Math.min(0, x), h);
        surface.lineTo(x, h);
        SessionTabView.appendCurve(surface, x, top, width, h, dp);
        surface.lineTo(Math.max(edge, x + width), h);
        surface.lineTo(Math.max(edge, x + width), 0);
        surface.close();
        canvas.save();
        canvas.clipRect(0, 0, edge, h);
        canvas.drawPath(surface, paint);
        canvas.restore();
        canvas.drawRect(edge, 0, w, h, paint);
    }
}
