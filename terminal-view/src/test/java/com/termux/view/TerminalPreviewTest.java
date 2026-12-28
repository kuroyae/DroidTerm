package com.termux.view;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class TerminalPreviewTest {
    @Test public void cursorStaysVisibleInAShorterView() {
        assertEquals(0, TerminalPreview.hiddenRows(40, 40, 39));
        assertEquals(0, TerminalPreview.hiddenRows(20, 40, 19));
        // A prompt near the top needs no shift. One at the bottom hides everything that does not fit.
        assertEquals(0, TerminalPreview.hiddenRows(40, 18, 5));
        assertEquals(22, TerminalPreview.hiddenRows(40, 18, 39));
        assertEquals(3, TerminalPreview.hiddenRows(40, 18, 20));
    }
}
