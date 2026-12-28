package com.termux.app.fragments.settings.termux;

import android.app.Application;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;
import com.termux.app.activities.SettingsActivity;
import com.termux.app.terminal.Downloader;
import com.termux.app.terminal.TerminalFonts;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.LEGACY) // The fonts here are not real.
@Config(sdk = 33, application = Application.class, qualifiers = "w360dp-h740dp-xhdpi")
public class FontsFragmentTest {
    @Rule public final TemporaryFolder home = new TemporaryFolder();
    private SettingsActivity activity;
    private File current;

    @Before public void setUp() throws Exception {
        File directory = home.newFolder("fonts");
        current = new File(home.getRoot(), "font.ttf");
        Files.write(new File(directory, "Mine.ttf").toPath(), font(1));
        Files.write(new File(directory, "Broken.ttf").toPath(), "<html>not a font</html>".getBytes());
        activity = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        FontsFragment fragment = new FontsFragment();
        activity.getSupportFragmentManager().beginTransaction().replace(R.id.settings, fragment).commitNow();
        fragment.use(TerminalFonts.in(home.getRoot()));
        flush();
    }

    private static byte[] font(int content) {
        byte[] data = new byte[64];
        data[1] = 1;
        data[63] = (byte) content;
        return data;
    }

    private static void flush() throws Exception {
        for (int i = 0; i < 2; i++) {
            Downloader.LOCAL.submit(() -> {}).get(10, TimeUnit.SECONDS);
            ShadowLooper.idleMainLooper();
        }
    }

    private void tap(int position) throws Exception {
        RecyclerView list = activity.findViewById(R.id.catalog_list);
        View row = list.findViewHolderForAdapterPosition(position).itemView;
        row.performClick();
        flush();
    }

    private String text(int id) {
        return ((TextView) activity.findViewById(id)).getText().toString();
    }

    @Test public void tappingAFontUsesItAndTheSystemFontRemovesTheFile() throws Exception {
        assertEquals(activity.getString(R.string.fonts_system), text(R.id.font_name));
        tap(2);
        assertEquals("Mine", text(R.id.font_name));
        assertArrayEquals(font(1), Files.readAllBytes(current.toPath()));
        // A broken font leaves the current one alone.
        tap(1);
        assertEquals("Mine", text(R.id.font_name));
        assertArrayEquals(font(1), Files.readAllBytes(current.toPath()));
        tap(0);
        assertFalse(current.exists());
    }

    @Test public void unknownFontIsKeptWhenAnotherIsChosen() throws Exception {
        Files.write(current.toPath(), font(2));
        tap(2);
        assertArrayEquals(font(2), Files.readAllBytes(new File(home.getRoot(), "fonts/custom.ttf").toPath()));
        assertEquals("Mine", text(R.id.font_name));
    }

    @Test public void onlineListIsOnlyFetchedOnRequest() throws Exception {
        activity.findViewById(R.id.catalog_online).performClick();
        flush();
        assertEquals(activity.getString(R.string.fonts_online_empty), text(R.id.catalog_status));
        assertTrue(activity.findViewById(R.id.catalog_action).isShown());
    }
}
