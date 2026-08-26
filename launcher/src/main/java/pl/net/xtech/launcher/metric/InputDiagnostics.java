package pl.net.xtech.launcher.metric;

import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Dumps what the platform knows about the attached input hardware, and describes motion
 * events in full.
 *
 * A physical control that leaves no KEY line behind is usually not producing key events at
 * all: head units routinely wire a dpad, wheel or rotary to a joystick hat or a relative
 * axis, and those arrive as MotionEvents that never pass through dispatchKeyEvent. The
 * device dump names every source the platform sees and every axis each one reports, which is
 * enough to tell a silent key apart from an axis nobody is listening to.
 *
 * This is as raw as an app can get. The /dev/input nodes belong to the input group, so
 * reading them -- or running getevent -- needs root or a platform signature.
 */
public final class InputDiagnostics {

    private InputDiagnostics() {
    }

    /**
     * Axes read when a motion event's device is no longer available to enumerate. Covers the
     * ones a dpad, wheel control or rotary encoder is likely to be mapped onto.
     */
    private static final int[] FALLBACK_AXES = {
            MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z,
            MotionEvent.AXIS_RZ, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y,
            MotionEvent.AXIS_SCROLL, MotionEvent.AXIS_VSCROLL, MotionEvent.AXIS_HSCROLL,
    };

    /**
     * Keycodes each device is asked whether it can produce. hasKeys reads the device's key
     * layout, so this distinguishes the two reasons a physical button can go unnoticed: a
     * keycode the device does not claim was never mapped from its scan code and the input
     * reader drops it before any window is involved, while a keycode it does claim is being
     * mapped and then swallowed by something upstream of this app.
     */
    private static final int[] PROBE_KEYS = {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_SEARCH,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_CALL,
            KeyEvent.KEYCODE_ENDCALL, KeyEvent.KEYCODE_HEADSETHOOK,
    };

    public static void dumpDevices() {
        int[] ids = InputDevice.getDeviceIds();
        EventLog.log("INPUT", "---- " + ids.length + " input devices ----");
        for (int id : ids) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null) continue;
            StringBuilder sb = new StringBuilder();
            sb.append("dev ").append(id)
                    .append(" \"").append(d.getName()).append('"')
                    .append(" vendor=").append(Integer.toHexString(d.getVendorId()))
                    .append(" product=").append(Integer.toHexString(d.getProductId()))
                    .append(" kb=").append(keyboardTypeName(d.getKeyboardType()))
                    .append(d.isVirtual() ? " virtual" : "")
                    .append(" src=").append(describeSources(d.getSources()));
            List<InputDevice.MotionRange> ranges = d.getMotionRanges();
            if (!ranges.isEmpty()) {
                sb.append(" axes=[");
                for (int i = 0; i < ranges.size(); i++) {
                    InputDevice.MotionRange r = ranges.get(i);
                    if (i > 0) sb.append(' ');
                    // A range belongs to one source, so a device carrying both a touchscreen
                    // and a mouse reports X and Y once per source. Without the source named,
                    // the pair reads as a duplicate axis with contradictory bounds.
                    sb.append(MotionEvent.axisToString(r.getAxis()))
                            .append('@').append(describeSources(r.getSource()))
                            .append('(').append(r.getMin()).append("..").append(r.getMax())
                            .append(')');
                }
                sb.append(']');
            }
            sb.append(" keys=").append(describeKeys(d));
            EventLog.log("INPUT", sb.toString());
        }
    }

    private static String describeKeys(InputDevice d) {
        boolean[] has;
        try {
            has = d.hasKeys(PROBE_KEYS);
        } catch (RuntimeException e) {
            return "unavailable";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < PROBE_KEYS.length && i < has.length; i++) {
            if (!has[i]) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(KeyEvent.keyCodeToString(PROBE_KEYS[i]).replace("KEYCODE_", ""));
        }
        return sb.length() == 0 ? "[none of the probed set]" : "[" + sb + "]";
    }

    /**
     * The key layout is what turns a panel's scan codes into keycodes, and a button whose
     * scan code is absent from it never becomes an event at all. These files are ordinary
     * world-readable files under /system and friends, so unlike /dev/input they are open to
     * an app -- this is the closest thing to seeing the raw mapping from inside the process.
     *
     * Android looks for a layout by vendor and product id first, then by device name, and
     * falls back to Generic.kl. Only the device-specific files are printed: Generic.kl runs
     * to well over a hundred lines and would push everything else out of the log.
     */
    public static void dumpKeyLayouts() {
        Set<String> wanted = new LinkedHashSet<>();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null) continue;
            if ((d.getSources() & InputDevice.SOURCE_KEYBOARD)
                    != InputDevice.SOURCE_KEYBOARD) {
                continue;
            }
            wanted.add(String.format(Locale.US, "Vendor_%04x_Product_%04x.kl",
                    d.getVendorId(), d.getProductId()));
            if (d.getName() != null) {
                wanted.add(d.getName().replace(' ', '_') + ".kl");
            }
        }
        EventLog.log("INPUT", "key layouts sought: " + wanted);
        for (String dir : KEYLAYOUT_DIRS) {
            String[] present = new File(dir).list();
            if (present == null) continue;
            EventLog.log("INPUT", dir + " has " + present.length + " layouts");
            for (String want : wanted) {
                File kl = new File(dir, want);
                if (kl.isFile()) dumpKeyLayoutFile(kl);
            }
        }
    }

    private static final String[] KEYLAYOUT_DIRS = {
            "/system/usr/keylayout", "/vendor/usr/keylayout", "/odm/usr/keylayout",
            "/product/usr/keylayout", "/data/system/devices/keylayout",
    };

    /** Mapping lines printed per file before the rest is summarised rather than dropped. */
    private static final int MAX_LAYOUT_LINES = 40;

    private static void dumpKeyLayoutFile(File kl) {
        List<String> maps = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(kl))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                maps.add(line);
            }
        } catch (IOException e) {
            EventLog.log("INPUT", "layout " + kl + " unreadable: " + e.getMessage());
            return;
        }
        EventLog.log("INPUT", "layout " + kl + " has " + maps.size() + " mappings");
        for (int i = 0; i < maps.size() && i < MAX_LAYOUT_LINES; i++) {
            EventLog.log("INPUT", "  " + maps.get(i));
        }
        if (maps.size() > MAX_LAYOUT_LINES) {
            EventLog.log("INPUT", "  ... " + (maps.size() - MAX_LAYOUT_LINES) + " more");
        }
    }

    /**
     * Device id plus name. On a head unit the id on its own is useless: the panel, the CarPlay
     * HID channel and each projection stack's touchscreen are all just numbers, and which one
     * produced an event is the whole question.
     */
    public static String deviceLabel(int deviceId) {
        InputDevice d = InputDevice.getDevice(deviceId);
        if (d == null || d.getName() == null) return String.valueOf(deviceId);
        return deviceId + ":" + d.getName();
    }

    public static String describeMotion(String label, MotionEvent e) {
        StringBuilder sb = new StringBuilder(label);
        sb.append(' ').append(MotionEvent.actionToString(e.getAction()))
                .append(" dev=").append(deviceLabel(e.getDeviceId()))
                .append(" src=").append(describeSources(e.getSource()));
        InputDevice d = e.getDevice();
        List<InputDevice.MotionRange> ranges = d != null ? d.getMotionRanges() : null;
        // Zero-valued axes are dropped: a hat reports every axis on every event, and the one
        // that moved is the only interesting part. An event whose axes are all zero is a
        // release, which the action already says.
        if (ranges != null && !ranges.isEmpty()) {
            for (InputDevice.MotionRange r : ranges) {
                appendAxis(sb, e, r.getAxis());
            }
        } else {
            for (int axis : FALLBACK_AXES) {
                appendAxis(sb, e, axis);
            }
        }
        return sb.toString();
    }

    private static void appendAxis(StringBuilder sb, MotionEvent e, int axis) {
        float v = e.getAxisValue(axis);
        if (v == 0f) return;
        sb.append(' ').append(MotionEvent.axisToString(axis)).append('=').append(v);
    }

    private static String keyboardTypeName(int type) {
        switch (type) {
            case InputDevice.KEYBOARD_TYPE_NONE:
                return "none";
            case InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC:
                return "non-alphabetic";
            case InputDevice.KEYBOARD_TYPE_ALPHABETIC:
                return "alphabetic";
            default:
                return String.valueOf(type);
        }
    }

    /**
     * Sources are a bitmask and a device commonly carries several, so every set bit is named
     * rather than matching the mask against one constant. The raw value is kept alongside for
     * the bits this list does not cover.
     */
    public static String describeSources(int sources) {
        StringBuilder sb = new StringBuilder();
        appendSource(sb, sources, InputDevice.SOURCE_KEYBOARD, "keyboard");
        appendSource(sb, sources, InputDevice.SOURCE_DPAD, "dpad");
        appendSource(sb, sources, InputDevice.SOURCE_GAMEPAD, "gamepad");
        appendSource(sb, sources, InputDevice.SOURCE_JOYSTICK, "joystick");
        appendSource(sb, sources, InputDevice.SOURCE_TOUCHSCREEN, "touchscreen");
        appendSource(sb, sources, InputDevice.SOURCE_MOUSE, "mouse");
        appendSource(sb, sources, InputDevice.SOURCE_STYLUS, "stylus");
        appendSource(sb, sources, InputDevice.SOURCE_TRACKBALL, "trackball");
        appendSource(sb, sources, InputDevice.SOURCE_TOUCHPAD, "touchpad");
        appendSource(sb, sources, InputDevice.SOURCE_TOUCH_NAVIGATION, "touch-nav");
        appendSource(sb, sources, InputDevice.SOURCE_ROTARY_ENCODER, "rotary");
        if (sb.length() == 0) sb.append("unnamed");
        return sb + "/0x" + Integer.toHexString(sources);
    }

    private static void appendSource(StringBuilder sb, int sources, int flag, String name) {
        if ((sources & flag) != flag) return;
        if (sb.length() > 0) sb.append('+');
        sb.append(name);
    }
}
