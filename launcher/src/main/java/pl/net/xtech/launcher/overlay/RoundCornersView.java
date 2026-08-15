package pl.net.xtech.launcher.overlay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.view.View;

public class RoundCornersView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clearPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private float cornerRadius;

    public RoundCornersView(Context context, float cornerRadiusDp) {
        super(context);
        this.cornerRadius = cornerRadiusDp * context.getResources().getDisplayMetrics().density;
        paint.setColor(0xFF000000);
        paint.setStyle(Paint.Style.FILL);
        clearPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    public void setCornerRadius(float radiusDp) {
        this.cornerRadius = radiusDp * getResources().getDisplayMetrics().density;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        float r = cornerRadius;

        // Draw black fill, then cut out a rounded rect to reveal content beneath
        canvas.drawColor(0xFF000000);
        path.reset();
        path.addRoundRect(0, 0, w, h, r, r, Path.Direction.CW);
        canvas.drawPath(path, clearPaint);
    }
}
