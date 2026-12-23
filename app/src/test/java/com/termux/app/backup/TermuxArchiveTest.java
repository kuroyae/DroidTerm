package com.termux.app.backup;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.concurrent.CancellationException;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public class TermuxArchiveTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private Path root;
    private Path shell;
    private long processed;

    @Before public void setup() throws Exception {
        root = temp.getRoot().toPath();
        Files.createDirectories(root.resolve("home"));
        Files.createDirectories(root.resolve("usr/bin"));
        shell = Files.write(root.resolve("usr/bin/sh"), new byte[]{1, 2, 3});
        assertTrue(shell.toFile().setExecutable(true));
    }

    private TermuxArchive archive() {
        return new TermuxArchive(root, (bytes, total) -> processed = bytes);
    }

    private byte[] backup() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        archive().backup(output);
        return output.toByteArray();
    }

    @Test public void multiBlockBackupPreservesBytesAndReportsWriteFailure() throws Exception {
        byte[] data = new byte[1024 * 1024 + 37];
        new java.util.Random(42).nextBytes(data);
        Files.write(shell, data);
        byte[] packed = backup();
        archive().restore(new ByteArrayInputStream(packed), () -> {});
        assertArrayEquals(data, Files.readAllBytes(shell));
        assertThrows(IOException.class, () -> archive().backup(new java.io.OutputStream() {
            @Override public void write(int value) throws IOException {
                throw new IOException("Storage full");
            }
        }));
    }

    @Test public void nativeZstdRoundTripAcrossMultipleBuffers() throws Exception {
        assumeHostZstd();
        byte[] data = new byte[5 * 1024 * 1024 + 17];
        new java.util.Random(12).nextBytes(data);
        Files.write(shell, data);
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        archive().backup(packed, true);
        Files.delete(shell);
        archive().restore(new ByteArrayInputStream(packed.toByteArray()), () -> {});
        assertArrayEquals(data, Files.readAllBytes(shell));
    }

    @Test public void zstdSelectiveRestoreSkipsCacheAndChecksTrailer() throws Exception {
        assumeHostZstd();
        Path doc = Files.write(root.resolve("home/document"), new byte[]{1});
        Files.createDirectory(root.resolve("home/.cache"));
        Files.write(root.resolve("home/.cache/ignored"), new byte[]{2});
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new TermuxArchive(root, (b, t) -> {}, TermuxArchive.Scope.BOTH, true).backup(out, true);
        byte[] data = out.toByteArray();
        Files.write(shell, new byte[]{9});
        Files.delete(doc);
        new TermuxArchive(root, (b, t) -> {}, TermuxArchive.Scope.HOME, false)
            .restore(new ByteArrayInputStream(data), () -> {});
        assertTrue(Files.exists(doc));
        assertFalse(Files.exists(root.resolve("home/.cache")));
        assertArrayEquals(new byte[]{9}, Files.readAllBytes(shell));
        data[data.length - 1] ^= 1;
        assertThrows(IOException.class, () -> archive().restore(new ByteArrayInputStream(data), () -> fail()));
    }

    @Test public void skippingCachesKeepsAnEmptyTemporaryFolder() throws Exception {
        Files.createDirectories(root.resolve("usr/tmp/build"));
        Files.write(root.resolve("usr/tmp/build/object"), new byte[1000]);
        Path nested = Files.createDirectories(root.resolve("home/project/tmp"));
        Files.write(nested.resolve("file"), new byte[]{1});
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new TermuxArchive(root, (bytes, total) -> {
            processed = bytes;
            assertTrue(total == 0 || total == 4);
        }, TermuxArchive.Scope.BOTH, true).backup(out);
        assertEquals(4, processed);
        archive().restore(new ByteArrayInputStream(out.toByteArray()), () -> {});
        assertTrue(Files.isDirectory(root.resolve("usr/tmp")));
        assertFalse(Files.exists(root.resolve("usr/tmp/build")));
        assertTrue(Files.exists(nested.resolve("file")));
    }

    @Test public void foldersLeftOutOfHomeAreNamedInTheBackup() throws Exception {
        for (String dir : new String[]{"home/kernel", "home/nhạc của tôi", "home/keep/kernel", "usr/kernel", "home/.cache"})
            Files.write(Files.createDirectories(root.resolve(dir)).resolve("file"), new byte[100]);
        Files.write(root.resolve("home/notes"), new byte[]{1}); // A file is never left out.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new TermuxArchive(root, (bytes, total) -> {
            processed = bytes;
            assertTrue(total == 0 || total == 204);
        }, TermuxArchive.Scope.BOTH, true, new HashSet<>(Arrays.asList("kernel", "nhạc của tôi", "notes", "deleted", ".cache")))
            .backup(out);
        assertEquals(204, processed);
        byte[] data = out.toByteArray();
        assertEquals(Arrays.asList("kernel", "nhạc của tôi"), TermuxArchive.leftOut(new ByteArrayInputStream(data)));

        TermuxArchive reader = archive();
        Path old = reader.restore(new ByteArrayInputStream(data), () -> {});
        assertEquals(Arrays.asList("kernel", "nhạc của tôi"), reader.missing);
        assertFalse(Files.exists(root.resolve("home/kernel")));
        assertTrue(Files.exists(old.resolve("home/kernel/file")));
        for (String file : new String[]{"home/notes", "home/keep/kernel/file", "usr/kernel/file"})
            assertTrue(file, Files.exists(root.resolve(file)));
        assertTrue(TermuxArchive.leftOut(new ByteArrayInputStream(backup())).isEmpty());
    }

    @Test public void usageCountsFoldersAndCachesWhateverIsLeftOut() throws Exception {
        Files.write(Files.createDirectories(root.resolve("home/project/src")).resolve("file"), new byte[100]);
        Files.write(Files.createDirectories(root.resolve("home/.cache/pip")).resolve("file"), new byte[20]);
        Files.write(root.resolve("home/.bashrc"), new byte[3]);
        Files.createDirectory(root.resolve("home/empty"));
        Files.createSymbolicLink(root.resolve("home/link"), root.resolve("home/project"));
        TermuxArchive.Usage home = new TermuxArchive.Usage();
        new TermuxArchive(root, (b, t) -> {}, TermuxArchive.Scope.BOTH, true,
            Collections.singleton("project")).measure("home", home);
        assertEquals(123, home.total);
        assertEquals(20, home.caches);
        assertEquals(new HashSet<>(Arrays.asList("project", ".cache", "empty")), home.folders.keySet());
        assertEquals(100, (long) home.folders.get("project"));
    }

    @Test public void homeOnlyArchiveCannotReplaceBothFolders() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new TermuxArchive(root, (b, t) -> {}, TermuxArchive.Scope.HOME, false).backup(out, false);
        assertThrows(IOException.class, () -> archive().restore(new ByteArrayInputStream(out.toByteArray()), () -> fail()));
        assertTrue(Files.exists(shell));
    }

    @Test public void cancelledZstdBackupNeverProducesCompleteFrame() throws Exception {
        assumeHostZstd();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TermuxArchive writer = new TermuxArchive(root, (bytes, total) -> {
            if (bytes > 0) throw new CancellationException();
        });
        assertThrows(CancellationException.class, () -> writer.backup(out, true));
        assertThrows(IOException.class, () -> archive().restore(new ByteArrayInputStream(out.toByteArray()), () -> fail()));
    }

    @Test public void roundTripPreservesExecutableLinksAndOldCopy() throws Exception {
        Path link = root.resolve("home/link");
        Files.createSymbolicLink(link, Paths.get("../usr/bin/sh"));
        byte[] data = backup();
        assertEquals(3, processed);
        Files.write(shell, new byte[]{4});
        Path old = archive().restore(new ByteArrayInputStream(data), () -> {});
        assertArrayEquals(new byte[]{4}, Files.readAllBytes(old.resolve("usr/bin/sh")));
        assertTrue(Files.isSymbolicLink(link));
        assertTrue(Files.isExecutable(shell));
        assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(link));
    }

    @Test public void damagedGzipAndCancellationLeaveLiveFilesAlone() throws Exception {
        byte[] data = backup();
        Files.write(shell, new byte[]{5});
        assertThrows(CancellationException.class, () -> archive().restore(
            new ByteArrayInputStream(data), () -> { throw new CancellationException(); }));
        byte[] truncated = Arrays.copyOf(data, data.length - 4);
        assertThrows(IOException.class, () -> archive().restore(new ByteArrayInputStream(truncated), () -> fail()));
        data[data.length - 8] ^= 1;
        assertThrows(IOException.class, () -> archive().restore(new ByteArrayInputStream(data), () -> fail()));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(shell));
    }

    @Test public void cancelledBackupCannotBeRestored() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TermuxArchive writer = new TermuxArchive(root, (bytes, total) -> {
            if (total > 0 && bytes == total) throw new CancellationException();
        });
        assertThrows(CancellationException.class, () -> writer.backup(out));
        assertThrows(IOException.class, () -> archive().restore(new ByteArrayInputStream(out.toByteArray()), () -> fail()));
    }

    @Test public void rollsBackHomeIfSecondMoveFails() throws Exception {
        byte[] data = backup();
        Path live = Files.write(root.resolve("home/new"), new byte[]{6});
        Files.move(root.resolve("usr"), root.resolve("missing"));
        assertThrows(IOException.class, () -> archive().restore(new ByteArrayInputStream(data), () -> {}));
        assertArrayEquals(new byte[]{6}, Files.readAllBytes(live));
    }

    @Test public void rejectsTraversalSymlinkWritesAndMissingRoots() throws Exception {
        for (String name : new String[]{"./home/../../escaped", "./home/link/escaped", "./home/only"}) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new GZIPOutputStream(output))) {
                TarArchiveEntry link = new TarArchiveEntry("./home/link", TarConstants.LF_SYMLINK);
                link.setLinkName(root.toString());
                tar.putArchiveEntry(link);
                tar.closeArchiveEntry();
                tar.putArchiveEntry(new TarArchiveEntry(name));
                tar.closeArchiveEntry();
            }
            assertThrows(IOException.class, () -> archive().restore(
                new ByteArrayInputStream(output.toByteArray()), () -> fail()));
            assertFalse(Files.exists(root.resolve("escaped")));
            assertTrue(Files.isExecutable(shell));
        }
    }

    // The host build of the encoder in app/build.gradle only supports Linux.
    private static void assumeHostZstd() {
        assumeTrue("Linux".equals(System.getProperty("os.name")));
    }

    private static byte[] random(int size) {
        byte[] data = new byte[size];
        new java.util.Random(size).nextBytes(data);
        return data;
    }

    private static void mode(Path path, String mode) throws IOException {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
    }

    private int stages() throws IOException {
        int count = 0;
        try (DirectoryStream<Path> found = Files.newDirectoryStream(root, ".restore-*")) {
            for (Path ignored : found) count++;
        }
        return count;
    }

    @Test public void fileGrowingDuringBackupIsStoredAtItsOriginalSize() throws Exception {
        byte[] data = random(200000);
        Path log = Files.write(root.resolve("home/log"), data);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new TermuxArchive(root, (bytes, total) -> {
            if (bytes > 0) Files.write(log, new byte[1000], StandardOpenOption.APPEND);
        }).backup(out);
        assertTrue(Files.size(log) > data.length);
        archive().restore(new ByteArrayInputStream(out.toByteArray()), () -> {});
        assertArrayEquals(data, Files.readAllBytes(log));
    }

    @Test public void fileShrinkingDuringBackupIsPaddedAndReported() throws Exception {
        byte[] data = random(200000);
        Path log = Files.write(root.resolve("home/log"), data);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TermuxArchive writer = new TermuxArchive(root, (bytes, total) -> {
            if (bytes > 0 && Files.size(log) == data.length) Files.write(log, Arrays.copyOf(data, 70000));
        });
        writer.backup(out);
        assertEquals(Collections.singletonList("home/log"), writer.skipped);
        archive().restore(new ByteArrayInputStream(out.toByteArray()), () -> {});
        byte[] restored = Files.readAllBytes(log);
        assertEquals(data.length, restored.length);
        assertArrayEquals(Arrays.copyOf(data, 65536), Arrays.copyOf(restored, 65536));
    }

    @Test public void unreadableEntriesAreSkippedAndReported() throws Exception {
        Path file = Files.write(root.resolve("home/secret"), new byte[]{1});
        Path dir = Files.createDirectory(root.resolve("home/locked"));
        Path good = Files.write(root.resolve("home/good"), new byte[]{2});
        mode(file, "---------");
        mode(dir, "---------");
        assumeTrue(!Files.isReadable(file)); // root can read everything
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            TermuxArchive writer = archive();
            writer.backup(out);
            Collections.sort(writer.skipped);
            assertEquals(Arrays.asList("home/locked", "home/secret"), writer.skipped);
            Path old = archive().restore(new ByteArrayInputStream(out.toByteArray()), () -> {});
            file = old.resolve("home/secret");
            dir = old.resolve("home/locked");
            assertArrayEquals(new byte[]{2}, Files.readAllBytes(good));
            assertFalse(Files.exists(root.resolve("home/secret")));
        } finally {
            mode(file, "rw-------");
            mode(dir, "rwx------");
        }
    }

    @Test public void unreadableRootFailsTheBackup() throws Exception {
        Path home = root.resolve("home");
        mode(home, "---------");
        assumeTrue(!Files.isReadable(home));
        try {
            assertThrows(IOException.class, this::backup);
        } finally {
            mode(home, "rwx------");
        }
    }

    @Test public void filesDeletedDuringBackupAreIgnored() throws Exception {
        for (int i = 0; i < 4; i++) Files.write(root.resolve("home/tmp" + i), random(1000));
        TermuxArchive[] writer = new TermuxArchive[1];
        writer[0] = new TermuxArchive(root, (bytes, total) -> {
            if (bytes == 0) return;
            for (int i = 0; i < 4; i++)
                if (!writer[0].current.equals("home/tmp" + i)) Files.deleteIfExists(root.resolve("home/tmp" + i));
        });
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writer[0].backup(out);
        assertTrue(writer[0].skipped.isEmpty());
        archive().restore(new ByteArrayInputStream(out.toByteArray()), () -> {});
        assertTrue(Files.exists(shell));
    }

    @Test public void namesThatAreNotUtf8SurviveRoundTrip() throws Exception {
        String base = root.toUri().getRawPath() + "home/";
        Path first = Paths.get(URI.create("file://" + base + "%A4%A2.txt"));
        Path second = Paths.get(URI.create("file://" + base + "%A4%A4.txt"));
        Path nested = Paths.get(URI.create("file://" + base + "%FF%20dir/file"));
        Path link = root.resolve("home/link");
        Files.write(first, new byte[]{1});
        Files.write(second, new byte[]{2});
        Files.createDirectory(nested.getParent());
        Files.write(nested, new byte[]{3});
        Files.createSymbolicLink(link, second.getFileName());
        byte[] data = backup();
        archive().restore(new ByteArrayInputStream(data), () -> {});
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(first));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(second));
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(nested));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(link));
    }

    @Test public void encodedNamesCannotEscapeTheStage() throws Exception {
        for (String name : new String[]{"home/%2e%2e/%2e%2e/escaped", "/escaped", "home/%00", "home/%zz"}) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new GZIPOutputStream(output))) {
                for (String dir : new String[]{"home/", "usr/", "usr/bin/"}) {
                    tar.putArchiveEntry(new TarArchiveEntry(dir));
                    tar.closeArchiveEntry();
                }
                TarArchiveEntry entry = new TarArchiveEntry("home/plain");
                entry.addPaxHeader("DROIDTERM.path", name);
                tar.putArchiveEntry(entry);
                tar.closeArchiveEntry();
            }
            assertThrows(name, IOException.class, () -> archive().restore(
                new ByteArrayInputStream(output.toByteArray()), () -> fail()));
        }
    }

    @Test public void failedRestoreRemovesReadOnlyFoldersAndKeepsTheCause() throws Exception {
        Path dir = Files.createDirectories(root.resolve("home/go/pkg"));
        Files.write(dir.resolve("module"), new byte[]{1});
        mode(dir, "r-xr-xr-x");
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            new TermuxArchive(root, (b, t) -> {}, TermuxArchive.Scope.HOME, false).backup(out);
            IOException error = assertThrows(IOException.class, () -> archive().restore(
                new ByteArrayInputStream(out.toByteArray()), () -> fail()));
            assertEquals("Missing usr", error.getMessage());
            assertEquals(0, stages());
        } finally {
            mode(dir, "rwx------");
        }
    }

    private void interruptedRestore() throws IOException {
        Path dir = Files.createDirectories(root.resolve(".restore-123456/home/locked"));
        Files.write(dir.resolve("file"), new byte[]{1});
        mode(dir, "---------");
    }

    @Test public void nextBackupRemovesInterruptedRestore() throws Exception {
        interruptedRestore();
        Path other = Files.createDirectory(root.resolve(".restore-notes"));
        backup();
        assertFalse(Files.exists(root.resolve(".restore-123456")));
        assertTrue(Files.exists(other));
    }

    @Test public void deletingPreviousCopiesLeavesOtherFilesAlone() throws Exception {
        Path live = Files.write(root.resolve("home/document"), new byte[]{1});
        Path old = archive().restore(new ByteArrayInputStream(backup()), () -> {});
        Path locked = Files.createDirectory(old.resolve("home/locked"));
        Files.write(locked.resolve("file"), new byte[]{2});
        mode(locked, "r-xr-xr-x");
        Files.createSymbolicLink(old.resolve("home/live"), root.resolve("home"));
        Path other = Files.createDirectory(root.resolve("previous-notes"));
        assertEquals(Collections.singletonList(old), TermuxArchive.previousCopies(root));
        assertTrue(TermuxArchive.delete(TermuxArchive.previousCopies(root)));
        assertFalse(Files.exists(old));
        assertTrue(Files.exists(other));
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(live));
        assertTrue(TermuxArchive.previousCopies(root).isEmpty());
    }

    @Test public void previousCopiesAreNotOfferedWhileALiveFolderIsMissing() throws Exception {
        Files.createDirectories(root.resolve("previous-12/usr"));
        assertEquals(1, TermuxArchive.previousCopies(root).size());
        Files.move(root.resolve("usr"), root.resolve("moved"));
        assertTrue(TermuxArchive.previousCopies(root).isEmpty());
    }

    @Test public void nextRestoreRemovesInterruptedRestore() throws Exception {
        byte[] data = backup();
        interruptedRestore();
        archive().restore(new ByteArrayInputStream(data), () -> {});
        assertEquals(0, stages());
    }
}
