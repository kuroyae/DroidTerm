package com.termux.app.terminal;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.LayoutInflater;
import android.view.WindowManager;

import com.termux.R;
import com.termux.app.TermuxService;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.terminal.TerminalSession;

import java.util.ArrayList;
import java.util.List;

/**
 * The sessions shown in windows over other apps. A session is either in a window or in a tab, since
 * two views of different sizes cannot share one terminal. The service owns the windows, so they stay
 * when the activity is closed.
 */
public final class FloatingWindows {
    private static final String LOG_TAG = "FloatingWindows";

    final TermuxService service;
    /** From the bottom to the top. */
    private final List<FloatingWindow> windows = new ArrayList<>();
    private FloatingWindow focused;
    private Context context;

    public FloatingWindows(TermuxService service) {
        this.service = service;
    }

    @SuppressWarnings("deprecation")
    static int windowType() {
        return Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;
    }

    /** A service has no window of its own, so its context knows neither the theme nor the screen. */
    private Context context() {
        if (context == null) {
            Context base = service;
            if (Build.VERSION.SDK_INT >= 30) {
                Display display = service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
                base = service.createDisplayContext(display).createWindowContext(windowType(), null);
            }
            context = new ContextThemeWrapper(base, R.style.Theme_TermuxActivity_DayNight_NoActionBar);
        }
        return context;
    }

    SharedPreferences settings() {
        return service.getSharedPreferences("floating_windows", Context.MODE_PRIVATE);
    }

    private FloatingWindow find(TerminalSession session) {
        for (FloatingWindow window : windows) if (window.session() == session) return window;
        return null;
    }

    public boolean contains(TerminalSession session) {
        return find(session) != null;
    }

    /**
     * @param draft Text typed for the session but not sent yet, or null.
     * @param fromTab Whether to shrink from the size of the app instead of appearing in place.
     * @return Whether the window opened. The session keeps its tab otherwise.
     */
    @SuppressLint("InflateParams")
    public boolean open(TerminalSession session, String draft, boolean fromTab) {
        if (contains(session)) {
            show(session);
            return true;
        }
        FloatingWindow window;
        try {
            window = (FloatingWindow) LayoutInflater.from(context()).inflate(R.layout.floating_window, null);
            window.open(this, session, windows.size(), fromTab);
            window.setDraft(draft);
        } catch (RuntimeException e) {
            // The permission can be withdrawn at any time.
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to open a floating window", e);
            Logger.showToast(service, service.getString(R.string.window_error), true);
            session.updateTerminalSessionClient(service.getTermuxTerminalSessionClient());
            return false;
        }
        windows.add(window);
        focus(window);
        return true;
    }

    /** Bring the window of the session to the front. */
    public void show(TerminalSession session) {
        FloatingWindow window = find(session);
        if (window == null) return;
        window.setMinimized(false);
        focus(window);
        // Adding the window again would interrupt the animation, which raises it at the end instead.
        if (!window.isMoving()) raise(window);
    }

    void openNew(TerminalSession neighbor) {
        if (service.getTermuxSessionsSize() >= TermuxTerminalSessionActivityClient.MAX_SESSIONS) {
            Logger.showToast(service, service.getString(R.string.title_max_terminals_reached), true);
            return;
        }
        TermuxSession session = service.createTermuxSession(null, null, null, neighbor.getCwd(), false, null);
        if (session == null) return;
        open(session.getTerminalSession(), null, false);
        service.refreshSessionTabs();
    }

    void moveToTab(FloatingWindow window) {
        TerminalSession session = window.session();
        String draft = window.draft();
        remove(window);
        service.showSessionInTab(session, draft);
    }

    public void onSessionRemoved(TerminalSession session) {
        FloatingWindow window = find(session);
        if (window != null) remove(window);
    }

    public void closeAll() {
        for (FloatingWindow window : new ArrayList<>(windows)) remove(window);
    }

    private void remove(FloatingWindow window) {
        windows.remove(window);
        if (focused == window) focused = null;
        window.dismiss();
    }

    void focus(FloatingWindow window) {
        if (focused == window) return;
        FloatingWindow old = focused;
        focused = window;
        if (old != null) old.setActive(false);
        window.setActive(true);
    }

    /** Give the keys back to the app below. */
    void unfocus(FloatingWindow window) {
        if (focused != window) return;
        focused = null;
        window.setActive(false);
    }

    boolean isOnTop(FloatingWindow window) {
        return !windows.isEmpty() && windows.get(windows.size() - 1) == window;
    }

    void raise(FloatingWindow window) {
        if (isOnTop(window) || !windows.remove(window)) return;
        windows.add(window);
        try {
            window.addAgain();
        } catch (RuntimeException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to raise a floating window", e);
            moveToTab(window);
        }
    }
}
