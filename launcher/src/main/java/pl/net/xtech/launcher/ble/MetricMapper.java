package pl.net.xtech.launcher.ble;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import pl.net.xtech.launcher.metric.Metric;

/**
 * Turns one line of JSON from the serial link into metrics.
 *
 * Two modes, chosen by whether any mappings are configured. With mappings, each rule pulls a
 * named field out and renames, scales and labels it. With none, the line is read as the metric
 * format the HTTP endpoint already accepts, so a firmware that speaks that format needs no
 * configuration at all -- which is also what makes the feature testable before the mapping
 * screen has ever been opened.
 */
public final class MetricMapper {

    private MetricMapper() {
    }

    /**
     * @param line     one complete frame, expected to be a JSON object or an array of them
     * @param mappings configured rules, empty for passthrough
     * @return the metrics the line produced, empty when it produced none
     */
    public static List<Metric> map(String line, List<FieldMapping> mappings) {
        List<Metric> out = new ArrayList<>();
        if (line == null) return out;
        String trimmed = line.trim();
        if (trimmed.isEmpty()) return out;

        long now = System.currentTimeMillis();
        try {
            if (trimmed.charAt(0) == '[') {
                // A batch. Each element is treated exactly as a single object would be, so a
                // firmware can coalesce a burst of readings into one write.
                JSONArray arr = new JSONArray(trimmed);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o != null) mapObject(o, mappings, now, out);
                }
            } else if (trimmed.charAt(0) == '{') {
                mapObject(new JSONObject(trimmed), mappings, now, out);
            }
            // Anything else is not JSON. Dropped without a throw: a serial link picks up
            // partial frames and boot banners, and neither is worth an exception.
        } catch (JSONException e) {
            // Same reasoning. The caller logs the raw line, which is more use than this.
        }
        return out;
    }

    private static void mapObject(JSONObject obj, List<FieldMapping> mappings, long now,
            List<Metric> out) {
        if (mappings == null || mappings.isEmpty()) {
            Metric m = passthrough(obj, now);
            if (m != null) out.add(m);
            return;
        }
        for (FieldMapping rule : mappings) {
            Object raw = valueAt(obj, rule.source);
            if (raw == null) continue;
            out.add(new Metric(rule.id.trim(), rule.displayName(),
                    format(raw, rule), rule.unit == null ? "" : rule.unit,
                    timestampOf(obj, now)));
        }
    }

    /**
     * Reads the line as the metric format the HTTP POST handler accepts, long and short keys
     * alike, so the two entry points stay interchangeable.
     */
    private static Metric passthrough(JSONObject obj, long now) {
        String id = obj.optString("id", obj.optString("i", ""));
        if (id.isEmpty()) return null;
        String name = obj.has("name") ? obj.optString("name")
                : obj.has("n") ? obj.optString("n") : id;
        String value = obj.has("value") ? obj.optString("value", "")
                : obj.optString("v", "");
        String unit = obj.has("unit") ? obj.optString("unit", "")
                : obj.optString("u", "");
        return new Metric(id, name, value, unit, timestampOf(obj, now));
    }

    /**
     * Honours a timestamp in the payload when there is one, otherwise stamps arrival.
     *
     * A device that keeps its own clock is usually closer to the truth than the moment a
     * notification happened to be delivered, and a queued burst would otherwise all land on
     * the same millisecond.
     */
    private static long timestampOf(JSONObject obj, long now) {
        if (obj.has("timestamp")) return obj.optLong("timestamp", now);
        if (obj.has("t")) return obj.optLong("t", now);
        return now;
    }

    /**
     * Walks a dotted path, so a nested reading can be addressed without flattening the payload
     * in the firmware. A path with no dots is a plain key lookup, which is the common case.
     */
    static Object valueAt(JSONObject root, String path) {
        if (path == null) return null;
        String p = path.trim();
        if (p.isEmpty()) return null;
        if (p.indexOf('.') < 0) {
            return root.has(p) ? root.opt(p) : null;
        }
        JSONObject node = root;
        String[] parts = p.split("\\.");
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = node.opt(parts[i]);
            if (!(next instanceof JSONObject)) return null;
            node = (JSONObject) next;
        }
        String last = parts[parts.length - 1];
        return node.has(last) ? node.opt(last) : null;
    }

    /**
     * Applies scale, offset and rounding, leaving anything non-numeric alone.
     *
     * A boolean or a string state like "on" is a perfectly good metric value and scaling it is
     * meaningless, so those pass through as text. That also means a mapping with a scale set
     * does no harm when pointed at a field that turns out not to be a number.
     */
    private static String format(Object raw, FieldMapping rule) {
        double num;
        if (raw instanceof Number) {
            num = ((Number) raw).doubleValue();
        } else {
            try {
                num = Double.parseDouble(String.valueOf(raw).trim());
            } catch (NumberFormatException e) {
                return String.valueOf(raw);
            }
        }
        double scaled = num * rule.scale + rule.offset;
        if (rule.decimals >= 0) {
            return String.format(Locale.US, "%." + rule.decimals + "f", scaled);
        }
        // No rounding asked for: keep it looking like it arrived rather than appending .0 to
        // every integer reading.
        if (scaled == Math.rint(scaled) && !Double.isInfinite(scaled)) {
            return String.valueOf((long) scaled);
        }
        return String.valueOf(scaled);
    }
}
