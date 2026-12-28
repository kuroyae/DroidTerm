package com.termux.app.backup;

import androidx.appcompat.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.view.View;
import android.os.SystemClock;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.WindowInsetsControllerCompat;

import com.termux.R;
import com.termux.app.activities.SettingsActivity;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, qualifiers = "w360dp-h740dp-xhdpi")
public class BackupFragmentTest {
    private final Uri file = Uri.parse("content://test/DroidTerm-20261223-201500.tar.zst");
    private SettingsActivity activity;
    private BackupFragment fragment;

    @Before public void setup() {
        BackupService.job = null;
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(BackupService.PREFS, Context.MODE_PRIVATE).edit()
            .putString("entry0", (System.currentTimeMillis() - 2 * 86400000L) + " 1288490188 tar.zst").apply();
        activity = Robolectric.buildActivity(SettingsActivity.class,
            new Intent(context, SettingsActivity.class).putExtra("backup", true)).setup().get();
        fragment = (BackupFragment) activity.getSupportFragmentManager().findFragmentById(R.id.settings);
        fragment.setUsage(null, null); // Sizes stay for the next visit.
    }

    @After public void cleanup() {
        BackupService.job = null;
    }

    private BackupService.Job job(boolean restore) {
        BackupService.Job job = new BackupService.Job(activity, file, restore, TermuxArchive.Scope.BOTH, true, false,
            Collections.emptySet());
        job.name = "DroidTerm-20261223-201500.tar.zst";
        BackupService.job = job;
        return job;
    }

    private boolean visible(int id) {
        return activity.findViewById(id).isShown();
    }

    private String text(int id) {
        return ((TextView) activity.findViewById(id)).getText().toString();
    }

    private void sizes() {
        TermuxArchive.Usage home = new TermuxArchive.Usage();
        home.total = 4300000000L;
        home.caches = 200000000L;
        home.folders.put(".cache", 200000000L);
        home.folders.put("projects", 600000000L);
        home.folders.put("kernel", 1200000000L);
        TermuxArchive.Usage usr = new TermuxArchive.Usage();
        usr.total = 7600000000L;
        usr.caches = 2200000000L;
        fragment.setUsage(home, usr);
    }

    private CompoundButton box(ListView list, int position) {
        return list.getAdapter().getView(position, null, list).findViewById(R.id.backup_folder_name);
    }

    private float weight(int id) {
        return ((LinearLayout.LayoutParams) activity.findViewById(id).getLayoutParams()).weight;
    }

    @Test public void skippingCachesIsOnByDefaultAndChangesTheSizes() {
        sizes();
        CompoundButton cache = activity.findViewById(R.id.backup_cache);
        assertTrue(cache.isChecked());
        assertTrue(cache.getText().toString(), cache.getText().toString().contains("2.40 GB"));
        assertEquals("4.10 GB", text(R.id.backup_home_size));
        assertEquals("5.40 GB", text(R.id.backup_usr_size));
        cache.setChecked(false);
        assertEquals("4.30 GB", text(R.id.backup_home_size));
        assertEquals("7.60 GB", text(R.id.backup_usr_size));
        assertEquals("Back up 11.90 GB", text(R.id.backup_save));
    }

    @Test public void sizesAppearOneByOneAndStayWhileMeasuringAgain() throws Exception {
        Path root = activity.getFilesDir().toPath();
        Files.createDirectories(root.resolve("home/project"));
        Files.write(root.resolve("home/project/file"), new byte[5000]);
        fragment.scan(); // There is no usr folder.
        assertTrue(text(R.id.backup_home_size), text(R.id.backup_home_size).endsWith("…"));
        assertTrue(visible(R.id.backup_measuring));
        assertFalse(visible(R.id.backup_split));
        assertEquals(activity.getString(R.string.backup_measuring), text(R.id.backup_measured));
        assertTrue(text(R.id.backup_folders).endsWith(activity.getString(R.string.backup_folders_measuring)));
        for (int i = 0; i < 100 && (text(R.id.backup_home_size) + text(R.id.backup_usr_size)).contains("…"); i++) {
            Thread.sleep(50);
            ShadowLooper.idleMainLooper();
        }
        assertEquals("5.00 kB", text(R.id.backup_home_size));
        assertEquals("Unavailable", text(R.id.backup_usr_size));
        assertFalse(visible(R.id.backup_measuring));
        assertEquals(activity.getString(R.string.backup_unmeasured), text(R.id.backup_measured));
        assertTrue(activity.findViewById(R.id.backup_folders).isEnabled());
        sizes();
        assertEquals("9.50 GB of 11.90 GB selected", text(R.id.backup_measured));
        fragment.scan();
        assertTrue(visible(R.id.backup_split));
        assertFalse(visible(R.id.backup_measuring));
        assertEquals(activity.getString(R.string.backup_updating), text(R.id.backup_measured));
        assertEquals("4.10 GB", text(R.id.backup_home_size));
        assertEquals("5.40 GB", text(R.id.backup_usr_size));
    }

    @Test public void foldersLeftOutAreRememberedAndLeaveTheBarEmpty() {
        sizes();
        assertTrue(text(R.id.backup_folders).endsWith("All included"));
        activity.findViewById(R.id.backup_folders).performClick();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        ListView list = dialog.findViewById(R.id.backup_folders_list);
        assertEquals(2, list.getAdapter().getCount()); // The switch already covers .cache.
        assertEquals("kernel", box(list, 0).getText().toString());
        box(list, 0).setChecked(false);
        String summary = ((TextView) dialog.findViewById(R.id.backup_folders_summary)).getText().toString();
        assertTrue(summary, summary.startsWith("2.90 GB of 4.10 GB"));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        ShadowLooper.idleMainLooper();

        assertTrue(text(R.id.backup_folders), text(R.id.backup_folders).endsWith("1 folder left out, 1.20 GB"));
        assertEquals("2.90 GB", text(R.id.backup_home_size));
        assertEquals(2.9e9f, weight(R.id.backup_home_bar), 1e4f);
        assertEquals(11.9e9f, ((LinearLayout) activity.findViewById(R.id.backup_split)).getWeightSum(), 1e4f);
        ((CompoundButton) activity.findViewById(R.id.backup_home)).setChecked(false);
        assertFalse(visible(R.id.backup_folders));
        ((CompoundButton) activity.findViewById(R.id.backup_home)).setChecked(true);

        dialog = fragment.chooseFolders();
        list = dialog.findViewById(R.id.backup_folders_list);
        assertFalse(box(list, 0).isChecked());
        fragment.scan(); // Returning to the app measures again.
        assertEquals("kernel", box(list, 0).getText().toString());
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        assertTrue(dialog.isShowing());
        assertTrue(box(list, 0).isChecked());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        ShadowLooper.idleMainLooper();
        sizes();
        assertEquals("2.90 GB", text(R.id.backup_home_size));
    }

    @Test public void confirmationNamesFoldersMissingFromHome() {
        AlertDialog dialog = fragment.confirm(file, new BackupService.Document());
        TextView note = dialog.findViewById(R.id.backup_confirm_missing);
        fragment.showMissing(dialog, BackupService.missingMessage(activity, Collections.emptyList()));
        assertEquals(View.GONE, note.getVisibility());
        fragment.showMissing(dialog, BackupService.missingMessage(activity, Arrays.asList("kernel", "music")));
        assertEquals(View.VISIBLE, note.getVisibility());
        assertTrue(note.getText().toString().startsWith("Not in this backup: kernel, music\n"));
        ((RadioButton) dialog.findViewById(R.id.backup_confirm_usr)).setChecked(true);
        assertEquals(View.GONE, note.getVisibility());
    }

    @Test public void choicesShowSizesAndTheButtonShowsTheTotal() {
        sizes();
        assertTrue(visible(R.id.backup_choose));
        assertFalse(visible(R.id.backup_running));
        assertFalse(visible(R.id.backup_result));
        String both = text(R.id.backup_save);
        ((CompoundButton) activity.findViewById(R.id.backup_usr)).setChecked(false);
        assertEquals("Back up " + text(R.id.backup_home_size), text(R.id.backup_save));
        ((CompoundButton) activity.findViewById(R.id.backup_usr)).setChecked(true);
        assertEquals(both, text(R.id.backup_save));
        assertTrue(text(R.id.backup_history).contains("1.29"));
    }

    private void assertToolbarIsReadable() {
        Toolbar toolbar = activity.findViewById(com.termux.shared.R.id.toolbar);
        assertEquals(activity.getString(R.string.backup_title), toolbar.getTitle().toString());
        int background = ((ColorDrawable) toolbar.getBackground()).getColor();
        for (int i = 0; i < toolbar.getChildCount(); i++) {
            if (!(toolbar.getChildAt(i) instanceof TextView)) continue;
            int color = ((TextView) toolbar.getChildAt(i)).getCurrentTextColor();
            assertTrue(ColorUtils.calculateContrast(color, background) > 4.5);
            return;
        }
        throw new AssertionError("No title");
    }

    @Test public void toolbarNamesTheScreenAndIsReadable() {
        assertToolbarIsReadable();
        assertTrue(new WindowInsetsControllerCompat(activity.getWindow(), activity.getWindow().getDecorView())
            .isAppearanceLightStatusBars());
    }

    @Test @Config(qualifiers = "w360dp-h740dp-night-xhdpi") public void toolbarIsReadableAtNight() {
        assertToolbarIsReadable();
        assertFalse(new WindowInsetsControllerCompat(activity.getWindow(), activity.getWindow().getDecorView())
            .isAppearanceLightStatusBars());
    }

    @Test public void oneFolderAlwaysStaysSelected() {
        CompoundButton home = activity.findViewById(R.id.backup_home);
        CompoundButton usr = activity.findViewById(R.id.backup_usr);
        home.setChecked(false);
        usr.setChecked(false);
        assertTrue(usr.isChecked());
        assertFalse(home.isChecked());
    }

    @Test @Config(qualifiers = "w360dp-h740dp-night-xhdpi") public void runningJobReplacesTheChoices() {
        BackupService.Job job = job(false);
        job.total = 3865470565L;
        job.bytes = 1630000000L;
        job.compressed = 541165879L;
        job.started = SystemClock.elapsedRealtime() - 60000;
        job.archive.current = "usr/lib/python3.12/site-packages/numpy/core/_multiarray_umath.so";
        fragment.render();
        assertFalse(visible(R.id.backup_choose));
        assertFalse(visible(R.id.backup_save));
        assertTrue(visible(R.id.backup_pause));
        assertEquals("42%", text(R.id.backup_percent));
        assertTrue(text(R.id.backup_metrics).contains("left"));
        job.swapping = true;
        fragment.render();
        assertFalse(visible(R.id.backup_actions));
        assertFalse(visible(R.id.backup_percent));
    }

    @Test public void finishedBackupStaysUntilDismissed() {
        sizes();
        BackupService.Job job = job(false);
        job.compressed = 1288490188L;
        job.elapsed = 201000;
        job.archive.files = 48211;
        job.outcome = R.string.backup_saved;
        job.result = activity.getString(R.string.backup_skipped, 1, "home/.ssh/root-key");
        fragment.render();
        assertTrue(visible(R.id.backup_result));
        assertTrue(visible(R.id.backup_choose));
        String detail = text(R.id.backup_result_detail);
        assertTrue(detail, detail.contains(job.name) && detail.contains("48,211 files") && detail.contains("root-key"));
        activity.findViewById(R.id.backup_dismiss).performClick();
        assertFalse(visible(R.id.backup_result));
        assertNull(BackupService.job);
    }

    @Test public void failedRestoreSaysThatFilesWereNotChanged() {
        BackupService.Job job = job(true);
        job.run(); // No provider serves this URI.
        fragment.render();
        assertEquals(activity.getString(R.string.backup_restore_error), text(R.id.backup_result_title));
        assertTrue(text(R.id.backup_result_detail).contains(activity.getString(R.string.backup_unchanged)));
    }

    private Path previousCopy() throws Exception {
        Path root = activity.getFilesDir().toPath();
        Files.createDirectories(root.resolve("home"));
        Files.createDirectories(root.resolve("usr"));
        Path copy = Files.createDirectories(root.resolve("previous-42"));
        Files.createDirectory(copy.resolve("home"));
        Files.write(copy.resolve("home/file"), new byte[5000]);
        fragment.scan();
        waitForRow(true);
        return copy;
    }

    private void waitForRow(boolean shown) throws Exception {
        for (int i = 0; i < 100 && visible(R.id.backup_previous) != shown; i++) {
            Thread.sleep(50);
            ShadowLooper.idleMainLooper();
        }
        assertEquals(shown, visible(R.id.backup_previous));
    }

    @Test public void previousFilesAreDeletedOnlyAfterConfirmation() throws Exception {
        assertFalse(visible(R.id.backup_previous));
        Path copy = previousCopy();
        assertTrue(text(R.id.backup_previous), text(R.id.backup_previous).contains("5.00 kB"));

        activity.findViewById(R.id.backup_previous).performClick();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        ShadowLooper.idleMainLooper();
        assertTrue(Files.exists(copy.resolve("home/file")));

        activity.findViewById(R.id.backup_previous).performClick();
        dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        ShadowLooper.idleMainLooper();
        waitForRow(false);
        assertFalse(Files.exists(copy));
        assertTrue(Files.exists(activity.getFilesDir().toPath().resolve("home")));
    }

    @Test public void confirmationNamesTheFileAndUsesTheChosenFolder() {
        BackupService.Document document = new BackupService.Document();
        document.name = "phone.tar.gz";
        document.size = 1288490188L;
        AlertDialog dialog = fragment.confirm(file, document);
        String shown = ((TextView) dialog.findViewById(R.id.backup_confirm_file)).getText().toString();
        assertTrue(shown, shown.startsWith("phone.tar.gz\n1.29"));
        assertTrue(((RadioButton) dialog.findViewById(R.id.backup_confirm_both)).isChecked());
        ((RadioButton) dialog.findViewById(R.id.backup_confirm_home)).setChecked(true);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        ShadowLooper.idleMainLooper();
        assertTrue(BackupService.job.restore);
        assertEquals(TermuxArchive.Scope.HOME, BackupService.job.scope);
    }
}
