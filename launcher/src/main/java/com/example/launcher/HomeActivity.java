package com.example.launcher;

import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.GestureDetectorCompat;

import com.example.launcher.settings.SettingsActivity;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class HomeActivity extends AppCompatActivity {

    private static final int APPWIDGET_HOST_ID = 1024;
    private static final long BARS_AUTO_HIDE_DELAY_MS = 3000;
    private static final String PREFS_NAME = "launcher_prefs";
    private static final String KEY_BACKGROUND_PATH = "background_path";
    private static final String KEY_SHOW_CLOCK = "show_clock";
    private static final String KEY_CLOCK_FORMAT = "clock_format";
    private static final String KEY_WIDGET_IDS = "widget_ids";

    private ImageView backgroundImageView;
    private TextClock clockView;
    private LinearLayout widgetContainer;
    private AppWidgetHost appWidgetHost;
    private AppWidgetManager appWidgetManager;
    private GestureDetectorCompat gestureDetector;
    private Handler handler;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private final Runnable hideBarsRunnable = this::hideSystemBars;

    // -------------------------------------------------------------------------
    // Widget pick/configure via Activity Result API
    // -------------------------------------------------------------------------

    private int pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;

    private final ActivityResultLauncher<Intent> widgetPickLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                            int id = result.getData().getIntExtra(
                                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                                    AppWidgetManager.INVALID_APPWIDGET_ID);
                            if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                AppWidgetProviderInfo info =
                                        appWidgetManager.getAppWidgetInfo(id);
                                if (info != null && info.configure != null) {
                                    pendingWidgetId = id;
                                    Intent configIntent = new Intent(
                                            AppWidgetManager.ACTION_APPWIDGET_CONFIGURE);
                                    configIntent.setComponent(info.configure);
                                    configIntent.putExtra(
                                            AppWidgetManager.EXTRA_APPWIDGET_ID, id);
                                    widgetConfigureLauncher.launch(configIntent);
                                } else {
                                    addWidget(id);
                                }
                            }
                        } else {
                            // User cancelled — release allocated ID
                            if (result.getData() != null) {
                                int id = result.getData().getIntExtra(
                                        AppWidgetManager.EXTRA_APPWIDGET_ID,
                                        AppWidgetManager.INVALID_APPWIDGET_ID);
                                if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                    appWidgetHost.deleteAppWidgetId(id);
                                }
                            }
                        }
                    });

    private final ActivityResultLauncher<Intent> widgetConfigureLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() == RESULT_OK) {
                            int id = (result.getData() != null)
                                    ? result.getData().getIntExtra(
                                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                                    pendingWidgetId)
                                    : pendingWidgetId;
                            if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                addWidget(id);
                            }
                        } else {
                            if (pendingWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                appWidgetHost.deleteAppWidgetId(pendingWidgetId);
                            }
                        }
                        pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
                    });

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);

        handler = new Handler(Looper.getMainLooper());
        appWidgetManager = AppWidgetManager.getInstance(this);
        appWidgetHost = new AppWidgetHost(this, APPWIDGET_HOST_ID);

        backgroundImageView = findViewById(R.id.backgroundImageView);
        clockView = findViewById(R.id.clockView);
        widgetContainer = findViewById(R.id.widgetContainer);

        setupGestureDetector();
        setupLongPressMenu();
        loadPreferences();
        restoreWidgets();
        hideSystemBars();
    }

    @Override
    protected void onResume() {
        super.onResume();
        appWidgetHost.startListening();
        loadPreferences();
    }

    @Override
    protected void onPause() {
        super.onPause();
        appWidgetHost.stopListening();
        handler.removeCallbacks(hideBarsRunnable);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(hideBarsRunnable);
        executor.shutdown();
    }

    // -------------------------------------------------------------------------
    // System bars (immersive / full screen)
    // -------------------------------------------------------------------------

    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.view.WindowInsetsController controller =
                    getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(android.view.WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(
                        android.view.WindowInsetsController
                                .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            //noinspection deprecation
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    private void showSystemBarsTemporarily() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.view.WindowInsetsController controller =
                    getWindow().getInsetsController();
            if (controller != null) {
                controller.show(android.view.WindowInsets.Type.systemBars());
            }
        } else {
            //noinspection deprecation
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
        handler.removeCallbacks(hideBarsRunnable);
        handler.postDelayed(hideBarsRunnable, BARS_AUTO_HIDE_DELAY_MS);
    }

    // -------------------------------------------------------------------------
    // Gesture detection
    // -------------------------------------------------------------------------

    private void setupGestureDetector() {
        gestureDetector = new GestureDetectorCompat(this,
                new GestureDetector.SimpleOnGestureListener() {
                    private static final int SWIPE_THRESHOLD = 100;
                    private static final int SWIPE_VELOCITY_THRESHOLD = 100;

                    @Override
                    public boolean onDown(MotionEvent e) {
                        return true;
                    }

                    @Override
                    public boolean onFling(MotionEvent e1, MotionEvent e2,
                                          float velocityX, float velocityY) {
                        if (e1 == null || e2 == null) return false;
                        float diffY = e2.getY() - e1.getY();
                        float diffX = e2.getX() - e1.getX();
                        if (Math.abs(diffY) > Math.abs(diffX)
                                && diffY > SWIPE_THRESHOLD
                                && Math.abs(velocityY) > SWIPE_VELOCITY_THRESHOLD) {
                            showSystemBarsTemporarily();
                            return true;
                        }
                        return false;
                    }
                });
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        gestureDetector.onTouchEvent(event);
        return super.onTouchEvent(event);
    }

    // -------------------------------------------------------------------------
    // Long-press context menu (Settings / Add widget)
    // -------------------------------------------------------------------------

    private void setupLongPressMenu() {
        View rootView = findViewById(R.id.rootLayout);
        rootView.setOnLongClickListener(v -> {
            showOptionsMenu();
            return true;
        });
    }

    private void showOptionsMenu() {
        CharSequence[] items = {
                getString(R.string.menu_settings),
                getString(R.string.menu_add_widget)
        };
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.menu_title)
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        startActivity(new Intent(this, SettingsActivity.class));
                    } else {
                        pickWidget();
                    }
                })
                .show();
    }

    // -------------------------------------------------------------------------
    // Preferences
    // -------------------------------------------------------------------------

    private void loadPreferences() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String bgPath = prefs.getString(KEY_BACKGROUND_PATH, null);
        boolean showClock = prefs.getBoolean(KEY_SHOW_CLOCK, true);
        String clockFormat = prefs.getString(KEY_CLOCK_FORMAT, "hh:mm");

        clockView.setVisibility(showClock ? View.VISIBLE : View.GONE);
        clockView.setFormat12Hour(clockFormat);
        clockView.setFormat24Hour(clockFormat);

        if (bgPath != null) {
            final File bgFile = new File(bgPath);
            if (bgFile.exists()) {
                // Decode the image off the main thread, scaled to screen size
                int screenWidth = getResources().getDisplayMetrics().widthPixels;
                int screenHeight = getResources().getDisplayMetrics().heightPixels;
                executor.execute(() -> {
                    Bitmap bmp = decodeSampledBitmap(bgFile.getAbsolutePath(),
                            screenWidth, screenHeight);
                    if (bmp != null) {
                        handler.post(() -> backgroundImageView.setImageBitmap(bmp));
                    }
                });
            }
        } else {
            backgroundImageView.setImageDrawable(null);
        }
    }

    /**
     * Decodes a bitmap from a file path, sub-sampled so that its width/height
     * does not significantly exceed the requested dimensions.
     */
    private static Bitmap decodeSampledBitmap(String path, int reqWidth, int reqHeight) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, options);

        options.inSampleSize = calculateInSampleSize(options, reqWidth, reqHeight);
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(path, options);
    }

    private static int calculateInSampleSize(BitmapFactory.Options options,
                                              int reqWidth, int reqHeight) {
        int height = options.outHeight;
        int width = options.outWidth;
        int inSampleSize = 1;
        if (height > reqHeight || width > reqWidth) {
            int halfHeight = height / 2;
            int halfWidth = width / 2;
            while ((halfHeight / inSampleSize) >= reqHeight
                    && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2;
            }
        }
        return inSampleSize;
    }

    // -------------------------------------------------------------------------
    // Widget support
    // -------------------------------------------------------------------------

    private void pickWidget() {
        int appWidgetId = appWidgetHost.allocateAppWidgetId();
        Intent pickIntent = new Intent(AppWidgetManager.ACTION_APPWIDGET_PICK);
        pickIntent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId);
        widgetPickLauncher.launch(pickIntent);
    }

    private void addWidget(int appWidgetId) {
        AppWidgetProviderInfo info = appWidgetManager.getAppWidgetInfo(appWidgetId);
        if (info == null) {
            Toast.makeText(this, R.string.widget_error, Toast.LENGTH_SHORT).show();
            return;
        }

        AppWidgetHostView hostView = appWidgetHost.createView(this, appWidgetId, info);
        hostView.setAppWidget(appWidgetId, info);

        // Convert dp dimensions to pixels
        float density = getResources().getDisplayMetrics().density;
        int minWidthPx = (info.minWidth > 0)
                ? Math.round(info.minWidth * density)
                : Math.round(200 * density);
        int minHeightPx = (info.minHeight > 0)
                ? Math.round(info.minHeight * density)
                : Math.round(100 * density);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                minWidthPx, minHeightPx);
        int marginPx = Math.round(8 * density);
        lp.setMargins(marginPx, marginPx, marginPx, marginPx);
        hostView.setLayoutParams(lp);

        // Allow removing the widget on long-press
        hostView.setOnLongClickListener(v -> {
            new androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle(R.string.widget_remove_title)
                    .setMessage(R.string.widget_remove_message)
                    .setPositiveButton(android.R.string.ok, (d, w) -> {
                        widgetContainer.removeView(hostView);
                        appWidgetHost.deleteAppWidgetId(appWidgetId);
                        saveWidgetIds();
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return true;
        });

        widgetContainer.addView(hostView);
        saveWidgetIds();
    }

    private void saveWidgetIds() {
        int count = widgetContainer.getChildCount();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof AppWidgetHostView) {
                if (sb.length() > 0) sb.append(",");
                sb.append(((AppWidgetHostView) child).getAppWidgetId());
            }
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString(KEY_WIDGET_IDS, sb.toString())
                .apply();
    }

    private void restoreWidgets() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String widgetIdsStr = prefs.getString(KEY_WIDGET_IDS, "");
        if (widgetIdsStr == null || widgetIdsStr.isEmpty()) return;

        for (String idStr : widgetIdsStr.split(",")) {
            try {
                int id = Integer.parseInt(idStr.trim());
                AppWidgetProviderInfo info = appWidgetManager.getAppWidgetInfo(id);
                if (info != null) {
                    addWidget(id);
                }
            } catch (NumberFormatException ignored) {
            }
        }
    }
}
