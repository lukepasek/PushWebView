package pl.net.xtech.launcher;

import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.GestureDetectorCompat;

import pl.net.xtech.launcher.metric.Metric;
import pl.net.xtech.launcher.metric.MetricServer;
import pl.net.xtech.launcher.overlay.RoundCornersService;
import pl.net.xtech.launcher.service.MediaNotificationListener;
import pl.net.xtech.launcher.settings.SettingsActivity;
import pl.net.xtech.launcher.widget.MetricView;
import pl.net.xtech.launcher.widget.ShortcutButton;
import pl.net.xtech.launcher.widget.SquigglySeekBar;
import pl.net.xtech.launcher.widget.WidgetFrame;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import pl.net.xtech.launcher.metric.EventLog;

public class HomeActivity extends AppCompatActivity {

    private static final int APPWIDGET_HOST_ID = 1024;
    private static final long BARS_AUTO_HIDE_DELAY_MS = 3000;
    private static final long BUTTONS_AUTO_HIDE_DELAY_MS = 10000;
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
    private static final String KEY_BUTTON_SIZE = "button_size";
    private static final String KEY_CLOCK_DATE_GAP = "clock_date_gap";
    private static final String KEY_MEDIA_ICON_SIZE = "media_icon_size";
    private static final String KEY_CLOCK_POS = "clock_pos";
    private static final String KEY_DATE_POS = "date_pos";
    private static final String KEY_MEDIA_POS = "media_pos";
    private static final String KEY_WIDGET_IDS = "widget_ids";
    private static final String KEY_WIDGET_LAYOUTS = "widget_layouts";
    private static final String KEY_SHORTCUTS = "shortcuts";
    private static final String KEY_METRICS = "metrics";
    private static final String KEY_METRIC_BACKGROUND = "metric_background";
    private static final String KEY_AUTOHIDE_BUTTONS = "autohide_buttons";
    private static final String KEY_AUTOHIDE_METRICS = "autohide_metrics";
    private static final String KEY_AUTOSTART_MUSIC = "autostart_music";
    private static final String KEY_LAST_MEDIA_PACKAGE = "last_media_package";
    private static final String KEY_DRAW_OWN_BG = "draw_own_bg";
    private static final String KEY_BUTTON_BACKGROUND = "button_background";
    private static final String KEY_SYNC_WALLPAPER = "sync_system_wallpaper";
    private static final int METRIC_SERVER_PORT = 8087;

    private ImageView backgroundImageView;
    private TextClock clockView;
    private TextClock dateView;
    private WidgetFrame clockFrame;
    private WidgetFrame dateFrame;
    private WidgetFrame mediaFrame;
    private FrameLayout widgetContainer;
    private MetricServer metricServer;
    private android.net.nsd.NsdManager nsdManager;
    private android.net.nsd.NsdManager.RegistrationListener nsdRegistrationListener;
    private AppWidgetHost appWidgetHost;
    private AppWidgetManager appWidgetManager;
    private GestureDetectorCompat gestureDetector;
    private Handler handler;
    private boolean editLocked = true;
    private ImageButton lockButton;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private boolean flingHandled = false;

    private View focusedWidget = null;
    private View focusHighlight = null;
    private static final long FOCUS_AUTO_HIDE_MS = 5000;
    private final Runnable hideFocusRunnable = () -> {
        if (focusHighlight != null && focusHighlight.getVisibility() == View.VISIBLE) {
            focusHighlight.animate().alpha(0f).setDuration(300).withEndAction(() -> {
                focusedWidget = null;
                focusHighlight.setVisibility(View.GONE);
                focusHighlight.setAlpha(1f);
            }).start();
        }
    };

    private int touchCount = 0;
    private android.location.LocationManager locationManager;
    private boolean locationListening = false;
    private final android.location.LocationListener locationListener = new android.location.LocationListener() {
        @Override
        public void onLocationChanged(android.location.Location location) {
            EventLog.log("METRIC", "location from " + location.getProvider()
                    + " lat=" + location.getLatitude() + " lon=" + location.getLongitude());
            long ts = System.currentTimeMillis() / 1000;
            float speedMs = location.hasSpeed() ? location.getSpeed() : 0f;
            float speedKmh = speedMs * 3.6f;
            onMetricReceived(new Metric("gps_speed", "Speed",
                    String.format(Locale.US, "%.1f", speedKmh), "km/h", ts));
            onMetricReceived(new Metric("gps_lat", "Latitude",
                    String.format(Locale.US, "%.6f", location.getLatitude()), "°", ts));
            onMetricReceived(new Metric("gps_lon", "Longitude",
                    String.format(Locale.US, "%.6f", location.getLongitude()), "°", ts));
            onMetricReceived(new Metric("gps_alt", "Altitude",
                    String.format(Locale.US, "%.1f", location.getAltitude()), "m", ts));
        }
        @Override public void onProviderEnabled(String p) {}
        @Override public void onProviderDisabled(String p) {}
    };

    private final android.content.BroadcastReceiver screenReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                onMetricReceived(new Metric("power_key", "Power Key", "off", "",
                        System.currentTimeMillis() / 1000));
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                onMetricReceived(new Metric("power_key", "Power Key", "on", "",
                        System.currentTimeMillis() / 1000));
            }
        }
    };

    private android.hardware.SensorManager sensorManager;
    private final java.util.Map<Integer, float[]> latestSensorValues = new java.util.HashMap<>();
    private final java.util.Map<Integer, android.hardware.Sensor> registeredSensors = new java.util.HashMap<>();

    private final android.hardware.SensorEventListener sensorListener = new android.hardware.SensorEventListener() {
        @Override
        public void onSensorChanged(android.hardware.SensorEvent event) {
            latestSensorValues.put(event.sensor.getType(), event.values.clone());
        }
        @Override
        public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) {}
    };

    private final Runnable sensorPollRunnable = new Runnable() {
        @Override
        public void run() {
            publishSensorMetrics();
            handler.postDelayed(this, 1000);
        }
    };

    private final Runnable hideBarsRunnable = this::hideSystemBars;
    private final Runnable hideButtonsRunnable = () -> setButtonsVisible(false);
    private final Runnable hideMetricsRunnable = () -> setMetricsVisible(false);

    private final Runnable uptimeRunnable = new Runnable() {
        @Override
        public void run() {
            long uptimeSec = android.os.SystemClock.elapsedRealtime() / 1000;
            Metric m = new Metric("sys_uptime", "Uptime",
                    String.valueOf(uptimeSec), "s",
                    System.currentTimeMillis() / 1000);
            onMetricReceived(m);
            handler.postDelayed(this, 1000);
        }
    };

    // Media controls
    private View mediaControlsContainer;
    private ImageView mediaArt;
    private TextView mediaTitle;
    private TextView mediaArtist;
    private SquigglySeekBar mediaSeekBar;
    private TextView mediaTimeElapsed;
    private TextView mediaTimeTotal;
    private ImageButton btnPlayPause;
    private ImageButton btnPrev;
    private ImageButton btnNext;
    private ImageButton btnRewind;
    private ImageButton btnFastForward;
    private MediaController activeMediaController;
    private MediaSessionManager mediaSessionManager;
    private boolean isPlaying = false;

    private final Runnable mediaUpdateRunnable = new Runnable() {
        @Override
        public void run() {
            updateMediaProgress();
            if (isPlaying) {
                mediaSeekBar.animatePhase();
            }
            handler.postDelayed(this, 1000);
        }
    };

    private final MediaController.Callback mediaCallback = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            updatePlaybackState(state);
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            updateMediaMetadata(metadata);
        }
    };

    // -------------------------------------------------------------------------
    // Widget pick/configure via Activity Result API
    // -------------------------------------------------------------------------

    private int pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;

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

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    @Override
    public void onBackPressed() {
        // Launcher must not exit or restart on back press
        moveTaskToBack(false);
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        long ts = System.currentTimeMillis() / 1000;
        int code = event.getKeyCode();
        if (code == android.view.KeyEvent.KEYCODE_BACK
                || code == android.view.KeyEvent.KEYCODE_HOME) {
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                EventLog.log("KEY", "down " + code);
                onMetricReceived(new Metric("last_key", "Last Key",
                        String.valueOf(code), "down", ts));
            }
            return true;
        }
        if (code == android.view.KeyEvent.KEYCODE_VOICE_ASSIST
                && event.getAction() == android.view.KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0) {
            startVoiceRecognition();
            return true;
        }
        if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
            EventLog.log("KEY", "down " + code);
            if (handleDpadKey(code)) return true;
            onMetricReceived(new Metric("last_key", "Last Key",
                    String.valueOf(code), "down", ts));
        } else if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
            EventLog.log("KEY", "up " + code);
            onMetricReceived(new Metric("last_key", "Last Key",
                    String.valueOf(code), "up", ts));
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean handleDpadKey(int keyCode) {
        switch (keyCode) {
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT:
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT:
            case android.view.KeyEvent.KEYCODE_DPAD_UP:
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN:
                if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN && hasHiddenWidgets()) {
                    setButtonsVisible(true);
                    setMetricsVisible(true);
                }
                navigateFocus(keyCode);
                return true;
            case android.view.KeyEvent.KEYCODE_DPAD_CENTER:
            case android.view.KeyEvent.KEYCODE_ENTER:
                if (focusedWidget != null) {
                    focusedWidget.performClick();
                    return true;
                }
                return false;
        }
        return false;
    }

    private boolean hasHiddenWidgets() {
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child == clockFrame || child == dateFrame || child == mediaFrame) continue;
            if (child instanceof WidgetFrame && child.getVisibility() != View.VISIBLE) return true;
        }
        return false;
    }

    private java.util.List<View> getFocusableWidgets() {
        java.util.List<View> items = new java.util.ArrayList<>();
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child == clockFrame || child == dateFrame || child == mediaFrame) continue;
            if (child.getVisibility() != View.VISIBLE) continue;
            if (child instanceof WidgetFrame) {
                // Exclude metrics
                if (findMetricView((WidgetFrame) child) != null) continue;
                items.add(child);
            }
        }
        // Add individual media buttons if media frame is visible
        if (mediaFrame.getVisibility() == View.VISIBLE) {
            if (btnRewind != null && btnRewind.getVisibility() == View.VISIBLE) items.add(btnRewind);
            if (btnPrev != null && btnPrev.getVisibility() == View.VISIBLE) items.add(btnPrev);
            if (btnPlayPause != null && btnPlayPause.getVisibility() == View.VISIBLE) items.add(btnPlayPause);
            if (btnNext != null && btnNext.getVisibility() == View.VISIBLE) items.add(btnNext);
            if (btnFastForward != null && btnFastForward.getVisibility() == View.VISIBLE) items.add(btnFastForward);
        }
        return items;
    }

    private float[] getViewCenter(View v) {
        int[] loc = new int[2];
        v.getLocationInWindow(loc);
        return new float[]{loc[0] + v.getWidth() / 2f, loc[1] + v.getHeight() / 2f};
    }

    private void navigateFocus(int direction) {
        java.util.List<View> items = getFocusableWidgets();
        if (items.isEmpty()) return;

        if (focusedWidget == null || !items.contains(focusedWidget)) {
            setWidgetFocus(items.get(0));
            return;
        }

        float[] center = getViewCenter(focusedWidget);
        float cx = center[0];
        float cy = center[1];
        View best = null;
        float bestDist = Float.MAX_VALUE;

        for (View v : items) {
            if (v == focusedWidget) continue;
            float[] vc = getViewCenter(v);
            float dx = vc[0] - cx;
            float dy = vc[1] - cy;

            boolean valid = false;
            switch (direction) {
                case android.view.KeyEvent.KEYCODE_DPAD_LEFT:  valid = dx < -10; break;
                case android.view.KeyEvent.KEYCODE_DPAD_RIGHT: valid = dx > 10; break;
                case android.view.KeyEvent.KEYCODE_DPAD_UP:    valid = dy < -10; break;
                case android.view.KeyEvent.KEYCODE_DPAD_DOWN:  valid = dy > 10; break;
            }
            if (!valid) continue;

            float dist = dx * dx + dy * dy;
            if (dist < bestDist) {
                bestDist = dist;
                best = v;
            }
        }
        if (best != null) setWidgetFocus(best);
    }

    private void setWidgetFocus(View widget) {
        focusedWidget = widget;
        updateFocusHighlight();
    }

    private void updateFocusHighlight() {
        if (focusHighlight == null) {
            focusHighlight = new View(this);
            android.graphics.drawable.GradientDrawable border = new android.graphics.drawable.GradientDrawable();
            border.setCornerRadius(20 * getResources().getDisplayMetrics().density);
            border.setColor(0x00000000);
            border.setStroke((int) (3 * getResources().getDisplayMetrics().density), 0xAAFFFFFF);
            focusHighlight.setBackground(border);
            focusHighlight.setElevation(100);
            ((FrameLayout) findViewById(R.id.rootLayout)).addView(focusHighlight,
                    new FrameLayout.LayoutParams(0, 0));
        }
        if (focusedWidget == null) {
            focusHighlight.setVisibility(View.GONE);
            return;
        }
        float pad = 4 * getResources().getDisplayMetrics().density;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) focusHighlight.getLayoutParams();
        lp.width = (int) (focusedWidget.getWidth() + pad * 2);
        lp.height = (int) (focusedWidget.getHeight() + pad * 2);
        focusHighlight.setLayoutParams(lp);
        int[] loc = new int[2];
        focusedWidget.getLocationInWindow(loc);
        int[] rootLoc = new int[2];
        findViewById(R.id.rootLayout).getLocationInWindow(rootLoc);
        focusHighlight.setX(loc[0] - rootLoc[0] - pad);
        focusHighlight.setY(loc[1] - rootLoc[1] - pad);
        focusHighlight.setVisibility(View.VISIBLE);
        focusHighlight.setAlpha(1f);
        focusHighlight.bringToFront();
        handler.removeCallbacks(hideFocusRunnable);
        handler.postDelayed(hideFocusRunnable, FOCUS_AUTO_HIDE_MS);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EventLog.loadConfig(this);
        Intent ci = getIntent();
        EventLog.log("LIFECYCLE", "onCreate fresh=" + (savedInstanceState == null)
                + " action=" + (ci != null ? ci.getAction() : "null")
                + " flags=0x" + (ci != null ? Integer.toHexString(ci.getFlags()) : "0")
                + " task=" + getTaskId() + " pid=" + android.os.Process.myPid());
        setContentView(R.layout.activity_home);

        handler = new Handler(Looper.getMainLooper());
        appWidgetManager = AppWidgetManager.getInstance(this);
        appWidgetHost = new AppWidgetHost(this, APPWIDGET_HOST_ID);

        backgroundImageView = findViewById(R.id.backgroundImageView);
        widgetContainer = findViewById(R.id.widgetContainer);

        createClockAndDateFrames();
        createMediaFrame();
        setupMediaControls();
        setupGestureDetector();
        setupLongPressMenu();
        loadPreferences();
        restoreWidgets();
        restoreShortcuts();
        restoreMetrics();
        startMetricServer();
        handler.post(uptimeRunnable);
        // Seed internal metrics so they appear in the list immediately
        long ts = System.currentTimeMillis() / 1000;
        onMetricReceived(new Metric("last_key", "Last Key", "-", "", ts));
        onMetricReceived(new Metric("touch_x", "Touch X", "0", "px", ts));
        onMetricReceived(new Metric("touch_y", "Touch Y", "0", "px", ts));
        onMetricReceived(new Metric("touch_count", "Touch Count", "0", "", ts));
        onMetricReceived(new Metric("gesture", "Gesture", "-", "", ts));
        onMetricReceived(new Metric("power_key", "Power Key", "-", "", ts));
        onMetricReceived(new Metric("gps_speed", "Speed", "0.0", "km/h", ts));
        onMetricReceived(new Metric("gps_lat", "Latitude", "-", "°", ts));
        onMetricReceived(new Metric("gps_lon", "Longitude", "-", "°", ts));
        onMetricReceived(new Metric("gps_alt", "Elevation", "-", "m", ts));
        onMetricReceived(new Metric("gps_heading", "Heading", "-", "\u00b0", ts));
        onMetricReceived(new Metric("gps_cardinal", "Direction", "-", "", ts));
        onMetricReceived(new Metric("voice_cmd", "Voice Cmd", "-", "", ts));
        try {
            String ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            int code = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
            onMetricReceived(new Metric("app_version", "App Version", ver + " (" + code + ")", "", ts));
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        hideSystemBars();
        checkLocationPermissions();
        checkNotificationListenerPermission();
        startRoundCornersIfEnabled();
        applySystemWallpaper();
        setupSensors();

        android.content.IntentFilter screenFilter = new android.content.IntentFilter();
        screenFilter.addAction(Intent.ACTION_SCREEN_OFF);
        screenFilter.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screenReceiver, screenFilter);

        handleVoiceAssistIntent(getIntent());
        logIntent("onCreate", getIntent());
        autoStartMusicIfConfigured();
        preloadViews();
    }

    private void preloadViews() {
        executor.execute(() -> {
            // Pre-inflate settings layout on background thread
            try {
                android.view.LayoutInflater.from(this)
                        .inflate(R.layout.activity_settings, null);
            } catch (Exception ignored) {}
            // Warm up the font asset for EventLog
            try {
                android.graphics.Typeface.MONOSPACE.toString();
            } catch (Exception ignored) {}
        });
    }

    private static final java.util.Set<String> MUSIC_PACKAGES = new java.util.HashSet<>(
            java.util.Arrays.asList(
                    "com.google.android.youtube",
                    "com.google.android.apps.youtube.music",
                    "com.spotify.music",
                    "com.amazon.mp3",
                    "com.apple.android.music",
                    "deezer.android.app",
                    "com.pandora.android",
                    "com.soundcloud.android"
            ));

    private void autoStartMusicIfConfigured() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_AUTOSTART_MUSIC, false)) return;
        String lastPkg = prefs.getString(KEY_LAST_MEDIA_PACKAGE, null);
        if (lastPkg == null) return;
        // Only autostart music apps, not audiobook apps like Audible
        if (lastPkg.contains("audible")) return;
        if (!MUSIC_PACKAGES.contains(lastPkg) && !lastPkg.contains("music")
                && !lastPkg.contains("youtube")) return;
        // Delay to let media session connect first
        handler.postDelayed(() -> {
            if (activeMediaController == null) {
                sendMediaButton(android.view.KeyEvent.KEYCODE_MEDIA_PLAY);
            }
        }, 3000);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        logIntent("onNewIntent", intent);
        handleVoiceAssistIntent(intent);
    }

    private void logIntent(String source, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction() != null ? intent.getAction() : "null";
        String categories = intent.getCategories() != null ? intent.getCategories().toString() : "";
        String data = intent.getDataString() != null ? intent.getDataString() : "";
        String extras = intent.getExtras() != null ? intent.getExtras().keySet().toString() : "";
        EventLog.log("INTENT", source + " action=" + action
                + (categories.isEmpty() ? "" : " cat=" + categories)
                + (data.isEmpty() ? "" : " data=" + data)
                + (extras.isEmpty() ? "" : " extras=" + extras));
    }

    private void handleVoiceAssistIntent(Intent intent) {
        if (intent != null && pl.net.xtech.launcher.service.VoiceKeyService.ACTION_VOICE_ASSIST
                .equals(intent.getAction())) {
            EventLog.log("INTENT", "VOICE_ASSIST");
            intent.setAction(null);
            handler.post(this::startVoiceRecognition);
        }
    }

    private boolean systemWallpaperSet = false;

    private void applySystemWallpaper() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String bgPath = prefs.getString(KEY_BACKGROUND_PATH, null);
        if (bgPath != null) {
            final File bgFile = new File(bgPath);
            if (bgFile.exists()) {
                executor.execute(() -> copyToSharedAndSetSystemWallpaper(bgFile));
            }
        }
    }

    private void copyToSharedAndSetSystemWallpaper(File srcFile) {
        if (systemWallpaperSet) return;
        if (!getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_SYNC_WALLPAPER, true)) return;
        EventLog.log("WALLPAPER", "copyToShared " + srcFile.getName());
        try {
            File wallpapersDir = new File(android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_PICTURES), "Wallpapers");
            if (!wallpapersDir.exists()) wallpapersDir.mkdirs();
            File destFile = new File(wallpapersDir, "launcher_wallpaper.jpg");
            try (java.io.FileInputStream in = new java.io.FileInputStream(srcFile);
                 java.io.FileOutputStream out = new java.io.FileOutputStream(destFile)) {
                byte[] buf = new byte[8192];
                int len;
                while ((len = in.read(buf)) != -1) out.write(buf, 0, len);
            }

            Bitmap bmp = BitmapFactory.decodeFile(srcFile.getAbsolutePath());
            if (bmp != null) {
                setSystemWallpaperFromBitmap(bmp);
                handler.post(() -> Toast.makeText(this, "System wallpaper synced", Toast.LENGTH_SHORT).show());
            }
        } catch (IOException e) {
            android.util.Log.e("Launcher", "Failed to copy/set wallpaper", e);
            handler.post(() -> Toast.makeText(this, "Wallpaper sync failed", Toast.LENGTH_SHORT).show());
        }
    }

    private void setSystemWallpaperFromBitmap(Bitmap bmp) {
        if (systemWallpaperSet) return;
        systemWallpaperSet = true;
        EventLog.log("WALLPAPER", "setSystemWallpaper");
        try {
            android.app.WallpaperManager wm = android.app.WallpaperManager.getInstance(this);
            wm.setBitmap(bmp, null, true,
                    android.app.WallpaperManager.FLAG_SYSTEM
                            | android.app.WallpaperManager.FLAG_LOCK);
        } catch (IOException e) {
            android.util.Log.e("Launcher", "Failed to set system wallpaper", e);
        }
    }

    private static final String[] SENSOR_VALUE_LABELS = {"x", "y", "z"};

    private String sensorMetricId(android.hardware.Sensor sensor) {
        return "sensor_" + sensor.getType();
    }

    private void setupSensors() {
        sensorManager = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensorManager == null) return;

        for (android.hardware.Sensor sensor : sensorManager.getSensorList(android.hardware.Sensor.TYPE_ALL)) {
            int type = sensor.getType();
            if (registeredSensors.containsKey(type)) continue;
            registeredSensors.put(type, sensor);
        }
        handler.post(sensorPollRunnable);
        setupLocation();
    }

    private void publishSensorMetrics() {
        long ts = System.currentTimeMillis() / 1000;
        // Seed sensor metrics into the server map so they show in "Add Metric" list
        for (java.util.Map.Entry<Integer, android.hardware.Sensor> entry : registeredSensors.entrySet()) {
            String id = sensorMetricId(entry.getValue());
            if (metricServer != null && !metricServer.getMetrics().containsKey(id)) {
                metricServer.getMetrics().put(id,
                        new Metric(id, entry.getValue().getName(), "-", "", ts));
            }
        }
        for (java.util.Map.Entry<Integer, android.hardware.Sensor> entry : registeredSensors.entrySet()) {
            android.hardware.Sensor sensor = entry.getValue();
            String id = sensorMetricId(sensor);
            boolean visible = hasMetricView(id);

            float[] values = latestSensorValues.get(entry.getKey());
            if (visible && values == null) {
                // Start listening when metric becomes visible
                sensorManager.registerListener(sensorListener, sensor,
                        android.hardware.SensorManager.SENSOR_DELAY_NORMAL);
                continue;
            }
            if (!visible && values != null) {
                // Stop listening when metric is removed from screen
                latestSensorValues.remove(entry.getKey());
                sensorManager.unregisterListener(sensorListener, sensor);
                continue;
            }
            if (values != null) {
                StringBuilder sb = new StringBuilder();
                int count = Math.min(values.length, 3);
                for (int i = 0; i < count; i++) {
                    if (i > 0) sb.append(" ");
                    sb.append(String.format(Locale.US, "%.1f", values[i]));
                }
                onMetricReceived(new Metric(id, sensor.getName(), sb.toString(), "", ts));
            }
        }
        updateLocationListening();
    }

    private void setupLocation() {
        locationManager = (android.location.LocationManager) getSystemService(LOCATION_SERVICE);
        handler.post(locationPollRunnable);
    }

    private final Runnable locationPollRunnable = new Runnable() {
        @Override
        @SuppressWarnings("MissingPermission")
        public void run() {
            if (locationManager != null && locationListening
                    && checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                android.location.Location loc = null;
                try {
                    loc = locationManager.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER);
                } catch (Exception ignored) {}
                if (loc == null) {
                    try {
                        loc = locationManager.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER);
                    } catch (Exception ignored) {}
                }
                if (loc != null) {
                    locationListener.onLocationChanged(loc);
                }
            }
            handler.postDelayed(this, 10000);
        }
    };

    @SuppressWarnings("MissingPermission")
    private void updateLocationListening() {
        if (locationManager == null) return;
        boolean needed = hasMetricView("gps_speed") || hasMetricView("gps_lat")
                || hasMetricView("gps_lon") || hasMetricView("gps_alt")
                || hasMetricView("gps_heading") || hasMetricView("gps_cardinal");
        if (needed && !locationListening) {
            if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                if (locationManager.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)) {
                    locationManager.requestLocationUpdates(
                            android.location.LocationManager.GPS_PROVIDER,
                            1000, 0, locationListener);
                    EventLog.log("INTENT", "GPS provider started");
                }
                if (locationManager.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)) {
                    locationManager.requestLocationUpdates(
                            android.location.LocationManager.NETWORK_PROVIDER,
                            1000, 0, locationListener);
                    EventLog.log("INTENT", "Network provider started");
                }
                locationListening = true;
            } else {
                requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION}, 300);
            }
        } else if (!needed && locationListening) {
            locationManager.removeUpdates(locationListener);
            locationListening = false;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        EventLog.log("LIFECYCLE", "onResume");
        appWidgetHost.startListening();
        loadPreferences();
        connectToMediaSession();
        handler.post(mediaUpdateRunnable);
        hideAppSplash();
    }

    @Override
    protected void onPause() {
        super.onPause();
        EventLog.log("LIFECYCLE", "onPause");
        appWidgetHost.stopListening();
        handler.removeCallbacks(hideBarsRunnable);
        handler.removeCallbacks(mediaUpdateRunnable);
        disconnectMediaSession();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        EventLog.log("LIFECYCLE", "onDestroy isFinishing=" + isFinishing()
                + " isChangingConfigurations=" + isChangingConfigurations()
                + " task=" + getTaskId() + " pid=" + android.os.Process.myPid());
        unregisterReceiver(screenReceiver);
        handler.removeCallbacks(hideBarsRunnable);
        handler.removeCallbacks(mediaUpdateRunnable);
        handler.removeCallbacks(uptimeRunnable);
        handler.removeCallbacks(sensorPollRunnable);
        handler.removeCallbacks(locationPollRunnable);
        if (sensorManager != null) {
            sensorManager.unregisterListener(sensorListener);
        }
        if (locationManager != null && locationListening) {
            locationManager.removeUpdates(locationListener);
        }
        if (metricServer != null) metricServer.stop();
        if (nsdManager != null && nsdRegistrationListener != null) {
            nsdManager.unregisterService(nsdRegistrationListener);
        }
        executor.shutdown();
    }

    // -------------------------------------------------------------------------
    // Notification listener permission check
    // -------------------------------------------------------------------------

    private static final int LOCATION_PERMISSION_REQUEST = 400;

    private void checkLocationPermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;

        boolean hasFine = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        boolean hasCoarse = checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;

        if (!hasFine || !hasCoarse) {
            requestPermissions(new String[]{
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION
            }, LOCATION_PERMISSION_REQUEST);
            return;
        }

        // On Android 10+, request background location separately
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            boolean hasBackground = checkSelfPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (!hasBackground) {
                new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("Background Location")
                        .setMessage("For GPS metrics to work in the background, allow \"All the time\" location access in Settings.")
                        .setPositiveButton("Open Settings", (d, w) -> {
                            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                            intent.setData(android.net.Uri.fromParts("package", getPackageName(), null));
                            startActivity(intent);
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            }
        }

        // Check if location services are enabled
        if (locationManager != null) {
            boolean gpsEnabled = locationManager.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER);
            boolean networkEnabled = locationManager.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER);
            if (!gpsEnabled && !networkEnabled) {
                new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("Location Disabled")
                        .setMessage("Enable location services for GPS metrics.")
                        .setPositiveButton("Open Settings", (d, w) ->
                                startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == LOCATION_PERMISSION_REQUEST) {
            boolean allGranted = true;
            for (int r : grantResults) {
                if (r != android.content.pm.PackageManager.PERMISSION_GRANTED) allGranted = false;
            }
            if (allGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Now request background location
                checkLocationPermissions();
            }
        }
    }

    private void checkNotificationListenerPermission() {
        if (isNotificationListenerEnabled()) return;
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.notif_permission_title)
                .setMessage(R.string.notif_permission_message)
                .setPositiveButton(R.string.notif_permission_open_settings, (d, w) ->
                        startActivity(new Intent(
                                Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private boolean isNotificationListenerEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(),
                "enabled_notification_listeners");
        if (TextUtils.isEmpty(flat)) return false;
        ComponentName cn = new ComponentName(this,
                MediaNotificationListener.class);
        return flat.contains(cn.flattenToString());
    }

    private void startRoundCornersIfEnabled() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (prefs.getBoolean("round_corners", false)) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                    || Settings.canDrawOverlays(this)) {
                startService(new Intent(this, RoundCornersService.class));
            }
        }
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
                        if (Math.abs(diffX) > Math.abs(diffY)
                                && diffX > SWIPE_THRESHOLD
                                && Math.abs(velocityX) > SWIPE_VELOCITY_THRESHOLD) {
                            flingHandled = true;
                            reportGesture("swipe_right");
                            startActivity(new Intent(HomeActivity.this,
                                    pl.net.xtech.launcher.metric.MetricsActivity.class));
                            return true;
                        }
                        if (Math.abs(diffY) > Math.abs(diffX)
                                && diffY > SWIPE_THRESHOLD
                                && Math.abs(velocityY) > SWIPE_VELOCITY_THRESHOLD) {
                            flingHandled = true;
                            reportGesture("swipe_down");
                            showSystemBarsTemporarily();
                            return true;
                        }
                        if (Math.abs(diffY) > Math.abs(diffX)
                                && -diffY > SWIPE_THRESHOLD
                                && Math.abs(velocityY) > SWIPE_VELOCITY_THRESHOLD) {
                            flingHandled = true;
                            reportGesture("swipe_up");
                            return true;
                        }
                        return false;
                    }
                });
    }

    private void reportGesture(String gesture) {
        EventLog.log("GESTURE", gesture);
        onMetricReceived(new Metric("gesture", "Gesture", gesture, "",
                System.currentTimeMillis() / 1000));
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        gestureDetector.onTouchEvent(event);
        return super.dispatchTouchEvent(event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        long ts = System.currentTimeMillis() / 1000;
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            touchCount++;
            onMetricReceived(new Metric("touch_count", "Touch Count",
                    String.valueOf(touchCount), "", ts));
        }
        if (event.getAction() == MotionEvent.ACTION_DOWN
                || event.getAction() == MotionEvent.ACTION_MOVE) {
            int tx = (int) event.getX();
            int ty = (int) event.getY();
            onMetricReceived(new Metric("touch_x", "Touch X",
                    String.valueOf(tx), "px", ts));
            onMetricReceived(new Metric("touch_y", "Touch Y",
                    String.valueOf(ty), "px", ts));
        }
        return super.onTouchEvent(event);
    }

    // -------------------------------------------------------------------------
    // Long-press context menu (Settings / Add widget)
    // -------------------------------------------------------------------------

    private void setupLongPressMenu() {
        View rootView = findViewById(R.id.rootLayout);
        rootView.setOnLongClickListener(v -> {
            if (editLocked) {
                showLockButton();
            } else {
                showOptionsMenu();
            }
            return true;
        });
        rootView.setOnClickListener(v -> {
            if (flingHandled) {
                flingHandled = false;
                return;
            }
            exitAllEditModes();
            SharedPreferences p = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            if (p.getBoolean(KEY_AUTOHIDE_BUTTONS, false)) {
                setButtonsVisible(true);
            }
            if (p.getBoolean(KEY_AUTOHIDE_METRICS, false)) {
                setMetricsVisible(true);
            }
        });

        createLockButton();
    }

    private final Runnable hideLockButtonRunnable = () -> {
        if (editLocked && lockButton.getVisibility() == View.VISIBLE) {
            lockButton.animate().alpha(0f).setDuration(300).withEndAction(() ->
                    lockButton.setVisibility(View.GONE)).start();
        }
    };

    private void createLockButton() {
        float density = getResources().getDisplayMetrics().density;
        lockButton = new ImageButton(this);
        lockButton.setImageResource(android.R.drawable.ic_lock_lock);
        lockButton.setColorFilter(Color.WHITE);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        bg.setColor(0xCC333333);
        lockButton.setBackground(bg);
        int size = (int) (48 * density);
        int margin = (int) (16 * density);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = margin;
        lp.bottomMargin = margin;
        lockButton.setLayoutParams(lp);
        lockButton.setVisibility(View.GONE);
        lockButton.setOnClickListener(v -> {
            if (editLocked) {
                unlockEditing();
            } else {
                lockEditing();
            }
        });
        ((FrameLayout) findViewById(R.id.rootLayout)).addView(lockButton);
    }

    private void showLockButton() {
        handler.removeCallbacks(hideLockButtonRunnable);
        lockButton.setImageResource(android.R.drawable.ic_lock_lock);
        lockButton.setVisibility(View.VISIBLE);
        lockButton.setAlpha(0f);
        lockButton.animate().alpha(1f).setDuration(300).start();
        handler.postDelayed(hideLockButtonRunnable, 5000);
    }

    private void unlockEditing() {
        editLocked = false;
        handler.removeCallbacks(hideLockButtonRunnable);
        handler.removeCallbacks(hideButtonsRunnable);
        handler.removeCallbacks(hideMetricsRunnable);
        lockButton.setImageResource(android.R.drawable.ic_lock_idle_lock);
        lockButton.setVisibility(View.VISIBLE);
        lockButton.setAlpha(1f);
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                ((WidgetFrame) child).setLocked(false);
                child.setVisibility(View.VISIBLE);
                child.setAlpha(1f);
                child.animate().cancel();
            }
        }
        Toast.makeText(this, R.string.editing_unlocked, Toast.LENGTH_SHORT).show();
    }

    private void lockEditing() {
        editLocked = true;
        exitAllEditModes();
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                ((WidgetFrame) child).setLocked(true);
            }
        }
        lockButton.animate().alpha(0f).setDuration(300).withEndAction(() ->
                lockButton.setVisibility(View.GONE)).start();
        // Re-apply autohide
        SharedPreferences p = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (p.getBoolean(KEY_AUTOHIDE_BUTTONS, false)) setButtonsVisible(false);
        if (p.getBoolean(KEY_AUTOHIDE_METRICS, false)) setMetricsVisible(false);
    }

    private void exitAllEditModes() {
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                ((WidgetFrame) child).exitEditMode();
            }
        }
    }

    private void showOptionsMenu() {
        CharSequence[] items = {
                getString(R.string.menu_settings),
                getString(R.string.menu_add_widget),
                getString(R.string.menu_add_shortcut),
                getString(R.string.menu_add_metric),
                "Add App",
                getString(R.string.menu_auto_align),
                getString(R.string.menu_align_row),
                "Reset Buttons",
                "Reset Metrics"
        };
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.menu_title)
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        startActivity(new Intent(this, SettingsActivity.class));
                    } else if (which == 1) {
                        pickWidget();
                    } else if (which == 2) {
                        showAddShortcutMenu();
                    } else if (which == 3) {
                        showAddMetricMenu();
                    } else if (which == 4) {
                        pickAppForShortcut();
                    } else if (which == 5) {
                        autoAlignItems();
                    } else if (which == 6) {
                        showAlignRowMenu();
                    } else if (which == 7) {
                        resetButtonDefaults();
                    } else if (which == 8) {
                        resetMetricDefaults();
                    }
                })
                .show();
    }

    private void resetButtonDefaults() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        float btnSizeDp = prefs.getFloat(KEY_BUTTON_SIZE, 72f);
        int btnSizePx = (int) (btnSizeDp * getResources().getDisplayMetrics().density);
        boolean showBg = prefs.getBoolean(KEY_BUTTON_BACKGROUND, true);
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                ShortcutButton sb = findChildOfType((WidgetFrame) child, ShortcutButton.class);
                if (sb != null) {
                    sb.setShowBackground(showBg);
                    sb.setCustomIcon(null);
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) child.getLayoutParams();
                    lp.width = btnSizePx;
                    lp.height = btnSizePx;
                    child.setLayoutParams(lp);
                }
            }
        }
        saveShortcuts();
        Toast.makeText(this, "Buttons reset to defaults", Toast.LENGTH_SHORT).show();
    }

    private void resetMetricDefaults() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        float btnSizeDp = prefs.getFloat(KEY_BUTTON_SIZE, 72f);
        int sizePx = (int) (btnSizeDp * getResources().getDisplayMetrics().density);
        boolean metricBg = prefs.getBoolean(KEY_METRIC_BACKGROUND, true);
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame && isMetricFrame(child)) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) child.getLayoutParams();
                lp.width = sizePx;
                lp.height = sizePx;
                child.setLayoutParams(lp);
            }
        }
        saveMetrics();
        Toast.makeText(this, "Metrics reset to defaults", Toast.LENGTH_SHORT).show();
    }

    private void autoAlignItems() {
        int childCount = widgetContainer.getChildCount();
        if (childCount == 0) return;

        float density = getResources().getDisplayMetrics().density;
        int padding = (int) (16 * density);
        int gap = (int) (12 * density);
        int containerWidth = widgetContainer.getWidth() - padding * 2;

        // Start below clock/date if visible
        int startY = padding;
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean showClock = prefs.getBoolean(KEY_SHOW_CLOCK, true);
        boolean showDate = prefs.getBoolean(KEY_SHOW_DATE, true);
        if (showClock || showDate) {
            if (showDate) {
                startY = (int) (150 * density);
            } else {
                startY = (int) (120 * density);
            }
        }

        int curX = padding;
        int curY = startY;
        int rowHeight = 0;

        for (int i = 0; i < childCount; i++) {
            View child = widgetContainer.getChildAt(i);
            if (!(child instanceof WidgetFrame)) continue;
            WidgetFrame frame = (WidgetFrame) child;
            if (frame == clockFrame || frame == dateFrame) continue;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) frame.getLayoutParams();

            if (curX + lp.width > containerWidth + padding && curX > padding) {
                curX = padding;
                curY += rowHeight + gap;
                rowHeight = 0;
            }

            frame.setX(curX);
            frame.setY(curY);

            curX += lp.width + gap;
            rowHeight = Math.max(rowHeight, lp.height);
        }

        saveWidgetLayouts();
        saveShortcuts();
    }

    private void resolveOverlap(WidgetFrame moved) {
        float density = getResources().getDisplayMetrics().density;
        float snapThreshold = 20 * density;

        // Snap Y to align with nearby siblings at roughly the same height
        float my = moved.getY();
        float bestSnapY = my;
        float bestSnapDist = snapThreshold;
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (!(child instanceof WidgetFrame) || child == moved) continue;
            if (child == clockFrame || child == dateFrame) continue;
            float oy = child.getY();
            float dist = Math.abs(my - oy);
            if (dist < bestSnapDist) {
                bestSnapDist = dist;
                bestSnapY = oy;
            }
        }
        moved.setY(bestSnapY);

        FrameLayout.LayoutParams movedLp = (FrameLayout.LayoutParams) moved.getLayoutParams();
        float mx = moved.getX();
        my = moved.getY();
        int mw = movedLp.width;
        int mh = movedLp.height;

        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (!(child instanceof WidgetFrame) || child == moved) continue;
            if (child == clockFrame || child == dateFrame) continue;
            WidgetFrame other = (WidgetFrame) child;
            FrameLayout.LayoutParams otherLp = (FrameLayout.LayoutParams) other.getLayoutParams();
            float ox = other.getX();
            float oy = other.getY();
            int ow = otherLp.width;
            int oh = otherLp.height;

            if (mx < ox + ow && mx + mw > ox && my < oy + oh && my + mh > oy) {
                float overlapRight = (mx + mw) - ox;
                float overlapLeft = (ox + ow) - mx;
                float overlapBottom = (my + mh) - oy;
                float overlapTop = (oy + oh) - my;
                float minShift = Math.min(Math.min(overlapRight, overlapLeft),
                        Math.min(overlapBottom, overlapTop));

                if (minShift == overlapRight) {
                    moved.setX(ox - mw);
                } else if (minShift == overlapLeft) {
                    moved.setX(ox + ow);
                } else if (minShift == overlapBottom) {
                    moved.setY(oy - mh);
                } else {
                    moved.setY(oy + oh);
                }
                mx = moved.getX();
                my = moved.getY();
            }
        }

        int containerW = widgetContainer.getWidth();
        int containerH = widgetContainer.getHeight();
        if (moved.getX() < 0) moved.setX(0);
        if (moved.getY() < 0) moved.setY(0);
        if (moved.getX() + mw > containerW) moved.setX(containerW - mw);
        if (moved.getY() + mh > containerH) moved.setY(containerH - mh);

        alignSelectedRow(moved.getY(), Gravity.NO_GRAVITY);
    }

    private void showAlignRowMenu() {
        // Collect widgets in edit mode
        java.util.List<WidgetFrame> selected = new java.util.ArrayList<>();
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame && ((WidgetFrame) child).isEditing()) {
                selected.add((WidgetFrame) child);
            }
        }
        if (selected.isEmpty()) {
            Toast.makeText(this, "Select widgets first (tap to enter edit mode)", Toast.LENGTH_SHORT).show();
            return;
        }

        CharSequence[] items = {
                getString(R.string.align_left),
                getString(R.string.align_center),
                getString(R.string.align_right)
        };
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.menu_align_row)
                .setItems(items, (dialog, which) -> {
                    // Align all selected to the same Y as the first selected
                    float rowY = selected.get(0).getY();
                    for (WidgetFrame f : selected) f.setY(rowY);

                    int gravity = which == 0 ? Gravity.START : which == 1 ? Gravity.CENTER : Gravity.END;
                    alignSelectedRow(selected, gravity);
                    saveWidgetLayouts();
                    saveShortcuts();
                    saveMetrics();
                })
                .show();
    }

    private void alignSelectedRow(java.util.List<WidgetFrame> frames, int gravity) {
        if (frames.isEmpty()) return;
        java.util.Collections.sort(frames, (a, b) -> Float.compare(a.getX(), b.getX()));

        float density = getResources().getDisplayMetrics().density;
        int padding = (int) (16 * density);
        int gap = (int) (8 * density);
        int containerW = widgetContainer.getWidth();

        int totalWidth = 0;
        for (WidgetFrame f : frames) {
            totalWidth += ((FrameLayout.LayoutParams) f.getLayoutParams()).width;
        }
        int totalWithGaps = totalWidth + gap * Math.max(0, frames.size() - 1);

        float startX;
        if (gravity == Gravity.CENTER) {
            startX = (containerW - totalWithGaps) / 2f;
        } else if (gravity == Gravity.END) {
            startX = containerW - padding - totalWithGaps;
        } else {
            startX = padding;
        }

        float curX = startX;
        for (WidgetFrame f : frames) {
            f.setX(curX);
            curX += ((FrameLayout.LayoutParams) f.getLayoutParams()).width + gap;
        }
    }

    // -------------------------------------------------------------------------
    // Preferences
    // -------------------------------------------------------------------------

    private void loadPreferences() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String bgPath = prefs.getString(KEY_BACKGROUND_PATH, null);
        boolean showClock = prefs.getBoolean(KEY_SHOW_CLOCK, true);
        String clockFormat = prefs.getString(KEY_CLOCK_FORMAT, "hh:mm");
        int clockColor = prefs.getInt(KEY_CLOCK_COLOR, Color.WHITE);
        float clockSize = prefs.getFloat(KEY_CLOCK_SIZE, 64f);
        String clockFont = prefs.getString(KEY_CLOCK_FONT, "sans-serif-light");
        boolean showDate = prefs.getBoolean(KEY_SHOW_DATE, true);
        String dateFormat = prefs.getString(KEY_DATE_FORMAT, "EEEE, MMM d");

        clockView.setFormat12Hour(clockFormat);
        clockView.setFormat24Hour(clockFormat);
        clockView.setTextColor(clockColor);
        clockView.setTextSize(TypedValue.COMPLEX_UNIT_SP, clockSize);
        clockView.setTypeface(Typeface.create(clockFont, Typeface.NORMAL));

        dateView.setFormat12Hour(dateFormat);
        dateView.setFormat24Hour(dateFormat);
        dateView.setTextColor(clockColor);
        dateView.setTypeface(Typeface.create(clockFont, Typeface.NORMAL));

        clockFrame.setVisibility((showClock || showDate) ? View.VISIBLE : View.GONE);
        clockView.setVisibility(showClock ? View.VISIBLE : View.GONE);
        dateView.setVisibility(showDate ? View.VISIBLE : View.GONE);

        float dp = getResources().getDisplayMetrics().density;

        boolean showMedia = prefs.getBoolean(KEY_SHOW_MEDIA, false);
        if (showMedia && activeMediaController == null) {
            mediaControlsContainer.setVisibility(View.VISIBLE);
        }

        // Apply media button size
        float mediaIconSize = prefs.getFloat("media_icon_size", 36f);
        int mediaBtnPx = (int) (mediaIconSize * dp);
        LinearLayout buttonsRow = mediaFrame.findViewById(R.id.mediaButtonsRow);
        if (buttonsRow != null) {
            for (int i = 0; i < buttonsRow.getChildCount(); i++) {
                View btn = buttonsRow.getChildAt(i);
                LinearLayout.LayoutParams blp = (LinearLayout.LayoutParams) btn.getLayoutParams();
                blp.width = mediaBtnPx;
                blp.height = mediaBtnPx;
                btn.setLayoutParams(blp);
            }
        }

        boolean showBtnBg = prefs.getBoolean(KEY_BUTTON_BACKGROUND, true);
        float btnSizeDp = prefs.getFloat(KEY_BUTTON_SIZE, 72f);
        int btnSizePx = (int) (btnSizeDp * getResources().getDisplayMetrics().density);
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                ShortcutButton sb = findChildOfType((WidgetFrame) child, ShortcutButton.class);
                if (sb != null) {
                    sb.setShowBackground(showBtnBg);
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) child.getLayoutParams();
                    lp.width = btnSizePx;
                    lp.height = btnSizePx;
                    child.setLayoutParams(lp);
                }
            }
        }

        boolean drawOwnBg = prefs.getBoolean(KEY_DRAW_OWN_BG, false);

        // Only load wallpaper once to avoid flashing
        if (!initialLoadDone || backgroundImageView.getDrawable() == null) {
            int screenWidth = getResources().getDisplayMetrics().widthPixels;
            int screenHeight = getResources().getDisplayMetrics().heightPixels;            
            EventLog.log("WALLPAPER", "loadPreferences drawOwnBg=" + drawOwnBg);
            if (bgPath != null) {
                final File bgFile = new File(bgPath);
                if (bgFile.exists()) {
                    executor.execute(() -> {
                        Bitmap bmp = decodeSampledBitmap(bgFile.getAbsolutePath(),
                                screenWidth, screenHeight);
                        if (bmp != null) {
                            if (drawOwnBg) {
                                handler.post(() -> backgroundImageView.setImageBitmap(bmp));
                            }
                            copyToSharedAndSetSystemWallpaper(bgFile);
                        }
                    });
                }
            } else {
                executor.execute(() -> {
                    boolean bmp_loaded = false;
                    File tmpFile = new File(getCacheDir(), "wallpaper_tmp.jpg");
                    try (InputStream is = getAssets().open("wallpaper.png")) {
                        Bitmap bmp = BitmapFactory.decodeStream(is);
                        if (bmp != null) {
                            if (drawOwnBg) {
                                handler.post(() -> backgroundImageView.setImageBitmap(bmp));
                            }
                            bmp.compress(Bitmap.CompressFormat.JPEG, 95,
                                    new java.io.FileOutputStream(tmpFile));
                            copyToSharedAndSetSystemWallpaper(tmpFile);
                            bmp_loaded = true;
                        }
                    } catch (IOException ignored) {}

                    if (bmp_loaded == false) {
                        try (InputStream is = getAssets().open("wallpaper.jpg")) {
                            Bitmap bmp = BitmapFactory.decodeStream(is);
                            if (bmp != null) {
                                if (drawOwnBg) {
                                    handler.post(() -> backgroundImageView.setImageBitmap(bmp));
                                }
                                bmp.compress(Bitmap.CompressFormat.JPEG, 95,
                                        new java.io.FileOutputStream(tmpFile));
                                copyToSharedAndSetSystemWallpaper(tmpFile);
                                bmp_loaded = true;
                            }
                        } catch (IOException ignored) {}
                    }
                });
            }
        } // end wallpaper loading guard

        if (prefs.getBoolean(KEY_AUTOHIDE_BUTTONS, false)) {
            setButtonsVisible(false);
        }
        if (prefs.getBoolean(KEY_AUTOHIDE_METRICS, false)) {
            setMetricsVisible(false);
        }
    }

    private boolean initialLoadDone = false;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !initialLoadDone) {
            initialLoadDone = true;
            SharedPreferences p = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            if (p.getBoolean(KEY_AUTOHIDE_BUTTONS, false)) {
                setButtonsVisible(false);
            }
            if (p.getBoolean(KEY_AUTOHIDE_METRICS, false)) {
                setMetricsVisible(false);
            }
        }
    }

    private boolean isMetricFrame(View child) {
        if (!(child instanceof WidgetFrame)) return false;
        return findMetricView((WidgetFrame) child) != null;
    }

    private void setButtonsVisible(boolean visible) {
        handler.removeCallbacks(hideButtonsRunnable);
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child == clockFrame || child == dateFrame || child == mediaFrame) continue;
            if (isMetricFrame(child)) continue;
            animateVisibility(child, visible);
        }
        if (visible && editLocked && getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_AUTOHIDE_BUTTONS, false)) {
            handler.postDelayed(hideButtonsRunnable, BUTTONS_AUTO_HIDE_DELAY_MS);
        }
    }

    private void setMetricsVisible(boolean visible) {
        handler.removeCallbacks(hideMetricsRunnable);
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (!isMetricFrame(child)) continue;
            animateVisibility(child, visible);
        }
        if (visible && editLocked && getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_AUTOHIDE_METRICS, false)) {
            handler.postDelayed(hideMetricsRunnable, BUTTONS_AUTO_HIDE_DELAY_MS);
        }
    }

    private void animateVisibility(View child, boolean visible) {
        if (visible) {
            if (child.getVisibility() == View.VISIBLE && child.getAlpha() >= 1f) return;
            child.setVisibility(View.VISIBLE);
            child.setAlpha(0f);
            child.animate().alpha(1f).setDuration(300).start();
        } else {
            if (child.getVisibility() != View.VISIBLE) return;
            child.animate().alpha(0f).setDuration(300).withEndAction(() ->
                    child.setVisibility(View.INVISIBLE)).start();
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
    // Clock, Date, Media — movable frames
    // -------------------------------------------------------------------------

    private void createClockAndDateFrames() {
        float density = getResources().getDisplayMetrics().density;
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        LinearLayout clockDateLayout = new LinearLayout(this);
        clockDateLayout.setOrientation(LinearLayout.VERTICAL);
        clockDateLayout.setGravity(Gravity.CENTER_HORIZONTAL);

        clockView = new TextClock(this);
        clockView.setFormat12Hour("hh:mm");
        clockView.setFormat24Hour("HH:mm");
        clockView.setGravity(Gravity.CENTER);
        clockDateLayout.addView(clockView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        dateView = new TextClock(this);
        dateView.setFormat12Hour("EEEE, MMM d");
        dateView.setFormat24Hour("EEEE, MMM d");
        dateView.setGravity(Gravity.CENTER);
        clockDateLayout.addView(dateView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        clockFrame = new WidgetFrame(this);
        clockFrame.addView(clockDateLayout, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        clockFrame.setOnWidgetActionListener(new WidgetFrame.OnWidgetActionListener() {
            @Override public void onLongPress(WidgetFrame f) {}
            @Override public void onDragEnd(WidgetFrame f) { saveElementPositions(); }
            @Override public void onRemove(WidgetFrame f) {}
            @Override public void onResizeEnd(WidgetFrame f) {}
        });
        FrameLayout.LayoutParams clockLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        clockFrame.setLayoutParams(clockLp);
        String clockPos = prefs.getString(KEY_CLOCK_POS, null);
        if (clockPos != null) {
            String[] parts = clockPos.split(",");
            clockFrame.setX(Float.parseFloat(parts[0]));
            clockFrame.setY(Float.parseFloat(parts[1]));
        } else {
            clockFrame.setY(48 * density);
            clockFrame.post(() -> clockFrame.setX(
                    (widgetContainer.getWidth() - clockFrame.getWidth()) / 2f));
        }
        widgetContainer.addView(clockFrame);

        // dateFrame points to clockFrame so existing references don't NPE
        dateFrame = clockFrame;
    }

    private void createMediaFrame() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        float density = getResources().getDisplayMetrics().density;

        View mediaView = LayoutInflater.from(this).inflate(R.layout.media_controls, null);
        mediaFrame = new WidgetFrame(this);
        mediaFrame.addView(mediaView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        mediaFrame.setOnWidgetActionListener(new WidgetFrame.OnWidgetActionListener() {
            @Override public void onLongPress(WidgetFrame f) {}
            @Override public void onDragEnd(WidgetFrame f) { saveElementPositions(); }
            @Override public void onRemove(WidgetFrame f) {}
            @Override public void onResizeEnd(WidgetFrame f) {}
        });
        FrameLayout.LayoutParams mediaLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        mediaFrame.setLayoutParams(mediaLp);
        String mediaPos = prefs.getString(KEY_MEDIA_POS, null);
        if (mediaPos != null) {
            String[] parts = mediaPos.split(",");
            mediaFrame.setX(Float.parseFloat(parts[0]));
            mediaFrame.setY(Float.parseFloat(parts[1]));
        } else {
            mediaFrame.setY(150 * density);
        }
        widgetContainer.addView(mediaFrame);
    }

    private void saveElementPositions() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString(KEY_CLOCK_POS, clockFrame.getX() + "," + clockFrame.getY())
                .putString(KEY_DATE_POS, dateFrame.getX() + "," + dateFrame.getY())
                .putString(KEY_MEDIA_POS, mediaFrame.getX() + "," + mediaFrame.getY())
                .apply();
    }

    // -------------------------------------------------------------------------
    // Media playback controls
    // -------------------------------------------------------------------------

    private void setupMediaControls() {
        mediaControlsContainer = mediaFrame.findViewById(R.id.mediaControlsContainer);
        mediaArt = mediaFrame.findViewById(R.id.mediaArt);
        mediaArt.setOnClickListener(v -> {
            if (activeMediaController != null) {
                String pkg = activeMediaController.getPackageName();
                Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                }
            }
        });
        // Make artwork square after layout
        mediaControlsContainer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int height = b - t;
            if (height > 0 && mediaArt.getLayoutParams().width != height) {
                LinearLayout.LayoutParams alp = (LinearLayout.LayoutParams) mediaArt.getLayoutParams();
                alp.width = height;
                mediaArt.setLayoutParams(alp);
            }
        });
        mediaTitle = mediaFrame.findViewById(R.id.mediaTitle);
        mediaArtist = mediaFrame.findViewById(R.id.mediaArtist);
        mediaSeekBar = mediaFrame.findViewById(R.id.mediaSeekBar);
        mediaTimeElapsed = mediaFrame.findViewById(R.id.mediaTimeElapsed);
        mediaTimeTotal = mediaFrame.findViewById(R.id.mediaTimeTotal);
        btnPlayPause = mediaFrame.findViewById(R.id.btnPlayPause);
        btnPrev = mediaFrame.findViewById(R.id.btnPrev);
        btnNext = mediaFrame.findViewById(R.id.btnNext);
        btnRewind = mediaFrame.findViewById(R.id.btnRewind);
        btnFastForward = mediaFrame.findViewById(R.id.btnFastForward);

        btnPlayPause.setOnClickListener(v -> {
            if (activeMediaController != null) {
                PlaybackState state = activeMediaController.getPlaybackState();
                if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                    activeMediaController.getTransportControls().pause();
                } else {
                    activeMediaController.getTransportControls().play();
                }
            } else {
                sendMediaButton(android.view.KeyEvent.KEYCODE_MEDIA_PLAY);
            }
        });

        btnPrev.setOnClickListener(v -> {
            if (activeMediaController != null)
                activeMediaController.getTransportControls().skipToPrevious();
            else
                sendMediaButton(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        });

        btnNext.setOnClickListener(v -> {
            if (activeMediaController != null)
                activeMediaController.getTransportControls().skipToNext();
            else
                sendMediaButton(android.view.KeyEvent.KEYCODE_MEDIA_NEXT);
        });

        btnRewind.setOnClickListener(v -> {
            if (activeMediaController != null) {
                PlaybackState state = activeMediaController.getPlaybackState();
                if (state != null) {
                    long pos = Math.max(0, state.getPosition() - 10000);
                    activeMediaController.getTransportControls().seekTo(pos);
                }
            }
        });

        btnFastForward.setOnClickListener(v -> {
            if (activeMediaController != null) {
                PlaybackState state = activeMediaController.getPlaybackState();
                if (state != null) {
                    long pos = state.getPosition() + 10000;
                    activeMediaController.getTransportControls().seekTo(pos);
                }
            }
        });

        mediaSeekBar.setOnSeekListener(progress -> {
            if (activeMediaController != null && activeMediaController.getMetadata() != null) {
                long duration = activeMediaController.getMetadata()
                        .getLong(MediaMetadata.METADATA_KEY_DURATION);
                if (duration > 0) {
                    activeMediaController.getTransportControls()
                            .seekTo((long) (progress * duration));
                }
            }
        });

        mediaSessionManager = (MediaSessionManager)
                getSystemService(MEDIA_SESSION_SERVICE);
    }

    private void sendMediaButton(int keyCode) {
        android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
        if (am != null) {
            long now = android.os.SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now,
                    android.view.KeyEvent.ACTION_DOWN, keyCode, 0));
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now,
                    android.view.KeyEvent.ACTION_UP, keyCode, 0));
        }
    }

    private void connectToMediaSession() {
        if (mediaSessionManager == null) return;
        try {
            ComponentName listenerComponent = new ComponentName(this,
                    MediaNotificationListener.class);
            List<MediaController> controllers =
                    mediaSessionManager.getActiveSessions(listenerComponent);
            if (!controllers.isEmpty()) {
                setActiveMediaController(controllers.get(0));
            } else {
                setActiveMediaController(null);
            }
        } catch (SecurityException e) {
            // Notification listener not enabled
            setActiveMediaController(null);
        }
    }

    private void disconnectMediaSession() {
        if (activeMediaController != null) {
            activeMediaController.unregisterCallback(mediaCallback);
            activeMediaController = null;
        }
    }

    private void setActiveMediaController(MediaController controller) {
        if (activeMediaController != null) {
            activeMediaController.unregisterCallback(mediaCallback);
        }
        activeMediaController = controller;
        boolean alwaysShow = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_SHOW_MEDIA, false);
        if (controller != null) {
            controller.registerCallback(mediaCallback);
            mediaControlsContainer.setVisibility(View.VISIBLE);
            updateMediaMetadata(controller.getMetadata());
            updatePlaybackState(controller.getPlaybackState());
            // Track last media package for autostart
            String pkg = controller.getPackageName();
            if (pkg != null) {
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                        .putString(KEY_LAST_MEDIA_PACKAGE, pkg).apply();
            }
        } else {
            mediaControlsContainer.setVisibility(alwaysShow ? View.VISIBLE : View.GONE);
            isPlaying = false;
        }
    }

    private void updateMediaMetadata(MediaMetadata metadata) {
        if (metadata == null) {
            mediaTitle.setText("");
            mediaArtist.setText("");
            mediaArt.setImageDrawable(null);
            return;
        }
        CharSequence title = metadata.getText(MediaMetadata.METADATA_KEY_TITLE);
        CharSequence artist = metadata.getText(MediaMetadata.METADATA_KEY_ARTIST);
        mediaTitle.setText(title != null ? title : "");
        mediaArtist.setText(artist != null ? artist : "");

        Bitmap art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (art == null) art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        mediaArt.setImageBitmap(art);

        long duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        mediaTimeTotal.setText(formatTime(duration));
    }

    private void updatePlaybackState(PlaybackState state) {
        if (state == null) return;
        isPlaying = (state.getState() == PlaybackState.STATE_PLAYING);
        btnPlayPause.setImageResource(isPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
        updateMediaProgress();
    }

    private void updateMediaProgress() {
        if (activeMediaController == null) return;
        PlaybackState state = activeMediaController.getPlaybackState();
        MediaMetadata metadata = activeMediaController.getMetadata();
        if (state == null || metadata == null) return;

        long duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        long position = state.getPosition();

        // Account for elapsed time since last position update if playing
        if (isPlaying && state.getLastPositionUpdateTime() > 0) {
            long elapsed = android.os.SystemClock.elapsedRealtime()
                    - state.getLastPositionUpdateTime();
            position += (long) (elapsed * state.getPlaybackSpeed());
        }
        position = Math.min(position, duration);

        if (duration > 0) {
            mediaSeekBar.setProgress((float) position / duration);
        }
        mediaTimeElapsed.setText(formatTime(position));
    }

    private static String formatTime(long ms) {
        long totalSec = ms / 1000;
        long min = totalSec / 60;
        long sec = totalSec % 60;
        return String.format(Locale.US, "%d:%02d", min, sec);
    }

    // -------------------------------------------------------------------------
    // Shortcut buttons
    // -------------------------------------------------------------------------

    private void showAddShortcutMenu() {
        CharSequence[] items = {"Bluetooth", "WiFi", "Mobile Data", "Hotspot",
                "Remote", "All Metrics", "Voice Assistant", "Reboot", "Event Log"};
        String[] types = {
                ShortcutButton.TYPE_BLUETOOTH, ShortcutButton.TYPE_WIFI,
                ShortcutButton.TYPE_MOBILE_DATA, ShortcutButton.TYPE_HOTSPOT,
                ShortcutButton.TYPE_REMOTE, ShortcutButton.TYPE_ALL_METRICS,
                ShortcutButton.TYPE_VOICE, ShortcutButton.TYPE_REBOOT,
                ShortcutButton.TYPE_EVENT_LOG};
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.menu_add_shortcut)
                .setItems(items, (dialog, which) -> {
                    if (ShortcutButton.TYPE_REMOTE.equals(types[which])) {
                        showRemoteShortcutDialog();
                    } else {
                        addShortcut(types[which], null);
                    }
                })
                .show();
    }

    private void pickAppForShortcut() {
        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        java.util.List<android.content.pm.ResolveInfo> apps =
                getPackageManager().queryIntentActivities(mainIntent, 0);
        java.util.Collections.sort(apps, (a, b) ->
                a.loadLabel(getPackageManager()).toString()
                        .compareToIgnoreCase(b.loadLabel(getPackageManager()).toString()));

        android.content.pm.PackageManager pm = getPackageManager();
        float density = getResources().getDisplayMetrics().density;
        int iconSize = (int) (40 * density);
        int pad = (int) (8 * density);

        android.widget.ListAdapter adapter = new android.widget.BaseAdapter() {
            @Override public int getCount() { return apps.size(); }
            @Override public Object getItem(int pos) { return apps.get(pos); }
            @Override public long getItemId(int pos) { return pos; }
            @Override
            public View getView(int pos, View convertView, android.view.ViewGroup parent) {
                LinearLayout row = new LinearLayout(HomeActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(pad, pad, pad, pad);

                ImageView icon = new ImageView(HomeActivity.this);
                icon.setImageDrawable(apps.get(pos).loadIcon(pm));
                LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSize, iconSize);
                iconLp.rightMargin = pad;
                icon.setLayoutParams(iconLp);
                row.addView(icon);

                TextView label = new TextView(HomeActivity.this);
                label.setText(apps.get(pos).loadLabel(pm));
                label.setTextSize(16);
                row.addView(label);

                return row;
            }
        };

        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Select App")
                .setAdapter(adapter, (dialog, which) -> {
                    String pkg = apps.get(which).activityInfo.packageName;
                    addShortcut(ShortcutButton.TYPE_APP, pkg);
                })
                .show();
    }

    private void showRemoteShortcutDialog() {
        float density = getResources().getDisplayMetrics().density;
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * density);
        layout.setPadding(pad, pad, pad, 0);

        android.widget.EditText nameEdit = new android.widget.EditText(this);
        nameEdit.setHint("Button name");
        nameEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        layout.addView(nameEdit);

        android.widget.Spinner protoSpinner = new android.widget.Spinner(this);
        String[] protocols = {"http", "tcp", "udp"};
        protoSpinner.setAdapter(new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, protocols));
        layout.addView(protoSpinner);

        android.widget.EditText urlEdit = new android.widget.EditText(this);
        urlEdit.setHint("URL (http) or Host (tcp/udp)");
        urlEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        layout.addView(urlEdit);

        android.widget.EditText portEdit = new android.widget.EditText(this);
        portEdit.setHint("Port (tcp/udp only)");
        portEdit.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        layout.addView(portEdit);

        android.widget.Spinner methodSpinner = new android.widget.Spinner(this);
        String[] methods = {"GET", "POST", "PUT", "DELETE"};
        methodSpinner.setAdapter(new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, methods));
        layout.addView(methodSpinner);

        android.widget.EditText bodyEdit = new android.widget.EditText(this);
        bodyEdit.setHint("Body / payload (optional)");
        bodyEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        bodyEdit.setMinLines(2);
        layout.addView(bodyEdit);

        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Remote Shortcut")
                .setView(layout)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    try {
                        org.json.JSONObject cfg = new org.json.JSONObject();
                        String name = nameEdit.getText().toString().trim();
                        cfg.put("name", name.isEmpty() ? "Remote" : name);
                        String proto = protocols[protoSpinner.getSelectedItemPosition()];
                        cfg.put("protocol", proto);
                        if ("http".equals(proto)) {
                            cfg.put("url", urlEdit.getText().toString().trim());
                            cfg.put("method", methods[methodSpinner.getSelectedItemPosition()]);
                        } else {
                            cfg.put("host", urlEdit.getText().toString().trim());
                            String portStr = portEdit.getText().toString().trim();
                            cfg.put("port", portStr.isEmpty() ? 0 : Integer.parseInt(portStr));
                        }
                        cfg.put("body", bodyEdit.getText().toString());
                        addShortcut(ShortcutButton.TYPE_REMOTE, cfg.toString());
                    } catch (Exception e) {
                        Toast.makeText(this, "Invalid config", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private boolean hasShortcut(String type, String extra) {
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                ShortcutButton sb = findChildOfType((WidgetFrame) child, ShortcutButton.class);
                if (sb != null && type.equals(sb.getType())
                        && java.util.Objects.equals(extra, sb.getExtra())) {
                    return true;
                }
            }
        }
        return false;
    }

    private void addShortcut(String type, String extra) {
        if (hasShortcut(type, extra)) return;
        ShortcutButton btn = new ShortcutButton(this, type, extra);
        float density = getResources().getDisplayMetrics().density;
        float btnSizeDp = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getFloat(KEY_BUTTON_SIZE, 72f);
        int size = (int) (btnSizeDp * density);

        WidgetFrame frame = wrapShortcutInFrame(btn);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        frame.setLayoutParams(lp);
        widgetContainer.addView(frame);
        saveShortcuts();
    }

    private void addShortcutAt(String type, String extra, int x, int y, int w, int h) {
        ShortcutButton btn = new ShortcutButton(this, type, extra);

        WidgetFrame frame = wrapShortcutInFrame(btn);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        frame.setLayoutParams(lp);
        frame.setX(x);
        frame.setY(y);
        widgetContainer.addView(frame);
    }

    private WidgetFrame wrapShortcutInFrame(ShortcutButton btn) {
        WidgetFrame frame = new WidgetFrame(this);
        frame.setLocked(editLocked);
        frame.addView(btn, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        frame.setOnWidgetActionListener(new WidgetFrame.OnWidgetActionListener() {
            @Override
            public void onLongPress(WidgetFrame f) {
                ShortcutButton sb = findChildOfType(f, ShortcutButton.class);
                if (sb != null) showIconPicker(sb);
            }
            @Override
            public void onDragEnd(WidgetFrame f) {
                resolveOverlap(f);
                saveShortcuts();
            }
            @Override
            public void onRemove(WidgetFrame f) {
                f.post(() -> {
                    widgetContainer.removeView(f);
                    saveShortcuts();
                });
            }
            @Override
            public void onResizeEnd(WidgetFrame f) {
                resolveOverlap(f);
                saveShortcuts();
            }
        });
        return frame;
    }

    private static final String[][] FA_ICONS = {
            {"\uf015", "Home"}, {"\uf013", "Gear"}, {"\uf011", "Power"},
            {"\uf017", "Clock"}, {"\uf0e7", "Bolt"}, {"\uf06d", "Fire"},
            {"\uf043", "Droplet"}, {"\uf185", "Sun"}, {"\uf186", "Moon"},
            {"\uf0c2", "Cloud"}, {"\uf2dc", "Snowflake"}, {"\uf72e", "Temp"},
            {"\uf1eb", "WiFi"}, {"\uf293", "Bluetooth"}, {"\uf012", "Signal"},
            {"\uf3c5", "Map Pin"}, {"\uf018", "Road"}, {"\uf1b9", "Car"},
            {"\uf5b0", "Caravan"}, {"\uf21a", "Ship"}, {"\uf072", "Plane"},
            {"\uf7d9", "Campground"}, {"\uf6fc", "Mountain"}, {"\uf578", "Tree"},
            {"\uf244", "Battery 0"}, {"\uf243", "Battery 25"}, {"\uf242", "Battery 50"},
            {"\uf241", "Battery 75"}, {"\uf240", "Battery Full"}, {"\uf0e4", "Gauge"},
            {"\uf130", "Mic"}, {"\uf028", "Volume"}, {"\uf001", "Music"},
            {"\uf04b", "Play"}, {"\uf04c", "Pause"}, {"\uf04d", "Stop"},
            {"\uf049", "Prev"}, {"\uf050", "Next"}, {"\uf021", "Refresh"},
            {"\uf002", "Search"}, {"\uf030", "Camera"}, {"\uf03e", "Image"},
            {"\uf0eb", "Lightbulb"}, {"\uf06e", "Eye"}, {"\uf023", "Lock"},
            {"\uf09c", "Unlock"}, {"\uf071", "Warning"}, {"\uf05a", "Info"},
            {"\uf00c", "Check"}, {"\uf00d", "X"}, {"\uf067", "Plus"},
            {"\uf068", "Minus"}, {"\uf0a9", "Arrow R"}, {"\uf0a8", "Arrow L"},
            {"\uf062", "Arrow Up"}, {"\uf063", "Arrow Dn"}, {"\uf0c9", "Bars"},
    };

    private int getThemeTextColor() {
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.textColorPrimary, tv, true);
        return getResources().getColor(tv.resourceId, getTheme());
    }

    private void showIconPicker(ShortcutButton btn) {
        float dp = getResources().getDisplayMetrics().density;
        int cols = 6;
        int cellSize = (int) (48 * dp);
        int gap = (int) (6 * dp);
        int pad = (int) (12 * dp);

        android.graphics.Typeface fa = android.graphics.Typeface.createFromAsset(getAssets(), "fa-solid-900.ttf");

        android.widget.GridLayout grid = new android.widget.GridLayout(this);
        grid.setColumnCount(cols);
        grid.setRowCount((FA_ICONS.length + cols - 1) / cols);
        grid.setPadding(pad, pad, pad, pad);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(grid);

        androidx.appcompat.app.AlertDialog dlg = new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Select Icon")
                .setView(scroll)
                .setNeutralButton("Reset", (d, w) -> {
                    btn.setCustomIcon(null);
                    saveShortcuts();
                })
                .show();

        int textColor = getThemeTextColor();

        for (int idx = 0; idx < FA_ICONS.length; idx++) {
            String unicode = FA_ICONS[idx][0];
            String name = FA_ICONS[idx][1];

            TextView cell = new TextView(this);
            cell.setText(unicode);
            cell.setTypeface(fa);
            cell.setTextSize(22);
            cell.setTextColor(textColor);
            cell.setGravity(Gravity.CENTER);

            android.graphics.drawable.GradientDrawable cellBg = new android.graphics.drawable.GradientDrawable();
            cellBg.setCornerRadius(10 * dp);
            cellBg.setColor(0x15808080);
            cell.setBackground(cellBg);

            android.widget.GridLayout.LayoutParams glp = new android.widget.GridLayout.LayoutParams(
                    android.widget.GridLayout.spec(idx / cols),
                    android.widget.GridLayout.spec(idx % cols));
            glp.width = cellSize;
            glp.height = cellSize;
            glp.setMargins(gap / 2, gap / 2, gap / 2, gap / 2);
            cell.setLayoutParams(glp);

            cell.setOnClickListener(v -> {
                btn.setCustomIcon(unicode);
                saveShortcuts();
                dlg.dismiss();
            });
            grid.addView(cell);
        }
    }

    private void saveShortcuts() {
        JSONArray arr = new JSONArray();
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                WidgetFrame wf = (WidgetFrame) child;
                ShortcutButton sb = findChildOfType(wf, ShortcutButton.class);
                if (sb != null) {
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) wf.getLayoutParams();
                    try {
                        JSONObject obj = new JSONObject();
                        obj.put("type", sb.getType());
                        obj.put("extra", sb.getExtra() != null ? sb.getExtra() : "");
                        obj.put("icon", sb.getCustomIcon() != null ? sb.getCustomIcon() : "");
                        obj.put("x", (int) wf.getX());
                        obj.put("y", (int) wf.getY());
                        obj.put("w", lp.width);
                        obj.put("h", lp.height);
                        arr.put(obj);
                    } catch (JSONException ignored) {
                    }
                }
            }
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString(KEY_SHORTCUTS, arr.toString())
                .apply();
    }

    private void restoreShortcuts() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String json = prefs.getString(KEY_SHORTCUTS, null);
        if (json == null) return;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                String type = obj.getString("type");
                String extra = obj.optString("extra", null);
                String icon = obj.optString("icon", null);
                int x = obj.getInt("x");
                int y = obj.getInt("y");
                int w = obj.getInt("w");
                int h = obj.getInt("h");
                addShortcutAt(type, extra, x, y, w, h);
                if (icon != null && !icon.isEmpty()) {
                    // Apply custom icon to the last added shortcut
                    for (int j = widgetContainer.getChildCount() - 1; j >= 0; j--) {
                        View child = widgetContainer.getChildAt(j);
                        if (child instanceof WidgetFrame) {
                            ShortcutButton sb = findChildOfType((WidgetFrame) child, ShortcutButton.class);
                            if (sb != null && type.equals(sb.getType())) {
                                sb.setCustomIcon(icon);
                                break;
                            }
                        }
                    }
                }
            }
        } catch (JSONException ignored) {
        }
    }

    // -------------------------------------------------------------------------
    // Voice recognition
    // -------------------------------------------------------------------------

    private android.speech.SpeechRecognizer speechRecognizer;
    private View voiceOverlay;

    public void startVoiceRecognition() {
        if (android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 301);
                return;
            }
            showVoiceOverlay();
            speechRecognizer = android.speech.SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer.setRecognitionListener(new android.speech.RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    setVoiceOverlayText("Listening...");
                }
                @Override public void onBeginningOfSpeech() {
                    setVoiceOverlayText("Listening...");
                }
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {
                    setVoiceOverlayText("Processing...");
                }
                @Override public void onError(int error) {
                    setVoiceOverlayText("Error: " + error);
                    handler.postDelayed(() -> hideVoiceOverlay(), 1500);
                }
                @Override public void onResults(Bundle results) {
                    java.util.ArrayList<String> matches = results.getStringArrayList(
                            android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                    if (matches != null && !matches.isEmpty()) {
                        String command = matches.get(0);
                        setVoiceOverlayText(command);
                        onMetricReceived(new Metric("voice_cmd", "Voice Cmd",
                                command, "", System.currentTimeMillis() / 1000));
                        if (!handleVoiceCommand(command)) {
                            passToAssistant(command);
                        }
                    } else {
                        setVoiceOverlayText("No speech detected");
                    }
                    handler.postDelayed(() -> hideVoiceOverlay(), 2000);
                }
                @Override public void onPartialResults(Bundle partial) {
                    java.util.ArrayList<String> matches = partial.getStringArrayList(
                            android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                    if (matches != null && !matches.isEmpty()) {
                        setVoiceOverlayText(matches.get(0) + "...");
                    }
                }
                @Override public void onEvent(int eventType, Bundle params) {}
            });

            Intent intent = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            speechRecognizer.startListening(intent);
        } else {
            Toast.makeText(this, "Speech recognition not available", Toast.LENGTH_SHORT).show();
        }
    }

    private void showVoiceOverlay() {
        if (voiceOverlay != null) return;
        float dp = getResources().getDisplayMetrics().density;

        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setGravity(Gravity.CENTER);
        overlay.setBackgroundColor(0xCC000000);
        overlay.setClickable(true);

        ImageView mic = new ImageView(this);
        mic.setImageResource(android.R.drawable.ic_btn_speak_now);
        mic.setColorFilter(Color.WHITE);
        int iconSize = (int) (64 * dp);
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(iconSize, iconSize);
        mic.setLayoutParams(micLp);
        overlay.addView(mic);

        TextView label = new TextView(this);
        label.setTextColor(Color.WHITE);
        label.setTextSize(20);
        label.setGravity(Gravity.CENTER);
        label.setText("Listening...");
        label.setTag("voice_label");
        label.setMaxLines(3);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = (int) (16 * dp);
        int hPad = (int) (24 * dp);
        label.setPadding(hPad, 0, hPad, 0);
        label.setLayoutParams(labelLp);
        overlay.addView(label);

        overlay.setOnClickListener(v -> {
            if (speechRecognizer != null) {
                speechRecognizer.stopListening();
                speechRecognizer.destroy();
                speechRecognizer = null;
            }
            hideVoiceOverlay();
        });

        FrameLayout root = findViewById(R.id.rootLayout);
        root.addView(overlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        voiceOverlay = overlay;

        overlay.setAlpha(0f);
        overlay.animate().alpha(1f).setDuration(200).start();
    }

    private void setVoiceOverlayText(String text) {
        if (voiceOverlay == null) return;
        TextView label = voiceOverlay.findViewWithTag("voice_label");
        if (label != null) label.setText(text);
    }

    private void hideVoiceOverlay() {
        if (voiceOverlay == null) return;
        View overlay = voiceOverlay;
        voiceOverlay = null;
        overlay.animate().alpha(0f).setDuration(200).withEndAction(() -> {
            ((FrameLayout) findViewById(R.id.rootLayout)).removeView(overlay);
        }).start();
        if (speechRecognizer != null) {
            speechRecognizer.destroy();
            speechRecognizer = null;
        }
    }

    private boolean handleVoiceCommand(String command) {
        EventLog.log("VOICE", command);
        String lower = command.toLowerCase(Locale.US).trim();

        // "open X" / "launch X" / "start X"
        String appName = null;
        for (String prefix : new String[]{"open ", "launch ", "start ", "run "}) {
            if (lower.startsWith(prefix)) {
                appName = lower.substring(prefix.length()).trim();
                break;
            }
        }
        if (appName == null) return false;

        // Search installed apps by label
        android.content.pm.PackageManager pm = getPackageManager();
        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        java.util.List<android.content.pm.ResolveInfo> apps =
                pm.queryIntentActivities(mainIntent, 0);

        android.content.pm.ResolveInfo bestMatch = null;
        int bestScore = Integer.MAX_VALUE;

        for (android.content.pm.ResolveInfo ri : apps) {
            String label = ri.loadLabel(pm).toString().toLowerCase(Locale.US);
            if (label.equals(appName)) {
                bestMatch = ri;
                break;
            }
            if (label.contains(appName) || appName.contains(label)) {
                int score = Math.abs(label.length() - appName.length());
                if (score < bestScore) {
                    bestScore = score;
                    bestMatch = ri;
                }
            }
        }

        if (bestMatch != null) {
            String pkg = bestMatch.activityInfo.packageName;
            setVoiceOverlayText("Opening " + bestMatch.loadLabel(pm) + "...");
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch != null) {
                android.graphics.drawable.Drawable icon = null;
                try { icon = pm.getApplicationIcon(pkg); } catch (Exception ignored) {}
                showAppSplash(icon);
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
                return true;
            }
        }
        return false;
    }

    private void passToAssistant(String command) {
        setVoiceOverlayText("Asking assistant...");
        handler.postDelayed(() -> {
            hideVoiceOverlay();
            try {
                Intent assist = new Intent(Intent.ACTION_WEB_SEARCH);
                assist.putExtra("query", command);
                assist.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(assist);
            } catch (Exception e) {
                try {
                    Intent fallback = new Intent(Intent.ACTION_ASSIST);
                    fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(fallback);
                } catch (Exception ignored) {
                    Toast.makeText(this, "No assistant available", Toast.LENGTH_SHORT).show();
                }
            }
        }, 1000);
    }

    // -------------------------------------------------------------------------
    // App launch splash
    // -------------------------------------------------------------------------

    private View appSplash;

    public void showAppSplash(android.graphics.drawable.Drawable icon) {
        hideAppSplash();
        float dp = getResources().getDisplayMetrics().density;

        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xFF000000);

        if (icon != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(icon);
            int size = (int) (96 * dp);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
            lp.gravity = Gravity.CENTER;
            iv.setLayoutParams(lp);
            overlay.addView(iv);
        }

        FrameLayout root = findViewById(R.id.rootLayout);
        root.addView(overlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        appSplash = overlay;

        overlay.setAlpha(0f);
        overlay.animate().alpha(1f).setDuration(150).start();
    }

    private void hideAppSplash() {
        if (appSplash == null) return;
        View splash = appSplash;
        appSplash = null;
        splash.animate().alpha(0f).setDuration(300).withEndAction(() ->
                ((FrameLayout) findViewById(R.id.rootLayout)).removeView(splash)).start();
    }

    // -------------------------------------------------------------------------
    // Metric server & views
    // -------------------------------------------------------------------------

    private void startMetricServer() {
        metricServer = new MetricServer(METRIC_SERVER_PORT);
        metricServer.setOnMetricReceivedListener(metric ->
                handler.post(() -> onMetricReceived(metric)));
        pl.net.xtech.launcher.metric.MetricsActivity.setMetricsSource(
                metricServer.getMetrics());
        try {
            metricServer.start();
            registerMdnsService();
        } catch (IOException e) {
            android.util.Log.e("Launcher", "Metric server failed to start", e);
        }
    }

    private void registerMdnsService() {
        android.net.nsd.NsdServiceInfo serviceInfo = new android.net.nsd.NsdServiceInfo();
        serviceInfo.setServiceName("RVDash-Metrics");
        serviceInfo.setServiceType("_http._tcp.");
        serviceInfo.setPort(METRIC_SERVER_PORT);

        nsdManager = (android.net.nsd.NsdManager) getSystemService(NSD_SERVICE);
        nsdRegistrationListener = new android.net.nsd.NsdManager.RegistrationListener() {
            @Override public void onRegistrationFailed(android.net.nsd.NsdServiceInfo si, int code) {
                android.util.Log.e("Launcher", "mDNS registration failed: " + code);
            }
            @Override public void onUnregistrationFailed(android.net.nsd.NsdServiceInfo si, int code) {}
            @Override public void onServiceRegistered(android.net.nsd.NsdServiceInfo si) {
                android.util.Log.i("Launcher", "mDNS registered: " + si.getServiceName());
            }
            @Override public void onServiceUnregistered(android.net.nsd.NsdServiceInfo si) {}
        };
        nsdManager.registerService(serviceInfo, android.net.nsd.NsdManager.PROTOCOL_DNS_SD,
                nsdRegistrationListener);
    }

    private void onMetricReceived(Metric metric) {
        if (!"sys_uptime".equals(metric.id)) {
            EventLog.log("METRIC", metric.id + "=" + metric.value + " " + metric.unit);
        }
        if (metricServer != null) {
            metricServer.getMetrics().put(metric.id, metric);
        }
        // Update existing on-screen metric views only
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                MetricView mv = findMetricView((WidgetFrame) child);
                if (mv != null && metric.id.equals(mv.getMetricId())) {
                    mv.updateValue(metric.value, metric.unit);
                    return;
                }
            }
        }
    }

    private void showAddMetricMenu() {
        if (metricServer == null) return;
        java.util.Map<String, Metric> available = metricServer.getMetrics();
        if (available.isEmpty()) {
            Toast.makeText(this, R.string.no_metrics_available, Toast.LENGTH_SHORT).show();
            return;
        }
        java.util.List<String> ids = new java.util.ArrayList<>();
        java.util.List<CharSequence> names = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, Metric> entry : available.entrySet()) {
            if (hasMetricView(entry.getKey())) continue;
            ids.add(entry.getKey());
            names.add(entry.getValue().name + " (" + entry.getKey() + ")");
        }
        if (ids.isEmpty()) {
            Toast.makeText(this, R.string.no_metrics_available, Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence[] namesArr = names.toArray(new CharSequence[0]);
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.menu_add_metric)
                .setItems(namesArr, (dialog, which) -> {
                    Metric m = available.get(ids.get(which));
                    if (m != null) addMetricView(m);
                })
                .show();
    }

    private boolean hasMetricView(String metricId) {
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                MetricView mv = findMetricView((WidgetFrame) child);
                if (mv != null && metricId.equals(mv.getMetricId())) return true;
            }
        }
        return false;
    }

    private MetricView findMetricView(WidgetFrame frame) {
        return findChildOfType(frame, MetricView.class);
    }

    @SuppressWarnings("unchecked")
    private <T> T findChildOfType(WidgetFrame frame, Class<T> type) {
        for (int i = 0; i < frame.getChildCount(); i++) {
            View child = frame.getChildAt(i);
            if (type.isInstance(child)) return (T) child;
        }
        return null;
    }

    private void addMetricView(Metric metric) {
        if (hasMetricView(metric.id)) return;
        boolean metricBg = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_METRIC_BACKGROUND, true);
        MetricView mv = new MetricView(this, metric.id, metric.name, metric.value, metric.unit, metricBg);
        float density = getResources().getDisplayMetrics().density;
        float btnSizeDp = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getFloat(KEY_BUTTON_SIZE, 72f);
        int size = (int) (btnSizeDp * density);

        WidgetFrame frame = wrapMetricInFrame(mv);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        frame.setLayoutParams(lp);
        widgetContainer.addView(frame);
        saveMetrics();
    }

    private void addMetricViewAt(String id, String name, String value, String unit,
                                 int x, int y, int w, int h) {
        if (hasMetricView(id)) return;
        boolean metricBg = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_METRIC_BACKGROUND, true);
        MetricView mv = new MetricView(this, id, name, value, unit, metricBg);

        WidgetFrame frame = wrapMetricInFrame(mv);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        frame.setLayoutParams(lp);
        frame.setX(x);
        frame.setY(y);
        widgetContainer.addView(frame);
    }

    private WidgetFrame wrapMetricInFrame(MetricView mv) {
        WidgetFrame frame = new WidgetFrame(this);
        frame.setLocked(editLocked);
        frame.addView(mv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        frame.setOnWidgetActionListener(new WidgetFrame.OnWidgetActionListener() {
            @Override
            public void onLongPress(WidgetFrame f) {}
            @Override
            public void onDragEnd(WidgetFrame f) {
                resolveOverlap(f);
                saveMetrics();
            }
            @Override
            public void onRemove(WidgetFrame f) {
                f.post(() -> {
                    widgetContainer.removeView(f);
                    saveMetrics();
                });
            }
            @Override
            public void onResizeEnd(WidgetFrame f) {
                resolveOverlap(f);
                saveMetrics();
            }
        });
        return frame;
    }

    private void saveMetrics() {
        JSONArray arr = new JSONArray();
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                WidgetFrame wf = (WidgetFrame) child;
                MetricView mv = findChildOfType(wf, MetricView.class);
                if (mv != null) {
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) wf.getLayoutParams();
                    try {
                        JSONObject obj = new JSONObject();
                        obj.put("id", mv.getMetricId());
                        obj.put("name", mv.getName());
                        obj.put("value", mv.getCurrentValue());
                        obj.put("unit", mv.getCurrentUnit());
                        obj.put("x", (int) wf.getX());
                        obj.put("y", (int) wf.getY());
                        obj.put("w", lp.width);
                        obj.put("h", lp.height);
                        arr.put(obj);
                    } catch (JSONException ignored) {
                    }
                }
            }
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString(KEY_METRICS, arr.toString())
                .apply();
    }

    private void restoreMetrics() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String json = prefs.getString(KEY_METRICS, null);
        if (json == null) return;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                addMetricViewAt(
                        obj.getString("id"),
                        obj.optString("name", ""),
                        obj.optString("value", ""),
                        obj.optString("unit", ""),
                        obj.getInt("x"), obj.getInt("y"),
                        obj.getInt("w"), obj.getInt("h"));
            }
        } catch (JSONException ignored) {
        }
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

        float density = getResources().getDisplayMetrics().density;
        int widthPx = (info.minWidth > 0)
                ? Math.round(info.minWidth * density)
                : Math.round(200 * density);
        int heightPx = (info.minHeight > 0)
                ? Math.round(info.minHeight * density)
                : Math.round(100 * density);

        WidgetFrame frame = wrapInFrame(hostView, appWidgetId);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(widthPx, heightPx);
        frame.setLayoutParams(lp);
        widgetContainer.addView(frame);
        saveWidgetLayouts();
    }

    private void addWidgetAt(int appWidgetId, int x, int y, int w, int h) {
        AppWidgetProviderInfo info = appWidgetManager.getAppWidgetInfo(appWidgetId);
        if (info == null) return;

        AppWidgetHostView hostView = appWidgetHost.createView(this, appWidgetId, info);
        hostView.setAppWidget(appWidgetId, info);

        WidgetFrame frame = wrapInFrame(hostView, appWidgetId);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        lp.leftMargin = x;
        lp.topMargin = y;
        frame.setLayoutParams(lp);
        widgetContainer.addView(frame);
    }

    private WidgetFrame wrapInFrame(AppWidgetHostView hostView, int appWidgetId) {
        WidgetFrame frame = new WidgetFrame(this);
        frame.setLocked(editLocked);
        frame.addView(hostView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        frame.setOnWidgetActionListener(new WidgetFrame.OnWidgetActionListener() {
            @Override
            public void onLongPress(WidgetFrame f) {}
            @Override
            public void onDragEnd(WidgetFrame f) {
                resolveOverlap(f);
                saveWidgetLayouts();
            }
            @Override
            public void onRemove(WidgetFrame f) {
                f.post(() -> {
                    widgetContainer.removeView(f);
                    appWidgetHost.deleteAppWidgetId(appWidgetId);
                    saveWidgetLayouts();
                });
            }
            @Override
            public void onResizeEnd(WidgetFrame f) {
                resolveOverlap(f);
                saveWidgetLayouts();
            }
        });
        return frame;
    }

    private void saveWidgetLayouts() {
        JSONArray arr = new JSONArray();
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                WidgetFrame wf = (WidgetFrame) child;
                AppWidgetHostView hostView = findChildOfType(wf, AppWidgetHostView.class);
                if (hostView != null) {
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) wf.getLayoutParams();
                    try {
                        JSONObject obj = new JSONObject();
                        obj.put("id", hostView.getAppWidgetId());
                        obj.put("x", (int) wf.getX());
                        obj.put("y", (int) wf.getY());
                        obj.put("w", lp.width);
                        obj.put("h", lp.height);
                        arr.put(obj);
                    } catch (JSONException ignored) {
                    }
                }
            }
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString(KEY_WIDGET_LAYOUTS, arr.toString())
                .apply();
    }

    private void restoreWidgets() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String json = prefs.getString(KEY_WIDGET_LAYOUTS, null);
        if (json != null) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.getJSONObject(i);
                    int id = obj.getInt("id");
                    int x = obj.getInt("x");
                    int y = obj.getInt("y");
                    int w = obj.getInt("w");
                    int h = obj.getInt("h");
                    addWidgetAt(id, x, y, w, h);
                }
                return;
            } catch (JSONException ignored) {
            }
        }
        // Fallback to legacy format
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
