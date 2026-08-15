package pl.net.xtech.launcher.metric;

import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.HashSet;
import java.util.Set;

import pl.net.xtech.launcher.R;

public class EventLogActivity extends AppCompatActivity {

    private TextView logText;
    private ScrollView scroll;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable refreshRunnable = new Runnable() {
        @Override
        public void run() {
            refreshLog();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF111111);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        logText = new TextView(this);
        logText.setTextColor(0xFFCCCCCC);
        logText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        logText.setTypeface(Typeface.MONOSPACE);
        float dp = getResources().getDisplayMetrics().density;
        int pad = (int) (12 * dp);
        logText.setPadding(pad, pad, pad, pad);

        scroll.addView(logText);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER);
        int btnPad = (int) (8 * dp);
        buttons.setPadding(btnPad, btnPad, btnPad, btnPad);

        Button filterBtn = new Button(this);
        filterBtn.setText("Filter");
        filterBtn.setOnClickListener(v -> showFilterDialog());
        buttons.addView(filterBtn);

        Button clearBtn = new Button(this);
        clearBtn.setText("Clear");
        clearBtn.setOnClickListener(v -> { EventLog.clear(); refreshLog(); });
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clearLp.leftMargin = btnPad;
        clearBtn.setLayoutParams(clearLp);
        buttons.addView(clearBtn);

        root.addView(buttons);

        setContentView(root);

        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(R.string.event_log_title);
        }

        refreshLog();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refreshRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refreshRunnable);
    }

    private void refreshLog() {
        StringBuilder sb = new StringBuilder();
        for (String entry : EventLog.getEntries()) {
            sb.append(entry).append('\n');
        }
        if (sb.length() == 0) sb.append("No events logged yet");
        logText.setText(sb);
    }

    private void showFilterDialog() {
        String[] tags = EventLog.ALL_TAGS;
        Set<String> enabled = EventLog.getEnabledTags();
        boolean[] checked = new boolean[tags.length];
        for (int i = 0; i < tags.length; i++) {
            checked[i] = enabled.contains(tags[i]);
        }
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Log Filter")
                .setMultiChoiceItems(tags, checked, (d, which, isChecked) ->
                        checked[which] = isChecked)
                .setPositiveButton("Apply", (d, w) -> {
                    Set<String> selected = new HashSet<>();
                    for (int i = 0; i < tags.length; i++) {
                        if (checked[i]) selected.add(tags[i]);
                    }
                    EventLog.saveConfig(this, selected);
                })
                .setNeutralButton("All", (d, w) -> {
                    Set<String> all = new HashSet<>();
                    for (String t : tags) all.add(t);
                    EventLog.saveConfig(this, all);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
