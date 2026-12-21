package com.termux.app.terminal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class SessionTabState {
    final Set<String> pinned = new HashSet<>();
    final Set<String> unread = new HashSet<>();
    final List<String> order = new ArrayList<>();

    void sync(List<String> handles, String current) {
        pinned.retainAll(handles);
        unread.retainAll(handles);
        unread.remove(current);
        order.clear();
        for (String handle : handles) if (pinned.contains(handle)) order.add(handle);
        for (String handle : handles) if (!pinned.contains(handle)) order.add(handle);
    }

    String adjacent(String current, int direction) {
        int index = order.indexOf(current);
        int target = index + direction;
        return index < 0 || target < 0 || target >= order.size() ? null : order.get(target);
    }

    // Allocate extra room to the active title. Overflow scrolls instead of shrinking the controls.
    static int tabWidth(int available, int count, boolean active, float density) {
        int maxActive = Math.round(220 * density);
        if (count <= 1) return Math.min(available, maxActive);
        int minOther = Math.round(112 * density);
        int other = Math.max(minOther, Math.min(Math.round(148 * density),
            (int) (available / (count + 0.8f))));
        if (!active) return other;
        return Math.min(maxActive, Math.max(Math.round(150 * density), available - (count - 1) * other));
    }

    static String label(String name, String title, String fallback) {
        for (String value : new String[]{name, title}) {
            if (value == null) continue;
            String clean = value.replaceAll("[\\p{Cc}\\p{Cf}]+", " ").trim();
            if (!clean.isEmpty()) return clean;
        }
        return fallback;
    }
}
