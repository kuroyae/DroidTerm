package com.termux.app.terminal;

/** Coordinates in dp. Once a pinch wins, the rest of that gesture belongs to the terminal. */
final class TabSwipe {
    enum Result { WAIT, PASS, SHOW, HIDE }

    private final float x1, y1, x2, y2;
    private final double span;
    private Result result = Result.WAIT;

    TabSwipe(float x1, float y1, float x2, float y2) {
        this.x1 = x1;
        this.y1 = y1;
        this.x2 = x2;
        this.y2 = y2;
        span = Math.hypot(x1 - x2, y1 - y2);
    }

    Result move(float a, float b, float c, float d) {
        if (result != Result.WAIT) return result;
        double spanChange = Math.abs(Math.hypot(a - c, b - d) - span);
        float dy1 = b - y1, dy2 = d - y2;
        float sideways = Math.max(Math.abs(a - x1), Math.abs(c - x2));
        float travel = Math.min(Math.abs(dy1), Math.abs(dy2));
        if (spanChange > Math.min(14, Math.max(4, span * 0.085)) ||
            Math.abs(dy1 - dy2) > 18 || sideways > Math.max(18, travel)) {
            result = Result.PASS;
        } else if (travel >= 44 && dy1 * dy2 > 0 && sideways < travel * 0.65f) {
            result = dy1 > 0 ? Result.SHOW : Result.HIDE;
        }
        return result;
    }
}
