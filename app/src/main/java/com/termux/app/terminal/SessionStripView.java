package com.termux.app.terminal;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.view.animation.AnimationUtils;
import android.widget.FrameLayout;

import androidx.core.graphics.ColorUtils;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TextStyle;
import com.termux.view.TerminalPreview;
import com.termux.view.TerminalView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Sessions side by side on one horizontal strip, as in the niri compositor. The strip stands in for
 * the terminal while it moves or is zoomed out to the overview. The terminal keeps the input focus
 * throughout, and is shown again once the strip comes to rest.
 */
public final class SessionStripView extends FrameLayout {
    interface Listener {
        void select(TerminalSession session);
        boolean showMenu(View anchor, TerminalSession session);
        void close(TerminalSession session);
        void move(TerminalSession session, int index);
        String name(TerminalSession session);
    }

    private static final class Card {
        final TerminalSession session;
        final TerminalPreview preview;
        /** Distance from its place in the strip, in places. */
        final StripMotion slide = new StripMotion();
        /** Height above the strip as a fraction of the card, negative upwards. */
        final StripMotion lift = new StripMotion();

        Card(TerminalSession session, TerminalPreview preview) {
            this.session = session;
            this.preview = preview;
        }
    }

    private enum Drag { NONE, STRIP, LIFT, MOVE }

    private static final float OVERVIEW_SCALE = 0.6f;
    private static final float HELD_SCALE = 1.04f;
    private static final int CLOSE_COLOR = 0xffff5c5c;
    private final float dp;
    private final int touchSlop;
    /** The session in the middle of the view, as a fractional index. */
    private final StripMotion position = new StripMotion();
    /** 0 at full size, 1 in the overview. */
    private final StripMotion zoom = new StripMotion();
    private final List<TerminalSession> sessions = new ArrayList<>();
    private final Map<TerminalSession, Card> cards = new HashMap<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF frame = new RectF();
    private final ViewOutlineProvider corners;
    private final Runnable tick = this::tick;
    private TerminalView terminal;
    private Listener listener;
    private TerminalSession selected;
    private boolean active, overview, dragging, ticking;
    private long lastFrame;
    /** Where the drag would be without resistance at the ends. */
    private float dragPosition;
    private int dragStart;
    private int ink, accent, backdrop;
    private boolean wallpaper;

    private VelocityTracker velocity;
    private boolean touching;
    private Drag drag = Drag.NONE;
    /** The card under the finger, and the one picked up by holding it. */
    private Card pressed, held;
    private float downX, downY, lastX, lastY;

    public SessionStripView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setWillNotDraw(false);
        ring.setStyle(Paint.Style.STROKE);
        title.setTextSize(13 * getResources().getDisplayMetrics().scaledDensity);
        title.setTextAlign(Paint.Align.CENTER);
        corners = new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius());
            }
        };
    }

    void attach(TerminalView terminal, Listener listener) {
        this.terminal = terminal;
        this.listener = listener;
    }

    void style(int ink, int accent, int backdrop, boolean wallpaper) {
        this.ink = ink;
        this.accent = accent;
        this.backdrop = backdrop;
        this.wallpaper = wallpaper;
        if (active) invalidate();
    }

    /** Take over the order of the tabs, and slide to the current session if it changed. */
    void sync(List<TerminalSession> order, TerminalSession current) {
        int before = sessions.indexOf(selected), now = order.indexOf(selected);
        boolean moved = selected != current && now >= 0;
        selected = current;
        List<TerminalSession> old = new ArrayList<>(sessions);
        sessions.clear();
        sessions.addAll(order);
        if (sessions.isEmpty() || current == null) {
            overview = false;
            finish();
        } else if (active) {
            // Stay on the same session when tabs before it come, go or move. While a card is being
            // moved the view stays put instead, so that the card remains under the finger.
            int shift = before >= 0 && now >= 0 && held == null ? now - before : 0;
            position.value += shift;
            dragPosition += shift;
            dragStart += shift;
            // Let every other card slide to its new place from where it is.
            for (Card card : cards.values()) {
                int from = old.indexOf(card.session), to = sessions.indexOf(card.session);
                if (from >= 0 && to >= 0) card.slide.value += from - to + shift;
            }
            syncCards();
            settle();
        } else if (moved && canSlide()) {
            position.value = now;
            position.velocity = 0;
            activate();
            settle();
        }
    }

    void output(TerminalSession session) {
        Card card = cards.get(session);
        if (card != null) card.preview.invalidate();
    }

    boolean isOverview() {
        return overview;
    }

    void setOverview(boolean show) {
        if (overview == show || show && (selected == null || !isLaidOut())) return;
        overview = show;
        if (show) {
            terminal.stopTextSelectionMode();
            if (!active) {
                position.value = sessions.indexOf(selected);
                position.velocity = 0;
                activate();
            }
        } else {
            // Typing can close the overview under a finger.
            endDrag(0);
            forgetTouch();
        }
        settle();
    }

    boolean beginDrag() {
        if (dragging || selected == null || !isLaidOut()) return dragging;
        if (!active) {
            position.value = sessions.indexOf(selected);
            activate();
        }
        dragging = true;
        dragPosition = position.value;
        dragStart = sessions.indexOf(selected);
        position.velocity = 0;
        return true;
    }

    void dragBy(float dx) {
        if (!dragging) return;
        dragPosition -= dx / stride();
        position.value = StripMotion.rubberBand(dragPosition, sessions.size());
        place();
    }

    /** @param speed Of the finger, in pixels per second. */
    void endDrag(float speed) {
        if (!dragging) return;
        dragging = false;
        position.velocity = -speed / stride();
        TerminalSession target = sessions.get(StripMotion.snap(position.value, position.velocity,
            overview ? -1 : dragStart, sessions.size()));
        // Switch now, so that anything typed while the strip settles reaches the new session.
        if (target != selected) listener.select(target);
        settle();
    }

    private boolean canSlide() {
        return isLaidOut() && terminal.isShown() && animationsEnabled();
    }

    private static boolean animationsEnabled() {
        return Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
    }

    private void activate() {
        active = true;
        // Unlike hiding the terminal, this keeps its focus and the keyboard.
        terminal.setAlpha(0f);
        setVisibility(VISIBLE);
        syncCards();
    }

    private void finish() {
        removeCallbacks(tick);
        active = dragging = ticking = false;
        forgetTouch();
        zoom.target = 0;
        zoom.jump();
        cards.clear();
        removeAllViews();
        setVisibility(INVISIBLE);
        terminal.setAlpha(1f);
    }

    private void forgetTouch() {
        touching = false;
        drag = Drag.NONE;
        held = pressed = null;
        if (velocity != null) velocity.recycle();
        velocity = null;
    }

    private void settle() {
        if (!active) return;
        zoom.target = overview ? 1 : 0;
        position.target = sessions.indexOf(selected);
        if (!animationsEnabled()) {
            zoom.jump();
            if (!dragging && held == null) position.jump();
            for (Card card : cards.values()) {
                if (card != held) card.slide.jump();
                if (drag != Drag.LIFT || card != pressed) card.lift.jump();
            }
        }
        place();
        if (ticking) return;
        ticking = true;
        lastFrame = AnimationUtils.currentAnimationTimeMillis();
        postOnAnimation(tick);
    }

    private void tick() {
        long now = AnimationUtils.currentAnimationTimeMillis();
        float seconds = Math.min(64, now - lastFrame) / 1000f;
        lastFrame = now;
        zoom.step(seconds);
        boolean moving = !zoom.atRest();
        if (drag == Drag.MOVE) {
            scrollAtEdge(seconds);
            moving = true;
        } else if (!dragging && held == null) {
            position.step(seconds);
            moving |= !position.atRest();
        }
        for (Card card : cards.values()) {
            if (card != held) {
                card.slide.step(seconds);
                moving |= !card.slide.atRest();
            }
            if (drag != Drag.LIFT || card != pressed) {
                card.lift.step(seconds);
                moving |= !card.lift.atRest();
            }
        }
        place();
        if (moving) {
            postOnAnimation(tick);
            return;
        }
        ticking = false;
        if (!dragging && !overview) finish();
    }

    /** Keep a moved card under the finger while the strip runs past below it. */
    private void scrollAtEdge(float seconds) {
        float edge = getWidth() * 0.15f;
        float push = lastX < edge ? lastX / edge - 1 : Math.max(0, 1 - (getWidth() - lastX) / edge);
        float to = Math.max(0, Math.min(sessions.size() - 1, position.value + Math.max(-1, push) * 4 * seconds));
        held.slide.value += to - position.value;
        position.value = to;
        reorder();
    }

    /** Swap places once the held card is clearly past the middle of the next one. */
    private void reorder() {
        if (Math.abs(held.slide.value) < 0.6f) return;
        int index = sessions.indexOf(held.session) + Math.round(held.slide.value);
        listener.move(held.session, Math.max(0, Math.min(sessions.size() - 1, index)));
    }

    private void release() {
        Card card = held;
        held = null;
        // The view did not follow the selection during the move. Bring the dropped card to the middle.
        if (card.session != selected) listener.select(card.session);
        settle();
    }

    private void syncCards() {
        for (TerminalSession session : new ArrayList<>(cards.keySet())) {
            if (sessions.contains(session)) continue;
            Card card = cards.remove(session);
            removeView(card.preview);
            if (card == held) held = null;
            if (card == pressed) pressed = null;
            if (held == null && drag == Drag.MOVE || pressed == null && drag == Drag.LIFT) drag = Drag.NONE;
        }
        for (TerminalSession session : sessions) {
            Card card = cards.get(session);
            if (card == null) {
                card = createCard(session);
                cards.put(session, card);
                addView(card.preview, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            }
            card.preview.setContentDescription(listener.name(session));
        }
    }

    private Card createCard(TerminalSession session) {
        TerminalPreview preview = new TerminalPreview(getContext(), terminal, session);
        Card card = new Card(session, preview);
        preview.setOutlineProvider(corners);
        preview.setOnClickListener(v -> {
            if (session != selected) listener.select(session);
            setOverview(false);
        });
        preview.setOnLongClickListener(v -> {
            // Accessibility services and mice ask for the menu without holding a finger down.
            if (velocity == null) return listener.showMenu(v, session);
            if (overview && drag == Drag.NONE) {
                held = card;
                place();
            }
            return true;
        });
        // Clickable views can take the focus from the terminal.
        preview.setFocusable(false);
        return card;
    }

    private float scale() {
        return 1 - (1 - OVERVIEW_SCALE) * zoom.value;
    }

    private float stride() {
        return (getWidth() + 16 * dp) * scale();
    }

    private float radius() {
        return 14 * dp;
    }

    /** Only move the previews. Their recorded drawing is reused until the session prints something. */
    private void place() {
        float scale = scale(), stride = stride();
        for (int i = 0; i < sessions.size(); i++) {
            Card card = cards.get(sessions.get(i));
            if (card == null) continue;
            TerminalPreview preview = card.preview;
            float x = (i - position.value + card.slide.value) * stride;
            preview.setTranslationX(x);
            preview.setTranslationY(card.lift.value * getHeight() * scale);
            float grown = card == held ? scale * HELD_SCALE : scale;
            preview.setScaleX(grown);
            preview.setScaleY(grown);
            // Raise it above its neighbours, and hide their text behind it.
            preview.setTranslationZ(card == held ? 8 * dp : 0);
            preview.setBackgroundColor(card == held ? background(card.session) : Color.TRANSPARENT);
            preview.setClipToOutline(zoom.value > 0);
            preview.setVisibility(Math.abs(x) < getWidth() * (1 + scale) / 2 ? VISIBLE : INVISIBLE);
        }
        invalidate();
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (active) place();
    }

    @Override protected void onDetachedFromWindow() {
        overview = false;
        if (active) finish();
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!active) return;
        float shown = Math.max(0, Math.min(1, zoom.value));
        // The wallpaper stays still behind the strip and dims in the overview.
        canvas.drawColor(wallpaper ? Color.argb(Math.round(110 * shown), 0, 0, 0) : backdrop);
        for (int i = 0; i < sessions.size(); i++) {
            Card card = cards.get(sessions.get(i));
            if (card != null && card != held) drawCard(canvas, card, i, shown);
        }
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        // The frame of the held card goes on top of its neighbours. The preview fills it in.
        if (held != null) drawCard(canvas, held, sessions.indexOf(held.session), Math.max(0, Math.min(1, zoom.value)));
    }

    private void drawCard(Canvas canvas, Card card, int index, float shown) {
        float scale = scale() * (card == held ? HELD_SCALE : 1), w = getWidth() * scale, h = getHeight() * scale;
        float radius = radius() * scale * Math.min(1, shown * 4);
        float x = getWidth() / 2f + (index - position.value + card.slide.value) * stride();
        float y = getHeight() * (0.5f + card.lift.value * scale());
        if (x + w / 2 < 0 || x - w / 2 > getWidth()) return;
        frame.set(x - w / 2, y - h / 2, x + w / 2, y + h / 2);
        if (card != held) {
            int background = background(card.session);
            fill.setColor(wallpaper ? ColorUtils.setAlphaComponent(background, Math.round(170 * shown)) : background);
            canvas.drawRoundRect(frame, radius, radius, fill);
        }
        if (shown == 0) return;

        boolean focused = card == held || held == null && card.session == focused();
        boolean closing = drag == Drag.LIFT && card == pressed && StripMotion.closes(card.lift.value, 0);
        float stroke = (focused || closing ? 3 : 1) * dp;
        ring.setStrokeWidth(stroke);
        ring.setColor(ColorUtils.setAlphaComponent(closing ? CLOSE_COLOR : focused ? accent : ink,
            Math.round((focused || closing ? 255 : 50) * shown)));
        frame.inset(-stroke / 2, -stroke / 2);
        canvas.drawRoundRect(frame, radius + stroke / 2, radius + stroke / 2, ring);

        title.setTypeface(focused ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        title.setColor(ColorUtils.setAlphaComponent(wallpaper ? Color.WHITE : ink, Math.round((focused ? 255 : 170) * shown)));
        CharSequence name = TextUtils.ellipsize(listener.name(card.session), title, w, TextUtils.TruncateAt.END);
        canvas.drawText(name, 0, name.length(), x, frame.top - 10 * dp, title);
    }

    private TerminalSession focused() {
        return sessions.get(Math.max(0, Math.min(sessions.size() - 1, Math.round(position.value))));
    }

    private static int background(TerminalSession session) {
        TerminalEmulator emulator = session.getEmulator();
        return emulator == null ? 0xff101216 : emulator.mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND];
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        // Outside the overview the terminal below takes the touches, even while the strip settles.
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) touching = overview;
        return touching && super.dispatchTouchEvent(e);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        return track(e);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        boolean tap = e.getActionMasked() == MotionEvent.ACTION_UP && drag == Drag.NONE;
        track(e);
        if (tap) performClick();
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        setOverview(false);
        return true;
    }

    /** @return Whether the gesture belongs to the strip rather than to the card under the finger. */
    private boolean track(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (velocity == null) velocity = VelocityTracker.obtain();
            velocity.clear();
            drag = Drag.NONE;
            held = null;
            downX = lastX = e.getX();
            downY = lastY = e.getY();
            pressed = cardAt(downX, downY);
        }
        if (velocity == null) return false;
        velocity.addMovement(e);
        if (action == MotionEvent.ACTION_MOVE) {
            if (drag == Drag.NONE) startDrag(e.getX(), e.getY());
            follow(e.getX() - lastX, e.getY() - lastY);
            lastX = e.getX();
            lastY = e.getY();
            if (drag == Drag.MOVE) reorder();
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            // Follow the finger that is left without jumping to it.
            int left = e.getActionIndex() == 0 ? 1 : 0;
            downX = lastX = e.getX(left);
            downY = lastY = e.getY(left);
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            velocity.computeCurrentVelocity(1000);
            int finger = e.getPointerId(0);
            boolean up = action == MotionEvent.ACTION_UP;
            float vx = up ? velocity.getXVelocity(finger) : 0, vy = up ? velocity.getYVelocity(finger) : 0;
            velocity.recycle();
            velocity = null;
            drop(vx, vy, up);
        }
        return drag != Drag.NONE;
    }

    private Card cardAt(float x, float y) {
        float w = getWidth() * scale() / 2, h = getHeight() * scale() / 2;
        for (Card card : cards.values()) {
            float cx = getWidth() / 2f + card.preview.getTranslationX(), cy = getHeight() / 2f + card.preview.getTranslationY();
            if (Math.abs(x - cx) <= w && Math.abs(y - cy) <= h) return card;
        }
        return null;
    }

    private void startDrag(float x, float y) {
        float dx = Math.abs(x - downX), dy = Math.abs(y - downY);
        if (Math.max(dx, dy) <= touchSlop) return;
        if (held != null) drag = Drag.MOVE;
        else if (dx >= dy) drag = beginDrag() ? Drag.STRIP : Drag.NONE;
        else if (y < downY && pressed != null) drag = Drag.LIFT;
        if (drag == Drag.NONE) return;
        lastX = x;
        lastY = y;
        settle();
    }

    private void follow(float dx, float dy) {
        if (drag == Drag.STRIP) {
            dragBy(dx);
        } else if (drag == Drag.LIFT) {
            boolean closing = StripMotion.closes(pressed.lift.value, 0);
            pressed.lift.value = Math.min(0, pressed.lift.value + dy / (getHeight() * scale()));
            if (closing != StripMotion.closes(pressed.lift.value, 0))
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            place();
        } else if (drag == Drag.MOVE) {
            held.slide.value += dx / stride();
            place();
        }
    }

    private void drop(float vx, float vy, boolean up) {
        Drag ended = drag;
        Card card = pressed, menu = up && ended == Drag.NONE ? held : null;
        drag = Drag.NONE;
        pressed = null;
        if (ended == Drag.STRIP) {
            endDrag(vx);
        } else if (ended == Drag.LIFT) {
            card.lift.velocity = vy / (getHeight() * scale());
            boolean close = up && StripMotion.closes(card.lift.value, card.lift.velocity);
            // The card comes back unless it closes at once, as a running shell asks first.
            settle();
            if (close) listener.close(card.session);
        } else if (ended == Drag.MOVE) {
            release();
        } else if (held != null) {
            held = null;
            settle();
        }
        if (menu != null) listener.showMenu(menu.preview, menu.session);
    }
}
