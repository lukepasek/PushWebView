package pl.net.xtech.launcher.metric;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

import pl.net.xtech.launcher.R;

/**
 * Gets this app's logs off the device without a cable, by clipboard or by share intent.
 *
 * An app with no READ_LOGS permission can still run logcat: logd filters the buffer down to
 * the caller's own UID, so what comes back is this app's own output and nothing else. Some
 * ROMs return an empty buffer instead, which is why an empty result falls back to the in-app
 * EventLog rather than handing over a blank clipboard.
 */
public final class LogExport {

    /**
     * Lines kept from the end of the buffer when the log travels as text. EXTRA_TEXT goes
     * through a Binder transaction capped near 1MB and the clipboard is no more generous, so
     * the newest lines are the ones kept: trimming the other end would discard whatever just
     * went wrong.
     */
    private static final int MAX_LINES = 1500;

    /**
     * The same cap for a file, which is bounded by disk rather than by a transaction. High
     * enough to cover the whole buffer logd is willing to hand back in practice, and still
     * bounded so a runaway logger cannot fill the cache.
     */
    private static final int MAX_FILE_LINES = 50000;

    /**
     * Drive's own package. Its upload activity is not part of any public API, so the intent
     * names the package and lets the system resolve the activity; a missing package simply
     * means the chooser is used instead.
     */
    private static final String DRIVE_PACKAGE = "com.google.android.apps.docs";

    private LogExport() {
    }

    /** Puts text on the clipboard. Shared with the event log dialog's own copy button. */
    public static void copy(Context ctx, CharSequence label, String text) {
        ClipboardManager cm =
                (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return;
        cm.setPrimaryClip(ClipData.newPlainText(label, text));
    }

    /**
     * Collects the log off the main thread, then copies and offers it for sharing.
     *
     * The copy happens before the share on purpose. Sharing starts another activity, which
     * takes the home screen out of the foreground for as long as the chooser is up, and if the
     * user backs out of it or there is nothing installed to share to, the clipboard still has
     * the log.
     */
    public static void copyAndShare(Context ctx) {
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String log = collect(ctx, MAX_LINES);
            int lines = countLines(log);
            main.post(() -> {
                copy(ctx, ctx.getString(R.string.logcat_subject), log);
                Toast.makeText(ctx, ctx.getString(R.string.logcat_copied, lines),
                        Toast.LENGTH_SHORT).show();
                share(ctx, log);
            });
        }, "log-export").start();
    }

    /**
     * Writes the two logs out as files and offers them to the Drive app, or to a chooser if
     * Drive is not installed.
     *
     * Files rather than EXTRA_TEXT because Drive's upload target only accepts a stream: given
     * text it has nothing to name or store. Two of them rather than one concatenation because
     * the sources answer different questions -- logcat covers the whole process including the
     * framework's own complaints, the event log covers only what this app chose to record but
     * survives the restarts that wipe logcat -- and one is often readable when the other is
     * empty on ROMs that hand back a filtered buffer.
     */
    public static void saveAndShareFiles(Context ctx) {
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            // One stamp for both files, so a pair from the same export sorts together and can
            // be told apart from a neighbouring one by name alone.
            String stamp = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
                    .format(new Date());
            String logcat = collect(ctx, MAX_FILE_LINES);
            String events = header(ctx) + "\n\n-- event log, newest first --\n"
                    + asText(EventLog.getEntries());

            File dir = new File(ctx.getCacheDir(), "logs");
            if (!dir.mkdirs() && !dir.isDirectory()) {
                main.post(() -> Toast.makeText(ctx, R.string.logcat_write_failed,
                        Toast.LENGTH_LONG).show());
                return;
            }
            prune(dir);

            ArrayList<Uri> uris = new ArrayList<>();
            addFile(ctx, uris, dir, "logcat_" + stamp + ".txt", logcat);
            addFile(ctx, uris, dir, "eventlog_" + stamp + ".txt", events);
            main.post(() -> {
                if (uris.isEmpty()) {
                    Toast.makeText(ctx, R.string.logcat_write_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                sendFiles(ctx, uris);
            });
        }, "log-export-files").start();
    }

    /**
     * Drops exports from earlier sessions. Not the ones from the last hour: a share target may
     * read the stream well after the chooser is gone -- Drive queues the upload and comes back
     * for the bytes -- so deleting on the next export could truncate an upload still in
     * flight. An hour is longer than any upload of a file this size.
     */
    private static void prune(File dir) {
        File[] existing = dir.listFiles();
        if (existing == null) return;
        long cutoff = System.currentTimeMillis() - 60 * 60 * 1000L;
        for (File f : existing) {
            if (f.lastModified() < cutoff) f.delete();
        }
    }

    /** Writes one file and appends its shareable URI. A file that fails to write is skipped. */
    private static void addFile(Context ctx, List<Uri> uris, File dir, String name, String text) {
        File f = new File(dir, name);
        try (Writer w = new OutputStreamWriter(
                new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write(text);
        } catch (Exception e) {
            return;
        }
        try {
            uris.add(FileProvider.getUriForFile(ctx, authority(ctx), f));
        } catch (IllegalArgumentException e) {
            // Only thrown when the path is outside every <paths> entry, which would mean
            // file_paths.xml and the directory above have drifted apart.
        }
    }

    private static String authority(Context ctx) {
        return ctx.getPackageName() + ".logs";
    }

    /**
     * Sends the files straight to Drive when it is installed, and falls back to the chooser
     * otherwise. Going direct is the point of the button: the chooser on this device lists
     * enough text targets that picking Drive out of it is a two-step detour on a screen the
     * driver is not meant to be reading.
     */
    private static void sendFiles(Context ctx, ArrayList<Uri> uris) {
        Intent send = new Intent(Intent.ACTION_SEND_MULTIPLE)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, ctx.getString(R.string.logcat_subject))
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                // The launcher is the home task, so anything started from here needs its own.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // The read grant travels with the intent's ClipData, not with EXTRA_STREAM. The
        // platform migrates one to the other when the send is started directly, but a chooser
        // sits in between here, so the ClipData is built explicitly for both routes.
        ClipData clip = ClipData.newUri(ctx.getContentResolver(),
                ctx.getString(R.string.logcat_subject), uris.get(0));
        for (int i = 1; i < uris.size(); i++) {
            clip.addItem(new ClipData.Item(uris.get(i)));
        }
        send.setClipData(clip);

        Intent drive = new Intent(send).setPackage(DRIVE_PACKAGE);
        if (drive.resolveActivity(ctx.getPackageManager()) != null) {
            try {
                ctx.startActivity(drive);
                Toast.makeText(ctx, ctx.getString(R.string.logcat_files_saved, uris.size()),
                        Toast.LENGTH_SHORT).show();
                return;
            } catch (ActivityNotFoundException ignored) {
                // Resolved a moment ago; fall through to the chooser rather than dead-ending.
            }
        }
        Intent chooser = Intent.createChooser(send, ctx.getString(R.string.logcat_share));
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(chooser);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(ctx, R.string.logcat_no_share_target, Toast.LENGTH_LONG).show();
        }
    }

    private static String collect(Context ctx, int maxLines) {
        StringBuilder sb = new StringBuilder(header(ctx)).append("\n\n");
        Deque<String> tail = new ArrayDeque<>();
        String failure = null;
        java.lang.Process proc = null;
        try {
            // --pid arrived in Android 7. Below that the UID filter is the only narrowing
            // available, which is enough on a single-process app like this one.
            String[] cmd = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                    ? new String[]{"logcat", "-d", "-v", "threadtime",
                            "--pid=" + Process.myPid()}
                    : new String[]{"logcat", "-d", "-v", "threadtime"};
            proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(proc.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    tail.addLast(line);
                    if (tail.size() > maxLines) tail.removeFirst();
                }
            }
            // Safe to wait: the stream above was drained to EOF, so logcat -d has finished.
            proc.waitFor();
        } catch (Exception e) {
            failure = String.valueOf(e);
        } finally {
            if (proc != null) proc.destroy();
        }

        if (tail.isEmpty()) {
            sb.append("-- logcat returned nothing");
            if (failure != null) sb.append(" (").append(failure).append(')');
            sb.append(", falling back to the in-app event log --\n");
            sb.append(asText(EventLog.getEntries()));
        } else {
            sb.append("-- logcat, newest ").append(tail.size()).append(" lines --\n");
            for (String line : tail) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    /** Identifies the build and hardware, so a shared log needs no covering explanation. */
    @SuppressWarnings("deprecation")
    private static String header(Context ctx) {
        String version = "?";
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            version = pi.versionName + " (" + pi.versionCode + ")";
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return ctx.getPackageName() + " " + version
                + " | Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
                + " | " + Build.MANUFACTURER + " " + Build.MODEL
                + " | pid " + Process.myPid();
    }

    private static void share(Context ctx, String text) {
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, ctx.getString(R.string.logcat_subject))
                .putExtra(Intent.EXTRA_TEXT, text);
        Intent chooser = Intent.createChooser(send, ctx.getString(R.string.logcat_share));
        // The launcher is the home task, so a chooser started from here needs its own task.
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(chooser);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(ctx, R.string.logcat_no_share_target, Toast.LENGTH_LONG).show();
        }
    }

    private static int countLines(String text) {
        int lines = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') lines++;
        }
        return lines;
    }

    /** Joins log lines in the order given, newest first as the dialog displays them. */
    public static String asText(List<String> entries) {
        StringBuilder sb = new StringBuilder();
        for (String entry : entries) {
            sb.append(entry).append('\n');
        }
        return sb.toString();
    }
}
