package com.termux.app.fragments.settings;

import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.termux.BuildConfig;
import com.termux.R;
import com.termux.app.models.UserAction;
import com.termux.shared.activities.ReportActivity;
import com.termux.shared.android.AndroidUtils;
import com.termux.shared.file.FileUtils;
import com.termux.shared.interact.ShareUtils;
import com.termux.shared.models.ReportInfo;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxUtils;

@Keep
public final class AboutFragment extends Fragment {
    private static final String PROJECT = "https://github.com/kuroyae/DroidTerm";
    private CharSequence previousTitle;

    public AboutFragment() {
        super(R.layout.about);
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle state) {
        previousTitle = requireActivity().getTitle();
        requireActivity().setTitle(R.string.about_title);

        TextView version = view.findViewById(R.id.about_version);
        version.setText(BuildConfig.VERSION_NAME);
        version.setContentDescription(getString(R.string.about_copy, BuildConfig.VERSION_NAME));
        version.setOnClickListener(v -> ShareUtils.copyTextToClipboard(requireContext(),
            getString(R.string.about_brand), BuildConfig.VERSION_NAME,
            Build.VERSION.SDK_INT < 33 ? getString(R.string.about_copied) : null));

        TextView platform = view.findViewById(R.id.about_platform);
        platform.setText(getString(R.string.about_platform, Build.VERSION.RELEASE,
            Build.VERSION.SDK_INT, BuildConfig.TERMUX_PACKAGE_VARIANT));

        link(view, R.id.about_source, PROJECT);
        link(view, R.id.about_issues, PROJECT + "/issues/new");
        link(view, R.id.about_license, PROJECT + "/blob/master/LICENSE.md");
        view.findViewById(R.id.about_diagnostics).setOnClickListener(this::showDiagnostics);
    }

    @Override
    public void onDestroyView() {
        requireActivity().setTitle(previousTitle);
        super.onDestroyView();
    }

    private void link(View root, int id, String url) {
        root.findViewById(id).setOnClickListener(v -> ShareUtils.openUrl(requireContext(), url));
    }

    private void showDiagnostics(View button) {
        button.setEnabled(false);
        Context context = requireContext().getApplicationContext();
        String title = getString(R.string.about_diagnostics);
        new Thread(() -> {
            String report = TermuxUtils.getAppInfoMarkdownString(context,
                TermuxUtils.AppInfoMode.TERMUX_AND_PLUGIN_PACKAGES)
                + "\n\n" + AndroidUtils.getDeviceInfoMarkdownString(context, true)
                + "\n\n" + TermuxUtils.getImportantLinksMarkdownString(context);
            String action = UserAction.ABOUT.getName();
            ReportInfo info = new ReportInfo(action, TermuxConstants.TERMUX_APP.TERMUX_SETTINGS_ACTIVITY_NAME, title);
            info.setReportString(report);
            info.setReportSaveFileLabelAndPath(action, Environment.getExternalStorageDirectory() + "/" +
                FileUtils.sanitizeFileName(TermuxConstants.TERMUX_APP_NAME + "-" + action + ".log", true, true));

            ContextCompat.getMainExecutor(context).execute(() -> {
                button.setEnabled(true);
                if (isResumed() && button.isAttachedToWindow())
                    ReportActivity.startReportActivity(requireContext(), info);
            });
        }, "DroidTerm diagnostics").start();
    }
}
