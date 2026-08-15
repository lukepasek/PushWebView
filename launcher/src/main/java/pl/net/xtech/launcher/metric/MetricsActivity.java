package pl.net.xtech.launcher.metric;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

import pl.net.xtech.launcher.R;
import pl.net.xtech.launcher.widget.MetricView;

public class MetricsActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "launcher_prefs";

    private FrameLayout container;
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
        root.setBackgroundColor(Color.BLACK);

        ImageView bgView = new ImageView(this);
        bgView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(bgView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        loadWallpaper(bgView);

        container = new FrameLayout(this);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(container, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));

        root.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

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

            curX += tileSize + gap;
            if ((i + 1) % cols == 0) {
                curX = padding;
                curY += tileSize + gap;
            }
            i++;
        }
        // Set container height so ScrollView can scroll to all tiles
        int totalHeight = curY + tileSize + padding;
        container.setMinimumHeight(totalHeight);
    }
}
