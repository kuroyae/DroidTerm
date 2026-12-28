package com.termux.app;

import android.content.Context;
import android.os.Process;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import com.termux.terminal.TerminalSession;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Stop jobs for one closed tab or all jobs on explicit notification exit. */
final class ExitCleanup {
    private static final String TAG = "ExitCleanup";

    static void start(Context context, TerminalSession tab) {
        Context app = context.getApplicationContext();
        // Capture before starting the worker so a delayed su prompt cannot affect new sessions.
        long cutoff = SystemClock.elapsedRealtime() * Os.sysconf(OsConstants._SC_CLK_TCK) / 1000;
        String command = "/system/bin/sh -s " + app.getPackageName() + " " + Process.myUid() + " " + Process.myPid() + " " + cutoff;
        String scope = tab == null ? "all" : tab.getPid() + " " + tab.mHandle;
        String scopedCommand = command + " " + scope;
        new Thread(() -> {
            try {
                run(app, "/system/bin/sh", "-c", scopedCommand);
                for (String path : new String[]{"/system/bin/su", "/system/xbin/su", "/sbin/su", "/debug_ramdisk/su"}) {
                    if (new File(path).canExecute()) {
                        run(app, path, "-c", scopedCommand);
                        break;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                Log.w(TAG, "Could not finish terminal process cleanup", e);
            }
        }, "ExitCleanup").start();
    }

    private static void run(Context app, String... command) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().clear();
        builder.environment().put("PATH", "/system/bin");
        java.lang.Process child = builder.start();
        byte[] buffer = new byte[4096];
        try (InputStream script = app.getAssets().open("stop-processes.sh");
             OutputStream stdin = child.getOutputStream()) {
            int count;
            while ((count = script.read(buffer)) != -1) stdin.write(buffer, 0, count);
        }
        try (InputStream output = child.getInputStream()) {
            while (output.read(buffer) != -1) {
                // Processes can disappear during the scan.
            }
        }
        if (child.waitFor() != 0) Log.w(TAG, "Process cleanup unavailable via " + command[0]);
    }
}
