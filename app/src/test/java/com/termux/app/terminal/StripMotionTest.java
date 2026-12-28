package com.termux.app.terminal;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class StripMotionTest {
    @Test public void springSettlesWithoutOvershootingFromRest() {
        StripMotion motion = new StripMotion();
        motion.target = 1;
        float previous = 0;
        int frames = 0;
        while (!motion.atRest()) {
            motion.step(1 / 60f);
            assertTrue(motion.value >= previous && motion.value <= 1);
            previous = motion.value;
            assertTrue(++frames < 60);
        }
        assertEquals(1, motion.value, 0);
    }

    @Test public void motionDoesNotDependOnTheFrameRate() {
        StripMotion slow = new StripMotion(), fast = new StripMotion();
        slow.target = fast.target = 1;
        slow.velocity = fast.velocity = -4;
        for (int i = 0; i < 6; i++) slow.step(1 / 60f);
        for (int i = 0; i < 12; i++) fast.step(1 / 120f);
        assertEquals(slow.value, fast.value, 0.0001f);
        assertEquals(slow.velocity, fast.velocity, 0.001f);
    }

    @Test public void endsResistTheFinger() {
        assertEquals(1.5f, StripMotion.rubberBand(1.5f, 3), 0);
        assertEquals(-0.1f, StripMotion.rubberBand(-0.3f, 3), 0.0001f);
        assertEquals(2.1f, StripMotion.rubberBand(2.3f, 3), 0.0001f);
        assertEquals(0.1f, StripMotion.rubberBand(0.3f, 1), 0.0001f);
    }

    @Test public void flingReachesOneNeighbourOrSeveralInTheOverview() {
        assertEquals(2, StripMotion.snap(2.2f, 0, 2, 6));
        assertEquals(3, StripMotion.snap(2.6f, 0, 2, 6));
        assertEquals(2, StripMotion.snap(2.6f, -3, 2, 6));
        assertEquals(3, StripMotion.snap(2.2f, 12, 2, 6));
        assertEquals(5, StripMotion.snap(2.2f, 12, -1, 6));
        assertEquals(0, StripMotion.snap(-0.2f, -5, 0, 6));
    }
}
