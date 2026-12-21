package com.termux.view;

/** Time-based trailing point in screen pixels. The real cursor always stays at the target. */
final class CursorTrail {
    private boolean initialized;
    private float targetX, targetY, startX, startY;
    private int column, row;
    private long startedAt;
    private float duration;
    float x, y, opacity;

    void reset() {
        initialized = false;
        duration = opacity = 0;
    }

    boolean update(float cx, float cy, int col, int line, long now) {
        if (!initialized) {
            initialized = true;
            column = col;
            row = line;
            x = targetX = cx;
            y = targetY = cy;
            return false;
        }

        // Sample before retargeting so a change of direction never restarts at the old head.
        if (duration > 0) {
            float remaining = Math.max(0f, 1f - (now - startedAt) / duration);
            opacity = remaining;
            x = targetX + (startX - targetX) * remaining * remaining;
            y = targetY + (startY - targetY) * remaining * remaining;
            if (remaining == 0) duration = 0;
        }

        if (cx != targetX || cy != targetY) {
            int cells = Math.max(Math.abs(col - column), Math.abs(line - row));
            column = col;
            row = line;
            targetX = cx;
            targetY = cy;
            if (duration == 0 && cells < 2) {
                x = cx;
                y = cy;
                return false;
            }
            startX = x;
            startY = y;
            startedAt = now;
            duration = Math.min(400f, 100f + 10f * cells);
            opacity = 1f;
        }
        return duration > 0;
    }
}
