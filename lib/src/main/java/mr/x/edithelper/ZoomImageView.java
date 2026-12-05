package mr.x.edithelper;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.PointF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewParent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageView;

/**
 * 支持双击缩放、双指缩放、拖拽的 ImageView。
 * 与 ViewPager2 协同：未放大时允许 ViewPager 左右切换，放大后自行接管触摸。
 */
public class ZoomImageView extends AppCompatImageView implements
        ScaleGestureDetector.OnScaleGestureListener,
        View.OnTouchListener {

    private final Matrix mMatrix = new Matrix();
    private final float[] mValues = new float[9];

    private ScaleGestureDetector mScaleDetector;
    private GestureDetector mGestureDetector;

    private float baseScale = 1f;     // 适应屏幕的最小比例
    private float currentScale = 1f;
    private float maxScale = 4f;      // 最大放大倍数（相对 baseScale）

    private final PointF lastPoint = new PointF();
    private boolean isMultiTouch = false;

    public ZoomImageView(Context context) {
        this(context, null);
    }

    public ZoomImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setScaleType(ScaleType.MATRIX);
        mScaleDetector = new ScaleGestureDetector(getContext(), this);
        mGestureDetector = new GestureDetector(getContext(),
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDoubleTap(@NonNull MotionEvent e) {
                        if (currentScale > baseScale + 0.01f) {
                            // 还原
                            mMatrix.reset();
                            fitCenter();
                        } else {
                            // 双击放大到 2 倍
                            float target = Math.min(baseScale * 2f, baseScale * maxScale);
                            float factor = target / currentScale;
                            mMatrix.postScale(factor, factor, e.getX(), e.getY());
                            currentScale = target;
                            checkBounds();
                            setImageMatrix(mMatrix);
                        }
                        return true;
                    }
                });
        setOnTouchListener(this);
    }

    public void setMaxScale(float times) {
        this.maxScale = times;
    }

    /** 重置到初始适应屏幕状态 */
    public void reset() {
        currentScale = 1f;
        post(this::fitCenter);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        fitCenter();
    }

    @Override
    public void setImageBitmap(Bitmap bm) {
        super.setImageBitmap(bm);
        post(this::fitCenter);
    }

    @Override
    public void setImageDrawable(@Nullable Drawable drawable) {
        super.setImageDrawable(drawable);
        if (drawable != null) post(this::fitCenter);
    }

    /** 让图片按 fitCenter 显示并居中 */
    private void fitCenter() {
        Drawable d = getDrawable();
        if (d == null) return;
        int dw = d.getIntrinsicWidth();
        int dh = d.getIntrinsicHeight();
        if (dw <= 0 || dh <= 0) return;
        int vw = getWidth();
        int vh = getHeight();
        if (vw <= 0 || vh <= 0) return;

        float scale = Math.min((float) vw / dw, (float) vh / dh);
        baseScale = scale;
        currentScale = scale;
        mMatrix.reset();
        mMatrix.postScale(scale, scale);
        float dx = (vw - dw * scale) / 2f;
        float dy = (vh - dh * scale) / 2f;
        mMatrix.postTranslate(dx, dy);
        setImageMatrix(mMatrix);
    }

    @Override
    public boolean onTouch(View v, MotionEvent event) {
        if (event.getPointerCount() >= 2) isMultiTouch = true;
        boolean isZoomed = currentScale > baseScale + 0.01f;

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastPoint.set(event.getX(), event.getY());
                ViewParent parent = getParent();
                if (parent != null) {
                    // 放大状态下阻止 ViewPager 拦截；未放大状态允许其处理左右滑动
                    parent.requestDisallowInterceptTouchEvent(isZoomed);
                }
                break;

            case MotionEvent.ACTION_POINTER_DOWN:
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                break;

            case MotionEvent.ACTION_MOVE:
                if (event.getPointerCount() == 1 && !isMultiTouch && isZoomed) {
                    float dx = event.getX() - lastPoint.x;
                    float dy = event.getY() - lastPoint.y;
                    mMatrix.postTranslate(dx, dy);
                    checkBounds();
                    setImageMatrix(mMatrix);
                    lastPoint.set(event.getX(), event.getY());
                }
                break;

            case MotionEvent.ACTION_POINTER_UP:
                // 从双指变单指时，用剩余手指位置重置 lastPoint，避免跳变
                if (event.getPointerCount() - 1 == 1) {
                    int upIndex = event.getActionIndex();
                    for (int i = 0; i < event.getPointerCount(); i++) {
                        if (i != upIndex) {
                            lastPoint.set(event.getX(i), event.getY(i));
                            break;
                        }
                    }
                }
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                isMultiTouch = false;
                break;
        }

        mScaleDetector.onTouchEvent(event);
        mGestureDetector.onTouchEvent(event);
        return true;
    }

    @Override
    public boolean onScale(ScaleGestureDetector detector) {
        float factor = detector.getScaleFactor();
        float targetScale = currentScale * factor;
        if (targetScale < baseScale) targetScale = baseScale;
        if (targetScale > baseScale * maxScale) targetScale = baseScale * maxScale;
        factor = targetScale / currentScale;

        mMatrix.postScale(factor, factor, detector.getFocusX(), detector.getFocusY());
        currentScale = targetScale;
        checkBounds();
        setImageMatrix(mMatrix);
        return true;
    }

    @Override
    public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
        return true;
    }

    @Override
    public void onScaleEnd(@NonNull ScaleGestureDetector detector) {
    }

    /** 图片边界约束：图片小于容器时自动居中，大于容器时防止拖出可视区域 */
    private void checkBounds() {
        Drawable d = getDrawable();
        if (d == null) return;
        mMatrix.getValues(mValues);
        float transX = mValues[Matrix.MTRANS_X];
        float transY = mValues[Matrix.MTRANS_Y];
        float scale = mValues[Matrix.MSCALE_X];

        float dw = d.getIntrinsicWidth() * scale;
        float dh = d.getIntrinsicHeight() * scale;
        float vw = getWidth();
        float vh = getHeight();

        float dx = 0, dy = 0;

        if (dw > vw) {
            if (transX > 0) dx = -transX;
            else if (transX + dw < vw) dx = vw - transX - dw;
        } else {
            dx = (vw - dw) / 2f - transX;
        }

        if (dh > vh) {
            if (transY > 0) dy = -transY;
            else if (transY + dh < vh) dy = vh - transY - dh;
        } else {
            dy = (vh - dh) / 2f - transY;
        }

        if (dx != 0 || dy != 0) mMatrix.postTranslate(dx, dy);
    }
}