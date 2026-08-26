package pl.net.xtech.launcher.metric;

import org.json.JSONObject;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;

public class MetricServer extends NanoHTTPD {

    private final Map<String, Metric> metrics = new HashMap<>();
    private OnMetricReceivedListener listener;

    public interface OnMetricReceivedListener {
        void onMetricReceived(Metric metric);
    }

    public MetricServer(int port) {
        super(port);
    }

    public void setOnMetricReceivedListener(OnMetricReceivedListener listener) {
        this.listener = listener;
    }

    public Map<String, Metric> getMetrics() {
        return metrics;
    }

    /**
     * Files a metric that arrived from somewhere other than HTTP.
     *
     * The BLE serial source comes in here rather than posting to the socket, which would mean
     * the device's own data taking a round trip through the loopback interface to reach the
     * process that produced it. Everything downstream is unchanged: the metric lands in the
     * same map, so the GET response and the add-metric picker see it, and the same listener
     * fires, so it is marshalled to the main thread and painted by the same code path.
     *
     * Safe to call from any thread. The listener is invoked outside the lock: it hops to the
     * main thread, and holding a lock across that is how a GATT callback thread ends up
     * waiting on the UI.
     */
    public void ingest(Metric metric) {
        if (metric == null || metric.id == null) return;
        synchronized (metrics) {
            metrics.put(metric.id, metric);
        }
        OnMetricReceivedListener l = listener;
        if (l != null) {
            l.onMetricReceived(metric);
        }
    }

    @Override
    public Response serve(IHTTPSession session) {
        if (session.getMethod() == Method.POST) {
            try {
                int contentLength = Integer.parseInt(
                        session.getHeaders().getOrDefault("content-length", "0"));
                byte[] buf = new byte[contentLength];
                int totalRead = 0;
                while (totalRead < contentLength) {
                    int read = session.getInputStream().read(
                            buf, totalRead, contentLength - totalRead);
                    if (read < 0) break;
                    totalRead += read;
                }
                String json = new String(buf, 0, totalRead, "UTF-8");

                JSONObject obj = new JSONObject(json);
                String id = obj.getString("id");
                String name = obj.has("name") ? obj.getString("name")
                        : obj.has("n") ? obj.getString("n") : id;
                String value = obj.has("value") ? obj.optString("value", "")
                        : obj.optString("v", "");
                String unit = obj.has("unit") ? obj.optString("unit", "")
                        : obj.optString("u", "");
                long timestamp = obj.has("timestamp") ? obj.optLong("timestamp", System.currentTimeMillis())
                        : obj.optLong("t", System.currentTimeMillis());

                Metric metric = new Metric(id, name, value, unit, timestamp);
                EventLog.log("HTTP", "POST metric " + id + "=" + value);
                synchronized (metrics) {
                    metrics.put(id, metric);
                }

                if (listener != null) {
                    listener.onMetricReceived(metric);
                }

                return new Response(Response.Status.OK, "application/json",
                        "{\"status\":\"ok\"}");
            } catch (Exception e) {
                return new Response(Response.Status.BAD_REQUEST, "application/json",
                        "{\"error\":\"" + e.getMessage() + "\"}");
            }
        }

        // GET returns all current metrics
        if (session.getMethod() == Method.GET) {
            try {
                JSONObject result = new JSONObject();
                synchronized (metrics) {
                    for (Map.Entry<String, Metric> entry : metrics.entrySet()) {
                        Metric m = entry.getValue();
                        JSONObject mObj = new JSONObject();
                        mObj.put("id", m.id);
                        mObj.put("name", m.name);
                        mObj.put("value", m.value);
                        mObj.put("unit", m.unit);
                        mObj.put("timestamp", m.timestamp);
                        result.put(m.id, mObj);
                    }
                }
                return new Response(Response.Status.OK, "application/json",
                        result.toString());
            } catch (Exception e) {
                return new Response(Response.Status.INTERNAL_ERROR, "application/json",
                        "{\"error\":\"" + e.getMessage() + "\"}");
            }
        }

        return new Response(Response.Status.METHOD_NOT_ALLOWED, "text/plain",
                "Only GET and POST supported");
    }
}
