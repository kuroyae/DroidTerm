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
        String name(TerminalSession session);
    }

    private static final float OVERVIEW_SCALE = 0.6f;
    private final float dp;
    private final int touchSlop;
    /** The session in the middle of the view, as a fractional index. */
    private final StripMotion position = new StripMotion();
    /** 0 at full size, 1 in the overview. */
    private final StripMotion zoom = new StripMotion();
    private final List<TerminalSession> sessions = new ArrayList<>();
    private final Map<TerminalSession, TerminalPreview> previews = new HashMap<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF card = new RectF();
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
    private boolean touching, grabbed;
    private float downX, lastX;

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
        sessions.clear();
        sessions.addAll(order);
        if (sessions.isEmpty() || current == null) {
            overview = false;
            finish();
        } else if (active) {
            // Stay on the same session when tabs before it come, go or get pinned.
            if (before >= 0 && now >= 0) {
                position.value += now - before;
                dragPosition += now - before;
                dragStart += now - before;
            }
            syncPreviews();
            settle();
        } else if (moved && canSlide()) {
            position.value = now;
            position.velocity = 0;
            activate();
            settle();
        }
    }

    void output(TerminalSession session) {
        View preview = previews.get(session);
        if (preview != null) preview.invalidate();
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
        syncPreviews();
    }

    private void finish() {
        removeCallbacks(tick);
        active = dragging = ticking = false;
        zoom.target = 0;
        zoom.jump();
        previews.clear();
        removeAllViews();
        setVisibility(INVISIBLE);
        terminal.setAlpha(1f);
    }

    private void settle() {
        if (!active) return;
        zoom.target = overview ? 1 : 0;
        if (!dragging) position.target = sessions.indexOf(selected);
        if (!animationsEnabled()) {
            zoom.jump();
            if (!dragging) position.jump();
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
        if (!dragging) position.step(seconds);
        place();
        if (!zoom.atRest() || !dragging && !position.atRest()) {
            postOnAnimation(tick);
            return;
        }
        ticking = false;
        if (!dragging && !overview) finish();
    }

    private void syncPreviews() {
        for (TerminalSession session : new ArrayList<>(previews.keySet())) {
            if (!sessions.contains(session)) removeView(previews.remove(session));
        }
        for (TerminalSession session : sessions) {
            TerminalPreview preview = previews.get(session);
            if (preview == null) {
                preview = new TerminalPreview(getContext(), terminal, session);
                preview.setOutlineProvider(corners);
                preview.setOnClickListener(v -> {
                    if (session != selected) listener.select(session);
                    setOverview(false);
                });
                preview.setOnLongClickListener(v -> listener.showMenu(v, session));
                // Clickable views can take the focus from the terminal.
                preview.setFocusable(false);
                previews.put(session, preview);
                addView(preview, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            }
            preview.setContentDescription(listener.name(session));
        }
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
            TerminalPreview preview = previews.get(sessions.get(i));
            if (preview == null) continue;
            float x = (i - position.value) * stride;
            preview.setTranslationX(x);
            preview.setScaleX(scale);
            preview.setScaleY(scale);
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
        float scale = scale(), w = getWidth() * scale, h = getHeight() * scale;
        float radius = radius() * scale * Math.min(1, shown * 4);
        int middle = Math.max(0, Math.min(sessions.size() - 1, Math.round(position.value)));
        for (int i = 0; i < sessions.size(); i++) {
            TerminalSession session = sessions.get(i);
            float x = getWidth() / 2f + (i - position.value) * stride();
            if (x + w / 2 < 0 || x - w / 2 > getWidth()) continue;
            card.set(x - w / 2, (getHeight() - h) / 2, x + w / 2, (getHeight() + h) / 2);
            TerminalEmulator emulator = session.getEmulator();
            int background = emulator == null ? 0xff101216 :
                emulator.mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND];
            fill.setColor(wallpaper ? ColorUtils.setAlphaComponent(background, Math.round(170 * shown)) : background);
            canvas.drawRoundRect(card, radius, radius, fill);
            if (shown == 0) continue;

            boolean focused = i == middle;
            float stroke = (focused ? 3 : 1) * dp;
            ring.setStrokeWidth(stroke);
            ring.setColor(ColorUtils.setAlphaComponent(focused ? accent : ink, Math.round((focused ? 255 : 50) * shown)));
            card.inset(-stroke / 2, -stroke / 2);
            canvas.drawRoundRect(card, radius + stroke / 2, radius + stroke / 2, ring);

            title.setTypeface(focused ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            title.setColor(ColorUtils.setAlphaComponent(wallpaper ? Color.WHITE : ink, Math.round((focused ? 255 : 170) * shown)));
            CharSequence name = TextUtils.ellipsize(listener.name(session), title, w, TextUtils.TruncateAt.END);
            canvas.drawText(name, 0, name.length(), x, card.top - 10 * dp, title);
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        // Outside the overview the terminal below takes the touches, even while the strip settles.
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) touching = overview;
        return touching && super.dispatchTouchEvent(e);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        return drag(e);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        boolean wasGrabbed = grabbed;
        drag(e);
        if (e.getActionMasked() == MotionEvent.ACTION_UP && !wasGrabbed) performClick();
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        setOverview(false);
        return true;
    }

    private boolean drag(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (velocity == null) velocity = VelocityTracker.obtain();
            velocity.clear();
            grabbed = false;
            downX = lastX = e.getX();
        }
        if (velocity == null) return false;
        velocity.addMovement(e);
        if (action == MotionEvent.ACTION_MOVE) {
            if (!grabbed && Math.abs(e.getX() - downX) > touchSlop) {
                grabbed = beginDrag();
                lastX = e.getX();
            }
            if (grabbed) dragBy(e.getX() - lastX);
            lastX = e.getX();
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            // Follow the finger that is left without jumping to it.
            downX = lastX = e.getX(e.getActionIndex() == 0 ? 1 : 0);
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            velocity.computeCurrentVelocity(1000);
            float speed = action == MotionEvent.ACTION_UP ? velocity.getXVelocity(e.getPointerId(0)) : 0;
            velocity.recycle();
            velocity = null;
            if (grabbed) endDrag(speed);
            grabbed = false;
        }
        return grabbed;
    }
}
