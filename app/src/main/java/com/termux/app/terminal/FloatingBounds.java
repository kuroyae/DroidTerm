package com.termux.app.terminal;

/** Where a floating window is on the screen, in pixels and without its shadow. */
final class FloatingBounds {
    static final int LEFT = 1, TOP = 2, RIGHT = 4, BOTTOM = 8;
    static final int FREE = 0, FULL = 1, LEFT_HALF = 2, RIGHT_HALF = 3;
    /** The keyboard is closed. */
    static final int NO_KEYBOARD = Integer.MAX_VALUE;

    private final int minWidth, minHeight, titleHeight;
    private int areaLeft, areaTop, areaRight, areaBottom;
    int x, y, width, height;
    /** One of {@link #FREE}, {@link #FULL}, {@link #LEFT_HALF} and {@link #RIGHT_HALF}. */
    int snap = FREE;
    private int freeX, freeY, freeWidth, freeHeight;

    FloatingBounds(int minWidth, int minHeight, int titleHeight) {
        this.minWidth = minWidth;
        this.minHeight = minHeight;
        this.titleHeight = titleHeight;
    }

    /** Set the part of the screen without the system bars. The window follows, as after a rotation. */
    void setArea(int left, int top, int right, int bottom) {
        areaLeft = left;
        areaTop = top;
        areaRight = right;
        areaBottom = bottom;
        if (snap != FREE) fill();
        else place(x, y, width, height);
    }

    void place(int x, int y, int width, int height) {
        this.width = clamp(width, minWidth, areaRight - areaLeft);
        this.height = clamp(height, minHeight, areaBottom - areaTop);
        moveTo(x, y);
    }

    /** The window may leave the screen, but enough of the title bar stays to pull it back. */
    void moveTo(int x, int y) {
        int grip = Math.min(width, titleHeight * 2);
        this.x = clamp(x, areaLeft + grip - width, areaRight - grip);
        this.y = clamp(y, areaTop, areaBottom - titleHeight);
    }

    /** Move the given edges from where they were in {@code start}. */
    void resize(FloatingBounds start, int edges, int dx, int dy) {
        int left = start.x, top = start.y, right = left + start.width, bottom = top + start.height;
        if ((edges & LEFT) != 0) left = clamp(left + dx, areaLeft, right - minWidth);
        if ((edges & RIGHT) != 0) right = clamp(right + dx, left + minWidth, areaRight);
        if ((edges & TOP) != 0) top = clamp(top + dy, areaTop, bottom - minHeight);
        if ((edges & BOTTOM) != 0) bottom = clamp(bottom + dy, top + minHeight, areaBottom);
        x = left;
        y = top;
        width = right - left;
        height = bottom - top;
        snap = FREE;
    }

    FloatingBounds copy() {
        FloatingBounds copy = new FloatingBounds(minWidth, minHeight, titleHeight);
        copy.x = x;
        copy.y = y;
        copy.width = width;
        copy.height = height;
        return copy;
    }

    /** What dropping a window with the finger here does. */
    int snapAt(float px, float py, int reach) {
        if (py <= areaTop + reach) return FULL;
        if (px <= areaLeft + reach) return LEFT_HALF;
        if (px >= areaRight - reach) return RIGHT_HALF;
        return FREE;
    }

    void snapTo(int target) {
        if (target == FREE) {
            if (snap == FREE) return;
            snap = FREE;
            place(freeX, freeY, freeWidth, freeHeight);
            return;
        }
        if (snap == FREE) {
            freeX = x;
            freeY = y;
            freeWidth = width;
            freeHeight = height;
        }
        snap = target;
        fill();
    }

    /** Give a snapped window its old size back under the finger that pulls it away. */
    void tearOff(float px) {
        if (snap == FREE) return;
        float share = (px - x) / width;
        int top = y;
        snapTo(FREE);
        moveTo(Math.round(px - share * width), top);
    }

    private void fill() {
        int half = (areaRight - areaLeft) / 2;
        x = snap == RIGHT_HALF ? areaLeft + half : areaLeft;
        y = areaTop;
        width = snap == FULL ? areaRight - areaLeft : snap == LEFT_HALF ? half : areaRight - areaLeft - half;
        height = areaBottom - areaTop;
    }

    /** The window slides up when the keyboard would cover it. */
    int shownTop(int keyboardTop) {
        return Math.max(areaTop, Math.min(y, keyboardTop == NO_KEYBOARD ? y : keyboardTop - height));
    }

    /** It only becomes shorter once it has reached the top. */
    int shownHeight(int keyboardTop) {
        if (keyboardTop == NO_KEYBOARD) return height;
        return Math.min(height, Math.max(titleHeight, keyboardTop - shownTop(keyboardTop)));
    }

    /** The lower limit wins, for screens smaller than the smallest window. */
    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }
}
