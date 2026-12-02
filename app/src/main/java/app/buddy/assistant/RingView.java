package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Luminous multi-tone sky/azure/indigo orbital arcs swirling around Kiki while working; calm (fainter, slower)
 * while the agent works only in the background and the phone is free.
 */
final class RingView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float dp;
    private boolean spinning, calm;
    private long start;

    RingView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    void setSpinning(boolean on) {
        if (spinning == on) return;
        spinning = on;
        start = System.currentTimeMillis();
        setVisibility(on ? VISIBLE : GONE);
        if (on) postInvalidateOnAnimation();
    }

    void setCalm(boolean on) {
        if (calm == on) return;
        calm = on;
        start = System.currentTimeMillis();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!spinning) return;
        float t = (System.currentTimeMillis() - start) / 1000f * (calm ? 0.45f : 1f);
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float[] speed = {270f, -195f, 340f};
        float[] len = {104f, 76f, 58f};
        int[] tones = {
                Ui.ACCENT,
                Theme.blend(0xFF38BDF8, Ui.ACCENT, 0.5f),
                Theme.blend(0xFF818CF8, Ui.ACCENT, 0.45f),
        };
        int[] alpha = {245, 190, 145};
        for (int i = 0; i < 3; i++) {
            float r = Math.min(cx, cy) - (2.2f + i * 2.9f) * dp;
            box.set(cx - r, cy - r, cx + r, cy + r);
            paint.setStrokeWidth((3.5f - i * 0.65f) * dp);
            paint.setColor(Theme.withAlpha(tones[i], calm ? alpha[i] * 2 / 5 : alpha[i]));
            float a = (t * speed[i] + i * 120f) % 360f;
            float l = len[i] + 24f * (float) Math.sin(t * 2.7f + i);
            c.drawArc(box, a, l, false, paint);
        }
        postInvalidateOnAnimation();
    }
}
