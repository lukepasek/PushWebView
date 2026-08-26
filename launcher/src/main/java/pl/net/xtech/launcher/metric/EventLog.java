package pl.net.xtech.launcher.metric;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class EventLog {

    /**
     * Deep enough to outlast the restart churn. Each restart writes around fifteen lifecycle
     * and intent lines, so at the observed rate the old 500 entry buffer turned over in a
     * couple of minutes and evicted exactly the rare events worth keeping: a key press that
     * happened before the restart it caused was gone before the log could be exported.
     */
    public static final int MAX_ENTRIES = 4000;
    /**
     * BLE is split across two tags on purpose. Connection events are rare and are the ones
     * worth having after the fact, so they are on by default and persisted; received frames
     * arrive at whatever rate the sensor reports and would otherwise evict everything else
     * from the ring buffer, so they get a tag of their own that can be switched off without
     * losing the connection history.
     */
    public static final String[] ALL_TAGS = {"KEY", "INPUT", "GESTURE", "VOICE", "INTENT", "METRIC", "HTTP", "LIFECYCLE", "WALLPAPER", "MEDIA", "LOCATION", "BLE", "BLE_RX"};
    private static final List<String> entries = new ArrayList<>();
    private static final SimpleDateFormat fmt =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    /**
     * Tags on for a fresh install. METRIC is deliberately absent: metrics arrive from the
     * server and the sensor pollers continuously, and leaving it on means the 500 entries are
     * all metrics by the time anyone opens the log. It is still available in the filter.
     */
    private static final String[] DEFAULT_TAGS = {"KEY", "INPUT", "GESTURE", "VOICE", "INTENT", "HTTP", "LIFECYCLE", "MEDIA", "LOCATION", "BLE", "BLE_RX"};
    private static Set<String> enabledTags = new HashSet<>(Arrays.asList(DEFAULT_TAGS));

    private static final String PREFS_NAME = "launcher_prefs";
    private static final String PREF_TAGS = "event_log_tags";
    private static final String PREF_KNOWN_TAGS = "event_log_known_tags";

    /**
     * Tags whose lines are mirrored to disk so they outlive the process. Without this the
     * log starts empty after a restart, which hides the very thing a restart needs to
     * explain: whether a key arrived first, and whether the activity was recreated inside a
     * surviving process or the whole process was killed and relaunched. KEY is in the set
     * because a press that restarts the app is worthless as evidence if the line describing
     * it dies with the process; it stays affordable because key presses are made by hand.
     * METRIC, HTTP and GESTURE arrive far too often to write synchronously.
     *
     * BLE is here for the same reason as LIFECYCLE: a sensor that dropped out before a restart
     * is only diagnosable if the disconnect outlived the process that saw it. BLE_RX is
     * deliberately absent, being one line per sensor reading.
     */
    private static final Set<String> PERSIST_TAGS =
            new HashSet<>(Arrays.asList("LIFECYCLE", "INTENT", "KEY", "BLE"));
    private static final int MAX_PERSISTED = 4000;
    /** Lines the file may exceed MAX_PERSISTED by before it is rewritten trimmed. */
    private static final int PERSIST_SLACK = 500;

    private static File logFile;
    /** Owned by diskExecutor: every read and write of it happens on that one thread. */
    private static int persistedCount;

    /**
     * Persisted lines go to disk on one background thread rather than inline. Each line used
     * to be an open, append and close on whichever thread logged it, which during startup put
     * a handful of file operations straight onto the critical path. One thread keeps them in
     * order, and flush() covers the single caller that cannot afford to lose them.
     */
    private static final java.util.concurrent.ExecutorService diskExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "eventlog-disk");
                t.setDaemon(true);
                return t;
            });

    /**
     * Blocks until everything queued is written, by waiting on an empty task behind it. Used
     * by the crash handler, where the process is about to stop existing.
     *
     * Must not be called while holding this class's monitor: the disk thread takes it to
     * restore the log, so waiting for that thread from inside a synchronized method here
     * would deadlock. That is why this method is not itself synchronized.
     */
    public static void flush() {
        try {
            diskExecutor.submit(() -> {
            }).get(2, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
    }

    public static void loadConfig(Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        Set<String> saved = prefs.getStringSet(PREF_TAGS, null);
        if (saved != null) {
            enabledTags = new HashSet<>(saved);
            // A tag added to the app since the last save has never been offered in the filter,
            // so it starts at its default; a tag the user has already seen keeps whatever they
            // chose. The previous version inferred "new" from the size of the saved set, which
            // meant switching any default tag off was undone on the next launch.
            //
            // The saved set records only the enabled tags, so on the first run after this
            // change -- when no known set exists yet -- an unchecked tag is indistinguishable
            // from one that did not exist, and the defaults come back on once. From then on
            // the choice sticks.
            Set<String> known = prefs.getStringSet(PREF_KNOWN_TAGS, null);
            boolean updated = known == null;
            for (String tag : ALL_TAGS) {
                if (known != null && known.contains(tag)) continue;
                if (isDefaultTag(tag) && enabledTags.add(tag)) updated = true;
            }
            if (updated) saveConfig(ctx, enabledTags);
        }
        openPersistedLog(ctx);
    }

    private static boolean isDefaultTag(String tag) {
        for (String d : DEFAULT_TAGS) {
            if (d.equals(tag)) return true;
        }
        return false;
    }

    /**
     * Restores the persisted lines and stamps a process boundary. Called from loadConfig
     * after the tag set is known, so a disabled tag is not written to disk.
     */
    private static synchronized void openPersistedLog(Context ctx) {
        if (logFile != null) return;
        logFile = new File(ctx.getFilesDir(), "eventlog.txt");
        // Queued before the marker below so the read sees the file as the last process left
        // it. Nothing needs the restored lines synchronously: they are all older than
        // anything this process logs, so they can join the list late without disturbing its
        // order, and keeping the read off the caller's thread keeps it off startup.
        diskExecutor.execute(EventLog::restorePersisted);
        log("LIFECYCLE", "---- process start pid=" + android.os.Process.myPid() + " ----");
    }

    private static synchronized void restorePersisted() {
        List<String> previous = readPersisted();
        persistedCount = previous.size();
        // entries is newest-first and holds only this process's lines, so every restored line
        // appends after them, newest-restored first.
        for (int i = previous.size() - 1; i >= 0 && entries.size() < MAX_ENTRIES; i--) {
            entries.add(previous.get(i));
        }
    }

    private static List<String> readPersisted() {
        List<String> out = new ArrayList<>();
        if (logFile == null || !logFile.exists()) return out;
        try (BufferedReader r = new BufferedReader(new FileReader(logFile))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (!line.isEmpty()) out.add(line);
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    private static void persist(String tag, String line) {
        if (logFile == null || !PERSIST_TAGS.contains(tag)) return;
        diskExecutor.execute(() -> append(line));
    }

    private static void append(String line) {
        try (FileWriter w = new FileWriter(logFile, true)) {
            w.write(line);
            w.write('\n');
        } catch (IOException e) {
            return;
        }
        if (++persistedCount > MAX_PERSISTED + PERSIST_SLACK) {
            List<String> keep = readPersisted();
            if (keep.size() > MAX_PERSISTED) {
                keep = keep.subList(keep.size() - MAX_PERSISTED, keep.size());
            }
            try (FileWriter w = new FileWriter(logFile, false)) {
                for (String l : keep) {
                    w.write(l);
                    w.write('\n');
                }
                persistedCount = keep.size();
            } catch (IOException ignored) {
            }
        }
    }

    public static void saveConfig(Context ctx, Set<String> tags) {
        enabledTags = new HashSet<>(tags);
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putStringSet(PREF_TAGS, enabledTags)
                // Recording which tags have been shown in the filter is what lets a genuinely
                // new tag arrive enabled without resurrecting one the user turned off.
                .putStringSet(PREF_KNOWN_TAGS, new HashSet<>(Arrays.asList(ALL_TAGS)))
                .apply();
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
        persist(tag, line);
    }

    public static synchronized List<String> getEntries() {
        return new ArrayList<>(entries);
    }

    public static synchronized void clear() {
        entries.clear();
        if (logFile == null) return;
        // On the disk thread like every other file operation, so it cannot land between a
        // queued append and the count that append is about to bump.
        diskExecutor.execute(() -> {
            logFile.delete();
            persistedCount = 0;
        });
    }
}
