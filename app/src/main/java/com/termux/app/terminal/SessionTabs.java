package com.termux.app.terminal;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import com.termux.R;
import com.termux.app.TermuxActivity;
import com.termux.app.TermuxService;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TextStyle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** A visual ordering only. Numeric shortcuts keep service indices. */
public final class SessionTabs {
    private final TermuxActivity activity;
    private final TermuxTerminalSessionActivityClient client;
    private final SessionTabBar bar;
    private final TerminalBackgroundView wallpaper;
    private final SessionTabScrollView scroll;
    private final LinearLayout strip;
    private final SessionStripView pages;
    private final ImageButton add, hide;
    private boolean open = true;
    /** Lives as long as the sessions, which outlast the activity when it is closed with Back. */
    private static final SessionTabState state = new SessionTabState();
    private final Map<String, TerminalSession> sessions = new HashMap<>();
    private final Map<String, View> tabs = new HashMap<>();
    private String selected;
    private int accent, ink, surface, terminalColor;

    public SessionTabs(TermuxActivity activity, Bundle saved) {
        this.activity = activity;
        client = activity.getTermuxTerminalSessionClient();
        bar = activity.findViewById(R.id.session_tabs);
        scroll = activity.findViewById(R.id.session_scroll);
        strip = activity.findViewById(R.id.session_strip);
        add = activity.findViewById(R.id.session_add);
        hide = activity.findViewById(R.id.session_hide);
        hide.setOnClickListener(v -> setOpen(false));
        SessionTabHost host = activity.findViewById(R.id.session_tab_host);
        pages = activity.findViewById(R.id.session_pages);
        pages.attach(activity.getTerminalView(), new SessionStripView.Listener() {
            @Override public void select(TerminalSession session) {
                client.setCurrentSession(session);
            }

            @Override public boolean showMenu(View anchor, TerminalSession session) {
                return SessionTabs.this.showMenu(anchor, session);
            }

            @Override public void close(TerminalSession session) {
                SessionTabs.this.close(session);
            }

            @Override public void move(TerminalSession session, int index) {
                if (state.move(session.mHandle, index)) refresh();
            }

            @Override public String name(TerminalSession session) {
                return SessionTabs.this.name(session);
            }
        });
        host.attach(this, pages);
        wallpaper = activity.findViewById(R.id.terminal_wallpaper);
        wallpaper.useAsWallpaper(this::refresh);
        hide.setOnLongClickListener(v -> {
            activity.openSettings();
            return true;
        });
        add.setOnClickListener(v -> client.addNewSession(false, null));
        add.setOnLongClickListener(v -> {
            activity.showNewSessionDialog();
            return true;
        });
        if (saved != null) open = saved.getBoolean("tabs.open", true);
        // Reserve the height until the service connects. Otherwise the programs in the terminal are
        // resized twice, once without the tabs and once with them.
        if (open) bar.setVisibility(View.INVISIBLE);
        scroll.setSwipeListener(new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onFling(MotionEvent start, MotionEvent end, float vx, float vy) {
                if (start == null || Math.abs(vx) <= Math.abs(vy) ||
                    Math.abs(start.getX() - end.getX()) < dp(36)) return false;
                TerminalSession next = sessions.get(state.adjacent(selected, vx < 0 ? 1 : -1));
                if (next == null) return false;
                client.setCurrentSession(next);
                return true;
            }
        });
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol) {
                sizeTabs();
                revealSelected();
            }
        });
    }

    public void toggle() {
        setOpen(!open);
    }

    /** Each swipe down zooms out one step, from the terminal to the tabs to the overview. */
    void swipe(boolean down) {
        if (down && open) setOverview(true);
        else if (!down && pages.isOverview()) setOverview(false);
        else setOpen(down);
    }

    public boolean isOverview() {
        return pages.isOverview();
    }

    public void setOverview(boolean show) {
        if (pages.isOverview() == show) return;
        pages.setOverview(show);
        bar.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
    }

    /** Switch to the next tab on screen in the given direction. */
    public void selectAdjacent(int direction) {
        client.setCurrentSession(sessions.get(state.adjacent(selected, direction)));
    }

    /** Like {@link #selectAdjacent}, but goes around the ends. */
    void selectNext(int direction) {
        client.setCurrentSession(sessions.get(state.cycle(selected, direction)));
    }

    /** The session to show once the current one closed. */
    TerminalSession successor() {
        refresh();
        return sessions.get(state.anchor);
    }

    public void setOpen(boolean show) {
        if (open == show) return;
        bar.animate().cancel();
        open = show;
        if (show) {
            refresh();
            if (bar.getVisibility() != View.VISIBLE) {
                open = false;
                return;
            }
            bar.setTranslationY(-bar.getLayoutParams().height);
            bar.setAlpha(0f);
            bar.animate().translationY(0).alpha(1f).setDuration(190)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            revealSelected();
        } else {
            bar.animate().translationY(-bar.getLayoutParams().height).alpha(0f).setDuration(145)
                .setInterpolator(new android.view.animation.AccelerateInterpolator())
                .withEndAction(() -> { if (!open) bar.setVisibility(View.GONE); }).start();
        }
        bar.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
    }

    public void save(Bundle out) {
        out.putBoolean("tabs.open", open);
    }

    public void output(TerminalSession session) {
        pages.output(session);
        if (session != activity.getCurrentSession() && state.unread.add(session.mHandle)) {
            View tab = tabs.get(session.mHandle);
            if (open && tab != null && activity.getTermuxService() != null) bind(tab, session);
        }
    }

    public void refresh() {
        TermuxService service = activity.getTermuxService();
        if (service == null) return;
        TerminalSession current = activity.getCurrentSession();
        String handle = current == null ? null : current.mHandle;
        ArrayList<String> ids = new ArrayList<>();
        sessions.clear();
        for (TermuxSession wrapper : service.getTabSessions()) {
            TerminalSession s = wrapper.getTerminalSession();
            ids.add(s.mHandle);
            sessions.put(s.mHandle, s);
        }
        state.sync(ids, handle);
        boolean reveal = handle != null && !handle.equals(selected);
        selected = handle;
        // Release listeners referencing closed sessions even while the strip is hidden.
        if (tabs.keySet().retainAll(ids)) {
            for (int i = strip.getChildCount() - 1; i >= 0; i--) {
                if (!tabs.containsValue(strip.getChildAt(i))) removeTab(strip.getChildAt(i));
            }
        }
        int background = current == null || current.getEmulator() == null ? 0xff101216 :
            current.getEmulator().mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND];
        terminalColor = background;
        boolean dark = ColorUtils.calculateLuminance(background) < 0.24;
        ink = dark ? 0xfffafaff : 0xff15171c;
        accent = dark ? 0xffbba2ff : 0xff6346c8;
        surface = dark ? 0xff181a24 : 0xffe5e7ef;
        boolean transparent = wallpaper.getDrawable() != null || activity.isShowingSystemWallpaper();
        pages.style(ink, accent, surface, transparent);
        ArrayList<TerminalSession> ordered = new ArrayList<>();
        for (String id : state.order) ordered.add(sessions.get(id));
        pages.sync(ordered, current);

        if (ids.isEmpty() || !open) bar.clearSelection();
        if (ids.isEmpty()) {
            bar.setVisibility(View.GONE);
            return;
        }
        if (!open) return;

        add.setColorFilter(ink);
        hide.setColorFilter(ink);
        bar.setVisibility(View.VISIBLE);
        for (int i = 0; i < state.order.size(); i++) {
            String id = state.order.get(i);
            TerminalSession session = sessions.get(id);
            View tab = tabs.get(id);
            if (tab == null) {
                tab = createTab(session);
                tabs.put(id, tab);
                if (bar.canAnimateTabs()) {
                    tab.setAlpha(0f);
                    tab.setTranslationY(dp(5));
                    tab.animate().alpha(1f).translationY(0f).setDuration(165)
                        .setInterpolator(SessionTabBar.EASE).start();
                }
            }
            if (strip.getChildAt(i) != tab) {
                strip.removeView(tab);
                strip.addView(tab, i);
                reveal = true;
            }
            bind(tab, session);
        }
        bar.select(scroll, tabs.get(selected), transparent ? ColorUtils.setAlphaComponent(surface, 105) : surface,
            transparent ? Color.TRANSPARENT : terminalColor);
        sizeTabs();
        if (reveal) revealSelected();
    }

    private void sizeTabs() {
        if (scroll.getWidth() == 0) return;
        float density = activity.getResources().getDisplayMetrics().density;
        int count = strip.getChildCount();
        for (int i = 0; i < count; i++) {
            View tab = strip.getChildAt(i);
            int width = SessionTabState.tabWidth(scroll.getWidth(), count, tab.isSelected(), density);
            if (tab.getLayoutParams().width != width) {
                tab.getLayoutParams().width = width;
                tab.requestLayout();
            }
        }
    }

    private void revealSelected() {
        androidx.core.view.OneShotPreDrawListener.add(scroll, () -> {
            View tab = tabs.get(selected);
            if (tab == null) return;
            int x = scroll.getScrollX();
            if (tab.getLeft() < x) scroll.smoothScrollTo(tab.getLeft(), 0);
            else if (tab.getRight() > x + scroll.getWidth())
                scroll.smoothScrollTo(tab.getRight() - scroll.getWidth(), 0);
        });
    }

    private void removeTab(View tab) {
        if (open && bar.canAnimateTabs() && tab.isLaidOut() && strip.getChildCount() > 1) {
            tab.animate().cancel();
            strip.startViewTransition(tab);
            strip.removeView(tab);
            ObjectAnimator fade = ObjectAnimator.ofFloat(tab, View.ALPHA, 0f);
            fade.setDuration(95);
            fade.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    strip.endViewTransition(tab);
                }
            });
            fade.start();
        } else {
            strip.removeView(tab);
        }
    }

    private View createTab(TerminalSession session) {
        View tab = activity.getLayoutInflater().inflate(R.layout.item_session_tab, strip, false);
        tab.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (oldR <= oldL || oldL == l || !bar.canAnimateTabs()) return;
            v.setTranslationX(v.getTranslationX() + oldL - l);
            v.animate().translationX(0f).setDuration(SessionTabBar.MOVE_MS)
                .setInterpolator(SessionTabBar.EASE).start();
        });
        long[] lastTap = {Long.MIN_VALUE / 2};
        tab.setOnClickListener(v -> {
            // The first tap still switches at once instead of waiting for a second one.
            long now = SystemClock.uptimeMillis();
            boolean twice = now - lastTap[0] <= ViewConfiguration.getDoubleTapTimeout();
            lastTap[0] = twice ? Long.MIN_VALUE / 2 : now;
            if (twice) client.openInWindow(session);
            else client.setCurrentSession(session);
        });
        tab.findViewById(R.id.tab_close_button).setOnClickListener(v -> close(session));
        tab.setOnLongClickListener(v -> showMenu(v, session));
        return tab;
    }

    private void bind(View tab, TerminalSession s) {
        boolean active = s.mHandle.equals(selected);
        boolean pinned = state.pinned.contains(s.mHandle);
        boolean unread = state.unread.contains(s.mHandle);
        boolean exited = !s.isRunning();
        int index = activity.getTermuxService().getIndexOfSession(s) + 1;
        ImageButton close = tab.findViewById(R.id.tab_close_button);
        TextView label = tab.findViewById(R.id.tab_label);
        View dot = tab.findViewById(R.id.tab_dot);
        String name = name(s);
        String title = pinned ? "★ " + name : name;
        // Resetting text on every output update would restart the marquee.
        if (!title.contentEquals(label.getText())) label.setText(title);
        ImageView prompt = tab.findViewById(R.id.tab_prompt);
        prompt.setVisibility(active && !exited ? View.VISIBLE : View.GONE);
        prompt.setColorFilter(accent);
        label.setTypeface(android.graphics.Typeface.DEFAULT, active ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        label.setTextSize(active ? 13 : 12);
        label.setTextColor(active ? ink : ColorUtils.blendARGB(surface, ink, 0.69f));
        // Reserve the flare outside the content. The close target includes its own inset.
        int position = state.order.indexOf(s.mHandle);
        int inset = active && position > 0 ? SessionTabView.FLARE_DP : 0;
        tab.setPadding(dp(12 + inset), 0, active ? dp(12) : 0, 0);
        close.setEnabled(s.getPid() != 0);
        close.setColorFilter(ColorUtils.blendARGB(active ? terminalColor : surface, ink, 0.70f));
        close.setContentDescription(activity.getString(R.string.tab_close_named, name));
        dot.setVisibility(!active || exited ? View.VISIBLE : View.GONE);
        dot.setBackground(shape(exited ? 0xffdf844e : accent, 3));
        dot.setAlpha(unread || exited ? 1f : 0.68f);
        tab.setSelected(active);
        label.setSelected(true);
        boolean divider = position + 1 < state.order.size() && !state.order.get(position + 1).equals(selected);
        ((SessionTabView) tab).style(ColorUtils.setAlphaComponent(ink, 42), divider);
        String description = activity.getString(R.string.tab_description, index, name);
        if (pinned) description += ", " + activity.getString(R.string.tab_pinned);
        if (unread) description += ", " + activity.getString(R.string.tab_unread);
        if (exited) description += ", " + activity.getString(R.string.tab_exited);
        tab.setContentDescription(description);
    }

    private String name(TerminalSession s) {
        TermuxService service = activity.getTermuxService();
        int index = service == null ? 0 : service.getIndexOfSession(s) + 1;
        return SessionTabState.label(s.mSessionName, s.getTitle(),
            activity.getString(R.string.tab_shell) + " " + index);
    }

    private void close(TerminalSession session) {
        if (!sessions.containsKey(session.mHandle)) return;
        if (!session.isRunning()) {
            client.closeTab(session);
            return;
        }
        new android.app.AlertDialog.Builder(activity)
            .setTitle(name(session))
            .setMessage(R.string.title_confirm_kill_process)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.tab_close, (dialog, which) -> {
                if (sessions.containsKey(session.mHandle)) client.closeTab(session);
            }).show();
    }

    private boolean showMenu(View anchor, TerminalSession session) {
        PopupMenu popup = new PopupMenu(activity, anchor);
        String id = session.mHandle;
        popup.getMenu().add(R.string.title_rename_session).setOnMenuItemClickListener(item -> {
            if (sessions.containsKey(id)) client.renameSession(session);
            return true;
        });
        popup.getMenu().add(state.pinned.contains(id) ? R.string.tab_unpin : R.string.tab_pin)
            .setOnMenuItemClickListener(item -> {
                if (!state.pinned.add(id)) state.pinned.remove(id);
                refresh();
                return true;
            });
        if (session.isRunning()) popup.getMenu().add(R.string.tab_duplicate).setOnMenuItemClickListener(item -> {
            if (sessions.containsKey(id)) client.addNewSession(false, null, session);
            return true;
        });
        popup.getMenu().add(R.string.tab_close).setOnMenuItemClickListener(item -> {
            close(session);
            return true;
        });
        popup.show();
        return true;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
