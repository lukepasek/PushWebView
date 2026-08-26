package pl.net.xtech.launcher.ble;

import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;

import pl.net.xtech.launcher.R;

/**
 * Edits the rules turning incoming JSON fields into metrics.
 *
 * With the list empty the source runs in passthrough, reading each line as the metric format
 * the HTTP endpoint accepts. That is stated on the screen because an empty list otherwise
 * looks like a source that cannot work yet, when in fact it is the mode that needs no setup.
 */
public class BleMappingActivity extends AppCompatActivity {

    private final List<FieldMapping> mappings = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private final List<String> rows = new ArrayList<>();
    private TextView emptyNote;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.ble_mapping_title);
        float d = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * d);
        root.setPadding(pad, pad, pad, pad);

        emptyNote = new TextView(this);
        root.addView(emptyNote);

        Button add = new Button(this);
        add.setText(R.string.ble_mapping_add);
        add.setOnClickListener(v -> edit(-1));
        root.addView(add);

        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, rows);
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, position, id) -> edit(position));
        list.setOnItemLongClickListener((p, v, position, id) -> {
            confirmDelete(position);
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        mappings.clear();
        mappings.addAll(BleConfig.getMappings(this));
        refresh();
    }

    private void refresh() {
        rows.clear();
        for (FieldMapping m : mappings) {
            rows.add(m.summary());
        }
        adapter.notifyDataSetChanged();
        emptyNote.setText(mappings.isEmpty()
                ? getString(R.string.ble_mapping_empty)
                : getString(R.string.ble_mapping_count, mappings.size()));
    }

    private void persist() {
        BleConfig.setMappings(this, mappings);
        // The client reads the mappings per frame, so nothing needs restarting; applyConfig is
        // still called so that turning the source on from here takes effect at once.
        BleSerialClient.get(this).applyConfig();
        refresh();
    }

    private void confirmDelete(int index) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.ble_mapping_delete)
                .setMessage(mappings.get(index).summary())
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    mappings.remove(index);
                    persist();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** @param index row being edited, or -1 to add a new one */
    private void edit(int index) {
        FieldMapping m = index < 0 ? new FieldMapping() : mappings.get(index);
        float d = getResources().getDisplayMetrics().density;

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * d);
        form.setPadding(pad, pad, pad, pad);

        EditText source = field(form, getString(R.string.ble_map_source), m.source, false);
        EditText id = field(form, getString(R.string.ble_map_id), m.id, false);
        EditText name = field(form, getString(R.string.ble_map_name), m.name, false);
        EditText unit = field(form, getString(R.string.ble_map_unit), m.unit, false);
        EditText scale = field(form, getString(R.string.ble_map_scale),
                String.valueOf(m.scale), true);
        EditText offset = field(form, getString(R.string.ble_map_offset),
                String.valueOf(m.offset), true);
        EditText decimals = field(form, getString(R.string.ble_map_decimals),
                String.valueOf(m.decimals), true);

        // Scrolled, so the seven field form still reaches its buttons with the keyboard up.
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(form);

        new AlertDialog.Builder(this)
                .setTitle(index < 0 ? R.string.ble_mapping_add : R.string.ble_mapping_edit)
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, (dlg, w) -> {
                    m.source = source.getText().toString().trim();
                    m.id = id.getText().toString().trim();
                    m.name = name.getText().toString().trim();
                    m.unit = unit.getText().toString().trim();
                    m.scale = parseDouble(scale.getText().toString(), 1d);
                    m.offset = parseDouble(offset.getText().toString(), 0d);
                    m.decimals = (int) parseDouble(decimals.getText().toString(), -1d);
                    if (!m.isValid()) {
                        // Source and id are the two that cannot be guessed. Rejecting here
                        // beats storing a rule that silently never matches anything.
                        new AlertDialog.Builder(this)
                                .setMessage(R.string.ble_map_incomplete)
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                        return;
                    }
                    if (index < 0) mappings.add(m);
                    persist();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * Tolerates a blank or malformed number by falling back to the default, rather than
     * refusing the whole row: scale and offset are the fields most often left alone.
     */
    private static double parseDouble(String text, double fallback) {
        try {
            String t = text == null ? "" : text.trim();
            if (t.isEmpty()) return fallback;
            double v = Double.parseDouble(t);
            return Double.isNaN(v) || Double.isInfinite(v) ? fallback : v;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private EditText field(LinearLayout parent, String hint, String value, boolean numeric) {
        TextView label = new TextView(this);
        label.setText(hint);
        parent.addView(label);
        EditText et = new EditText(this);
        et.setText(value);
        et.setSingleLine(true);
        et.setInputType(numeric
                ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                        | InputType.TYPE_NUMBER_FLAG_SIGNED
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        parent.addView(et);
        return et;
    }
}
