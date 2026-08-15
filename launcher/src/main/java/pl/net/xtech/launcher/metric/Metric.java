package pl.net.xtech.launcher.metric;

public class Metric {
    public final String id;
    public final String name;
    public String value;
    public String unit;
    public long timestamp;

    public Metric(String id, String name, String value, String unit, long timestamp) {
        this.id = id;
        this.name = name;
        this.value = value;
        this.unit = unit;
        this.timestamp = timestamp;
    }
}
