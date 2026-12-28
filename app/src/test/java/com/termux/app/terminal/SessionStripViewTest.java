package com.termux.app.terminal;

import android.app.Activity;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import com.termux.terminal.TerminalSession;
import com.termux.view.TerminalView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE, qualifiers = "w400dp-h800dp-mdpi")
public class SessionStripViewTest {
    private final TerminalSession a = session(), b = session(), c = session();
    private List<TerminalSession> order = Arrays.asList(a, b, c);
    private TerminalSession current = a, closed, menu;
    private TerminalView terminal;
    private SessionStripView strip;

    private static TerminalSession session() {
        return new TerminalSession("/bin/sh", "/", new String[0], new String[0], 100, null);
    }

    @Before public void setUp() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout frame = new FrameLayout(activity);
        terminal = new TerminalView(activity, null);
        strip = new SessionStripView(activity, null);
        strip.setVisibility(View.INVISIBLE);
        frame.addView(terminal);
        frame.addView(strip);
        activity.setContentView(frame);
        strip.attach(terminal, new SessionStripView.Listener() {
            @Override public void select(TerminalSession session) {
                current = session;
                strip.sync(order, session);
            }

            @Override public boolean showMenu(View anchor, TerminalSession session) {
                menu = session;
                return true;
            }

            @Override public void close(TerminalSession session) {
                closed = session;
            }

            @Override public void move(TerminalSession session, int index) {
                order = new ArrayList<>(order);
                order.remove(session);
                order.add(index, session);
                strip.sync(order, current);
            }

            @Override public String name(TerminalSession session) {
                return "shell";
            }
        });
        settle();
        strip.sync(order, a);
    }

    private void settle() {
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS);
    }

    private void assertMoving() {
        assertEquals(View.VISIBLE, strip.getVisibility());
        assertEquals(0f, terminal.getAlpha(), 0);
    }

    private void assertAtRest() {
        assertEquals(View.INVISIBLE, strip.getVisibility());
        assertEquals(0, strip.getChildCount());
        assertEquals(1f, terminal.getAlpha(), 0);
    }

    private void touch(int action, float x, float y) {
        MotionEvent e = MotionEvent.obtain(0, android.os.SystemClock.uptimeMillis(), action, x, y, 0);
        strip.dispatchTouchEvent(e);
        e.recycle();
    }

    @Test public void selectingAnotherSessionSlidesThenShowsTheTerminal() {
        assertAtRest();
        strip.sync(order, b);
        assertMoving();
        settle();
        assertAtRest();
    }

    @Test public void closingTheCurrentSessionDoesNotSlide() {
        order = Arrays.asList(b, c);
        strip.sync(order, b);
        assertAtRest();
    }

    @Test public void dragSwitchesPastHalfwayAndReturnsOtherwise() {
        assertTrue(strip.beginDrag());
        strip.dragBy(-0.3f * strip.getWidth());
        strip.endDrag(0);
        assertSame(a, current);
        settle();
        assertAtRest();

        strip.beginDrag();
        strip.dragBy(-0.7f * strip.getWidth());
        assertMoving();
        strip.endDrag(0);
        assertSame(b, current);
        settle();
        assertAtRest();
    }

    @Test public void draggedSessionsCanDisappear() {
        strip.beginDrag();
        strip.dragBy(-0.7f * strip.getWidth());
        order = Collections.emptyList();
        strip.sync(order, null);
        strip.dragBy(-10);
        strip.endDrag(-1000);
        settle();
        assertAtRest();
    }

    @Test public void overviewTakesTouchesAndOpensTheTappedSession() {
        touch(MotionEvent.ACTION_DOWN, 200, 400);
        assertFalse(strip.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 200, 400, 0)));

        strip.setOverview(true);
        settle();
        assertMoving();
        assertEquals(0.6f, strip.getChildAt(0).getScaleX(), 0.001f);
        // The next session peeks in from the right.
        touch(MotionEvent.ACTION_DOWN, 380, strip.getHeight() / 2f);
        touch(MotionEvent.ACTION_UP, 380, strip.getHeight() / 2f);
        settle();
        assertSame(b, current);
        assertFalse(strip.isOverview());
        assertAtRest();
    }

    @Test public void overviewScrollsWithOneFingerAndStaysOpen() {
        strip.setOverview(true);
        settle();
        float y = strip.getHeight() / 2f;
        touch(MotionEvent.ACTION_DOWN, 300, y);
        touch(MotionEvent.ACTION_MOVE, 250, y);
        touch(MotionEvent.ACTION_MOVE, 50, y);
        touch(MotionEvent.ACTION_CANCEL, 50, y);
        assertSame(b, current);
        settle();
        assertTrue(strip.isOverview());

        // A tap outside every card closes the overview on the session in the middle.
        touch(MotionEvent.ACTION_DOWN, 200, 5);
        touch(MotionEvent.ACTION_UP, 200, 5);
        settle();
        assertSame(b, current);
        assertAtRest();
    }

    private void pause(int millis) {
        shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS);
    }

    private float openOverview() {
        strip.setOverview(true);
        settle();
        return strip.getHeight() / 2f;
    }

    @Test public void swipingACardUpClosesItsSession() {
        float y = openOverview();
        touch(MotionEvent.ACTION_DOWN, 200, y);
        pause(20);
        touch(MotionEvent.ACTION_MOVE, 200, y - 30);
        pause(20);
        touch(MotionEvent.ACTION_MOVE, 200, y - 30 - strip.getHeight() * 0.3f);
        pause(20);
        touch(MotionEvent.ACTION_UP, 200, y - 30 - strip.getHeight() * 0.3f);
        assertSame(a, closed);
        // A running shell asks first, so the card has to come back.
        settle();
        assertTrue(strip.isOverview());
        assertEquals(0, strip.getChildAt(0).getTranslationY(), 0.01f);
    }

    @Test public void aSmallLiftClosesNothing() {
        float y = openOverview();
        touch(MotionEvent.ACTION_DOWN, 200, y);
        touch(MotionEvent.ACTION_MOVE, 200, y - 30);
        for (int i = 0; i < 20; i++) {
            pause(20);
            touch(MotionEvent.ACTION_MOVE, 200, y - 60);
        }
        touch(MotionEvent.ACTION_UP, 200, y - 60);
        settle();
        assertNull(closed);
        assertTrue(strip.isOverview());
    }

    @Test public void holdingACardOpensItsMenuOnRelease() {
        float y = openOverview();
        touch(MotionEvent.ACTION_DOWN, 200, y);
        pause(800);
        assertNull(menu);
        touch(MotionEvent.ACTION_UP, 200, y);
        settle();
        assertSame(a, menu);
        assertTrue(strip.isOverview());
    }

    @Test public void holdingAndDraggingMovesTheCard() {
        float y = openOverview();
        touch(MotionEvent.ACTION_DOWN, 110, y);
        pause(800);
        touch(MotionEvent.ACTION_MOVE, 140, y);
        touch(MotionEvent.ACTION_MOVE, 330, y);
        assertEquals(Arrays.asList(b, a, c), order);
        touch(MotionEvent.ACTION_UP, 330, y);
        settle();
        assertNull(menu);
        assertSame(a, current);
        assertTrue(strip.isOverview());
        for (int i = 0; i < 3; i++) {
            if (Math.abs(strip.getChildAt(i).getTranslationX()) < 0.01f) return;
        }
        throw new AssertionError("No card in the middle");
    }

    @Test public void typingDuringAMoveLeavesTheOverview() {
        float y = openOverview();
        touch(MotionEvent.ACTION_DOWN, 110, y);
        pause(800);
        touch(MotionEvent.ACTION_MOVE, 140, y);
        strip.setOverview(false);
        touch(MotionEvent.ACTION_MOVE, 330, y);
        touch(MotionEvent.ACTION_UP, 330, y);
        settle();
        assertEquals(Arrays.asList(a, b, c), order);
        assertAtRest();
    }
}
