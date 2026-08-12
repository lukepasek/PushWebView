package com.example.launcher.settings;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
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
    private static final String BG_FILENAME = "launcher_background.jpg";
    private static final int PERMISSION_REQUEST_CODE = 200;

    private ImageView backgroundPreview;
    private SwitchMaterial showClockSwitch;
    private EditText clockFormatEdit;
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
        Button pickBgButton = findViewById(R.id.pickBackgroundButton);
        Button removeBgButton = findViewById(R.id.removeBackgroundButton);
        Button saveButton = findViewById(R.id.saveButton);

        loadCurrentSettings();

        pickBgButton.setOnClickListener(v -> requestGalleryPermissionAndPick());
        removeBgButton.setOnClickListener(v -> removeBackground());
        saveButton.setOnClickListener(v -> saveSettings());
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
        prefs.edit()
                .putBoolean(KEY_SHOW_CLOCK, showClock)
                .putString(KEY_CLOCK_FORMAT, clockFormat)
                .apply();
        Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show();
        finish();
    }
}
