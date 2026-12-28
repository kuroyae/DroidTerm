package com.termux.app.fragments.settings.termux;

import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;
import androidx.fragment.app.Fragment;

import com.termux.R;
import com.termux.app.terminal.TerminalThemes;
import com.termux.app.terminal.TerminalThemes.Theme;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.interact.TextInputDialogUtils;
import com.termux.terminal.TextStyle;

import java.io.IOException;
import java.util.List;

@Keep
public final class ThemesFragment extends Fragment {
    private interface Change {
        void run() throws IOException;
    }

    private TerminalThemes themes;
    private AlertDialog dialog;

    public ThemesFragment() {
        super(R.layout.terminal_themes);
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle state) {
        if (themes == null) themes = new TerminalThemes(requireContext().getAssets());
        view.findViewById(R.id.theme_save).setOnClickListener(v -> askName());
    }

    @Override
    public void onResume() {
        super.onResume();
        // A script may have changed the colors in the meantime.
        refresh();
    }

    @Override
    public void onDestroyView() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
        super.onDestroyView();
    }

    void use(TerminalThemes themes) {
        this.themes = themes;
        refresh();
    }

    private void change(Change change) {
        try {
            change.run();
        } catch (IOException e) {
            Logger.logStackTraceWithMessage("ThemesFragment", "Failed to change the colors", e);
            Toast.makeText(requireContext(), R.string.themes_error, Toast.LENGTH_SHORT).show();
        }
        refresh();
    }

    private void refresh() {
        View view = getView();
        if (view == null) return;
        List<Theme> all = themes.list();
        Theme active = themes.active(all);
        int[] colors = themes.colors();

        ((TextView) view.findViewById(R.id.theme_name)).setText(
            active == null ? getString(R.string.themes_unsaved) : active.name);
        view.findViewById(R.id.theme_save).setEnabled(active == null);
        TextView preview = view.findViewById(R.id.theme_preview);
        preview.setBackground(shape(colors[TextStyle.COLOR_INDEX_BACKGROUND], 12, outline(colors), 1));
        preview.setTextColor(colors[TextStyle.COLOR_INDEX_FOREGROUND]);
        preview.setText(sample(colors));
        showColors(view.findViewById(R.id.theme_colors), colors);

        LinearLayout list = view.findViewById(R.id.theme_list);
        list.removeAllViews();
        addSection(list, R.string.themes_saved, all, active, theme -> theme.isSaved());
        addSection(list, R.string.themes_dark, all, active, theme -> !theme.isSaved() && !theme.isLight());
        addSection(list, R.string.themes_light, all, active, theme -> !theme.isSaved() && theme.isLight());
    }

    private interface Filter {
        boolean accepts(Theme theme);
    }

    private void addSection(LinearLayout list, int title, List<Theme> all, Theme active, Filter filter) {
        boolean empty = true;
        for (Theme theme : all) {
            if (!filter.accepts(theme)) continue;
            if (empty) {
                TextView header = new TextView(requireContext());
                header.setText(title);
                header.setTypeface(Typeface.DEFAULT_BOLD);
                header.setPadding(0, dp(24), 0, dp(4));
                list.addView(header);
                if (title == R.string.themes_saved) {
                    TextView summary = new TextView(requireContext());
                    summary.setText(R.string.themes_saved_summary);
                    list.addView(summary);
                }
            }
            empty = false;
            list.addView(row(theme, theme == active));
        }
    }

    /** Each theme is shown in its own colors. */
    private View row(Theme theme, boolean active) {
        int[] colors = theme.colors;
        int foreground = colors[TextStyle.COLOR_INDEX_FOREGROUND];
        LinearLayout row = new LinearLayout(requireContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(16), dp(8), dp(16), dp(8));
        row.setBackground(shape(colors[TextStyle.COLOR_INDEX_BACKGROUND], 12,
            active ? colors[4] : outline(colors), active ? 3 : 1));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        row.setLayoutParams(params);

        TextView name = new TextView(requireContext());
        name.setText(active ? "✓ " + theme.name : theme.name);
        name.setTextColor(foreground);
        name.setTextSize(15);
        row.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        for (int i = 1; i <= 6; i++) {
            View dot = new View(requireContext());
            dot.setBackground(shape(colors[i], 7, 0, 0));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(14), dp(14));
            size.setMarginStart(dp(5));
            row.addView(dot, size);
        }

        row.setSelected(active);
        row.setContentDescription(theme.name);
        row.setOnClickListener(v -> change(() -> themes.apply(theme)));
        if (theme.isSaved()) row.setOnLongClickListener(v -> {
            show(new AlertDialog.Builder(requireContext())
                .setMessage(getString(R.string.themes_delete, theme.name))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.themes_delete_confirm, (d, which) -> change(() -> themes.delete(theme))));
            return true;
        });
        return row;
    }

    private void showColors(LinearLayout container, int[] colors) {
        container.removeAllViews();
        LinearLayout main = new LinearLayout(requireContext());
        addMain(main, R.string.themes_foreground, TextStyle.COLOR_INDEX_FOREGROUND, colors);
        addMain(main, R.string.themes_background, TextStyle.COLOR_INDEX_BACKGROUND, colors);
        addMain(main, R.string.themes_cursor, TextStyle.COLOR_INDEX_CURSOR, colors);
        container.addView(main);
        String[] names = getResources().getStringArray(R.array.themes_color_names);
        for (int start = 0; start < 16; start += 8) {
            LinearLayout line = new LinearLayout(requireContext());
            for (int i = start; i < start + 8; i++)
                line.addView(swatch(new View(requireContext()), names[i], i, colors),
                    new LinearLayout.LayoutParams(0, dp(48), 1));
            container.addView(line);
        }
    }

    private void addMain(LinearLayout line, int name, int index, int[] colors) {
        TextView label = new TextView(requireContext());
        label.setText(name);
        label.setGravity(Gravity.CENTER);
        label.setTextColor(ColorUtils.calculateLuminance(colors[index]) > 0.4 ? Color.BLACK : Color.WHITE);
        line.addView(swatch(label, getString(name), index, colors), new LinearLayout.LayoutParams(0, dp(56), 1));
    }

    private View swatch(View view, String name, int index, int[] colors) {
        // The gaps between the colors still take touches.
        view.setBackground(new InsetDrawable(shape(colors[index], 8, 0x80808080, 1), dp(3)));
        view.setContentDescription(getString(R.string.themes_color_description, name, TerminalThemes.hex(colors[index])));
        view.setTag(index);
        view.setOnClickListener(v -> editColor(name, index, colors[index]));
        return view;
    }

    private void editColor(String name, int index, int initial) {
        View content = getLayoutInflater().inflate(R.layout.terminal_theme_color, null);
        View patch = content.findViewById(R.id.color_patch);
        EditText hex = content.findViewById(R.id.color_hex);
        SeekBar[] sliders = { content.findViewById(R.id.color_hue), content.findViewById(R.id.color_saturation),
            content.findViewById(R.id.color_brightness) };
        AlertDialog editor = show(new AlertDialog.Builder(requireContext())
            .setTitle(name)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, (d, which) -> {
                int color = TerminalThemes.parseHex(hex.getText().toString());
                if (color != 0 && color != initial) change(() -> themes.setColor(index, color));
            }));

        // The text holds the color. Sliders only follow it when it was typed.
        boolean[] sliding = { false };
        hex.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) {
                int color = TerminalThemes.parseHex(text.toString());
                editor.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(color != 0);
                if (color == 0) return;
                patch.setBackground(shape(color, 8, 0x80808080, 1));
                if (sliding[0]) return;
                float[] hsv = new float[3];
                Color.colorToHSV(color, hsv);
                sliders[0].setProgress(Math.round(hsv[0]) % 360);
                sliders[1].setProgress(Math.round(hsv[1] * 100));
                sliders[2].setProgress(Math.round(hsv[2] * 100));
            }
        });
        SeekBar.OnSeekBarChangeListener listener = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (!fromUser) return;
                sliding[0] = true;
                hex.setText(TerminalThemes.hex(Color.HSVToColor(new float[] { sliders[0].getProgress(),
                    sliders[1].getProgress() / 100f, sliders[2].getProgress() / 100f })));
                sliding[0] = false;
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        };
        for (SeekBar slider : sliders) slider.setOnSeekBarChangeListener(listener);
        hex.setText(TerminalThemes.hex(initial));
    }

    private void askName() {
        TextInputDialogUtils.textInput(requireActivity(), R.string.themes_save_title, null,
            R.string.themes_save_confirm, text -> {
                String name = text.trim();
                if (!TerminalThemes.isValidName(name)) {
                    Toast.makeText(requireContext(), R.string.themes_invalid_name, Toast.LENGTH_SHORT).show();
                } else if (themes.exists(name)) {
                    show(new AlertDialog.Builder(requireContext())
                        .setMessage(getString(R.string.themes_replace, name))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.themes_replace_confirm, (d, which) -> change(() -> themes.save(name))));
                } else {
                    change(() -> themes.save(name));
                }
            }, -1, null, -1, null, null);
    }

    private AlertDialog show(AlertDialog.Builder builder) {
        if (dialog != null) dialog.dismiss();
        dialog = builder.show();
        return dialog;
    }

    private static CharSequence sample(int[] colors) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        add(text, "~/project ", colors[4]);
        add(text, "main\n", colors[5]);
        add(text, "❯ ", colors[2]);
        text.append("ls\n");
        add(text, "src  ", colors[12]);
        add(text, "build.sh  ", colors[10]);
        text.append("README.md\n");
        add(text, "error: ", colors[1]);
        text.append("not found\n");
        add(text, "warning: ", colors[3]);
        add(text, "unused  ", colors[6]);
        add(text, "# comment\n", colors[8]);
        add(text, "❯ ", colors[2]);
        int start = text.length();
        text.append("\u00a0");
        text.setSpan(new BackgroundColorSpan(colors[TextStyle.COLOR_INDEX_CURSOR]), start, text.length(),
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    private static void add(SpannableStringBuilder text, String part, int color) {
        int start = text.length();
        text.append(part);
        text.setSpan(new ForegroundColorSpan(color), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static int outline(int[] colors) {
        return ColorUtils.setAlphaComponent(colors[TextStyle.COLOR_INDEX_FOREGROUND], 70);
    }

    private GradientDrawable shape(int color, int radius, int stroke, int width) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (width > 0) shape.setStroke(dp(width), stroke);
        return shape;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
