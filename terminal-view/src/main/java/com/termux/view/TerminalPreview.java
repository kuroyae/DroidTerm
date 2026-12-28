package com.termux.view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.view.View;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;

/** A picture of a session in the font of a {@link TerminalView}. It never resizes the session. */
@SuppressLint("ViewConstructor")
public final class TerminalPreview extends View {
    private final TerminalView mTerminal;
    private final TerminalSession mSession;
    /** Rendering stores the cursor bounds that the cursor trail reads, so the view's own renderer cannot be shared. */
    private TerminalRenderer mRenderer;

    public TerminalPreview(Context context, TerminalView terminal, TerminalSession session) {
        super(context);
        mTerminal = terminal;
        mSession = session;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        TerminalEmulator emulator = mSession.getEmulator();
        TerminalRenderer shown = mTerminal.mRenderer;
        // A session started in the background has no emulator until it is first opened.
        if (emulator == null || shown == null) return;
        if (mRenderer == null || mRenderer.mTextSize != shown.mTextSize || mRenderer.mTypeface != shown.mTypeface)
            mRenderer = new TerminalRenderer(shown.mTextSize, shown.mTypeface);

        int topRow = Math.max(emulator.getTopRow(), -emulator.getScreen().getActiveTranscriptRows());
        int rows = (getHeight() - mRenderer.mFontLineSpacingAndAscent) / mRenderer.mFontLineSpacing;
        int hidden = topRow == 0 ? hiddenRows(emulator.mRows, rows, emulator.getCursorRow()) : 0;
        canvas.save();
        canvas.translate(0, -hidden * mRenderer.mFontLineSpacing);
        mRenderer.render(emulator, canvas, topRow, -1, -1, -1, -1);
        canvas.restore();
    }

    /**
     * How many rows to leave out at the top of a session last shown in a taller view, like before the
     * keyboard opened. Resizing it on selection keeps the cursor on screen in the same way.
     */
    static int hiddenRows(int emulatorRows, int visibleRows, int cursorRow) {
        return Math.max(0, Math.min(emulatorRows - visibleRows, cursorRow + 1 - visibleRows));
    }
}
