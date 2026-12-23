package com.termux.app.backup;

import androidx.annotation.RequiresApi;

import com.github.luben.zstd.ZstdInputStream;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

@RequiresApi(26)
final class TermuxArchive {
    interface Progress {
        void update(long bytes, long total) throws IOException;
    }

    enum Scope {
        BOTH("home", "usr"), HOME("home"), USR("usr");

        final String[] roots;

        Scope(String... roots) {
            this.roots = roots;
        }

        boolean includes(Path path) {
            for (String name : roots)
                if (path.startsWith(name)) return true;
            return false;
        }
    }

    // PAX headers holding the percent-encoded bytes of names that are not valid UTF-8.
    private static final String RAW_PATH = "DROIDTERM.path";
    private static final String RAW_LINK = "DROIDTERM.linkpath";

    // Stored on the home folder, so that a restore can tell what the backup does not have.
    private static final String LEFT_OUT = "DROIDTERM.leftout";

    private final Scope scope;
    private final boolean skipCache;
    private final Set<String> leaveOut;
    /** Folders of home that the restored backup was told to leave out. */
    volatile List<String> missing = Collections.emptyList();
    volatile long files;
    volatile String current = "";
    /** Paths left out of the last backup, or stored incomplete because they could not be read. */
    final List<String> skipped = new ArrayList<>();
    private final Path root;
    private final Path home;
    private final Path temp;
    private final List<Path> caches;
    private final Progress progress;
    private final byte[] buffer = new byte[65536];
    private long total;
    private long done;

    TermuxArchive(Path root, Progress progress) {
        this(root, progress, Scope.BOTH, false);
    }

    TermuxArchive(Path root, Progress progress, Scope scope, boolean skipCache) {
        this(root, progress, scope, skipCache, Collections.emptySet());
    }

    /** @param leaveOut names of folders directly in home that a backup does not include. */
    TermuxArchive(Path root, Progress progress, Scope scope, boolean skipCache, Set<String> leaveOut) {
        this.leaveOut = leaveOut;
        this.scope = scope;
        this.skipCache = skipCache;
        this.root = root;
        home = root.resolve("home");
        temp = root.resolve("usr/tmp");
        caches = Arrays.asList(home.resolve(".cache"), temp, root.resolve("usr/var/cache/apt/archives"));
        this.progress = progress;
    }

    // Pack the next block while gzip compresses the previous one. A single continuous
    // deflate stream keeps the dictionary and compression level across block boundaries.
    private static final class BackupGzip extends OutputStream {
        private final GZIPOutputStream gzip;
        private final ExecutorService worker = Executors.newSingleThreadExecutor(
            task -> new Thread(task, "DroidTermGzip"));
        private byte[] pending = new byte[256 * 1024];
        private byte[] active = new byte[pending.length];
        private int used;
        private Future<?> writing;
        boolean complete;
        private boolean finalized;

        BackupGzip(OutputStream out, int size) throws IOException {
            gzip = new GZIPOutputStream(new BufferedOutputStream(out, size), size) {
                @Override public void finish() throws IOException {
                    // Never finalize a partial archive after an error or cancellation.
                    if (finalized) super.finish();
                }
            };
        }

        @Override public void write(int value) throws IOException {
            write(new byte[]{(byte) value}, 0, 1);
        }

        @Override public void write(byte[] data, int off, int len) throws IOException {
            while (len > 0) {
                int count = Math.min(len, pending.length - used);
                System.arraycopy(data, off, pending, used, count);
                used += count;
                off += count;
                len -= count;
                if (used == pending.length) {
                    awaitBlock();
                    byte[] swap = active;
                    active = pending;
                    pending = swap;
                    used = 0;
                    writing = worker.submit(() -> {
                        gzip.write(active, 0, active.length);
                        return null;
                    });
                }
            }
        }

        private void awaitBlock() throws IOException {
            if (writing == null) return;
            boolean interrupted = false;
            try {
                while (true) {
                    try {
                        writing.get();
                        return;
                    } catch (InterruptedException e) {
                        interrupted = true; // Never close the stream while a write is running.
                    } catch (ExecutionException e) {
                        throw new IOException(e.getCause());
                    }
                }
            } finally {
                writing = null;
                if (interrupted) Thread.currentThread().interrupt();
            }
        }

        @Override public void close() throws IOException {
            if (worker.isShutdown()) return;
            worker.shutdown();
            try (OutputStream out = gzip) {
                awaitBlock();
                if (complete) {
                    out.write(pending, 0, used);
                    finalized = true;
                }
            }
        }
    }

    void backup(OutputStream destination) throws IOException {
        backup(destination, false);
    }

    private boolean excluded(Path dir) {
        return skipCache && caches.contains(dir)
            || dir.getParent().equals(home) && leaveOut.contains(dir.getFileName().toString());
    }

    /** The folders in home that this backup leaves out, separated by slashes, or null. */
    private String leftOut() {
        List<String> names = new ArrayList<>();
        for (String name : new TreeSet<>(leaveOut)) {
            Path dir = home.resolve(name);
            if (Files.isDirectory(dir, NOFOLLOW_LINKS) && !(skipCache && caches.contains(dir))) names.add(name);
        }
        return names.isEmpty() ? null : String.join("/", names);
    }

    private static List<String> leftOut(TarArchiveEntry entry) {
        String names = entry.getExtraPaxHeader(LEFT_OUT);
        return names == null ? Collections.emptyList() : Arrays.asList(names.split("/"));
    }

    /** Reads what a backup leaves out from its first entry, without unpacking the rest. */
    static List<String> leftOut(InputStream source) throws IOException {
        try (TarArchiveInputStream tar = new TarArchiveInputStream(decompress(source))) {
            TarArchiveEntry entry = tar.getNextTarEntry();
            return entry == null ? Collections.emptyList() : leftOut(entry);
        }
    }

    /** What a root holds on this device, whatever a backup would leave out. */
    static final class Usage {
        // Shown while they rise. Only the measuring thread writes them.
        volatile long total;
        /** The part of the total that skipping caches leaves out. */
        volatile long caches;
        /** The folders directly in the root. */
        final Map<String, Long> folders = new HashMap<>();
    }

    void measure(String name, Usage usage) throws IOException {
        Path top = root.resolve(name);
        if (!Files.isDirectory(top, NOFOLLOW_LINKS)) throw new IOException("Missing " + name);
        Files.walkFileTree(top, new Walker(top) {
            private String folder;
            private Path cache;

            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (top.equals(dir.getParent())) {
                    folder = dir.getFileName().toString();
                    usage.folders.put(folder, 0L);
                }
                if (caches.contains(dir)) cache = dir;
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                progress.update(0, 0);
                if (!attrs.isRegularFile()) return FileVisitResult.CONTINUE;
                usage.total += attrs.size();
                if (cache != null) usage.caches += attrs.size();
                if (folder != null) usage.folders.merge(folder, attrs.size(), Long::sum);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                if (dir.equals(cache)) cache = null;
                if (top.equals(dir.getParent())) folder = null;
                return super.postVisitDirectory(dir, error);
            }
        });
    }

    /** Walks a root, leaving out what other processes delete or this app may not read. */
    private abstract class Walker extends SimpleFileVisitor<Path> {
        private final Path top;

        Walker(Path top) {
            this.top = top;
        }

        void failed(Path file, IOException error) {}

        @Override public FileVisitResult visitFileFailed(Path file, IOException error) throws IOException {
            if (file.equals(top)) throw error;
            failed(file, error);
            return FileVisitResult.CONTINUE;
        }

        @Override public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
            return error == null ? FileVisitResult.CONTINUE : visitFileFailed(dir, error);
        }
    }

    private void skip(Path file, IOException error) {
        // A deleted file is not missing from the backup.
        if (!(error instanceof NoSuchFileException)) skipped.add(root.relativize(file).toString());
    }

    long measure(String name) throws IOException {
        Path dir = root.resolve(name);
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) throw new IOException("Missing " + name);
        long[] size = {0};
        Files.walkFileTree(dir, new Walker(dir) {
            @Override public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs) {
                return excluded(path) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (attrs.isRegularFile()) size[0] += attrs.size();
                progress.update(0, 0);
                return FileVisitResult.CONTINUE;
            }
        });
        return size[0];
    }

    void backup(OutputStream destination, boolean zstd) throws IOException {
        removeInterruptedRestores();
        for (String name : scope.roots) total += measure(name);
        if (zstd) {
            try (NativeZstd stream = new NativeZstd(destination)) {
                pack(stream);
                stream.finish();
            }
        } else {
            try (BackupGzip gzip = new BackupGzip(destination, buffer.length)) {
                pack(gzip);
                gzip.complete = true;
            }
        }
    }

    private void pack(OutputStream stream) throws IOException {
        // The caller owns the compressor and decides whether to finalize it.
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new java.io.FilterOutputStream(stream) {
            @Override public void write(byte[] b, int off, int len) throws IOException {
                out.write(b, off, len);
            }
            @Override public void close() {}
        })) {
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
            for (String name : scope.roots) {
                Path top = root.resolve(name);
                Files.walkFileTree(top, new Walker(top) {
                    @Override void failed(Path file, IOException error) {
                        skip(file, error);
                    }

                    @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                        if (!excluded(dir)) return visitFile(dir, attrs);
                        // Programs expect the temporary folder to exist, so keep it empty.
                        if (dir.equals(temp)) visitFile(dir, attrs);
                        return FileVisitResult.SKIP_SUBTREE;
                    }

                    @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                        progress.update(done, total);
                        if (attrs.isOther()) return FileVisitResult.CONTINUE; // e.g. live sockets
                        current = root.relativize(file).toString();
                        TarArchiveEntry entry;
                        InputStream input = null;
                        try {
                            entry = entry(file, attrs);
                            if (attrs.isRegularFile()) input = Files.newInputStream(file, NOFOLLOW_LINKS);
                        } catch (IOException e) {
                            skip(file, e);
                            return FileVisitResult.CONTINUE;
                        }
                        try (InputStream in = input) {
                            tar.putArchiveEntry(entry);
                            if (in != null && !copyExactly(in, tar, attrs.size())) skipped.add(current);
                            tar.closeArchiveEntry();
                        }
                        if (!attrs.isDirectory()) files++;
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
            progress.update(done, total);
            tar.finish();
            stream.flush();
        }
    }

    private TarArchiveEntry entry(Path file, BasicFileAttributes attrs) throws IOException {
        Path relative = root.relativize(file);
        String raw = rawName(relative);
        // Other tar programs ignore the raw header, so give them the unique encoded name.
        String path = raw == null ? relative.toString() : raw;
        TarArchiveEntry entry;
        if (attrs.isSymbolicLink()) {
            entry = new TarArchiveEntry(path, TarConstants.LF_SYMLINK);
            Path target = Files.readSymbolicLink(file);
            String rawTarget = rawName(target);
            entry.setLinkName(target.toString());
            if (rawTarget != null) entry.addPaxHeader(RAW_LINK, (target.isAbsolute() ? "/" : "") + rawTarget);
        } else {
            entry = new TarArchiveEntry(attrs.isDirectory() ? path + "/" : path);
            int mode = 0;
            for (PosixFilePermission bit : Files.getPosixFilePermissions(file, NOFOLLOW_LINKS))
                mode |= 0400 >> bit.ordinal();
            entry.setMode(mode);
            if (attrs.isRegularFile()) entry.setSize(attrs.size());
            String leftOut = file.equals(home) ? leftOut() : null;
            if (leftOut != null) entry.addPaxHeader(LEFT_OUT, leftOut);
        }
        if (raw != null) entry.addPaxHeader(RAW_PATH, raw);
        entry.setModTime(attrs.lastModifiedTime().toMillis());
        return entry;
    }

    /** Returns the percent-encoded name without a leading slash, or null if it is valid UTF-8. */
    private static String rawName(Path path) {
        if (path.toString().indexOf('\uFFFD') < 0) return null;
        return Paths.get("/").resolve(path).toUri().getRawPath().substring(1);
    }

    private static Path fromRawName(String raw) throws IOException {
        try {
            boolean absolute = raw.startsWith("/");
            Path path = Paths.get(URI.create("file:///" + (absolute ? raw.substring(1) : raw)));
            if (path.getNameCount() == 0) throw new IOException("Invalid encoded name");
            return absolute ? path : path.subpath(0, path.getNameCount());
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid encoded name", e);
        }
    }

    /**
     * Writes exactly the size announced in the tar header, although the file may change meanwhile.
     * Returns false if the end could not be read and was filled with zeros.
     */
    private boolean copyExactly(InputStream in, OutputStream out, long size) throws IOException {
        boolean complete = true;
        while (size > 0) {
            int n = (int) Math.min(buffer.length, size);
            if (complete) {
                int read;
                try {
                    read = in.read(buffer, 0, n);
                } catch (IOException e) {
                    read = -1;
                }
                if (read < 0) {
                    complete = false;
                    Arrays.fill(buffer, (byte) 0);
                } else {
                    n = read;
                }
            }
            out.write(buffer, 0, n);
            size -= n;
            done += n;
            progress.update(done, total);
        }
        return complete;
    }

    private void copy(InputStream in, OutputStream out) throws IOException {
        int n;
        while ((n = in.read(buffer)) != -1) {
            out.write(buffer, 0, n);
            done += n;
            progress.update(done, total);
        }
    }

    private static Path checked(Path stage, String name) throws IOException {
        return checked(stage, stage.getFileSystem().getPath(name));
    }

    private static Path checked(Path stage, TarArchiveEntry entry) throws IOException {
        String raw = entry.getExtraPaxHeader(RAW_PATH);
        return raw == null ? checked(stage, entry.getName()) : checked(stage, fromRawName(raw));
    }

    private static Path checked(Path stage, Path path) throws IOException {
        if (path.isAbsolute()) throw new IOException("Absolute archive path");
        for (Path part : path)
            if ("..".equals(part.toString())) throw new IOException("Invalid archive path");
        path = path.normalize();
        if (!path.startsWith("home") && !path.startsWith("usr"))
            throw new IOException("Unexpected archive path: " + path);
        return stage.resolve(path);
    }

    private static void metadata(Path path, TarArchiveEntry entry) throws IOException {
        EnumSet<PosixFilePermission> bits = EnumSet.noneOf(PosixFilePermission.class);
        for (PosixFilePermission bit : PosixFilePermission.values())
            if ((entry.getMode() & (0400 >> bit.ordinal())) != 0) bits.add(bit);
        Files.setLastModifiedTime(path, FileTime.fromMillis(entry.getModTime().getTime()));
        Files.setPosixFilePermissions(path, bits);
    }

    private static InputStream decompress(InputStream source) throws IOException {
        BufferedInputStream in = new BufferedInputStream(source, 65536);
        in.mark(4);
        boolean zstd = in.read() == 0x28 && in.read() == 0xb5 && in.read() == 0x2f && in.read() == 0xfd;
        in.reset();
        return zstd ? new ZstdInputStream(in).setLongMax(27) : new GZIPInputStream(in, 65536);
    }

    private void unpack(InputStream source, Path stage) throws IOException {
        List<TarArchiveEntry> links = new ArrayList<>();
        List<TarArchiveEntry> directories = new ArrayList<>();
        try (InputStream decoded = decompress(source);
             TarArchiveInputStream tar = new TarArchiveInputStream(new BufferedInputStream(decoded, buffer.length))) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextTarEntry()) != null) {
                progress.update(done, 0);
                if (!entry.isCheckSumOK() || entry.isSparse()) throw new IOException("Invalid or sparse entry");
                Path path = checked(stage, entry);
                current = entry.getName();
                if (!scope.includes(stage.relativize(path))) {
                    while (tar.read(buffer) != -1) progress.update(done, 0);
                    continue;
                }
                if (path.equals(stage.resolve("home"))) missing = leftOut(entry);
                if (!entry.isDirectory()) files++;
                Files.createDirectories(path.getParent());
                if (entry.isSymbolicLink() || entry.isLink()) {
                    links.add(entry);
                } else if (entry.isDirectory()) {
                    Files.createDirectories(path);
                    directories.add(entry);
                } else if (entry.isFile() && !entry.isFIFO() && !entry.isCharacterDevice() && !entry.isBlockDevice()) {
                    try (OutputStream out = Files.newOutputStream(path, CREATE_NEW)) {
                        copy(tar, out);
                    }
                    metadata(path, entry);
                } else {
                    throw new IOException("Unsupported archive entry");
                }
            }
            // Read through the frame trailer to verify its checksum before changing live files.
            while (decoded.read(buffer) != -1) progress.update(done, 0);
        }
        // Never write through an archive-provided symlink, even for a hard link target.
        for (TarArchiveEntry link : links) {
            progress.update(done, 0);
            if (!link.isLink()) continue;
            Path target = checked(stage, link.getLinkName());
            if (!Files.isRegularFile(target, NOFOLLOW_LINKS)) throw new IOException("Invalid hard link");
            Path path = checked(stage, link);
            try {
                Files.createLink(path, target);
            } catch (AccessDeniedException denied) {
                // Some Android filesystems prohibit hard links for app UIDs.
                try (InputStream in = Files.newInputStream(target);
                     OutputStream out = Files.newOutputStream(path, CREATE_NEW)) {
                    copy(in, out);
                }
                Files.setPosixFilePermissions(path, Files.getPosixFilePermissions(target));
                Files.setLastModifiedTime(path, Files.getLastModifiedTime(target));
            }
        }
        for (TarArchiveEntry link : links) {
            progress.update(done, 0);
            if (!link.isSymbolicLink()) continue;
            String raw = link.getExtraPaxHeader(RAW_LINK);
            Files.createSymbolicLink(checked(stage, link),
                raw == null ? stage.getFileSystem().getPath(link.getLinkName()) : fromRawName(raw));
        }
        for (int i = directories.size() - 1; i >= 0; i--) {
            progress.update(done, 0);
            TarArchiveEntry dir = directories.get(i);
            metadata(checked(stage, dir), dir);
        }
        for (String name : scope.roots)
            if (!Files.isDirectory(stage.resolve(name), NOFOLLOW_LINKS)) throw new IOException("Missing " + name);
        if (scope != Scope.HOME && !Files.isDirectory(stage.resolve("usr/bin"), NOFOLLOW_LINKS)) throw new IOException("Missing usr/bin");
    }

    Path restore(InputStream source, Runnable beforeSwap) throws IOException {
        removeInterruptedRestores();
        Path stage = Files.createTempDirectory(root, ".restore-");
        try {
            unpack(source, stage);
            progress.update(done, 0);
            beforeSwap.run();
            Path previous = Files.createTempDirectory(root, "previous-");
            List<Path> moved = new ArrayList<>();
            try {
                for (String name : scope.roots) {
                    Path live = root.resolve(name);
                    Files.move(live, previous.resolve(name));
                    moved.add(live);
                    Files.move(stage.resolve(name), live);
                }
            } catch (IOException failure) {
                for (int i = moved.size() - 1; i >= 0; i--) {
                    Path live = moved.get(i);
                    try {
                        if (Files.exists(live, NOFOLLOW_LINKS)) Files.move(live, stage.resolve(live.getFileName()));
                        Files.move(previous.resolve(live.getFileName()), live);
                    } catch (IOException rollback) {
                        failure.addSuppressed(rollback);
                    }
                }
                throw new IOException(failure.getMessage() + " (" + previous + ")", failure);
            }
            return previous;
        } finally {
            // Leftovers are retried by the next job. They must not hide the result of this one.
            deleteQuietly(stage);
        }
    }

    /** Deletes stages left behind when the process died. Only one job runs at a time. */
    private void removeInterruptedRestores() throws IOException {
        List<Path> stages = new ArrayList<>();
        try (DirectoryStream<Path> found = Files.newDirectoryStream(root, ".restore-*")) {
            for (Path path : found)
                if (path.getFileName().toString().matches("\\.restore-\\d+")) stages.add(path);
        }
        for (Path stage : stages) deleteQuietly(stage);
    }

    /**
     * Lists the folders that earlier restores replaced. Returns nothing while home or usr is missing,
     * as a restore that could not be undone leaves the only copy there.
     */
    static List<Path> previousCopies(Path root) throws IOException {
        List<Path> copies = new ArrayList<>();
        for (String name : Scope.BOTH.roots)
            if (!Files.isDirectory(root.resolve(name), NOFOLLOW_LINKS)) return copies;
        try (DirectoryStream<Path> found = Files.newDirectoryStream(root, "previous-*")) {
            for (Path path : found)
                if (path.getFileName().toString().matches("previous-\\d+") && Files.isDirectory(path, NOFOLLOW_LINKS))
                    copies.add(path);
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
        return copies;
    }

    /** Returns whether everything was deleted. */
    static boolean delete(List<Path> paths) {
        boolean deleted = true;
        for (Path path : paths) {
            deleteQuietly(path);
            deleted &= !Files.exists(path, NOFOLLOW_LINKS);
        }
        return deleted;
    }

    private static void deleteQuietly(Path path) {
        try {
            if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
                // Archived modes may forbid listing the folder or removing its files.
                Files.setPosixFilePermissions(path, EnumSet.of(PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
                List<Path> children = new ArrayList<>();
                try (DirectoryStream<Path> found = Files.newDirectoryStream(path)) {
                    for (Path child : found) children.add(child);
                }
                for (Path child : children) deleteQuietly(child);
            }
            Files.delete(path);
        } catch (IOException | DirectoryIteratorException ignored) {
            // Keep deleting the other files.
        }
    }
}
