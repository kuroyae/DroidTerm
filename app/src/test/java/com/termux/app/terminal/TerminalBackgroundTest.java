package com.termux.app.terminal;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.view.View;
import android.widget.FrameLayout;
import android.net.Uri;
import android.os.Looper;
import android.widget.ImageView;
import android.widget.RelativeLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 27, manifest = Config.NONE)
public class TerminalBackgroundTest {
    private final Context context = RuntimeEnvironment.getApplication();

    private void importImage(int width, int height) throws Exception {
        Uri uri = Uri.parse("content://test/image");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            .compress(Bitmap.CompressFormat.PNG, 100, bytes);
        shadowOf(context.getContentResolver()).registerInputStreamSupplier(uri,
            () -> new ByteArrayInputStream(bytes.toByteArray()));
        replace(uri);
    }

    private void replace(Uri uri) throws Exception {
        TerminalBackground.replace(context, uri);
        TerminalBackground.WORKER.submit(() -> {}).get(10, TimeUnit.SECONDS);
    }

    @Test public void importSamplesLargeImagesAndCanReplaceAndRemove() throws Exception {
        importImage(4096, 64);
        String path = TerminalBackground.image(context).getPath();
        Bitmap image = BitmapFactory.decodeFile(path);
        assertNotNull(image);
        assertEquals(2048, image.getWidth());
        assertEquals(32, image.getHeight());
        importImage(50, 80);
        assertEquals(80, BitmapFactory.decodeFile(path).getHeight());
        replace(null);
        assertFalse(TerminalBackground.image(context).exists());
    }

    @Test @Config(sdk = 33)
    public void toolbarFollowsWallpaperAsKeyboardMovesAndToolbarHides() throws Exception {
        RelativeLayout root = new RelativeLayout(context);
        TerminalBackgroundView wallpaper = new TerminalBackgroundView(context, null);
        TerminalBackgroundView strip = new TerminalBackgroundView(context, null);
        wallpaper.useAsWallpaper(() -> {});
        strip.useBehindToolbar(wallpaper);
        View keys = new View(context);
        keys.setId(View.generateViewId());
        RelativeLayout.LayoutParams row = new RelativeLayout.LayoutParams(-1, 60);
        row.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        RelativeLayout.LayoutParams behind = new RelativeLayout.LayoutParams(-1, 0);
        behind.addRule(RelativeLayout.ALIGN_TOP, keys.getId());
        behind.addRule(RelativeLayout.ALIGN_BOTTOM, keys.getId());
        root.addView(wallpaper, new RelativeLayout.LayoutParams(-1, -1));
        root.addView(strip, behind);
        root.addView(keys, row);
        wallpaper.onAttachedToWindow();
        strip.onAttachedToWindow();
        try {
            importImage(640, 360);
            flushUpdates();
            assertNotNull(strip.getDrawable());
            for (int height : new int[] { 400, 240, 400, 0 }) {
                if (height == 0) keys.setVisibility(View.GONE);
                root.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(Math.max(200, height), View.MeasureSpec.EXACTLY));
                root.layout(0, 0, 300, Math.max(200, height));
                assertEquals(height == 0 ? 0 : 60, strip.getHeight());
                if (height == 0) break;
                assertEquals(height - 60, strip.getTop());
                Matrix expected = new Matrix(wallpaper.getImageMatrix());
                expected.postTranslate(0, -strip.getTop());
                assertEquals(expected, strip.getImageMatrix());
            }
            replace(null);
            flushUpdates();
            assertNull(strip.getDrawable());
        } finally {
            strip.onDetachedFromWindow();
            wallpaper.onDetachedFromWindow();
        }
    }

    @Test @Config(sdk = 33)
    public void keyboardAndTabChangesKeepWallpaperFraming() {
        FrameLayout viewport = new FrameLayout(context);
        TerminalBackgroundView wallpaper = new TerminalBackgroundView(context, null);
        wallpaper.useAsWallpaper(() -> {});
        wallpaper.setImageBitmap(Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888));
        viewport.addView(wallpaper);
        int full = Math.round(context.getResources().getConfiguration().screenHeightDp
            * context.getResources().getDisplayMetrics().density);
        assertTrue(full > 0);
        Matrix initial = null;
        // Start with the keyboard already open, dismiss it, then show it again.
        for (int height : new int[] { full / 2, full, full - 36, full / 3 }) {
            viewport.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            viewport.layout(0, 0, 300, height);
            assertEquals(height, viewport.getHeight());
            assertEquals(0, wallpaper.getTop());
            assertEquals(full, wallpaper.getHeight());
            if (initial == null) initial = new Matrix(wallpaper.getImageMatrix());
            assertEquals(initial, wallpaper.getImageMatrix());
        }
    }

    @Test @Config(sdk = 33)
    public void viewingAndRemovingAnImageUpdatesBothLayers() throws Exception {
        TerminalBackgroundView terminal = new TerminalBackgroundView(context, null);
        TerminalBackgroundView preview = new TerminalBackgroundView(context, null);
        int[] changes = { 0 };
        terminal.useAsWallpaper(() -> changes[0]++);
        terminal.onAttachedToWindow();
        preview.onAttachedToWindow();
        try {
            importImage(50, 80);
            flushUpdates();
            assertNotNull(terminal.getDrawable());
            assertNotNull(preview.getDrawable());
            assertEquals(ImageView.ScaleType.CENTER_CROP, terminal.getScaleType());
            Object initial = terminal.getColorFilter();
            TerminalBackground.settings(context).edit().putInt(TerminalBackground.DIM, 80)
                .putInt(TerminalBackground.BLUR, 8).apply();
            flushUpdates();
            assertNotEquals(initial, terminal.getColorFilter());
            replace(null);
            flushUpdates();
            assertNull(terminal.getDrawable());
            assertNull(preview.getDrawable());
            assertEquals(2, changes[0]);
        } finally {
            terminal.onDetachedFromWindow();
            preview.onDetachedFromWindow();
        }
    }

    @Test @Config(sdk = 33)
    public void floatingWindowFitsTheImageAndKeepsItWhenRaised() throws Exception {
        TerminalBackgroundView window = new TerminalBackgroundView(context, null);
        window.useInWindow(() -> {});
        window.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY));
        assertEquals(200, window.getMeasuredHeight());
        window.onAttachedToWindow();
        importImage(50, 80);
        flushUpdates();
        assertNotNull(window.getDrawable());
        window.onDetachedFromWindow();
        assertNotNull(window.getDrawable());
    }

    @Test public void deviceWallpaperHidesTheImageUntilAnotherIsChosen() throws Exception {
        TerminalBackgroundView view = new TerminalBackgroundView(context, null);
        view.onAttachedToWindow();
        try {
            importImage(50, 80);
            flushUpdates();
            assertNotNull(view.getDrawable());
            TerminalBackground.settings(context).edit().putBoolean(TerminalBackground.SYSTEM, true).apply();
            flushUpdates();
            assertNull(view.getDrawable());
            assertTrue(TerminalBackground.image(context).isFile());
            assertEquals(TerminalBackground.DEFAULT_SYSTEM_DIM, TerminalBackground.dim(context));
            importImage(20, 40);
            flushUpdates();
            assertNotNull(view.getDrawable());
            assertFalse(TerminalBackground.usesSystemWallpaper(context));
            assertEquals(TerminalBackground.DEFAULT_DIM, TerminalBackground.dim(context));
        } finally {
            view.onDetachedFromWindow();
        }
    }

    @Test public void onlyNewInstallsStartWithTheDeviceWallpaper() {
        PackageInfo info = new PackageInfo();
        info.packageName = context.getPackageName();
        info.firstInstallTime = 1000;
        info.lastUpdateTime = 2000;
        shadowOf(context.getPackageManager()).installPackage(info);
        TerminalBackground.chooseDefault(context);
        assertFalse(TerminalBackground.usesSystemWallpaper(context));

        TerminalBackground.settings(context).edit().clear().apply();
        info.lastUpdateTime = 1000;
        shadowOf(context.getPackageManager()).installPackage(info);
        TerminalBackground.chooseDefault(context);
        assertTrue(TerminalBackground.usesSystemWallpaper(context));

        // A later update keeps the choice.
        info.lastUpdateTime = 3000;
        shadowOf(context.getPackageManager()).installPackage(info);
        TerminalBackground.chooseDefault(context);
        assertTrue(TerminalBackground.usesSystemWallpaper(context));
    }

    private void flushUpdates() throws Exception {
        shadowOf(Looper.getMainLooper()).idle();
        TerminalBackground.WORKER.submit(() -> {}).get(10, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void rejectedUriLeavesExistingBackgroundIntact() throws Exception {
        importImage(20, 40);
        long revision = TerminalBackground.settings(context).getLong(TerminalBackground.REVISION, 0);
        assertTrue(revision > 0);
        replace(Uri.parse("file:///invalid"));
        assertTrue(TerminalBackground.image(context).isFile());
        assertEquals(revision, TerminalBackground.settings(context).getLong(TerminalBackground.REVISION, 0));
    }
}
