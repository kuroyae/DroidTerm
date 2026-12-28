package com.termux.app.terminal;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.termux.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Serializes imports, removal and rendering so a late decode cannot undo a newer choice. */
public final class TerminalBackground {
    public static final String DIM = "darkness";
    public static final String BLUR = "blur";
    public static final String REVISION = "revision";
    public static final int DEFAULT_DIM = 60;
    /** Show the wallpaper of the device behind the terminal instead of an imported image. */
    public static final String SYSTEM = "system_wallpaper";
    /** The wallpaper cannot be inspected or blurred, so keep it darker than an image by default. */
    public static final int DEFAULT_SYSTEM_DIM = 70;
    private static final int MAX_EDGE = 2048;
    static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    static final Handler MAIN = new Handler(Looper.getMainLooper());

    private TerminalBackground() {}

    public static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("terminal_background", Context.MODE_PRIVATE);
    }

    public static boolean usesSystemWallpaper(Context context) {
        return settings(context).getBoolean(SYSTEM, false);
    }

    public static int dim(Context context) {
        return settings(context).getInt(DIM, usesSystemWallpaper(context) ? DEFAULT_SYSTEM_DIM : DEFAULT_DIM);
    }

    /** Start with the device wallpaper on new installs, but leave the look of updated ones alone. */
    public static void chooseDefault(Context context) {
        if (settings(context).contains(SYSTEM)) return;
        boolean fresh = false;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            fresh = info.firstInstallTime == info.lastUpdateTime && !image(context).exists();
        } catch (PackageManager.NameNotFoundException e) {
            // Keep the plain background.
        }
        settings(context).edit().putBoolean(SYSTEM, fresh).apply();
    }

    static File image(Context context) {
        return new File(context.getNoBackupFilesDir(), "terminal-background.png");
    }

    public static void replace(Context context, Uri uri) {
        Context app = context.getApplicationContext();
        WORKER.execute(() -> {
            File target = image(app);
            File temp = new File(target.getPath() + ".tmp");
            try {
                if (uri == null) {
                    if (target.exists() && !target.delete()) throw new IOException();
                } else {
                    if (!"content".equals(uri.getScheme())) throw new IOException();
                    Bitmap bitmap = decode(app, uri);
                    try (FileOutputStream out = new FileOutputStream(temp)) {
                        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException();
                    } finally {
                        bitmap.recycle();
                    }
                    if (!temp.renameTo(target)) throw new IOException();
                }
                SharedPreferences prefs = settings(app);
                SharedPreferences.Editor edit = prefs.edit().putLong(REVISION, prefs.getLong(REVISION, 0) + 1);
                if (uri != null) edit.putBoolean(SYSTEM, false);
                edit.apply();
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                MAIN.post(() -> Toast.makeText(app, uri == null ? R.string.background_remove_error
                    : R.string.background_error, Toast.LENGTH_SHORT).show());
            } finally {
                temp.delete();
            }
        });
    }

    private static Bitmap decode(Context context, Uri uri) throws IOException {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.getContentResolver(), uri),
                (decoder, info, source) -> {
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    int width = info.getSize().getWidth(), height = info.getSize().getHeight();
                    float scale = MAX_EDGE / (float) Math.max(width, height);
                    if (scale < 1) decoder.setTargetSize(Math.max(1, Math.round(width * scale)),
                        Math.max(1, Math.round(height * scale)));
                });
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, options);
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException();
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > MAX_EDGE)
            options.inSampleSize *= 2;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            Bitmap result = BitmapFactory.decodeStream(in, null, options);
            if (result == null) throw new IOException();
            return result;
        }
    }
}
