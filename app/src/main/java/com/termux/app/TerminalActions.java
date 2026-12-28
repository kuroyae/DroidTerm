package com.termux.app;

import android.content.Context;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.widget.NestedScrollView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.materialswitch.MaterialSwitch;

import com.termux.R;

final class TerminalActions extends BottomSheetDialog {
    private final LinearLayout content;

    TerminalActions(Context host) {
        super(new ContextThemeWrapper(host, R.style.DroidSettings));
        NestedScrollView scroll = new NestedScrollView(getContext());
        content = new LinearLayout(getContext());
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), dp(4), dp(12), dp(24));
        scroll.addView(content);
        setContentView(scroll);
        getBehavior().setSkipCollapsed(true);
        getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
    }

    private int dp(int value) {
        return Math.round(value * getContext().getResources().getDisplayMetrics().density);
    }

    void section(int title) {
        TextView label = new TextView(getContext());
        label.setTextAppearance(getContext(), com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
        label.setTextColor(MaterialColors.getColor(content, androidx.appcompat.R.attr.colorPrimary));
        label.setPadding(dp(16), dp(18), dp(16), dp(6));
        label.setText(title);
        ViewCompat.setAccessibilityHeading(label, true);
        content.addView(label);
    }

    private void bind(TextView row, CharSequence title, Runnable action) {
        row.setText(title);
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        row.setMinHeight(dp(48));
        row.setPaddingRelative(dp(16), dp(6), dp(16), dp(6));
        row.setOnClickListener(view -> {
            // Sharing needs the selected text until the action has consumed it.
            action.run();
            dismiss();
        });
        content.addView(row, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private MaterialButton button(int icon) {
        MaterialButton row = new MaterialButton(getContext(), null,
            com.google.android.material.R.attr.materialButtonTextButtonStyle);
        row.setIconResource(icon);
        row.setIconSize(dp(22));
        row.setIconPadding(dp(16));
        row.setTextSize(16);
        row.setTextColor(MaterialColors.getColor(content, com.google.android.material.R.attr.colorOnSurface));
        return row;
    }

    void add(int icon, int title, Runnable action) {
        bind(button(icon), getContext().getText(title), action);
    }

    void check(int icon, int title, boolean checked, Runnable action) {
        MaterialSwitch row = new MaterialSwitch(getContext());
        row.setChecked(checked);
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        row.setCompoundDrawablePadding(dp(14));
        row.setTextSize(16);
        bind(row, getContext().getText(title), action);
    }

    void destructive(int icon, String title, boolean enabled, Runnable action) {
        MaterialButton row = button(icon);
        int error = MaterialColors.getColor(content, androidx.appcompat.R.attr.colorError);
        row.setIconTint(android.content.res.ColorStateList.valueOf(error));
        row.setTextColor(error);
        row.setEnabled(enabled);
        if (!enabled) row.setAlpha(0.38f);
        bind(row, title, action);
    }
}
