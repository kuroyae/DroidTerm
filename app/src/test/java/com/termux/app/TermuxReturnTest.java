package com.termux.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;

import com.termux.app.terminal.TermuxTerminalSessionActivityClient;
import com.termux.shared.termux.shell.TermuxShellManager;
import com.termux.view.TerminalView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/** Opening the app again after leaving it. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class TermuxReturnTest {
    @Test public void lateDestroyKeepsTheClientOfTheNewActivity() {
        TermuxService service = new TermuxService();
        ReflectionHelpers.setField(service, "mShellManager",
            new TermuxShellManager(RuntimeEnvironment.getApplication()));
        TermuxTerminalSessionActivityClient closed = new TermuxTerminalSessionActivityClient(null);
        TermuxTerminalSessionActivityClient shown = new TermuxTerminalSessionActivityClient(null);
        service.setTermuxTerminalSessionClient(closed);
        service.setTermuxTerminalSessionClient(shown);

        service.unsetTermuxTerminalSessionClient(closed);
        assertSame(shown, client(service));
        service.unsetTermuxTerminalSessionClient(shown);
        assertNull(client(service));
    }

    private static Object client(TermuxService service) {
        return ReflectionHelpers.getField(service, "mTermuxTerminalSessionActivityClient");
    }

    @Test public void terminalWithoutASessionShowsTheWindowBackground() {
        Context context = RuntimeEnvironment.getApplication();
        TerminalView terminal = new TerminalView(context, null);
        terminal.layout(0, 0, 20, 20);
        Bitmap pixels = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
        pixels.eraseColor(0xff503c44);
        terminal.draw(new Canvas(pixels));
        assertEquals(0xff503c44, pixels.getPixel(10, 10));
    }
}
