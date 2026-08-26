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
import pl.net.xtech.launcher.metric.InputDiagnostics;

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
    private static final String KEY_BUTTON_LABEL = "button_label";
    private static final String KEY_MOUSE_SENSITIVITY = "mouse_sensitivity";
    private static final String KEY_SYNC_WALLPAPER = "sync_system_wallpaper";
    private static final String KEY_START_COUNT = "start_count";
    private static final String KEY_LAST_START_UPTIME = "last_start_uptime";

    // Snapshot of what was on screen when the app last went away, so it can come back
    // looking the same instead of rebuilding from defaults and then catching up.
    private static final String KEY_SNAP_BUTTONS_VISIBLE = "snap_buttons_visible";
    private static final String KEY_SNAP_METRICS_VISIBLE = "snap_metrics_visible";
    private static final String KEY_SNAP_MEDIA_TITLE = "snap_media_title";
    private static final String KEY_SNAP_MEDIA_ARTIST = "snap_media_artist";
    private static final String KEY_SNAP_MEDIA_POSITION = "snap_media_position";
    private static final String KEY_SNAP_MEDIA_DURATION = "snap_media_duration";
    private static final String KEY_SNAP_MEDIA_PLAYING = "snap_media_playing";
    private static final String MEDIA_ART_CACHE = "media_art.png";

    /**
     * Current visibility of the two hideable groups. Kept as fields rather than read back off
     * the children at save time, because a group mid-fade is neither visible nor hidden and
     * the snapshot needs the intent, not the frame it happened to be on.
     */
    private boolean buttonsVisible = true;
    private boolean metricsVisible = true;

    /**
     * Set once a live media session has supplied artwork. The cached art loads off the disk
     * asynchronously and must not paint over the real thing if the session wins the race.
     */
    private boolean liveMediaArtApplied = false;

    /** Metadata the cached artwork belongs to, so it is only rewritten when the track does. */
    private String cachedArtKey = null;
    private static final int METRIC_SERVER_PORT = 8087;
    /** Alpha for the stand-in app icon shown when there is no album art (0-255). */
    private static final int MEDIA_ART_PLACEHOLDER_ALPHA = 90;

    /**
     * Counts activity instances within one process. EventLog's backing list is static,
     * so it is wiped when the process dies -- which means several onCreate entries in a
     * single log are always separate instances sharing a pid, and the pid alone cannot
     * tell them apart. Format is pid.instance, e.g. app=4821.2.
     */
    private static final java.util.concurrent.atomic.AtomicInteger INSTANCE_SEQ =
            new java.util.concurrent.atomic.AtomicInteger();
    private final String appId = android.os.Process.myPid()
            + "." + INSTANCE_SEQ.incrementAndGet();

    private void logLifecycle(String message) {
        EventLog.log("LIFECYCLE", "app=" + appId + " " + message);
    }

    /**
     * Set when onCreate bailed out because this instance was not its task's root. Everything
     * onDestroy releases is created after that check, so it has nothing to undo.
     */
    private boolean finishedAsDuplicate = false;

    /**
     * Logs which tasks this app currently owns. A launcher that is behaving holds exactly one,
     * and its id stays the same across a home press; a fresh id on every press is the system
     * building a new task instead of reusing the live instance.
     */
    private void logTaskState() {
        android.app.ActivityManager am =
                (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am == null) return;
        try {
            java.util.List<android.app.ActivityManager.AppTask> tasks = am.getAppTasks();
            StringBuilder sb = new StringBuilder("app tasks: " + tasks.size());
            for (android.app.ActivityManager.AppTask task : tasks) {
                android.app.ActivityManager.RecentTaskInfo info = task.getTaskInfo();
                if (info == null) continue;
                // RecentTaskInfo.id is declared on the class itself and reads on any level.
                // taskId, baseIntent and the rest are inherited from TaskInfo, which the
                // platform has only from API 29, so they stay behind the gate below.
                sb.append(" [id=").append(info.id);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    sb.append(Api29.describe(info));
                }
                sb.append(']');
            }
            logLifecycle(sb.toString());
        } catch (RuntimeException e) {
            logLifecycle("app tasks unavailable: " + e);
        }
    }

    /** Isolates every reference to TaskInfo, a class that does not exist before API 29. */
    private static final class Api29 {
        static String describe(android.app.ActivityManager.RecentTaskInfo info) {
            StringBuilder sb = new StringBuilder();
            sb.append(" taskId=").append(info.taskId)
                    .append(" activities=").append(info.numActivities);
            if (info.topActivity != null) {
                sb.append(" top=").append(info.topActivity.getShortClassName());
            }
            if (info.baseIntent != null && info.baseIntent.getComponent() != null) {
                sb.append(" base=").append(info.baseIntent.getComponent().getShortClassName());
            }
            return sb.toString();
        }
    }

    /**
     * Whether the home screen is the resumed activity. Read by VoiceKeyService, which runs
     * in this process and needs it to decide whether a BACK or HOME key still has anywhere
     * to go before it swallows one.
     */
    private static volatile boolean foreground;

    public static boolean isForeground() {
        return foreground;
    }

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

    // Floating action stack, bottom-right: lock button, then "+" above it, then the
    // expanded add-actions above that. Shared so the three stay vertically aligned.
    private static final int FAB_SIZE_DP = 60;
    private static final int FAB_MINI_SIZE_DP = 48;
    private static final int FAB_MARGIN_DP = 16;
    private static final int FAB_GAP_DP = 12;
    // Stack order, bottom to top. The "+" is topmost so its expanded menu, which
    // opens directly above it, does not cover the other buttons.
    private static final int FAB_SLOT_LOCK = 0;
    private static final int FAB_SLOT_SETTINGS = 1;
    private static final int FAB_SLOT_ADD = 2;
    private ImageButton settingsButton;
    private ImageButton addButton;
    private LinearLayout addMenu;
    private boolean addMenuOpen = false;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private boolean flingHandled = false;

    private View focusedWidget = null;
    private View focusHighlight = null;
    private static final long FOCUS_AUTO_HIDE_MS = 5000;
    /**
     * How long the highlight stays on a media transport button.
     *
     * Longer than the general case because the media controls are the one group that gets used
     * as a group: skip, then skip again, then pause. Five seconds meant the highlight lapsed
     * between presses and the next direction key was spent bringing it back rather than moving
     * it, so a two-button journey took three presses.
     */
    private static final long FOCUS_AUTO_HIDE_MEDIA_MS = 20000;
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
    /** Package of the session already reported to EventLog, to suppress duplicates. */
    private String loggedMediaPackage;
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

    /**
     * The registered predictive back callback, held as Object so no field on this class names
     * an API 33 type: a field signature is resolved when the class loads, which would fail
     * outright on an older platform rather than at the guarded call site.
     */
    private Object backInvokedCallback;

    /**
     * Claims back on the predictive route at overlay priority, above the default callback the
     * Activity installs for itself. Whether the physical button arrives here at all is the
     * open question: if it does, this records it and stops it; if it does not, the button is
     * not producing a back gesture in any form this app can observe.
     */
    private void registerBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        backInvokedCallback = Api33.register(this);
        logLifecycle("back callback registered at overlay priority");
    }

    private void unregisterBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        if (backInvokedCallback == null) return;
        Api33.unregister(this, backInvokedCallback);
        backInvokedCallback = null;
    }

    /** Isolates the API 33 back dispatcher types from the rest of the class. */
    private static final class Api33 {
        static Object register(HomeActivity activity) {
            android.window.OnBackInvokedCallback callback =
                    () -> activity.onBackGesture("onBackInvoked");
            activity.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback);
            return callback;
        }

        static void unregister(HomeActivity activity, Object callback) {
            activity.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                    (android.window.OnBackInvokedCallback) callback);
        }
    }

    @Override
    public void onBackPressed() {
        // A launcher has nowhere to go back to, and moveTaskToBack() is not a safe no-op
        // here: it pushes the home task behind whatever task is next, and the system's
        // immediate re-launch of home reads on screen as a restart. Swallow the press --
        // deliberately without calling super, which would finish the activity.
        //
        // Both back routes land in onBackGesture. Which one fires depends on
        // enableOnBackInvokedCallback in the manifest and they are mutually exclusive, so
        // sharing the handler is what keeps the two from drifting apart.
        onBackGesture("onBackPressed");
    }

    /**
     * What back does now that it no longer leaves the launcher: it puts away whatever the
     * screen is showing.
     *
     * Only the groups whose autohide is switched on are touched. With autohide off, visible is
     * the resting state the user chose, and back is not a request to change that -- it stays a
     * swallowed no-op, as it was before. With autohide on, visible is a temporary reveal on a
     * countdown, so back means dismiss it now rather than waiting out the ten seconds.
     *
     * Hide only, never a toggle. Back is pressed to get rid of something; making it also
     * summon the buttons would mean the same gesture did opposite things depending on state
     * the user cannot see the timer for.
     */
    private void onBackGesture(String route) {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean hidButtons = false;
        boolean hidMetrics = false;
        if (buttonsVisible && prefs.getBoolean(KEY_AUTOHIDE_BUTTONS, false)) {
            setButtonsVisible(false);
            hidButtons = true;
        }
        if (metricsVisible && prefs.getBoolean(KEY_AUTOHIDE_METRICS, false)) {
            setMetricsVisible(false);
            hidMetrics = true;
        }
        logLifecycle(route + " swallowed, hid buttons=" + hidButtons
                + " metrics=" + hidMetrics);
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        long ts = System.currentTimeMillis() / 1000;
        int code = event.getKeyCode();
        if (code == android.view.KeyEvent.KEYCODE_BACK
                || code == android.view.KeyEvent.KEYCODE_HOME) {
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                logKey("down", event);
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
            logKey("down", event);
            // The metric is set before handleDpadKey's early return so that a dpad press
            // shows up in Last Key like every other key, rather than only in the log.
            onMetricReceived(new Metric("last_key", "Last Key",
                    String.valueOf(code), "down", ts));
            if (handleDpadKey(code)) return true;
        } else if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
            logKey("up", event);
            onMetricReceived(new Metric("last_key", "Last Key",
                    String.valueOf(code), "up", ts));
            // The release has to be swallowed too, and not doing so is why centre appeared to
            // always pick the media artwork. Only the press was consumed above; the release
            // went on to super.dispatchKeyEvent and reached the platform's own focus model,
            // which this screen never uses and which therefore had nothing focused. A dpad key
            // arriving there makes the platform assign focus to the first focusable view and
            // deliver the activation to it, and that view is the artwork. The widget under the
            // highlight had already been clicked correctly by the press: the artwork was a
            // second, unrelated activation landing milliseconds later, which is why it looked
            // like centre ignored the selection.
            if (isNavigationKey(code)) return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** The keys handleDpadKey claims, so press and release are consumed as a pair. */
    private static boolean isNavigationKey(int code) {
        switch (code) {
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT:
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT:
            case android.view.KeyEvent.KEYCODE_DPAD_UP:
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN:
            case android.view.KeyEvent.KEYCODE_DPAD_CENTER:
            case android.view.KeyEvent.KEYCODE_ENTER:
                return true;
            default:
                return false;
        }
    }

    private void logKey(String action, android.view.KeyEvent event) {
        int code = event.getKeyCode();
        EventLog.log("KEY", action + " " + code
                + " " + android.view.KeyEvent.keyCodeToString(code)
                + " dev=" + InputDiagnostics.deviceLabel(event.getDeviceId())
                + " src=" + InputDiagnostics.describeSources(event.getSource())
                + " scan=" + event.getScanCode()
                + " focus=" + viewName(getCurrentFocus()));
    }

    /**
     * Generic motion events are where a dpad or rotary that is wired to an axis instead of a
     * keycode shows up. Nothing here consumes them -- the point is only to make them visible,
     * since a control that produces no key event produces no evidence at all otherwise.
     */
    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent event) {
        logMotion("motion", event);
        if (handleMouseAsDpad(event)) return true;
        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchTrackballEvent(android.view.MotionEvent event) {
        logMotion("trackball", event);
        return super.dispatchTrackballEvent(event);
    }

    private String lastMotionLine;

    private void logMotion(String label, android.view.MotionEvent event) {
        String line = InputDiagnostics.describeMotion(label, event);
        // A hat or joystick reports its full axis set continuously, so an unchanged line is
        // the control sitting still and would bury everything else in the log.
        if (line.equals(lastMotionLine)) return;
        lastMotionLine = line;
        EventLog.log("INPUT", line);
    }

    private android.hardware.input.InputManager inputManager;

    private final android.hardware.input.InputManager.InputDeviceListener inputDeviceListener =
            new android.hardware.input.InputManager.InputDeviceListener() {
                @Override
                public void onInputDeviceAdded(int deviceId) {
                    EventLog.log("INPUT", "device added id=" + deviceId);
                    InputDiagnostics.dumpDevices();
                }

                @Override
                public void onInputDeviceRemoved(int deviceId) {
                    EventLog.log("INPUT", "device removed id=" + deviceId);
                }

                @Override
                public void onInputDeviceChanged(int deviceId) {
                    EventLog.log("INPUT", "device changed id=" + deviceId);
                    InputDiagnostics.dumpDevices();
                }
            };

    /**
     * Reports whether the key filtering service is actually running.
     *
     * Nothing here can start it: an accessibility service is bound by the system only once the
     * user enables it, and ENABLED_ACCESSIBILITY_SERVICES is a Settings.Secure key no ordinary
     * app can write. What this can do is state the answer plainly, so a missing service is a
     * line in the log rather than something inferred from the absence of key events.
     */
    private void checkVoiceKeyService() {
        String target = getPackageName() + "/"
                + pl.net.xtech.launcher.service.VoiceKeyService.class.getName();
        String enabled = android.provider.Settings.Secure.getString(getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean listed = false;
        if (enabled != null) {
            for (String entry : enabled.split(":")) {
                if (entry.equalsIgnoreCase(target)) {
                    listed = true;
                    break;
                }
            }
        }
        boolean running = pl.net.xtech.launcher.service.VoiceKeyService.isRunning();
        android.view.accessibility.AccessibilityManager am =
                (android.view.accessibility.AccessibilityManager)
                        getSystemService(ACCESSIBILITY_SERVICE);
        logLifecycle("voice key service enabled=" + listed + " running=" + running
                + " accessibilityOn=" + (am != null && am.isEnabled()));
        if (!listed) {
            // Worth spelling out: on Android 13 and up a sideloaded app is blocked from being
            // enabled here at all until restricted settings are allowed for it, so the toggle
            // being greyed out is the expected symptom rather than a fault.
            logLifecycle("voice key service NOT enabled, physical keys the platform"
                    + " intercepts will not reach this app");
        }
    }

    /**
     * A control wired through the vehicle bus can appear only once that bus is awake, well
     * after onCreate dumped the device list, and it may disappear again with the ignition.
     */
    private void registerInputDeviceListener() {
        inputManager = (android.hardware.input.InputManager) getSystemService(INPUT_SERVICE);
        if (inputManager != null) {
            inputManager.registerInputDeviceListener(inputDeviceListener, handler);
        }
    }

    /** Names the set bits of an ActivityInfo.CONFIG_* mask, as used by configChanges. */
    private static String configFlagsToString(int flags) {
        if (flags == 0) return "none";
        StringBuilder sb = new StringBuilder();
        int[] masks = {
                android.content.pm.ActivityInfo.CONFIG_MCC,
                android.content.pm.ActivityInfo.CONFIG_MNC,
                android.content.pm.ActivityInfo.CONFIG_LOCALE,
                android.content.pm.ActivityInfo.CONFIG_TOUCHSCREEN,
                android.content.pm.ActivityInfo.CONFIG_KEYBOARD,
                android.content.pm.ActivityInfo.CONFIG_KEYBOARD_HIDDEN,
                android.content.pm.ActivityInfo.CONFIG_NAVIGATION,
                android.content.pm.ActivityInfo.CONFIG_ORIENTATION,
                android.content.pm.ActivityInfo.CONFIG_SCREEN_LAYOUT,
                android.content.pm.ActivityInfo.CONFIG_UI_MODE,
                android.content.pm.ActivityInfo.CONFIG_SCREEN_SIZE,
                android.content.pm.ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE,
                android.content.pm.ActivityInfo.CONFIG_DENSITY,
                android.content.pm.ActivityInfo.CONFIG_LAYOUT_DIRECTION,
                android.content.pm.ActivityInfo.CONFIG_COLOR_MODE,
                android.content.pm.ActivityInfo.CONFIG_GRAMMATICAL_GENDER,
                android.content.pm.ActivityInfo.CONFIG_FONT_SCALE,
                android.content.pm.ActivityInfo.CONFIG_FONT_WEIGHT_ADJUSTMENT,
        };
        String[] names = {
                "mcc", "mnc", "locale", "touchscreen", "keyboard", "keyboardHidden",
                "navigation", "orientation", "screenLayout", "uiMode", "screenSize",
                "smallestScreenSize", "density", "layoutDirection", "colorMode",
                "grammaticalGender", "fontScale", "fontWeightAdjustment",
        };
        int described = 0;
        for (int i = 0; i < masks.length; i++) {
            if ((flags & masks[i]) == 0) continue;
            if (sb.length() > 0) sb.append('+');
            sb.append(names[i]);
            described |= masks[i];
        }
        // Anything left over is a config this list does not name, so print it rather than
        // report "none" for a change that really happened.
        int rest = flags & ~described;
        if (rest != 0) {
            if (sb.length() > 0) sb.append('+');
            sb.append("0x").append(Integer.toHexString(rest));
        }
        return sb.toString();
    }

    /** Class plus resource id name, so a focused view is identifiable in the log. */
    private String viewName(View v) {
        if (v == null) return "none";
        String name = v.getClass().getSimpleName();
        if (v.getId() != View.NO_ID) {
            try {
                name += "/" + getResources().getResourceEntryName(v.getId());
            } catch (android.content.res.Resources.NotFoundException ignored) {
            }
        }
        return name;
    }

    // -------------------------------------------------------------------------
    // Touchpad (mouse source) to dpad conversion
    // -------------------------------------------------------------------------

    /** Accumulated pointer travel needed for one navigation step, at default sensitivity. */
    private static final float MOUSE_STEP_DP = 32f;
    /**
     * Sensitivity scale for the touchpad-to-dpad mapping, 1 (coarsest) to 10 (finest), where
     * the step distance is MOUSE_STEP_DP * DEFAULT / setting. The default is deliberately mid
     * scale and deliberately the divisor as well, so an untouched install computes exactly the
     * 32dp step this had before the setting existed.
     */
    public static final int MOUSE_SENSITIVITY_MIN = 1;
    public static final int MOUSE_SENSITIVITY_MAX = 10;
    public static final int MOUSE_SENSITIVITY_DEFAULT = 5;
    /** Floor on the gap between steps, so one long sweep does not run the focus off the end. */
    private static final long MOUSE_STEP_MIN_INTERVAL_MS = 120;
    /** Idle gap after which the next movement re-anchors instead of continuing to accumulate. */
    private static final long MOUSE_IDLE_RESET_MS = 700;

    private float mouseAnchorX = Float.NaN;
    private float mouseAnchorY = Float.NaN;
    private float mouseTravelX;
    private float mouseTravelY;
    private long lastMouseMoveAt;
    private long lastMouseStepAt;
    /**
     * Cached copy of the sensitivity preference, refreshed by loadPreferences. Initialised to
     * the default so the mapping behaves before the first load rather than dividing by zero.
     */
    private int mouseSensitivity = MOUSE_SENSITIVITY_DEFAULT;

    /**
     * Turns pointer travel from the touchpad into dpad navigation.
     *
     * The pad reports on the mouse source, which arrives as hover movement through
     * dispatchGenericMotionEvent. Finger touches come through dispatchTouchEvent on the
     * touchscreen source of the very same device, so converting here leaves gestures alone.
     *
     * Travel is accumulated rather than acted on per event: a pointer emits a stream of small
     * deltas, and stepping the focus on each one would cross the screen instantly. Whichever
     * axis dominates when the accumulator passes the threshold decides the direction.
     *
     * @return true when the event was consumed as navigation
     */
    private boolean handleMouseAsDpad(MotionEvent event) {
        if ((event.getSource() & android.view.InputDevice.SOURCE_MOUSE)
                != android.view.InputDevice.SOURCE_MOUSE) {
            return false;
        }
        int action = event.getActionMasked();
        if (action != MotionEvent.ACTION_HOVER_MOVE && action != MotionEvent.ACTION_MOVE) {
            // Consumed, not passed on. Everything else this device emits -- button press and
            // release, hover enter and exit, scroll -- would otherwise reach the view under an
            // invisible pointer and press, hover or scroll it. The pad is a navigation device
            // on this screen, so movement is the only thing it is allowed to mean.
            return true;
        }
        long now = android.os.SystemClock.uptimeMillis();

        // Relative axes in preference to the absolute position, which is the fix for swipes
        // dying at the edges. The pointer is clamped to the display, so once it reaches an
        // edge its coordinates stop changing and x - anchor is zero however far the pad is
        // swiped: navigation in that direction stops until the pointer is dragged back. The
        // relative axes report the movement the pad actually made, clamped or not.
        //
        // The real pointer cannot be recentred from here to work around it. There is no public
        // API that moves it -- InputManager has no setter and injecting a motion event needs
        // signature-level INJECT_EVENTS -- so the position is left alone and simply not relied
        // on. Devices that do not populate the axes fall through to the old absolute maths.
        boolean relative = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            float relX = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X);
            float relY = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y);
            relative = relX != 0f || relY != 0f;
            if (relative) {
                if (now - lastMouseMoveAt > MOUSE_IDLE_RESET_MS) {
                    mouseTravelX = 0;
                    mouseTravelY = 0;
                }
                mouseTravelX += relX;
                mouseTravelY += relY;
                // Force a re-anchor if a later event has no relative data, so the absolute
                // path does not resume against a position from before this gesture.
                mouseAnchorX = Float.NaN;
            }
        }

        if (!relative) {
            float x = event.getX();
            float y = event.getY();
            if (Float.isNaN(mouseAnchorX) || now - lastMouseMoveAt > MOUSE_IDLE_RESET_MS) {
                // Re-anchor without stepping: the first sample of a new gesture carries the
                // whole distance from wherever the pointer was left, which is not a
                // deliberate move.
                mouseAnchorX = x;
                mouseAnchorY = y;
                mouseTravelX = 0;
                mouseTravelY = 0;
            }
            mouseTravelX += x - mouseAnchorX;
            mouseTravelY += y - mouseAnchorY;
            mouseAnchorX = x;
            mouseAnchorY = y;
        }
        lastMouseMoveAt = now;

        // Sensitivity scales the travel one step costs, so a higher setting steps sooner.
        // Read from a field rather than from prefs: this runs on every pointer sample.
        float step = MOUSE_STEP_DP * (MOUSE_SENSITIVITY_DEFAULT / (float) mouseSensitivity)
                * getResources().getDisplayMetrics().density;
        if (Math.abs(mouseTravelX) < step && Math.abs(mouseTravelY) < step) return true;
        if (now - lastMouseStepAt < MOUSE_STEP_MIN_INTERVAL_MS) return true;
        lastMouseStepAt = now;

        int keyCode;
        if (Math.abs(mouseTravelX) > Math.abs(mouseTravelY)) {
            keyCode = mouseTravelX > 0
                    ? android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                    : android.view.KeyEvent.KEYCODE_DPAD_LEFT;
        } else {
            keyCode = mouseTravelY > 0
                    ? android.view.KeyEvent.KEYCODE_DPAD_DOWN
                    : android.view.KeyEvent.KEYCODE_DPAD_UP;
        }
        mouseTravelX = 0;
        mouseTravelY = 0;
        // rel= says which path produced the step. It is the one thing worth knowing from a
        // remote log here: if it reads false, this unit does not populate the relative axes
        // and the edge behaviour is the old one.
        EventLog.log("INPUT", "touchpad step "
                + android.view.KeyEvent.keyCodeToString(keyCode)
                + " rel=" + relative + " sens=" + mouseSensitivity
                + " dev=" + InputDiagnostics.deviceLabel(event.getDeviceId()));
        handleDpadKey(keyCode);
        return true;
    }

    /**
     * Hides the pointer over the launcher. The cursor is drawn by the system from the real
     * pointer position, which cannot be moved from here, so the only way to stop it appearing
     * is to give the window an empty icon.
     */
    private void hidePointerIcon() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        View root = findViewById(R.id.rootLayout);
        if (root == null) return;
        applyNullPointerIcon(root);
        // Buttons, metrics and widgets are all added after this runs, and each new view starts
        // with no icon of its own, which is what makes the cursor reappear over it. Watching
        // the container covers everything added later without every call site remembering to.
        if (widgetContainer != null) {
            widgetContainer.setOnHierarchyChangeListener(
                    new android.view.ViewGroup.OnHierarchyChangeListener() {
                        @Override
                        public void onChildViewAdded(View parent, View child) {
                            applyNullPointerIcon(child);
                        }

                        @Override
                        public void onChildViewRemoved(View parent, View child) {
                        }
                    });
        }
    }

    /**
     * Takes the whole window out of the platform's focus model.
     *
     * This screen keeps its own selection -- focusedWidget plus the highlight border -- and the
     * platform's focus was only ever a second, invisible cursor competing with it. That is what
     * put the ring on the media artwork: on a dpad press ViewRootImpl exits touch mode and
     * calls requestFocus on the decor view, which walks the tree and focuses the first thing
     * that will take it. That happens before the activity sees the key, so no amount of
     * consuming the event afterwards prevents it; the fix is to leave nothing for it to find.
     *
     * FOCUS_BLOCK_DESCENDANTS on the root rather than a walk setting each child unfocusable,
     * because it also covers every view added later: widgets, shortcuts, metrics and anything
     * an AppWidgetHostView inflates from RemoteViews. Nothing on this screen needs real focus,
     * since dpad handling is done in dispatchKeyEvent and activation goes through the soft
     * selection. Dialogs and the settings screens are separate windows and are unaffected.
     */
    private void disableSystemFocus() {
        View root = findViewById(R.id.rootLayout);
        if (!(root instanceof android.view.ViewGroup)) return;
        android.view.ViewGroup group = (android.view.ViewGroup) root;
        group.setDescendantFocusability(
                android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        group.setFocusable(false);
        group.setFocusableInTouchMode(false);
        // Anything already holding focus keeps it until told otherwise, and the block only
        // governs future requests.
        group.clearFocus();
        View decor = getWindow() == null ? null : getWindow().getDecorView();
        if (decor != null) decor.clearFocus();
        logLifecycle("system focus disabled on the home hierarchy");
    }

    /**
     * Sets the empty pointer icon on a view and everything beneath it.
     *
     * The whole subtree, not just the root, because of how the icon is resolved: a ViewGroup
     * asks the topmost child under the pointer and returns that child's answer, so a child with
     * no icon set answers null and the window falls back to the default arrow -- the root's
     * empty icon is never consulted. That is exactly why the cursor stayed hidden over empty
     * background but appeared over a button or the media controls.
     */
    private void applyNullPointerIcon(View view) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || view == null) return;
        view.setPointerIcon(android.view.PointerIcon.getSystemIcon(
                this, android.view.PointerIcon.TYPE_NULL));
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                applyNullPointerIcon(group.getChildAt(i));
            }
        }
    }

    /**
     * A touchpad click becomes an activation of the focused widget, the way dpad centre does.
     *
     * Gated on the focus highlight being visible rather than on focusedWidget being set: the
     * highlight auto-hides but the field stays populated, so keying off the field would mean a
     * single navigation step permanently stole every later click. While the highlight is up the
     * user is demonstrably navigating; once it fades, a click is a click again and falls
     * through to normal handling, which matters because the pointer itself is invisible.
     */
    private boolean ignoreMousePointerInput(MotionEvent event) {
        if (event.getPointerCount() < 1
                || event.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE) {
            // A finger or a stylus. Touch is the one pointer on this screen the user can aim,
            // so it goes on to the gesture detector and the views untouched.
            return false;
        }
        // Every action from the pad is dropped, press and release alike, which is what makes
        // this cover the activity and all its children: dispatchTouchEvent is the single door
        // they are all behind. Swallowing only the release would leave whatever sits under the
        // invisible pointer stuck in a pressed state.
        //
        // Logged on the release alone, so one click is one line.
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            EventLog.log("INPUT", "touchpad click ignored dev="
                    + InputDiagnostics.deviceLabel(event.getDeviceId()));
        }
        return true;
    }

    private boolean handleDpadKey(int keyCode) {
        switch (keyCode) {
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT:
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT:
            case android.view.KeyEvent.KEYCODE_DPAD_UP:
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN:
                // if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN && hasHiddenWidgets()) {
                //     setButtonsVisible(true);
                //     setMetricsVisible(true);
                // }
                navigateFocus(keyCode);
                return true;
            case android.view.KeyEvent.KEYCODE_DPAD_CENTER:
            case android.view.KeyEvent.KEYCODE_ENTER:
                activateFocusedWidget();
                // Consumed even with nothing focused. Passing it on would hand the press to
                // the platform's focus model, which this screen does not use -- the direction
                // keys above never reach it, so it would only ever land somewhere arbitrary.
                return true;
        }
        return false;
    }

    /**
     * Clicks whatever the focus highlight is sitting on.
     *
     * The indirection is the fix for centre presses doing nothing on shortcuts. Navigation
     * walks widgetContainer's children, so focusedWidget holds the WidgetFrame, and a frame is
     * only a container: it has no click listener of its own, so performClick() on it returned
     * false and the shortcut never fired. The listeners a frame does own belong to its edit,
     * centre and remove overlay buttons, which is why this resolves the shortcut explicitly
     * rather than hunting for the first clickable descendant -- that search would eventually
     * find "remove" and delete the widget on a centre press.
     *
     * Media transport buttons are held in the focus list directly, not wrapped in a frame, so
     * they already carried their own listener and were the only things centre ever activated.
     */
    private void activateFocusedWidget() {
        if (focusedWidget == null) return;
        View target = focusedWidget;
        if (target instanceof WidgetFrame) {
            ShortcutButton sb = findChildOfType((WidgetFrame) target, ShortcutButton.class);
            if (sb == null) {
                // An app widget frame. Its content handles its own touches through RemoteViews,
                // and there is nothing here safe to synthesise a click on.
                EventLog.log("INPUT", "dpad centre: no shortcut in focused frame, ignored");
                return;
            }
            target = sb;
        }
        EventLog.log("INPUT", "dpad centre activates "
                + target.getClass().getSimpleName());
        target.performClick();
    }

    private boolean hasHiddenWidgets() {
        // A group skipped at startup counts as hidden even though no view exists yet to say
        // so. Without this the dpad-down reveal found nothing to reveal after a restart,
        // because the check was looking for hidden children of a group that had none.
        if (shortcutsPending || metricsPending) return true;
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
        handler.postDelayed(hideFocusRunnable, isMediaControl(focusedWidget)
                ? FOCUS_AUTO_HIDE_MEDIA_MS
                : FOCUS_AUTO_HIDE_MS);
    }

    public boolean onGenericMotionEvent(MotionEvent event) {        
        EventLog.log("INPUT", "generic motion event " + event.getActionMasked()
                + " source=0x" + Integer.toHexString(event.getSource()));
        if (ignoreMousePointerInput(event)) return true;
        return super.onGenericMotionEvent(event);
    }

    /**
     * Whether a view is one of the media transport buttons.
     *
     * Identity against the five fields rather than a type check: they are plain ImageButtons,
     * and so are other things on this screen.
     */
    private boolean isMediaControl(View v) {
        if (v == null) return false;
        return v == btnRewind || v == btnPrev || v == btnPlayPause
                || v == btnNext || v == btnFastForward;
    }

    /**
     * Per-phase startup timings, gathered into one log line. Guessing which part of onCreate
     * costs what is how the wrong thing gets optimised, so the next log says instead.
     */
    private final StringBuilder startupTrace = new StringBuilder();
    private long startupBegan;
    private long startupMark;

    private void mark(String phase) {
        long now = android.os.SystemClock.uptimeMillis();
        startupTrace.append(' ').append(phase).append('=').append(now - startupMark);
        startupMark = now;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        startupBegan = android.os.SystemClock.uptimeMillis();
        startupMark = startupBegan;
        // The theme drops the window animation, but a caller can still supply one with
        // ActivityOptions; this refuses it for the launch that is arriving now.
        overridePendingTransition(0, 0);
        EventLog.loadConfig(this);
        Intent ci = getIntent();
        logLifecycle("onCreate fresh=" + (savedInstanceState == null)
                + " action=" + (ci != null ? ci.getAction() : "null")
                + " flags=0x" + (ci != null ? Integer.toHexString(ci.getFlags()) : "0")
                + " task=" + getTaskId()
                + " taskRoot=" + isTaskRoot());
        if (!isTaskRoot()) {
            // The home screen only ever runs as the root of its own task. Anything else means
            // this instance was launched on top of another activity's stack, where a back or
            // home press would drop through to whatever is underneath it. There is a root
            // below by definition, so finishing here cannot leave a blank screen.
            //
            // Nothing below this point has run, so onDestroy must not tear any of it down.
            finishedAsDuplicate = true;
            logLifecycle("not task root, finishing duplicate instance");
            finish();
            return;
        }
        setContentView(R.layout.activity_home);
        registerBackCallback();

        handler = new Handler(Looper.getMainLooper());
        appWidgetManager = AppWidgetManager.getInstance(this);
        appWidgetHost = new AppWidgetHost(this, APPWIDGET_HOST_ID);

        backgroundImageView = findViewById(R.id.backgroundImageView);
        widgetContainer = findViewById(R.id.widgetContainer);
        // After widgetContainer is resolved, not before: this installs a listener on it to
        // catch views added later, and the container was still null where this used to sit.
        hidePointerIcon();
        disableSystemFocus();

        createClockAndDateFrames();
        mark("clock");
        createMediaFrame();
        setupMediaControls();
        mark("media");
        setupGestureDetector();
        setupLongPressMenu();
        mark("input");
        // Read before the two groups are built, because it decides whether they are built at
        // all, and before the first frame so the screen comes back as it was left rather than
        // appearing in its default state and correcting itself a moment later.
        restoreSessionSnapshot();
        loadPreferences();
        mark("prefs");
        restoreWidgets();
        mark("widgets");
        // A group that starts hidden is not inflated now. Building a screenful of shortcut
        // buttons cost more than everything else in startup put together, and paying that to
        // draw nothing is waste; inflatePendingGroups does it when the group is revealed.
        if (buttonsVisible) {
            restoreShortcuts();
        } else {
            shortcutsPending = true;
        }
        mark("shortcuts");
        if (metricsVisible) {
            restoreMetrics();
        } else {
            metricsPending = true;
        }
        mark("metrics");
        applyVisibilityImmediately(buttonsVisible, metricsVisible);
        mark("restore");
        // Constructed, not bound: the seeds below publish into its metric map, but nothing
        // has to be listening on the socket for the first frame. The bind is deferred.
        createMetricServer();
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
            // One lookup, not one per field: getPackageInfo is a binder round trip.
            android.content.pm.PackageInfo pi =
                    getPackageManager().getPackageInfo(getPackageName(), 0);
            onMetricReceived(new Metric("app_version", "App Version",
                    pi.versionName + " (" + pi.versionCode + ")", "", ts));
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        mark("seed");
        hideSystemBars();

        android.content.IntentFilter screenFilter = new android.content.IntentFilter();
        screenFilter.addAction(Intent.ACTION_SCREEN_OFF);
        screenFilter.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screenReceiver, screenFilter);

        handleVoiceAssistIntent(getIntent());
        logIntent("onCreate", getIntent());
        mark("wireup");

        // A Runnable posted to the decor view here runs after the first traversal, so the
        // work below lands once something is on screen rather than in front of it.
        getWindow().getDecorView().post(this::deferredStartup);
        preloadViews();
        logLifecycle("startup " + (android.os.SystemClock.uptimeMillis() - startupBegan)
                + "ms:" + startupTrace);
    }

    /**
     * Startup work that nothing on the first frame depends on: sockets, sensors, permission
     * prompts, the wallpaper sync and the diagnostic dumps. None of it draws anything, and
     * all of it was previously between onCreate and the first pixel.
     */
    private void deferredStartup() {
        if (finishedAsDuplicate || isFinishing() || isDestroyed()) return;
        long began = android.os.SystemClock.uptimeMillis();
        logTaskState();
        bindMetricServer();
        reportStartCount(System.currentTimeMillis() / 1000);
        registerInputDeviceListener();
        checkLocationPermissions();
        checkNotificationListenerPermission();
        startRoundCornersIfEnabled();
        applySystemWallpaper();
        setupSensors();
        autoStartMusicIfConfigured();
        pl.net.xtech.launcher.service.ResidentService.start(this);
        checkVoiceKeyService();
        // Pure logging, and the key layout dump lists five directories and reads files out of
        // them, so it has no business on the main thread at any point.
        executor.execute(() -> {
            InputDiagnostics.dumpDevices();
            InputDiagnostics.dumpKeyLayouts();
        });
        logLifecycle("deferred startup "
                + (android.os.SystemClock.uptimeMillis() - began) + "ms");
    }

    /**
     * Publishes how many times the home screen has been created since the device booted, as a
     * metric that can sit on the screen. A launcher that is behaving reads "1" from boot to
     * shutdown, so watching the tile while pressing a button answers whether that button
     * restarts the app -- without opening the log, and without a cable.
     *
     * The count resets on reboot rather than accumulating for the life of the install, so the
     * healthy value is a fixed 1 instead of a number that has to be remembered and compared.
     * A reboot is detected by uptime running backwards, which is the one thing it always does.
     */
    private void reportStartCount(long ts) {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        long uptime = android.os.SystemClock.elapsedRealtime();
        int starts = uptime < prefs.getLong(KEY_LAST_START_UPTIME, 0)
                ? 1
                : prefs.getInt(KEY_START_COUNT, 0) + 1;
        prefs.edit()
                .putInt(KEY_START_COUNT, starts)
                .putLong(KEY_LAST_START_UPTIME, uptime)
                .apply();
        String at = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date());
        onMetricReceived(new Metric("app_starts", "Starts", starts + " @ " + at, "", ts));
        logLifecycle("start #" + starts + " uptime=" + uptime + "ms");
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
                EventLog.log("MEDIA", "autostart play pkg=" + lastPkg);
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

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // The manifest declares these in android:configChanges, so the activity is kept
        // alive instead of being recreated. Nothing to rebuild -- layout is absolute and
        // orientation is pinned -- but log it so a surprise restart stays distinguishable
        // from a change that was absorbed here.
        logLifecycle("onConfigurationChanged"
                + " night=" + nightModeName(newConfig.uiMode)
                + " orientation=" + (newConfig.orientation
                        == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                        ? "landscape" : "portrait")
                + " densityDpi=" + newConfig.densityDpi
                + " fontScale=" + newConfig.fontScale
                + " locale=" + newConfig.locale);
    }

    /** uiMode is a bitfield; pull out just the night bits as a readable name. */
    private static String nightModeName(int uiMode) {
        switch (uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) {
            case android.content.res.Configuration.UI_MODE_NIGHT_YES: return "yes";
            case android.content.res.Configuration.UI_MODE_NIGHT_NO: return "no";
            default: return "undefined";
        }
    }

    @SuppressWarnings("deprecation")
    private void logIntent(String source, Intent intent) {
        if (intent == null) return;
        StringBuilder sb = new StringBuilder(source);
        sb.append(" action=").append(intent.getAction() != null ? intent.getAction() : "null");
        if (intent.getCategories() != null) sb.append(" cat=").append(intent.getCategories());
        if (intent.getDataString() != null) sb.append(" data=").append(intent.getDataString());
        // Logged for every intent, not just the one onCreate reports, so a HOME intent that
        // reuses this instance can be compared against one that builds a new task.
        sb.append(" flags=0x").append(Integer.toHexString(intent.getFlags()));
        if (intent.getComponent() != null) {
            sb.append(" comp=").append(intent.getComponent().getShortClassName());
        }
        // getExtras().keySet() is an ArrayMap view with no toString of its own, so this used
        // to print an object identity where the key names should have been. Values appear
        // only when they are a string, number or boolean: an extra can hold anything, and a
        // parcelable of a class this app does not have throws on unmarshalling.
        Bundle extras = intent.getExtras();
        if (extras != null) {
            sb.append(" extras={");
            boolean first = true;
            for (String key : extras.keySet()) {
                if (!first) sb.append(' ');
                first = false;
                sb.append(key).append('=');
                try {
                    Object value = extras.get(key);
                    sb.append(value instanceof String || value instanceof Number
                            || value instanceof Boolean
                            ? String.valueOf(value)
                            : value == null ? "null" : value.getClass().getSimpleName());
                } catch (RuntimeException e) {
                    sb.append("<unreadable>");
                }
            }
            sb.append('}');
        }
        // Names whoever asked for the home screen. The firmware handler behind the back
        // button does not announce itself any other way.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            android.net.Uri referrer = getReferrer();
            if (referrer != null) sb.append(" from=").append(referrer);
        }
        EventLog.log("INTENT", sb.toString());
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
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            // Sampled decode: the source may be a many-megapixel camera shot.
            Bitmap src = decodeSampledBitmap(srcFile.getAbsolutePath(),
                    dm.widthPixels, dm.heightPixels);
            if (src == null) {
                EventLog.log("WALLPAPER", "decode failed " + srcFile.getName());
                return;
            }
            Bitmap cropped = cropToScreen(src);
            if (cropped != src) src.recycle();
            EventLog.log("WALLPAPER", "cropped to "
                    + cropped.getWidth() + "x" + cropped.getHeight());

            File wallpapersDir = new File(android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_PICTURES), "Wallpapers");
            if (!wallpapersDir.exists()) wallpapersDir.mkdirs();
            File destFile = new File(wallpapersDir, "launcher_wallpaper.jpg");
            // Write the same cropped bitmap that goes to the system, rather than
            // copying the source bytes, so the shared file matches what is on screen.
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(destFile)) {
                cropped.compress(Bitmap.CompressFormat.JPEG, 95, out);
            }

            setSystemWallpaperFromBitmap(cropped);
            // handler.post(() -> Toast.makeText(this, "System wallpaper synced", Toast.LENGTH_SHORT).show());
        } catch (IOException e) {
            android.util.Log.e("Launcher", "Failed to copy/set wallpaper", e);
            handler.post(() -> Toast.makeText(this, "Wallpaper sync failed", Toast.LENGTH_SHORT).show());
        }
    }

    /**
     * Centre-crops to the screen aspect ratio and scales to screen size, matching the
     * CENTER_CROP the launcher's own ImageView applies, so the system wallpaper lines
     * up with what the launcher draws instead of being letterboxed or re-cropped.
     */
    private Bitmap cropToScreen(Bitmap src) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int targetW = dm.widthPixels;
        int targetH = dm.heightPixels;
        if (src == null || targetW <= 0 || targetH <= 0) return src;
        if (src.getWidth() == targetW && src.getHeight() == targetH) return src;

        // Scale by the larger ratio so the image covers the screen, then trim the excess.
        float scale = Math.max((float) targetW / src.getWidth(),
                (float) targetH / src.getHeight());
        int scaledW = Math.max(targetW, Math.round(src.getWidth() * scale));
        int scaledH = Math.max(targetH, Math.round(src.getHeight() * scale));

        Bitmap scaled = Bitmap.createScaledBitmap(src, scaledW, scaledH, true);
        Bitmap cropped = Bitmap.createBitmap(scaled,
                (scaledW - targetW) / 2, (scaledH - targetH) / 2, targetW, targetH);
        if (scaled != src && scaled != cropped) scaled.recycle();
        return cropped;
    }

    private void setSystemWallpaperFromBitmap(Bitmap bmp) {
        if (systemWallpaperSet) return;
        systemWallpaperSet = true;
        EventLog.log("WALLPAPER", "setSystemWallpaper");
        try {
            android.app.WallpaperManager wm = android.app.WallpaperManager.getInstance(this);
            // Setting home and lock screen separately needs API 24; minSdk is 21, so
            // fall back to the single-target overload. Unguarded this is a fatal NewApi
            // lint error and fails lintVitalAnalyzeRelease.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                wm.setBitmap(bmp, null, true,
                        android.app.WallpaperManager.FLAG_SYSTEM
                                | android.app.WallpaperManager.FLAG_LOCK);
            } else {
                wm.setBitmap(bmp);
            }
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
        logLocationDiagnostics();
        handler.post(locationPollRunnable);
    }

    /**
     * Reports, at startup, everything that determines whether gps_* metrics can ever
     * populate: the three permissions, whether location services and each provider are
     * on, whether a fix is actually retrievable, and whether the widget gate in
     * updateLocationListening() is open. Empty GPS metrics are almost always the last
     * of those rather than a permission problem.
     */
    private void logLocationDiagnostics() {
        EventLog.log("LOCATION", "permissions"
                + " fine=" + permState(android.Manifest.permission.ACCESS_FINE_LOCATION)
                + " coarse=" + permState(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                + " background=" + permState(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION));

        if (locationManager == null) {
            EventLog.log("LOCATION", "LocationManager unavailable");
            return;
        }

        boolean gpsOn = false;
        boolean networkOn = false;
        try {
            gpsOn = locationManager.isProviderEnabled(
                    android.location.LocationManager.GPS_PROVIDER);
            networkOn = locationManager.isProviderEnabled(
                    android.location.LocationManager.NETWORK_PROVIDER);
        } catch (Exception ignored) {
        }
        String servicesOn = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                ? String.valueOf(locationManager.isLocationEnabled())
                : "unknown";
        EventLog.log("LOCATION", "servicesEnabled=" + servicesOn
                + " gpsProvider=" + gpsOn + " networkProvider=" + networkOn);

        logLastKnown(android.location.LocationManager.GPS_PROVIDER);
        logLastKnown(android.location.LocationManager.NETWORK_PROVIDER);

        boolean needed = hasAnyGpsMetricView();
        EventLog.log("LOCATION", "gpsWidgetOnScreen=" + needed
                + " listening=" + locationListening
                + (needed ? "" : " -- no gps_* widget, so updates stay off"));
    }

    private String permState(String permission) {
        // ContextCompat, not checkSelfPermission: the latter is API 23 and minSdk is 21.
        return androidx.core.content.ContextCompat.checkSelfPermission(this, permission)
                == android.content.pm.PackageManager.PERMISSION_GRANTED ? "granted" : "denied";
    }

    @SuppressWarnings("MissingPermission")
    private void logLastKnown(String provider) {
        try {
            android.location.Location loc = locationManager.getLastKnownLocation(provider);
            if (loc == null) {
                EventLog.log("LOCATION", "lastKnown[" + provider + "]=none");
                return;
            }
            long ageSec = (System.currentTimeMillis() - loc.getTime()) / 1000;
            EventLog.log("LOCATION", "lastKnown[" + provider + "]="
                    + String.format(java.util.Locale.US, "%.5f,%.5f",
                            loc.getLatitude(), loc.getLongitude())
                    + " alt=" + (int) loc.getAltitude() + "m age=" + ageSec + "s");
        } catch (SecurityException e) {
            EventLog.log("LOCATION", "lastKnown[" + provider + "] denied: " + e.getMessage());
        } catch (Exception e) {
            EventLog.log("LOCATION", "lastKnown[" + provider + "] error: " + e.getMessage());
        }
    }

    private boolean hasAnyGpsMetricView() {
        return hasMetricView("gps_speed") || hasMetricView("gps_lat")
                || hasMetricView("gps_lon") || hasMetricView("gps_alt")
                || hasMetricView("gps_heading") || hasMetricView("gps_cardinal");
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
        boolean needed = hasAnyGpsMetricView();
        if (needed && !locationListening) {
            if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                if (locationManager.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)) {
                    locationManager.requestLocationUpdates(
                            android.location.LocationManager.GPS_PROVIDER,
                            1000, 0, locationListener);
                    EventLog.log("LOCATION", "GPS provider started");
                }
                if (locationManager.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)) {
                    locationManager.requestLocationUpdates(
                            android.location.LocationManager.NETWORK_PROVIDER,
                            1000, 0, locationListener);
                    EventLog.log("LOCATION", "Network provider started");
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
        foreground = true;
        logLifecycle("onResume");
        // The documented contract is that finish() in onCreate leads straight to onDestroy,
        // but this runs on a vendor ROM: honouring the flag costs nothing and keeps a stray
        // callback from dereferencing fields onCreate never got to assign.
        if (finishedAsDuplicate) return;
        appWidgetHost.startListening();
        loadPreferences();
        drainPendingHomeMetrics();
        connectToMediaSession();
        handler.post(mediaUpdateRunnable);
        hideAppSplash();
    }

    @Override
    protected void onPause() {
        super.onPause();
        foreground = false;
        logLifecycle("onPause");
        if (finishedAsDuplicate) return;
        saveSessionSnapshot();
        appWidgetHost.stopListening();
        handler.removeCallbacks(hideBarsRunnable);
        handler.removeCallbacks(mediaUpdateRunnable);
        disconnectMediaSession();
    }

    // onStop/onRestart/onUserLeaveHint are logged but otherwise do nothing: paired with the
    // persisted log they are what distinguishes the ways the home screen can come back.
    // onStop then onRestart with no onCreate is a plain background/foreground trip;
    // onDestroy then onCreate under one pid is an activity relaunch; an onCreate with no
    // preceding onDestroy means the process was killed. onUserLeaveHint marks the departures
    // the user actually caused.

    @Override
    protected void onStop() {
        super.onStop();
        logLifecycle("onStop");
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        logLifecycle("onRestart");
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        logLifecycle("onUserLeaveHint");
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        logLifecycle("onTrimMemory level=" + level);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // isFinishing distinguishes the two ways an activity dies without the process dying:
        // true means something called finish() or the task was cleared out from under it,
        // false means the system is recreating it. getChangingConfigurations() names which
        // config was responsible -- if a config ever recreates this activity despite all 18
        // being declared in the manifest, that is the flag that will say which one.
        logLifecycle("onDestroy isFinishing=" + isFinishing()
                + " isChangingConfigurations=" + isChangingConfigurations()
                + " changing=" + configFlagsToString(getChangingConfigurations())
                + " task=" + getTaskId());
        if (finishedAsDuplicate) {
            // onCreate returned before registering or starting any of the below. Calling
            // unregisterReceiver on a receiver that was never registered throws, so an
            // unguarded teardown here would turn a handled duplicate into a crash.
            return;
        }
        unregisterBackCallback();
        unregisterReceiver(screenReceiver);
        if (inputManager != null) {
            inputManager.unregisterInputDeviceListener(inputDeviceListener);
        }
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
        handler.removeCallbacks(metricServerRetryRunnable);
        // Only a server that bound can be stopped: see bindMetricServer.
        if (metricServer != null && metricServerStarted) metricServer.stop();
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
                            // Reveals the way into edit mode. In edit mode the
                            // button is already pinned, so only do this when locked.
                            if (editLocked) {
                                showLockButton();
                            }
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
        logTouch(event);
        if (ignoreMousePointerInput(event)) return true;
        gestureDetector.onTouchEvent(event);
        return super.dispatchTouchEvent(event);
    }

    /**
     * Touches are logged here rather than in onTouchEvent because this runs before the view
     * hierarchy, so a press consumed by a button is recorded too. The head unit has several
     * pointer devices -- its own panel, and the touchscreens the CarPlay and CarLife
     * projection stacks bring with them -- and only the device behind an event says which one
     * the user actually touched.
     */
    private void logTouch(MotionEvent event) {
        int action = event.getActionMasked();
        // MOVE repeats for the whole duration of a press and would bury everything else.
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_HOVER_MOVE) {
            return;
        }
        EventLog.log("INPUT", "touch " + MotionEvent.actionToString(action)
                + " dev=" + InputDiagnostics.deviceLabel(event.getDeviceId())
                + " src=" + InputDiagnostics.describeSources(event.getSource())
                + " at=" + (int) event.getX() + "," + (int) event.getY()
                + " pointers=" + event.getPointerCount());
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
        // A view left at the default FOCUSABLE_AUTO becomes focusable as soon as it is
        // clickable, which the listeners below make this one. The first dpad key then takes
        // the window out of touch mode and hands focus to the root -- and because the root
        // fills the screen and has no state-list background, the platform paints its default
        // focus highlight over everything, which is the whole screen going white on a dpad
        // press. Widget focus is drawn by focusHighlight against focusedWidget instead, so
        // the platform's version has nothing to contribute here.
        rootView.setFocusable(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            rootView.setDefaultFocusHighlightEnabled(false);
        }
        rootView.setOnLongClickListener(v -> {
            // Swipe-down reveals the button when locked; long-press is now only
            // the edit-mode options menu.
            if (!editLocked) {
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
            closeAddMenu();
            SharedPreferences p = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            if (p.getBoolean(KEY_AUTOHIDE_BUTTONS, false)) {
                setButtonsVisible(true);
            }
            if (p.getBoolean(KEY_AUTOHIDE_METRICS, false)) {
                setMetricsVisible(true);
            }
        });

        createLockButton();
        createAddMenu();
    }

    private final Runnable hideLockButtonRunnable = () -> {
        if (editLocked && lockButton.getVisibility() == View.VISIBLE) {
            lockButton.animate().alpha(0f).setDuration(300).withEndAction(() ->
                    lockButton.setVisibility(View.GONE)).start();
        }
    };

    /**
     * Builds one circular button of the bottom-right stack. Slot 0 is the lowest;
     * each slot above it clears the previous button plus a gap. Starts hidden.
     */
    private ImageButton createFloatingButton(int iconRes, int slot) {
        float density = getResources().getDisplayMetrics().density;
        int size = (int) (FAB_SIZE_DP * density);
        int margin = (int) (FAB_MARGIN_DP * density);
        int gap = (int) (FAB_GAP_DP * density);

        ImageButton btn = new ImageButton(this);
        btn.setImageResource(iconRes);
        btn.setColorFilter(Color.WHITE);
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        bg.setColor(0xCC333333);
        btn.setBackground(bg);
        // ImageButton defaults to scaleType=center, which would leave the icon at its
        // intrinsic size in the middle of the larger circle -- scale it with the button.
        btn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int iconPad = (int) (size * 0.25f);
        btn.setPadding(iconPad, iconPad, iconPad, iconPad);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = margin;
        lp.bottomMargin = margin + slot * (size + gap);
        btn.setLayoutParams(lp);
        btn.setVisibility(View.GONE);
        return btn;
    }

    private void createLockButton() {
        lockButton = createFloatingButton(android.R.drawable.ic_menu_preferences, FAB_SLOT_LOCK);
        lockButton.setOnClickListener(v -> {
            if (editLocked) {
                unlockEditing();
            } else {
                lockEditing();
            }
        });
        ((FrameLayout) findViewById(R.id.rootLayout)).addView(lockButton);
    }

    // -------------------------------------------------------------------------
    // Edit-mode "+" speed dial
    // -------------------------------------------------------------------------

    private void createAddMenu() {
        float density = getResources().getDisplayMetrics().density;
        int size = (int) (FAB_SIZE_DP * density);
        int margin = (int) (FAB_MARGIN_DP * density);
        int gap = (int) (FAB_GAP_DP * density);
        FrameLayout root = findViewById(R.id.rootLayout);

        settingsButton = createFloatingButton(android.R.drawable.ic_menu_preferences,
                FAB_SLOT_SETTINGS);
        settingsButton.setOnClickListener(v -> {
            closeAddMenu();
            startActivity(new Intent(this, SettingsActivity.class));
        });
        root.addView(settingsButton);

        // Actions stack above the "+", which is the topmost persistent button.
        addMenu = new LinearLayout(this);
        addMenu.setOrientation(LinearLayout.VERTICAL);
        addMenu.setGravity(Gravity.END);
        FrameLayout.LayoutParams menuLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        menuLp.gravity = Gravity.BOTTOM | Gravity.END;
        menuLp.rightMargin = margin;
        menuLp.bottomMargin = margin + (FAB_SLOT_ADD + 1) * (size + gap);
        addMenu.setLayoutParams(menuLp);
        addMenu.setVisibility(View.GONE);

        addMenu.addView(createAddAction(android.R.drawable.ic_menu_sort_by_size,
                "Metric", this::showAddMetricMenu));
        addMenu.addView(createAddAction(android.R.drawable.ic_menu_add,
                "Shortcut", this::showAddShortcutMenu));
        addMenu.addView(createAddAction(android.R.drawable.ic_menu_manage,
                "Widget", this::pickWidget));
        addMenu.addView(createAddAction(android.R.drawable.sym_def_app_icon,
                "App", this::pickAppForShortcut));
        root.addView(addMenu);

        addButton = createFloatingButton(android.R.drawable.ic_input_add, FAB_SLOT_ADD);
        addButton.setOnClickListener(v -> toggleAddMenu());
        root.addView(addButton);
    }

    /** One labelled row of the speed dial: caption pill plus a circular icon button. */
    private View createAddAction(int iconRes, String label, Runnable action) {
        float density = getResources().getDisplayMetrics().density;
        int size = (int) (FAB_MINI_SIZE_DP * density);
        int gap = (int) (FAB_GAP_DP * density);
        // Centre the mini button under the full-size "+" column.
        int inset = (int) ((FAB_SIZE_DP - FAB_MINI_SIZE_DP) * density / 2);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.gravity = Gravity.END;
        rowLp.bottomMargin = gap;
        rowLp.rightMargin = inset;
        row.setLayoutParams(rowLp);

        TextView caption = new TextView(this);
        caption.setText(label);
        caption.setTextColor(Color.WHITE);
        caption.setTextSize(16);
        android.graphics.drawable.GradientDrawable captionBg =
                new android.graphics.drawable.GradientDrawable();
        captionBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        captionBg.setCornerRadius(6 * density);
        captionBg.setColor(0xCC333333);
        caption.setBackground(captionBg);
        int padH = (int) (10 * density);
        int padV = (int) (6 * density);
        caption.setPadding(padH, padV, padH, padV);
        LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        capLp.rightMargin = gap;
        caption.setLayoutParams(capLp);
        row.addView(caption);

        ImageButton btn = new ImageButton(this);
        btn.setImageResource(iconRes);
        btn.setColorFilter(Color.WHITE);
        android.graphics.drawable.GradientDrawable btnBg =
                new android.graphics.drawable.GradientDrawable();
        btnBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        btnBg.setColor(0xCC333333);
        btn.setBackground(btnBg);
        btn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int iconPad = (int) (size * 0.25f);
        btn.setPadding(iconPad, iconPad, iconPad, iconPad);
        btn.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        row.addView(btn);

        View.OnClickListener onPick = v -> {
            closeAddMenu();
            action.run();
        };
        btn.setOnClickListener(onPick);
        caption.setOnClickListener(onPick);
        return row;
    }

    private void toggleAddMenu() {
        if (addMenuOpen) {
            closeAddMenu();
            return;
        }
        addMenuOpen = true;
        addMenu.setVisibility(View.VISIBLE);
        addMenu.setAlpha(0f);
        addMenu.animate().alpha(1f).setDuration(150).start();
        addButton.animate().rotation(45f).setDuration(150).start();
    }

    private void closeAddMenu() {
        if (!addMenuOpen) return;
        addMenuOpen = false;
        addMenu.animate().alpha(0f).setDuration(150).withEndAction(() ->
                addMenu.setVisibility(View.GONE)).start();
        addButton.animate().rotation(0f).setDuration(150).start();
    }

    private void showLockButton() {
        handler.removeCallbacks(hideLockButtonRunnable);
        lockButton.setImageResource(android.R.drawable.ic_menu_preferences);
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
        // A pending lockEditing() fade would otherwise re-hide these.
        addButton.animate().cancel();
        addButton.setVisibility(View.VISIBLE);
        addButton.setAlpha(1f);
        settingsButton.animate().cancel();
        settingsButton.setVisibility(View.VISIBLE);
        settingsButton.setAlpha(1f);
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
        closeAddMenu();
        addButton.animate().alpha(0f).setDuration(300).withEndAction(() ->
                addButton.setVisibility(View.GONE)).start();
        settingsButton.animate().alpha(0f).setDuration(300).withEndAction(() ->
                settingsButton.setVisibility(View.GONE)).start();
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
                        showAlignRowMenu();
                    } else if (which == 6) {
                        resetButtonDefaults();
                    } else if (which == 7) {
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
        boolean showLabel = prefs.getBoolean(KEY_BUTTON_LABEL, true);
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                ShortcutButton sb = findChildOfType((WidgetFrame) child, ShortcutButton.class);
                if (sb != null) {
                    sb.setShowBackground(showBg);
                    sb.setShowLabel(showLabel);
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

    /**
     * Picks the position for a newly added item. Starts below the clock and media
     * controls, then scans left-to-right, top-to-bottom for the first slot that
     * clears every widget already on screen.
     */
    private int[] findFreeSpot(int w, int h) {
        float density = getResources().getDisplayMetrics().density;
        int padding = (int) (16 * density);
        int gap = (int) (12 * density);

        int containerW = widgetContainer.getWidth() > 0
                ? widgetContainer.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        int containerH = widgetContainer.getHeight() > 0
                ? widgetContainer.getHeight()
                : getResources().getDisplayMetrics().heightPixels;

        int startY = Math.max(bottomEdgeOf(clockFrame), bottomEdgeOf(mediaFrame));
        startY = (startY > 0) ? startY + gap : padding;

        int[] spot = scanForFreeSpot(startY, containerW, containerH, padding, gap, w, h);
        if (spot != null) return spot;

        // The header band can sit low if the user dragged the clock or media
        // controls down; fall back to anywhere free above it.
        spot = scanForFreeSpot(padding, containerW, containerH, padding, gap, w, h);
        if (spot != null) return spot;

        // Screen is full -- drop it below the header, clamped on screen.
        return new int[]{padding, Math.min(startY, Math.max(padding, containerH - padding - h))};
    }

    private int[] scanForFreeSpot(int fromY, int containerW, int containerH,
                                  int padding, int gap, int w, int h) {
        for (int y = fromY; y + h <= containerH - padding; y += gap) {
            for (int x = padding; x + w <= containerW - padding; x += gap) {
                if (!overlapsExistingItem(x, y, w, h)) {
                    return new int[]{x, y};
                }
            }
        }
        return null;
    }

    /** Bottom edge of a header element, or 0 when hidden or not yet laid out. */
    private int bottomEdgeOf(WidgetFrame frame) {
        if (frame == null || frame.getVisibility() != View.VISIBLE) return 0;
        if (frame.getHeight() <= 0) return 0;
        return (int) frame.getY() + frame.getHeight();
    }

    private boolean overlapsExistingItem(int x, int y, int w, int h) {
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (!(child instanceof WidgetFrame)) continue;
            if (child.getVisibility() != View.VISIBLE) continue;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) child.getLayoutParams();
            int cw = child.getWidth() > 0 ? child.getWidth() : lp.width;
            int ch = child.getHeight() > 0 ? child.getHeight() : lp.height;
            if (cw <= 0 || ch <= 0) continue;   // WRAP_CONTENT and unmeasured
            int cx = (int) child.getX();
            int cy = (int) child.getY();
            if (x < cx + cw && x + w > cx && y < cy + ch && y + h > cy) return true;
        }
        return false;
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
        boolean showBtnLabel = prefs.getBoolean(KEY_BUTTON_LABEL, true);
        // Clamped on read: a value outside the slider's range would scale the step to
        // something unusable, and zero would divide by zero on the next pointer sample.
        mouseSensitivity = Math.max(MOUSE_SENSITIVITY_MIN, Math.min(MOUSE_SENSITIVITY_MAX,
                prefs.getInt(KEY_MOUSE_SENSITIVITY, MOUSE_SENSITIVITY_DEFAULT)));
        float btnSizeDp = prefs.getFloat(KEY_BUTTON_SIZE, 72f);
        int btnSizePx = (int) (btnSizeDp * getResources().getDisplayMetrics().density);
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child instanceof WidgetFrame) {
                ShortcutButton sb = findChildOfType((WidgetFrame) child, ShortcutButton.class);
                if (sb != null) {
                    sb.setShowBackground(showBtnBg);
                    sb.setShowLabel(showBtnLabel);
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
        // A key that leaves no KEY line behind may simply be going to a different window.
        // This says whether the home screen still owns input, and which view would get it.
        logLifecycle("onWindowFocusChanged hasFocus=" + hasFocus
                + " focus=" + viewName(getCurrentFocus()));
        if (finishedAsDuplicate) return;
        if (hasFocus && !initialLoadDone) {
            initialLoadDone = true;
            // The restored snapshot decides what is showing now, so this no longer forces
            // the autohide groups closed on first focus: doing so would discard the state
            // the app was shut down in. applyVisibilityImmediately has already re-armed the
            // hide timers via setButtonsVisible/setMetricsVisible, so a group restored
            // visible still fades out on its own if autohide is on.
            logLifecycle("initial focus, restored buttons=" + buttonsVisible
                    + " metrics=" + metricsVisible);
        }
    }

    private boolean isMetricFrame(View child) {
        if (!(child instanceof WidgetFrame)) return false;
        return findMetricView((WidgetFrame) child) != null;
    }

    /**
     * Set when a group was skipped at startup because it was hidden, so the views it would
     * have created still have to be created the first time it is shown.
     */
    private boolean shortcutsPending = false;
    private boolean metricsPending = false;

    /**
     * Builds whichever group was skipped at startup. Called on the way to visible, before the
     * fade, so the views exist by the time anything tries to animate them.
     *
     * loadPreferences follows because it is what applies button size and background to the
     * shortcut children, and at startup it ran before these views existed.
     */
    private void inflatePendingGroups(boolean buttons, boolean metrics) {
        boolean inflated = false;
        if (buttons && shortcutsPending) {
            shortcutsPending = false;
            restoreShortcuts();
            inflated = true;
        }
        if (metrics && metricsPending) {
            metricsPending = false;
            restoreMetrics();
            inflated = true;
        }
        if (inflated) {
            loadPreferences();
            // Freshly created views arrive VISIBLE at full alpha, so the caller's fade loop
            // sees nothing to do and they snap onto the screen. Starting them hidden makes
            // the first reveal after a restart look like every other reveal rather than a
            // flash of buttons appearing fully formed.
            for (int i = 0; i < widgetContainer.getChildCount(); i++) {
                View child = widgetContainer.getChildAt(i);
                if (child == clockFrame || child == dateFrame || child == mediaFrame) continue;
                boolean metricFrame = isMetricFrame(child);
                if (metricFrame ? metrics : buttons) {
                    child.setAlpha(0f);
                    child.setVisibility(View.INVISIBLE);
                }
            }
            logLifecycle("inflated deferred group buttons=" + buttons + " metrics=" + metrics);
        }
    }

    private void setButtonsVisible(boolean visible) {
        buttonsVisible = visible;
        if (visible) inflatePendingGroups(true, false);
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
        if (!visible) dropFocusIfHidden();
    }

    private void setMetricsVisible(boolean visible) {
        metricsVisible = visible;
        if (visible) inflatePendingGroups(false, true);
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
        if (!visible) dropFocusIfHidden();
    }

    /**
     * Takes the highlight down when the thing it was on has just been hidden.
     *
     * Without this an autohide left the border floating over an empty patch of wallpaper, and
     * worse, focusedWidget still pointed at a hidden button, so the next centre press
     * activated something that was not on screen.
     *
     * The test is the group's own visible flag, not the view's. A hide starts a 300ms fade and
     * only flips the child to INVISIBLE when it finishes, so at the moment this runs the view
     * is still VISIBLE and asking the focus list would always answer "still there".
     *
     * The media controls are not affected: they belong to neither autohide group, so a
     * highlight on a transport button survives the buttons and metrics going away.
     */
    private void dropFocusIfHidden() {
        if (focusedWidget == null) return;
        if (isMediaControl(focusedWidget)) return;
        // Anything that is not a metric frame is hidden with the buttons, which is how
        // setButtonsVisible partitions the container.
        boolean groupVisible = isMetricFrame(focusedWidget) ? metricsVisible : buttonsVisible;
        if (groupVisible) return;
        handler.removeCallbacks(hideFocusRunnable);
        focusedWidget = null;
        if (focusHighlight != null) {
            focusHighlight.animate().cancel();
            focusHighlight.setVisibility(View.GONE);
            focusHighlight.setAlpha(1f);
        }
        logLifecycle("focus highlight dropped, its widget was hidden");
    }

    /**
     * Records what is on screen so the next launch can reproduce it.
     *
     * Written from onPause rather than onDestroy: onDestroy is not guaranteed to run when the
     * process is killed, and onPause is the last callback that always does. The media position
     * is recomputed here rather than read from the seek bar, so it accounts for however long
     * the track has been playing since the session last reported a position.
     */
    private void saveSessionSnapshot() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        // With autohide on, visible is not a resting state: it is a reveal with a ten second
        // timer already counting down on it. Persisting that made a restart show the buttons
        // and then hide them again, which is the flash after coming back. What is worth
        // restoring is the state the screen settles into, and with autohide on that is hidden.
        boolean buttons = buttonsVisible && !prefs.getBoolean(KEY_AUTOHIDE_BUTTONS, false);
        boolean metrics = metricsVisible && !prefs.getBoolean(KEY_AUTOHIDE_METRICS, false);
        prefs.edit()
                .putBoolean(KEY_SNAP_BUTTONS_VISIBLE, buttons)
                .putBoolean(KEY_SNAP_METRICS_VISIBLE, metrics)
                .apply();
        saveMediaSnapshot(true);
        EventLog.log("MEDIA", "snapshot buttons=" + buttons + " metrics=" + metrics);
    }

    /** Shortest gap between unforced media writes, so a progress tick cannot thrash prefs. */
    private static final long MEDIA_SNAPSHOT_INTERVAL_MS = 10_000;
    private long lastMediaSnapshotAt = 0;

    /**
     * Records the current track so it can be put back on screen after a restart.
     *
     * Written whenever the track or the transport state changes, and periodically while
     * playing, rather than only from onPause. On a head unit the power can be cut with the
     * ignition, and onPause does not run for that: anything saved only on the way out would be
     * whatever was playing the last time the unit was shut down politely.
     *
     * @param force write regardless of the interval, for a genuine change of state
     */
    private void saveMediaSnapshot(boolean force) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (!force && now - lastMediaSnapshotAt < MEDIA_SNAPSHOT_INTERVAL_MS) return;
        lastMediaSnapshotAt = now;

        long position = 0;
        long duration = 0;
        if (activeMediaController != null) {
            PlaybackState state = activeMediaController.getPlaybackState();
            MediaMetadata metadata = activeMediaController.getMetadata();
            if (metadata != null) {
                duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
            }
            if (state != null) {
                position = state.getPosition();
                // The reported position is as of the last update, so a playing track has run
                // on since; without this the restored position lags by however long that was.
                if (isPlaying && state.getLastPositionUpdateTime() > 0) {
                    long elapsed = now - state.getLastPositionUpdateTime();
                    position += (long) (elapsed * state.getPlaybackSpeed());
                }
                if (duration > 0) position = Math.min(position, duration);
            }
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString(KEY_SNAP_MEDIA_TITLE, mediaTitle.getText().toString())
                .putString(KEY_SNAP_MEDIA_ARTIST, mediaArtist.getText().toString())
                .putBoolean(KEY_SNAP_MEDIA_PLAYING, isPlaying)
                .putLong(KEY_SNAP_MEDIA_POSITION, position)
                .putLong(KEY_SNAP_MEDIA_DURATION, duration)
                .apply();
    }

    /**
     * Paints the last known state before any live session has connected, so the first frame
     * shows the track that was playing rather than an empty media frame that fills in a
     * moment later. Everything here is overwritten as soon as the real session arrives.
     */
    private void restoreSessionSnapshot() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        buttonsVisible = prefs.getBoolean(KEY_SNAP_BUTTONS_VISIBLE, true);
        metricsVisible = prefs.getBoolean(KEY_SNAP_METRICS_VISIBLE, true);

        mediaTitle.setText(prefs.getString(KEY_SNAP_MEDIA_TITLE, ""));
        mediaArtist.setText(prefs.getString(KEY_SNAP_MEDIA_ARTIST, ""));
        isPlaying = prefs.getBoolean(KEY_SNAP_MEDIA_PLAYING, false);
        btnPlayPause.setImageResource(isPlaying ? R.drawable.ic_pause : R.drawable.ic_play);

        long position = prefs.getLong(KEY_SNAP_MEDIA_POSITION, 0);
        long duration = prefs.getLong(KEY_SNAP_MEDIA_DURATION, 0);
        mediaTimeTotal.setText(formatTime(duration));
        mediaTimeElapsed.setText(formatTime(position));
        if (duration > 0) mediaSeekBar.setProgress((float) position / duration);

        // Decoded off the main thread: this runs during onCreate and the file is a full
        // album cover. If the session connects first its artwork wins, hence the recheck.
        File artFile = new File(getFilesDir(), MEDIA_ART_CACHE);
        if (!artFile.exists()) {
            showLastMediaAppArt();
            return;
        }
        executor.execute(() -> {
            Bitmap art = BitmapFactory.decodeFile(artFile.getAbsolutePath());
            if (art == null) return;
            handler.post(() -> {
                if (liveMediaArtApplied) return;
                mediaArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
                mediaArt.setImageAlpha(255);
                mediaArt.setImageBitmap(art);
            });
        });
    }

    /** Writes the artwork aside so the next launch has something to show immediately. */
    private void cacheMediaArt(Bitmap art, String key) {
        if (art == null || key == null || key.equals(cachedArtKey)) return;
        cachedArtKey = key;
        Bitmap copy = art.copy(Bitmap.Config.ARGB_8888, false);
        if (copy == null) return;
        executor.execute(() -> {
            File out = new File(getFilesDir(), MEDIA_ART_CACHE);
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                copy.compress(Bitmap.CompressFormat.PNG, 100, fos);
            } catch (java.io.IOException e) {
                EventLog.log("MEDIA", "art cache failed: " + e);
            }
        });
    }

    /** Applies a visibility state with no fade, for restoring rather than reacting. */
    private void applyVisibilityImmediately(boolean buttons, boolean metrics) {
        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (child == clockFrame || child == dateFrame || child == mediaFrame) continue;
            boolean target = isMetricFrame(child) ? metrics : buttons;
            child.animate().cancel();
            child.setAlpha(target ? 1f : 0f);
            child.setVisibility(target ? View.VISIBLE : View.INVISIBLE);
        }
        setButtonsVisible(buttons);
        setMetricsVisible(metrics);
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
            // With no live session, fall back to whichever app played last, so the
            // artwork slot doubles as a launcher for it.
            String pkg = (activeMediaController != null)
                    ? activeMediaController.getPackageName()
                    : getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                            .getString(KEY_LAST_MEDIA_PACKAGE, null);
            launchMediaApp(pkg);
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
            // connectToMediaSession() re-runs on every resume, so only log a genuine
            // change of session rather than once per resume.
            if (!java.util.Objects.equals(pkg, loggedMediaPackage)) {
                EventLog.log("MEDIA", "session start pkg=" + pkg);
                loggedMediaPackage = pkg;
            }
        } else {
            mediaControlsContainer.setVisibility(alwaysShow ? View.VISIBLE : View.GONE);
            isPlaying = false;
            // Clears the stale track text and swaps in the dimmed last-app icon.
            updateMediaMetadata(null);
            if (loggedMediaPackage != null) {
                EventLog.log("MEDIA", "session ended pkg=" + loggedMediaPackage);
                loggedMediaPackage = null;
            }
        }
    }

    private void updateMediaMetadata(MediaMetadata metadata) {
        if (metadata == null) {
            mediaTitle.setText("");
            mediaArtist.setText("");
            showLastMediaAppArt();
            return;
        }
        CharSequence title = metadata.getText(MediaMetadata.METADATA_KEY_TITLE);
        CharSequence artist = metadata.getText(MediaMetadata.METADATA_KEY_ARTIST);
        mediaTitle.setText(title != null ? title : "");
        mediaArtist.setText(artist != null ? artist : "");

        Bitmap art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (art == null) art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (art != null) {
            liveMediaArtApplied = true;
            mediaArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
            mediaArt.setImageAlpha(255);
            mediaArt.setImageBitmap(art);
            cacheMediaArt(art, title + " " + artist);
        } else {
            showLastMediaAppArt();
        }

        long duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        mediaTimeTotal.setText(formatTime(duration));
        // A new track is exactly the state worth surviving a power cut, so this one is forced.
        saveMediaSnapshot(true);
    }

    private void launchMediaApp(String pkg) {
        if (pkg == null) return;
        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) {
            EventLog.log("MEDIA", "no launch intent for " + pkg);
            return;
        }
        EventLog.log("MEDIA", "launch " + pkg);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(launch);
    }

    /**
     * With no album art to show, stand in the last media app's own icon, dimmed, as a
     * hint that tapping the artwork will launch it.
     */
    private void showLastMediaAppArt() {
        String pkg = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString(KEY_LAST_MEDIA_PACKAGE, null);
        if (pkg == null) {
            mediaArt.setImageDrawable(null);
            return;
        }
        // The foreground variant: no coloured slab behind it, and inset so it reads as a hint
        // rather than as an app icon pretending to be album art.
        pl.net.xtech.launcher.widget.IconCache.loadForeground(this, pkg, (icon, label) -> {
            if (liveMediaArtApplied) return;
            // FIT_CENTER, not the XML's centerCrop: the glyph carries its own margin and a
            // crop would shave the edges off it.
            mediaArt.setScaleType(ImageView.ScaleType.FIT_CENTER);
            mediaArt.setImageBitmap(icon);
            mediaArt.setImageAlpha(MEDIA_ART_PLACEHOLDER_ALPHA);
        });
    }

    private void updatePlaybackState(PlaybackState state) {
        if (state == null) return;
        isPlaying = (state.getState() == PlaybackState.STATE_PLAYING);
        btnPlayPause.setImageResource(isPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
        updateMediaProgress();
        saveMediaSnapshot(true);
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
        // Unforced: this runs on the progress tick, and the interval check keeps it to one
        // write every ten seconds so a restart resumes near where it left off.
        saveMediaSnapshot(false);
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
                "Remote", "All Metrics", "Voice Assistant", "Reboot", "Event Log",
                "Share Logcat", "Save Logs to Drive", "Accessibility"};
        String[] types = {
                ShortcutButton.TYPE_BLUETOOTH, ShortcutButton.TYPE_WIFI,
                ShortcutButton.TYPE_MOBILE_DATA, ShortcutButton.TYPE_HOTSPOT,
                ShortcutButton.TYPE_REMOTE, ShortcutButton.TYPE_ALL_METRICS,
                ShortcutButton.TYPE_VOICE, ShortcutButton.TYPE_REBOOT,
                ShortcutButton.TYPE_EVENT_LOG, ShortcutButton.TYPE_LOGCAT,
                ShortcutButton.TYPE_LOG_DRIVE, ShortcutButton.TYPE_ACCESSIBILITY};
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
        String[] protocols = {"http", "tcp", "udp", "ble"};
        protoSpinner.setAdapter(new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, protocols));
        layout.addView(protoSpinner);

        android.widget.EditText urlEdit = new android.widget.EditText(this);
        urlEdit.setHint("URL (http) or Host (tcp/udp), unused for ble");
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

        // ble uses only the name and the payload: the target is the device configured in
        // Settings, and the destination is its write characteristic. Disabling the fields
        // it ignores is cheaper than explaining them.
        protoSpinner.setOnItemSelectedListener(
                new android.widget.AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(android.widget.AdapterView<?> parent,
                            View view, int position, long id) {
                        boolean ble = "ble".equals(protocols[position]);
                        urlEdit.setEnabled(!ble);
                        portEdit.setEnabled(!ble);
                        methodSpinner.setEnabled(!ble);
                    }

                    @Override
                    public void onNothingSelected(android.widget.AdapterView<?> parent) {
                    }
                });

        android.widget.EditText bodyEdit = new android.widget.EditText(this);
        bodyEdit.setHint("Body / payload (sent as a line for ble)");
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
                        if ("ble".equals(proto)) {
                            // Nothing to record: the device comes from BleConfig and the
                            // characteristic from the source settings.
                        } else if ("http".equals(proto)) {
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
        int[] spot = findFreeSpot(size, size);
        frame.setX(spot[0]);
        frame.setY(spot[1]);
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
        // Applied here rather than in each caller: this is the one path both a freshly
        // added button and a restored one take, so a new button honours the setting
        // immediately instead of showing its label until the next loadPreferences.
        btn.setShowLabel(getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_BUTTON_LABEL, true));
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

    /**
     * Icons offered by the picker, as {glyph, label} pairs. Generated from the font's
     * own codepoints table, so every entry is known to exist in the face: a name that
     * does not resolve is dropped at generation time rather than drawn as a tofu box.
     */
    private static final String[][] MATERIAL_ICONS = {
            // Navigation and travel
            {"\ue55d", "Navigate"}, {"\ue569", "Near Me"}, {"\ue55c", "Locate"},
            {"\ue55f", "Place"}, {"\ue55e", "Pin"}, {"\ue55b", "Map"},
            {"\ue87a", "Explore"}, {"\ue52e", "Directions"}, {"\ueacd", "Route"},
            {"\uf184", "Alt Route"}, {"\ue565", "Traffic"}, {"\ueb91", "Signpost"},
            {"\ue153", "Flag"}, {"\ue564", "Terrain"}, {"\ue50a", "Hiking"},
            {"\uea99", "Forest"}, {"\ueb3e", "Beach"}, {"\ue3f7", "Landscape"},
            // Vehicle
            {"\ue531", "Car"}, {"\ue642", "RV Hookup"}, {"\ueb3c", "Camper"},
            {"\ue558", "Truck"}, {"\ue9f9", "Bike"}, {"\ueb29", "Cycle"},
            {"\uea56", "Service"}, {"\uea55", "Rental"}, {"\ue9e4", "Speed"},
            {"\ue546", "Fuel"}, {"\ue56d", "EV Charge"}, {"\ue54f", "Parking"},
            {"\uebc8", "Tyre"}, {"\uec15", "Oil"}, {"\uec13", "Propane"},
            {"\ue798", "Water"}, {"\uea0b", "Power"}, {"\ue1a4", "Battery"},
            {"\ue1a3", "Charging"}, {"\uf102", "Electrics"},
            // Climate
            {"\uf076", "Thermostat"}, {"\ue1ff", "Temp"}, {"\ueb3b", "AC"},
            {"\uefd8", "Air"}, {"\uec18", "Heat Pump"}, {"\uef55", "Heat"},
            {"\ue430", "Sun"}, {"\ue51c", "Moon"}, {"\ue518", "Light"},
            {"\ue2bd", "Cloud"}, {"\uf1ad", "Rain"}, {"\uebd3", "Cold"},
            {"\uf084", "Humidity"}, {"\ue176", "Waves"}, {"\ue94d", "Pressure"},
            // Media
            {"\ue037", "Play"}, {"\ue034", "Pause"}, {"\ue047", "Stop"},
            {"\ue044", "Next"}, {"\ue045", "Previous"}, {"\ue01f", "Forward"},
            {"\ue020", "Rewind"}, {"\ue050", "Volume"}, {"\ue04f", "Mute"},
            {"\ue405", "Music"}, {"\ue03d", "Playlist"}, {"\ue030", "Library"},
            {"\ue03e", "Radio"}, {"\uf048", "Podcast"}, {"\uf01f", "Headphones"},
            {"\ue029", "Mic"}, {"\ue02b", "Mic Off"}, {"\ue04b", "Video"},
            {"\ue02c", "Movie"}, {"\ue333", "TV"}, {"\ue307", "Cast"},
            {"\ue32d", "Speaker"}, {"\ue60f", "BT Audio"}, {"\ue01d", "Equalizer"},
            // Connectivity
            {"\ue63e", "WiFi"}, {"\ue648", "WiFi Off"}, {"\ue1e2", "Hotspot"},
            {"\ue1a7", "Bluetooth"}, {"\ue1a8", "BT Linked"}, {"\ue202", "Cellular"},
            {"\ue1b9", "Network"}, {"\ue328", "Router"}, {"\ueb2f", "LAN"},
            {"\ue1e0", "USB"}, {"\ue1bb", "NFC"}, {"\ueb3a", "Satellite"},
            {"\uebba", "Tower"}, {"\ue1b3", "GPS"}, {"\ue62f", "VPN"},
            {"\ueb5a", "Cloud Sync"}, {"\ue80b", "Internet"}, {"\uf067", "No Signal"},
            // System
            {"\ue8b8", "Settings"}, {"\ue429", "Tune"}, {"\ue869", "Tools"},
            {"\ue8ac", "Power"}, {"\uf053", "Restart"}, {"\ue897", "Lock"},
            {"\ue898", "Unlock"}, {"\ue8f4", "Show"}, {"\ue8f5", "Hide"},
            {"\ue3ab", "Brightness"}, {"\ue1c1", "Rotate"}, {"\ue5c3", "Apps"},
            {"\ue871", "Dashboard"}, {"\ue75e", "Widgets"}, {"\ue88a", "Home"},
            {"\ue5d2", "Menu"}, {"\ueae1", "More"}, {"\ue5d5", "Refresh"},
            {"\ue627", "Sync"}, {"\uf090", "Download"}, {"\uf09b", "Upload"},
            {"\ue2c3", "To Cloud"}, {"\ue2c0", "From Cloud"}, {"\ue6b8", "Share"},
            {"\ue2c7", "Folder"}, {"\ue873", "Document"}, {"\ue0ee", "Log"},
            {"\uef6e", "Report"}, {"\ue868", "Bug"}, {"\ueb8e", "Terminal"},
            {"\ue86f", "Code"}, {"\ue322", "CPU"}, {"\ue1db", "Storage"},
            {"\ue30d", "Board"}, {"\ue92c", "Access"}, {"\ue913", "Touch"},
            // Communication
            {"\ue0cd", "Phone"}, {"\ue0b0", "Call"}, {"\ue0c9", "Message"},
            {"\ue0b7", "Chat"}, {"\ue0be", "Email"}, {"\ue0ba", "Contacts"},
            {"\ue7f4", "Alerts"}, {"\ue7f6", "Silent"}, {"\uef49", "Announce"},
            // Time and weather
            {"\ue8b5", "Clock"}, {"\ue855", "Alarm"}, {"\ue425", "Timer"},
            {"\ue935", "Calendar"}, {"\ue878", "Event"}, {"\ue889", "History"},
            {"\ue88b", "Waiting"},
            // Places
            {"\ue56c", "Food"}, {"\ue541", "Cafe"}, {"\ue540", "Bar"},
            {"\ue53a", "Hotel"}, {"\ue547", "Groceries"}, {"\ue8cc", "Shopping"},
            {"\ue548", "Hospital"}, {"\ue550", "Pharmacy"}, {"\ue53e", "ATM"},
            {"\ue54a", "Laundry"}, {"\uf061", "Shower"}, {"\ue63d", "Toilets"},
            {"\ue91d", "Pets"},
            // Status and misc
            {"\ue88e", "Info"}, {"\ue887", "Help"}, {"\ue002", "Warning"},
            {"\ue000", "Error"}, {"\ue86c", "OK"}, {"\ue5c9", "Cancel"},
            {"\ue838", "Star"}, {"\ue87d", "Favourite"}, {"\ue866", "Bookmark"},
            {"\ue892", "Label"}, {"\ue8b6", "Search"}, {"\ue412", "Camera"},
            {"\ue3f4", "Image"}, {"\uef6b", "QR Code"}, {"\uea5f", "Calculator"},
            {"\ue8e2", "Translate"}, {"\ue894", "Language"}, {"\ue32a", "Security"},
            {"\ue9e0", "Shield"}, {"\ue73c", "Key"}, {"\ue8ad", "Print"},
            {"\ueb43", "Fitness"}, {"\uf109", "Medical"}, {"\ue1eb", "Emergency"}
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

        // The shared, once-per-process face rather than a fresh parse of the asset:
        // this dialog builds a grid of cells and each one would otherwise pay for it.
        android.graphics.Typeface fa = ShortcutButton.iconFont(this);

        android.widget.GridLayout grid = new android.widget.GridLayout(this);
        grid.setColumnCount(cols);
        grid.setRowCount((MATERIAL_ICONS.length + cols - 1) / cols);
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

        for (int idx = 0; idx < MATERIAL_ICONS.length; idx++) {
            String unicode = MATERIAL_ICONS[idx][0];
            String name = MATERIAL_ICONS[idx][1];

            TextView cell = new TextView(this);
            cell.setText(unicode);
            cell.setTypeface(fa);
            cell.setTextSize(22);
            cell.setTextColor(textColor);
            cell.setGravity(Gravity.CENTER);
            // The label column was being read into an unused local. A grid of 184 identical
            // cells is impossible to navigate by touch exploration without it, and it gives
            // the long-press tooltip something to say.
            cell.setContentDescription(name);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                cell.setTooltipText(name);
            }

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
        // Nothing legitimate to write while the group is still uninflated: the container holds
        // none of its views, so this would persist an empty list over the real layout.
        if (shortcutsPending) {
            logLifecycle("saveShortcuts skipped, group not inflated");
            return;
        }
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

    /** Attempts to claim the port before giving up, one per second. */
    private static final int METRIC_SERVER_MAX_RETRIES = 5;
    private static final long METRIC_SERVER_RETRY_MS = 1000;

    /**
     * Whether start() actually bound. NanoHTTPD builds its listener thread only after the
     * bind succeeds, so calling stop() on a server that failed to start dereferences a null
     * thread; onDestroy needs this to know the difference.
     */
    private boolean metricServerStarted = false;
    private int metricServerRetries = 0;

    /** A field, not a lambda at the call site, so onDestroy can actually cancel it. */
    private final Runnable metricServerRetryRunnable = this::bindMetricServer;

    /** Builds the server and publishes its metric map. Binding the socket is deferred. */
    private void createMetricServer() {
        metricServer = new MetricServer(METRIC_SERVER_PORT);
        metricServer.setOnMetricReceivedListener(metric ->
                handler.post(() -> onMetricReceived(metric)));
        pl.net.xtech.launcher.metric.MetricsActivity.setMetricsSource(
                metricServer.getMetrics());
        // The BLE source files metrics straight into the server rather than posting to
        // the socket, so it needs the instance. applyConfig is a no-op unless a device
        // has been chosen and the source switched on.
        pl.net.xtech.launcher.ble.BleSerialClient ble =
                pl.net.xtech.launcher.ble.BleSerialClient.get(this);
        ble.attachServer(metricServer);
        ble.applyConfig();
    }

    /**
     * Binds the metric server, retrying while the port is still held.
     *
     * A relaunched home screen runs onCreate before the outgoing instance reaches onDestroy,
     * so port 8087 can still belong to the previous server and the bind fails EADDRINUSE.
     * That was silent apart from a logcat stack: the reference stayed non-null, so nothing on
     * screen suggested the server was missing, and onDestroy then went on to stop it.
     *
     * The reference is kept even on failure rather than nulled, because MetricsActivity and
     * the add-metric menu read the metric map off it and both work whether or not anything is
     * listening on the socket.
     */
    private void bindMetricServer() {
        try {
            metricServer.start();
            metricServerStarted = true;
            registerMdnsService();
            EventLog.log("HTTP", "metric server listening on port " + METRIC_SERVER_PORT);
        } catch (IOException e) {
            metricServerStarted = false;
            if (metricServerRetries++ < METRIC_SERVER_MAX_RETRIES) {
                EventLog.log("HTTP", "port " + METRIC_SERVER_PORT + " busy, retry "
                        + metricServerRetries + "/" + METRIC_SERVER_MAX_RETRIES
                        + " in " + METRIC_SERVER_RETRY_MS + "ms");
                handler.postDelayed(metricServerRetryRunnable, METRIC_SERVER_RETRY_MS);
            } else {
                android.util.Log.e("Launcher", "Metric server failed to start", e);
                EventLog.log("HTTP", "metric server gave up after "
                        + METRIC_SERVER_MAX_RETRIES + " retries: " + e);
            }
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

    /**
     * Places metrics that were long-pressed on the all-metrics screen. That screen runs
     * in its own task, so it leaves ids in a shared pref queue rather than returning a
     * result; this drains the queue whenever the launcher comes back to the foreground.
     */
    private void drainPendingHomeMetrics() {
        java.util.List<String> ids =
                pl.net.xtech.launcher.metric.MetricsActivity.drainPendingHomeMetrics(this);
        if (ids.isEmpty()) return;
        java.util.Map<String, Metric> source =
                (metricServer != null) ? metricServer.getMetrics() : null;
        long ts = System.currentTimeMillis() / 1000;
        for (String id : ids) {
            Metric m = (source != null) ? source.get(id) : null;
            if (m == null) {
                // Metric has not reported since the queue was written; placeholder until
                // the next update arrives for this id.
                m = new Metric(id, id, "-", "", ts);
            }
            addMetricView(m);
            EventLog.log("METRIC", "placed on home: " + id);
        }
        updateLocationListening();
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
        int[] spot = findFreeSpot(size, size);
        frame.setX(spot[0]);
        frame.setY(spot[1]);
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
        // As with saveShortcuts: an uninflated group would be written out as an empty list.
        if (metricsPending) {
            logLifecycle("saveMetrics skipped, group not inflated");
            return;
        }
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
        // setX/setY rather than margins: saveWidgetLayouts() reads getX()/getY(),
        // which still returns 0 for a margin-positioned child before it is laid out.
        int[] spot = findFreeSpot(widthPx, heightPx);
        frame.setX(spot[0]);
        frame.setY(spot[1]);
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
