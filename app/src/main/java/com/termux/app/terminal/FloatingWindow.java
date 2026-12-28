package com.termux.app.terminal;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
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
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.animation.AnimationUtils;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.viewpager.widget.PagerAdapter;
import androidx.viewpager.widget.ViewPager;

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

import java.lang.reflect.Field;

/**
 * A terminal in a window over other apps, with a title bar like on a desktop. The transparent border
 * around the visible frame holds the shadow and is where the window is resized.
 */
public final class FloatingWindow extends FrameLayout {
    private static final int BORDER_DP = 14, CORNER_DP = 30, SNAP_DP = 10, BUBBLE_DP = 48;
    private static final int OPEN_MS = 200, CLOSE_MS = 150;

    private final WindowManager manager;
    private final InputMethodManager keyboard;
    private final TermuxAppSharedProperties properties = TermuxAppSharedProperties.getProperties();
    private final WindowManager.LayoutParams params = new WindowManager.LayoutParams();
    private final FloatingBounds bounds = new FloatingBounds(dp(170), dp(130), getResources().getDimensionPixelSize(R.dimen.floating_title_height));
    /** What the system was told last. */
    private final WindowManager.LayoutParams applied = new WindowManager.LayoutParams();
    /** How far x, y, width and height still are from the bounds, in units of 1000 dp. */
    private final StripMotion[] offsets = {new StripMotion(), new StripMotion(), new StripMotion(), new StripMotion()};
    private final Runnable tick = this::tick, readKeyboard = this::readKeyboard;
    private final int touchSlop;
    /**
     * Whether the window covers the screen while only the frame inside moves. The system would apply a
     * new position and a new size of the window at different times, which makes the frame shake.
     */
    private boolean staged;
    private boolean closing;
    private long lastTick;
    /** 0 for the window and 1 for the bubble. */
    private final StripMotion morph = new StripMotion();

    private FloatingWindows windows;
    private TerminalSession session;
    private View frame, title, actions, selection;
    private ImageView bubble, prompt;
    private TerminalBackgroundView wallpaper;
    private TextView label;
    private TerminalView terminal;
    private ViewPager toolbar;
    private ExtraKeysView extraKeys;
    private EditText input;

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
        wallpaper = findViewById(R.id.floating_wallpaper);
        wallpaper.useInWindow(this::updateStyle);
        prompt = findViewById(R.id.floating_prompt);
        label = findViewById(R.id.floating_label);
        actions = findViewById(R.id.floating_actions);
        selection = findViewById(R.id.floating_selection);
        terminal = findViewById(R.id.floating_terminal);
        toolbar = findViewById(R.id.floating_toolbar);
        LayoutInflater inflater = LayoutInflater.from(getContext());
        extraKeys = (ExtraKeysView) inflater.inflate(R.layout.view_terminal_toolbar_extra_keys, toolbar, false);
        View inputPage = inflater.inflate(R.layout.view_terminal_toolbar_text_input, toolbar, false);
        input = inputPage.findViewById(R.id.terminal_toolbar_text_input);
        setUpToolbar(extraKeys, inputPage);
        bubble = findViewById(R.id.floating_bubble);

        findViewById(R.id.floating_menu).setOnClickListener(v -> showMenu());
        findViewById(R.id.floating_minimize).setOnClickListener(v -> setMinimized(true));
        findViewById(R.id.floating_new).setOnClickListener(v -> windows.openNew(session));
        findViewById(R.id.floating_close).setOnClickListener(v -> windows.service.closeSessionTab(session));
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
    void open(FloatingWindows windows, TerminalSession session, int position, boolean fromTab) {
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
        disableMoveAnimation();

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
        boolean shrink = fromTab && animates();
        if (shrink) {
            int[] from = {area.left, area.top, area.width(), area.height()}, to = target();
            for (int i = 0; i < 4; i++) offsets[i].value = (from[i] - to[i]) / (float) dp(1000);
            // Nothing is laid out yet, so work out the final size of the terminal.
            int keys = toolbar.getVisibility() == VISIBLE ? toolbar.getLayoutParams().height : 0;
            terminal.holdSize(to[2] - 2 * dp(8), to[3] - getResources().getDimensionPixelSize(R.dimen.floating_title_height) - keys);
            staged = true;
            updateFrame();
        }
        updateParams();
        applied.copyFrom(params);
        manager.addView(this, params);
        if (shrink) {
            tickOnceDrawn();
        } else if (animates()) {
            frame.setAlpha(0f);
            frame.setScaleX(0.85f);
            frame.setScaleY(0.85f);
            // The first frame takes long, so only start once it is there.
            OneShotPreDrawListener.add(this, () -> postOnAnimation(() -> {
                if (!closing && !minimized) frame.animate().alpha(1f).scaleX(1f).scaleY(1f).withLayer()
                    .setDuration(OPEN_MS).setInterpolator(SessionTabBar.EASE);
            }));
        }
    }

    /** Otherwise the system slides the window to each new position, behind the finger. */
    @SuppressLint({"DiscouragedPrivateApi", "SoonBlockedPrivateApi"})
    private void disableMoveAnimation() {
        if (Build.VERSION.SDK_INT >= 34) {
            params.setCanPlayMoveAnimation(false);
            return;
        }
        try {
            Field flags = WindowManager.LayoutParams.class.getField("privateFlags");
            flags.setInt(params, flags.getInt(params) | 0x40); // PRIVATE_FLAG_NO_MOVE_ANIMATION
        } catch (ReflectiveOperationException | RuntimeException e) {
            // The window still works, only less smoothly.
        }
    }

    private void setUpToolbar(View... pages) {
        toolbar.setAdapter(new PagerAdapter() {
            @Override public int getCount() {
                return pages.length;
            }

            @Override public boolean isViewFromObject(@NonNull View view, @NonNull Object page) {
                return view == page;
            }

            @NonNull @Override public Object instantiateItem(@NonNull ViewGroup container, int position) {
                container.addView(pages[position]);
                return pages[position];
            }

            @Override public void destroyItem(@NonNull ViewGroup container, int position, @NonNull Object page) {
                container.removeView((View) page);
            }
        });
        toolbar.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override public void onPageSelected(int position) {
                focusPage();
            }
        });
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (session.isRunning()) {
                String text = input.getText().toString();
                session.write(text.isEmpty() ? "\r" : text);
            } else windows.service.removeTermuxSession(session);
            input.setText("");
            return true;
        });
    }

    private void focusPage() {
        if (toolbar.getCurrentItem() == 1 && toolbar.getVisibility() == VISIBLE) input.requestFocus();
        else terminal.requestFocus();
    }

    /** The text typed in the toolbar but not sent yet. */
    String draft() {
        return input.getText().toString();
    }

    void setDraft(String text) {
        if (text == null || text.isEmpty()) return;
        input.setText(text);
        input.setSelection(text.length());
        toolbar.setVisibility(VISIBLE);
        toolbar.setCurrentItem(1, false);
    }

    private void setUpExtraKeys(boolean show) {
        ExtraKeysInfo info = TermuxTerminalExtraKeys.readExtraKeysInfo(getContext(), properties);
        if (info == null || info.getMatrix().length == 0) {
            toolbar.setVisibility(GONE);
            return;
        }
        // Lower than in the app, as the window has less room.
        float row = 30 * getResources().getDisplayMetrics().density;
        toolbar.getLayoutParams().height =
            Math.round(row * info.getMatrix().length * properties.getTerminalToolbarHeightScaleFactor());
        extraKeys.setExtraKeysViewClient(new ExtraKeys(terminal));
        extraKeys.setButtonTextAllCaps(properties.shouldExtraKeysTextBeAllCaps());
        extraKeys.reload(info, row);
        toolbar.setVisibility(show ? VISIBLE : GONE);
        fitExtraKeys();
    }

    /** Keep the labels inside their keys in narrow windows. */
    private void fitExtraKeys() {
        if (extraKeys.getChildCount() == 0) return;
        float key = bounds.width / getResources().getDisplayMetrics().density / extraKeys.getColumnCount();
        float size = Math.max(6, Math.min(key * 0.23f, 12));
        for (int i = 0; i < extraKeys.getChildCount(); i++) {
            TextView button = (TextView) extraKeys.getChildAt(i);
            button.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
            button.setLetterSpacing(0);
        }
    }

    /** Close the window but leave the session alone. */
    void dismiss() {
        active = false;
        closing = true;
        removeCallbacks(tick);
        terminal.setTerminalCursorBlinkerState(false, true);
        if (!isAttachedToWindow()) return;
        if (!animates()) {
            manager.removeView(this);
            return;
        }
        applyParams();
        for (View view : new View[]{frame, bubble}) {
            view.setPivotX(view.getWidth() / 2f);
            view.setPivotY(view.getHeight() / 2f);
            view.animate().alpha(0f).scaleX(0.85f).scaleY(0.85f).withLayer().setDuration(CLOSE_MS).setInterpolator(SessionTabBar.EASE);
        }
        // Unlike the end of the animation, this also comes when the screen is off.
        postDelayed(() -> {
            if (isAttachedToWindow()) manager.removeView(this);
        }, CLOSE_MS + 20);
    }

    private static boolean animates() {
        return Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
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

    @SuppressWarnings("deprecation")
    private Rect screen() {
        if (Build.VERSION.SDK_INT >= 30) return manager.getCurrentWindowMetrics().getBounds();
        Point size = new Point();
        manager.getDefaultDisplay().getRealSize(size);
        return new Rect(0, 0, size.x, size.y);
    }

    /** Where the frame belongs, as x, y, width and height. */
    private int[] target() {
        return new int[]{bounds.x, bounds.shownTop(keyboardTop), bounds.width, bounds.shownHeight(keyboardTop)};
    }

    /** Where the frame is now. */
    private int[] shown() {
        int[] shown = target();
        for (int i = 0; i < 4; i++) shown[i] += Math.round(offsets[i].value * dp(1000));
        return shown;
    }

    private void updateParams() {
        int flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        // Otherwise the window would take the keys and the keyboard from the app below.
        if (!active || minimized) flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        if (closing) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        params.flags = flags;

        int[] shown = shown();
        int left, top;
        if (staged) {
            Rect screen = screen();
            params.x = left = screen.left;
            params.y = top = screen.top;
            params.width = screen.width();
            params.height = screen.height();
        } else if (minimized) {
            params.x = left = bubbleX;
            params.y = top = bubbleY;
            params.width = params.height = dp(BUBBLE_DP);
        } else {
            int border = bounds.snap == FloatingBounds.FREE ? dp(BORDER_DP) : 0;
            params.x = left = shown[0] - border;
            params.y = top = shown[1] - border;
            params.width = shown[2] + 2 * border;
            params.height = shown[3] + 2 * border;
        }
        if (!minimized || staged) place(frame, shown[0] - left, shown[1] - top, shown[2], shown[3]);
        if (minimized || staged) place(bubble, bubbleX - left, bubbleY - top, dp(BUBBLE_DP), dp(BUBBLE_DP));
    }

    private static void place(View view, int x, int y, int width, int height) {
        FrameLayout.LayoutParams layout = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (layout.leftMargin == x && layout.topMargin == y && layout.width == width && layout.height == height) return;
        layout.gravity = Gravity.TOP | Gravity.LEFT;
        layout.setMargins(x, y, 0, 0);
        layout.width = width;
        layout.height = height;
        view.setLayoutParams(layout);
    }

    private void applyParams() {
        updateParams();
        if (isAttachedToWindow() && applied.copyFrom(params) != 0) manager.updateViewLayout(this, params);
    }

    // Animations

    private void setStaged(boolean stage) {
        if (staged == stage) return;
        staged = stage;
        updateFrame();
        applyParams();
    }

    /** Change the bounds and let the frame spring to them from wherever it is now. */
    private void animate(Runnable change) {
        if (!animates() || minimized || closing || !isAttachedToWindow() || frame.getWidth() == 0) {
            change.run();
            updateFrame();
            applyParams();
            fitExtraKeys();
            return;
        }
        int[] from = shown();
        change.run();
        int[] to = target();
        boolean moves = false;
        for (int i = 0; i < 4; i++) {
            offsets[i].value = (from[i] - to[i]) / (float) dp(1000);
            moves |= from[i] != to[i];
        }
        if (!moves) {
            applyParams();
            return;
        }
        holdTerminal(to[2], to[3]);
        startTicking();
    }

    private void startTicking() {
        boolean moving = staged;
        setStaged(true);
        poseMorph();
        removeCallbacks(tick);
        lastTick = 0;
        if (moving) {
            postOnAnimation(tick);
            return;
        }
        tickOnceDrawn();
    }

    /** Growing the window takes a few frames, which would be missing from the animation. */
    private void tickOnceDrawn() {
        OneShotPreDrawListener.add(this, () -> {
            removeCallbacks(tick);
            postOnAnimation(tick);
        });
        // Nothing is drawn while the screen is off.
        postDelayed(tick, 150);
    }

    /** Let the frame shrink into the bubble, or grow out of it. */
    private void poseMorph() {
        float p = Math.max(0, Math.min(morph.value, 1));
        if (p == 0 && morph.atRest()) return;
        int[] shown = shown();
        float half = dp(BUBBLE_DP) / 2f;
        float frameX = shown[0] + shown[2] / 2f, frameY = shown[1] + shown[3] / 2f;
        float x = frameX + (bubbleX + half - frameX) * p, y = frameY + (bubbleY + half - frameY) * p;
        float small = 2 * half / Math.max(shown[2], shown[3]) * 1.3f;
        // Scale around the middle even before the frame is laid out.
        frame.setPivotX(shown[2] / 2f);
        frame.setPivotY(shown[3] / 2f);
        bubble.setPivotX(half);
        bubble.setPivotY(half);
        pose(frame, x - frameX, y - frameY, 1 + (small - 1) * p, 1 - Math.max(0, Math.min((p - 0.25f) / 0.6f, 1)));
        pose(bubble, x - bubbleX - half, y - bubbleY - half, 0.5f + 0.5f * p, Math.max(0, (p - 0.6f) / 0.4f));
    }

    private static void pose(View view, float x, float y, float scale, float alpha) {
        view.setTranslationX(x);
        view.setTranslationY(y);
        view.setScaleX(scale);
        view.setScaleY(scale);
        view.setAlpha(alpha);
    }

    private void holdTerminal(int frameWidth, int frameHeight) {
        terminal.holdSize(terminal.getWidth() + frameWidth - frame.getWidth(),
            terminal.getHeight() + frameHeight - frame.getHeight());
    }

    private void tick() {
        // A late frame must not end a drag that has begun since.
        if (closing || !staged || resizing != 0) return;
        long now = AnimationUtils.currentAnimationTimeMillis();
        float seconds = lastTick == 0 ? 0.008f : Math.min(now - lastTick, 32) / 1000f;
        lastTick = now;
        boolean atRest = true;
        for (StripMotion offset : offsets) {
            offset.step(seconds);
            atRest &= offset.atRest();
        }
        morph.step(seconds);
        if (atRest && morph.atRest()) settle();
        else {
            applyParams();
            poseMorph();
            postOnAnimation(tick);
        }
    }

    /** Shrink the window to the frame again. */
    private void settle() {
        removeCallbacks(tick);
        for (StripMotion offset : offsets) offset.jump();
        if (!morph.atRest() || frame.getLayerType() != LAYER_TYPE_NONE) {
            morph.jump();
            pose(frame, 0, 0, 1, 1);
            pose(bubble, 0, 0, 1, 1);
            frame.setLayerType(LAYER_TYPE_NONE, null);
            frame.setVisibility(minimized ? GONE : VISIBLE);
            bubble.setVisibility(minimized ? VISIBLE : GONE);
        }
        fitExtraKeys();
        setStaged(false);
        // Once the last layout is done.
        post(() -> {
            if (!staged) terminal.releaseSize();
            raiseWhenIdle();
        });
    }

    @Override protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        Rect area = area();
        bounds.setArea(area.left, area.top, area.right, area.bottom);
        moveBubble(bubbleX, bubbleY);
        applyParams();
        settle();
    }

    @Override public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        // The insets fit the new size of the window, which is only laid out later.
        removeCallbacks(readKeyboard);
        post(readKeyboard);
        return insets;
    }

    private void readKeyboard() {
        WindowInsetsCompat compat = ViewCompat.getRootWindowInsets(this);
        if (compat == null || closing) return;
        int top = keyboardTop;
        if (!active || minimized || !compat.isVisible(WindowInsetsCompat.Type.ime())) {
            top = FloatingBounds.NO_KEYBOARD;
        } else {
            // This is only the part of the window that is covered, so it is 0 after moving away.
            int covered = compat.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            int[] location = new int[2];
            getLocationOnScreen(location);
            if (covered > 0) top = location[1] + getHeight() - covered;
        }
        setKeyboardTop(top);
    }

    private void setKeyboardTop(int top) {
        // The finger decides while it holds an edge.
        if (top == keyboardTop || resizing != 0) return;
        animate(() -> keyboardTop = top);
    }

    void toggleMaximized() {
        animate(() -> bounds.snapTo(bounds.snap == FloatingBounds.FREE ? FloatingBounds.FULL : FloatingBounds.FREE));
    }

    /** The terminal is hidden rather than made smaller, so programs do not notice. */
    void setMinimized(boolean minimize) {
        if (minimized == minimize || closing) return;
        if (minimize) {
            terminal.stopTextSelectionMode();
            keyboard.hideSoftInputFromWindow(getWindowToken(), 0);
            windows.unfocus(this);
        }
        minimized = minimize;
        bubble.setContentDescription(getContext().getString(R.string.window_restore, name()));
        updateBlinker();
        morph.target = minimize ? 1 : 0;
        frame.animate().cancel();
        // Draw the text once and scale the picture. Scaled text would be drawn anew for every frame.
        frame.setLayerType(LAYER_TYPE_HARDWARE, null);
        if (!animates() || !isAttachedToWindow()) {
            settle();
            applyParams();
            return;
        }
        frame.setVisibility(VISIBLE);
        bubble.setVisibility(VISIBLE);
        // Turning around halfway keeps the speed.
        startTicking();
    }

    boolean isMoving() {
        return staged;
    }

    private void moveBubble(int x, int y) {
        Rect area = area();
        bubbleX = Math.max(area.left, Math.min(x, area.right - dp(BUBBLE_DP)));
        bubbleY = Math.max(area.top, Math.min(y, area.bottom - dp(BUBBLE_DP)));
    }

    // Focus

    void setActive(boolean active) {
        this.active = active;
        if (active) {
            // The font or theme may have been changed in the settings.
            terminal.setTypeface(TermuxTerminalSessionActivityClient.readTypeface());
            focusPage();
            // The keyboard may be open already, for the app below.
            requestApplyInsets();
        } else {
            keyboardWanted = false;
            terminal.stopTextSelectionMode();
            setKeyboardTop(FloatingBounds.NO_KEYBOARD);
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
        if (dragging || resizing != 0) return;
        if (isAttachedToWindow() && active && !staged && !menuOpen && !terminal.isSelectingText()) windows.raise(this);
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
            View target = input.hasFocus() ? input : terminal;
            target.requestFocus();
            keyboard.showSoftInput(target, 0);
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
                // Closing the window would interrupt this gesture.
                post(() -> windows.moveToTab(FloatingWindow.this));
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
                        else animate(() -> bounds.tearOff(downX));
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
                            animate(() -> {
                                bounds.moveTo(start.x, start.y);
                                bounds.snapTo(target);
                            });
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
        x -= frame.getLeft() - border;
        y -= frame.getTop() - border;
        int width = frame.getWidth() + 2 * border, height = frame.getHeight() + 2 * border;
        if (x < 0 || y < 0 || x >= width || y >= height) return 0;
        if (x >= border && y >= border && x < width - border && y < height - border) return 0;
        int edges = 0;
        if (x < corner) edges |= FloatingBounds.LEFT;
        else if (x >= width - corner) edges |= FloatingBounds.RIGHT;
        if (y < corner) edges |= FloatingBounds.TOP;
        else if (y >= height - corner) edges |= FloatingBounds.BOTTOM;
        return edges;
    }

    /** Only touches on the border arrive here. */
    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                resizing = edgesAt(event.getX(), event.getY());
                if (staged) settle();
                downX = event.getRawX();
                downY = event.getRawY();
                if (isKeyboardShown()) {
                    bounds.place(bounds.x, bounds.shownTop(keyboardTop), bounds.width, bounds.shownHeight(keyboardTop));
                }
                start = bounds.copy();
                break;
            case MotionEvent.ACTION_MOVE:
                if (resizing == 0) break;
                if (!staged) {
                    // Programs hear about the new size when the finger lets go.
                    terminal.holdSize(terminal.getWidth(), terminal.getHeight());
                    setStaged(true);
                }
                bounds.resize(start, resizing, Math.round(event.getRawX() - downX), Math.round(event.getRawY() - downY));
                applyParams();
                break;
            case MotionEvent.ACTION_UP:
                if (resizing != 0) windows.settings().edit()
                    .putInt("width", bounds.width).putInt("height", bounds.height).apply();
                endResize();
                break;
            case MotionEvent.ACTION_CANCEL:
                endResize();
                break;
        }
        return true;
    }

    private void endResize() {
        resizing = 0;
        if (staged) settle();
        requestApplyInsets();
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
        // One surface from the title to the keys, so that nothing cuts through the corners.
        int surface = ColorUtils.setAlphaComponent(background, 255);
        int text = active ? ink : ColorUtils.blendARGB(surface, ink, 0.6f);
        label.setTextColor(text);
        prompt.setColorFilter(active ? accent : text);
        for (int id : new int[]{R.id.floating_menu, R.id.floating_minimize, R.id.floating_new, R.id.floating_close})
            ((ImageButton) findViewById(id)).setColorFilter(text);
        ((TextView) findViewById(R.id.floating_copy)).setTextColor(accent);
        ((TextView) findViewById(R.id.floating_paste)).setTextColor(accent);
        // Keep the labels readable over a bright image. Those of the keys are always light.
        boolean image = wallpaper.getDrawable() != null;
        title.setBackgroundColor(image ? ColorUtils.setAlphaComponent(background, 130) : 0);
        toolbar.setBackgroundColor(image ? 0x73000000 : dark ? 0 : 0xff2a2d3a);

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
        // Snapped windows meet the edges of the screen, but only once they have arrived.
        float radius = bounds.snap == FloatingBounds.FREE || staged ? dp(16) : 0;
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(ColorUtils.setAlphaComponent(background, 255));
        shape.setCornerRadius(radius);
        frame.setBackground(shape);
        // Drawn over the content, so that the line stays whole around the corners.
        // It shows which window gets the keys.
        if (Build.VERSION.SDK_INT >= 23) {
            GradientDrawable outline = new GradientDrawable();
            outline.setCornerRadius(radius);
            outline.setStroke(dp(1.25f), active ? dark ? 0xccbba2ff : 0xcc6346c8 : dark ? 0x30ffffff : 0x30000000);
            frame.setForeground(outline);
        }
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
        add(popup, R.string.window_to_tab, () -> windows.moveToTab(this));
        add(popup, R.string.window_maximize, this::toggleMaximized);
        add(popup, R.string.window_paste, this::paste);
        add(popup, R.string.action_toggle_soft_keyboard, () -> toggleKeyboard(keyboardShown));
        if (extraKeys.getChildCount() > 0) add(popup, R.string.action_toggle_toolbar, () ->
            toolbar.setVisibility(toolbar.getVisibility() == VISIBLE ? GONE : VISIBLE));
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

    private final class SessionClient extends TermuxTerminalSessionClientBase {
        @Override public void onTextChanged(@NonNull TerminalSession changed) {
            // Also while minimized, to keep the scroll position valid.
            terminal.onScreenUpdated();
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
