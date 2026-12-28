package com.termux.app.terminal;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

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
        build.name = "build \"x\"\n";
        build.directory = "/data/dự án";
        build.pinned = true;
        SavedSessions.Entry plain = new SavedSessions.Entry();
        plain.failsafe = plain.current = true;

        List<SavedSessions.Entry> read = SavedSessions.decode(SavedSessions.encode(Arrays.asList(build, plain)));
        assertEquals(2, read.size());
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
}
