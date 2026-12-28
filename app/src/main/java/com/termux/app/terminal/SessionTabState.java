package com.termux.app.terminal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class SessionTabState {
    final Set<String> pinned = new HashSet<>();
    final Set<String> unread = new HashSet<>();
    final List<String> order = new ArrayList<>();
    /** The current session, or the one to show next once it closed. New sessions go to its right. */
    String anchor;

    void sync(List<String> handles, String current) {
        pinned.retainAll(handles);
        unread.retainAll(handles);
        unread.remove(current);
        if (!handles.contains(anchor)) anchor = survivor(handles);
        order.retainAll(handles);
        int next = order.indexOf(anchor) + 1;
        for (String handle : handles) {
            if (!order.contains(handle)) order.add(anchor == null ? order.size() : next++, handle);
        }
        // This sort is stable, so it only brings the pinned sessions to the front.
        Collections.sort(order, (a, b) -> Boolean.compare(pinned.contains(b), pinned.contains(a)));
        if (handles.contains(current)) anchor = current;
    }

    /** The closest session still open to the right of the anchor, or else to its left. */
    private String survivor(List<String> handles) {
        int index = order.indexOf(anchor);
        if (index < 0) return null;
        for (int i = index + 1; i < order.size(); i++) if (handles.contains(order.get(i))) return order.get(i);
        for (int i = index - 1; i >= 0; i--) if (handles.contains(order.get(i))) return order.get(i);
        return null;
    }

    /** Pinned sessions stay in front of the others. */
    boolean move(String handle, int target) {
        int index = order.indexOf(handle);
        if (index < 0 || target < 0 || target >= order.size() || target == index ||
            pinned.contains(handle) != pinned.contains(order.get(target))) return false;
        order.add(target, order.remove(index));
        return true;
    }

    /** Like {@link #adjacent}, but goes around the ends. */
    String cycle(String current, int direction) {
        int index = order.indexOf(current);
        return index < 0 ? null : order.get((index + direction + order.size()) % order.size());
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
