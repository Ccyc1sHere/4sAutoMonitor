package com.neusoft.activitynotice;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** 我的成就环状图：报名中 / 待开始 / 进行中 / 待完结 / 已完结 */
public class DonutChartView extends View {
    private static final int[] START = {0xFF354EF5, 0xFFF6C131, 0xFF1AD3AB, 0xFFF79A41, 0xFFFA6D51};
    private static final int[] END = {0xFF81A6FF, 0xFFFFE7A9, 0xFFA3F6E4, 0xFFFFD76B, 0xFFFFD1C8};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ring = new RectF();
    private final int[] values = new int[5];
    private float progress = 1f;
    private ValueAnimator animator;

    public DonutChartView(Context context) {
        super(context);
        init();
    }

    public DonutChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public DonutChartView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.BUTT);
    }

    public void setData(int signUp, int toBeStarted, int onGoing, int toBeCompleted, int completed) {
        values[0] = Math.max(0, signUp);
        values[1] = Math.max(0, toBeStarted);
        values[2] = Math.max(0, onGoing);
        values[3] = Math.max(0, toBeCompleted);
        values[4] = Math.max(0, completed);
        if (animator != null) animator.cancel();
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(700);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float size = Math.min(w, h);
        float cx = w / 2f;
        float cy = h / 2f;
        float outer = size * 0.46f;
        float inner = size * 0.31f;
        float stroke = Math.max(2f, outer - inner);
        paint.setStrokeWidth(stroke);
        float inset = stroke / 2f + 2f;
        ring.set(cx - outer + inset / 2f, cy - outer + inset / 2f,
                cx + outer - inset / 2f, cy + outer - inset / 2f);

        int total = 0;
        for (int v : values) total += v;
        if (total <= 0) {
            paint.setShader(null);
            paint.setColor(0xFFE9EDF5);
            canvas.drawArc(ring, -90f, 360f * progress, false, paint);
            return;
        }
        float start = -90f;
        float gap = 2.2f;
        for (int i = 0; i < 5; i++) {
            if (values[i] <= 0) continue;
            float sweep = 360f * values[i] / total * progress;
            float drawSweep = Math.max(0f, sweep - gap);
            paint.setShader(new LinearGradient(ring.left, ring.top, ring.right, ring.bottom,
                    START[i], END[i], Shader.TileMode.CLAMP));
            canvas.drawArc(ring, start + gap / 2f, drawSweep, false, paint);
            start += sweep;
        }
    }
}
