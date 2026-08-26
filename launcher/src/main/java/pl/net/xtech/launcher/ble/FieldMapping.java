package pl.net.xtech.launcher.ble;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * One rule turning a field of an incoming JSON object into a metric.
 *
 * Deliberately flat and small. The job is to bridge whatever names a sensor firmware happens
 * to use onto the metric format the rest of the app already speaks, not to be a general
 * expression language: anything that needs arithmetic beyond a scale and an offset is better
 * fixed in the firmware than in a text field on a head unit.
 */
public class FieldMapping {

    /** Dotted path into the incoming object, e.g. "tank.fresh" or just "speed". */
    public String source = "";
    /** Metric id, which is what a metric widget is bound to. */
    public String id = "";
    /** Label shown on the widget. Falls back to the id when blank. */
    public String name = "";
    public String unit = "";
    /** Value is multiplied by this then offset added. Non-numeric values pass through as text. */
    public double scale = 1d;
    public double offset = 0d;
    /** Decimal places for the formatted result, or -1 to leave the number as it arrived. */
    public int decimals = -1;

    public FieldMapping() {
    }

    public FieldMapping(String source, String id, String name, String unit) {
        this.source = source;
        this.id = id;
        this.name = name;
        this.unit = unit;
    }

    public String displayName() {
        return name == null || name.trim().isEmpty() ? id : name;
    }

    public boolean isValid() {
        return source != null && !source.trim().isEmpty()
                && id != null && !id.trim().isEmpty();
    }

    /** One line summary for the list on the mapping screen. */
    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append(source).append("  ->  ").append(id);
        if (unit != null && !unit.isEmpty()) sb.append(' ').append(unit);
        if (scale != 1d || offset != 0d) {
            sb.append("  (x").append(trim(scale));
            if (offset != 0d) sb.append(offset > 0 ? " +" : " ").append(trim(offset));
            sb.append(')');
        }
        if (decimals >= 0) sb.append("  ").append(decimals).append("dp");
        return sb.toString();
    }

    /** Drops the trailing .0 that would otherwise show on every whole number. */
    private static String trim(double d) {
        if (d == Math.rint(d) && !Double.isInfinite(d)) {
            return String.valueOf((long) d);
        }
        return String.valueOf(d);
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("source", source);
            o.put("id", id);
            o.put("name", name);
            o.put("unit", unit);
            o.put("scale", scale);
            o.put("offset", offset);
            o.put("decimals", decimals);
        } catch (JSONException e) {
            // put only throws on a NaN or infinite double, which the editor rejects on entry.
        }
        return o;
    }

    public static FieldMapping fromJson(JSONObject o) {
        if (o == null) return null;
        FieldMapping m = new FieldMapping();
        m.source = o.optString("source", "");
        m.id = o.optString("id", "");
        m.name = o.optString("name", "");
        m.unit = o.optString("unit", "");
        m.scale = o.optDouble("scale", 1d);
        m.offset = o.optDouble("offset", 0d);
        m.decimals = o.optInt("decimals", -1);
        return m.isValid() ? m : null;
    }
}
