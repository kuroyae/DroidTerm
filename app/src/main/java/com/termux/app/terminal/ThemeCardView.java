package com.termux.app.terminal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import androidx.core.graphics.ColorUtils;

import com.termux.terminal.TextStyle;

/** A theme as a small terminal. One view draws it all, since the online collection has over a thousand. */
public final class ThemeCardView extends View {
    private static final String[] LINE = { "❯ ", "make ", "ok ", "warn ", "fail" };
    private static final int[] LINE_COLORS = { 5, TextStyle.COLOR_INDEX_FOREGROUND, 2, 3, 1 };
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG), mono = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF frame = new RectF();
    private final float dp;
    private TerminalThemes.Theme theme;
    private CharSequence name = "";
    private boolean active;

    public ThemeCardView(Context context) {
        super(context);
        dp = getResources().getDisplayMetrics().density;
        float sp = getResources().getDisplayMetrics().scaledDensity;
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(14 * sp);
        mono.setTypeface(Typeface.MONOSPACE);
        mono.setTextSize(11 * sp);
        ring.setStyle(Paint.Style.STROKE);
        setFocusable(true);
        // Room for larger text sizes.
        setMinimumHeight(Math.round(52 * dp + 36 * sp));
    }

    public void bind(TerminalThemes.Theme theme, boolean active) {
        this.theme = theme;
        this.active = active;
        setSelected(active);
        setContentDescription(theme.name);
        measureName();
        invalidate();
    }

    private void measureName() {
        if (theme == null) return;
        name = TextUtils.ellipsize(active ? "✓ " + theme.name : theme.name, title,
            Math.max(0, getWidth() - 32 * dp), TextUtils.TruncateAt.END);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        measureName();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), getSuggestedMinimumHeight());
    }

    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        setAlpha(isPressed() ? 0.7f : 1f);
    }

    @Override protected void onDraw(Canvas canvas) {
        if (theme == null) return;
        int[] colors = theme.colors;
        int foreground = colors[TextStyle.COLOR_INDEX_FOREGROUND];
        float stroke = (active ? 3 : 1) * dp, gap = 4 * dp;
        frame.set(gap, gap, getWidth() - gap, getHeight() - gap);
        fill.setColor(colors[TextStyle.COLOR_INDEX_BACKGROUND]);
        canvas.drawRoundRect(frame, 12 * dp, 12 * dp, fill);
        frame.inset(stroke / 2, stroke / 2);
        ring.setStrokeWidth(stroke);
        ring.setColor(active ? colors[4] : ColorUtils.setAlphaComponent(foreground, 70));
        canvas.drawRoundRect(frame, 12 * dp - stroke / 2, 12 * dp - stroke / 2, ring);

        float left = 16 * dp, right = getWidth() - left, y = 14 * dp - title.ascent();
        title.setColor(foreground);
        canvas.drawText(name, 0, name.length(), left, y, title);
        y += title.descent() + 6 * dp - mono.ascent();
        canvas.save();
        canvas.clipRect(left, 0, right, getHeight());
        float x = left;
        for (int i = 0; i < LINE.length; i++) {
            mono.setColor(colors[LINE_COLORS[i]]);
            canvas.drawText(LINE[i], x, y, mono);
            x += mono.measureText(LINE[i]);
        }
        canvas.restore();

        float width = (right - left) / 8, bottom = getHeight() - 14 * dp;
        for (int i = 0; i < 8; i++) {
            fill.setColor(colors[i < 7 ? i + 1 : TextStyle.COLOR_INDEX_CURSOR]);
            frame.set(left + i * width, bottom - 6 * dp, left + (i + 1) * width - 3 * dp, bottom);
            canvas.drawRoundRect(frame, 3 * dp, 3 * dp, fill);
        }
    }
}
