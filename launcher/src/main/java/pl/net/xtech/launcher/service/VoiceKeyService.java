package pl.net.xtech.launcher.service;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

import pl.net.xtech.launcher.HomeActivity;
import pl.net.xtech.launcher.metric.EventLog;
import pl.net.xtech.launcher.metric.InputDiagnostics;

public class VoiceKeyService extends AccessibilityService {

    public static final String ACTION_VOICE_ASSIST = "pl.net.xtech.launcher.VOICE_ASSIST";

    /**
     * Whether the system currently has this service bound. Nothing in the app can start an
     * accessibility service, so this is the only honest answer to "is it running": the secure
     * setting says the user enabled it, which is not the same thing.
     */
    private static volatile boolean connected = false;

    public static boolean isRunning() {
        return connected;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        EventLog.log("LIFECYCLE", "a11y service created");
    }

    /**
     * The system has bound the service. Key filtering is re-asserted here as well as in the
     * config XML: the flag is what actually turns onKeyEvent delivery on, and setting it from
     * both places costs nothing against a ROM that mishandles one of them.
     */
    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        connected = true;
        android.accessibilityservice.AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.flags |= android.accessibilityservice.AccessibilityServiceInfo
                    .FLAG_REQUEST_FILTER_KEY_EVENTS;
            setServiceInfo(info);
            info = getServiceInfo();
        }
        // The capability is granted by the system, not requested by the app, so logging it is
        // the only way to know whether key filtering is genuinely active.
        boolean canFilter = info != null
                && (info.getCapabilities() & android.accessibilityservice
                        .AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS) != 0;
        EventLog.log("LIFECYCLE", "a11y service connected canFilterKeys=" + canFilter
                + " flags=0x" + (info != null ? Integer.toHexString(info.flags) : "?"));
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        connected = false;
        EventLog.log("LIFECYCLE", "a11y service unbound");
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        connected = false;
        EventLog.log("LIFECYCLE", "a11y service destroyed");
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override
    public void onInterrupt() {
        EventLog.log("LIFECYCLE", "a11y service interrupted");
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        // Accessibility key filtering runs ahead of window dispatch, so this sees keys the
        // launcher's own dispatchKeyEvent never gets -- including a physical BACK or HOME
        // the platform intercepts on its way to the foreground app. It is the only place a
        // key like that can be logged, or stopped.
        EventLog.log("KEY", "a11y " + KeyEvent.keyCodeToString(event.getKeyCode())
                + (event.getAction() == KeyEvent.ACTION_DOWN ? " down" : " up")
                + " dev=" + InputDiagnostics.deviceLabel(event.getDeviceId())
                + " src=" + InputDiagnostics.describeSources(event.getSource())
                + " scan=" + event.getScanCode()
                + " home=" + HomeActivity.isForeground());
        if (HomeActivity.isForeground()
                && (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                        || event.getKeyCode() == KeyEvent.KEYCODE_HOME)) {
            // Only while the home screen is the foreground activity: consuming these
            // unconditionally would break back navigation and the home key in every other
            // app on the device. With the launcher already in front both keys have nothing
            // left to do, and swallowing them here is what stops the platform from acting
            // on them at all.
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_VOICE_ASSIST
                && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0) {
            Intent intent = new Intent(ACTION_VOICE_ASSIST);
            intent.setPackage(getPackageName());
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            intent.setClass(this, HomeActivity.class);
            startActivity(intent);
            return true;
        }
        return super.onKeyEvent(event);
    }
}
