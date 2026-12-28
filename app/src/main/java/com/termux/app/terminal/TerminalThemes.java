package com.termux.app.terminal;

import android.content.Context;
import android.content.res.AssetManager;

import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.TermuxShellManager;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.terminal.TerminalColorScheme;
import com.termux.terminal.TerminalColors;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TextStyle;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.zip.GZIPInputStream;

/**
 * The colors in colors.properties are the only source of truth, so that scripts and Termux:Styling keep
 * working. Themes are files of the same format, bundled with the app or saved in ~/.termux/themes.
 */
public final class TerminalThemes {
    private static final String SUFFIX = ".properties";
    /** More than a thousand themes in our own format, in less than 200 KB. */
    private static final String ONLINE =
        "https://github.com/mbadolato/iTerm2-Color-Schemes/releases/latest/download/termux-themes.tgz";
    private static final int MAX_ARCHIVE = 8 << 20, MAX_THEME = 1 << 16, MAX_THEMES = 10000;

    public static final class Theme {
        public final String name;
        /** All indexed colors, as in {@link TerminalColorScheme#mDefaultColors}. */
        public final int[] colors;
        /** Null for the default theme, which needs no file. */
        private final byte[] data;
        /** Null for bundled and online themes. */
        private final File file;
        private final boolean online;

        private Theme(String name, int[] colors, byte[] data, File file, boolean online) {
            this.name = name;
            this.colors = colors;
            this.data = data;
            this.file = file;
            this.online = online;
        }

        /** Only known from the downloaded collection, which may change. */
        public boolean isOnline() {
            return online;
        }

        public boolean isSaved() {
            return file != null;
        }

        public boolean isLight() {
            return TerminalColors.getPerceivedBrightnessOfColor(colors[TextStyle.COLOR_INDEX_BACKGROUND]) >= 130;
        }
    }

    private final File current, directory, archive;
    private final List<Theme> bundled;
    /** Null until it is read. */
    private volatile List<Theme> online;

    public TerminalThemes(Context context) {
        this(TermuxConstants.TERMUX_COLOR_PROPERTIES_FILE,
            new File(TermuxConstants.TERMUX_DATA_HOME_DIR_PATH, "themes"),
            new File(context.getNoBackupFilesDir(), "terminal-themes.tgz"), bundled(context.getAssets()));
    }

    private TerminalThemes(File current, File directory, File archive, List<Theme> bundled) {
        this.current = current;
        this.directory = directory;
        this.archive = archive;
        this.bundled = bundled;
    }

    /** For tests, which cannot write to the home directory. */
    public static TerminalThemes in(File directory, AssetManager assets) {
        return new TerminalThemes(new File(directory, "colors.properties"), new File(directory, "themes"),
            new File(directory, "online.tgz"), bundled(assets));
    }

    private static List<Theme> bundled(AssetManager assets) {
        List<Theme> themes = new ArrayList<>();
        themes.add(new Theme("DroidTerm", new TerminalColorScheme().mDefaultColors, null, null, false));
        try {
            String[] files = assets.list("themes");
            if (files == null) return themes;
            Arrays.sort(files);
            for (String file : files) {
                byte[] data;
                try (InputStream in = assets.open("themes/" + file)) {
                    data = read(in);
                }
                int[] colors = parse(data);
                if (colors != null) themes.add(new Theme(title(data), colors, data, null, false));
            }
        } catch (IOException e) {
            // The default theme is always there.
        }
        return themes;
    }

    /** Bundled themes start with a comment like "# Name — source". */
    private static String title(byte[] data) {
        String line = new String(data, StandardCharsets.UTF_8).split("\n", 2)[0];
        return line.substring(1).split(" — ", 2)[0].trim();
    }

    /** Bundled themes first, then saved ones that differ from them. */
    public List<Theme> list() {
        List<Theme> themes = new ArrayList<>(bundled);
        File[] files = directory.listFiles((dir, name) -> name.endsWith(SUFFIX) && !name.startsWith("."));
        if (files == null) return themes;
        Arrays.sort(files);
        for (File file : files) {
            byte[] data = read(file);
            int[] colors = data == null ? null : parse(data);
            if (colors == null || find(bundled, colors) != null) continue;
            String name = file.getName();
            themes.add(new Theme(name.substring(0, name.length() - SUFFIX.length()), colors, data, file, false));
        }
        return themes;
    }

    /** The downloaded collection, or an empty list. Reading it for the first time takes a moment. */
    public synchronized List<Theme> online() {
        if (online == null) {
            List<Theme> themes = Collections.emptyList();
            if (archive.isFile()) {
                try {
                    themes = readArchive(archive);
                } catch (IOException e) {
                    // It can be downloaded again.
                }
            }
            online = themes;
        }
        return online;
    }

    public boolean isOnlineLoaded() {
        return online != null;
    }

    /** When the collection was downloaded, or 0. */
    public long updated() {
        return archive.lastModified();
    }

    /** Download the collection. The old one stays if that fails. */
    public void update() throws IOException {
        File temp = new File(archive.getPath() + ".tmp");
        try {
            Downloader.fetch(ONLINE, temp, MAX_ARCHIVE, null);
            List<Theme> themes = readArchive(temp);
            if (themes.isEmpty()) throw new IOException("No themes found");
            synchronized (this) {
                if (!temp.renameTo(archive)) throw new IOException("Cannot write " + archive);
                online = themes;
            }
        } finally {
            temp.delete();
        }
    }

    private static List<Theme> readArchive(File file) throws IOException {
        List<Theme> themes = new ArrayList<>();
        try (TarArchiveInputStream tar = new TarArchiveInputStream(new GZIPInputStream(new FileInputStream(file)))) {
            for (TarArchiveEntry entry; (entry = tar.getNextEntry()) != null && themes.size() < MAX_THEMES; ) {
                String name = entry.getName().substring(entry.getName().lastIndexOf('/') + 1);
                if (!entry.isFile() || !name.endsWith(SUFFIX) || entry.getSize() > MAX_THEME) continue;
                name = name.substring(0, name.length() - SUFFIX.length());
                byte[] data = read(tar);
                int[] colors = isValidName(name) ? parse(data) : null;
                if (colors != null) themes.add(new Theme(name, colors, data, null, true));
            }
        } catch (IllegalArgumentException e) {
            throw new IOException(e);
        }
        Collections.sort(themes, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return themes;
    }

    /**
     * The theme in use, or null if the colors were changed by hand and not saved.
     *
     * @param wait Whether to read the downloaded collection first if needed.
     */
    public Theme active(boolean wait) {
        if (!current.exists()) return bundled.get(0);
        byte[] data = read(current);
        int[] colors = data == null ? null : parse(data);
        if (colors == null) return null;
        Theme theme = find(list(), colors);
        return theme == null && (wait || online != null) ? find(online(), colors) : theme;
    }

    /** A copy of the colors in use. */
    public int[] colors() {
        byte[] data = read(current);
        int[] colors = data == null ? null : parse(data);
        return colors == null ? new TerminalColorScheme().mDefaultColors : colors;
    }

    public void apply(Theme theme) throws IOException {
        // Colors changed by hand exist nowhere else.
        if (active(true) == null) keepCurrent();
        if (theme.data != null) write(current.getCanonicalFile(), theme.data);
        else if (current.exists() && !current.delete()) throw new IOException("Cannot delete " + current);
        show(theme.colors);
    }

    /** Change one color without giving the result a name yet. */
    public void setColor(int index, int color) throws IOException {
        int[] colors = colors();
        colors[index] = color;
        // An unreadable file would otherwise be lost here.
        if (current.exists() && parse(readOrThrow(current)) == null) keepCurrent();
        write(current.getCanonicalFile(), format(null, colors));
        show(colors);
    }

    /** @return Whether the name can be used for a file. */
    public static boolean isValidName(String name) {
        return !name.isEmpty() && name.length() <= 60 && !name.startsWith(".") && name.indexOf('/') < 0
            && name.indexOf('\n') < 0 && name.indexOf('\0') < 0;
    }

    public boolean exists(String name) {
        return new File(directory, name + SUFFIX).exists();
    }

    /** Save the colors in use, replacing a saved theme of the same name. */
    public void save(String name) throws IOException {
        if (!isValidName(name)) throw new IOException("Invalid name");
        write(new File(directory, name + SUFFIX), format(name, colors()));
    }

    public void delete(Theme theme) throws IOException {
        if (theme.file == null || theme.file.exists() && !theme.file.delete())
            throw new IOException("Cannot delete " + theme.name);
    }

    private void keepCurrent() throws IOException {
        String name = "custom";
        for (int i = 2; exists(name); i++) name = "custom-" + i;
        write(new File(directory, name + SUFFIX), readOrThrow(current));
    }

    /** Update running sessions too. The terminal draws the new colors once it is visible again. */
    private static void show(int[] colors) {
        System.arraycopy(colors, 0, TerminalColors.COLOR_SCHEME.mDefaultColors, 0, colors.length);
        TermuxShellManager manager = TermuxShellManager.getShellManager();
        if (manager == null) return;
        for (TermuxSession session : manager.mTermuxSessions) {
            TerminalEmulator emulator = session.getTerminalSession().getEmulator();
            if (emulator != null) emulator.mColors.reset();
        }
    }

    private static Theme find(List<Theme> themes, int[] colors) {
        for (Theme theme : themes) {
            if (Arrays.equals(theme.colors, colors)) return theme;
        }
        return null;
    }

    /** @return Null if the terminal could not load these colors either. */
    static int[] parse(byte[] data) {
        try {
            Properties props = new Properties();
            props.load(new InputStreamReader(new ByteArrayInputStream(data), StandardCharsets.UTF_8));
            TerminalColorScheme scheme = new TerminalColorScheme();
            scheme.updateWith(props);
            return scheme.mDefaultColors;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static byte[] format(String name, int[] colors) {
        StringBuilder out = new StringBuilder();
        if (name != null) out.append("# ").append(name).append('\n');
        append(out, "foreground", colors[TextStyle.COLOR_INDEX_FOREGROUND]);
        append(out, "background", colors[TextStyle.COLOR_INDEX_BACKGROUND]);
        append(out, "cursor", colors[TextStyle.COLOR_INDEX_CURSOR]);
        int[] defaults = new TerminalColorScheme().mDefaultColors;
        for (int i = 0; i < TextStyle.COLOR_INDEX_FOREGROUND; i++) {
            if (i < 16 || colors[i] != defaults[i]) append(out, "color" + i, colors[i]);
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void append(StringBuilder out, String key, int color) {
        out.append(key).append('=').append(hex(color)).append('\n');
    }

    public static String hex(int color) {
        return String.format(Locale.ROOT, "#%06x", color & 0xffffff);
    }

    /** @return The opaque color, or 0 if the text is not six hex digits with an optional #. */
    public static int parseHex(String text) {
        String digits = text.trim();
        if (digits.startsWith("#")) digits = digits.substring(1);
        return digits.matches("[0-9a-fA-F]{6}") ? 0xff000000 | Integer.parseInt(digits, 16) : 0;
    }

    private static byte[] read(File file) {
        try {
            return readOrThrow(file);
        } catch (IOException e) {
            return null;
        }
    }

    private static byte[] readOrThrow(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return read(in);
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    /** Replace the file in one step, so that a full disk cannot leave half of it. */
    private static void write(File file, byte[] data) throws IOException {
        File parent = file.getParentFile();
        Downloader.makeDirectory(parent);
        File temp = new File(parent, "." + file.getName() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(data);
            }
            if (!temp.renameTo(file)) throw new IOException("Cannot write " + file);
        } finally {
            temp.delete();
        }
    }
}
