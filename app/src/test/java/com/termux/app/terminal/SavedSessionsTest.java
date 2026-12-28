package com.termux.app.terminal;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class SavedSessionsTest {
    @Test public void tabsSurviveSavingInOrder() {
        SavedSessions.Entry build = new SavedSessions.Entry();
        build.id = "a-1";
        build.program = "vim 'a b'";
        build.name = "build \"x\"\n";
        build.directory = "/data/dự án";
        build.pinned = true;
        SavedSessions.Entry plain = new SavedSessions.Entry();
        plain.failsafe = plain.current = true;

        List<SavedSessions.Entry> read = SavedSessions.decode(SavedSessions.encode(Arrays.asList(build, plain)));
        assertEquals(2, read.size());
        assertEquals(build.id, read.get(0).id);
        assertEquals(build.program, read.get(0).program);
        assertNull(read.get(1).program);
        assertEquals(build.name, read.get(0).name);
        assertEquals(build.directory, read.get(0).directory);
        assertTrue(read.get(0).pinned);
        assertFalse(read.get(0).failsafe || read.get(0).current);
        assertNull(read.get(1).name);
        assertNull(read.get(1).directory);
        assertTrue(read.get(1).failsafe && read.get(1).current);
        assertFalse(read.get(1).pinned);
    }

    @Test public void missingOrBrokenDataRestoresNothing() {
        assertTrue(SavedSessions.decode(null).isEmpty());
        assertTrue(SavedSessions.decode("").isEmpty());
        assertTrue(SavedSessions.decode("{oops").isEmpty());
        assertTrue(SavedSessions.decode(SavedSessions.encode(Collections.emptyList())).isEmpty());
    }

    @Test public void writingAgainReplacesTheScreen() {
        File directory = new File(RuntimeEnvironment.getApplication().getCacheDir(), "sessions");
        assertEquals("", SavedSessions.read(directory, "a"));
        SavedSessions.write(directory, "a", "a much longer first screen");
        SavedSessions.write(directory, "a", "── ngắn ──");
        assertEquals("── ngắn ──", SavedSessions.read(directory, "a"));
        assertEquals(1, directory.list().length);
    }
}
