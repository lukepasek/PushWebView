package pl.net.xtech.launcher.metric;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.List;

/**
 * Reports why previous instances of this process died.
 *
 * The system keeps a record of every process death per package, and unlike anything the app
 * can observe from inside, that record is written by whoever did the killing. It is the only
 * way to tell a force-stop from a low-memory kill from a crash after the fact -- the process
 * is gone before it could log anything itself, so a restart otherwise leaves only the gap.
 *
 * getImportance() on each record is the part that answers the question this was added for:
 * it is the process importance at the moment of death, so a foreground importance beside a
 * user-requested reason means something deliberately killed the launcher while it was on
 * screen.
 *
 * Requires API 30. Below that the platform keeps no such record and a process death can only
 * be inferred from the gap in the log.
 */
public final class ExitReasons {

    private static final String PREFS_NAME = "launcher_prefs";
    /** Timestamp of the newest record already logged, so each death is reported once. */
    private static final String KEY_LAST_REPORTED = "exit_reason_last_ts";

    private ExitReasons() {
    }

    public static void report(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            EventLog.log("LIFECYCLE", "exit reasons unavailable below API 30");
            return;
        }
        try {
            Api30.report(ctx);
        } catch (RuntimeException e) {
            EventLog.log("LIFECYCLE", "exit reasons unavailable: " + e);
        }
    }

    /**
     * Held apart so that no method on the enclosing class carries a reference to
     * ApplicationExitInfo. ART verifies a method the first time it runs, and a method naming a
     * class the platform does not have fails then -- keeping it here means nothing loads this
     * until the API check above has already passed.
     */
    private static final class Api30 {

        static void report(Context ctx) {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return;
            List<ApplicationExitInfo> infos =
                    am.getHistoricalProcessExitReasons(null, 0, 0);
            if (infos == null || infos.isEmpty()) {
                EventLog.log("LIFECYCLE", "no recorded process exits");
                return;
            }
            SharedPreferences prefs =
                    ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            long lastReported = prefs.getLong(KEY_LAST_REPORTED, 0);
            long newest = lastReported;
            int reported = 0;
            // Newest first, so walking backwards logs them oldest first and the log reads in
            // the order the deaths happened.
            for (int i = infos.size() - 1; i >= 0; i--) {
                ApplicationExitInfo info = infos.get(i);
                if (info.getTimestamp() <= lastReported) continue;
                newest = Math.max(newest, info.getTimestamp());
                reported++;
                EventLog.log("LIFECYCLE", "exit pid=" + info.getPid()
                        + " proc=" + info.getProcessName()
                        + " " + reasonName(info.getReason())
                        + " importance=" + importanceName(info.getImportance())
                        + " status=" + info.getStatus()
                        + " pss=" + info.getPss() + "kB"
                        + " rss=" + info.getRss() + "kB"
                        // getSubReason() is @hide, so the narrower cause has to come from the
                        // description, which is where the killer's own reason string lands:
                        // "force stop", "empty for 1800s", "isolated not needed" and so on.
                        + " desc=" + info.getDescription());
            }
            if (reported == 0) {
                EventLog.log("LIFECYCLE", infos.size() + " recorded exits, none new");
            }
            prefs.edit().putLong(KEY_LAST_REPORTED, newest).apply();
        }

        static String reasonName(int reason) {
            switch (reason) {
                case ApplicationExitInfo.REASON_EXIT_SELF: return "EXIT_SELF";
                case ApplicationExitInfo.REASON_SIGNALED: return "SIGNALED";
                case ApplicationExitInfo.REASON_LOW_MEMORY: return "LOW_MEMORY";
                case ApplicationExitInfo.REASON_CRASH: return "CRASH";
                case ApplicationExitInfo.REASON_CRASH_NATIVE: return "CRASH_NATIVE";
                case ApplicationExitInfo.REASON_ANR: return "ANR";
                case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "INIT_FAILURE";
                case ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "PERMISSION_CHANGE";
                case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "EXCESSIVE_RESOURCE";
                case ApplicationExitInfo.REASON_USER_REQUESTED: return "USER_REQUESTED";
                case ApplicationExitInfo.REASON_USER_STOPPED: return "USER_STOPPED";
                case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "DEPENDENCY_DIED";
                case ApplicationExitInfo.REASON_OTHER: return "OTHER";
                case ApplicationExitInfo.REASON_FREEZER: return "FREEZER";
                case ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE: return "PACKAGE_STATE_CHANGE";
                case ApplicationExitInfo.REASON_PACKAGE_UPDATED: return "PACKAGE_UPDATED";
                default: return "UNKNOWN(" + reason + ")";
            }
        }

        static String importanceName(int importance) {
            switch (importance) {
                case ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND:
                    return "FOREGROUND";
                case ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE:
                    return "FOREGROUND_SERVICE";
                case ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE:
                    return "VISIBLE";
                case ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE:
                    return "PERCEPTIBLE";
                case ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE:
                    return "SERVICE";
                case ActivityManager.RunningAppProcessInfo.IMPORTANCE_TOP_SLEEPING:
                    return "TOP_SLEEPING";
                case ActivityManager.RunningAppProcessInfo.IMPORTANCE_CANT_SAVE_STATE:
                    return "CANT_SAVE_STATE";
                case ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED:
                    return "CACHED";
                case ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE:
                    return "GONE";
                default:
                    return "IMPORTANCE(" + importance + ")";
            }
        }
    }
}
