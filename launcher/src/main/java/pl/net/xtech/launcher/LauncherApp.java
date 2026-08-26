package pl.net.xtech.launcher;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;

import pl.net.xtech.launcher.metric.EventLog;
import pl.net.xtech.launcher.metric.ExitReasons;
import pl.net.xtech.launcher.widget.IconCache;

/**
 * Process entry point, here only to make a death explainable.
 *
 * Two things have to happen before any activity or service runs. The persisted log has to be
 * open, so a crash in the accessibility service or the metric server thread is recorded even
 * when the home screen never started; and the previous process's exit reason has to be read
 * out of the system, since that record is the only account of a death written by whoever
 * caused it.
 */
public class LauncherApp extends Application {

    /** Stack frames kept per crash. Enough to place the fault, short of flooding the log. */
    private static final int CRASH_FRAMES = 12;

    @Override
    public void onCreate() {
        super.onCreate();
        EventLog.loadConfig(this);
        ExitReasons.report(this);
        installCrashLogger();
        watchPackageChanges();
    }

    /**
     * Drops cached icons when a package changes.
     *
     * IconCache deliberately never consults PackageManager on its fast path, which is what
     * makes it fast and also what makes it unable to notice an app being updated or removed
     * on its own. Registered here rather than on the activity because the cache is static and
     * outlives any single activity, so its invalidation has to as well.
     */
    private void watchPackageChanges() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        // Package broadcasts carry the package in the data URI, not an extra, so the filter
        // has to declare the scheme or it never matches.
        filter.addDataScheme("package");
        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                Uri data = intent.getData();
                if (data == null) return;
                String pkg = data.getSchemeSpecificPart();
                EventLog.log("LIFECYCLE", "package " + intent.getAction() + " " + pkg);
                IconCache.invalidate(context, pkg);
            }
        }, filter);
    }

    /**
     * Records an uncaught exception, then hands it to the default handler so the process still
     * dies normally and the platform still files its own report. This is what turns a crash
     * from a gap in the log into a stack trace: LIFECYCLE lines are written to disk as they
     * are logged, so the trace survives the death it is describing.
     */
    private void installCrashLogger() {
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                EventLog.log("LIFECYCLE", "CRASH on thread " + thread.getName() + ": " + error);
                StackTraceElement[] frames = error.getStackTrace();
                for (int i = 0; i < frames.length && i < CRASH_FRAMES; i++) {
                    EventLog.log("LIFECYCLE", "  at " + frames[i]);
                }
                if (frames.length > CRASH_FRAMES) {
                    EventLog.log("LIFECYCLE",
                            "  ... " + (frames.length - CRASH_FRAMES) + " more frames");
                }
                for (Throwable cause = error.getCause(); cause != null;
                        cause = cause.getCause()) {
                    EventLog.log("LIFECYCLE", "  caused by " + cause);
                    StackTraceElement[] top = cause.getStackTrace();
                    if (top.length > 0) EventLog.log("LIFECYCLE", "    at " + top[0]);
                }
                // Persisted lines are written on a background thread, and this process is
                // about to stop existing, so wait for them rather than race the death.
                EventLog.flush();
            } catch (Throwable ignored) {
                // Never let the logging replace the crash that is being reported.
            }
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }
}
