package com.termux.app.terminal;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class RunningProgramTest {
    private static final String ID = "791708db-88ce-43d5-8e7f-f36c10eab5cb";

    private static String command(String... arguments) {
        return RunningProgram.command(Arrays.asList(arguments), ID);
    }

    @Test public void claudeReturnsToItsConversationWithoutRepeatingThePrompt() {
        assertEquals("claude --resume " + ID, command("claude", "-r"));
        assertEquals("claude --resume " + ID, command("/usr/bin/claude", "--resume", "other", "delete everything"));
        assertEquals("claude --resume " + ID + " --model opus --dangerously-skip-permissions '--effort=high'",
            command("claude", "-c", "--model", "opus", "--dangerously-skip-permissions", "--effort=high", "hi"));
        assertNull(command("claude", "-p", "hi"));
        assertNull(RunningProgram.command(Arrays.asList("claude"), null));
        assertNull(RunningProgram.command(Arrays.asList("claude"), "$(reboot)"));
    }

    @Test public void onlyHarmlessProgramsStartAgain() {
        assertEquals("vim notes.txt 'my file;x'", command("vim", "notes.txt", "my file;x"));
        assertEquals("htop", command("htop"));
        assertEquals("ssh me@host", command("ssh", "me@host"));
        assertNull(command("ssh", "me@host", "reboot"));
        assertNull(command("vim", "-c", "!make"));
        assertNull(command("vim", "it's"));
        assertNull(command("vim", "a\nb"));
        assertNull(command("rm", "x"));
        assertNull(command("python", "deploy.py"));
    }

    @Test public void foregroundProgramIsFoundBehindOddNames() {
        assertEquals(13718, RunningProgram.foreground("13284 (fi) sh) S 13221 13284 13284 34817 13718 4194560 1"));
    }
}
