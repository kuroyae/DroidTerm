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
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.View;
import android.view.Window;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.Fragment;

import com.termux.R;

import java.io.IOException;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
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
    private List<Path> previous = Collections.emptyList();
    private long previousSize = -1;
    private boolean deleting;
    private Toolbar toolbar;
    private Drawable oldBackground;
    private CharSequence oldTitle;
    private int oldStatusColor;
    private boolean oldLightStatus;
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
        Context context = requireContext().getApplicationContext();
        new Thread(() -> {
            BackupService.Document document = BackupService.describe(context, uri);
            new Handler(Looper.getMainLooper()).post(() -> {
                if (isAdded() && getView() != null) confirm(uri, document);
            });
        }, "DroidTermDocument").start();
    }

    AlertDialog confirm(Uri uri, BackupService.Document document) {
        View content = getLayoutInflater().inflate(R.layout.backup_confirm, null);
        ((TextView) content.findViewById(R.id.backup_confirm_file)).setText(document.size < 0 ? document.name
            : document.name + "\n" + size(document.size));
        int[] choices = {R.id.backup_confirm_both, R.id.backup_confirm_home, R.id.backup_confirm_usr};
        RadioGroup group = content.findViewById(R.id.backup_confirm_scope);
        group.check(choices[selection().ordinal()]);
        return new AlertDialog.Builder(requireContext())
            .setTitle(R.string.backup_select)
            .setView(content)
            .setNegativeButton(R.string.backup_cancel, null)
            .setPositiveButton(R.string.backup_restore, (dialog, which) -> {
                for (TermuxArchive.Scope scope : TermuxArchive.Scope.values())
                    if (choices[scope.ordinal()] == group.getCheckedRadioButtonId()) start(uri, true, scope);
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
        view.findViewById(R.id.backup_split).setClipToOutline(true); // The XML attribute needs Android 12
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
        view.findViewById(R.id.backup_previous).setOnClickListener(v -> confirmDelete());
        view.findViewById(R.id.backup_dismiss).setOnClickListener(v -> {
            if (!busy()) job = null;
            render();
        });
    }

    private String date(long millis) {
        return DateUtils.formatDateTime(requireContext(), millis, DateUtils.FORMAT_SHOW_DATE
            | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_SHOW_YEAR);
    }

    private String size(long bytes) {
        if (bytes < 0) return measuring ? "…" : getString(R.string.backup_unknown);
        return Formatter.formatFileSize(requireContext(), bytes);
    }

    private void history() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            String record = prefs.getString("entry" + i, null);
            if (record == null) break;
            String[] values = record.split(" ");
            if (text.length() > 0) text.append("\n\n");
            text.append(date(Long.parseLong(values[0]))).append("\n")
                .append(size(Long.parseLong(values[1]))).append(", ").append(values[2]);
        }
        new AlertDialog.Builder(requireContext()).setTitle(R.string.backup_history)
            .setMessage(text.length() == 0 ? getString(R.string.backup_empty) : text)
            .setPositiveButton(R.string.backup_ok, null).show();
    }

    private void confirmDelete() {
        List<Path> copies = previous; // Delete only what the dialog describes.
        new AlertDialog.Builder(requireContext()).setTitle(R.string.backup_previous_confirm)
            .setMessage(previousSize < 0 ? getString(R.string.backup_previous_unknown)
                : getString(R.string.backup_previous_warning, size(previousSize)))
            .setNegativeButton(R.string.backup_cancel, null)
            .setPositiveButton(R.string.backup_delete, (dialog, which) -> delete(copies)).show();
    }

    private void delete(List<Path> copies) {
        if (deleting) return;
        deleting = true;
        render();
        Context context = requireContext().getApplicationContext();
        new Thread(() -> {
            boolean deleted = TermuxArchive.delete(copies);
            new Handler(Looper.getMainLooper()).post(() -> {
                deleting = false;
                if (!deleted) Toast.makeText(context, R.string.backup_delete_error, Toast.LENGTH_LONG).show();
                if (!isAdded() || getView() == null) return;
                if (deleted) previous = Collections.emptyList();
                render();
                if (!busy()) scan();
            });
        }, "DroidTermDelete").start();
    }

    void scan() {
        int token = ++scanId;
        homeSize = usrSize = -1;
        measuring = true;
        View view = requireView();
        Path root = requireContext().getFilesDir().toPath();
        TermuxArchive scanner = new TermuxArchive(root, (b, t) -> {
            if (scanId != token) throw new CancellationException();
        }, TermuxArchive.Scope.BOTH, cache.isChecked());
        new Thread(() -> {
            long[] sizes = {-1, -1};
            try {
                sizes[0] = scanner.measure("home");
                sizes[1] = scanner.measure("usr");
            } catch (IOException | CancellationException ignored) {}
            List<Path> copies = Collections.emptyList();
            long copiesSize = 0;
            try {
                copies = TermuxArchive.previousCopies(root);
                for (Path copy : copies) copiesSize += scanner.measure(copy.getFileName().toString());
            } catch (IOException | CancellationException e) {
                copiesSize = -1;
            }
            List<Path> foundCopies = copies;
            long foundSize = copiesSize;
            view.post(() -> {
                if (scanId != token || getView() != view) return;
                previous = foundCopies;
                previousSize = foundSize;
                setSizes(sizes[0], sizes[1]);
            });
        }, "DroidTermStorage").start();
    }

    void setSizes(long homeBytes, long usrBytes) {
        scanId++; // Ignore any scan that is still running.
        homeSize = homeBytes;
        usrSize = usrBytes;
        measuring = false;
        render();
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
            job.outcome = restore ? R.string.backup_restore_error : R.string.backup_error;
            job.result = e.toString();
        }
        refresh.run();
    }

    @Override public void onStart() {
        super.onStart();
        Activity activity = requireActivity();
        toolbar = activity.findViewById(com.termux.shared.R.id.toolbar);
        oldTitle = activity.getTitle();
        oldBackground = toolbar.getBackground();
        oldStatusColor = activity.getWindow().getStatusBarColor();
        int color = activity.getColor(R.color.backup_toolbar);
        toolbar.setBackground(new android.graphics.drawable.ColorDrawable(color));
        activity.setTitle(R.string.backup_title); // The activity sets this on the toolbar again after creation.
        activity.getWindow().setStatusBarColor(color);
        oldLightStatus = statusBar().isAppearanceLightStatusBars();
        statusBar().setAppearanceLightStatusBars(ColorUtils.calculateLuminance(color) > 0.5);
        if (!busy() && displayed == null) scan();
        refresh.run();
    }

    @Override public void onStop() {
        requireView().removeCallbacks(refresh);
        scanId++;
        toolbar.setBackground(oldBackground);
        requireActivity().setTitle(oldTitle);
        statusBar().setAppearanceLightStatusBars(oldLightStatus);
        requireActivity().getWindow().setStatusBarColor(oldStatusColor);
        super.onStop();
    }

    private WindowInsetsControllerCompat statusBar() {
        Window window = requireActivity().getWindow();
        return new WindowInsetsControllerCompat(window, window.getDecorView());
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
                    // The result is at the top of the screen.
                    ((View) root.findViewById(R.id.backup_result).getParent().getParent()).scrollTo(0, 0);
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

    void render() {
        View root = requireView();
        boolean busy = busy();
        boolean controls = busy && !job.swapping && !job.cancelled;
        boolean finished = job != null && job.result != null;
        show(R.id.backup_result, finished);
        show(R.id.backup_choose, !busy);
        show(R.id.backup_running, busy);
        show(R.id.backup_save, !busy);
        show(R.id.backup_open, !busy);
        show(R.id.backup_cancel, controls);
        show(R.id.backup_pause, controls);
        show(R.id.backup_actions, !busy || controls);
        if (finished) renderResult(root.findViewById(R.id.backup_result_title));
        if (busy) renderProgress(root.findViewById(R.id.backup_progress));
        else renderChoices();
    }

    private void renderChoices() {
        long h = home.isChecked() ? homeSize : 0;
        long u = usr.isChecked() ? usrSize : 0;
        folder(home, R.id.backup_home_size, R.string.backup_home, R.string.backup_home_detail, homeSize);
        folder(usr, R.id.backup_usr_size, R.string.backup_usr, R.string.backup_usr_detail, usrSize);
        weight(requireView().findViewById(R.id.backup_home_bar), h);
        weight(requireView().findViewById(R.id.backup_usr_bar), u);
        text(cache, twoLines(getString(R.string.backup_ignore), getString(R.string.backup_ignore_detail)));
        text(zstd, twoLines(getString(R.string.backup_fast),
            getString(zstd.isChecked() ? R.string.backup_zstd_detail : R.string.backup_gzip_detail)));
        text(R.id.backup_save, h < 0 || u < 0 ? getString(R.string.backup_short)
            : getString(R.string.backup_short_size, size(h + u)));

        String record = prefs.getString("entry0", null);
        String last = getString(R.string.backup_empty);
        if (record != null) {
            String[] values = record.split(" ");
            last = getString(R.string.backup_last, DateUtils.getRelativeTimeSpanString(Long.parseLong(values[0]),
                System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS), size(Long.parseLong(values[1])));
        }
        text(R.id.backup_history, twoLines(getString(R.string.backup_history), last));
        requireView().findViewById(R.id.backup_history).setEnabled(record != null);

        show(R.id.backup_previous, !previous.isEmpty());
        text(R.id.backup_previous, twoLines(getString(R.string.backup_previous), getString(deleting
            ? R.string.backup_deleting : R.string.backup_previous_size, size(previousSize))));
        requireView().findViewById(R.id.backup_previous).setEnabled(!deleting);
    }

    private void folder(CompoundButton box, int sizeId, int name, int detail, long bytes) {
        text(box, twoLines(getString(name), getString(detail)));
        text(sizeId, size(bytes));
        box.setContentDescription(box.getText() + "\n" + size(bytes));
    }

    private void renderProgress(ProgressBar bar) {
        boolean known = job.total > 0 && !job.swapping;
        text(R.id.backup_status, getString(job.phase()));
        text(R.id.backup_file, job.name == null ? "" : job.name);
        text(R.id.backup_pause, getString(job.paused ? R.string.backup_resume : R.string.backup_pause));
        text(R.id.backup_path, job.archive.current);
        text(R.id.backup_percent, getString(R.string.backup_percent, job.percent()));
        show(R.id.backup_percent, known);
        show(R.id.backup_metrics, known);
        bar.setIndeterminate(!known);
        if (!known) return;
        bar.setProgress(job.percent(), true);
        long bytes = job.bytes;
        String message = getString(R.string.backup_amount, size(bytes), size(job.total));
        if (!job.restore) message += "\n" + getString(R.string.backup_packed, size(job.compressed));
        long elapsed = SystemClock.elapsedRealtime() - job.started;
        if (bytes > 0 && job.total > bytes && elapsed >= 2000 && !job.paused && !job.cancelled) {
            long rate = Math.max(1, (long) (bytes * 1000.0 / elapsed));
            message += "\n" + getString(R.string.backup_eta,
                DateUtils.formatElapsedTime(1 + (job.total - bytes) / rate), size(rate));
        }
        text(R.id.backup_metrics, message);
    }

    private void renderResult(TextView title) {
        boolean failed = job.outcome == R.string.backup_error || job.outcome == R.string.backup_restore_error;
        title.setTextColor(requireContext().getColor(failed ? R.color.backup_error : R.color.backup_ink));
        text(title, getString(job.outcome));
        String details = job.result;
        if (job.outcome == R.string.backup_saved || job.outcome == R.string.backup_restored_title) {
            int files = (int) Math.min(Integer.MAX_VALUE, job.archive.files);
            String stats = getResources().getQuantityString(R.plurals.backup_stats, files,
                size(job.restore ? job.bytes : job.compressed), files, DateUtils.formatElapsedTime(job.elapsed / 1000));
            details = job.name + "\n" + stats + (details.isEmpty() ? "" : "\n\n" + details);
        }
        text(R.id.backup_result_detail, details);
    }

    private CharSequence twoLines(String title, String detail) {
        SpannableString text = new SpannableString(title + "\n" + detail);
        int start = title.length() + 1;
        text.setSpan(new ForegroundColorSpan(requireContext().getColor(R.color.backup_muted)), start, text.length(), 0);
        text.setSpan(new RelativeSizeSpan(0.875f), start, text.length(), 0);
        return text;
    }

    private void show(int id, boolean visible) {
        requireView().findViewById(id).setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void text(int id, CharSequence value) {
        text((TextView) requireView().findViewById(id), value);
    }

    /** Progress is polled, so leave unchanged text alone. Otherwise screen readers would repeat it. */
    private static void text(TextView view, CharSequence value) {
        if (!value.toString().contentEquals(view.getText())) view.setText(value);
    }

    private void weight(View bar, long bytes) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) bar.getLayoutParams();
        params.weight = Math.max(0, bytes);
        bar.setLayoutParams(params);
    }
}
