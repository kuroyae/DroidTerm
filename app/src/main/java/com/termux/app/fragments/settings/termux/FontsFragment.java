package com.termux.app.fragments.settings.termux;

import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.chip.ChipGroup;
import com.termux.R;
import com.termux.app.terminal.Downloader;
import com.termux.app.terminal.TerminalFonts;
import com.termux.app.terminal.TerminalFonts.Font;
import com.termux.app.terminal.TerminalFonts.OnlineFont;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;
import com.termux.terminal.TerminalColors;
import com.termux.terminal.TextStyle;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Fonts are large, so everything that reads or writes them runs in the background. */
@Keep
public final class FontsFragment extends Fragment {
    private static final String LOG_TAG = "FontsFragment";
    private static final String SAMPLE = "~/project ❯ git status\n0O 1lI| {}[]() => != ===\nTiếng Việt: ặ ễ ộ ử ỵ đ\n"
        + "\ue0b0 \uf015 \uf07b \uf121 \ue725";

    private interface Change {
        void run() throws IOException;
    }

    /** A download, which goes on when the screen is closed. */
    private static final class Download {
        int percent;
        volatile boolean cancelled;
    }

    private final ActivityResultLauncher<String[]> picker = registerForActivityResult(
        new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri != null) add(uri);
        });
    private final Adapter adapter = new Adapter();
    private final Map<String, Download> downloads = new HashMap<>();
    private TerminalFonts fonts;
    private AlertDialog dialog;
    private boolean updating;
    private List<Font> installed = Collections.emptyList();
    private List<OnlineFont> online = Collections.emptyList();
    private Font active;

    public FontsFragment() {
        super(R.layout.terminal_fonts);
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle state) {
        if (fonts == null) fonts = new TerminalFonts(requireContext());
        view.findViewById(R.id.font_add).setOnClickListener(v -> {
            try {
                // Providers disagree about the type of font files.
                picker.launch(new String[] { "*/*" });
            } catch (ActivityNotFoundException e) {
                Toast.makeText(requireContext(), R.string.background_no_picker, Toast.LENGTH_SHORT).show();
            }
        });
        ((ChipGroup) view.findViewById(R.id.catalog_source)).setOnCheckedStateChangeListener((group, ids) -> filter());
        ((EditText) view.findViewById(R.id.catalog_search)).addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) {
                filter();
            }
        });
        view.findViewById(R.id.catalog_action).setOnClickListener(v -> update());
        RecyclerView list = view.findViewById(R.id.catalog_list);
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        list.setAdapter(adapter);

        int[] colors = TerminalColors.COLOR_SCHEME.mDefaultColors;
        TextView preview = view.findViewById(R.id.font_preview);
        GradientDrawable background = new GradientDrawable();
        background.setColor(colors[TextStyle.COLOR_INDEX_BACKGROUND]);
        background.setCornerRadius(12 * getResources().getDisplayMetrics().density);
        preview.setBackground(background);
        preview.setTextColor(colors[TextStyle.COLOR_INDEX_FOREGROUND]);
        preview.setHorizontallyScrolling(true);
        preview.setText(SAMPLE);
        bindSize(view, preview);
    }

    private void bindSize(View view, TextView preview) {
        TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(requireContext());
        SeekBar slider = view.findViewById(R.id.font_size);
        TextView label = view.findViewById(R.id.font_size_label);
        if (preferences == null) {
            slider.setVisibility(View.GONE);
            label.setVisibility(View.GONE);
            return;
        }
        int[] sizes = TermuxAppSharedPreferences.getDefaultFontSizes(requireContext());
        int current = preferences.getFontSize(), smallest = sizes[1];
        // The largest size allowed only fits a few letters on the screen.
        int largest = Math.min(sizes[2], Math.max(current, sizes[0] * 3));
        slider.setSaveEnabled(false);
        // Pinching in the terminal takes steps of two as well.
        slider.setMax((largest - smallest) / 2);
        slider.setProgress((current - smallest) / 2);
        label.setText(getString(R.string.fonts_size, current));
        preview.setTextSize(TypedValue.COMPLEX_UNIT_PX, current);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (!fromUser) return;
                int size = smallest + value * 2;
                label.setText(getString(R.string.fonts_size, size));
                preview.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
                preferences.setFontSize(size);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        reload();
    }

    @Override
    public void onDestroyView() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
        super.onDestroyView();
    }

    void use(TerminalFonts fonts) {
        this.fonts = fonts;
        reload();
    }

    private void reload() {
        change(() -> {}, R.string.fonts_error);
    }

    /** Run a change in the background, then show the result. */
    private void change(Change change, int error) {
        TerminalFonts source = fonts;
        Context app = requireContext().getApplicationContext();
        Downloader.LOCAL.execute(() -> {
            boolean failed = false;
            try {
                change.run();
            } catch (IOException | RuntimeException e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Failed to change the font", e);
                failed = true;
            }
            List<Font> list = source.list();
            List<OnlineFont> catalog = source.online();
            Font current = null;
            Typeface face = Typeface.MONOSPACE;
            try {
                current = source.active(list);
                File file = source.currentFile();
                if (file != null) face = Typeface.createFromFile(file);
            } catch (IOException | RuntimeException e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Failed to read the font in use", e);
            }
            boolean showError = failed;
            Font found = current;
            Typeface shown = face;
            Downloader.MAIN.post(() -> {
                if (showError) Toast.makeText(app, error, Toast.LENGTH_SHORT).show();
                View view = getView();
                if (view == null || source != fonts) return;
                installed = list;
                online = catalog;
                active = found;
                ((TextView) view.findViewById(R.id.font_name)).setText(
                    found == null ? getString(R.string.fonts_unknown) : name(found));
                ((TextView) view.findViewById(R.id.font_preview)).setTypeface(shown);
                filter();
            });
        });
    }

    private String name(Font font) {
        return font.name == null ? getString(R.string.fonts_system) : font.name;
    }

    private void add(Uri uri) {
        Context app = requireContext().getApplicationContext();
        TerminalFonts source = fonts;
        change(() -> {
            String name = null;
            try (Cursor cursor = app.getContentResolver().query(uri, new String[] { OpenableColumns.DISPLAY_NAME },
                null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
            }
            try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new FileNotFoundException();
                source.apply(source.add(name, in));
            }
        }, R.string.fonts_error);
    }

    private void update() {
        if (updating) return;
        updating = true;
        filter();
        TerminalFonts source = fonts;
        Context app = requireContext().getApplicationContext();
        Downloader.NETWORK.execute(() -> {
            boolean done = false;
            try {
                source.update();
                done = true;
            } catch (IOException | RuntimeException e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Failed to download the list of fonts", e);
            }
            boolean success = done;
            Downloader.MAIN.post(() -> {
                updating = false;
                if (!success) Toast.makeText(app, R.string.catalog_error, Toast.LENGTH_LONG).show();
                if (getView() == null) return;
                filter();
                reload();
            });
        });
    }

    /** Download a font and use it right away. */
    private void download(OnlineFont font) {
        Download running = downloads.get(font.name);
        if (running != null) {
            running.cancelled = true;
            return;
        }
        Download download = new Download();
        downloads.put(font.name, download);
        adapter.notifyDataSetChanged();
        TerminalFonts source = fonts;
        Context app = requireContext().getApplicationContext();
        Downloader.NETWORK.execute(() -> {
            Font done = null;
            try {
                if (!download.cancelled) done = source.download(font, bytes -> {
                    int percent = (int) Math.min(100, bytes * 100 / Math.max(1, font.size));
                    if (percent != download.percent) {
                        download.percent = percent;
                        Downloader.MAIN.post(adapter::notifyDataSetChanged);
                    }
                    return !download.cancelled;
                });
            } catch (IOException | RuntimeException e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Failed to download " + font.name, e);
            }
            Font result = done;
            Downloader.MAIN.post(() -> {
                downloads.remove(font.name);
                if (result == null && !download.cancelled) Toast.makeText(app,
                    app.getString(R.string.fonts_download_error, font.name), Toast.LENGTH_LONG).show();
                if (getView() == null) return;
                adapter.notifyDataSetChanged();
                // Do not change the font behind the user's back after they left.
                if (result != null) change(() -> source.apply(result), R.string.fonts_error);
            });
        });
    }

    private void filter() {
        View view = getView();
        if (view == null) return;
        boolean catalog = ((ChipGroup) view.findViewById(R.id.catalog_source)).getCheckedChipId() == R.id.catalog_online;
        String query = ((EditText) view.findViewById(R.id.catalog_search)).getText().toString().trim().toLowerCase(Locale.ROOT);
        List<Object> shown = new ArrayList<>();
        if (catalog) {
            for (OnlineFont font : online)
                if ((font.name + " " + font.family).toLowerCase(Locale.ROOT).contains(query)) shown.add(font);
        } else {
            for (Font font : installed)
                if (name(font).toLowerCase(Locale.ROOT).contains(query)) shown.add(font);
        }
        adapter.shown = shown;
        adapter.notifyDataSetChanged();

        TextView status = view.findViewById(R.id.catalog_status);
        TextView action = view.findViewById(R.id.catalog_action);
        action.setVisibility(catalog ? View.VISIBLE : View.GONE);
        action.setEnabled(!updating);
        action.setText(online.isEmpty() ? R.string.catalog_download : R.string.catalog_update);
        if (catalog && updating) status.setText(R.string.catalog_working);
        else if (catalog && online.isEmpty()) status.setText(R.string.fonts_online_empty);
        else if (shown.isEmpty()) status.setText(R.string.catalog_nothing);
        else if (catalog) status.setText(getString(R.string.fonts_online_status, shown.size(),
            DateFormat.getDateFormat(requireContext()).format(new Date(fonts.updated()))));
        else status.setText(installed.size() > 1 ? getString(R.string.fonts_installed_hint) : "");
    }

    private Font installed(String name) {
        for (Font font : installed) if (name.equals(font.name)) return font;
        return null;
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final TextView title, details, state;

        Holder(View view) {
            super(view);
            title = view.findViewById(R.id.font_title);
            details = view.findViewById(R.id.font_details);
            state = view.findViewById(R.id.font_state);
        }
    }

    private final class Adapter extends RecyclerView.Adapter<Holder> {
        private List<Object> shown = Collections.emptyList();
        private final Map<File, Typeface> faces = new HashMap<>();

        @Override public int getItemCount() {
            return shown.size();
        }

        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new Holder(getLayoutInflater().inflate(R.layout.item_font, parent, false));
        }

        @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
            Object item = shown.get(position);
            Font font = item instanceof Font ? (Font) item : installed(((OnlineFont) item).name);
            boolean inUse = font != null && font == active;
            String title = font == null ? ((OnlineFont) item).name : name(font);
            holder.title.setText(title);
            holder.title.setTypeface(font == null ? Typeface.DEFAULT : face(font));
            holder.itemView.setSelected(inUse);

            Download download = item instanceof OnlineFont ? downloads.get(title) : null;
            if (download != null) holder.state.setText(getString(R.string.fonts_progress, download.percent));
            else holder.state.setText(inUse ? "✓" : font == null ? getString(R.string.fonts_get) : "");

            List<String> details = new ArrayList<>();
            if (item instanceof OnlineFont) {
                OnlineFont online = (OnlineFont) item;
                if (!online.family.equals(title)) details.add(online.family);
                details.add(Formatter.formatShortFileSize(requireContext(), online.size));
            } else if (font != null && font.file != null) {
                details.add(Formatter.formatShortFileSize(requireContext(), font.file.length()));
            }
            if (font != null && !font.vietnamese) details.add(getString(R.string.fonts_no_vietnamese));
            holder.details.setText(android.text.TextUtils.join(" · ", details));
            holder.details.setVisibility(details.isEmpty() ? View.GONE : View.VISIBLE);

            holder.itemView.setOnClickListener(v -> {
                if (font == null || download != null) download((OnlineFont) item);
                else {
                    TerminalFonts source = fonts;
                    change(() -> source.apply(font), R.string.fonts_error);
                }
            });
            boolean removable = item instanceof Font && font.file != null;
            holder.itemView.setOnLongClickListener(!removable ? null : v -> {
                askDelete(font);
                return true;
            });
            holder.itemView.setLongClickable(removable);
        }

        private Typeface face(Font font) {
            if (font.file == null) return Typeface.MONOSPACE;
            Typeface face = faces.get(font.file);
            if (face == null) {
                try {
                    face = Typeface.createFromFile(font.file);
                } catch (RuntimeException e) {
                    face = Typeface.DEFAULT; // Shown in the list, but refused when it is chosen.
                }
                faces.put(font.file, face);
            }
            return face;
        }
    }

    private void askDelete(Font font) {
        if (dialog != null) dialog.dismiss();
        TerminalFonts source = fonts;
        dialog = new MaterialAlertDialogBuilder(requireContext())
            .setMessage(getString(R.string.themes_delete, font.name))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.themes_delete_confirm, (d, which) ->
                change(() -> source.delete(font), R.string.fonts_error))
            .show();
    }
}
