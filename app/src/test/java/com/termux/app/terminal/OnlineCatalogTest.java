package com.termux.app.terminal;

import android.app.Application;

import com.termux.terminal.TerminalColorScheme;
import com.termux.terminal.TerminalColors;
import com.termux.terminal.TextStyle;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.LEGACY) // The fonts here are not real.
@Config(sdk = 33, application = Application.class)
public class OnlineCatalogTest {
    @Rule public final TemporaryFolder home = new TemporaryFolder();
    private final Downloader.Opener original = Downloader.opener;
    /** Answers by the end of the address. */
    private final Map<String, byte[]> server = new HashMap<>();

    @Before public void setUp() {
        Downloader.opener = url -> {
            for (Map.Entry<String, byte[]> file : server.entrySet())
                if (url.endsWith(file.getKey())) return new ByteArrayInputStream(file.getValue());
            throw new IOException("HTTP 404");
        };
    }

    @After public void tearDown() {
        Downloader.opener = original;
        System.arraycopy(new TerminalColorScheme().mDefaultColors, 0, TerminalColors.COLOR_SCHEME.mDefaultColors, 0,
            TextStyle.NUM_INDEXED_COLORS);
    }

    private static byte[] archive(String... files) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new GZIPOutputStream(out))) {
            for (int i = 0; i < files.length; i += 2) {
                byte[] data = files[i + 1].getBytes();
                TarArchiveEntry entry = new TarArchiveEntry(files[i]);
                entry.setSize(data.length);
                tar.putArchiveEntry(entry);
                tar.write(data);
                tar.closeArchiveEntry();
            }
        }
        return out.toByteArray();
    }

    private TerminalThemes themes() {
        return TerminalThemes.in(home.getRoot(), RuntimeEnvironment.getApplication().getAssets());
    }

    @Test public void downloadedThemesCanBeUsedAndSurviveAFailedUpdate() throws Exception {
        home.newFolder("themes");
        TerminalThemes themes = themes();
        assertTrue(themes.online().isEmpty());
        assertThrows(IOException.class, themes::update);

        server.put("termux-themes.tgz", archive("termux/Sea.properties", "background=#001122\nforeground=#ddeeff\n",
            "termux/../../Bad.properties", "background=oops\n", "termux/readme.txt", "hello",
            "termux/Beach.properties", "background=#ffeecc\nforeground=#332211\n"));
        // The archive is kept next to the colors here.
        themes.update();
        assertEquals(2, themes.online().size());
        TerminalThemes.Theme beach = themes.online().get(0);
        assertEquals("Beach", beach.name);
        assertTrue(beach.isLight());
        themes.apply(beach);

        // A new visit reads the file again.
        themes = themes();
        assertNull(themes.active(false));
        assertEquals("Beach", themes.active(true).name);
        themes.apply(themes.online().get(1));
        assertFalse(new File(home.getRoot(), "themes/custom.properties").exists());

        server.put("termux-themes.tgz", "<html>".getBytes());
        assertThrows(IOException.class, themes::update);
        assertEquals(2, themes().online().size());

        themes.save("Sea");
        assertFalse(themes.active(true).isOnline());
    }

    private static byte[] font(int content) {
        byte[] data = new byte[64];
        data[1] = 1;
        data[63] = (byte) content;
        return data;
    }

    private static String entry(String path, String sha) {
        return "{\"path\":\"" + path + "\",\"type\":\"blob\",\"size\":64,\"sha\":\"" + sha + "\"}";
    }

    @Test public void downloadedFontsMustMatchTheList() throws Exception {
        File sample = home.newFile();
        Files.write(sample.toPath(), font(1));
        String sha = TerminalFonts.gitHash(sample);
        server.put("recursive=1", ("{\"tree\":[" + entry("IBMPlexMono/BlexMonoNerdFontMono-Regular.ttf", sha) + ","
            + entry("MPlus/Code/M+CodeNerdFontMono-Regular.ttf", sha) + ","
            + entry("IBMPlexMono/BlexMonoNerdFontMono-Bold.ttf", sha) + ","
            + entry("NerdFontsSymbolsOnly/SymbolsNerdFontMono-Regular.ttf", sha) + "]}").getBytes());
        TerminalFonts fonts = TerminalFonts.in(home.getRoot());
        fonts.update();
        List<TerminalFonts.OnlineFont> online = fonts.online();
        assertEquals(2, online.size());
        assertEquals("BlexMono", online.get(0).name);
        assertEquals("IBMPlexMono", online.get(0).family);

        server.put("BlexMonoNerdFontMono-Regular.ttf", font(2));
        assertThrows(IOException.class, () -> fonts.download(online.get(0), null));
        assertEquals(1, fonts.list().size());
        server.put("BlexMonoNerdFontMono-Regular.ttf", font(1));
        assertThrows(IOException.class, () -> fonts.download(online.get(0), bytes -> false));
        TerminalFonts.Font font = fonts.download(online.get(0), null);
        assertFalse(font.vietnamese);
        fonts.apply(font);
        assertEquals("BlexMono", fonts.active(fonts.list()).name);
        assertArrayEquals(font(1), Files.readAllBytes(new File(home.getRoot(), "font.ttf").toPath()));
        assertArrayEquals(new String[] { "BlexMono.ttf" }, new File(home.getRoot(), "fonts").list());

        server.put("/MPlus/Code/M%2BCodeNerdFontMono-Regular.ttf", font(1));
        assertEquals("M+Code", fonts.download(online.get(1), null).name);
    }

    @Test public void addedFontsNeverReplaceOthers() throws Exception {
        TerminalFonts fonts = TerminalFonts.in(home.getRoot());
        assertEquals("Mine", fonts.add("Mine.OTF", new ByteArrayInputStream(font(1))).name);
        assertEquals("Mine-2", fonts.add("Mine.ttf", new ByteArrayInputStream(font(2))).name);
        assertEquals("font", fonts.add("../x.ttf", new ByteArrayInputStream(font(3))).name);
        assertThrows(IOException.class, () -> fonts.add("a.ttf", new ByteArrayInputStream("text".getBytes())));
    }
}
