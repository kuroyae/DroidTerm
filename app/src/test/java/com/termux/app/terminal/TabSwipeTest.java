package com.termux.app.terminal;

import org.junit.Test;

import static com.termux.app.terminal.TabSwipe.Result.*;
import static org.junit.Assert.assertEquals;

public class TabSwipeTest {
    @Test public void parallelMotionTriggersOnceInEitherDirection() {
        TabSwipe swipe = new TabSwipe(0, 20, 100, 35);
        assertEquals(WAIT, swipe.move(2, 48, 102, 63));
        assertEquals(SHOW, swipe.move(4, 70, 107, 88));
        assertEquals(HIDE, new TabSwipe(0, 100, 100, 110).move(0, 52, 100, 62));
    }

    @Test public void pinchOrSpreadKeepsZoomEvenAfterReversing() {
        TabSwipe pinch = new TabSwipe(0, 0, 100, 0);
        assertEquals(PASS, pinch.move(10, 20, 90, 20));
        assertEquals(PASS, pinch.move(0, 60, 100, 60));
        assertEquals(PASS, new TabSwipe(0, 0, 100, 0).move(-10, 55, 110, 55));
        assertEquals(PASS, new TabSwipe(0, 0, 0, 120).move(0, 56, 0, 160));
    }

    @Test public void horizontalOrSingleFingerTravelCannotOpenTabs() {
        assertEquals(PASS, new TabSwipe(0, 0, 90, 0).move(80, 50, 170, 50));
        assertEquals(PASS, new TabSwipe(0, 0, 90, 0).move(0, 60, 90, 0));
    }

    @Test public void levelMotionOfBothFingersDragsTheStrip() {
        TabSwipe swipe = new TabSwipe(200, 50, 290, 60);
        assertEquals(WAIT, swipe.move(190, 51, 280, 61));
        assertEquals(PAN, swipe.move(180, 52, 271, 62));
        assertEquals(PAN, new TabSwipe(0, 0, 90, 0).move(20, 4, 112, 3));
        assertEquals(PASS, new TabSwipe(0, 0, 90, 0).move(20, 0, 70, 0));
        assertEquals(PASS, new TabSwipe(0, 0, 0, 120).move(30, 0, 0, 120));
    }
}
