package com.termux.app.backup;

import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.SystemClock;
import android.widget.CompoundButton;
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
    }

    @After public void cleanup() {
        BackupService.job = null;
    }

    private BackupService.Job job(boolean restore) {
        BackupService.Job job = new BackupService.Job(activity, file, restore, TermuxArchive.Scope.BOTH, true, false);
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
        fragment.setSizes(1503238553L, 2362232012L);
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
