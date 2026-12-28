package com.termux.app.terminal;

import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class FloatingBoundsTest {
    private final FloatingBounds bounds = new FloatingBounds(100, 80, 20);

    @Before public void setUp() {
        bounds.setArea(0, 50, 1000, 2000);
        bounds.place(200, 300, 600, 700);
    }

    private void assertBounds(int x, int y, int width, int height) {
        assertEquals("x", x, bounds.x);
        assertEquals("y", y, bounds.y);
        assertEquals("width", width, bounds.width);
        assertEquals("height", height, bounds.height);
    }

    @Test public void titleBarStaysReachable() {
        bounds.moveTo(-5000, -5000);
        assertBounds(-560, 50, 600, 700);
        bounds.moveTo(5000, 5000);
        assertBounds(960, 1980, 600, 700);
    }

    @Test public void resizingKeepsTheOppositeEdge() {
        FloatingBounds start = bounds.copy();
        bounds.resize(start, FloatingBounds.LEFT | FloatingBounds.TOP, 50, -100);
        assertBounds(250, 200, 550, 800);
        bounds.resize(start, FloatingBounds.LEFT | FloatingBounds.TOP, 5000, 5000);
        assertBounds(700, 920, 100, 80);
        bounds.resize(start, FloatingBounds.RIGHT | FloatingBounds.BOTTOM, 5000, 5000);
        assertBounds(200, 300, 800, 1700);
    }

    @Test public void restoresTheOldPlaceAfterSnapping() {
        bounds.snapTo(FloatingBounds.FULL);
        assertBounds(0, 50, 1000, 1950);
        bounds.snapTo(FloatingBounds.RIGHT_HALF);
        assertBounds(500, 50, 500, 1950);
        bounds.snapTo(FloatingBounds.FREE);
        assertBounds(200, 300, 600, 700);
    }

    @Test public void tornOffWindowStaysUnderTheFinger() {
        bounds.snapTo(FloatingBounds.FULL);
        bounds.tearOff(500);
        assertBounds(200, 50, 600, 700);
        assertEquals(FloatingBounds.FREE, bounds.snap);
    }

    @Test public void edgesOfTheScreenSnap() {
        assertEquals(FloatingBounds.FULL, bounds.snapAt(500, 55, 10));
        assertEquals(FloatingBounds.LEFT_HALF, bounds.snapAt(5, 900, 10));
        assertEquals(FloatingBounds.RIGHT_HALF, bounds.snapAt(995, 900, 10));
        assertEquals(FloatingBounds.FREE, bounds.snapAt(500, 900, 10));
    }

    @Test public void slidesAboveTheKeyboardBeforeShrinking() {
        assertEquals(300, bounds.shownTop(FloatingBounds.NO_KEYBOARD));
        assertEquals(300, bounds.shownTop(1200));
        assertEquals(200, bounds.shownTop(900));
        assertEquals(700, bounds.shownHeight(900));
        assertEquals(50, bounds.shownTop(600));
        assertEquals(550, bounds.shownHeight(600));
        // Closing the keyboard brings the window back.
        assertBounds(200, 300, 600, 700);
    }

    @Test public void followsTheScreenWhenItRotates() {
        bounds.setArea(0, 50, 2000, 500);
        assertBounds(200, 300, 600, 450);
        bounds.snapTo(FloatingBounds.FULL);
        bounds.setArea(0, 50, 1000, 2000);
        assertBounds(0, 50, 1000, 1950);
    }
}
