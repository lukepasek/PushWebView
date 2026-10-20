package com.example.launcher;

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

import com.example.launcher.metric.Metric;
import com.example.launcher.metric.MetricServer;
import com.example.launcher.overlay.RoundCornersService;
import com.example.launcher.service.MediaNotificationListener;
import com.example.launcher.settings.SettingsActivity;
import com.example.launcher.widget.MetricView;
import com.example.launcher.widget.ShortcutButton;
import com.example.launcher.widget.SquigglySeekBar;
import com.example.launcher.widget.WidgetFrame;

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

public class HomeActivity extends AppCompatActivity {

    private static final int APPWIDGET_HOST_ID = 1024;
    private static final long BARS_AUTO_HIDE_DELAY_MS = 3000;
    private static final String PREFS_NAME = "launcher_prefs";
    private static final String KEY_BACKGROUND_PATH = "background_path";
    private static final String KEY_SHOW_CLOCK = "show_clock";
    private static final String KEY_CLOCK_FORMAT = "clock_format";
    private static final String KEY_CLOCK_COLOR = "clock_color";
    private static final String KEY_CLOCK_SIZE = "clock_size";
    private static final String KEY_CLOCK_FONT = "clock_font";
    private static final String KEY_SHOW_DATE = "show_date";
    private static final String KEY_DATE_FORMAT = "date_format";
    private static final String KEY_WIDGET_IDS = "widget_ids";
    private static final String KEY_WIDGET_LAYOUTS = "widget_layouts";
    private static final String KEY_SHORTCUTS = "shortcuts";
    private static final String KEY_METRICS = "metrics";
    private static final int METRIC_SERVER_PORT = 8087;

    private ImageView backgroundImageView;
    private TextClock clockView;
    private TextClock dateView;
    private FrameLayout widgetContainer;
    private MetricServer metricServer;
    private AppWidgetHost appWidgetHost;
    private AppWidgetManager appWidgetManager;
    private GestureDetectorCompat gestureDetector;
    private Handler handler;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private final Runnable hideBarsRunnable = this::hideSystemBars;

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
    private TextView mediaTitle;
    private TextView mediaArtist;
    private SquigglySeekBar mediaSeekBar;
    private TextView mediaTimeElapsed;
    private TextView mediaTimeTotal;
    private ImageButton btnPlayPause;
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
        // Launcher should not exit on back press
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);

        handler = new Handler(Looper.getMainLooper());
        appWidgetManager = AppWidgetManager.getInstance(this);
        appWidgetHost = new AppWidgetHost(this, APPWIDGET_HOST_ID);

        backgroundImageView = findViewById(R.id.backgroundImageView);
        clockView = findViewById(R.id.clockView);
        dateView = findViewById(R.id.dateView);
        widgetContainer = findViewById(R.id.widgetContainer);

        setupMediaControls();
        setupGestureDetector();
        setupLongPressMenu();
        loadPreferences();
        restoreWidgets();
        restoreShortcuts();
        restoreMetrics();
        startMetricServer();
        handler.post(uptimeRunnable);
        hideSystemBars();
        checkNotificationListenerPermission();
        startRoundCornersIfEnabled();
    }

    @Override
    protected void onResume() {
        super.onResume();
        appWidgetHost.startListening();
        loadPreferences();
        connectToMediaSession();
        handler.post(mediaUpdateRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        appWidgetHost.stopListening();
        handler.removeCallbacks(hideBarsRunnable);
        handler.removeCallbacks(mediaUpdateRunnable);
        disconnectMediaSession();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(hideBarsRunnable);
        handler.removeCallbacks(mediaUpdateRunnable);
        handler.removeCallbacks(uptimeRunnable);
        if (metricServer != null) metricServer.stop();
        executor.shutdown();
    }

    // -------------------------------------------------------------------------
    // Notification listener permission check
    // -------------------------------------------------------------------------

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
        rootView.setOnClickListener(v -> exitAllEditModes());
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
                getString(R.string.menu_auto_align)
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
                    } else {
                        autoAlignItems();
                    }
                })
                .show();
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
        FrameLayout.LayoutParams movedLp = (FrameLayout.LayoutParams) moved.getLayoutParams();
        float mx = moved.getX();
        float my = moved.getY();
        int mw = movedLp.width;
        int mh = movedLp.height;

        for (int i = 0; i < widgetContainer.getChildCount(); i++) {
            View child = widgetContainer.getChildAt(i);
            if (!(child instanceof WidgetFrame) || child == moved) continue;
            WidgetFrame other = (WidgetFrame) child;
            FrameLayout.LayoutParams otherLp = (FrameLayout.LayoutParams) other.getLayoutParams();
            float ox = other.getX();
            float oy = other.getY();
            int ow = otherLp.width;
            int oh = otherLp.height;

            if (mx < ox + ow && mx + mw > ox && my < oy + oh && my + mh > oy) {
                // Overlap detected — push the moved frame to nearest edge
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

        // Keep within screen bounds
        int containerW = widgetContainer.getWidth();
        int containerH = widgetContainer.getHeight();
        if (moved.getX() < 0) moved.setX(0);
        if (moved.getY() < 0) moved.setY(0);
        if (moved.getX() + mw > containerW) moved.setX(containerW - mw);
        if (moved.getY() + mh > containerH) moved.setY(containerH - mh);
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

        clockView.setVisibility(showClock ? View.VISIBLE : View.GONE);
        clockView.setFormat12Hour(clockFormat);
        clockView.setFormat24Hour(clockFormat);
        clockView.setTextColor(clockColor);
        clockView.setTextSize(TypedValue.COMPLEX_UNIT_SP, clockSize);
        clockView.setTypeface(Typeface.create(clockFont, Typeface.NORMAL));

        dateView.setVisibility(showDate ? View.VISIBLE : View.GONE);
        dateView.setFormat12Hour(dateFormat);
        dateView.setFormat24Hour(dateFormat);
        dateView.setTextColor(clockColor);
        dateView.setTypeface(Typeface.create(clockFont, Typeface.NORMAL));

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
            // Use bundled wallpaper as default
            executor.execute(() -> {
                try (InputStream is = getAssets().open("wallpaper.png")) {
                    Bitmap bmp = BitmapFactory.decodeStream(is);
                    if (bmp != null) {
                        handler.post(() -> backgroundImageView.setImageBitmap(bmp));
                    }
                } catch (IOException ignored) {
                    handler.post(() -> backgroundImageView.setImageDrawable(null));
                }
            });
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
    // Media playback controls
    // -------------------------------------------------------------------------

    private void setupMediaControls() {
        mediaControlsContainer = findViewById(R.id.mediaControlsContainer);
        mediaTitle = findViewById(R.id.mediaTitle);
        mediaArtist = findViewById(R.id.mediaArtist);
        mediaSeekBar = findViewById(R.id.mediaSeekBar);
        mediaTimeElapsed = findViewById(R.id.mediaTimeElapsed);
        mediaTimeTotal = findViewById(R.id.mediaTimeTotal);
        btnPlayPause = findViewById(R.id.btnPlayPause);
        ImageButton btnPrev = findViewById(R.id.btnPrev);
        ImageButton btnNext = findViewById(R.id.btnNext);
        ImageButton btnRewind = findViewById(R.id.btnRewind);
        ImageButton btnFastForward = findViewById(R.id.btnFastForward);

        btnPlayPause.setOnClickListener(v -> {
            if (activeMediaController != null) {
                PlaybackState state = activeMediaController.getPlaybackState();
                if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                    activeMediaController.getTransportControls().pause();
                } else {
                    activeMediaController.getTransportControls().play();
                }
            }
        });

        btnPrev.setOnClickListener(v -> {
            if (activeMediaController != null)
                activeMediaController.getTransportControls().skipToPrevious();
        });

        btnNext.setOnClickListener(v -> {
            if (activeMediaController != null)
                activeMediaController.getTransportControls().skipToNext();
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
        if (controller != null) {
            controller.registerCallback(mediaCallback);
            mediaControlsContainer.setVisibility(View.VISIBLE);
            updateMediaMetadata(controller.getMetadata());
            updatePlaybackState(controller.getPlaybackState());
        } else {
            mediaControlsContainer.setVisibility(View.GONE);
            isPlaying = false;
        }
    }

    private void updateMediaMetadata(MediaMetadata metadata) {
        if (metadata == null) {
            mediaTitle.setText("");
            mediaArtist.setText("");
            return;
        }
        CharSequence title = metadata.getText(MediaMetadata.METADATA_KEY_TITLE);
        CharSequence artist = metadata.getText(MediaMetadata.METADATA_KEY_ARTIST);
        mediaTitle.setText(title != null ? title : "");
        mediaArtist.setText(artist != null ? artist : "");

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
        CharSequence[] items = {"Bluetooth", "WiFi", "Mobile Data", "Hotspot", "App Shortcut"};
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.menu_add_shortcut)
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0: addShortcut(ShortcutButton.TYPE_BLUETOOTH, null); break;
                        case 1: addShortcut(ShortcutButton.TYPE_WIFI, null); break;
                        case 2: addShortcut(ShortcutButton.TYPE_MOBILE_DATA, null); break;
                        case 3: addShortcut(ShortcutButton.TYPE_HOTSPOT, null); break;
                        case 4: pickAppForShortcut(); break;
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

        CharSequence[] names = new CharSequence[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            names[i] = apps.get(i).loadLabel(getPackageManager());
        }

        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Select App")
                .setItems(names, (dialog, which) -> {
                    String pkg = apps.get(which).activityInfo.packageName;
                    addShortcut(ShortcutButton.TYPE_APP, pkg);
                })
                .show();
    }

    private void addShortcut(String type, String extra) {
        ShortcutButton btn = new ShortcutButton(this, type, extra);
        float density = getResources().getDisplayMetrics().density;
        int size = (int) (72 * density);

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
        frame.addView(btn, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        frame.setOnWidgetActionListener(new WidgetFrame.OnWidgetActionListener() {
            @Override
            public void onLongPress(WidgetFrame f) {}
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
                int x = obj.getInt("x");
                int y = obj.getInt("y");
                int w = obj.getInt("w");
                int h = obj.getInt("h");
                addShortcutAt(type, extra, x, y, w, h);
            }
        } catch (JSONException ignored) {
        }
    }

    // -------------------------------------------------------------------------
    // Metric server & views
    // -------------------------------------------------------------------------

    private void startMetricServer() {
        metricServer = new MetricServer(METRIC_SERVER_PORT);
        metricServer.setOnMetricReceivedListener(metric ->
                handler.post(() -> onMetricReceived(metric)));
        try {
            metricServer.start();
        } catch (IOException e) {
            android.util.Log.e("Launcher", "Metric server failed to start", e);
        }
    }

    private void onMetricReceived(Metric metric) {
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
        addMetricView(metric);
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
        MetricView mv = new MetricView(this, metric.id, metric.name, metric.value, metric.unit);
        float density = getResources().getDisplayMetrics().density;
        int w = (int) (90 * density);
        int h = (int) (72 * density);

        WidgetFrame frame = wrapMetricInFrame(mv);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        frame.setLayoutParams(lp);
        widgetContainer.addView(frame);
        saveMetrics();
    }

    private void addMetricViewAt(String id, String name, String value, String unit,
                                 int x, int y, int w, int h) {
        MetricView mv = new MetricView(this, id, name, value, unit);

        WidgetFrame frame = wrapMetricInFrame(mv);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        frame.setLayoutParams(lp);
        frame.setX(x);
        frame.setY(y);
        widgetContainer.addView(frame);
    }

    private WidgetFrame wrapMetricInFrame(MetricView mv) {
        WidgetFrame frame = new WidgetFrame(this);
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
