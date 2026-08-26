package pl.net.xtech.launcher.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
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

    private final Paint selectionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float cornerRadius;
    private boolean addSelected = false;

    public MetricView(Context context, String metricId, String name, String value, String unit) {
        this(context, metricId, name, value, unit, true);
    }

    public MetricView(Context context, String metricId, String name, String value, String unit, boolean drawBackground) {
        super(context);
        this.metricId = metricId;

        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        float density = context.getResources().getDisplayMetrics().density;
        int pad = (int) (8 * density);
        setPadding(pad, pad, pad, pad);

        cornerRadius = 12 * density;
        selectionPaint.setStyle(Paint.Style.STROKE);
        selectionPaint.setColor(0xFF4FC3F7);
        selectionPaint.setStrokeWidth(3 * density);

        if (drawBackground) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(cornerRadius);
            bg.setColor(0x55000000);
            bg.setStroke((int) (1 * density), 0x66FFFFFF);
            setBackground(bg);
        }

        nameView = new TextView(context);
        nameView.setTextColor(0xAAFFFFFF);
        nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        nameView.setGravity(Gravity.CENTER);
        nameView.setSingleLine(true);
        nameView.setText(name);
        addView(nameView);

        LinearLayout valueRow = new LinearLayout(context);
        valueRow.setOrientation(HORIZONTAL);
        valueRow.setGravity(Gravity.CENTER | Gravity.BOTTOM);
        LayoutParams rowLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = (int) (2 * density);
        valueRow.setLayoutParams(rowLp);

        valueView = new TextView(context);
        valueView.setTextColor(Color.WHITE);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        valueView.setSingleLine(true);
        valueView.setText(value);
        valueRow.addView(valueView);

        unitView = new TextView(context);
        unitView.setTextColor(0x99FFFFFF);
        unitView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        unitView.setSingleLine(true);
        unitView.setText(unit);
        LayoutParams unitLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        unitLp.leftMargin = (int) (3 * density);
        unitView.setLayoutParams(unitLp);
        valueRow.addView(unitView);

        addView(valueRow);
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

    /** Draws a rounded outline marking this metric as picked for adding to the home screen. */
    public void setAddSelected(boolean selected) {
        if (addSelected == selected) return;
        addSelected = selected;
        invalidate();
    }

    public boolean isAddSelected() {
        return addSelected;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        // After super, so the outline sits above the value text rather than under it.
        if (!addSelected) return;
        float inset = selectionPaint.getStrokeWidth() / 2f;
        canvas.drawRoundRect(inset, inset, getWidth() - inset, getHeight() - inset,
                cornerRadius, cornerRadius, selectionPaint);
    }
}
