package com.termux.app.terminal;

import android.content.Context;
import android.content.SharedPreferences;

import com.termux.R;
import com.termux.app.TermuxService;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSnapshot;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Remembers the open tabs in case Android kills the app or an update replaces it. Their output is
 * kept in one file each, outside the directories that backups include.
 */
public final class SavedSessions {
    static final class Entry {
        String id, name, directory, program;
        boolean failsafe, pinned, current;
    }

    private static final String KEY = "tabs", KEY_SCREENS = "screens", KEY_PROGRAMS = "programs";
    /** The rows of scrollback to keep for each tab. */
    private static final int MAX_ROWS = 1000;
    /** Writes and deletes files in the order they were asked for. */
    private static final ExecutorService files = Executors.newSingleThreadExecutor();
    /** Restored tabs go on using the file they had, as they have a new handle. */
    private static final Map<String, String> ids = new HashMap<>();
    /** Commands of restored tabs that were not opened yet, by handle. */
    private static final Map<String, String> programs = new HashMap<>();

    private SavedSessions() {}

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("saved_sessions", Context.MODE_PRIVATE);
    }

    public static void clear(Context context) {
        preferences(context).edit().remove(KEY).apply();
        keepOnly(context, Collections.emptySet());
    }

    public static boolean areScreensSaved(Context context) {
        return preferences(context).getBoolean(KEY_SCREENS, true);
    }

    public static void setScreensSaved(Context context, boolean saved) {
        preferences(context).edit().putBoolean(KEY_SCREENS, saved).apply();
        if (!saved) keepOnly(context, Collections.emptySet());
    }

    public static boolean areProgramsResumed(Context context) {
        return preferences(context).getBoolean(KEY_PROGRAMS, true);
    }

    public static void setProgramsResumed(Context context, boolean resumed) {
        preferences(context).edit().putBoolean(KEY_PROGRAMS, resumed).apply();
        if (!resumed) programs.clear();
    }

    public static boolean canResume(TerminalSession session) {
        return programs.containsKey(session.mHandle);
    }

    /** Type the command of a restored tab into its shell, unless the user already started something. */
    public static void resume(TerminalSession session) {
        String program = programs.remove(session.mHandle);
        if (program == null || !RunningProgram.isShellIdle(session.getPid())) return;
        if (program.startsWith("claude ")) {
            // It prints the conversation again, so do not keep the old copy above it.
            byte[] clear = "\033[H\033[2J\033[3J".getBytes(StandardCharsets.UTF_8);
            session.getEmulator().append(clear, clear.length);
        }
        // Ctrl+U drops anything typed so far. The space keeps the command out of the history of most shells.
        session.write("\u0015 " + program + "\r");
    }

    private static File directory(Context context) {
        return new File(context.getNoBackupFilesDir(), "sessions");
    }

    private static String id(String handle) {
        String id = ids.get(handle);
        return id == null ? handle : id;
    }

    private static void keepOnly(Context context, Set<String> names) {
        File directory = directory(context);
        files.execute(() -> {
            File[] saved = directory.listFiles();
            if (saved == null) return;
            for (File file : saved) if (!names.contains(file.getName())) file.delete();
        });
    }

    public static void saveScreen(TermuxService service, TerminalSession session) {
        TermuxSession wrapper = service.getTermuxSessionForTerminalSession(session);
        if (wrapper == null || wrapper.getExecutionCommand().isPluginExecutionCommand ||
            session.getEmulator() == null || !areScreensSaved(service)) return;
        String screen = TerminalSnapshot.capture(session.getEmulator(), MAX_ROWS,
            // A program that comes back draws its own screen again.
            !areProgramsResumed(service) || RunningProgram.find(session.getPid()) == null);
        File directory = directory(service);
        String id = id(session.mHandle);
        files.execute(() -> write(directory, id, screen));
    }

    static void write(File directory, String name, String text) {
        // Replace the file in one step, so that being killed halfway leaves the previous one.
        File part = new File(directory, name + ".part");
        directory.mkdirs();
        try (FileOutputStream out = new FileOutputStream(part)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            part.delete();
            return;
        }
        if (!part.renameTo(new File(directory, name))) part.delete();
    }

    static String read(File directory, String name) {
        File file = new File(directory, name);
        byte[] bytes = new byte[(int) file.length()];
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
            in.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    public static void save(TermuxService service) {
        SessionTabState tabs = SessionTabs.state;
        List<Entry> entries = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (String handle : tabs.order) {
            TerminalSession session = service.getTerminalSessionForHandle(handle);
            TermuxSession wrapper = session == null ? null : service.getTermuxSessionForTerminalSession(session);
            // Another app asked to run these commands once. Do not run them again.
            if (wrapper == null || wrapper.getExecutionCommand().isPluginExecutionCommand) continue;
            Entry entry = new Entry();
            entry.id = id(handle);
            names.add(entry.id);
            entry.name = session.mSessionName;
            entry.directory = session.getCwd();
            if (entry.directory == null) entry.directory = wrapper.getExecutionCommand().workingDirectory;
            if (areProgramsResumed(service)) {
                entry.program = programs.get(handle);
                if (entry.program == null) entry.program = RunningProgram.find(session.getPid());
            }
            entry.failsafe = wrapper.getExecutionCommand().isFailsafe;
            entry.pinned = tabs.pinned.contains(handle);
            entry.current = handle.equals(tabs.anchor);
            entries.add(entry);
        }
        // Nothing is written to disk if the text is the same as before.
        preferences(service).edit().putString(KEY, encode(entries)).apply();
        // Closed tabs take their output with them.
        keepOnly(service, names);
    }

    /** @return The session to show, or null if there was nothing to restore. */
    public static TerminalSession restore(TermuxService service, String defaultDirectory) {
        TerminalSession current = null, last = null;
        for (Entry entry : decode(preferences(service).getString(KEY, null))) {
            boolean exists = entry.directory != null && new File(entry.directory).isDirectory();
            TermuxSession wrapper = service.createTermuxSession(null, null, null,
                exists ? entry.directory : defaultDirectory, entry.failsafe, entry.name);
            if (wrapper == null) continue;
            last = wrapper.getTerminalSession();
            if (entry.program != null && exists && areProgramsResumed(service))
                programs.put(last.mHandle, entry.program);
            if (entry.id != null) {
                ids.put(last.mHandle, entry.id);
                String screen = areScreensSaved(service) ? read(directory(service), entry.id) : "";
                if (!screen.isEmpty()) last.setInitialOutput(screen +
                    "\033[2m── " + service.getString(R.string.session_restored) + " ──\033[0m\r\n");
            }
            if (!SessionTabs.state.order.contains(last.mHandle)) SessionTabs.state.order.add(last.mHandle);
            if (entry.pinned) SessionTabs.state.pinned.add(last.mHandle);
            if (entry.current) current = last;
        }
        return current == null ? last : current;
    }

    static String encode(List<Entry> entries) {
        JSONArray array = new JSONArray();
        try {
            for (Entry entry : entries) {
                // Null values are left out.
                array.put(new JSONObject().put("id", entry.id).put("name", entry.name).put("directory", entry.directory).put("program", entry.program)
                    .put("failsafe", entry.failsafe).put("pinned", entry.pinned).put("current", entry.current));
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return array.toString();
    }

    static List<Entry> decode(String text) {
        List<Entry> entries = new ArrayList<>();
        if (text == null) return entries;
        try {
            JSONArray array = new JSONArray(text);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.getJSONObject(i);
                Entry entry = new Entry();
                entry.id = object.optString("id", null);
                entry.name = object.optString("name", null);
                entry.directory = object.optString("directory", null);
                entry.program = object.optString("program", null);
                entry.failsafe = object.optBoolean("failsafe");
                entry.pinned = object.optBoolean("pinned");
                entry.current = object.optBoolean("current");
                entries.add(entry);
            }
        } catch (JSONException e) {
            // Starting with fewer tabs beats not starting.
        }
        return entries;
    }
}
