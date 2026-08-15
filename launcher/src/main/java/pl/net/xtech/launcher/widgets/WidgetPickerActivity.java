package pl.net.xtech.launcher.widgets;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import pl.net.xtech.launcher.R;

import java.util.List;

/**
 * A simple activity that lists all available app widgets so the user can pick one.
 * Used as a fallback picker if the system widget picker is not available.
 */
public class WidgetPickerActivity extends AppCompatActivity {

    private int allocatedWidgetId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_widget_picker);

        allocatedWidgetId = getIntent().getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID);

        ListView listView = findViewById(R.id.widgetList);
        AppWidgetManager manager = AppWidgetManager.getInstance(this);
        List<AppWidgetProviderInfo> providers = manager.getInstalledProviders();

        listView.setAdapter(new WidgetAdapter(providers));
        listView.setOnItemClickListener((parent, view, position, id) -> {
            AppWidgetProviderInfo info = providers.get(position);
            Intent resultIntent = new Intent();
            resultIntent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, allocatedWidgetId);
            // Store chosen provider so caller can bind it
            resultIntent.putExtra("chosen_provider",
                    info.provider.flattenToString());
            setResult(RESULT_OK, resultIntent);
            finish();
        });
    }

    private static class WidgetAdapter extends BaseAdapter {
        private final List<AppWidgetProviderInfo> items;

        WidgetAdapter(List<AppWidgetProviderInfo> items) {
            this.items = items;
        }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(parent.getContext())
                        .inflate(android.R.layout.simple_list_item_1, parent, false);
            }
            TextView tv = convertView.findViewById(android.R.id.text1);
            AppWidgetProviderInfo info = items.get(position);
            tv.setText(info.loadLabel(parent.getContext().getPackageManager()));
            return convertView;
        }
    }
}
