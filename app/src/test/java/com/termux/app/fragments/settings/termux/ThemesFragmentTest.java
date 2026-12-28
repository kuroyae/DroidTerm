package com.termux.app.fragments.settings.termux;

import androidx.appcompat.app.AlertDialog;
import android.app.Application;
import android.view.View;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.TextView;

import com.termux.R;
import com.termux.app.activities.SettingsActivity;
import com.termux.app.terminal.Downloader;
import com.termux.app.terminal.TerminalThemes;
import com.termux.app.terminal.TerminalThemes.Theme;
import com.termux.terminal.TerminalColorScheme;
import com.termux.terminal.TerminalColors;
import com.termux.terminal.TextStyle;

import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, qualifiers = "w360dp-h740dp-xhdpi")
public class ThemesFragmentTest {
    @Rule public final TemporaryFolder home = new TemporaryFolder();
    private SettingsActivity activity;
    private TerminalThemes themes;

    @Before public void setUp() {
        activity = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        ThemesFragment fragment = new ThemesFragment();
        activity.getSupportFragmentManager().beginTransaction().replace(R.id.settings, fragment).commitNow();
        themes = TerminalThemes.in(home.getRoot(), activity.getAssets());
        fragment.use(themes);
    }

    @After public void tearDown() {
        // The scheme is shared by all tests.
        System.arraycopy(new TerminalColorScheme().mDefaultColors, 0, TerminalColors.COLOR_SCHEME.mDefaultColors, 0,
            TextStyle.NUM_INDEXED_COLORS);
    }

    private Theme theme(String name) {
        for (Theme theme : themes.list()) if (theme.name.equals(name)) return theme;
        return null;
    }

    private Theme active() {
        return themes.active(true);
    }

    private String shownName() {
        return ((TextView) activity.findViewById(R.id.theme_name)).getText().toString();
    }

    private RecyclerView list() {
        return activity.findViewById(R.id.catalog_list);
    }

    /** Scroll to the card of a theme, as only visible ones exist. */
    private View row(String name) {
        flush();
        for (int i = 0; i < list().getAdapter().getItemCount(); i++) {
            list().scrollToPosition(i);
            flush();
            RecyclerView.ViewHolder holder = list().findViewHolderForAdapterPosition(i);
            if (holder != null && name.contentEquals(holder.itemView.getContentDescription())) return holder.itemView;
        }
        throw new AssertionError(name + " is not in the list");
    }

    private int count() {
        flush();
        return list().getAdapter().getItemCount();
    }

    private static void flush() {
        try {
            Downloader.LOCAL.submit(() -> {}).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        ShadowLooper.idleMainLooper();
    }

    private void edit(int index, String hex) {
        activity.findViewById(R.id.theme_colors).findViewWithTag(index).performClick();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        ((EditText) dialog.findViewById(R.id.color_hex)).setText(hex);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        ShadowLooper.idleMainLooper();
    }

    @Test public void bundledThemesAreCompleteAndReadable() {
        List<Theme> all = themes.list();
        assertEquals(29, all.size());
        assertEquals("DroidTerm", active().name);
        for (Theme theme : all) {
            double contrast = ColorUtils.calculateContrast(theme.colors[TextStyle.COLOR_INDEX_FOREGROUND],
                theme.colors[TextStyle.COLOR_INDEX_BACKGROUND]);
            assertTrue(theme.name + " " + contrast, contrast >= 4);
        }
        assertTrue(theme("Solarized Light").isLight());
        assertFalse(theme("Dracula").isLight());
    }

    @Test public void chipsAndSearchNarrowTheList() {
        assertEquals(29, count());
        activity.findViewById(R.id.theme_light).performClick();
        assertEquals(8, count());
        activity.findViewById(R.id.theme_dark).performClick();
        assertEquals(21, count());
        ((EditText) activity.findViewById(R.id.catalog_search)).setText("CATPPUCCIN");
        assertEquals(3, count());
        // Nothing was downloaded, and nothing is without asking.
        activity.findViewById(R.id.catalog_online).performClick();
        assertEquals(0, count());
        assertEquals(activity.getString(R.string.themes_online_empty),
            ((TextView) activity.findViewById(R.id.catalog_status)).getText().toString());
        assertTrue(activity.findViewById(R.id.catalog_action).isShown());
    }

    @Test public void tappingAThemeAppliesItAndTheDefaultRemovesTheFile() {
        File colors = new File(home.getRoot(), "colors.properties");
        row("Nord").performClick();
        assertTrue(colors.isFile());
        assertEquals("Nord", shownName());
        assertArrayEquals(theme("Nord").colors, TerminalColors.COLOR_SCHEME.mDefaultColors);
        row("DroidTerm").performClick();
        assertFalse(colors.exists());
        assertEquals("DroidTerm", shownName());
        assertFalse(new File(home.getRoot(), "themes").exists());
    }

    @Test public void editedColorsAreKeptWhenSwitchingThemes() throws Exception {
        row("Nord").performClick();
        edit(1, "#123456");
        assertNull(active());
        assertEquals(activity.getString(R.string.themes_unsaved), shownName());
        assertEquals(0xff123456, TerminalColors.COLOR_SCHEME.mDefaultColors[1]);
        row("Dracula").performClick();
        assertEquals("Dracula", shownName());
        assertEquals(0xff123456, theme("custom").colors[1]);
        row("custom").performClick();
        assertEquals("custom", active().name);
        // Saved colors need no second copy.
        row("Dracula").performClick();
        assertNull(theme("custom-2"));
        themes.delete(theme("custom"));
        assertNull(theme("custom"));
    }

    @Test public void savingKeepsExtraColorsAndRejectsPaths() throws Exception {
        edit(TextStyle.COLOR_INDEX_BACKGROUND, "#fafafa");
        themes.setColor(200, 0xff010203);
        themes.save("My theme");
        assertEquals("My theme", active().name);
        assertEquals(0xff010203, theme("My theme").colors[200]);
        assertFalse(TerminalThemes.isValidName("../colors"));
        assertFalse(TerminalThemes.isValidName(""));
    }

    @Test public void unreadableFileIsKept() throws Exception {
        Files.write(new File(home.getRoot(), "colors.properties").toPath(), "nonsense=1\n".getBytes());
        assertNull(active());
        themes.apply(theme("Nord"));
        assertArrayEquals("nonsense=1\n".getBytes(),
            Files.readAllBytes(new File(home.getRoot(), "themes/custom.properties").toPath()));
    }

    @Test public void slidersFollowTheHexCodeAndInvalidOnesCannotBeUsed() {
        activity.findViewById(R.id.theme_colors).findViewWithTag(2).performClick();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        EditText hex = dialog.findViewById(R.id.color_hex);
        hex.setText("00ff00");
        assertEquals(120, ((SeekBar) dialog.findViewById(R.id.color_hue)).getProgress());
        assertEquals(100, ((SeekBar) dialog.findViewById(R.id.color_saturation)).getProgress());
        hex.setText("#00f");
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
    }
}
