package com.termux.app.terminal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/** The selected tab curves outwards at the baseline to meet the terminal. */
public final class SessionTabView extends LinearLayout {
    static final int FLARE_DP = 8;
    static final int TOP_RADIUS_DP = 12;
    // Control distance for a cubic approximation of a quarter circle.
    private static final float K = 0.55228475f;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outline = new Path();
    private final float dp;
    private boolean drawDivider;

    public SessionTabView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
    }

    void style(int divider, boolean drawDivider) {
        paint.setColor(divider);
        this.drawDivider = drawDivider;
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        outline.rewind();
        outline.moveTo(0, h);
        appendCurve(outline, 0, 0, w, h, dp);
        outline.close();
    }

    static void appendCurve(Path path, float x, float top, float width, float bottom, float dp) {
        float height = bottom - top;
        float foot = Math.min(FLARE_DP * dp, Math.min(width / 4f, height / 2f));
        float radius = Math.min(TOP_RADIUS_DP * dp, Math.min(width / 2f - foot, height - foot));
        float l = x + foot, r = x + width - foot;
        float shoulder = top + radius, base = bottom - foot;
        float a = K * foot, b = K * radius;
        path.cubicTo(x + a, bottom, l, base + a, l, base);
        path.lineTo(l, shoulder);
        path.cubicTo(l, shoulder - b, l + radius - b, top, l + radius, top);
        path.lineTo(r - radius, top);
        path.cubicTo(r - radius + b, top, r, shoulder - b, r, shoulder);
        path.lineTo(r, base);
        path.cubicTo(r, base + a, x + width - a, bottom, x + width, bottom);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (isSelected()) return;
        if (isPressed()) {
            canvas.drawPath(outline, paint);
        } else if (drawDivider) {
            canvas.drawRect(getWidth() - dp, 11 * dp, getWidth(), getHeight() - 11 * dp, paint);
        }
    }
}
