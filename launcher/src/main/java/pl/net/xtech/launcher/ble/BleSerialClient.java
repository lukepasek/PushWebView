package pl.net.xtech.launcher.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.List;
import java.util.UUID;

import pl.net.xtech.launcher.metric.EventLog;
import pl.net.xtech.launcher.metric.Metric;
import pl.net.xtech.launcher.metric.MetricServer;

/**
 * Keeps a BLE serial link open to the configured device and files what it sends as metrics.
 *
 * A process-wide singleton rather than a service. The launcher's process is already held
 * resident by ResidentService, so a second foreground service would buy nothing but another
 * notification channel to suppress, and being static means the link survives the activity
 * being recreated -- which on this hardware happens for reasons that have nothing to do with
 * Bluetooth, and reconnecting a GATT link takes seconds.
 *
 * Everything public is safe to call from the main thread. GATT callbacks arrive on a binder
 * thread and are marshalled onto the main handler before touching any state, so there is one
 * thread mutating the connection.
 */
public final class BleSerialClient {

    /** Backoff between reconnect attempts, in milliseconds, then the last value repeats. */
    private static final long[] RETRY_BACKOFF_MS = {2_000, 5_000, 10_000, 30_000, 60_000};

    /** Descriptor every notifying characteristic carries, to be written to subscribe. */
    private static final UUID CCCD =
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private static BleSerialClient instance;

    public interface StatusListener {
        void onBleStatus(String status, String lastLine);
    }

    private final Context appContext;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LineAssembler assembler = new LineAssembler();

    private MetricServer server;
    private BluetoothGatt gatt;
    private boolean wantConnected;
    private int retryIndex;
    private String status = "idle";
    private String lastLine = "";
    private long framesSeen;
    private long metricsProduced;
    private StatusListener statusListener;

    /** Resolved during service discovery, so a send does not have to search for it. */
    private BluetoothGattCharacteristic writeCharacteristic;
    /**
     * Payload bytes per write. The ATT default leaves 20, and a longer payload has to be split
     * because the stack silently truncates rather than failing. Raised if the peripheral agrees
     * to a larger MTU.
     */
    private int chunkSize = 20;
    /**
     * Writes are strictly one at a time: a second writeCharacteristic before the first
     * completes is rejected, so chunks queue here and drain on the write callback.
     */
    private final java.util.ArrayDeque<byte[]> writeQueue = new java.util.ArrayDeque<>();
    private boolean writeInFlight;
    private long connectedAt;

    private BleSerialClient(Context ctx) {
        this.appContext = ctx.getApplicationContext();
    }

    public static synchronized BleSerialClient get(Context ctx) {
        if (instance == null) instance = new BleSerialClient(ctx);
        return instance;
    }

    /** The metric sink. Set once, when HomeActivity builds the server. */
    public void attachServer(MetricServer server) {
        this.server = server;
    }

    public void setStatusListener(StatusListener listener) {
        this.statusListener = listener;
    }

    public String getStatus() {
        return status;
    }

    public String getLastLine() {
        return lastLine;
    }

    public String getCounters() {
        return "frames=" + framesSeen + " metrics=" + metricsProduced
                + " overflows=" + assembler.droppedOverflows();
    }

    /**
     * Brings the link into line with the saved configuration.
     *
     * The single entry point for "something changed": called at startup and again whenever the
     * config screens are left, so enabling, disabling or repointing the source all converge
     * here rather than each screen driving the connection itself.
     */
    public void applyConfig() {
        boolean enabled = BleConfig.isEnabled(appContext)
                && BleConfig.getAddress(appContext) != null;
        if (enabled) {
            wantConnected = true;
            retryIndex = 0;
            connect();
        } else {
            wantConnected = false;
            disconnect("disabled");
        }
    }

    public void stop() {
        wantConnected = false;
        disconnect("stopped");
    }

    // ------------------------------------------------------------------ connect

    @SuppressLint("MissingPermission")
    private void connect() {
        if (gatt != null) return;
        if (!hasConnectPermission()) {
            setStatus("missing BLUETOOTH_CONNECT permission");
            return;
        }
        String address = BleConfig.getAddress(appContext);
        if (address == null) {
            setStatus("no device selected");
            return;
        }
        BluetoothManager bm =
                (BluetoothManager) appContext.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            setStatus("bluetooth off");
            scheduleRetry();
            return;
        }
        BluetoothDevice device;
        try {
            device = adapter.getRemoteDevice(address);
        } catch (IllegalArgumentException e) {
            setStatus("bad address " + address);
            return;
        }
        setStatus("connecting to " + address);
        try {
            // TRANSPORT_LE explicitly. A dual mode device left on the default can be reached
            // over BR/EDR instead, where the GATT service discovery below finds nothing.
            gatt = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    ? device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
                    : device.connectGatt(appContext, false, callback);
        } catch (SecurityException e) {
            setStatus("connect refused: " + e.getMessage());
            return;
        }
        if (gatt == null) {
            setStatus("connectGatt returned null");
            scheduleRetry();
        }
    }

    @SuppressLint("MissingPermission")
    private void disconnect(String why) {
        main.removeCallbacks(retryRunnable);
        if (gatt != null) {
            try {
                gatt.disconnect();
                gatt.close();
            } catch (SecurityException ignored) {
            }
            gatt = null;
        }
        assembler.reset();
        setStatus(why);
    }

    private final Runnable retryRunnable = new Runnable() {
        @Override
        public void run() {
            if (wantConnected) connect();
        }
    };

    /**
     * Queues another attempt, lengthening the wait each time.
     *
     * A vehicle sensor is off whenever its own power is, so a failed connect is the normal
     * resting state rather than an error, and retrying every two seconds for hours would keep
     * the radio busy for nothing. The backoff tops out at a minute so a device coming back is
     * still picked up without anyone touching the screen.
     */
    private void scheduleRetry() {
        if (!wantConnected) return;
        long delay = RETRY_BACKOFF_MS[Math.min(retryIndex, RETRY_BACKOFF_MS.length - 1)];
        retryIndex++;
        main.removeCallbacks(retryRunnable);
        main.postDelayed(retryRunnable, delay);
        EventLog.log("BLE", "retry in " + delay + "ms (attempt " + retryIndex + ")");
    }

    private boolean hasConnectPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        return appContext.checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                == PackageManager.PERMISSION_GRANTED;
    }

    // ----------------------------------------------------------------- callback

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {

        @Override
        public void onConnectionStateChange(BluetoothGatt g, int gattStatus, int newState) {
            main.post(() -> {
                String address = BleConfig.getAddress(appContext);
                if (newState == BluetoothGatt.STATE_CONNECTED) {
                    retryIndex = 0;
                    connectedAt = android.os.SystemClock.elapsedRealtime();
                    EventLog.log("BLE", "connected " + address
                            + " name=" + BleConfig.getName(appContext)
                            + " gattStatus=" + gattStatus);
                    setStatus("connected, discovering services");
                    requestLargerMtu(g);
                    discover(g);
                } else if (newState == BluetoothGatt.STATE_DISCONNECTED) {
                    // Flush first: a link dropped mid-frame may still hold a complete reading
                    // that only lacked its newline.
                    handleLine(assembler.flush());
                    long heldFor = connectedAt == 0 ? 0
                            : android.os.SystemClock.elapsedRealtime() - connectedAt;
                    // gattStatus is the one number worth having: 8 is a supervision timeout
                    // (the device went out of range or lost power), 19 is the peer hanging up
                    // deliberately, 133 is the stack giving up on a connect attempt.
                    EventLog.log("BLE", "disconnected " + address
                            + " gattStatus=" + gattStatus
                            + " heldFor=" + heldFor + "ms"
                            + " frames=" + framesSeen + " metrics=" + metricsProduced);
                    connectedAt = 0;
                    writeCharacteristic = null;
                    writeQueue.clear();
                    writeInFlight = false;
                    chunkSize = 20;
                    // The handle must be closed, not reused. Reconnecting on the same
                    // BluetoothGatt leaks a client interface each time and the stack runs out
                    // at around thirty.
                    closeQuietly(g);
                    if (gatt == g) gatt = null;
                    setStatus("disconnected (status " + gattStatus + ")");
                    scheduleRetry();
                }
            });
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int gattStatus) {
            main.post(() -> {
                if (gattStatus == BluetoothGatt.GATT_SUCCESS) {
                    // Three bytes of ATT header come off the top of the MTU.
                    chunkSize = Math.max(20, mtu - 3);
                    EventLog.log("BLE", "MTU " + mtu + ", chunk " + chunkSize);
                }
            });
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch,
                int gattStatus) {
            main.post(() -> {
                if (gattStatus != BluetoothGatt.GATT_SUCCESS) {
                    EventLog.log("BLE", "write failed, gattStatus=" + gattStatus);
                }
                writeInFlight = false;
                pumpWrites();
            });
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int gattStatus) {
            main.post(() -> {
                if (gattStatus != BluetoothGatt.GATT_SUCCESS) {
                    setStatus("service discovery failed (" + gattStatus + ")");
                    return;
                }
                subscribe(g);
            });
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            // Read on the callback thread on purpose: the value buffer is reused by the stack
            // and is only valid for the duration of this call, so it is copied before the hop.
            byte[] data = ch.getValue();
            byte[] copy = data == null ? null : data.clone();
            main.post(() -> consume(copy));
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d,
                int gattStatus) {
            main.post(() -> setStatus(gattStatus == BluetoothGatt.GATT_SUCCESS
                    ? "subscribed, receiving"
                    : "subscribe failed (" + gattStatus + ")"));
        }
    };

    @SuppressLint("MissingPermission")
    private void closeQuietly(BluetoothGatt g) {
        try {
            g.close();
        } catch (SecurityException ignored) {
        }
    }

    @SuppressLint("MissingPermission")
    private void discover(BluetoothGatt g) {
        try {
            if (!g.discoverServices()) setStatus("discoverServices refused");
        } catch (SecurityException e) {
            setStatus("discover refused: " + e.getMessage());
        }
    }

    /**
     * Finds the configured characteristic and turns notifications on.
     *
     * The configured service is tried first, and if it is absent the characteristic is looked
     * for in every service. Custom firmware frequently advertises a service UUID that does not
     * match the one it actually exposes, and the characteristic is the part that matters.
     */
    @SuppressLint("MissingPermission")
    private void subscribe(BluetoothGatt g) {
        UUID serviceUuid = BleConfig.parseUuid(BleConfig.getServiceUuid(appContext));
        UUID notifyUuid = BleConfig.parseUuid(BleConfig.getNotifyUuid(appContext));
        if (notifyUuid == null) {
            setStatus("notify UUID is not valid");
            return;
        }

        BluetoothGattCharacteristic target = null;
        if (serviceUuid != null) {
            BluetoothGattService svc = g.getService(serviceUuid);
            if (svc != null) target = svc.getCharacteristic(notifyUuid);
        }
        if (target == null) {
            List<BluetoothGattService> all = g.getServices();
            if (all != null) {
                for (BluetoothGattService svc : all) {
                    BluetoothGattCharacteristic c = svc.getCharacteristic(notifyUuid);
                    if (c != null) {
                        target = c;
                        EventLog.log("BLE", "notify characteristic found under "
                                + svc.getUuid() + ", not the configured service");
                        break;
                    }
                }
            }
        }
        if (target == null) {
            setStatus("characteristic " + notifyUuid + " not found");
            logDiscovered(g);
            return;
        }

        // Resolved now rather than at send time, while the service list is already in hand.
        // Same fallback as the notify lookup, for the same reason.
        writeCharacteristic = null;
        UUID writeUuid = BleConfig.parseUuid(BleConfig.getWriteUuid(appContext));
        if (writeUuid != null) {
            if (serviceUuid != null) {
                BluetoothGattService svc = g.getService(serviceUuid);
                if (svc != null) writeCharacteristic = svc.getCharacteristic(writeUuid);
            }
            if (writeCharacteristic == null) {
                List<BluetoothGattService> all = g.getServices();
                if (all != null) {
                    for (BluetoothGattService svc : all) {
                        BluetoothGattCharacteristic c = svc.getCharacteristic(writeUuid);
                        if (c != null) {
                            writeCharacteristic = c;
                            break;
                        }
                    }
                }
            }
            EventLog.log("BLE", writeCharacteristic == null
                    ? "write characteristic " + writeUuid + " not found, sending disabled"
                    : "write characteristic ready " + writeUuid);
        } else {
            EventLog.log("BLE", "no write characteristic configured, sending disabled");
        }

        try {
            if (!g.setCharacteristicNotification(target, true)) {
                setStatus("setCharacteristicNotification refused");
                return;
            }
            BluetoothGattDescriptor cccd = target.getDescriptor(CCCD);
            if (cccd == null) {
                // Some firmware notifies without exposing the descriptor. Local notification
                // is already on, so this is worth continuing with rather than failing.
                setStatus("subscribed without CCCD, receiving");
                return;
            }
            boolean indicate = (target.getProperties()
                    & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0;
            cccd.setValue(indicate
                    ? BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                    : BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            if (!g.writeDescriptor(cccd)) setStatus("writeDescriptor refused");
        } catch (SecurityException e) {
            setStatus("subscribe refused: " + e.getMessage());
        }
    }

    /** Dumps what the device does expose, which is the only way to find a wrong UUID remotely. */
    private void logDiscovered(BluetoothGatt g) {
        List<BluetoothGattService> all = g.getServices();
        if (all == null) return;
        for (BluetoothGattService svc : all) {
            StringBuilder sb = new StringBuilder("BLE service ")
                    .append(svc.getUuid()).append(" chars:");
            for (BluetoothGattCharacteristic c : svc.getCharacteristics()) {
                sb.append(' ').append(c.getUuid());
            }
            EventLog.log("BLE", sb.toString());
        }
    }

    // ----------------------------------------------------------------- data out

    /**
     * Sends a line to the device's write characteristic.
     *
     * Safe to call from any thread; the work is moved to the main thread because every GATT
     * operation on this client is driven from there and interleaving a write from a background
     * thread is how the queue below loses track of what is in flight.
     *
     * @return false when there is nothing to send it over, which the caller reports; true only
     *         means the payload was queued, since the write itself completes asynchronously
     */
    public boolean send(String payload) {
        if (payload == null) return false;
        // Newline terminated, symmetrically with the framing on the way in: a firmware reading
        // lines needs the terminator, and one that does not care is unaffected by it.
        String line = payload.endsWith("\n") ? payload : payload + "\n";
        byte[] bytes = line.getBytes(java.nio.charset.StandardCharsets.UTF_8);

        if (gatt == null || writeCharacteristic == null) {
            EventLog.log("BLE", "send refused, not connected: " + preview(payload));
            return false;
        }
        main.post(() -> {
            int chunks = 0;
            for (int i = 0; i < bytes.length; i += chunkSize) {
                int len = Math.min(chunkSize, bytes.length - i);
                byte[] chunk = new byte[len];
                System.arraycopy(bytes, i, chunk, 0, len);
                writeQueue.add(chunk);
                chunks++;
            }
            EventLog.log("BLE", "send " + bytes.length + "B in " + chunks
                    + " chunk(s): " + preview(payload));
            pumpWrites();
        });
        return true;
    }

    /** Starts the next queued chunk if the previous one has completed. */
    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private void pumpWrites() {
        if (writeInFlight || writeQueue.isEmpty()) return;
        BluetoothGatt g = gatt;
        BluetoothGattCharacteristic ch = writeCharacteristic;
        if (g == null || ch == null) {
            writeQueue.clear();
            return;
        }
        byte[] chunk = writeQueue.poll();
        try {
            // The setValue/writeCharacteristic pair is deprecated from API 33 in favour of an
            // overload taking the bytes directly, but the replacement does not exist on this
            // module's minSdk and the old path still works on 33 and 34.
            ch.setValue(chunk);
            boolean noResponse = (ch.getProperties()
                    & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                    && (ch.getProperties()
                    & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0;
            ch.setWriteType(noResponse
                    ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            if (!g.writeCharacteristic(ch)) {
                EventLog.log("BLE", "writeCharacteristic refused, dropping "
                        + (writeQueue.size() + 1) + " chunk(s)");
                writeQueue.clear();
                return;
            }
            writeInFlight = true;
            if (noResponse) {
                // A no-response write gets no completion callback on some stacks, so the queue
                // would stall on the first chunk. Released immediately instead; ordering is
                // still preserved because this runs on the one thread that touches the queue.
                writeInFlight = false;
                main.post(this::pumpWrites);
            }
        } catch (SecurityException e) {
            EventLog.log("BLE", "write refused: " + e.getMessage());
            writeQueue.clear();
        }
    }

    @SuppressLint("MissingPermission")
    private void requestLargerMtu(BluetoothGatt g) {
        try {
            // 247 is the largest a single LL packet carries with data length extension, and
            // asking is free: a peripheral that cannot manage it simply answers with less.
            g.requestMtu(247);
        } catch (SecurityException ignored) {
        }
    }

    /** Trims a payload for the log, which is a ring buffer rather than a transcript. */
    private static String preview(String s) {
        String oneLine = s.replace("\n", "\\n").replace("\r", "\\r");
        return oneLine.length() > 120 ? oneLine.substring(0, 120) + "..." : oneLine;
    }

    // ------------------------------------------------------------------ data in

    private void consume(byte[] chunk) {
        for (String line : assembler.append(chunk)) {
            handleLine(line);
        }
    }

    private void handleLine(String line) {
        if (line == null || line.trim().isEmpty()) return;
        framesSeen++;
        lastLine = line.length() > 200 ? line.substring(0, 200) + "..." : line;

        List<Metric> metrics = MetricMapper.map(line, BleConfig.getMappings(appContext));

        // Every frame, under its own tag. This is one line per sensor reading, so it is the
        // tag to switch off first when the log is being used for something else -- which is
        // exactly why it is not the same tag as the connection events.
        EventLog.log("BLE_RX", "rx " + preview(line) + " -> " + metrics.size() + " metric(s)");

        if (metrics.isEmpty()) {
            // Also under BLE, because a frame arriving and mapping to nothing is a
            // configuration fault rather than traffic, and is worth seeing with BLE_RX off.
            EventLog.log("BLE", "frame produced no metrics: " + lastLine);
        } else if (server != null) {
            for (Metric m : metrics) {
                server.ingest(m);
                metricsProduced++;
            }
        }
        notifyStatus();
    }

    private void setStatus(String s) {
        status = s;
        EventLog.log("BLE", s);
        notifyStatus();
    }

    private void notifyStatus() {
        StatusListener l = statusListener;
        if (l != null) l.onBleStatus(status, lastLine);
    }
}
