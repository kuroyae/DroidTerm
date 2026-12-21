package com.termux.app.backup;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.appcompat.widget.Toolbar;
import androidx.fragment.app.Fragment;

import com.termux.R;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CancellationException;

import static com.termux.app.backup.BackupService.job;

@Keep
@RequiresApi(26)
public final class BackupFragment extends Fragment {
    private SharedPreferences prefs;
    private CompoundButton home, usr, cache, zstd;
    private long homeSize = -1, usrSize = -1;
    private volatile int scanId;
    private boolean measuring;
    private Toolbar toolbar;
    private Drawable oldBackground;
    private CharSequence oldTitle;
    private int oldStatusColor;
    private BackupService.Job displayed;

    private final ActivityResultLauncher<String> save = registerForActivityResult(
        new ActivityResultContracts.CreateDocument("application/gzip"), uri -> start(uri, false, selection()));
    private final ActivityResultLauncher<String> saveZstd = registerForActivityResult(
        new ActivityResultContracts.CreateDocument("application/zstd"), uri -> start(uri, false, selection()));
    private final ActivityResultLauncher<String[]> open = registerForActivityResult(
        new ActivityResultContracts.OpenDocument(), this::confirm);

    public BackupFragment() {
        super(R.layout.backup_restore);
    }

    private void confirm(Uri uri) {
        if (uri == null) return;
        String[] choices = {getString(R.string.backup_both), "home/", "usr/"};
        new AlertDialog.Builder(requireContext())
            .setTitle(R.string.backup_select)
            .setSingleChoiceItems(choices, selection().ordinal(), (dialog, index) -> {})
            .setNegativeButton(R.string.backup_cancel, null)
            .setPositiveButton(R.string.backup_ok, (dialog, which) -> {
                int index = ((AlertDialog) dialog).getListView().getCheckedItemPosition();
                new AlertDialog.Builder(requireContext())
                    .setTitle(getString(R.string.backup_confirm, choices[index]))
                    .setMessage(R.string.backup_warning)
                    .setNegativeButton(R.string.backup_cancel, null)
                    .setPositiveButton(R.string.backup_restore, (d, w) ->
                        start(uri, true, TermuxArchive.Scope.values()[index]))
                    .show();
            }).show();
    }

    private TermuxArchive.Scope selection() {
        if (!home.isChecked()) return TermuxArchive.Scope.USR;
        return usr.isChecked() ? TermuxArchive.Scope.BOTH : TermuxArchive.Scope.HOME;
    }

    @Override public void onViewCreated(@NonNull View view, Bundle state) {
        prefs = requireContext().getSharedPreferences(BackupService.PREFS, Context.MODE_PRIVATE);
        home = view.findViewById(R.id.backup_home);
        usr = view.findViewById(R.id.backup_usr);
        cache = view.findViewById(R.id.backup_cache);
        zstd = view.findViewById(R.id.backup_zstd);
        for (CompoundButton option : new CompoundButton[]{home, usr, cache, zstd})
            option.setSaveEnabled(false);
        home.setChecked(prefs.getBoolean("home", true));
        usr.setChecked(prefs.getBoolean("usr", true));
        cache.setChecked(prefs.getBoolean("cache", false));
        zstd.setChecked(prefs.getBoolean("zstd", true));
        for (CompoundButton option : new CompoundButton[]{home, usr, cache, zstd}) {
            option.setOnCheckedChangeListener((button, checked) -> {
                if (!home.isChecked() && !usr.isChecked()) {
                    button.setChecked(true);
                    Toast.makeText(requireContext(), R.string.backup_required, Toast.LENGTH_SHORT).show();
                    return;
                }
                prefs.edit().putBoolean("home", home.isChecked()).putBoolean("usr", usr.isChecked())
                    .putBoolean("cache", cache.isChecked()).putBoolean("zstd", zstd.isChecked()).apply();
                if (button == cache) scan();
                render();
            });
        }
        view.findViewById(R.id.backup_save).setOnClickListener(v -> pick(false));
        view.findViewById(R.id.backup_open).setOnClickListener(v -> pick(true));
        view.findViewById(R.id.backup_cancel).setOnClickListener(v -> job.cancel());
        view.findViewById(R.id.backup_pause).setOnClickListener(v -> job.togglePause());
        view.findViewById(R.id.backup_history).setOnClickListener(v -> history());
    }

    private String date(long millis) {
        return DateUtils.formatDateTime(requireContext(), millis, DateUtils.FORMAT_SHOW_DATE
            | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_SHOW_YEAR);
    }

    private String size(long bytes) {
        return bytes < 0 ? "…" : Formatter.formatFileSize(requireContext(), bytes);
    }

    private void history() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            String record = prefs.getString("entry" + i, null);
            if (record == null) break;
            String[] values = record.split(" ");
            if (text.length() > 0) text.append("\n\n");
            text.append(date(Long.parseLong(values[0]))).append("\n")
                .append(size(Long.parseLong(values[1]))).append(" · ").append(values[2]);
        }
        new AlertDialog.Builder(requireContext()).setTitle(R.string.backup_history)
            .setMessage(text.length() == 0 ? getString(R.string.backup_empty) : text)
            .setPositiveButton(R.string.backup_ok, null).show();
    }

    private void scan() {
        int token = ++scanId;
        homeSize = usrSize = -1;
        measuring = true;
        View view = requireView();
        TermuxArchive scanner = new TermuxArchive(requireContext().getFilesDir().toPath(), (b, t) -> {
            if (scanId != token) throw new CancellationException();
        }, TermuxArchive.Scope.BOTH, cache.isChecked());
        new Thread(() -> {
            long[] sizes = {-1, -1};
            try {
                sizes[0] = scanner.measure("home");
                sizes[1] = scanner.measure("usr");
            } catch (IOException | CancellationException ignored) {}
            view.post(() -> {
                if (scanId != token || getView() != view) return;
                homeSize = sizes[0];
                usrSize = sizes[1];
                measuring = false;
                render();
            });
        }, "DroidTermStorage").start();
    }

    private void pick(boolean restore) {
        try {
            if (restore) open.launch(new String[]{"*/*"});
            else {
                String name = "DroidTerm-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
                if (zstd.isChecked()) saveZstd.launch(name + ".tar.zst");
                else save.launch(name + ".tar.gz");
            }
        } catch (ActivityNotFoundException e) {
            Toast.makeText(requireContext(), R.string.backup_no_picker, Toast.LENGTH_LONG).show();
        }
    }

    private void start(Uri uri, boolean restore, TermuxArchive.Scope scope) {
        if (uri == null || (job != null && job.result == null)) return;
        if (!"content".equals(uri.getScheme()) || "com.termux.documents".equals(uri.getAuthority())
                || "com.termux.files".equals(uri.getAuthority())) {
            Toast.makeText(requireContext(), R.string.backup_external, Toast.LENGTH_LONG).show();
            return;
        }
        Context context = requireContext().getApplicationContext();
        job = new BackupService.Job(context, uri, restore, scope, zstd.isChecked(), cache.isChecked());
        try {
            context.startForegroundService(new Intent(context, BackupService.class));
        } catch (RuntimeException e) {
            job.outcome = R.string.backup_error;
            job.result = e.toString();
        }
        refresh.run();
    }

    @Override public void onStart() {
        super.onStart();
        Activity activity = requireActivity();
        toolbar = activity.findViewById(com.termux.shared.R.id.toolbar);
        oldTitle = toolbar.getTitle();
        oldBackground = toolbar.getBackground();
        oldStatusColor = activity.getWindow().getStatusBarColor();
        int color = activity.getColor(R.color.backup_toolbar);
        toolbar.setBackground(new android.graphics.drawable.ColorDrawable(color));
        toolbar.setTitle(R.string.backup_title);
        activity.getWindow().setStatusBarColor(color);
        if (!busy() && displayed == null) scan();
        refresh.run();
    }

    @Override public void onStop() {
        requireView().removeCallbacks(refresh);
        scanId++;
        toolbar.setBackground(oldBackground);
        toolbar.setTitle(oldTitle);
        requireActivity().getWindow().setStatusBarColor(oldStatusColor);
        super.onStop();
    }

    private boolean busy() {
        return job != null && job.result == null;
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            View root = getView();
            if (root == null) return;
            root.removeCallbacks(this);
            if (busy()) {
                if (displayed != job) scanId++;
                displayed = job;
                root.postDelayed(this, 250);
            } else {
                if (displayed != null) {
                    if (displayed.outcome == R.string.backup_saved)
                        Toast.makeText(requireContext(), displayed.outcome, Toast.LENGTH_SHORT).show();
                    scan();
                }
                displayed = null;
                if (job != null && job.outcome == R.string.backup_cancelled && job.result.isEmpty()) {
                    Toast.makeText(requireContext(), job.outcome, Toast.LENGTH_SHORT).show();
                    job = null;
                }
            }
            render();
        }
    };

    private void render() {
        View root = requireView();
        boolean busy = busy();
        for (View option : new View[]{home, usr, cache, zstd}) option.setEnabled(!busy);
        for (int id : new int[]{R.id.backup_save, R.id.backup_open})
            root.findViewById(id).setVisibility(busy ? View.GONE : View.VISIBLE);
        for (int id : new int[]{R.id.backup_cancel, R.id.backup_pause})
            root.findViewById(id).setVisibility(busy && !job.swapping && !job.cancelled ? View.VISIBLE : View.GONE);
        TextView status = root.findViewById(R.id.backup_status);
        TextView metrics = root.findViewById(R.id.backup_metrics);
        TextView path = root.findViewById(R.id.backup_path);
        ProgressBar bar = root.findViewById(R.id.backup_progress);
        bar.setVisibility(busy ? View.VISIBLE : View.GONE);
        root.findViewById(R.id.backup_split).setVisibility(busy ? View.GONE : View.VISIBLE);
        path.setVisibility(busy ? View.VISIBLE : View.GONE);
        ((TextView) root.findViewById(R.id.backup_codec)).setText(zstd.isChecked()
            ? R.string.backup_zstd_detail : R.string.backup_gzip_detail);
        if (!busy) {
            long h = home.isChecked() ? homeSize : 0;
            long u = usr.isChecked() ? usrSize : 0;
            home.setText(getString(R.string.backup_home) + "   " + size(homeSize));
            usr.setText(getString(R.string.backup_usr) + "    " + size(usrSize));
            weight(root.findViewById(R.id.backup_home_bar), h);
            weight(root.findViewById(R.id.backup_usr_bar), u);
            if (h >= 0 && u >= 0) status.setText(size(h + u));
            else status.setText(measuring ? R.string.backup_scan : R.string.backup_unknown);
            long last = prefs.getLong(BackupService.LAST, 0);
            String info = last == 0 ? getString(R.string.backup_empty) : getString(R.string.backup_last, date(last));
            if (job != null && job.result != null && !job.result.isEmpty())
                info = getString(job.outcome) + "\n" + job.result;
            metrics.setText(info);
            return;
        }
        ((TextView) root.findViewById(R.id.backup_pause)).setText(job.paused ? R.string.backup_resume : R.string.backup_pause);
        path.setText(job.archive.current);
        status.setText(job.phase());
        bar.setIndeterminate(job.total <= 0 || job.swapping);
        bar.setProgress(job.percent(), true);
        long bytes = job.bytes;
        String message = job.total > 0 ? getString(R.string.backup_amount, job.percent(), size(bytes), size(job.total))
            : size(bytes);
        long elapsed = SystemClock.elapsedRealtime() - job.started;
        if (bytes > 0 && elapsed >= 1000 && !job.paused && !job.swapping && !job.cancelled) {
            long rate = Math.max(1, (long) (bytes * 1000.0 / elapsed));
            message += "\n" + getString(R.string.backup_speed, size(rate));
            if (job.total > bytes && elapsed >= 2000)
                message += " · " + getString(R.string.backup_eta, DateUtils.formatElapsedTime(1 + (job.total - bytes) / rate));
        }
        message += "\n" + getString(R.string.backup_files, job.archive.files);
        if (!job.restore) message += " · " + getString(R.string.backup_packed, size(job.compressed));
        metrics.setText(message);
    }

    private void weight(View bar, long bytes) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) bar.getLayoutParams();
        params.weight = Math.max(0, bytes);
        bar.setLayoutParams(params);
    }
}
