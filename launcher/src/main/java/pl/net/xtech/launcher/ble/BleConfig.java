package pl.net.xtech.launcher.ble;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Everything the BLE serial source remembers: which device, which characteristics, and how the
 * data it sends turns into metrics.
 *
 * Kept in the same launcher_prefs file as the rest of the settings rather than a file of its
 * own, so a factory reset of the launcher's preferences takes this with it and there is one
 * place to look. The mappings are the only part that is not a scalar; they go in as a JSON
 * array string, which is cheap to read, survives a schema addition, and is what the mapping
 * screen already has in hand.
 */
public final class BleConfig {

    private static final String PREFS_NAME = "launcher_prefs";

    private static final String KEY_ENABLED = "ble_enabled";
    private static final String KEY_ADDRESS = "ble_address";
    private static final String KEY_NAME = "ble_name";
    private static final String KEY_SERVICE_UUID = "ble_service_uuid";
    private static final String KEY_NOTIFY_UUID = "ble_notify_uuid";
    private static final String KEY_WRITE_UUID = "ble_write_uuid";
    private static final String KEY_MAPPINGS = "ble_mappings";

    /**
     * Nordic UART Service, the de facto standard for serial over BLE and what almost every
     * hobby module ships with. TX is the characteristic the peripheral notifies on, which from
     * this side is the one to subscribe to; the naming is from the peripheral's point of view
     * and is a reliable source of confusion, so these are named for what this end does.
     */
    public static final String NUS_SERVICE = "6e400001-b5a3-f393-e0a9-e50e24dcca9e";
    public static final String NUS_NOTIFY = "6e400003-b5a3-f393-e0a9-e50e24dcca9e";
    public static final String NUS_WRITE = "6e400002-b5a3-f393-e0a9-e50e24dcca9e";

    private BleConfig() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    /** MAC of the chosen device, or null when none has been picked. */
    public static String getAddress(Context ctx) {
        String a = prefs(ctx).getString(KEY_ADDRESS, null);
        return a == null || a.isEmpty() ? null : a;
    }

    public static String getName(Context ctx) {
        return prefs(ctx).getString(KEY_NAME, "");
    }

    public static void setDevice(Context ctx, String address, String name) {
        prefs(ctx).edit()
                .putString(KEY_ADDRESS, address == null ? "" : address)
                .putString(KEY_NAME, name == null ? "" : name)
                .apply();
    }

    public static void clearDevice(Context ctx) {
        prefs(ctx).edit().remove(KEY_ADDRESS).remove(KEY_NAME).apply();
    }

    public static String getServiceUuid(Context ctx) {
        return prefs(ctx).getString(KEY_SERVICE_UUID, NUS_SERVICE);
    }

    public static String getNotifyUuid(Context ctx) {
        return prefs(ctx).getString(KEY_NOTIFY_UUID, NUS_NOTIFY);
    }

    public static String getWriteUuid(Context ctx) {
        return prefs(ctx).getString(KEY_WRITE_UUID, NUS_WRITE);
    }

    public static void setUuids(Context ctx, String service, String notify, String write) {
        prefs(ctx).edit()
                .putString(KEY_SERVICE_UUID, service)
                .putString(KEY_NOTIFY_UUID, notify)
                .putString(KEY_WRITE_UUID, write)
                .apply();
    }

    /** True when the stored UUIDs are the Nordic ones, which the config screen shows as a preset. */
    public static boolean isNordic(Context ctx) {
        return NUS_SERVICE.equalsIgnoreCase(getServiceUuid(ctx))
                && NUS_NOTIFY.equalsIgnoreCase(getNotifyUuid(ctx));
    }

    /**
     * Parses a UUID, accepting the 16 bit short form as well.
     *
     * A lot of custom firmware advertises "FFE0" rather than the full 128 bit form, and typing
     * out the Bluetooth base UUID by hand to enter it is an invitation to a typo. Returns null
     * rather than throwing: the caller is either validating user input or falling back.
     */
    public static UUID parseUuid(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.isEmpty()) return null;
        try {
            if (s.length() == 4 || s.length() == 8) {
                // 0000xxxx-0000-1000-8000-00805f9b34fb is the Bluetooth base UUID.
                String hex = s.length() == 4 ? "0000" + s : s;
                return UUID.fromString(hex + "-0000-1000-8000-00805f9b34fb");
            }
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static List<FieldMapping> getMappings(Context ctx) {
        List<FieldMapping> out = new ArrayList<>();
        String raw = prefs(ctx).getString(KEY_MAPPINGS, null);
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                FieldMapping m = FieldMapping.fromJson(arr.optJSONObject(i));
                if (m != null) out.add(m);
            }
        } catch (JSONException e) {
            // A corrupt list reads as no mappings, which falls back to passthrough rather
            // than leaving the source dead.
        }
        return out;
    }

    public static void setMappings(Context ctx, List<FieldMapping> mappings) {
        JSONArray arr = new JSONArray();
        for (FieldMapping m : mappings) {
            arr.put(m.toJson());
        }
        prefs(ctx).edit().putString(KEY_MAPPINGS, arr.toString()).apply();
    }
}
