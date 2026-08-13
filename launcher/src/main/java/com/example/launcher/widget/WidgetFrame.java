package com.example.launcher.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

public class WidgetFrame extends FrameLayout {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private float downX, downY;
    private float dX, dY;
    private boolean longPressed = false;
    private boolean dragging = false;
    private boolean editMode = false;
    private final int touchSlop;
    private final long longPressTimeout;
    private OnWidgetActionListener listener;

    private ImageView removeButton;
    private View resizeHandle;
    private boolean resizing = false;
    private float resizeStartX, resizeStartY;
    private int resizeStartW, resizeStartH;

    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Runnable longPressRunnable = () -> {
        longPressed = true;
        // Cancel any ongoing touch in child views
        MotionEvent cancel = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0, 0, 0);
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).dispatchTouchEvent(cancel);
        }
        cancel.recycle();
        enterEditMode();
    };

    public interface OnWidgetActionListener {
        void onLongPress(WidgetFrame frame);
        void onDragEnd(WidgetFrame frame);
        void onRemove(WidgetFrame frame);
        void onResizeEnd(WidgetFrame frame);
    }

    public WidgetFrame(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        longPressTimeout = ViewConfiguration.getLongPressTimeout();
        setWillNotDraw(false);
        setClipChildren(false);
        setClipToPadding(false);

        float density = context.getResources().getDisplayMetrics().density;
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setColor(0xAAFFFFFF);
        borderPaint.setStrokeWidth(2 * density);

        createOverlayControls(context);
    }

    public void setOnWidgetActionListener(OnWidgetActionListener listener) {
        this.listener = listener;
    }

    private void createOverlayControls(Context context) {
        float density = context.getResources().getDisplayMetrics().density;

        removeButton = new ImageView(context);
        removeButton.setImageResource(android.R.drawable.ic_menu_close_clear_cancel);
        removeButton.setColorFilter(Color.WHITE);
        GradientDrawable removeBg = new GradientDrawable();
        removeBg.setShape(GradientDrawable.OVAL);
        removeBg.setColor(0xCCFF0000);
        removeButton.setBackground(removeBg);
        int btnSize = (int) (24 * density);
        int btnPad = (int) (4 * density);
        removeButton.setPadding(btnPad, btnPad, btnPad, btnPad);
        LayoutParams removeLp = new LayoutParams(btnSize, btnSize);
        removeLp.gravity = Gravity.TOP | Gravity.END;
        removeButton.setLayoutParams(removeLp);
        removeButton.setVisibility(GONE);
        removeButton.setOnClickListener(v -> {
            if (listener != null) listener.onRemove(this);
        });
        addView(removeButton);

        resizeHandle = new View(context);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setShape(GradientDrawable.OVAL);
        handleBg.setColor(0xCCFFFFFF);
        resizeHandle.setBackground(handleBg);
        int handleSize = (int) (20 * density);
        LayoutParams handleLp = new LayoutParams(handleSize, handleSize);
        handleLp.gravity = Gravity.BOTTOM | Gravity.END;
        resizeHandle.setLayoutParams(handleLp);
        resizeHandle.setVisibility(GONE);
        resizeHandle.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    resizing = true;
                    resizeStartX = event.getRawX();
                    resizeStartY = event.getRawY();
                    ViewGroup.LayoutParams lp = WidgetFrame.this.getLayoutParams();
                    resizeStartW = lp.width;
                    resizeStartH = lp.height;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (resizing) {
                        float dx = event.getRawX() - resizeStartX;
                        float dy = event.getRawY() - resizeStartY;
                        float minSize = 48 * density;
                        ViewGroup.LayoutParams lp2 = WidgetFrame.this.getLayoutParams();
                        lp2.width = Math.max((int) minSize, resizeStartW + (int) dx);
                        lp2.height = Math.max((int) minSize, resizeStartH + (int) dy);
                        WidgetFrame.this.setLayoutParams(lp2);
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    resizing = false;
                    if (listener != null) listener.onResizeEnd(this);
                    return true;
            }
            return false;
        });
        addView(resizeHandle);
    }

    public void enterEditMode() {
        editMode = true;
        removeButton.setVisibility(VISIBLE);
        resizeHandle.setVisibility(VISIBLE);
        removeButton.bringToFront();
        resizeHandle.bringToFront();
        invalidate();
    }

    public void exitEditMode() {
        editMode = false;
        longPressed = false;
        dragging = false;
        removeButton.setVisibility(GONE);
        resizeHandle.setVisibility(GONE);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (editMode) {
            float inset = borderPaint.getStrokeWidth() / 2f;
            canvas.drawRoundRect(inset, inset, getWidth() - inset, getHeight() - inset,
                    8, 8, borderPaint);
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (resizing) return false;

        // Don't intercept touches on the remove button or resize handle
        if (editMode && isTouchOnControl(ev)) {
            return false;
        }

        switch (ev.getAction()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getRawX();
                downY = ev.getRawY();
                dX = getX() - ev.getRawX();
                dY = getY() - ev.getRawY();
                longPressed = false;
                dragging = false;
                if (!editMode) {
                    handler.postDelayed(longPressRunnable, longPressTimeout);
                }
                // In edit mode, intercept to allow dragging
                return editMode;
            case MotionEvent.ACTION_MOVE:
                if (editMode || dragging || longPressed) {
                    return true;
                }
                float movedX = Math.abs(ev.getRawX() - downX);
                float movedY = Math.abs(ev.getRawY() - downY);
                if (movedX > touchSlop || movedY > touchSlop) {
                    handler.removeCallbacks(longPressRunnable);
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(longPressRunnable);
                return false;
        }
        return false;
    }

    private boolean isTouchOnControl(MotionEvent ev) {
        float x = ev.getX();
        float y = ev.getY();
        if (removeButton.getVisibility() == VISIBLE) {
            if (x >= removeButton.getLeft() && x <= removeButton.getRight()
                    && y >= removeButton.getTop() && y <= removeButton.getBottom()) {
                return true;
            }
        }
        if (resizeHandle.getVisibility() == VISIBLE) {
            if (x >= resizeHandle.getLeft() && x <= resizeHandle.getRight()
                    && y >= resizeHandle.getTop() && y <= resizeHandle.getBottom()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (resizing) return true;

        switch (ev.getAction()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getRawX();
                downY = ev.getRawY();
                dX = getX() - ev.getRawX();
                dY = getY() - ev.getRawY();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (editMode || longPressed) {
                    float movedX = Math.abs(ev.getRawX() - downX);
                    float movedY = Math.abs(ev.getRawY() - downY);
                    if (dragging || movedX > touchSlop || movedY > touchSlop) {
                        setX(ev.getRawX() + dX);
                        setY(ev.getRawY() + dY);
                        dragging = true;
                    }
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(longPressRunnable);
                if (dragging) {
                    dragging = false;
                    if (listener != null) listener.onDragEnd(this);
                    return true;
                }
                if (editMode) {
                    exitEditMode();
                    return true;
                }
                break;
        }
        return super.onTouchEvent(ev);
    }
}
