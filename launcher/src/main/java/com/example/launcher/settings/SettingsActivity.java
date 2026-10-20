package com.example.launcher.settings;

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
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import com.google.android.material.switchmaterial.SwitchMaterial;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.example.launcher.R;
import com.example.launcher.overlay.RoundCornersService;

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
    private static final String KEY_DATE_FORMAT = "date_format";
    private static final String KEY_ROUND_CORNERS = "round_corners";
    private static final String KEY_CORNER_RADIUS = "corner_radius";
    private static final String BG_FILENAME = "launcher_background.jpg";
    private static final int PERMISSION_REQUEST_CODE = 200;

    private ImageView backgroundPreview;
    private SwitchMaterial showClockSwitch;
    private EditText clockFormatEdit;
    private EditText clockColorEdit;
    private EditText clockSizeEdit;
    private EditText clockFontEdit;
    private SwitchMaterial showDateSwitch;
    private EditText dateFormatEdit;
    private SwitchMaterial roundCornersSwitch;
    private EditText cornerRadiusEdit;
    private SharedPreferences prefs;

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
        clockFormatEdit = findViewById(R.id.clockFormatEdit);
        clockColorEdit = findViewById(R.id.clockColorEdit);
        clockSizeEdit = findViewById(R.id.clockSizeEdit);
        clockFontEdit = findViewById(R.id.clockFontEdit);
        showDateSwitch = findViewById(R.id.showDateSwitch);
        dateFormatEdit = findViewById(R.id.dateFormatEdit);
        roundCornersSwitch = findViewById(R.id.roundCornersSwitch);
        cornerRadiusEdit = findViewById(R.id.cornerRadiusEdit);
        Button pickBgButton = findViewById(R.id.pickBackgroundButton);
        Button removeBgButton = findViewById(R.id.removeBackgroundButton);

        loadCurrentSettings();

        pickBgButton.setOnClickListener(v -> requestGalleryPermissionAndPick());
        removeBgButton.setOnClickListener(v -> removeBackground());

        findViewById(R.id.setDefaultLauncherButton).setOnClickListener(v -> setAsDefaultLauncher());
        findViewById(R.id.chooseLauncherButton).setOnClickListener(v -> chooseOtherLauncher());
        findViewById(R.id.openAndroidSettingsButton).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_SETTINGS)));

        // Auto-save on any change
        TextWatcher autoSave = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { saveSettings(); }
        };
        showClockSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        showDateSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        roundCornersSwitch.setOnCheckedChangeListener((b, checked) -> saveSettings());
        clockFormatEdit.addTextChangedListener(autoSave);
        clockColorEdit.addTextChangedListener(autoSave);
        clockSizeEdit.addTextChangedListener(autoSave);
        clockFontEdit.addTextChangedListener(autoSave);
        dateFormatEdit.addTextChangedListener(autoSave);
        cornerRadiusEdit.addTextChangedListener(autoSave);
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
        clockFormatEdit.setText(prefs.getString(KEY_CLOCK_FORMAT, "hh:mm"));
        int color = prefs.getInt(KEY_CLOCK_COLOR, Color.WHITE);
        clockColorEdit.setText(String.format("#%06X", 0xFFFFFF & color));
        clockSizeEdit.setText(String.valueOf(prefs.getFloat(KEY_CLOCK_SIZE, 64f)));
        clockFontEdit.setText(prefs.getString(KEY_CLOCK_FONT, "sans-serif-light"));
        showDateSwitch.setChecked(prefs.getBoolean(KEY_SHOW_DATE, true));
        dateFormatEdit.setText(prefs.getString(KEY_DATE_FORMAT, "EEEE, MMM d"));
        roundCornersSwitch.setChecked(prefs.getBoolean(KEY_ROUND_CORNERS, false));
        cornerRadiusEdit.setText(String.valueOf(prefs.getFloat(KEY_CORNER_RADIUS, 20f)));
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
        Toast.makeText(this, R.string.background_removed, Toast.LENGTH_SHORT).show();
    }

    private void saveSettings() {
        boolean showClock = showClockSwitch.isChecked();
        String clockFormat = clockFormatEdit.getText().toString().trim();
        if (clockFormat.isEmpty()) {
            clockFormat = "hh:mm";
        }
        int clockColor = Color.WHITE;
        try {
            clockColor = Color.parseColor(clockColorEdit.getText().toString().trim());
        } catch (IllegalArgumentException ignored) {
        }
        float clockSize = 64f;
        try {
            clockSize = Float.parseFloat(clockSizeEdit.getText().toString().trim());
        } catch (NumberFormatException ignored) {
        }
        String clockFont = clockFontEdit.getText().toString().trim();
        if (clockFont.isEmpty()) {
            clockFont = "sans-serif-light";
        }
        boolean showDate = showDateSwitch.isChecked();
        String dateFormat = dateFormatEdit.getText().toString().trim();
        if (dateFormat.isEmpty()) {
            dateFormat = "EEEE, MMM d";
        }
        boolean roundCorners = roundCornersSwitch.isChecked();
        float cornerRadius = 20f;
        try {
            cornerRadius = Float.parseFloat(cornerRadiusEdit.getText().toString().trim());
        } catch (NumberFormatException ignored) {
        }
        prefs.edit()
                .putBoolean(KEY_SHOW_CLOCK, showClock)
                .putString(KEY_CLOCK_FORMAT, clockFormat)
                .putInt(KEY_CLOCK_COLOR, clockColor)
                .putFloat(KEY_CLOCK_SIZE, clockSize)
                .putString(KEY_CLOCK_FONT, clockFont)
                .putBoolean(KEY_SHOW_DATE, showDate)
                .putString(KEY_DATE_FORMAT, dateFormat)
                .putBoolean(KEY_ROUND_CORNERS, roundCorners)
                .putFloat(KEY_CORNER_RADIUS, cornerRadius)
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Intent intent = new Intent(Settings.ACTION_HOME_SETTINGS);
            startActivity(intent);
        } else {
            // Trigger the launcher chooser by faking a HOME intent
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_HOME);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        }
    }

    private void chooseOtherLauncher() {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(Intent.createChooser(intent, getString(R.string.choose_other_launcher)));
    }
}
