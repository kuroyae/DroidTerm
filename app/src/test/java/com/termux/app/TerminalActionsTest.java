package com.termux.app;

import android.app.Application;
import android.content.Context;
import android.view.View;
import android.widget.TextView;

import org.robolectric.RuntimeEnvironment;

import com.termux.R;
import com.termux.app.activities.SettingsActivity;
import com.termux.app.fragments.settings.termux.TerminalViewPreferencesFragment;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class TerminalActionsTest {
    @Test
    public void appearanceOpensBuiltInControlsWithoutPlugin() {
        Context context = RuntimeEnvironment.getApplication();
        SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class,
            SettingsActivity.appearanceIntent(context)).setup().get();
        assertTrue(activity.getSupportFragmentManager().findFragmentById(R.id.settings)
            instanceof TerminalViewPreferencesFragment);
    }

    @Test
    public void sheetInvokesActionOnceAndDisablesStopForExitedSessions() {
        Context context = RuntimeEnvironment.getApplication();
        SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class,
            SettingsActivity.appearanceIntent(context)).setup().get();
        TerminalActions sheet = new TerminalActions(activity);
        AtomicInteger count = new AtomicInteger();
        sheet.section(R.string.actions_session);
        sheet.add(R.drawable.ic_ui_settings, R.string.action_open_settings, count::incrementAndGet);
        sheet.check(R.drawable.ic_ui_screen, R.string.action_toggle_keep_screen_on, true, count::incrementAndGet);
        sheet.destructive(R.drawable.ic_ui_stop, "Stop", false, count::incrementAndGet);
        sheet.show();
        assertFalse(find(sheet, "Stop").isEnabled());
        find(sheet, activity.getString(R.string.action_open_settings)).performClick();
        assertEquals(1, count.get());
        assertFalse(sheet.isShowing());
    }

    private View find(TerminalActions sheet, String label) {
        ArrayList<View> views = new ArrayList<>();
        sheet.getWindow().getDecorView().findViewsWithText(views, label, View.FIND_VIEWS_WITH_TEXT);
        for (View view : views)
            if (view instanceof TextView && label.contentEquals(((TextView) view).getText())) return view;
        throw new AssertionError(label);
    }
}
