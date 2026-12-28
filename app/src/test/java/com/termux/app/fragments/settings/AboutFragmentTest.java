package com.termux.app.fragments.settings;

import android.app.Application;
import android.content.ClipboardManager;
import android.content.Context;
import android.widget.TextView;

import androidx.fragment.app.FragmentManager;
import androidx.preference.Preference;

import com.termux.BuildConfig;
import com.termux.R;
import com.termux.app.activities.SettingsActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class AboutFragmentTest {
    @Test
    public void opensFromSettingsCopiesVersionAndRestoresTitle() {
        SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        CharSequence title = activity.getTitle();
        FragmentManager manager = activity.getSupportFragmentManager();
        SettingsActivity.RootPreferencesFragment root =
            (SettingsActivity.RootPreferencesFragment) manager.findFragmentById(R.id.settings);
        Preference about = root.findPreference("about");
        assertNotNull(about);
        about.performClick();
        manager.executePendingTransactions();
        assertTrue(manager.findFragmentById(R.id.settings) instanceof AboutFragment);
        assertEquals(activity.getString(R.string.about_title), activity.getTitle());

        TextView version = activity.findViewById(R.id.about_version);
        assertEquals(BuildConfig.VERSION_NAME, version.getText().toString());
        version.performClick();
        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        assertEquals(BuildConfig.VERSION_NAME, clipboard.getPrimaryClip().getItemAt(0).getText().toString());

        activity.findViewById(R.id.about_source).performClick();
        assertEquals("https://github.com/kuroyae/DroidTerm",
            shadowOf(activity).getNextStartedActivity().getDataString());
        assertTrue(manager.popBackStackImmediate());
        assertEquals(title, activity.getTitle());
    }
}
