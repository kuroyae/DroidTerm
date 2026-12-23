package com.termux.app.backup;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.text.format.Formatter;

import androidx.annotation.RequiresApi;

import com.termux.R;
import com.termux.app.activities.SettingsActivity;

import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;

@RequiresApi(26)
public final class BackupService extends Service {
    static final String PREFS = "backup";
    static final String LAST = "last_backup";
    static Job job;
    private static final int ID = 43281;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private NotificationManager notifications;
    private Job running;

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    @Override public void onCreate() {
        super.onCreate();
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(PREFS, getString(R.string.backup_title),
            NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || job == null || job.result != null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if ("cancel".equals(intent.getAction())) {
            if (running == job && intent.getLongExtra("id", -1) == job.id) job.cancel();
            return START_NOT_STICKY;
        }
        if (running == job) return START_NOT_STICKY;
        Job task = running = job;
        startForeground(ID, notification(task));
        handler.removeCallbacks(update);
        handler.postDelayed(update, 1000);
        new Thread(() -> {
            PowerManager.WakeLock lock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DroidTerm:Backup");
            try {
                task.lock = lock;
                lock.acquire(6 * 60 * 60 * 1000L);
                task.run();
            } finally {
                if (lock.isHeld()) lock.release();
                handler.post(() -> {
                    if (running != task) return;
                    handler.removeCallbacks(update);
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    running = null;
                    if (notifications.areNotificationsEnabled()) notifications.notify(ID, notification(task));
                    if (job == null || job == task) stopSelf();
                });
            }
        }, "DroidTermBackup").start();
        return START_NOT_STICKY;
    }

    private final Runnable update = new Runnable() {
        @Override public void run() {
            if (running == null || running.result != null) return;
            if (notifications.areNotificationsEnabled()) notifications.notify(ID, notification(running));
            handler.postDelayed(this, 1000);
        }
    };

    private Notification notification(Job task) {
        boolean busy = task.result == null;
        Intent open = new Intent(this, SettingsActivity.class).putExtra("backup", true);
        Notification.Builder builder = new Notification.Builder(this, PREFS)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentIntent(PendingIntent.getActivity(this, ID, open, PendingIntent.FLAG_IMMUTABLE))
            .setContentTitle(getString(busy ? task.phase() : task.outcome))
            .setOnlyAlertOnce(true).setOngoing(busy).setAutoCancel(!busy);
        if (busy) {
            builder.setProgress(100, task.percent(), task.total <= 0 || task.swapping)
                .setContentText(Formatter.formatFileSize(this, task.bytes)
                    + (task.total > 0 ? " · " + task.percent() + "%" : ""));
            if (!task.swapping && !task.cancelled) {
                Intent cancel = new Intent(this, BackupService.class).setAction("cancel").putExtra("id", task.id);
                builder.addAction(new Notification.Action.Builder(null, getString(R.string.backup_cancel),
                    PendingIntent.getService(this, ID, cancel, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
            }
        }
        return builder.build();
    }

    static final class Job {
        final Context context;
        final Uri uri;
        final boolean restore;
        final boolean zstd;
        final TermuxArchive.Scope scope;
        final TermuxArchive archive;
        final long id = SystemClock.elapsedRealtime();
        volatile boolean cancelled;
        volatile boolean swapping;
        volatile boolean paused;
        volatile long bytes;
        volatile long total;
        volatile long compressed;
        volatile String result;
        volatile String name;
        volatile long elapsed;
        volatile long started = id;
        private long pausedAt;
        private PowerManager.WakeLock lock;
        int outcome;

        Job(Context context, Uri uri, boolean restore, TermuxArchive.Scope scope, boolean zstd, boolean skipCache,
            Set<String> leaveOut) {
            this.context = context;
            this.uri = uri;
            this.restore = restore;
            this.zstd = zstd;
            this.scope = scope;
            archive = new TermuxArchive(context.getFilesDir().toPath(), (count, size) -> {
                checkpoint();
                if (!restore) {
                    if (size > 0 && total == 0) started = SystemClock.elapsedRealtime();
                    bytes = count;
                    total = size;
                }
            }, scope, skipCache, leaveOut);
        }

        int phase() {
            if (cancelled) return R.string.backup_wait;
            if (swapping) return R.string.backup_swap;
            if (paused) return R.string.backup_paused;
            return restore ? R.string.backup_read : total > 0 ? R.string.backup_write : R.string.backup_scan;
        }

        int percent() {
            return total > 0 ? (int) Math.min(99, bytes * 100.0 / total) : 0;
        }

        synchronized void cancel() {
            if (swapping) return;
            cancelled = true;
            notifyAll();
        }

        synchronized void togglePause() {
            if (swapping || cancelled) return;
            long now = SystemClock.elapsedRealtime();
            if (paused) started += now - pausedAt;
            else pausedAt = now;
            paused = !paused;
            notifyAll();
        }

        private synchronized void checkpoint() {
            boolean resume = paused;
            if (resume && lock.isHeld()) lock.release();
            while (paused && !cancelled) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new CancellationException();
                }
            }
            if (cancelled) throw new CancellationException();
            if (resume) {
                lock.acquire(6 * 60 * 60 * 1000L);
                pausedAt = 0;
            }
        }

        private synchronized void beginSwap() {
            checkpoint();
            swapping = true;
        }

        private boolean removePartial() {
            try {
                return DocumentsContract.isDocumentUri(context, uri)
                    && DocumentsContract.deleteDocument(context.getContentResolver(), uri);
            } catch (Exception ignored) {
                return false;
            }
        }

        private void save() throws IOException {
            try (OutputStream output = context.getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new IOException("Cannot create archive");
                archive.backup(new FilterOutputStream(output) {
                    @Override public void write(byte[] b, int off, int len) throws IOException {
                        out.write(b, off, len);
                        compressed += len;
                    }
                    @Override public void write(int b) throws IOException {
                        out.write(b);
                        compressed++;
                    }
                }, zstd);
            }
            checkpoint();
            SharedPreferences prefs = context.getSharedPreferences(PREFS, MODE_PRIVATE);
            long now = System.currentTimeMillis();
            SharedPreferences.Editor edit = prefs.edit().putLong(LAST, now);
            for (int i = 7; i > 0; i--)
                edit.putString("entry" + i, prefs.getString("entry" + (i - 1), null));
            edit.putString("entry0", now + " " + compressed + " " + (zstd ? "tar.zst" : "tar.gz")).apply();
            finish(R.string.backup_saved, skippedMessage());
        }

        private String skippedMessage() {
            List<String> skipped = archive.skipped;
            if (skipped.isEmpty()) return "";
            String names = TextUtils.join("\n", skipped.subList(0, Math.min(skipped.size(), 10)));
            return context.getString(R.string.backup_skipped, skipped.size(),
                skipped.size() > 10 ? names + "\n…" : names);
        }

        private void restore() throws IOException {
            ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(uri, "r");
            if (fd == null) throw new IOException("Cannot open archive");
            total = fd.getStatSize();
            Path previous;
            try (FilterInputStream input = new FilterInputStream(new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
                @Override public int read(byte[] b, int off, int len) throws IOException {
                    int n = super.read(b, off, len);
                    if (n > 0) bytes += n;
                    return n;
                }
            }) {
                previous = archive.restore(input, this::beginSwap);
            }
            String details = context.getString(R.string.backup_restored, previous);
            String missing = missingMessage(context, archive.missing);
            finish(R.string.backup_restored_title, missing.isEmpty() ? details : details + "\n\n" + missing);
        }

        private void finish(int title, String details) {
            elapsed = SystemClock.elapsedRealtime() - started;
            outcome = title;
            result = details; // Set last, as it tells the main thread that the job has ended.
        }

        void run() {
            try {
                name = describe(context, uri).name;
                if (restore) restore();
                else save();
            } catch (CancellationException e) {
                finish(R.string.backup_cancelled, partialMessage());
            } catch (Exception | LinkageError e) {
                finish(restore ? R.string.backup_restore_error : R.string.backup_error,
                    (failure(e) + "\n" + (restore && !swapping ? context.getString(R.string.backup_unchanged)
                        : partialMessage())).trim());
            }
        }

        private String partialMessage() {
            return restore || removePartial() ? "" : context.getString(R.string.backup_partial);
        }

        private String failure(Throwable error) {
            String message = error.getMessage();
            for (String root : TermuxArchive.Scope.BOTH.roots)
                if (restore && ("Missing " + root).equals(message))
                    return context.getString(R.string.backup_missing, root);
            // Other messages may be only a path, so keep the type of the error.
            return error.toString();
        }
    }

    static final class Document {
        String name;
        long size = -1;
    }

    /** Names the folders that a backup leaves out, or returns an empty string. */
    static String missingMessage(Context context, List<String> folders) {
        if (folders.isEmpty()) return "";
        String names = TextUtils.join(", ", folders.subList(0, Math.min(folders.size(), 10)));
        return context.getString(R.string.backup_not_included, folders.size() > 10 ? names + ", …" : names);
    }

    /** Reads the start of a backup, so call this on a background thread. */
    static List<String> leftOut(Context context, Uri uri) {
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input != null) return TermuxArchive.leftOut(input);
        } catch (Exception | LinkageError ignored) {
            // Restoring reports files that cannot be read.
        }
        return Collections.emptyList();
    }

    /** Asks the document provider, so call this on a background thread. */
    static Document describe(Context context, Uri uri) {
        Document document = new Document();
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int size = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (name >= 0) document.name = cursor.getString(name);
                if (size >= 0 && !cursor.isNull(size)) document.size = cursor.getLong(size);
            }
        } catch (RuntimeException ignored) {
            // The name is only shown to the user.
        }
        if (document.name == null) document.name = String.valueOf(uri.getLastPathSegment());
        return document;
    }
}
