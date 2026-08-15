package pl.net.xtech.launcher.metric;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class EventLog {

    public static final int MAX_ENTRIES = 500;
    public static final String[] ALL_TAGS = {"KEY", "GESTURE", "VOICE", "INTENT", "METRIC", "HTTP", "LIFECYCLE", "WALLPAPER"};
    private static final List<String> entries = new ArrayList<>();
    private static final SimpleDateFormat fmt =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private static final String[] DEFAULT_TAGS = {"KEY", "GESTURE", "VOICE", "INTENT", "METRIC", "HTTP", "LIFECYCLE"};
    private static Set<String> enabledTags = new HashSet<>(Arrays.asList(DEFAULT_TAGS));

    public static void loadConfig(Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences("launcher_prefs", Context.MODE_PRIVATE);
        Set<String> saved = prefs.getStringSet("event_log_tags", null);
        if (saved != null) {
            enabledTags = new HashSet<>(saved);
            // Auto-enable new tags added since last save
            boolean updated = false;
            for (String tag : DEFAULT_TAGS) {
                if (!enabledTags.contains(tag)) {
                    boolean knownDisabled = false;
                    for (String all : ALL_TAGS) {
                        if (all.equals(tag) && saved.size() > 0) {
                            // Tag exists in ALL_TAGS but not in saved — could be new or disabled
                            break;
                        }
                    }
                    // If tag count < ALL_TAGS count, new tags were added
                    if (saved.size() < ALL_TAGS.length) {
                        enabledTags.add(tag);
                        updated = true;
                    }
                }
            }
            if (updated) saveConfig(ctx, enabledTags);
        }
    }

    public static void saveConfig(Context ctx, Set<String> tags) {
        enabledTags = new HashSet<>(tags);
        ctx.getSharedPreferences("launcher_prefs", Context.MODE_PRIVATE)
                .edit().putStringSet("event_log_tags", enabledTags).apply();
    }

    public static Set<String> getEnabledTags() {
        return new HashSet<>(enabledTags);
    }

    public static synchronized void log(String tag, String message) {
        if (!enabledTags.contains(tag)) return;
        String line = fmt.format(new Date()) + " [" + tag + "] " + message;
        entries.add(0, line);
        if (entries.size() > MAX_ENTRIES) {
            entries.remove(entries.size() - 1);
        }
    }

    public static synchronized List<String> getEntries() {
        return new ArrayList<>(entries);
    }

    public static synchronized void clear() {
        entries.clear();
    }
}
