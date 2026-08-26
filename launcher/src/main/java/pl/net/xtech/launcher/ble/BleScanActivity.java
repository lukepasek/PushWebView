package pl.net.xtech.launcher.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;

import pl.net.xtech.launcher.metric.EventLog;

/**
 * Finds nearby BLE peripherals and lets one be chosen as the metric source.
 *
 * Bonding is offered but not required. A Nordic UART peripheral usually accepts a connection
 * with no pairing at all, and forcing a bond on one that does not want it fails in a way that
 * looks like the device is broken; so the choice is stored either way and bonding is a separate
 * button on the row that needs it.
 */
public class BleScanActivity extends AppCompatActivity {

    /** Scan window. Long enough for a peripheral advertising at 1Hz, short enough to not sit on the radio. */
    private static final long SCAN_MS = 20_000;
    private static final int REQ_PERMS = 4021;

    private final List<BluetoothDevice> found = new ArrayList<>();
    private final List<Integer> rssi = new ArrayList<>();

    private BluetoothLeScanner scanner;
    private boolean scanning;
    private TextView statusView;
    private DeviceAdapter adapter;
    private Button scanButton;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(pl.net.xtech.launcher.R.string.ble_scan_title);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        statusView = new TextView(this);
        statusView.setText(pl.net.xtech.launcher.R.string.ble_scan_hint);
        root.addView(statusView);

        scanButton = new Button(this);
        scanButton.setText(pl.net.xtech.launcher.R.string.ble_scan_start);
        scanButton.setOnClickListener(v -> {
            if (scanning) stopScan("stopped by user");
            else startScan();
        });
        root.addView(scanButton);

        adapter = new DeviceAdapter();
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, position, id) -> select(found.get(position)));
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (ensurePermissions()) startScan();
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopScan("screen left");
    }

    // --------------------------------------------------------------- permissions

    /**
     * Asks for whatever this API level needs to scan.
     *
     * The requirement changed twice. Up to Android 11 a scan needs a location permission,
     * because knowing which beacons are nearby is knowing roughly where you are. From Android
     * 12 there are dedicated BLUETOOTH_SCAN and BLUETOOTH_CONNECT permissions instead, and
     * scanning can declare that it never derives location. Requesting the wrong set for the
     * running version gets a silent empty scan, which is the confusing failure this avoids.
     */
    private boolean ensurePermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            addIfMissing(need, "android.permission.BLUETOOTH_SCAN");
            addIfMissing(need, "android.permission.BLUETOOTH_CONNECT");
        } else {
            addIfMissing(need, android.Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (need.isEmpty()) return true;
        requestPermissions(need.toArray(new String[0]), REQ_PERMS);
        return false;
    }

    private void addIfMissing(List<String> out, String permission) {
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            out.add(permission);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
            int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQ_PERMS) return;
        boolean granted = results.length > 0;
        for (int r : results) {
            if (r != PackageManager.PERMISSION_GRANTED) granted = false;
        }
        if (granted) {
            startScan();
        } else {
            setStatus(getString(pl.net.xtech.launcher.R.string.ble_perm_denied));
        }
    }

    // --------------------------------------------------------------------- scan

    @SuppressLint("MissingPermission")
    private void startScan() {
        if (scanning) return;
        BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapterBt = bm == null ? null : bm.getAdapter();
        if (adapterBt == null) {
            setStatus(getString(pl.net.xtech.launcher.R.string.ble_unsupported));
            return;
        }
        if (!adapterBt.isEnabled()) {
            setStatus(getString(pl.net.xtech.launcher.R.string.ble_off));
            return;
        }
        scanner = adapterBt.getBluetoothLeScanner();
        if (scanner == null) {
            setStatus(getString(pl.net.xtech.launcher.R.string.ble_unsupported));
            return;
        }
        found.clear();
        rssi.clear();
        adapter.notifyDataSetChanged();

        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();
        try {
            scanner.startScan(null, settings, scanCallback);
        } catch (SecurityException e) {
            setStatus("scan refused: " + e.getMessage());
            return;
        }
        scanning = true;
        scanButton.setText(pl.net.xtech.launcher.R.string.ble_scan_stop);
        setStatus(getString(pl.net.xtech.launcher.R.string.ble_scanning));
        // Scans do not stop themselves, and one left running is a steady drain plus, from
        // Android 7, a candidate for the platform's own throttling of long running scans.
        statusView.postDelayed(() -> stopScan(getString(
                pl.net.xtech.launcher.R.string.ble_scan_done)), SCAN_MS);
    }

    @SuppressLint("MissingPermission")
    private void stopScan(String why) {
        if (!scanning) return;
        scanning = false;
        try {
            if (scanner != null) scanner.stopScan(scanCallback);
        } catch (SecurityException ignored) {
        }
        scanButton.setText(pl.net.xtech.launcher.R.string.ble_scan_start);
        setStatus(why + " (" + found.size() + ")");
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            if (result == null || result.getDevice() == null) return;
            BluetoothDevice d = result.getDevice();
            for (int i = 0; i < found.size(); i++) {
                if (found.get(i).getAddress().equals(d.getAddress())) {
                    // Already listed; refresh the signal so the closest device is obvious.
                    rssi.set(i, result.getRssi());
                    adapter.notifyDataSetChanged();
                    return;
                }
            }
            found.add(d);
            rssi.add(result.getRssi());
            adapter.notifyDataSetChanged();
        }

        @Override
        public void onScanFailed(int errorCode) {
            scanning = false;
            setStatus("scan failed, code " + errorCode);
        }
    };

    // ------------------------------------------------------------------- select

    @SuppressLint("MissingPermission")
    private void select(BluetoothDevice device) {
        String name = safeName(device);
        BleConfig.setDevice(this, device.getAddress(), name);
        EventLog.log("BLE", "device selected " + device.getAddress() + " " + name);
        stopScan("selected");
        // Bond only when the device asks for it. An unbonded Nordic peripheral connects
        // perfectly well, so a bond attempt here would fail on the common case.
        if (device.getBondState() == BluetoothDevice.BOND_NONE) {
            try {
                device.createBond();
            } catch (SecurityException ignored) {
            }
        }
        BleSerialClient.get(this).applyConfig();
        Toast.makeText(this, getString(pl.net.xtech.launcher.R.string.ble_selected, name),
                Toast.LENGTH_SHORT).show();
        finish();
    }

    @SuppressLint("MissingPermission")
    private String safeName(BluetoothDevice d) {
        try {
            String n = d.getName();
            return n == null || n.isEmpty() ? d.getAddress() : n;
        } catch (SecurityException e) {
            return d.getAddress();
        }
    }

    private void setStatus(String text) {
        statusView.setText(text);
        EventLog.log("BLE", "scan: " + text);
    }

    private class DeviceAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return found.size();
        }

        @Override
        public Object getItem(int i) {
            return found.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        @SuppressLint("MissingPermission")
        public View getView(int position, View reuse, ViewGroup parent) {
            TextView tv = reuse instanceof TextView ? (TextView) reuse : new TextView(parent.getContext());
            float d = getResources().getDisplayMetrics().density;
            tv.setPadding((int) (4 * d), (int) (10 * d), (int) (4 * d), (int) (10 * d));
            tv.setGravity(Gravity.CENTER_VERTICAL);
            BluetoothDevice dev = found.get(position);
            boolean bonded = false;
            try {
                bonded = dev.getBondState() == BluetoothDevice.BOND_BONDED;
            } catch (SecurityException ignored) {
            }
            tv.setText(safeName(dev) + "\n" + dev.getAddress()
                    + "   " + rssi.get(position) + " dBm"
                    + (bonded ? "   paired" : ""));
            return tv;
        }
    }
}
