package pl.net.xtech.launcher.widget;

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
    /**
     * Set when the gesture in progress is the one that selected this widget. Releasing a tap
     * on a selected widget deselects it, and without this the long-press that selects would
     * be undone by its own release.
     */
    private boolean selectedThisGesture = false;
    private boolean editMode = false;
    private boolean locked = true;
    private final int touchSlop;
    private final long longPressTimeout;
    private OnWidgetActionListener listener;

    private ImageView removeButton;
    private ImageView centerButton;
    private ImageView editButton;
    private View resizeHandle;
    private boolean resizing = false;
    private float resizeStartX, resizeStartY;
    private int resizeStartW, resizeStartH;

    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Runnable longPressRunnable = () -> {
        if (locked) return;
        longPressed = true;
        selectedThisGesture = true;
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

    public void setLocked(boolean locked) {
        this.locked = locked;
        if (locked && editMode) exitEditMode();
    }

    public boolean isLocked() {
        return locked;
    }

    public boolean isEditing() {
        return editMode;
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

        // Center button (top-left)
        centerButton = new ImageView(context);
        centerButton.setImageResource(android.R.drawable.ic_menu_mylocation);
        centerButton.setColorFilter(Color.WHITE);
        GradientDrawable centerBg = new GradientDrawable();
        centerBg.setShape(GradientDrawable.OVAL);
        centerBg.setColor(0xCC2196F3);
        centerButton.setBackground(centerBg);
        centerButton.setPadding(btnPad, btnPad, btnPad, btnPad);
        LayoutParams centerLp = new LayoutParams(btnSize, btnSize);
        centerLp.gravity = Gravity.TOP | Gravity.START;
        centerButton.setLayoutParams(centerLp);
        centerButton.setVisibility(GONE);
        centerButton.setOnClickListener(v -> centerOnScreen());
        addView(centerButton);

        // Edit/decorate button (bottom-left)
        editButton = new ImageView(context);
        editButton.setImageResource(android.R.drawable.ic_menu_edit);
        editButton.setColorFilter(Color.WHITE);
        GradientDrawable editBg = new GradientDrawable();
        editBg.setShape(GradientDrawable.OVAL);
        editBg.setColor(0xCCFF9800);
        editButton.setBackground(editBg);
        editButton.setPadding(btnPad, btnPad, btnPad, btnPad);
        LayoutParams editLp = new LayoutParams(btnSize, btnSize);
        editLp.gravity = Gravity.BOTTOM | Gravity.START;
        editButton.setLayoutParams(editLp);
        editButton.setVisibility(GONE);
        editButton.setOnClickListener(v -> {
            if (listener != null) listener.onLongPress(this);
        });
        addView(editButton);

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
        centerButton.setVisibility(VISIBLE);
        editButton.setVisibility(VISIBLE);
        resizeHandle.setVisibility(VISIBLE);
        removeButton.bringToFront();
        centerButton.bringToFront();
        editButton.bringToFront();
        resizeHandle.bringToFront();
        invalidate();
    }

    public void exitEditMode() {
        editMode = false;
        longPressed = false;
        dragging = false;
        removeButton.setVisibility(GONE);
        centerButton.setVisibility(GONE);
        editButton.setVisibility(GONE);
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
                selectedThisGesture = false;
                // Only arm the select-on-long-press when global edit is on. Scheduling
                // it while locked was dead: longPressRunnable bails on `locked`.
                if (!editMode && !locked) {
                    handler.postDelayed(longPressRunnable, longPressTimeout);
                }
                // Intercept in edit mode or when unlocked (global edit)
                return editMode || !locked;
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

    private void centerOnScreen() {
        ViewGroup parent = (ViewGroup) getParent();
        if (parent == null) return;
        int parentW = parent.getWidth();
        setX((parentW - getWidth()) / 2f);
        if (listener != null) listener.onDragEnd(this);
        exitEditMode();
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
        if (centerButton.getVisibility() == VISIBLE) {
            if (x >= centerButton.getLeft() && x <= centerButton.getRight()
                    && y >= centerButton.getTop() && y <= centerButton.getBottom()) {
                return true;
            }
        }
        if (editButton.getVisibility() == VISIBLE) {
            if (x >= editButton.getLeft() && x <= editButton.getRight()
                    && y >= editButton.getTop() && y <= editButton.getBottom()) {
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
                // Reset here as well as in onInterceptTouchEvent: a child that has called
                // requestDisallowInterceptTouchEvent skips interception entirely, and the
                // down still has to arrive with a clean gesture state.
                selectedThisGesture = false;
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
                // A cancelled gesture leaves the selection as it was, neither selecting nor
                // deselecting -- the touch went somewhere else, so it expressed no intent.
                if (ev.getAction() != MotionEvent.ACTION_UP) break;
                if (editMode) {
                    // Tapping an already-selected widget deselects it. Holding one past the
                    // long-press timeout selects it from longPressRunnable mid-gesture, and
                    // that release must not immediately undo the selection: before this
                    // check it did, so selecting only stuck if the widget was dragged far
                    // enough to leave through the branch above.
                    if (!selectedThisGesture) exitEditMode();
                    return true;
                }
                // Short tap selects while global edit is on.
                if (!locked) {
                    enterEditMode();
                    selectedThisGesture = true;
                    return true;
                }
                break;
        }
        return super.onTouchEvent(ev);
    }
}
