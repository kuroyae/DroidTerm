package com.termux.app.terminal;

import com.termux.shared.termux.TermuxConstants;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Finds out how to get back to the program that has taken over a terminal. */
final class RunningProgram {
    /** Starting these again only shows something. Anything else might repeat work or do damage. */
    private static final Set<String> SAFE = new HashSet<>(Arrays.asList("vi", "vim", "nvim", "nano", "micro", "hx",
        "less", "man", "top", "htop", "btop", "ssh"));
    private static final Set<String> CLAUDE_FLAGS = new HashSet<>(Arrays.asList("--dangerously-skip-permissions",
        "--allow-dangerously-skip-permissions", "--verbose", "--ide", "--chrome"));
    private static final Set<String> CLAUDE_OPTIONS = new HashSet<>(Arrays.asList("--model", "--permission-mode",
        "--effort", "--agent", "--settings"));

    private RunningProgram() {}

    /** @return A command line for the shell, or null if it is idle or runs something else. */
    static String find(int shell) {
        if (shell < 1) return null;
        try {
            int program = foreground(read("/proc/" + shell + "/stat"));
            if (program < 1 || program == shell) return null;
            List<String> arguments = Arrays.asList(read("/proc/" + program + "/cmdline").split("\0"));
            return command(arguments, name(arguments).equals("claude") ? claudeSession(program) : null);
        } catch (IOException e) {
            // It ended in the meantime.
            return null;
        }
    }

    static boolean isShellIdle(int shell) {
        try {
            return shell > 0 && foreground(read("/proc/" + shell + "/stat")) == shell;
        } catch (IOException e) {
            return false;
        }
    }

    /** The process group in the foreground of the terminal. The name before it may contain anything. */
    static int foreground(String stat) {
        String[] fields = stat.substring(stat.lastIndexOf(')') + 1).trim().split(" ");
        return fields.length > 5 ? Integer.parseInt(fields[5]) : -1;
    }

    /** Claude Code notes the conversation of each running process here. */
    private static String claudeSession(int process) throws IOException {
        try {
            return new JSONObject(read(TermuxConstants.TERMUX_HOME_DIR_PATH + "/.claude/sessions/" + process + ".json"))
                .optString("sessionId", null);
        } catch (JSONException e) {
            return null;
        }
    }

    static String command(List<String> arguments, String claudeSession) {
        String name = name(arguments);
        List<String> command = new ArrayList<>();
        command.add(name);
        List<String> rest = arguments.subList(1, arguments.size());
        if (name.equals("claude")) {
            if (claudeSession == null || !claudeSession.matches("[0-9a-fA-F-]{36}")) return null;
            command.add("--resume");
            command.add(claudeSession);
            // Leave out everything else, as sending the first prompt again would repeat its work.
            for (int i = 0; i < rest.size(); i++) {
                String argument = rest.get(i);
                if (argument.equals("-p") || argument.equals("--print")) return null;
                if (CLAUDE_FLAGS.contains(argument) || CLAUDE_OPTIONS.contains(argument.split("=", 2)[0]) && argument.contains("=")) {
                    command.add(argument);
                } else if (CLAUDE_OPTIONS.contains(argument) && i + 1 < rest.size()) {
                    command.add(argument);
                    command.add(rest.get(++i));
                }
            }
        } else {
            if (!SAFE.contains(name)) return null;
            // Options can run commands, and so does anything after the host of ssh.
            for (String argument : rest) if (argument.startsWith("-") || argument.startsWith("+")) return null;
            if (name.equals("ssh") && rest.size() != 1) return null;
            command.addAll(rest);
        }

        StringBuilder line = new StringBuilder();
        for (String argument : command) {
            String quoted = quote(argument);
            if (quoted == null) return null;
            if (line.length() > 0) line.append(' ');
            line.append(quoted);
        }
        return line.toString();
    }

    /** Shells disagree about quotes and backslashes inside of quotes, so give up on those. */
    private static String quote(String argument) {
        if (argument.matches("[A-Za-z0-9_./:@%+,-]+")) return argument;
        return argument.matches("[^'\\\\\\p{Cntrl}]*") ? "'" + argument + "'" : null;
    }

    private static String name(List<String> arguments) {
        return new File(arguments.get(0)).getName();
    }

    private static String read(String path) throws IOException {
        try (InputStream in = new FileInputStream(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
