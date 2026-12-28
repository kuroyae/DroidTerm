package com.termux.app.terminal;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.PorterDuff;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.renderscript.Allocation;
import android.renderscript.Element;
import android.renderscript.RenderScript;
import android.renderscript.ScriptIntrinsicBlur;
import android.util.AttributeSet;
import android.widget.ImageView;

import java.io.File;
import java.lang.ref.WeakReference;

/** A separate layer keeps blur and dimming off terminal text, selections and the cursor. */
public final class TerminalBackgroundView extends ImageView
        implements SharedPreferences.OnSharedPreferenceChangeListener {
    private final SharedPreferences prefs;
    private final Runnable reload = this::load;
    private volatile int generation;
    private Runnable wallpaperChanged;
    private boolean inWindow;
    private TerminalBackgroundView wallpaper;
    private final Matrix toolbarMatrix = new Matrix();

    public void useBehindToolbar(TerminalBackgroundView wallpaper) {
        this.wallpaper = wallpaper;
        setScaleType(ScaleType.MATRIX);
        // Let the terminal palette show through even without a wallpaper.
        setBackgroundColor(0x73000000);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        alignToolbar();
    }

    private void alignToolbar() {
        if (wallpaper == null || getDrawable() == null || wallpaper.getHeight() == 0) return;
        // Match ImageView.CENTER_CROP in the full wallpaper, then sample only the strip
        // at the toolbar's current position. Legacy blur may use a smaller bitmap.
        int width = getDrawable().getIntrinsicWidth(), height = getDrawable().getIntrinsicHeight();
        if (width <= 0 || height <= 0) return;
        float scale = Math.max(wallpaper.getWidth() / (float) width, wallpaper.getHeight() / (float) height);
        toolbarMatrix.setScale(scale, scale);
        toolbarMatrix.postTranslate(Math.round((wallpaper.getWidth() - width * scale) / 2f),
            Math.round((wallpaper.getHeight() - height * scale) / 2f) - getTop());
        setImageMatrix(toolbarMatrix);
    }

    /** Follow the size of a floating window, which changes for every frame while it is resized. */
    void useInWindow(Runnable onImageChanged) {
        inWindow = true;
        wallpaperChanged = onImageChanged;
    }

    /** Blurring while drawing is only cheap as long as the size stays the same. */
    private boolean blursWhileDrawing() {
        return Build.VERSION.SDK_INT >= 31 && !inWindow;
    }

    void useAsWallpaper(Runnable onImageChanged) {
        wallpaperChanged = onImageChanged;
        requestLayout();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        if (wallpaperChanged != null && !inWindow) {
            // The IME resizes the parent, but not the window configuration. Keep CENTER_CROP
            // anchored at the full window height and let the parent clip the hidden bottom.
            int windowHeight = Math.round(getResources().getConfiguration().screenHeightDp
                * getResources().getDisplayMetrics().density);
            heightSpec = MeasureSpec.makeMeasureSpec(
                Math.max(windowHeight, MeasureSpec.getSize(heightSpec)), MeasureSpec.EXACTLY);
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    private void showImage(Bitmap image) {
        boolean hadImage = getDrawable() != null;
        if (image == null) setImageDrawable(null);
        else setImageBitmap(image);
        alignToolbar();
        if (wallpaperChanged != null && hadImage != (image != null)) wallpaperChanged.run();
    }

    // Accessed only on WORKER. The preview and terminal can share the same decoded image.
    private static WeakReference<Bitmap> cached = new WeakReference<>(null);
    private static long cachedRevision;

    public TerminalBackgroundView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setScaleType(ScaleType.CENTER_CROP);
        prefs = TerminalBackground.settings(context);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        prefs.registerOnSharedPreferenceChangeListener(this);
        onSharedPreferenceChanged(prefs, null);
    }

    @Override protected void onDetachedFromWindow() {
        prefs.unregisterOnSharedPreferenceChangeListener(this);
        removeCallbacks(reload);
        generation++;
        // A floating window is attached again to raise it, and should not flash.
        if (!inWindow) setImageDrawable(null);
        super.onDetachedFromWindow();
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences settings, String key) {
        boolean source = key == null || TerminalBackground.SYSTEM.equals(key);
        if (source || TerminalBackground.DIM.equals(key)) {
            int dim = TerminalBackground.dim(getContext());
            if (wallpaper != null) dim = Math.max(dim, 45);
            setColorFilter(Color.argb(Math.round(dim * 2.55f), 0, 0, 0), PorterDuff.Mode.SRC_ATOP);
        }
        if (Build.VERSION.SDK_INT >= 31 && blursWhileDrawing() && (key == null || TerminalBackground.BLUR.equals(key))) {
            float radius = radiusPixels();
            setRenderEffect(radius == 0 ? null :
                RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
        }
        if (source || TerminalBackground.REVISION.equals(key)) {
            removeCallbacks(reload);
            load();
        } else if (!blursWhileDrawing() && TerminalBackground.BLUR.equals(key)) {
            removeCallbacks(reload);
            postDelayed(reload, 90);
        }
    }

    private float radiusPixels() {
        int radius = prefs.getInt(TerminalBackground.BLUR, 0);
        if (wallpaper != null) radius = Math.max(radius, 14);
        return radius * getResources().getDisplayMetrics().density;
    }

    private void load() {
        int request = ++generation;
        Context app = getContext().getApplicationContext();
        float radius = radiusPixels();
        TerminalBackground.WORKER.execute(() -> {
            if (request != generation) return;
            Bitmap image;
            try {
                if (prefs.getBoolean(TerminalBackground.SYSTEM, false)) {
                    // The window shows the device wallpaper. Keep the image in case it is turned off.
                    TerminalBackground.MAIN.post(() -> {
                        if (request == generation) showImage(null);
                    });
                    return;
                }
                long revision = prefs.getLong(TerminalBackground.REVISION, 0);
                image = cachedRevision == revision ? cached.get() : null;
                if (image == null) {
                    File file = TerminalBackground.image(app);
                    image = file.isFile() ? BitmapFactory.decodeFile(file.getPath()) : null;
                    cachedRevision = revision;
                    cached = new WeakReference<>(image);
                }
                if (image != null && !blursWhileDrawing() && radius > 0)
                    image = legacyBlur(app, image, radius);
            } catch (RuntimeException | OutOfMemoryError error) {
                image = null;
            }
            Bitmap result = image;
            TerminalBackground.MAIN.post(() -> {
                if (request == generation) showImage(result);
            });
        });
    }

    // RenderScript supports radii up to 25 pixels. Scale down first for larger radii.
    @SuppressWarnings("deprecation")
    private static Bitmap legacyBlur(Context context, Bitmap source, float radius) {
        float scale = Math.min(0.5f, 25f / radius);
        Bitmap small = Bitmap.createScaledBitmap(source,
            Math.max(1, Math.round(source.getWidth() * scale)),
            Math.max(1, Math.round(source.getHeight() * scale)), true);
        Bitmap result = Bitmap.createBitmap(small.getWidth(), small.getHeight(), Bitmap.Config.ARGB_8888);
        RenderScript rs = RenderScript.create(context);
        try {
            Allocation input = Allocation.createFromBitmap(rs, small);
            Allocation output = Allocation.createFromBitmap(rs, result);
            ScriptIntrinsicBlur blur = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs));
            blur.setRadius(Math.min(25f, radius * scale));
            blur.setInput(input);
            blur.forEach(output);
            output.copyTo(result);
            blur.destroy();
            input.destroy();
            output.destroy();
            return result;
        } finally {
            rs.destroy();
        }
    }
}
