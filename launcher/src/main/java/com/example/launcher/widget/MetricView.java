package com.example.launcher.widget;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MetricView extends LinearLayout {

    private final String metricId;
    private final TextView nameView;
    private final TextView valueView;
    private final TextView unitView;

    public MetricView(Context context, String metricId, String name, String value, String unit) {
        super(context);
        this.metricId = metricId;

        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        float density = context.getResources().getDisplayMetrics().density;
        int pad = (int) (8 * density);
        setPadding(pad, pad, pad, pad);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(12 * density);
        bg.setColor(0x55000000);
        bg.setStroke((int) (1 * density), 0x66FFFFFF);
        setBackground(bg);

        nameView = new TextView(context);
        nameView.setTextColor(0xAAFFFFFF);
        nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        nameView.setGravity(Gravity.CENTER);
        nameView.setSingleLine(true);
        nameView.setText(name);
        addView(nameView);

        valueView = new TextView(context);
        valueView.setTextColor(Color.WHITE);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        valueView.setGravity(Gravity.CENTER);
        valueView.setSingleLine(true);
        valueView.setText(value);
        LayoutParams valueLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        valueLp.topMargin = (int) (2 * density);
        valueView.setLayoutParams(valueLp);
        addView(valueView);

        unitView = new TextView(context);
        unitView.setTextColor(0x99FFFFFF);
        unitView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        unitView.setGravity(Gravity.CENTER);
        unitView.setSingleLine(true);
        unitView.setText(unit);
        addView(unitView);
    }

    public String getMetricId() {
        return metricId;
    }

    public String getName() {
        return nameView.getText().toString();
    }

    public String getCurrentValue() {
        return valueView.getText().toString();
    }

    public String getCurrentUnit() {
        return unitView.getText().toString();
    }

    public void updateValue(String value, String unit) {
        valueView.setText(value);
        unitView.setText(unit);
    }
}
