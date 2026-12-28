package com.termux.app.backup;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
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
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ListView;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;

import static com.termux.app.backup.BackupService.job;

@Keep
@RequiresApi(26)
public final class BackupFragment extends Fragment {
    private SharedPreferences prefs;
    private CompoundButton home, usr, cache, zstd;
    /**
     * Null until measured, or if a folder cannot be read. Measuring can take a minute,
     * so these stay for the next visit, which shows them until it has measured again.
     */
    private static TermuxArchive.Usage homeUsage, usrUsage;
    /** What is being measured now, or null. */
    private TermuxArchive.Usage homeScan, usrScan;
    private volatile int scanId;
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
                if (!isAdded() || getView() == null) return;
                AlertDialog dialog = confirm(uri, document);
                // A cloud provider may download the file first, so do not hold up the dialog.
                new Thread(() -> {
                    List<String> missing = BackupService.leftOut(context, uri);
                    new Handler(Looper.getMainLooper()).post(() -> {
                        if (dialog.isShowing()) showMissing(dialog, BackupService.missingMessage(context, missing));
                    });
                }, "DroidTermPeek").start();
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
        return new MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.backup_select)
            .setView(content)
            .setNegativeButton(R.string.backup_cancel, null)
            .setPositiveButton(R.string.backup_restore, (dialog, which) -> {
                for (TermuxArchive.Scope scope : TermuxArchive.Scope.values())
                    if (choices[scope.ordinal()] == group.getCheckedRadioButtonId()) start(uri, true, scope);
            }).show();
    }

    void showMissing(AlertDialog dialog, String message) {
        if (message.isEmpty()) return;
        TextView note = dialog.findViewById(R.id.backup_confirm_missing);
        RadioGroup group = dialog.findViewById(R.id.backup_confirm_scope);
        note.setText(getString(R.string.backup_missing_warning, message));
        RadioGroup.OnCheckedChangeListener update = (view, id) ->
            note.setVisibility(id == R.id.backup_confirm_usr ? View.GONE : View.VISIBLE);
        group.setOnCheckedChangeListener(update);
        update.onCheckedChanged(group, group.getCheckedRadioButtonId());
    }

    private Set<String> leftOut() {
        return new HashSet<>(prefs.getStringSet("leftout", Collections.emptySet()));
    }

    /** The folders in home to choose from, largest first. */
    private List<String> folders(TermuxArchive.Usage home) {
        List<String> names = new ArrayList<>();
        if (home == null) return names;
        for (String name : home.folders.keySet()) {
            // Skipping caches already leaves this one out.
            if (cache.isChecked() && name.equals(".cache")) continue;
            // Names that are not valid UTF-8 cannot be told apart.
            if (name.indexOf('\uFFFD') < 0) names.add(name);
        }
        Collections.sort(names, (a, b) -> {
            int order = Long.compare(home.folders.get(b), home.folders.get(a));
            return order != 0 ? order : a.compareToIgnoreCase(b);
        });
        return names;
    }

    private long leftOutSize(TermuxArchive.Usage home, Set<String> leftOut) {
        long bytes = 0;
        for (String name : folders(home))
            if (leftOut.contains(name)) bytes += home.folders.get(name);
        return bytes;
    }

    private long caches(TermuxArchive.Usage usage) {
        return usage != null && cache.isChecked() ? usage.caches : 0;
    }

    private long homeSize(TermuxArchive.Usage home, Set<String> leftOut) {
        return home == null ? -1 : home.total - caches(home) - leftOutSize(home, leftOut);
    }

    private long usrSize() {
        return usrUsage == null ? -1 : usrUsage.total - caches(usrUsage);
    }

    AlertDialog chooseFolders() {
        TermuxArchive.Usage usage = homeUsage; // Another scan may start while the dialog is open.
        List<String> names = folders(usage);
        Set<String> leftOut = leftOut();
        View content = getLayoutInflater().inflate(R.layout.backup_folders, null);
        TextView summary = content.findViewById(R.id.backup_folders_summary);
        ListView list = content.findViewById(R.id.backup_folders_list);
        Runnable summarize = () -> text(summary, getString(R.string.backup_folders_summary,
            size(homeSize(usage, leftOut)), size(homeSize(usage, Collections.emptySet()))));
        summarize.run();
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() {
                return names.size();
            }

            @Override public String getItem(int position) {
                return names.get(position);
            }

            @Override public long getItemId(int position) {
                return position;
            }

            @Override public View getView(int position, View old, ViewGroup parent) {
                View row = old != null ? old
                    : getLayoutInflater().inflate(R.layout.backup_folder, parent, false);
                String name = getItem(position);
                String bytes = size(usage.folders.get(name));
                CompoundButton box = row.findViewById(R.id.backup_folder_name);
                box.setOnCheckedChangeListener(null); // The row may have shown another folder.
                box.setText(name);
                box.setContentDescription(name + "\n" + bytes);
                box.setChecked(!leftOut.contains(name));
                box.setOnCheckedChangeListener((button, checked) -> {
                    if (checked) leftOut.remove(name);
                    else leftOut.add(name);
                    summarize.run();
                });
                ((TextView) row.findViewById(R.id.backup_folder_size)).setText(bytes);
                return row;
            }
        };
        list.setAdapter(adapter);
        AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.backup_folders_title)
            .setView(content)
            .setNeutralButton(R.string.backup_folders_all, null)
            .setNegativeButton(R.string.backup_cancel, null)
            .setPositiveButton(R.string.backup_folders_save, (d, which) -> {
                prefs.edit().putStringSet("leftout", leftOut).apply();
                render();
            }).show();
        // Set here, as a listener on the builder would close the dialog.
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            leftOut.removeAll(names);
            adapter.notifyDataSetChanged();
            summarize.run();
        });
        return dialog;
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
        cache.setChecked(prefs.getBoolean("cache", true));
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
                render();
            });
        }
        view.findViewById(R.id.backup_save).setOnClickListener(v -> pick(false));
        view.findViewById(R.id.backup_open).setOnClickListener(v -> pick(true));
        view.findViewById(R.id.backup_cancel).setOnClickListener(v -> job.cancel());
        view.findViewById(R.id.backup_pause).setOnClickListener(v -> job.togglePause());
        view.findViewById(R.id.backup_folders).setOnClickListener(v -> chooseFolders());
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
        if (bytes < 0) return getString(R.string.backup_unknown);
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
        new MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.backup_history)
            .setMessage(text.length() == 0 ? getString(R.string.backup_empty) : text)
            .setPositiveButton(R.string.backup_ok, null).show();
    }

    private void confirmDelete() {
        List<Path> copies = previous; // Delete only what the dialog describes.
        new MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.backup_previous_confirm)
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
        View view = requireView();
        Path root = requireContext().getFilesDir().toPath();
        TermuxArchive scanner = new TermuxArchive(root, (b, t) -> {
            if (scanId != token) throw new CancellationException();
        });
        TermuxArchive.Usage home = homeScan = new TermuxArchive.Usage();
        TermuxArchive.Usage usr = usrScan = new TermuxArchive.Usage();
        // Each result is shown as soon as it is there. The previous files can wait.
        new Thread(() -> {
            boolean measured = measure(scanner, "home", home);
            post(view, token, () -> {
                homeUsage = measured ? home : null;
                homeScan = null;
            });
            List<Path> copies = Collections.emptyList();
            long size = 0;
            try {
                copies = TermuxArchive.previousCopies(root);
                for (Path copy : copies) size += scanner.measure(copy.getFileName().toString());
            } catch (IOException | CancellationException e) {
                size = -1;
            }
            List<Path> foundCopies = copies;
            long foundSize = size;
            post(view, token, () -> {
                previous = foundCopies;
                previousSize = foundSize;
            });
        }, "DroidTermHome").start();
        new Thread(() -> {
            boolean measured = measure(scanner, "usr", usr);
            post(view, token, () -> {
                usrUsage = measured ? usr : null;
                usrScan = null;
            });
        }, "DroidTermUsr").start();
        count.run();
    }

    private static boolean measure(TermuxArchive scanner, String name, TermuxArchive.Usage usage) {
        try {
            scanner.measure(name, usage);
            return true;
        } catch (IOException | CancellationException e) {
            return false;
        }
    }

    /** Applies what a scan found, unless another one has replaced it. */
    private void post(View view, int token, Runnable result) {
        view.post(() -> {
            if (scanId != token || getView() != view) return;
            result.run();
            render();
        });
    }

    /** Shows the sizes rising while there are no earlier ones to show. */
    private final Runnable count = new Runnable() {
        @Override public void run() {
            View root = getView();
            if (root == null) return;
            root.removeCallbacks(this);
            render();
            if (homeUsage == null && homeScan != null || usrUsage == null && usrScan != null)
                root.postDelayed(this, 500);
        }
    };

    /** Shows these sizes and ignores any scan that is still running. */
    void setUsage(TermuxArchive.Usage home, TermuxArchive.Usage usr) {
        scanId++;
        homeUsage = home;
        usrUsage = usr;
        homeScan = usrScan = null;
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
        job = new BackupService.Job(context, uri, restore, scope, zstd.isChecked(), cache.isChecked(), leftOut());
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
        requireView().removeCallbacks(count);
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
                    if (displayed.restore) homeUsage = usrUsage = null; // These were of the replaced folders.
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
        Set<String> leftOut = leftOut();
        long homeSize = homeSize(homeUsage, leftOut);
        long usrSize = usrSize();
        long h = home.isChecked() ? homeSize : 0;
        long u = usr.isChecked() ? usrSize : 0;
        folder(home, R.id.backup_home_size, R.string.backup_home, R.string.backup_home_detail,
            sizeSoFar(homeSize, homeScan));
        folder(usr, R.id.backup_usr_size, R.string.backup_usr, R.string.backup_usr_detail,
            sizeSoFar(usrSize, usrScan));
        renderFolders(leftOut);
        // The whole bar is what this device holds, so whatever is left out stays empty.
        boolean known = homeUsage != null && usrUsage != null;
        ((LinearLayout) requireView().findViewById(R.id.backup_split)).setWeightSum(
            known ? homeUsage.total + usrUsage.total : 0);
        boolean scanning = homeScan != null || usrScan != null;
        show(R.id.backup_split, known || !scanning);
        show(R.id.backup_measuring, !known && scanning);
        text(R.id.backup_measured, scanning ? getString(known ? R.string.backup_updating : R.string.backup_measuring)
            : known ? getString(R.string.backup_selected, size(h + u), size(homeUsage.total + usrUsage.total))
            : getString(R.string.backup_unmeasured));
        weight(requireView().findViewById(R.id.backup_home_bar), known ? h : 0);
        weight(requireView().findViewById(R.id.backup_usr_bar), known ? u : 0);
        text(cache, twoLines(getString(R.string.backup_ignore), h < 0 || u < 0
            ? getString(R.string.backup_ignore_detail) : getString(R.string.backup_ignore_size, size(
                (home.isChecked() ? homeUsage.caches : 0) + (usr.isChecked() ? usrUsage.caches : 0)))));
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

    private void renderFolders(Set<String> leftOut) {
        List<String> names = folders(homeUsage);
        boolean any = !names.isEmpty();
        names.retainAll(leftOut);
        String detail = homeUsage == null
            ? getString(homeScan == null ? R.string.backup_unknown : R.string.backup_folders_measuring)
            : names.isEmpty() ? getString(R.string.backup_folders_none)
            : getResources().getQuantityString(R.plurals.backup_folders_left_out, names.size(), names.size(),
                size(leftOutSize(homeUsage, leftOut)));
        show(R.id.backup_folders, home.isChecked());
        text(R.id.backup_folders, twoLines(getString(R.string.backup_folders), detail));
        requireView().findViewById(R.id.backup_folders).setEnabled(any);
    }

    private String sizeSoFar(long bytes, TermuxArchive.Usage scan) {
        return bytes >= 0 || scan == null ? size(bytes)
            : getString(R.string.backup_so_far, size(Math.max(0, scan.total - caches(scan))));
    }

    private void folder(CompoundButton box, int sizeId, int name, int detail, String size) {
        text(box, twoLines(getString(name), getString(detail)));
        text(sizeId, size);
        box.setContentDescription(box.getText() + "\n" + size);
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
