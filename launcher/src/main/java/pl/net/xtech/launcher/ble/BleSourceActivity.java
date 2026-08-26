package pl.net.xtech.launcher.ble;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.switchmaterial.SwitchMaterial;

import pl.net.xtech.launcher.R;

/**
 * Configures the BLE serial source: which device, which characteristics, and whether it runs.
 *
 * Built in code rather than from a layout because the form is short and every field here is
 * driven by the preset switch, which is easier to keep honest in one place than split between
 * XML and a findViewById list.
 */
public class BleSourceActivity extends AppCompatActivity
        implements BleSerialClient.StatusListener {

    private SwitchMaterial enabledSwitch;
    private SwitchMaterial nordicSwitch;
    private EditText serviceField;
    private EditText notifyField;
    private EditText writeField;
    private TextView deviceView;
    private TextView statusView;
    private TextView lastLineView;

    private final float[] density = new float[1];

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.ble_source_title);
        density[0] = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);

        enabledSwitch = addSwitch(root, getString(R.string.ble_enable));
        enabledSwitch.setOnCheckedChangeListener((b, checked) -> save());

        deviceView = addText(root, "");
        Button pick = new Button(this);
        pick.setText(R.string.ble_pick_device);
        pick.setOnClickListener(v ->
                startActivity(new Intent(this, BleScanActivity.class)));
        root.addView(pick);

        Button forget = new Button(this);
        forget.setText(R.string.ble_forget_device);
        forget.setOnClickListener(v -> {
            BleConfig.clearDevice(this);
            BleSerialClient.get(this).applyConfig();
            refresh();
        });
        root.addView(forget);

        addHeading(root, getString(R.string.ble_characteristics));
        nordicSwitch = addSwitch(root, getString(R.string.ble_use_nordic));
        nordicSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (checked) {
                serviceField.setText(BleConfig.NUS_SERVICE);
                notifyField.setText(BleConfig.NUS_NOTIFY);
                writeField.setText(BleConfig.NUS_WRITE);
            }
            setCustomEnabled(!checked);
            save();
        });

        serviceField = addField(root, getString(R.string.ble_service_uuid));
        notifyField = addField(root, getString(R.string.ble_notify_uuid));
        writeField = addField(root, getString(R.string.ble_write_uuid));

        Button apply = new Button(this);
        apply.setText(R.string.ble_apply);
        apply.setOnClickListener(v -> {
            if (save()) {
                BleSerialClient.get(this).applyConfig();
                Toast.makeText(this, R.string.ble_applied, Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(apply);

        addHeading(root, getString(R.string.ble_mapping_title));
        Button mapping = new Button(this);
        mapping.setText(R.string.ble_edit_mapping);
        mapping.setOnClickListener(v ->
                startActivity(new Intent(this, BleMappingActivity.class)));
        root.addView(mapping);

        addHeading(root, getString(R.string.ble_status));
        statusView = addText(root, "");
        lastLineView = addText(root, "");

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        BleSerialClient.get(this).setStatusListener(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Dropped on the way out: the client outlives this screen, and a listener holding a
        // finished activity is a leak that also crashes on the next status change.
        BleSerialClient.get(this).setStatusListener(null);
        save();
    }

    private void refresh() {
        enabledSwitch.setChecked(BleConfig.isEnabled(this));
        String address = BleConfig.getAddress(this);
        deviceView.setText(address == null
                ? getString(R.string.ble_no_device)
                : getString(R.string.ble_device_fmt, BleConfig.getName(this), address));
        boolean nordic = BleConfig.isNordic(this);
        nordicSwitch.setChecked(nordic);
        serviceField.setText(BleConfig.getServiceUuid(this));
        notifyField.setText(BleConfig.getNotifyUuid(this));
        writeField.setText(BleConfig.getWriteUuid(this));
        setCustomEnabled(!nordic);
        BleSerialClient client = BleSerialClient.get(this);
        onBleStatus(client.getStatus(), client.getLastLine());
    }

    private void setCustomEnabled(boolean enabled) {
        serviceField.setEnabled(enabled);
        notifyField.setEnabled(enabled);
        writeField.setEnabled(enabled);
    }

    /**
     * Writes the form back, refusing an unparseable UUID.
     *
     * Validated here rather than at connect time: a typo in a UUID otherwise surfaces minutes
     * later as a characteristic that cannot be found, on a screen the user has already left.
     */
    private boolean save() {
        if (serviceField == null) return false;
        String service = serviceField.getText().toString().trim();
        String notify = notifyField.getText().toString().trim();
        String write = writeField.getText().toString().trim();
        if (BleConfig.parseUuid(service) == null) {
            serviceField.setError(getString(R.string.ble_bad_uuid));
            return false;
        }
        if (BleConfig.parseUuid(notify) == null) {
            notifyField.setError(getString(R.string.ble_bad_uuid));
            return false;
        }
        // The write characteristic is optional: a sensor that only reports never needs one.
        if (!write.isEmpty() && BleConfig.parseUuid(write) == null) {
            writeField.setError(getString(R.string.ble_bad_uuid));
            return false;
        }
        BleConfig.setUuids(this, service, notify, write);
        BleConfig.setEnabled(this, enabledSwitch.isChecked());
        return true;
    }

    @Override
    public void onBleStatus(String status, String lastLine) {
        runOnUiThread(() -> {
            BleSerialClient client = BleSerialClient.get(this);
            statusView.setText(getString(R.string.ble_status_fmt, status, client.getCounters()));
            lastLineView.setText(lastLine == null || lastLine.isEmpty()
                    ? getString(R.string.ble_no_data)
                    : getString(R.string.ble_last_line_fmt, lastLine));
        });
    }

    // ------------------------------------------------------------ view helpers

    private int dp(float value) {
        return (int) (value * density[0]);
    }

    private void addHeading(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setPadding(0, dp(16), 0, dp(4));
        parent.addView(tv);
    }

    private TextView addText(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setPadding(0, dp(4), 0, dp(4));
        parent.addView(tv);
        return tv;
    }

    private SwitchMaterial addSwitch(LinearLayout parent, String label) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView tv = new TextView(this);
        tv.setText(label);
        row.addView(tv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        SwitchMaterial sw = new SwitchMaterial(this);
        row.addView(sw);
        parent.addView(row);
        return sw;
    }

    private EditText addField(LinearLayout parent, String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        parent.addView(et);
        return et;
    }
}
