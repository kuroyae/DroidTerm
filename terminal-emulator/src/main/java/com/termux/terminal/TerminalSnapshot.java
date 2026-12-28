package com.termux.terminal;

/** Turns what a terminal shows back into output that draws the same text and colors in a new one. */
public final class TerminalSnapshot {
    private static final int[][] EFFECTS = {
        {TextStyle.CHARACTER_ATTRIBUTE_BOLD, 1},
        {TextStyle.CHARACTER_ATTRIBUTE_DIM, 2},
        {TextStyle.CHARACTER_ATTRIBUTE_ITALIC, 3},
        {TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE, 4},
        {TextStyle.CHARACTER_ATTRIBUTE_BLINK, 5},
        {TextStyle.CHARACTER_ATTRIBUTE_INVERSE, 7},
        {TextStyle.CHARACTER_ATTRIBUTE_INVISIBLE, 8},
        {TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH, 9},
    };

    private final StringBuilder out = new StringBuilder();
    private long style = TextStyle.NORMAL;

    private TerminalSnapshot() {}

    /**
     * @param maxRows The number of rows to keep of the scrollback.
     * @param fullScreen Whether to add what a full screen program shows.
     * @return Text and color sequences only, ending in a new line unless empty. Images are left out.
     */
    public static String capture(TerminalEmulator emulator, int maxRows, boolean fullScreen) {
        TerminalSnapshot snapshot = new TerminalSnapshot();
        snapshot.add(emulator.mMainBuffer, emulator, -Math.min(maxRows, emulator.mMainBuffer.getActiveTranscriptRows()));
        // Full screen programs draw here, on top of the output that came before them.
        if (fullScreen && emulator.isAlternateBufferActive()) snapshot.add(emulator.mAltBuffer, emulator, 0);
        return snapshot.out.toString();
    }

    private void add(TerminalBuffer buffer, TerminalEmulator emulator, int firstRow) {
        // The buffer that is not shown keeps its old size until it is shown again.
        int columns = buffer.mColumns, last = buffer.mScreenRows - 1;
        while (last >= firstRow && length(row(buffer, last), columns) == 0) last--;
        for (int i = firstRow; i <= last; i++) {
            TerminalRow row = row(buffer, i);
            // Leaving out the line break lets the terminal wrap the line for its own width.
            boolean wraps = row.mLineWrap && i < last;
            add(row, wraps ? columns : length(row, columns));
            if (wraps) continue;
            setStyle(TextStyle.NORMAL);
            out.append("\r\n");
        }
    }

    private static TerminalRow row(TerminalBuffer buffer, int row) {
        return buffer.allocateFullLineIfNecessary(buffer.externalToInternalRow(row));
    }

    /** The number of columns up to the last one that shows anything. */
    private static int length(TerminalRow row, int columns) {
        int length = 0;
        for (int column = 0, i = 0; column < columns && i < row.getSpaceUsed(); ) {
            int codePoint = Character.codePointAt(row.mText, i, row.getSpaceUsed());
            i += Character.charCount(codePoint);
            int width = WcWidth.width(codePoint);
            if (width <= 0) continue;
            if (codePoint != ' ' || visible(row.getStyle(column)) != TextStyle.NORMAL) length = column + width;
            column += width;
        }
        return Math.min(length, columns);
    }

    private static long visible(long style) {
        // Blank cells look the same in any text color, unless something else shows it.
        if (TextStyle.isTerminalBitmap(style)) return TextStyle.NORMAL;
        int showing = TextStyle.CHARACTER_ATTRIBUTE_INVERSE | TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE | TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH;
        return (TextStyle.decodeEffect(style) & showing) == 0 &&
            TextStyle.decodeBackColor(style) == TextStyle.COLOR_INDEX_BACKGROUND ? TextStyle.NORMAL : style;
    }

    private void add(TerminalRow row, int columns) {
        for (int column = 0, i = 0; i < row.getSpaceUsed(); ) {
            int codePoint = Character.codePointAt(row.mText, i, row.getSpaceUsed());
            i += Character.charCount(codePoint);
            int width = WcWidth.width(codePoint);
            // Combining characters belong to the cell before them.
            if (width > 0) {
                if (column >= columns) return;
                long cell = row.getStyle(column);
                boolean bitmap = TextStyle.isTerminalBitmap(cell);
                setStyle(bitmap ? TextStyle.NORMAL : cell);
                if (bitmap) codePoint = ' ';
                column += width;
            }
            if (codePoint >= ' ' && (codePoint < 0x7f || codePoint > 0x9f)) out.appendCodePoint(codePoint);
        }
    }

    private void setStyle(long next) {
        if (next == style) return;
        style = next;
        out.append("\033[0");
        for (int[] effect : EFFECTS) if ((next & effect[0]) != 0) out.append(';').append(effect[1]);
        out.append('m');
        color(38, TextStyle.decodeForeColor(next), TextStyle.COLOR_INDEX_FOREGROUND);
        color(48, TextStyle.decodeBackColor(next), TextStyle.COLOR_INDEX_BACKGROUND);
    }

    private void color(int code, int color, int normal) {
        if (color == normal) return;
        out.append("\033[").append(code);
        if ((color & 0xff000000) == 0) out.append(";5;").append(color);
        else out.append(";2;").append(color >> 16 & 0xff).append(';').append(color >> 8 & 0xff).append(';').append(color & 0xff);
        out.append('m');
    }
}
