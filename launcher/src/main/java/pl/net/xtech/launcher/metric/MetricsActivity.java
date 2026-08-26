package pl.net.xtech.launcher.metric;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import pl.net.xtech.launcher.R;
import pl.net.xtech.launcher.widget.MetricView;

public class MetricsActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "launcher_prefs";

    /** Metric ids long-pressed here and waiting for HomeActivity to place them. */
    public static final String KEY_PENDING_HOME_METRICS = "pending_home_metrics";

    private FrameLayout container;
    private ImageButton addToHomeButton;
    private String pendingMetricId;
    private String pendingMetricName;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private static Map<String, Metric> metricsSource;
    private int touchCount = 0;
    private GestureDetector gestureDetector;

    public static void setMetricsSource(Map<String, Metric> source) {
        metricsSource = source;
    }

    private final Runnable refreshRunnable = new Runnable() {
        @Override
        public void run() {
            refreshMetrics();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);

        // Honour the main screen's "Draw Own Background" setting. When it is off
        // HomeActivity paints nothing and lets Theme.Launcher's windowShowWallpaper
        // expose the system wallpaper; this screen shares that theme, so leaving the
        // root transparent gives it the same look instead of an opaque black slab.
        SharedPreferences bgPrefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (bgPrefs.getBoolean("draw_own_bg", false)) {
            root.setBackgroundColor(Color.BLACK);

            ImageView bgView = new ImageView(this);
            bgView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            root.addView(bgView, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            loadWallpaper(bgView);
        }

        container = new FrameLayout(this);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(container, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));

        root.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        createAddToHomeButton(root);

        setContentView(root);

        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        hideSystemBars();

        if (getSupportActionBar() != null) {
            getSupportActionBar().hide();
        }

        gestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            private static final int SWIPE_THRESHOLD = 100;
            private static final int SWIPE_VELOCITY_THRESHOLD = 100;

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null) return false;
                float diffX = e2.getX() - e1.getX();
                if (Math.abs(diffX) > Math.abs(e2.getY() - e1.getY())
                        && -diffX > SWIPE_THRESHOLD
                        && Math.abs(vx) > SWIPE_VELOCITY_THRESHOLD) {
                    finish();
                    return true;
                }
                return false;
            }
        });

        refreshMetrics();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        handler.post(refreshRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refreshRunnable);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        gestureDetector.onTouchEvent(event);
        return super.dispatchTouchEvent(event);
    }

    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.view.WindowInsetsController controller =
                    getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(android.view.WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (metricsSource == null) return super.onTouchEvent(event);
        long ts = System.currentTimeMillis() / 1000;
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            touchCount++;
            metricsSource.put("touch_count", new Metric("touch_count", "Touch Count",
                    String.valueOf(touchCount), "", ts));
        }
        if (event.getAction() == MotionEvent.ACTION_DOWN
                || event.getAction() == MotionEvent.ACTION_MOVE) {
            metricsSource.put("touch_x", new Metric("touch_x", "Touch X",
                    String.valueOf((int) event.getX()), "px", ts));
            metricsSource.put("touch_y", new Metric("touch_y", "Touch Y",
                    String.valueOf((int) event.getY()), "px", ts));
        }
        return super.onTouchEvent(event);
    }

    private void loadWallpaper(ImageView bgView) {
        new Thread(() -> {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            String bgPath = prefs.getString("background_path", null);
            Bitmap bmp = null;
            if (bgPath != null && new File(bgPath).exists()) {
                bmp = BitmapFactory.decodeFile(bgPath);
            } else {
                try (InputStream is = getAssets().open("wallpaper.png")) {
                    bmp = BitmapFactory.decodeStream(is);
                } catch (IOException e1) {
                    try (InputStream is = getAssets().open("wallpaper.jpg")) {
                        bmp = BitmapFactory.decodeStream(is);
                    } catch (IOException ignored) {}
                }
            }
            if (bmp != null) {
                final Bitmap finalBmp = bmp;
                bgView.post(() -> bgView.setImageBitmap(finalBmp));
            }
        }).start();
    }

    private void createAddToHomeButton(FrameLayout root) {
        float density = getResources().getDisplayMetrics().density;
        int size = (int) (60 * density);
        int margin = (int) (16 * density);

        addToHomeButton = new ImageButton(this);
        addToHomeButton.setImageResource(android.R.drawable.ic_input_add);
        addToHomeButton.setColorFilter(Color.WHITE);
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        bg.setColor(0xCC333333);
        addToHomeButton.setBackground(bg);
        addToHomeButton.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int iconPad = (int) (size * 0.25f);
        addToHomeButton.setPadding(iconPad, iconPad, iconPad, iconPad);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = margin;
        lp.bottomMargin = margin;
        addToHomeButton.setLayoutParams(lp);
        addToHomeButton.setVisibility(View.GONE);
        addToHomeButton.setOnClickListener(v -> {
            if (pendingMetricId != null) {
                queueForHome(this, pendingMetricId);
                Toast.makeText(this, "Added " + pendingMetricName + " to home",
                        Toast.LENGTH_SHORT).show();
            }
            hideAddToHomeButton();
        });
        root.addView(addToHomeButton);
    }

    private void showAddToHomeButton(String metricId, String metricName) {
        pendingMetricId = metricId;
        pendingMetricName = metricName;
        applySelectionHighlight();
        addToHomeButton.setVisibility(View.VISIBLE);
        addToHomeButton.setAlpha(0f);
        addToHomeButton.animate().alpha(1f).setDuration(150).start();
    }

    private void hideAddToHomeButton() {
        pendingMetricId = null;
        pendingMetricName = null;
        applySelectionHighlight();
        addToHomeButton.animate().alpha(0f).setDuration(150).withEndAction(() ->
                addToHomeButton.setVisibility(View.GONE)).start();
    }

    /**
     * Drives the outline from the pending id rather than a remembered view, so it stays
     * on the right tile when refreshMetrics() recycles views by index.
     */
    private void applySelectionHighlight() {
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            if (child instanceof MetricView) {
                MetricView mv = (MetricView) child;
                mv.setAddSelected(mv.getMetricId().equals(pendingMetricId));
            }
        }
    }

    /**
     * Hands a metric to HomeActivity. It lives in a different task -- the launcher is
     * singleInstance -- so a shared pref queue is used rather than an activity result.
     */
    public static void queueForHome(Context ctx, String metricId) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        List<String> ids = readPendingHomeMetrics(prefs);
        if (!ids.contains(metricId)) ids.add(metricId);
        JSONArray arr = new JSONArray();
        for (String id : ids) arr.put(id);
        prefs.edit().putString(KEY_PENDING_HOME_METRICS, arr.toString()).apply();
        EventLog.log("METRIC", "queued for home: " + metricId);
    }

    /** Returns and clears the queue. Called by HomeActivity when it resumes. */
    public static List<String> drainPendingHomeMetrics(Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        List<String> ids = readPendingHomeMetrics(prefs);
        if (!ids.isEmpty()) {
            prefs.edit().remove(KEY_PENDING_HOME_METRICS).apply();
        }
        return ids;
    }

    private static List<String> readPendingHomeMetrics(SharedPreferences prefs) {
        List<String> ids = new ArrayList<>();
        String json = prefs.getString(KEY_PENDING_HOME_METRICS, null);
        if (json == null) return ids;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                ids.add(arr.getString(i));
            }
        } catch (JSONException ignored) {
        }
        return ids;
    }

    private void refreshMetrics() {
        if (metricsSource == null || metricsSource.isEmpty()) {
            container.removeAllViews();
            TextView empty = new TextView(this);
            empty.setText(R.string.no_metrics_available);
            empty.setTextColor(Color.WHITE);
            empty.setTextSize(16);
            float dp = getResources().getDisplayMetrics().density;
            int pad = (int) (24 * dp);
            empty.setPadding(pad, pad, pad, pad);
            container.addView(empty);
            return;
        }

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean metricBg = prefs.getBoolean("metric_background", true);

        if (container.getChildCount() != metricsSource.size()) {
            container.removeAllViews();
        }

        float density = getResources().getDisplayMetrics().density;
        int padding = (int) (16 * density);
        int gap = (int) (12 * density);
        int cols = Math.max(1, (container.getWidth() > 0 ? container.getWidth()
                : getResources().getDisplayMetrics().widthPixels) / (int) (96 * density));
        int availableWidth = (container.getWidth() > 0 ? container.getWidth()
                : getResources().getDisplayMetrics().widthPixels) - padding * 2;
        int tileSize = (availableWidth - gap * (cols - 1)) / cols;

        int i = 0;
        int curX = padding;
        int curY = padding;
        for (Map.Entry<String, Metric> entry : metricsSource.entrySet()) {
            Metric m = entry.getValue();
            if (i < container.getChildCount()) {
                View child = container.getChildAt(i);
                if (child instanceof MetricView) {
                    ((MetricView) child).updateValue(m.value, m.unit);
                    child.setX(curX);
                    child.setY(curY);
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) child.getLayoutParams();
                    lp.width = tileSize;
                    lp.height = tileSize;
                    child.setLayoutParams(lp);
                }
            } else {
                MetricView mv = new MetricView(this, m.id, m.name, m.value, m.unit, metricBg);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(tileSize, tileSize);
                mv.setLayoutParams(lp);
                mv.setX(curX);
                mv.setY(curY);
                container.addView(mv);
            }

            // Rebound each pass: tiles are recycled by index, so the metric a given
            // view represents can change between refreshes.
            View tile = container.getChildAt(i);
            if (tile != null) {
                final String metricId = m.id;
                final String metricName = m.name;
                tile.setOnLongClickListener(v -> {
                    showAddToHomeButton(metricId, metricName);
                    return true;
                });
            }

            curX += tileSize + gap;
            if ((i + 1) % cols == 0) {
                curX = padding;
                curY += tileSize + gap;
            }
            i++;
        }
        applySelectionHighlight();

        // Set container height so ScrollView can scroll to all tiles
        int totalHeight = curY + tileSize + padding;
        container.setMinimumHeight(totalHeight);
    }
}
