package com.termux.app.fragments.settings.termux;

import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.chip.ChipGroup;
import com.termux.R;
import com.termux.app.terminal.Downloader;
import com.termux.app.terminal.TerminalThemes;
import com.termux.app.terminal.TerminalThemes.Theme;
import com.termux.app.terminal.ThemeCardView;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.interact.TextInputDialogUtils;
import com.termux.terminal.TextStyle;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

@Keep
public final class ThemesFragment extends Fragment {
    private static final String LOG_TAG = "ThemesFragment";

    private interface Change {
        void run() throws IOException;
    }

    private final Adapter adapter = new Adapter();
    private TerminalThemes themes;
    private AlertDialog dialog;
    private boolean updating;

    public ThemesFragment() {
        super(R.layout.terminal_themes);
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle state) {
        if (themes == null) themes = new TerminalThemes(requireContext());
        view.findViewById(R.id.theme_save).setOnClickListener(v -> askName());
        View editor = view.findViewById(R.id.theme_editor);
        view.findViewById(R.id.theme_edit).setOnClickListener(v ->
            editor.setVisibility(editor.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        ((ChipGroup) view.findViewById(R.id.catalog_source)).setOnCheckedStateChangeListener((group, ids) -> filter());
        ((ChipGroup) view.findViewById(R.id.theme_tone)).setOnCheckedStateChangeListener((group, ids) -> filter());
        ((EditText) view.findViewById(R.id.catalog_search)).addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) {
                filter();
            }
        });
        view.findViewById(R.id.catalog_action).setOnClickListener(v -> update());
        RecyclerView list = view.findViewById(R.id.catalog_list);
        int columns = Math.max(2, getResources().getConfiguration().screenWidthDp / 190);
        list.setLayoutManager(new GridLayoutManager(requireContext(), columns));
        list.setAdapter(adapter);
        loadOnline();
    }

    /** Read the themes downloaded earlier without holding up the screen. */
    private void loadOnline() {
        TerminalThemes source = themes;
        Downloader.LOCAL.execute(() -> {
            source.online();
            Downloader.MAIN.post(this::refresh);
        });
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
        loadOnline();
        refresh();
    }

    private void change(Change change) {
        try {
            change.run();
        } catch (IOException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to change the colors", e);
            Toast.makeText(requireContext(), R.string.themes_error, Toast.LENGTH_SHORT).show();
        }
        refresh();
    }

    private void update() {
        if (updating) return;
        updating = true;
        filter();
        TerminalThemes source = themes;
        Context app = requireContext().getApplicationContext();
        Downloader.NETWORK.execute(() -> {
            boolean done = false;
            try {
                source.update();
                done = true;
            } catch (IOException | RuntimeException e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Failed to download themes", e);
            }
            boolean success = done;
            Downloader.MAIN.post(() -> {
                updating = false;
                if (!success) Toast.makeText(app, R.string.catalog_error, Toast.LENGTH_LONG).show();
                refresh();
            });
        });
    }

    private void refresh() {
        View view = getView();
        if (view == null) return;
        Theme active = themes.active(false);
        int[] colors = themes.colors();
        ((TextView) view.findViewById(R.id.theme_name)).setText(
            active == null ? getString(R.string.themes_unsaved) : active.name);
        view.findViewById(R.id.theme_save).setEnabled(active == null || active.isOnline());
        TextView preview = view.findViewById(R.id.theme_preview);
        preview.setBackground(shape(colors[TextStyle.COLOR_INDEX_BACKGROUND], 12, outline(colors), 1));
        preview.setTextColor(colors[TextStyle.COLOR_INDEX_FOREGROUND]);
        preview.setText(sample(colors));
        showColors(view.findViewById(R.id.theme_colors), colors);
        adapter.colors = colors;
        filter();
    }

    /** Show the themes that match the chips and the search. */
    private void filter() {
        View view = getView();
        if (view == null) return;
        boolean online = ((ChipGroup) view.findViewById(R.id.catalog_source)).getCheckedChipId() == R.id.catalog_online;
        int tone = ((ChipGroup) view.findViewById(R.id.theme_tone)).getCheckedChipId();
        String query = ((EditText) view.findViewById(R.id.catalog_search)).getText().toString().trim().toLowerCase(Locale.ROOT);
        List<Theme> all = !online ? themes.list() : themes.isOnlineLoaded() ? themes.online() : Collections.emptyList();
        List<Theme> shown = new ArrayList<>();
        boolean saved = false;
        for (Theme theme : all) {
            saved |= theme.isSaved();
            if (tone == R.id.theme_dark && theme.isLight() || tone == R.id.theme_light && !theme.isLight()) continue;
            if (theme.name.toLowerCase(Locale.ROOT).contains(query)) shown.add(theme);
        }
        // Your own themes come first.
        if (saved) Collections.sort(shown, (a, b) -> Boolean.compare(b.isSaved(), a.isSaved()));
        adapter.show(shown);

        TextView status = view.findViewById(R.id.catalog_status);
        TextView action = view.findViewById(R.id.catalog_action);
        action.setVisibility(online ? View.VISIBLE : View.GONE);
        action.setEnabled(!updating);
        action.setText(all.isEmpty() ? R.string.catalog_download : R.string.catalog_update);
        if (online && updating) status.setText(R.string.catalog_working);
        else if (online && all.isEmpty()) status.setText(R.string.themes_online_empty);
        else if (shown.isEmpty()) status.setText(R.string.catalog_nothing);
        else if (online) status.setText(getString(R.string.themes_online_status, shown.size(),
            DateFormat.getDateFormat(requireContext()).format(new Date(themes.updated()))));
        else status.setText(saved ? getString(R.string.themes_saved_summary) : "");
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        Holder(View view) {
            super(view);
        }
    }

    /** Each theme is shown in its own colors. */
    private final class Adapter extends RecyclerView.Adapter<Holder> {
        private List<Theme> shown = Collections.emptyList();
        private int[] colors;

        void show(List<Theme> themes) {
            shown = themes;
            notifyDataSetChanged();
        }

        @Override public int getItemCount() {
            return shown.size();
        }

        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            ThemeCardView card = new ThemeCardView(parent.getContext());
            card.setLayoutParams(new RecyclerView.LayoutParams(
                RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT));
            return new Holder(card);
        }

        @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
            Theme theme = shown.get(position);
            ThemeCardView card = (ThemeCardView) holder.itemView;
            card.bind(theme, Arrays.equals(theme.colors, colors));
            card.setOnClickListener(v -> change(() -> themes.apply(theme)));
            card.setOnLongClickListener(!theme.isSaved() ? null : v -> {
                ThemesFragment.this.show(new MaterialAlertDialogBuilder(requireContext())
                    .setMessage(getString(R.string.themes_delete, theme.name))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.themes_delete_confirm, (d, which) -> change(() -> themes.delete(theme))));
                return true;
            });
            card.setLongClickable(theme.isSaved());
        }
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
        AlertDialog editor = show(new MaterialAlertDialogBuilder(requireContext())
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
        Theme active = themes.active(false);
        TextInputDialogUtils.textInput(requireActivity(), R.string.themes_save_title, active == null ? null : active.name,
            R.string.themes_save_confirm, text -> {
                String name = text.trim();
                if (!TerminalThemes.isValidName(name)) {
                    Toast.makeText(requireContext(), R.string.themes_invalid_name, Toast.LENGTH_SHORT).show();
                } else if (themes.exists(name)) {
                    show(new MaterialAlertDialogBuilder(requireContext())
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
