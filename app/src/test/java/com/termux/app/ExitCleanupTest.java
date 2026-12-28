package com.termux.app;

import com.termux.shared.shell.command.ExecutionCommand;
import com.termux.shared.shell.command.runner.app.AppShell;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Constructor;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = android.app.Application.class)
public class ExitCleanupTest {
    @Test public void failedCommandStillStopsItsRunningProcess() throws Exception {
        ExecutionCommand command = new ExecutionCommand();
        command.setState(ExecutionCommand.ExecutionState.EXECUTING);
        Constructor<AppShell> constructor = AppShell.class.getDeclaredConstructor(
            Process.class, ExecutionCommand.class, AppShell.AppShellClient.class);
        constructor.setAccessible(true);
        Process process = new ProcessBuilder("sleep", "15").start();
        try {
            AppShell shell = constructor.newInstance(process, command, null);
            shell.killIfExecuting(RuntimeEnvironment.getApplication(), false);
            assertTrue(process.waitFor(2, TimeUnit.SECONDS));
        } finally {
            process.destroyForcibly();
        }
    }
}
