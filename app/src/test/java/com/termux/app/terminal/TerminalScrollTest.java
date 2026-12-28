package com.termux.app.terminal;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;

import com.termux.shared.termux.terminal.TermuxTerminalSessionClientBase;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;
import com.termux.view.TerminalView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class TerminalScrollTest {
    private static void print(TerminalEmulator emulator, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        emulator.append(bytes, bytes.length);
    }

    /** A window that fades out still draws the session, which a tab may have changed by then. */
    @Test public void drawsAfterTheHistoryBecameShorter() {
        Context context = RuntimeEnvironment.getApplication();
        TermuxTerminalSessionClientBase client = new TermuxTerminalSessionClientBase();
        TerminalSession session = new TerminalSession("/bin/sh", "/", new String[0], new String[0], 100, client);
        TerminalEmulator emulator = new TerminalEmulator(session, 20, 5, 10, 20, 100, client);
        TerminalView terminal = new TerminalView(context, null);
        terminal.setTextSize(12);
        terminal.layout(0, 0, 200, 200);
        terminal.mEmulator = emulator;
        for (int i = 0; i < 30; i++) print(emulator, "line " + i + "\r\n");
        assertTrue(emulator.getScreen().getActiveTranscriptRows() >= 13);
        terminal.setTopRow(-13);

        print(emulator, "\033[3J"); // Clear the history.
        assertEquals(0, emulator.getScreen().getActiveTranscriptRows());
        terminal.draw(new Canvas(Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)));
        assertEquals(0, terminal.getTopRow());
        // The position stored for the other view is not touched.
        assertEquals(-13, emulator.getTopRow());
    }
}
