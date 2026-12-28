package com.termux.app.terminal;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class SessionTabStateTest {
    private final SessionTabState tabs = new SessionTabState();
    private final List<String> handles = Arrays.asList("a", "b", "c");

    @Test public void pinPreservesServiceOrderAndSwipeUsesVisibleOrder() {
        tabs.pinned.add("c");
        tabs.sync(handles, "a");
        assertEquals(Arrays.asList("c", "a", "b"), tabs.order);
        assertEquals(Arrays.asList("a", "b", "c"), handles);
        assertEquals("c", tabs.adjacent("a", -1));
        assertEquals("b", tabs.adjacent("a", 1));
        assertNull(tabs.adjacent("b", 1));
        assertNull(tabs.adjacent("c", -1));
        assertNull(tabs.adjacent("gone", 1));
    }

    @Test public void unreadAndPinsFollowIdentityAcrossCloseAndSelection() {
        tabs.pinned.add("b");
        tabs.unread.addAll(handles);
        tabs.sync(handles, "a");
        assertFalse(tabs.unread.contains("a"));
        assertTrue(tabs.unread.contains("b"));
        tabs.sync(Arrays.asList("a", "c"), "a");
        assertTrue(tabs.pinned.isEmpty());
        assertFalse(tabs.unread.contains("b"));
        assertTrue(tabs.unread.contains("c"));
        tabs.sync(Arrays.asList("a", "c"), "c");
        assertTrue(tabs.unread.isEmpty());
    }

    @Test public void manualNameWinsAndControlCharactersCannotReorderTitles() {
        assertEquals("build", SessionTabState.label(" build ", "bash", "Shell"));
        assertEquals("vim file", SessionTabState.label(" ", "vim\n\u202efile", "Shell"));
        assertEquals("Shell", SessionTabState.label(null, "\n", "Shell"));
    }

    @Test public void twoTabsSharePhoneWidthWithMoreSpaceForSelectedTitle() {
        for (float density : new float[]{1f, 2.75f, 3f}) {
            int available = Math.round(282 * density);
            int active = SessionTabState.tabWidth(available, 2, true, density);
            int other = SessionTabState.tabWidth(available, 2, false, density);
            assertEquals(available, active + other);
            assertTrue(active > other);
        }
    }

    @Test public void crowdedTabsScrollInsteadOfShrinkingControls() {
        int active = SessionTabState.tabWidth(280, 5, true, 1);
        int other = SessionTabState.tabWidth(280, 5, false, 1);
        assertTrue(active >= 150 && other >= 112);
        assertEquals(220, SessionTabState.tabWidth(800, 1, true, 1));
    }

    @Test public void newSessionsOpenNextToTheCurrentOne() {
        tabs.sync(handles, "a");
        // The service announces a session before it becomes the current one.
        tabs.sync(Arrays.asList("a", "b", "c", "d"), "a");
        assertEquals(Arrays.asList("a", "d", "b", "c"), tabs.order);
        tabs.sync(Arrays.asList("a", "b", "c", "d"), "d");
        tabs.sync(Arrays.asList("a", "b", "c", "d", "e"), "e");
        assertEquals(Arrays.asList("a", "d", "e", "b", "c"), tabs.order);
    }

    @Test public void closingTheCurrentSessionLeadsToItsNeighbourOnScreen() {
        tabs.sync(handles, "a");
        assertTrue(tabs.move("c", 0));
        tabs.sync(handles, "c");
        tabs.sync(Arrays.asList("a", "b"), "c");
        assertEquals("a", tabs.anchor);
        tabs.sync(Arrays.asList("a", "b"), "b");
        tabs.sync(Collections.singletonList("a"), "b");
        assertEquals("a", tabs.anchor);
    }

    @Test public void movedSessionsKeepTheirPlaceBehindPinnedOnes() {
        tabs.pinned.add("a");
        tabs.sync(handles, "a");
        assertFalse(tabs.move("c", 0));
        assertTrue(tabs.move("c", 1));
        tabs.sync(handles, "a");
        assertEquals(Arrays.asList("a", "c", "b"), tabs.order);
        assertEquals("a", tabs.cycle("b", 1));
        assertEquals("b", tabs.cycle("a", -1));
        assertNull(tabs.cycle("gone", 1));
    }
}
