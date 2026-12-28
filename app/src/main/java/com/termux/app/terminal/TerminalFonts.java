package com.termux.app.terminal;

import android.content.Context;
import android.graphics.Typeface;

import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The terminal font is ~/.termux/font.ttf, a copy of one from ~/.termux/fonts. Online fonts are the
 * single files of Nerd Fonts, whose releases only offer archives of up to 600 MB.
 */
public final class TerminalFonts {
    private static final String LIST =
        "https://api.github.com/repos/ryanoasis/nerd-fonts/git/trees/master:patched-fonts?recursive=1";
    private static final String FILES = "https://raw.githubusercontent.com/ryanoasis/nerd-fonts/master/patched-fonts/";
    /** The variant with icons as wide as one cell. */
    private static final String VARIANT = "NerdFontMono-Regular.";
    private static final int MAX_LIST = 16 << 20;
    private static final long MAX_FONT = 64 << 20;
    /** One letter for each kind of combination, from the Latin Extended Additional block and before it. */
    private static final String VIETNAMESE = "đơưạắằẳẵặấầẩẫậẹẻẽếềểễệịỉọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ";

    public static final class Font {
        public final String name;
        /** Null for the system font. */
        public final File file;
        public final boolean vietnamese;

        private Font(String name, File file, boolean vietnamese) {
            this.name = name;
            this.file = file;
            this.vietnamese = vietnamese;
        }
    }

    public static final class OnlineFont {
        public final String name;
        /** The original name, which differs for fonts that reserve theirs. */
        public final String family;
        public final long size;
        private final String path, sha;

        private OnlineFont(String name, String family, long size, String path, String sha) {
            this.name = name;
            this.family = family;
            this.size = size;
            this.path = path;
            this.sha = sha;
        }
    }

    private final File current, directory, index;
    private final Map<String, Boolean> coverage = new HashMap<>();

    public TerminalFonts(Context context) {
        this(TermuxConstants.TERMUX_FONT_FILE, new File(TermuxConstants.TERMUX_DATA_HOME_DIR_PATH, "fonts"),
            new File(context.getNoBackupFilesDir(), "terminal-fonts.json"));
    }

    private TerminalFonts(File current, File directory, File index) {
        this.current = current;
        this.directory = directory;
        this.index = index;
    }

    /** For tests, which cannot write to the home directory. */
    public static TerminalFonts in(File directory) {
        return new TerminalFonts(new File(directory, "font.ttf"), new File(directory, "fonts"),
            new File(directory, "online.json"));
    }

    /** The system font first, then the installed ones. */
    public synchronized List<Font> list() {
        List<Font> fonts = new ArrayList<>();
        fonts.add(new Font(null, null, true));
        File[] files = directory.listFiles((dir, name) -> !name.startsWith(".")
            && (name.toLowerCase(Locale.ROOT).endsWith(".ttf") || name.toLowerCase(Locale.ROOT).endsWith(".otf")));
        if (files == null) return fonts;
        Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File file : files) {
            String name = file.getName(), key = name + file.lastModified() + ":" + file.length();
            Boolean covered = coverage.get(key);
            if (covered == null) coverage.put(key, covered = covers(file, VIETNAMESE));
            fonts.add(new Font(name.substring(0, name.length() - 4), file, covered));
        }
        return fonts;
    }

    /** The font in use, or null if it is not one of these. */
    public Font active(List<Font> fonts) throws IOException {
        if (!current.isFile() || current.length() == 0) return fonts.get(0);
        for (Font font : fonts) {
            if (font.file != null && sameContent(font.file, current)) return font;
        }
        return null;
    }

    /** The file in use, or null for the system font. */
    public File currentFile() {
        return current.isFile() && current.length() > 0 ? current : null;
    }

    public synchronized void apply(Font font) throws IOException {
        if (font.file != null) check(font.file);
        // A font copied here by hand may exist nowhere else.
        if (active(list()) == null) {
            String name = "custom";
            for (int i = 2; new File(directory, name + ".ttf").exists(); i++) name = "custom-" + i;
            try (InputStream in = new FileInputStream(current)) {
                put(in, new File(directory, name + ".ttf"), false);
            }
        }
        if (font.file == null) {
            if (current.exists() && !current.delete()) throw new IOException("Cannot delete " + current);
            return;
        }
        // Replace the file instead of writing into it, because running terminals have it mapped.
        try (InputStream in = new FileInputStream(font.file)) {
            put(in, current.getCanonicalFile(), true);
        }
    }

    public void delete(Font font) throws IOException {
        if (font.file == null || font.file.exists() && !font.file.delete())
            throw new IOException("Cannot delete the font");
    }

    /** Add a font from a document. */
    public Font add(String fileName, InputStream in) throws IOException {
        String name = fileName == null ? "" : fileName.replaceAll("(?i)\\.(ttf|otf)$", "").trim();
        if (!TerminalThemes.isValidName(name)) name = "font";
        File file = new File(directory, name + ".ttf");
        for (int i = 2; file.exists(); i++) file = new File(directory, name + "-" + i + ".ttf");
        put(in, file, true);
        return font(file);
    }

    private Font font(File file) throws IOException {
        for (Font font : list()) if (file.equals(font.file)) return font;
        throw new IOException("Cannot find " + file);
    }

    private static void put(InputStream in, File file, boolean check) throws IOException {
        Downloader.makeDirectory(file.getParentFile());
        File temp = new File(file.getParentFile(), "." + file.getName() + ".tmp");
        try {
            Downloader.copy(in, temp, MAX_FONT, null);
            if (check) check(temp);
            if (!temp.renameTo(file)) throw new IOException("Cannot write " + file);
        } finally {
            temp.delete();
        }
    }

    /** The downloaded list of fonts, or an empty one. */
    public List<OnlineFont> online() {
        if (!index.isFile()) return Collections.emptyList();
        try {
            return readIndex(index);
        } catch (IOException e) {
            return Collections.emptyList();
        }
    }

    /** When the list was downloaded, or 0. */
    public long updated() {
        return index.lastModified();
    }

    /** Download the list of fonts. The old one stays if that fails. */
    public void update() throws IOException {
        File temp = new File(index.getPath() + ".tmp");
        try {
            Downloader.fetch(LIST, temp, MAX_LIST, null);
            if (readIndex(temp).isEmpty()) throw new IOException("No fonts found");
            if (!temp.renameTo(index)) throw new IOException("Cannot write " + index);
        } finally {
            temp.delete();
        }
    }

    private static List<OnlineFont> readIndex(File file) throws IOException {
        List<OnlineFont> fonts = new ArrayList<>();
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            JSONArray tree = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8)).getJSONArray("tree");
            for (int i = 0; i < tree.length(); i++) {
                JSONObject entry = tree.getJSONObject(i);
                String path = entry.getString("path");
                int variant = path.indexOf(VARIANT), slash = path.lastIndexOf('/');
                // The font with nothing but icons cannot show text.
                if (variant <= slash + 1 || slash < 0 || path.startsWith("NerdFontsSymbolsOnly/")) continue;
                String name = path.substring(slash + 1, variant);
                if (!TerminalThemes.isValidName(name)) continue;
                fonts.add(new OnlineFont(name, path.substring(0, path.indexOf('/')), entry.getLong("size"), path,
                    entry.getString("sha")));
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
        Collections.sort(fonts, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return fonts;
    }

    /** Download a font and check it against the hash in the list. */
    public Font download(OnlineFont online, Downloader.Progress progress) throws IOException {
        Downloader.makeDirectory(directory);
        File file = new File(directory, online.name + ".ttf"), temp = new File(directory, "." + online.name + ".download");
        try {
            Downloader.fetch(FILES + online.path.replace("+", "%2B").replace(" ", "%20"), temp, MAX_FONT, progress);
            if (!gitHash(temp).equals(online.sha)) throw new IOException("The file does not match the list");
            check(temp);
            if (!temp.renameTo(file)) throw new IOException("Cannot write " + file);
        } finally {
            temp.delete();
        }
        return font(file);
    }

    static String gitHash(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            digest.update(("blob " + file.length() + "\0").getBytes(StandardCharsets.US_ASCII));
            byte[] buffer = new byte[16384];
            for (int n; (n = in.read(buffer)) > 0; ) digest.update(buffer, 0, n);
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** Refuse files that would leave the terminal without a usable font. */
    private static void check(File file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            int magic = in.length() < 12 ? 0 : in.readInt();
            // TrueType, OpenType, Apple TrueType and collections.
            if (magic != 0x00010000 && magic != 0x4f54544f && magic != 0x74727565 && magic != 0x74746366)
                throw new IOException("Not a font");
        }
        try {
            if (Typeface.createFromFile(file) == null) throw new IOException("Not a font");
        } catch (RuntimeException e) {
            throw new IOException(e);
        }
    }

    private static boolean sameContent(File a, File b) throws IOException {
        if (a.length() != b.length()) return false;
        try (InputStream x = new FileInputStream(a); InputStream y = new FileInputStream(b)) {
            byte[] p = new byte[65536], q = new byte[65536];
            while (true) {
                int n = fill(x, p), m = fill(y, q);
                if (n != m || !Arrays.equals(p, q)) return false;
                if (n < p.length) return true;
            }
        }
    }

    private static int fill(InputStream in, byte[] buffer) throws IOException {
        int length = 0;
        for (int n; length < buffer.length && (n = in.read(buffer, length, buffer.length - length)) > 0; ) length += n;
        return length;
    }

    /**
     * Whether the font itself has these characters. Android borrows missing ones from other fonts, with
     * a different width and look, so drawing them does not tell.
     */
    static boolean covers(File file, String characters) {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            if (in.readInt() == 0x74746366) {
                in.seek(12); // The first font of a collection.
                in.seek(in.readInt() + 4L);
            }
            int tables = in.readUnsignedShort();
            in.skipBytes(6);
            for (int i = 0; i < tables; i++) {
                int tag = in.readInt();
                in.readInt();
                long offset = in.readInt() & 0xffffffffL;
                int length = in.readInt();
                if (tag != 0x636d6170) continue; // cmap
                if (length < 4 || length > 8 << 20) return false;
                byte[] table = new byte[length];
                in.seek(offset);
                in.readFully(table);
                return covers(ByteBuffer.wrap(table), characters);
            }
        } catch (IOException | RuntimeException e) {
            // A damaged font covers nothing.
        }
        return false;
    }

    private static boolean covers(ByteBuffer cmap, String characters) {
        int count = cmap.getShort(2) & 0xffff;
        for (int i = 0; i < count; i++) {
            int platform = cmap.getShort(4 + i * 8), encoding = cmap.getShort(6 + i * 8);
            if (platform != 0 && (platform != 3 || encoding != 1 && encoding != 10)) continue;
            int table = cmap.getInt(8 + i * 8), format = cmap.getShort(table);
            if (format != 4 && format != 12) continue;
            boolean all = true;
            for (int c = 0; c < characters.length() && all; c++)
                all = format == 4 ? hasGlyph4(cmap, table, characters.charAt(c)) : hasGlyph12(cmap, table, characters.charAt(c));
            if (all) return true;
        }
        return false;
    }

    private static boolean hasGlyph4(ByteBuffer cmap, int table, int c) {
        int size = cmap.getShort(table + 6) & 0xffff; // Twice the number of segments.
        int ends = table + 14, starts = ends + size + 2, deltas = starts + size, ranges = deltas + size;
        for (int i = 0; i < size; i += 2) {
            if (c > (cmap.getShort(ends + i) & 0xffff)) continue;
            int start = cmap.getShort(starts + i) & 0xffff;
            if (c < start) return false;
            int range = cmap.getShort(ranges + i) & 0xffff, delta = cmap.getShort(deltas + i);
            int glyph = range == 0 ? c : cmap.getShort(ranges + i + range + 2 * (c - start)) & 0xffff;
            return glyph != 0 && (glyph + delta & 0xffff) != 0;
        }
        return false;
    }

    private static boolean hasGlyph12(ByteBuffer cmap, int table, int c) {
        int groups = cmap.getInt(table + 12);
        for (int i = 0; i < groups; i++) {
            int group = table + 16 + i * 12, start = cmap.getInt(group);
            if (c >= start && c <= cmap.getInt(group + 4)) return cmap.getInt(group + 8) + c - start != 0;
        }
        return false;
    }
}
