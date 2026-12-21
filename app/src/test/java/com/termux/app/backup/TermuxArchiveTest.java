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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.concurrent.CancellationException;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.*;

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

    @Test public void homeOnlyArchiveCannotReplaceBothFolders() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new TermuxArchive(root, (b, t) -> {}, TermuxArchive.Scope.HOME, false).backup(out, false);
        assertThrows(IOException.class, () -> archive().restore(new ByteArrayInputStream(out.toByteArray()), () -> fail()));
        assertTrue(Files.exists(shell));
    }

    @Test public void cancelledZstdBackupNeverProducesCompleteFrame() throws Exception {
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
}
