package com.termux.terminal;

public class TerminalSnapshotTest extends TerminalTestCase {

    private String capture() {
        return TerminalSnapshot.capture(mTerminal, 100, true);
    }

    /** Draw the snapshot in a new terminal and expect the same snapshot from there. */
    private void assertSurvives() {
        String snapshot = capture();
        withTerminalSized(mTerminal.mColumns, mTerminal.mRows).enterString(snapshot);
        assertEquals(snapshot, capture());
        assertEquals("", mOutput.getOutputAndClear());
    }

    public void testEmptyScreen() {
        withTerminalSized(5, 3);
        assertEquals("", capture());
    }

    public void testTextAndHistory() {
        withTerminalSized(5, 3).enterString("one\r\n\r\ntwo\r\nthree\r\n$ ");
        assertEquals("one\r\n\r\ntwo\r\nthree\r\n$\r\n", capture());
        assertEquals("\r\ntwo\r\nthree\r\n$\r\n", TerminalSnapshot.capture(mTerminal, 1, true));
        assertSurvives();
    }

    public void testStylesAndColors() {
        withTerminalSized(20, 3).enterString("\033[1;3;31mred\033[0m \033[38;2;1;2;3;48;5;200mrgb\033[0m\r\n\033[7m  \033[0mx");
        long red = mTerminal.getScreen().getStyleAt(0, 0), rgb = mTerminal.getScreen().getStyleAt(0, 4);
        long inverse = mTerminal.getScreen().getStyleAt(1, 1);
        assertSurvives();
        assertLinesAre("red rgb             ", "  x                 ", "                    ");
        assertEquals(red, mTerminal.getScreen().getStyleAt(0, 0));
        assertEquals(rgb, mTerminal.getScreen().getStyleAt(0, 4));
        assertEquals(inverse, mTerminal.getScreen().getStyleAt(1, 1));
        assertEquals(TextStyle.NORMAL, mTerminal.getScreen().getStyleAt(2, 0));
    }

    public void testWrappedLinesFitANewWidth() {
        withTerminalSized(4, 3).enterString("abcdefgh\r\n1234\r\n5");
        String snapshot = capture();
        assertEquals("abcdefgh\r\n1234\r\n5\r\n", snapshot);
        assertSurvives();
        withTerminalSized(8, 4).enterString(snapshot).assertLinesAre("abcdefgh", "1234    ", "5       ", "        ");
    }

    public void testWideAndCombiningCharacters() {
        withTerminalSized(6, 3).enterString("枝e\u0302\uD83D\uDE00x");
        assertEquals("枝e\u0302\uD83D\uDE00x\r\n", capture());
        assertSurvives();
    }

    public void testFullScreenProgramFollowsEarlierOutput() {
        withTerminalSized(6, 3).enterString("shell\r\n\033[?1049h\033[Hfull");
        assertEquals("shell\r\nfull\r\n", capture());
        assertEquals("shell\r\n", TerminalSnapshot.capture(mTerminal, 100, false));
    }
}
