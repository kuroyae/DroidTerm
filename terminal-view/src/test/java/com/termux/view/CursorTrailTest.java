package com.termux.view;

import org.junit.Test;

import static org.junit.Assert.*;

public class CursorTrailTest {
    private final CursorTrail trail = new CursorTrail();

    private boolean move(int col, int row, long time) {
        return trail.update(col * 10f, row * 20f, col, row, time);
    }

    @Test public void typingAndResetDoNotLeaveTrails() {
        assertFalse(move(8, 2, 0));
        assertFalse(move(9, 2, 30));
        assertFalse(move(10, 3, 50));
        assertTrue(move(10, 5, 70));
        trail.reset();
        assertFalse(move(40, 20, 80));
        assertEquals(400f, trail.x, 0f);
    }

    @Test public void decaysWithElapsedTimeAndStops() {
        move(0, 0, 0);
        assertTrue(move(10, 0, 10));
        assertEquals(0f, trail.x, 0f);
        assertTrue(move(10, 0, 110));
        assertEquals(75f, trail.x, 0.001f);
        assertEquals(0.5f, trail.opacity, 0.001f);
        assertFalse(move(10, 0, 210));
        assertFalse(move(11, 0, 220));
    }

    @Test public void redirectsFromCurrentPositionAndCapsLongJumps() {
        move(0, 0, 0);
        move(10, 0, 10);
        assertTrue(move(0, 100, 110));
        assertEquals(75f, trail.x, 0.001f);
        assertEquals(0f, trail.y, 0f);
        assertTrue(move(0, 100, 310));
        assertTrue(trail.x < 75 && trail.y > 0);
        assertFalse(move(0, 100, 510));
        assertEquals(2000f, trail.y, 0f);
    }
}
