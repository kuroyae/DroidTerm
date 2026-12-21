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
import java.nio.file.AccessDeniedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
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

    private final Scope scope;
    private final boolean skipCache;
    volatile long files;
    volatile String current = "";
    private final Path root;
    private final Progress progress;
    private final byte[] buffer = new byte[65536];
    private long total;
    private long done;

    TermuxArchive(Path root, Progress progress) {
        this(root, progress, Scope.BOTH, false);
    }

    TermuxArchive(Path root, Progress progress, Scope scope, boolean skipCache) {
        this.scope = scope;
        this.skipCache = skipCache;
        this.root = root;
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
        return skipCache && (dir.equals(root.resolve("home/.cache"))
            || dir.equals(root.resolve("usr/var/cache/apt/archives")));
    }

    long measure(String name) throws IOException {
        Path dir = root.resolve(name);
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) throw new IOException("Missing " + name);
        long[] size = {0};
        Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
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
                Files.walkFileTree(root.resolve(name), new SimpleFileVisitor<Path>() {
                    @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                        return excluded(dir) ? FileVisitResult.SKIP_SUBTREE : visitFile(dir, attrs);
                    }

                    @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                        progress.update(done, total);
                        if (attrs.isOther()) return FileVisitResult.CONTINUE; // e.g. live sockets
                        String path = root.relativize(file).toString();
                        current = path;
                        if (!attrs.isDirectory()) files++;
                        TarArchiveEntry entry;
                        if (attrs.isSymbolicLink()) {
                            entry = new TarArchiveEntry(path, TarConstants.LF_SYMLINK);
                            entry.setLinkName(Files.readSymbolicLink(file).toString());
                        } else {
                            entry = new TarArchiveEntry(attrs.isDirectory() ? path + "/" : path);
                            int mode = 0;
                            for (PosixFilePermission bit : Files.getPosixFilePermissions(file, NOFOLLOW_LINKS))
                                mode |= 0400 >> bit.ordinal();
                            entry.setMode(mode);
                            if (attrs.isRegularFile()) entry.setSize(attrs.size());
                        }
                        entry.setModTime(attrs.lastModifiedTime().toMillis());
                        tar.putArchiveEntry(entry);
                        if (attrs.isRegularFile()) {
                            try (InputStream input = Files.newInputStream(file, NOFOLLOW_LINKS)) {
                                copy(input, tar);
                            }
                        }
                        tar.closeArchiveEntry();
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
            progress.update(done, total);
            tar.finish();
            stream.flush();
        }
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
        Path path = stage.getFileSystem().getPath(name);
        if (path.isAbsolute()) throw new IOException("Absolute archive path");
        for (Path part : path)
            if ("..".equals(part.toString())) throw new IOException("Invalid archive path");
        path = path.normalize();
        if (!path.startsWith("home") && !path.startsWith("usr"))
            throw new IOException("Unexpected archive path: " + name);
        return stage.resolve(path);
    }

    private static void metadata(Path path, TarArchiveEntry entry) throws IOException {
        EnumSet<PosixFilePermission> bits = EnumSet.noneOf(PosixFilePermission.class);
        for (PosixFilePermission bit : PosixFilePermission.values())
            if ((entry.getMode() & (0400 >> bit.ordinal())) != 0) bits.add(bit);
        Files.setLastModifiedTime(path, FileTime.fromMillis(entry.getModTime().getTime()));
        Files.setPosixFilePermissions(path, bits);
    }

    private InputStream decompress(InputStream source) throws IOException {
        BufferedInputStream in = new BufferedInputStream(source, buffer.length);
        in.mark(4);
        boolean zstd = in.read() == 0x28 && in.read() == 0xb5 && in.read() == 0x2f && in.read() == 0xfd;
        in.reset();
        return zstd ? new ZstdInputStream(in).setLongMax(27) : new GZIPInputStream(in, buffer.length);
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
                Path path = checked(stage, entry.getName());
                current = entry.getName();
                if (!scope.includes(stage.relativize(path))) {
                    while (tar.read(buffer) != -1) progress.update(done, 0);
                    continue;
                }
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
            Path path = checked(stage, link.getName());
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
            if (link.isSymbolicLink())
                Files.createSymbolicLink(checked(stage, link.getName()), stage.getFileSystem().getPath(link.getLinkName()));
        }
        for (int i = directories.size() - 1; i >= 0; i--) {
            progress.update(done, 0);
            TarArchiveEntry dir = directories.get(i);
            metadata(checked(stage, dir.getName()), dir);
        }
        for (String name : scope.roots)
            if (!Files.isDirectory(stage.resolve(name), NOFOLLOW_LINKS)) throw new IOException("Missing " + name);
        if (scope != Scope.HOME && !Files.isDirectory(stage.resolve("usr/bin"), NOFOLLOW_LINKS)) throw new IOException("Missing usr/bin");
    }

    Path restore(InputStream source, Runnable beforeSwap) throws IOException {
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
            Files.walkFileTree(stage, new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                    if (error != null) throw error;
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        }
    }
}
