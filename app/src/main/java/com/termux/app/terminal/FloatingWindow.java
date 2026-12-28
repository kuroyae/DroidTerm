package com.termux.app.terminal;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Build;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.WindowInsetsCompat;

import com.termux.R;
import com.termux.app.TermuxService;
import com.termux.app.terminal.io.TermuxTerminalExtraKeys;
import com.termux.shared.interact.ShareUtils;
import com.termux.shared.termux.extrakeys.ExtraKeysInfo;
import com.termux.shared.termux.extrakeys.ExtraKeysView;
import com.termux.shared.termux.extrakeys.SpecialButton;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;
import com.termux.shared.termux.settings.properties.TermuxAppSharedProperties;
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.shared.termux.terminal.TermuxTerminalSessionClientBase;
import com.termux.shared.termux.terminal.TermuxTerminalViewClientBase;
import com.termux.shared.termux.terminal.io.BellHandler;
import com.termux.shared.termux.terminal.io.TerminalExtraKeys;
import com.termux.terminal.TerminalColors;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TextStyle;
import com.termux.view.TerminalView;

/**
 * A terminal in a window over other apps, with a title bar like on a desktop. The transparent border
 * around the visible frame holds the shadow and is where the window is resized.
 */
public final class FloatingWindow extends FrameLayout {
    private static final int BORDER_DP = 14, CORNER_DP = 30, SNAP_DP = 10;

    private final WindowManager manager;
    private final InputMethodManager keyboard;
    private final TermuxAppSharedProperties properties = TermuxAppSharedProperties.getProperties();
    private final WindowManager.LayoutParams params = new WindowManager.LayoutParams();
    private final FloatingBounds bounds = new FloatingBounds(dp(170), dp(130), dp(34));
    private final int touchSlop;

    private FloatingWindows windows;
    private TerminalSession session;
    private View frame, title, actions, selection;
    private ImageView bubble, prompt;
    private TextView label;
    private TerminalView terminal;
    private ExtraKeysView extraKeys;

    private boolean active, minimized, menuOpen, keyboardWanted;
    private int keyboardTop = FloatingBounds.NO_KEYBOARD;
    private int bubbleX, bubbleY;
    private int fontSize;
    private int background;

    private float downX, downY;
    private boolean dragging;
    private int resizing;
    private FloatingBounds start;

    public FloatingWindow(Context context, AttributeSet attrs) {
        super(context, attrs);
        manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        keyboard = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override protected void onFinishInflate() {
        super.onFinishInflate();
        frame = findViewById(R.id.floating_frame);
        title = findViewById(R.id.floating_title);
        prompt = findViewById(R.id.floating_prompt);
        label = findViewById(R.id.floating_label);
        actions = findViewById(R.id.floating_actions);
        selection = findViewById(R.id.floating_selection);
        terminal = findViewById(R.id.floating_terminal);
        extraKeys = findViewById(R.id.floating_extra_keys);
        bubble = findViewById(R.id.floating_bubble);

        findViewById(R.id.floating_menu).setOnClickListener(v -> showMenu());
        findViewById(R.id.floating_minimize).setOnClickListener(v -> setMinimized(true));
        findViewById(R.id.floating_maximize).setOnClickListener(v -> toggleMaximized());
        findViewById(R.id.floating_close).setOnClickListener(v -> askToClose());
        findViewById(R.id.floating_copy).setOnClickListener(v -> {
            String text = terminal.getSelectedText();
            terminal.stopTextSelectionMode();
            ShareUtils.copyTextToClipboard(getContext(), text);
        });
        findViewById(R.id.floating_paste).setOnClickListener(v -> {
            terminal.stopTextSelectionMode();
            paste();
        });
        frame.setClipToOutline(true);
        listenToTitle();
        listenToBubble();
    }

    TerminalSession session() {
        return session;
    }

    /** @param position The number of windows open already, to keep them from hiding each other. */
    void open(FloatingWindows windows, TerminalSession session, int position) {
        this.windows = windows;
        this.session = session;
        SharedPreferences settings = windows.settings();
        TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(getContext());

        params.type = FloatingWindows.windowType();
        params.format = PixelFormat.TRANSLUCENT;
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        params.setTitle("DroidTerm window");
        // Use the coordinates of the screen. The window keeps clear of the bars and the keyboard itself.
        if (Build.VERSION.SDK_INT >= 30) {
            params.setFitInsetsTypes(0);
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        Rect area = area();
        bounds.setArea(area.left, area.top, area.right, area.bottom);
        int width = settings.getInt("width", Math.min(Math.round(area.width() * 0.9f), dp(460)));
        int height = settings.getInt("height", Math.round(area.height() * 0.45f));
        int step = dp(26) * (position % 6);
        bounds.place(area.left + (area.width() - width) / 2 + step, area.top + dp(40) + step, width, height);
        bubbleX = area.right - dp(56);
        bubbleY = area.top + dp(80) + dp(60) * (position % 6);

        session.updateTerminalSessionClient(new SessionClient());
        terminal.setTerminalViewClient(new ViewClient());
        fontSize = settings.getInt("font", preferences == null ?
            TermuxAppSharedPreferences.getDefaultFontSizes(getContext())[0] : preferences.getFontSize());
        terminal.setTextSize(fontSize);
        terminal.setTypeface(TermuxTerminalSessionActivityClient.readTypeface());
        setUpExtraKeys(preferences == null || preferences.shouldShowTerminalToolbar());
        terminal.attachSession(session);
        updateTitle();
        updateStyle();
        updateParams();
        manager.addView(this, params);
    }

    private void setUpExtraKeys(boolean show) {
        ExtraKeysInfo info = TermuxTerminalExtraKeys.readExtraKeysInfo(getContext(), properties);
        if (info == null || info.getMatrix().length == 0) {
            extraKeys.setVisibility(GONE);
            return;
        }
        float row = 37.5f * getResources().getDisplayMetrics().density;
        extraKeys.getLayoutParams().height =
            Math.round(row * info.getMatrix().length * properties.getTerminalToolbarHeightScaleFactor());
        extraKeys.setExtraKeysViewClient(new ExtraKeys(terminal));
        extraKeys.setButtonTextAllCaps(properties.shouldExtraKeysTextBeAllCaps());
        extraKeys.reload(info, row);
        extraKeys.setVisibility(show ? VISIBLE : GONE);
    }

    /** Close the window but leave the session alone. */
    void dismiss() {
        active = false;
        terminal.setTerminalCursorBlinkerState(false, true);
        if (isAttachedToWindow()) manager.removeView(this);
    }

    /** Windows of the same type are stacked in the order in which they were added. */
    void addAgain() {
        manager.removeViewImmediate(this);
        manager.addView(this, params);
    }

    // Position

    @SuppressWarnings("deprecation")
    @SuppressLint({"InternalInsetResource", "DiscouragedApi"})
    private Rect area() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics metrics = manager.getCurrentWindowMetrics();
            Insets bars = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Rect area = new Rect(metrics.getBounds());
            area.left += bars.left;
            area.top += bars.top;
            area.right -= bars.right;
            area.bottom -= bars.bottom;
            return area;
        }
        // This size leaves out the navigation bar, but not the status bar.
        Point size = new Point();
        manager.getDefaultDisplay().getSize(size);
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return new Rect(0, id == 0 ? 0 : getResources().getDimensionPixelSize(id), size.x, size.y);
    }

    private void updateParams() {
        int flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        // Otherwise the window would take the keys and the keyboard from the app below.
        if (!active || minimized) flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        params.flags = flags;
        if (minimized) {
            params.x = bubbleX;
            params.y = bubbleY;
            params.width = params.height = dp(48);
            return;
        }
        int border = bounds.snap == FloatingBounds.FREE ? dp(BORDER_DP) : 0;
        FrameLayout.LayoutParams inner = (FrameLayout.LayoutParams) frame.getLayoutParams();
        if (inner.leftMargin != border) {
            inner.setMargins(border, border, border, border);
            frame.setLayoutParams(inner);
            updateFrame();
        }
        params.x = bounds.x - border;
        params.y = bounds.shownTop(keyboardTop) - border;
        params.width = bounds.width + 2 * border;
        params.height = bounds.shownHeight(keyboardTop) + 2 * border;
    }

    private void applyParams() {
        updateParams();
        if (isAttachedToWindow()) manager.updateViewLayout(this, params);
    }

    @Override protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        Rect area = area();
        bounds.setArea(area.left, area.top, area.right, area.bottom);
        moveBubble(bubbleX, bubbleY);
        applyParams();
    }

    @Override public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        WindowInsetsCompat compat = WindowInsetsCompat.toWindowInsetsCompat(insets, this);
        int top = keyboardTop;
        if (!active || minimized || !compat.isVisible(WindowInsetsCompat.Type.ime())) {
            top = FloatingBounds.NO_KEYBOARD;
        } else {
            // This is only the part of the window that is covered, so it is 0 after moving away.
            int covered = compat.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            if (covered > 0) top = params.y + params.height - covered;
        }
        if (top != keyboardTop) {
            keyboardTop = top;
            // Not during the layout pass that delivers the insets.
            post(this::applyParams);
        }
        return insets;
    }

    void toggleMaximized() {
        bounds.snapTo(bounds.snap == FloatingBounds.FREE ? FloatingBounds.FULL : FloatingBounds.FREE);
        applyParams();
    }

    /** The terminal is hidden rather than made smaller, so programs do not notice. */
    void setMinimized(boolean minimize) {
        if (minimized == minimize) return;
        minimized = minimize;
        terminal.stopTextSelectionMode();
        frame.setVisibility(minimize ? GONE : VISIBLE);
        bubble.setVisibility(minimize ? VISIBLE : GONE);
        bubble.setContentDescription(getContext().getString(R.string.window_restore, name()));
        if (minimize) {
            keyboard.hideSoftInputFromWindow(getWindowToken(), 0);
            keyboardTop = FloatingBounds.NO_KEYBOARD;
            windows.unfocus(this);
        }
        updateBlinker();
        applyParams();
    }

    private void moveBubble(int x, int y) {
        Rect area = area();
        bubbleX = Math.max(area.left, Math.min(x, area.right - dp(48)));
        bubbleY = Math.max(area.top, Math.min(y, area.bottom - dp(48)));
    }

    // Focus

    void setActive(boolean active) {
        this.active = active;
        if (active) {
            // The font or theme may have been changed in the settings.
            terminal.setTypeface(TermuxTerminalSessionActivityClient.readTypeface());
            terminal.requestFocus();
            // The keyboard may be open already, for the app below.
            requestApplyInsets();
        } else {
            keyboardWanted = false;
            keyboardTop = FloatingBounds.NO_KEYBOARD;
            terminal.stopTextSelectionMode();
        }
        updateStyle();
        updateBlinker();
        applyParams();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_OUTSIDE) {
            windows.unfocus(this);
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN && !minimized) windows.focus(this);
        boolean handled = super.dispatchTouchEvent(event);
        // Raising adds the window again, which would end the gesture and close its popups.
        if (action == MotionEvent.ACTION_UP) post(this::raiseWhenIdle);
        return handled;
    }

    private void raiseWhenIdle() {
        if (isAttachedToWindow() && active && !menuOpen && !terminal.isSelectingText()) windows.raise(this);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (super.dispatchKeyEvent(event)) return true;
        if (event.getKeyCode() != KeyEvent.KEYCODE_BACK) return false;
        // There is nothing to go back to here, so let the next press reach the app below.
        if (event.getAction() == KeyEvent.ACTION_UP) windows.unfocus(this);
        return true;
    }

    private void toggleKeyboard(boolean shown) {
        if (shown) {
            keyboardWanted = false;
            keyboard.hideSoftInputFromWindow(getWindowToken(), 0);
        } else showKeyboard();
    }

    private boolean isKeyboardShown() {
        return keyboardTop != FloatingBounds.NO_KEYBOARD;
    }

    /** The system ignores requests from windows without focus, so they may have to wait for it. */
    private void showKeyboard() {
        keyboardWanted = true;
        if (hasWindowFocus() && windows.isOnTop(this)) showKeyboardNow();
    }

    private void showKeyboardNow() {
        postDelayed(() -> {
            if (!keyboardWanted || !hasWindowFocus()) return;
            keyboardWanted = false;
            terminal.requestFocus();
            keyboard.showSoftInput(terminal, 0);
        }, 60);
    }

    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (hasWindowFocus && keyboardWanted) showKeyboardNow();
    }

    // Moving and resizing

    @SuppressLint("ClickableViewAccessibility")
    private void listenToTitle() {
        GestureDetector taps = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDoubleTap(@NonNull MotionEvent e) {
                toggleMaximized();
                return true;
            }
        });
        title.setOnTouchListener((v, event) -> {
            taps.onTouchEvent(event);
            float x = event.getRawX(), y = event.getRawY();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = x;
                    downY = y;
                    dragging = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging) {
                        if (Math.hypot(x - downX, y - downY) < touchSlop) break;
                        dragging = true;
                        // Continue from where the keyboard has pushed the window.
                        if (bounds.snap == FloatingBounds.FREE) bounds.moveTo(bounds.x, bounds.shownTop(keyboardTop));
                        else bounds.tearOff(downX);
                        start = bounds.copy();
                    }
                    bounds.moveTo(start.x + Math.round(x - downX), start.y + Math.round(y - downY));
                    applyParams();
                    break;
                case MotionEvent.ACTION_UP:
                    if (dragging) {
                        int target = bounds.snapAt(x, y, dp(SNAP_DP));
                        if (target != FloatingBounds.FREE) {
                            // Restoring the window should not put it halfway off the screen.
                            bounds.moveTo(start.x, start.y);
                            bounds.snapTo(target);
                            applyParams();
                        }
                    }
                    dragging = false;
                    break;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    break;
            }
            return true;
        });
    }

    @SuppressLint("ClickableViewAccessibility")
    private void listenToBubble() {
        bubble.setOnClickListener(v -> windows.show(session));
        bubble.setOnTouchListener((v, event) -> {
            float x = event.getRawX(), y = event.getRawY();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = x;
                    downY = y;
                    dragging = false;
                    start = bounds.copy();
                    start.x = bubbleX;
                    start.y = bubbleY;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging && Math.hypot(x - downX, y - downY) < touchSlop) break;
                    dragging = true;
                    moveBubble(start.x + Math.round(x - downX), start.y + Math.round(y - downY));
                    applyParams();
                    break;
                case MotionEvent.ACTION_UP:
                    if (!dragging) v.performClick();
                    dragging = false;
                    break;
            }
            return true;
        });
    }

    /** The edges that a touch on the border moves, or 0 inside the frame. */
    private int edgesAt(float x, float y) {
        if (minimized || bounds.snap != FloatingBounds.FREE) return 0;
        int border = dp(BORDER_DP), corner = dp(CORNER_DP);
        if (x >= border && y >= border && x < getWidth() - border && y < getHeight() - border) return 0;
        int edges = 0;
        if (x < corner) edges |= FloatingBounds.LEFT;
        else if (x >= getWidth() - corner) edges |= FloatingBounds.RIGHT;
        if (y < corner) edges |= FloatingBounds.TOP;
        else if (y >= getHeight() - corner) edges |= FloatingBounds.BOTTOM;
        return edges;
    }

    /** Only touches on the border arrive here. */
    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                resizing = edgesAt(event.getX(), event.getY());
                downX = event.getRawX();
                downY = event.getRawY();
                if (isKeyboardShown()) {
                    bounds.place(bounds.x, bounds.shownTop(keyboardTop), bounds.width, bounds.shownHeight(keyboardTop));
                }
                start = bounds.copy();
                break;
            case MotionEvent.ACTION_MOVE:
                if (resizing == 0) break;
                bounds.resize(start, resizing, Math.round(event.getRawX() - downX), Math.round(event.getRawY() - downY));
                applyParams();
                break;
            case MotionEvent.ACTION_UP:
                if (resizing != 0) windows.settings().edit()
                    .putInt("width", bounds.width).putInt("height", bounds.height).apply();
                resizing = 0;
                break;
            case MotionEvent.ACTION_CANCEL:
                resizing = 0;
                break;
        }
        return true;
    }

    @Override public PointerIcon onResolvePointerIcon(MotionEvent event, int pointerIndex) {
        if (Build.VERSION.SDK_INT < 24) return null;
        int type;
        switch (edgesAt(event.getX(pointerIndex), event.getY(pointerIndex))) {
            case 0:
                return super.onResolvePointerIcon(event, pointerIndex);
            case FloatingBounds.LEFT:
            case FloatingBounds.RIGHT:
                type = PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW;
                break;
            case FloatingBounds.TOP:
            case FloatingBounds.BOTTOM:
                type = PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW;
                break;
            case FloatingBounds.LEFT | FloatingBounds.TOP:
            case FloatingBounds.RIGHT | FloatingBounds.BOTTOM:
                type = PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW;
                break;
            default:
                type = PointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW;
        }
        return PointerIcon.getSystemIcon(getContext(), type);
    }

    // Appearance

    private int[] colors() {
        return session.getEmulator() == null ? TerminalColors.COLOR_SCHEME.mDefaultColors
            : session.getEmulator().mColors.mCurrentColors;
    }

    /** Follow the colors of the terminal like the tabs do. */
    private void updateStyle() {
        background = colors()[TextStyle.COLOR_INDEX_BACKGROUND];
        boolean dark = ColorUtils.calculateLuminance(background) < 0.24;
        int ink = dark ? 0xfffafaff : 0xff15171c;
        int accent = dark ? 0xffbba2ff : 0xff6346c8;
        int surface = dark ? 0xff181a24 : 0xffe5e7ef;
        int text = active ? ink : ColorUtils.blendARGB(surface, ink, 0.6f);
        title.setBackgroundColor(surface);
        label.setTextColor(text);
        prompt.setColorFilter(active ? accent : text);
        for (int id : new int[]{R.id.floating_menu, R.id.floating_minimize, R.id.floating_maximize, R.id.floating_close})
            ((ImageButton) findViewById(id)).setColorFilter(text);
        ((TextView) findViewById(R.id.floating_copy)).setTextColor(accent);
        ((TextView) findViewById(R.id.floating_paste)).setTextColor(accent);
        extraKeys.setBackgroundColor(dark ? 0 : 0xff2a2d3a);

        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(surface);
        circle.setStroke(dp(1), accent);
        bubble.setBackground(circle);
        bubble.setColorFilter(accent);
        updateFrame();
        terminal.invalidate();
    }

    private void updateFrame() {
        boolean dark = ColorUtils.calculateLuminance(background) < 0.24;
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(ColorUtils.setAlphaComponent(background, 255));
        if (bounds.snap == FloatingBounds.FREE) shape.setCornerRadius(dp(12));
        // The border shows which window gets the keys.
        int accent = dark ? 0xffbba2ff : 0xff6346c8;
        shape.setStroke(dp(1), active ? accent : dark ? 0xff3a3d4a : 0xffb4b8c6);
        frame.setBackground(shape);
        frame.setElevation(dp(active ? 8 : 4));
    }

    private String name() {
        return SessionTabState.label(session.mSessionName, session.getTitle(),
            getContext().getString(R.string.tab_shell) + " " + (windows.service.getIndexOfSession(session) + 1));
    }

    private void updateTitle() {
        String name = name();
        if (!session.isRunning()) name += " (" + getContext().getString(R.string.tab_exited) + ")";
        label.setText(name);
    }

    private void updateBlinker() {
        terminal.setTerminalCursorBlinkerRate(properties.getTerminalCursorBlinkRate());
        terminal.setTerminalCursorBlinkerState(active && !minimized, true);
    }

    private void changeFontSize(boolean increase) {
        int[] sizes = TermuxAppSharedPreferences.getDefaultFontSizes(getContext());
        fontSize = Math.max(sizes[1], Math.min(fontSize + (increase ? 2 : -2), sizes[2]));
        terminal.setTextSize(fontSize);
        windows.settings().edit().putInt("font", fontSize).apply();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // Actions

    private void showMenu() {
        if (menuOpen) return;
        boolean keyboardShown = isKeyboardShown();
        PopupMenu popup = new PopupMenu(getContext(), findViewById(R.id.floating_menu));
        add(popup, R.string.window_new, () -> windows.openNew(session));
        add(popup, R.string.window_to_tab, () -> windows.moveToTab(this));
        add(popup, R.string.window_paste, this::paste);
        add(popup, R.string.action_toggle_soft_keyboard, () -> toggleKeyboard(keyboardShown));
        if (extraKeys.getChildCount() > 0) add(popup, R.string.action_toggle_toolbar, () ->
            extraKeys.setVisibility(extraKeys.getVisibility() == VISIBLE ? GONE : VISIBLE));
        popup.setOnDismissListener(menu -> {
            menuOpen = false;
            post(this::raiseWhenIdle);
        });
        menuOpen = true;
        popup.show();
    }

    private static void add(PopupMenu popup, int text, Runnable action) {
        popup.getMenu().add(text).setOnMenuItemClickListener(item -> {
            action.run();
            return true;
        });
    }

    /** A right click asks for a context menu, which only activities can show. */
    @Override public boolean showContextMenuForChild(View originalView) {
        showMenu();
        return true;
    }

    private void paste() {
        String text = ShareUtils.getTextStringFromClipboardIfSet(getContext(), true);
        if (text != null && session.isRunning() && session.getEmulator() != null) session.getEmulator().paste(text);
    }

    private void askToClose() {
        TermuxService service = windows.service;
        if (!session.isRunning()) {
            service.closeSessionTab(session);
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(getContext())
            .setTitle(name())
            .setMessage(R.string.title_confirm_kill_process)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.tab_close, (d, which) -> service.closeSessionTab(session))
            .create();
        dialog.getWindow().setType(FloatingWindows.windowType());
        dialog.show();
    }

    private final class SessionClient extends TermuxTerminalSessionClientBase {
        @Override public void onTextChanged(@NonNull TerminalSession changed) {
            if (!minimized) terminal.onScreenUpdated();
        }

        @Override public void onTitleChanged(@NonNull TerminalSession changed) {
            updateTitle();
        }

        @Override public void onSessionFinished(@NonNull TerminalSession finished) {
            TermuxService service = windows.service;
            if (service.wantsToStop()) return;
            TermuxSession wrapper = service.getTermuxSessionForTerminalSession(finished);
            boolean resultPending = wrapper != null &&
                wrapper.getExecutionCommand().isPluginExecutionCommandWithPendingResult();
            int status = finished.getExitStatus();
            // The same rule as for tabs. Other sessions stay to show the error until Enter is pressed.
            if (status == 0 || status == 130 || resultPending) service.removeTermuxSession(finished);
            else updateTitle();
        }

        @Override public void onCopyTextToClipboard(@NonNull TerminalSession source, String text) {
            ShareUtils.copyTextToClipboard(getContext(), text);
        }

        @Override public void onPasteTextFromClipboard(@Nullable TerminalSession target) {
            paste();
        }

        @Override public void onBell(@NonNull TerminalSession source) {
            switch (properties.getBellBehaviour()) {
                case TermuxPropertyConstants.IVALUE_BELL_BEHAVIOUR_VIBRATE:
                    BellHandler.getInstance(getContext()).doBell();
                    break;
                case TermuxPropertyConstants.IVALUE_BELL_BEHAVIOUR_BEEP:
                    MediaPlayer player = MediaPlayer.create(getContext(), com.termux.shared.R.raw.bell);
                    if (player == null) break;
                    player.setOnCompletionListener(MediaPlayer::release);
                    player.start();
                    break;
            }
        }

        @Override public void onColorsChanged(@NonNull TerminalSession changed) {
            if (background != colors()[TextStyle.COLOR_INDEX_BACKGROUND]) updateStyle();
        }

        @Override public void onTerminalCursorStateChange(boolean enabled) {
            terminal.setTerminalCursorBlinkerState(enabled && active && !minimized, false);
        }

        @Override public void setTerminalShellPid(@NonNull TerminalSession started, int pid) {
            TermuxSession wrapper = windows.service.getTermuxSessionForTerminalSession(started);
            if (wrapper != null) wrapper.getExecutionCommand().mPid = pid;
        }

        @Override public Integer getTerminalCursorStyle() {
            return properties.getTerminalCursorStyle();
        }
    }

    private final class ViewClient extends TermuxTerminalViewClientBase {
        @Override public float onScale(float scale) {
            if (scale >= 0.9f && scale <= 1.1f) return scale;
            changeFontSize(scale > 1f);
            return 1f;
        }

        @Override public void onSingleTapUp(MotionEvent e) {
            TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(getContext());
            if (preferences != null && !preferences.isSoftKeyboardEnabled()) return;
            if (!session.getEmulator().isMouseTrackingActive() && !e.isFromSource(android.view.InputDevice.SOURCE_MOUSE))
                showKeyboard();
        }

        @Override public boolean shouldBackButtonBeMappedToEscape() {
            return properties.isBackKeyTheEscapeKey();
        }

        @Override public boolean shouldEnforceCharBasedInput() {
            return properties.isEnforcingCharBasedInput();
        }

        @Override public boolean shouldUseCtrlSpaceWorkaround() {
            return properties.isUsingCtrlSpaceWorkaround();
        }

        /** Action modes need an activity, so the buttons for the selection go into the title bar. */
        @Override public void copyModeChanged(boolean copyMode) {
            actions.setVisibility(copyMode ? GONE : VISIBLE);
            selection.setVisibility(copyMode ? VISIBLE : GONE);
        }

        @Override public boolean onKeyDown(int keyCode, KeyEvent e, TerminalSession current) {
            if (keyCode == KeyEvent.KEYCODE_ENTER && !current.isRunning()) {
                windows.service.removeTermuxSession(current);
                return true;
            }
            if (properties.areHardwareKeyboardShortcutsDisabled() || !e.isCtrlPressed() || !e.isAltPressed())
                return false;
            int key = e.getUnicodeChar(0);
            if (key == 'c') windows.openNew(session);
            else if (key == 'v') paste();
            else if (key == 'm') showMenu();
            else if (key == 'k') toggleKeyboard(isKeyboardShown());
            else if (key == '+' || e.getUnicodeChar(KeyEvent.META_SHIFT_ON) == '+') changeFontSize(true);
            else if (key == '-') changeFontSize(false);
            else return false;
            return true;
        }

        @Override public boolean onCodePoint(int codePoint, boolean ctrlDown, TerminalSession current) {
            // Keyboards on the screen may send Enter as Ctrl+J or Ctrl+M.
            if (current.isRunning() || codePoint != '\r' && !(ctrlDown && (codePoint == 'j' || codePoint == 'm')))
                return false;
            windows.service.removeTermuxSession(current);
            return true;
        }

        @Override public boolean readControlKey() {
            return read(SpecialButton.CTRL);
        }

        @Override public boolean readAltKey() {
            return read(SpecialButton.ALT);
        }

        @Override public boolean readShiftKey() {
            return read(SpecialButton.SHIFT);
        }

        @Override public boolean readFnKey() {
            return read(SpecialButton.FN);
        }

        private boolean read(SpecialButton button) {
            return Boolean.TRUE.equals(extraKeys.readSpecialButton(button, true));
        }

        @Override public void onEmulatorSet() {
            updateBlinker();
        }
    }

    private final class ExtraKeys extends TerminalExtraKeys {
        ExtraKeys(TerminalView terminal) {
            super(terminal);
        }

        @Override protected void onTerminalExtraKeyButtonClick(View view, String key, boolean ctrlDown,
                                                               boolean altDown, boolean shiftDown, boolean fnDown) {
            switch (key) {
                case "KEYBOARD":
                    toggleKeyboard(isKeyboardShown());
                    break;
                case "DRAWER":
                    showMenu();
                    break;
                case "PASTE":
                    paste();
                    break;
                case "SCROLL":
                    if (terminal.mEmulator != null) terminal.mEmulator.toggleAutoScrollDisabled();
                    break;
                default:
                    super.onTerminalExtraKeyButtonClick(view, key, ctrlDown, altDown, shiftDown, fnDown);
            }
        }
    }
}
