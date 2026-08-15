package pl.net.xtech.launcher.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

public class SquigglySeekBar extends View {

    private final Paint wavePaintPlayed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaintUnplayed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private float progress = 0f;
    private float waveAmplitude;
    private float waveLength;
    private float phaseOffset = 0f;
    private OnSeekListener listener;

    public interface OnSeekListener {
        void onSeek(float progress);
    }

    public SquigglySeekBar(Context context) {
        this(context, null);
    }

    public SquigglySeekBar(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SquigglySeekBar(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        float density = context.getResources().getDisplayMetrics().density;
        waveAmplitude = 6 * density;
        waveLength = 20 * density;

        wavePaintPlayed.setStyle(Paint.Style.STROKE);
        wavePaintPlayed.setStrokeWidth(3 * density);
        wavePaintPlayed.setColor(0xFFFFFFFF);
        wavePaintPlayed.setStrokeCap(Paint.Cap.ROUND);

        wavePaintUnplayed.setStyle(Paint.Style.STROKE);
        wavePaintUnplayed.setStrokeWidth(2 * density);
        wavePaintUnplayed.setColor(0x66FFFFFF);
        wavePaintUnplayed.setStrokeCap(Paint.Cap.ROUND);

        thumbPaint.setStyle(Paint.Style.FILL);
        thumbPaint.setColor(0xFFFFFFFF);
    }

    public void setProgress(float progress) {
        this.progress = Math.max(0f, Math.min(1f, progress));
        invalidate();
    }

    public float getProgress() {
        return progress;
    }

    public void setWaveColor(int color) {
        wavePaintPlayed.setColor(color);
        thumbPaint.setColor(color);
        wavePaintUnplayed.setColor((color & 0x00FFFFFF) | 0x66000000);
        invalidate();
    }

    public void setOnSeekListener(OnSeekListener listener) {
        this.listener = listener;
    }

    public void animatePhase() {
        phaseOffset += 2f;
        if (phaseOffset > waveLength) phaseOffset -= waveLength;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float cy = h / 2f;
        float padding = waveAmplitude + thumbPaint.getStrokeWidth() + 8;
        float drawWidth = w - padding * 2;
        float thumbX = padding + drawWidth * progress;

        // Draw played portion (squiggly, anchored to start)
        path.reset();
        float x = padding;
        path.moveTo(x, cy);
        float halfWave = waveLength / 2f;
        int segIndex = 0;
        while (x < thumbX) {
            float segLen = Math.min(halfWave, thumbX - x);
            float nextX = x + segLen;
            float ctrl = x + segLen / 2f;
            float sign = (segIndex % 2 == 0) ? -1f : 1f;
            path.quadTo(ctrl, cy + sign * waveAmplitude, nextX, cy);
            x = nextX;
            segIndex++;
        }
        canvas.drawPath(path, wavePaintPlayed);

        // Draw unplayed portion (flat line)
        if (thumbX < padding + drawWidth) {
            canvas.drawLine(thumbX, cy, padding + drawWidth, cy, wavePaintUnplayed);
        }

        // Draw thumb
        float density = getResources().getDisplayMetrics().density;
        canvas.drawCircle(thumbX, cy, 5 * density, thumbPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        float padding = waveAmplitude + 8;
        float drawWidth = getWidth() - padding * 2;
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                float newProgress = (event.getX() - padding) / drawWidth;
                progress = Math.max(0f, Math.min(1f, newProgress));
                invalidate();
                if (listener != null && event.getAction() == MotionEvent.ACTION_UP) {
                    listener.onSeek(progress);
                }
                return true;
            case MotionEvent.ACTION_UP:
                newProgress = (event.getX() - padding) / drawWidth;
                progress = Math.max(0f, Math.min(1f, newProgress));
                invalidate();
                if (listener != null) {
                    listener.onSeek(progress);
                }
                return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredHeight = (int) (waveAmplitude * 2 + 24 * getResources().getDisplayMetrics().density);
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = resolveSize(desiredHeight, heightMeasureSpec);
        setMeasuredDimension(width, height);
    }
}
