package pl.net.xtech.launcher.metric;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import pl.net.xtech.launcher.R;

/**
 * Event log shown as a dialog over the launcher instead of a separate activity, so
 * opening it never takes the home screen out of the foreground.
 */
public class EventLogDialog {

    private static final int REFRESH_MS = 1000;

    private EventLogDialog() {
    }

    public static void show(Context ctx) {
        float dp = ctx.getResources().getDisplayMetrics().density;

        ScrollView scroll = new ScrollView(ctx);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xFF111111);

        TextView logText = new TextView(ctx);
        logText.setTextColor(0xFFCCCCCC);
        logText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        logText.setTypeface(Typeface.MONOSPACE);
        int pad = (int) (12 * dp);
        logText.setPadding(pad, pad, pad, pad);
        scroll.addView(logText);

        // An AlertDialog has only the three button slots, and Filter, Clear and Close already
        // hold them, so Copy sits at the top of the custom view instead. Above the log rather
        // than below it, where it would be mistaken for part of the dialog's own button bar.
        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        Button copyBtn = new Button(ctx);
        copyBtn.setText(R.string.copy_log);
        copyBtn.setOnClickListener(v -> copyToClipboard(ctx));
        container.addView(copyBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        container.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Filter and Clear live in the dialog's own button bar rather than inside the
        // custom view, so they stay pinned below the scrolling log whatever its length.
        // Ordering in the bar is neutral, negative, positive -> Filter, Clear, Close.
        AlertDialog dlg = new AlertDialog.Builder(ctx)
                .setTitle(R.string.event_log_title)
                .setView(container)
                .setNeutralButton("Filter", null)
                .setNegativeButton("Clear", null)
                .setPositiveButton("Close", null)
                .create();

        // Poll while visible, exactly as the old activity did between onResume/onPause.
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                render(logText);
                handler.postDelayed(this, REFRESH_MS);
            }
        };
        dlg.setOnShowListener(d -> handler.post(refresh));
        dlg.setOnDismissListener(d -> handler.removeCallbacks(refresh));

        render(logText);
        dlg.show();

        // Assigning listeners after show() replaces the built-in dismiss-on-click, which
        // is what keeps Filter and Clear from closing the log. Close keeps the default.
        Button filterBtn = dlg.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (filterBtn != null) {
            filterBtn.setOnClickListener(v -> showFilterDialog(ctx));
        }
        Button clearBtn = dlg.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (clearBtn != null) {
            clearBtn.setOnClickListener(v -> {
                EventLog.clear();
                render(logText);
            });
        }

        // A wrap-content dialog would collapse to the button row when the log is empty.
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout((int) (dm.widthPixels * 0.95f),
                    (int) (dm.heightPixels * 0.8f));
        }
    }

    /**
     * Copies the log as it is displayed -- newest first, filtered exactly as on screen -- so
     * what lands in the paste matches what was being looked at.
     */
    private static void copyToClipboard(Context ctx) {
        // One read of the log, counted from the text that was actually copied: the server and
        // the pollers keep logging, so reading it twice could report a count for lines that
        // are not in the clipboard.
        List<String> entries = EventLog.getEntries();
        LogExport.copy(ctx, ctx.getString(R.string.event_log_title),
                LogExport.asText(entries));
        // Android 13 and up shows its own confirmation for a clipboard write, so a toast
        // there would say the same thing twice.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(ctx, ctx.getString(R.string.copy_log_done, entries.size()),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private static void render(TextView logText) {
        StringBuilder sb = new StringBuilder();
        for (String entry : EventLog.getEntries()) {
            sb.append(entry).append('\n');
        }
        if (sb.length() == 0) sb.append("No events logged yet");
        logText.setText(sb);
    }

    private static void showFilterDialog(Context ctx) {
        String[] tags = EventLog.ALL_TAGS;
        Set<String> enabled = EventLog.getEnabledTags();
        boolean[] checked = new boolean[tags.length];
        for (int i = 0; i < tags.length; i++) {
            checked[i] = enabled.contains(tags[i]);
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Log Filter")
                .setMultiChoiceItems(tags, checked, (d, which, isChecked) ->
                        checked[which] = isChecked)
                .setPositiveButton("Apply", (d, w) -> {
                    Set<String> selected = new HashSet<>();
                    for (int i = 0; i < tags.length; i++) {
                        if (checked[i]) selected.add(tags[i]);
                    }
                    EventLog.saveConfig(ctx, selected);
                })
                .setNeutralButton("All", (d, w) -> {
                    Set<String> all = new HashSet<>();
                    for (String t : tags) all.add(t);
                    EventLog.saveConfig(ctx, all);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
