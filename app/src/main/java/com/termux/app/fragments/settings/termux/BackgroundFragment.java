package com.termux.app.fragments.settings.termux;

import android.content.ActivityNotFoundException;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

import com.termux.R;
import com.termux.app.terminal.TerminalBackground;

@Keep
public final class BackgroundFragment extends Fragment {
    private final ActivityResultLauncher<String[]> picker = registerForActivityResult(
        new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri != null) TerminalBackground.replace(requireContext(), uri);
        });

    public BackgroundFragment() {
        super(R.layout.terminal_background);
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle state) {
        view.findViewById(R.id.background_choose).setOnClickListener(v -> {
            try {
                picker.launch(new String[] { "image/*" });
            } catch (ActivityNotFoundException e) {
                Toast.makeText(requireContext(), R.string.background_no_picker, Toast.LENGTH_SHORT).show();
            }
        });
        view.findViewById(R.id.background_remove).setOnClickListener(v ->
            TerminalBackground.replace(requireContext(), null));
        bind(view, R.id.background_dim, R.id.background_dim_label, R.string.background_dim,
            TerminalBackground.DIM, TerminalBackground.DEFAULT_DIM);
        bind(view, R.id.background_blur, R.id.background_blur_label, R.string.background_blur,
            TerminalBackground.BLUR, 0);
    }

    private void bind(View root, int sliderId, int labelId, int format, String key, int fallback) {
        SharedPreferences prefs = TerminalBackground.settings(requireContext());
        SeekBar slider = root.findViewById(sliderId);
        TextView label = root.findViewById(labelId);
        slider.setProgress(prefs.getInt(key, fallback));
        label.setText(getString(format, slider.getProgress()));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                label.setText(getString(format, value));
                if (fromUser) prefs.edit().putInt(key, value).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
    }
}
