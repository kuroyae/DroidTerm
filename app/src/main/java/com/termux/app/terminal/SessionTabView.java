package com.termux.app.terminal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/** The selected tab curves outwards at the baseline to meet the terminal. */
public final class SessionTabView extends LinearLayout {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outline = new Path();
    private final float dp;
    private int background, divider;
    private boolean drawDivider;

    public SessionTabView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
    }

    void style(int background, int divider, boolean drawDivider) {
        this.background = background;
        this.divider = divider;
        this.drawDivider = drawDivider;
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        float t = 3 * dp, foot = 9 * dp, radius = 9 * dp;
        outline.reset();
        outline.moveTo(0, h);
        outline.cubicTo(0.552f * foot, h, foot, h - 0.448f * foot, foot, h - foot);
        outline.lineTo(foot, t + radius);
        outline.quadTo(foot, t, foot + radius, t);
        outline.lineTo(w - foot - radius, t);
        outline.quadTo(w - foot, t, w - foot, t + radius);
        outline.lineTo(w - foot, h - foot);
        outline.cubicTo(w - foot, h - 0.448f * foot, w - 0.552f * foot, h, w, h);
        outline.close();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (isSelected() || isPressed()) {
            paint.setColor(isSelected() ? background : divider);
            canvas.drawPath(outline, paint);
        } else if (drawDivider) {
            paint.setColor(divider);
            canvas.drawRect(getWidth() - dp, 11 * dp, getWidth(), getHeight() - 11 * dp, paint);
        }
    }
}
