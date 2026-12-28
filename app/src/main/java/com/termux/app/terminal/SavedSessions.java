package com.termux.app.terminal;

import android.content.Context;
import android.content.SharedPreferences;

import com.termux.app.TermuxService;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.terminal.TerminalSession;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Remembers the open tabs in case Android kills the app or an update replaces it. This covers names,
 * directories, order and pins, but never what the terminal showed.
 */
public final class SavedSessions {
    static final class Entry {
        String name, directory;
        boolean failsafe, pinned, current;
    }

    private static final String KEY = "tabs";

    private SavedSessions() {}

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("saved_sessions", Context.MODE_PRIVATE);
    }

    public static void clear(Context context) {
        preferences(context).edit().remove(KEY).apply();
    }

    public static void save(TermuxService service) {
        SessionTabState tabs = SessionTabs.state;
        List<Entry> entries = new ArrayList<>();
        for (String handle : tabs.order) {
            TerminalSession session = service.getTerminalSessionForHandle(handle);
            TermuxSession wrapper = session == null ? null : service.getTermuxSessionForTerminalSession(session);
            // Another app asked to run these commands once. Do not run them again.
            if (wrapper == null || wrapper.getExecutionCommand().isPluginExecutionCommand) continue;
            Entry entry = new Entry();
            entry.name = session.mSessionName;
            entry.directory = session.getCwd();
            if (entry.directory == null) entry.directory = wrapper.getExecutionCommand().workingDirectory;
            entry.failsafe = wrapper.getExecutionCommand().isFailsafe;
            entry.pinned = tabs.pinned.contains(handle);
            entry.current = handle.equals(tabs.anchor);
            entries.add(entry);
        }
        // Nothing is written to disk if the text is the same as before.
        preferences(service).edit().putString(KEY, encode(entries)).apply();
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
                array.put(new JSONObject().put("name", entry.name).put("directory", entry.directory)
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
                entry.name = object.optString("name", null);
                entry.directory = object.optString("directory", null);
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
