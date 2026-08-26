package pl.net.xtech.launcher.settings;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import com.google.android.material.switchmaterial.SwitchMaterial;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import pl.net.xtech.launcher.R;
import pl.net.xtech.launcher.overlay.RoundCornersService;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class SettingsActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "launcher_prefs";
    private static final String KEY_BACKGROUND_PATH = "background_path";
    private static final String KEY_SHOW_CLOCK = "show_clock";
    private static final String KEY_CLOCK_FORMAT = "clock_format";
    private static final String KEY_CLOCK_COLOR = "clock_color";
    private static final String KEY_CLOCK_SIZE = "clock_size";
    private static final String KEY_CLOCK_FONT = "clock_font";
    private static final String KEY_SHOW_DATE = "show_date";
    private static final String KEY_SHOW_MEDIA = "show_media";
    private static final String KEY_DATE_FORMAT = "date_format";
    private static final String KEY_ROUND_CORNERS = "round_corners";
    private static final String KEY_CORNER_RADIUS = "corner_radius";
    private static final String KEY_BUTTON_SIZE = "button_size";
    private static final String KEY_CLOCK_DATE_GAP = "clock_date_gap";
    private static final String KEY_MEDIA_ICON_SIZE = "media_icon_size";
    private static final String KEY_METRIC_BACKGROUND = "metric_background";
    private static final String KEY_AUTOHIDE_BUTTONS = "autohide_buttons";
    private static final String KEY_AUTOHIDE_METRICS = "autohide_metrics";
    private static final String KEY_AUTOSTART_MUSIC = "autostart_music";
    private static final String KEY_DRAW_OWN_BG = "draw_own_bg";
    private static final String KEY_SYNC_WALLPAPER = "sync_system_wallpaper";
    private static final String KEY_BUTTON_BACKGROUND = "button_background";
    private static final String KEY_BUTTON_LABEL = "button_label";
    private static final String KEY_MOUSE_SENSITIVITY = "mouse_sensitivity";
    private static final String BG_FILENAME = "launcher_background.jpg";
    private static final int PERMISSION_REQUEST_CODE = 200;

    private ImageView backgroundPreview;
    private SwitchMaterial showClockSwitch;
    private View clockColorPreview;
    private int currentClockColor = Color.WHITE;
    private SeekBar clockSizeSeekBar;
    private TextView clockSizeLabel;
    private Spinner clockFontSpinner;
    private SwitchMaterial showDateSwitch;
    private SwitchMaterial showMediaSwitch;
    private EditText dateFormatEdit;
    private SwitchMaterial roundCornersSwitch;
    private SeekBar cornerRadiusSeekBar;
    private TextView cornerRadiusLabel;
    private SeekBar buttonSizeSeekBar;
    private SeekBar mouseSensitivitySeekBar;
    private TextView mouseSensitivityLabel;
    private TextView buttonSizeLabel;
    private SeekBar clockDateGapSeekBar;
    private TextView clockDateGapLabel;
    private SeekBar mediaIconSizeSeekBar;
    private TextView mediaIconSizeLabel;
    private SwitchMaterial metricBackgroundSwitch;
    private SwitchMaterial autohideButtonsSwitch;
    private SwitchMaterial autohideMetricsSwitch;
    private SwitchMaterial autostartMusicSwitch;
    private SwitchMaterial drawOwnBgSwitch;
    private SwitchMaterial syncWallpaperSwitch;
    private SwitchMaterial buttonBackgroundSwitch;
    private SwitchMaterial buttonLabelSwitch;
    private SharedPreferences prefs;

    private static final String[] FONT_LIST = {
            "sans-serif-light", "sans-serif", "sans-serif-medium",
            "sans-serif-thin", "sans-serif-condensed", "serif",
            "monospace", "cursive", "casual"
    };

    private final ActivityResultLauncher<String> imagePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(),
                    uri -> {
                        if (uri != null) {
                            copyImageToPrivateStorage(uri);
                        }
                    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        backgroundPreview = findViewById(R.id.backgroundPreview);
        showClockSwitch = findViewById(R.id.showClockSwitch);
        clockColorPreview = findViewById(R.id.clockColorPreview);
        clockSizeSeekBar = findViewById(R.id.clockSizeSeekBar);
        clockSizeLabel = findViewById(R.id.clockSizeLabel);
        clockFontSpinner = findViewById(R.id.clockFontSpinner);
        showDateSwitch = findViewById(R.id.showDateSwitch);
        showMediaSwitch = findViewById(R.id.showMediaSwitch);
        dateFormatEdit = findViewById(R.id.dateFormatEdit);
        roundCornersSwitch = findViewById(R.id.roundCornersSwitch);
        cornerRadiusSeekBar = findViewById(R.id.cornerRadiusSeekBar);
        cornerRadiusLabel = findViewById(R.id.cornerRadiusLabel);
        buttonSizeSeekBar = findViewById(R.id.buttonSizeSeekBar);
        mouseSensitivitySeekBar = findViewById(R.id.mouseSensitivitySeekBar);
        mouseSensitivityLabel = findViewById(R.id.mouseSensitivityLabel);
        buttonSizeLabel = findViewById(R.id.buttonSizeLabel);
        clockDateGapSeekBar = findViewById(R.id.clockDateGapSeekBar);
        clockDateGapLabel = findViewById(R.id.clockDateGapLabel);
        mediaIconSizeSeekBar = findViewById(R.id.mediaIconSizeSeekBar);
        mediaIconSizeLabel = findViewById(R.id.mediaIconSizeLabel);
        metricBackgroundSwitch = findViewById(R.id.metricBackgroundSwitch);
        autohideButtonsSwitch = findViewById(R.id.autohideButtonsSwitch);
        autohideMetricsSwitch = findViewById(R.id.autohideMetricsSwitch);
        autostartMusicSwitch = findViewById(R.id.autostartMusicSwitch);
        drawOwnBgSwitch = findViewById(R.id.drawOwnBgSwitch);
        syncWallpaperSwitch = findViewById(R.id.syncWallpaperSwitch);
        buttonBackgroundSwitch = findViewById(R.id.buttonBackgroundSwitch);
        buttonLabelSwitch = findViewById(R.id.buttonLabelSwitch);
        Button pickBgButton = findViewById(R.id.pickBackgroundButton);
        Button removeBgButton = findViewById(R.id.removeBackgroundButton);

        clockFontSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, FONT_LIST));

        loadCurrentSettings();

        pickBgButton.setOnClickListener(v -> requestGalleryPermissionAndPick());
        removeBgButton.setOnClickListener(v -> removeBackground());
        findViewById(R.id.pickColorButton).setOnClickListener(v -> showColorPicker());

        findViewById(R.id.setDefaultLauncherButton).setOnClickListener(v -> setAsDefaultLauncher());
        findViewById(R.id.openAndroidSettingsButton).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_SETTINGS)));
        findViewById(R.id.bleSourceButton).setOnClickListener(v -> startActivity(
                new Intent(this, pl.net.xtech.launcher.ble.BleSourceActivity.class)));

        TextWatcher autoSave = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { saveSettings(); }
        };
        showClockSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        showDateSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        showMediaSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        metricBackgroundSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        autohideButtonsSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        autohideMetricsSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        autostartMusicSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        drawOwnBgSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        syncWallpaperSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        buttonBackgroundSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        buttonLabelSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        roundCornersSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        dateFormatEdit.addTextChangedListener(autoSave);

        SeekBar.OnSeekBarChangeListener sliderSave = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                updateSliderLabels();
                if (fromUser) saveSettings();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        };
        clockSizeSeekBar.setOnSeekBarChangeListener(sliderSave);
        clockDateGapSeekBar.setOnSeekBarChangeListener(sliderSave);
        buttonSizeSeekBar.setOnSeekBarChangeListener(sliderSave);
        mouseSensitivitySeekBar.setOnSeekBarChangeListener(sliderSave);
        cornerRadiusSeekBar.setOnSeekBarChangeListener(sliderSave);
        mediaIconSizeSeekBar.setOnSeekBarChangeListener(sliderSave);

        clockFontSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                saveSettings();
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    /**
     * The sensitivity slider's value, floored at 1. android:min would need API 26, so
     * the bar runs from 0 and the floor is applied here, the way button size does it.
     */
    private int mouseSensitivity() {
        return Math.max(1, mouseSensitivitySeekBar.getProgress());
    }

    private void updateSliderLabels() {
        clockSizeLabel.setText("Font size: " + Math.max(8, clockSizeSeekBar.getProgress()) + " sp");
        clockDateGapLabel.setText("Gap: " + clockDateGapSeekBar.getProgress() + " dp");
        buttonSizeLabel.setText("Button size: " + Math.max(32, buttonSizeSeekBar.getProgress()) + " dp");
        mouseSensitivityLabel.setText("Touchpad sensitivity: " + mouseSensitivity() + " of 10");
        cornerRadiusLabel.setText("Corner radius: " + cornerRadiusSeekBar.getProgress() + " dp");
        mediaIconSizeLabel.setText("Media buttons: " + Math.max(20, mediaIconSizeSeekBar.getProgress()) + " dp");
    }

    private void loadCurrentSettings() {
        String bgPath = prefs.getString(KEY_BACKGROUND_PATH, null);
        if (bgPath != null) {
            File bgFile = new File(bgPath);
            if (bgFile.exists()) {
                Bitmap bmp = BitmapFactory.decodeFile(bgFile.getAbsolutePath());
                backgroundPreview.setImageBitmap(bmp);
            }
        }
        showClockSwitch.setChecked(prefs.getBoolean(KEY_SHOW_CLOCK, true));
        currentClockColor = prefs.getInt(KEY_CLOCK_COLOR, Color.WHITE);
        clockColorPreview.setBackgroundColor(currentClockColor);
        int size = (int) prefs.getFloat(KEY_CLOCK_SIZE, 64f);
        clockSizeSeekBar.setProgress(size);
        String font = prefs.getString(KEY_CLOCK_FONT, "sans-serif-light");
        for (int i = 0; i < FONT_LIST.length; i++) {
            if (FONT_LIST[i].equals(font)) {
                clockFontSpinner.setSelection(i);
                break;
            }
        }
        showDateSwitch.setChecked(prefs.getBoolean(KEY_SHOW_DATE, true));
        showMediaSwitch.setChecked(prefs.getBoolean(KEY_SHOW_MEDIA, false));
        dateFormatEdit.setText(prefs.getString(KEY_DATE_FORMAT, "EEEE, MMM d"));
        roundCornersSwitch.setChecked(prefs.getBoolean(KEY_ROUND_CORNERS, false));
        cornerRadiusSeekBar.setProgress((int) prefs.getFloat(KEY_CORNER_RADIUS, 20f));
        buttonSizeSeekBar.setProgress((int) prefs.getFloat(KEY_BUTTON_SIZE, 72f));
        mouseSensitivitySeekBar.setProgress(prefs.getInt(KEY_MOUSE_SENSITIVITY, 5));
        clockDateGapSeekBar.setProgress((int) prefs.getFloat(KEY_CLOCK_DATE_GAP, 8f));
        mediaIconSizeSeekBar.setProgress((int) prefs.getFloat(KEY_MEDIA_ICON_SIZE, 36f));
        metricBackgroundSwitch.setChecked(prefs.getBoolean(KEY_METRIC_BACKGROUND, true));
        autohideButtonsSwitch.setChecked(prefs.getBoolean(KEY_AUTOHIDE_BUTTONS, false));
        autohideMetricsSwitch.setChecked(prefs.getBoolean(KEY_AUTOHIDE_METRICS, false));
        autostartMusicSwitch.setChecked(prefs.getBoolean(KEY_AUTOSTART_MUSIC, false));
        drawOwnBgSwitch.setChecked(prefs.getBoolean(KEY_DRAW_OWN_BG, false));
        syncWallpaperSwitch.setChecked(prefs.getBoolean(KEY_SYNC_WALLPAPER, true));
        buttonBackgroundSwitch.setChecked(prefs.getBoolean(KEY_BUTTON_BACKGROUND, true));
        buttonLabelSwitch.setChecked(prefs.getBoolean(KEY_BUTTON_LABEL, true));
        updateSliderLabels();
    }

    private void requestGalleryPermissionAndPick() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this,
                    Manifest.permission.READ_MEDIA_IMAGES)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.READ_MEDIA_IMAGES},
                        PERMISSION_REQUEST_CODE);
                return;
            }
        } else {
            if (ContextCompat.checkSelfPermission(this,
                    Manifest.permission.READ_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},
                        PERMISSION_REQUEST_CODE);
                return;
            }
        }
        openGallery();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST_CODE
                && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            openGallery();
        } else {
            Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_SHORT).show();
        }
    }

    private void openGallery() {
        imagePickerLauncher.launch("image/*");
    }

    private void copyImageToPrivateStorage(Uri sourceUri) {
        File destFile = new File(getFilesDir(), BG_FILENAME);
        try (InputStream in = getContentResolver().openInputStream(sourceUri);
             OutputStream out = new FileOutputStream(destFile)) {
            if (in == null) throw new IOException("Cannot open input stream");
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
            // Show preview
            Bitmap bmp = BitmapFactory.decodeFile(destFile.getAbsolutePath());
            backgroundPreview.setImageBitmap(bmp);
            // Persist path immediately
            prefs.edit()
                    .putString(KEY_BACKGROUND_PATH, destFile.getAbsolutePath())
                    .apply();
            setSystemWallpaper(destFile);
            Toast.makeText(this, R.string.background_set, Toast.LENGTH_SHORT).show();
        } catch (IOException e) {
            Toast.makeText(this, R.string.background_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void removeBackground() {
        File destFile = new File(getFilesDir(), BG_FILENAME);
        if (destFile.exists()) {
            destFile.delete();
        }
        prefs.edit().remove(KEY_BACKGROUND_PATH).apply();
        backgroundPreview.setImageDrawable(null);
        try {
            android.app.WallpaperManager.getInstance(this).clear();
        } catch (IOException ignored) {}
        Toast.makeText(this, R.string.background_removed, Toast.LENGTH_SHORT).show();
    }

    private void setSystemWallpaper(File file) {
        try {
            android.app.WallpaperManager wm = android.app.WallpaperManager.getInstance(this);
            Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (bmp != null) {
                wm.setBitmap(bmp, null, true,
                        android.app.WallpaperManager.FLAG_SYSTEM
                                | android.app.WallpaperManager.FLAG_LOCK);
            }
        } catch (IOException e) {
            android.util.Log.e("Settings", "Failed to set system wallpaper", e);
        }
    }

    private void saveSettings() {
        boolean showClock = showClockSwitch.isChecked();
        int clockColor = currentClockColor;
        float clockSize = Math.max(8, clockSizeSeekBar.getProgress());
        String clockFont = FONT_LIST[clockFontSpinner.getSelectedItemPosition()];
        boolean showDate = showDateSwitch.isChecked();
        boolean showMedia = showMediaSwitch.isChecked();
        String dateFormat = dateFormatEdit.getText().toString().trim();
        if (dateFormat.isEmpty()) dateFormat = "EEEE, MMM d";
        boolean roundCorners = roundCornersSwitch.isChecked();
        float cornerRadius = cornerRadiusSeekBar.getProgress();
        float buttonSize = Math.max(32, buttonSizeSeekBar.getProgress());
        int mouseSens = mouseSensitivity();
        float clockDateGap = clockDateGapSeekBar.getProgress();
        float mediaIconSize = Math.max(20, mediaIconSizeSeekBar.getProgress());
        boolean metricBackground = metricBackgroundSwitch.isChecked();
        boolean autohideButtons = autohideButtonsSwitch.isChecked();
        boolean autohideMetrics = autohideMetricsSwitch.isChecked();
        boolean autostartMusic = autostartMusicSwitch.isChecked();
        boolean drawOwnBg = drawOwnBgSwitch.isChecked();
        boolean syncWallpaper = syncWallpaperSwitch.isChecked();
        boolean buttonBg = buttonBackgroundSwitch.isChecked();
        boolean buttonLabel = buttonLabelSwitch.isChecked();
        prefs.edit()
                .putBoolean(KEY_SHOW_CLOCK, showClock)
                .putString(KEY_CLOCK_FORMAT, "hh:mm")
                .putInt(KEY_CLOCK_COLOR, clockColor)
                .putFloat(KEY_CLOCK_SIZE, clockSize)
                .putString(KEY_CLOCK_FONT, clockFont)
                .putBoolean(KEY_SHOW_DATE, showDate)
                .putBoolean(KEY_SHOW_MEDIA, showMedia)
                .putString(KEY_DATE_FORMAT, dateFormat)
                .putBoolean(KEY_ROUND_CORNERS, roundCorners)
                .putFloat(KEY_CORNER_RADIUS, cornerRadius)
                .putFloat(KEY_BUTTON_SIZE, buttonSize)
                .putFloat(KEY_CLOCK_DATE_GAP, clockDateGap)
                .putFloat(KEY_MEDIA_ICON_SIZE, mediaIconSize)
                .putBoolean(KEY_METRIC_BACKGROUND, metricBackground)
                .putBoolean(KEY_AUTOHIDE_BUTTONS, autohideButtons)
                .putBoolean(KEY_AUTOHIDE_METRICS, autohideMetrics)
                .putBoolean(KEY_AUTOSTART_MUSIC, autostartMusic)
                .putBoolean(KEY_DRAW_OWN_BG, drawOwnBg)
                .putBoolean(KEY_SYNC_WALLPAPER, syncWallpaper)
                .putBoolean(KEY_BUTTON_BACKGROUND, buttonBg)
                .putBoolean(KEY_BUTTON_LABEL, buttonLabel)
                .putInt(KEY_MOUSE_SENSITIVITY, mouseSens)
                .apply();

        applyRoundCornersOverlay(roundCorners);
    }

    private void applyRoundCornersOverlay(boolean enable) {
        Intent serviceIntent = new Intent(this, RoundCornersService.class);
        if (enable) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    && !Settings.canDrawOverlays(this)) {
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
                return;
            }
            startService(serviceIntent);
        } else {
            stopService(serviceIntent);
        }
    }

    private void setAsDefaultLauncher() {
        Intent intent = new Intent(Settings.ACTION_HOME_SETTINGS);
        startActivity(intent);
    }

    private void showColorPicker() {
        String[] colorNames = {"White", "Red", "Green", "Blue", "Yellow", "Cyan",
                "Magenta", "Orange", "Light Gray", "Custom..."};
        int[] colorValues = {Color.WHITE, Color.RED, Color.GREEN, Color.BLUE,
                Color.YELLOW, Color.CYAN, Color.MAGENTA, 0xFFFF9800,
                Color.LTGRAY, 0};

        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.pick_color)
                .setItems(colorNames, (dialog, which) -> {
                    if (which == colorNames.length - 1) {
                        showCustomColorDialog();
                    } else {
                        currentClockColor = colorValues[which];
                        clockColorPreview.setBackgroundColor(currentClockColor);
                        saveSettings();
                    }
                })
                .show();
    }

    private void showCustomColorDialog() {
        EditText hexInput = new EditText(this);
        hexInput.setHint("#RRGGBB");
        hexInput.setText(String.format("#%06X", 0xFFFFFF & currentClockColor));
        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (16 * density);
        hexInput.setPadding(pad, pad, pad, pad);

        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.pick_color)
                .setView(hexInput)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    try {
                        currentClockColor = Color.parseColor(
                                hexInput.getText().toString().trim());
                        clockColorPreview.setBackgroundColor(currentClockColor);
                        saveSettings();
                    } catch (IllegalArgumentException ignored) {
                        Toast.makeText(this, "Invalid color", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
