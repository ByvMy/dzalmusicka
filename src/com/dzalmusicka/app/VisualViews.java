package com.dzalmusicka.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.view.View;

import java.util.Random;

/** Cakram vinyl berputar halus dengan hati di tengah; berdenyut lembut saat musik jalan. */
class DiscView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float angle = 0f;
    private long lastFrame = 0;
    private boolean spinning = false;
    private int accent = 0xFFF48FB1;
    private int accentDeep = 0xFFEC407A;

    DiscView(Context c) { super(c); }

    void setColors(int accent, int accentDeep) {
        this.accent = accent;
        this.accentDeep = accentDeep;
        invalidate();
    }

    void setSpinning(boolean s) {
        spinning = s;
        lastFrame = 0;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) / 2f - 6f;
        long now = System.currentTimeMillis();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1000f);
        lastFrame = now;
        if (spinning) angle = (angle + dt * 24f) % 360f; // pelan & kalem

        // bayangan lembut
        paint.setShader(null);
        paint.setColor(0x66000000);
        canvas.drawCircle(cx, cy + r * 0.04f, r, paint);
        // badan cakram dengan gradien sapuan
        paint.setShader(new SweepGradient(cx, cy,
                new int[]{0xFF1B1029, 0xFF3A2148, 0xFF140B24, 0xFF43254F, 0xFF1B1029},
                null));
        canvas.drawCircle(cx, cy, r, paint);
        paint.setShader(null);
        // alur-alur cakram
        paint.setStyle(Paint.Style.STROKE);
        for (int i = 1; i <= 5; i++) {
            paint.setColor(0x22FFFFFF);
            paint.setStrokeWidth(1.4f);
            canvas.drawCircle(cx, cy, r * (0.55f + i * 0.085f), paint);
        }
        paint.setStyle(Paint.Style.FILL);
        // label tengah gradien aksen, ikut berputar
        canvas.save();
        canvas.rotate(angle, cx, cy);
        paint.setShader(new SweepGradient(cx, cy,
                new int[]{accent, accentDeep, accent}, null));
        canvas.drawCircle(cx, cy, r * 0.46f, paint);
        paint.setShader(null);
        // titik penanda putaran
        paint.setColor(0xCCFFFFFF);
        canvas.drawCircle(cx, cy - r * 0.34f, r * 0.045f, paint);
        canvas.restore();
        // hati di tengah, berdenyut saat berputar
        float pulse = spinning
                ? 1f + 0.07f * (float) Math.sin(now / 280.0) : 1f;
        paint.setColor(0xFFFFFFFF);
        paint.setAlpha(235);
        HeartsView.drawHeartPath(canvas, paint, cx, cy, r * 0.20f * pulse);
        // lubang tengah
        paint.setColor(0xFF140B24);
        paint.setAlpha(255);
        canvas.drawCircle(cx, cy, r * 0.035f, paint);
        if (spinning) postInvalidateOnAnimation();
    }
}

/** Bar visualizer dekoratif (tanpa mikrofon): menari halus mengikuti irama pura-pura. */
class BarsView extends View {
    private static final int BARS = 28;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] level = new float[BARS];
    private final float[] target = new float[BARS];
    private final Random random = new Random(3);
    private boolean dancing = false;
    private int color = 0xFFF48FB1;
    private long lastRetarget = 0;

    BarsView(Context c) { super(c); }

    void setColor(int c) { color = c; invalidate(); }

    void setDancing(boolean d) {
        dancing = d;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        long now = System.currentTimeMillis();
        if (dancing && now - lastRetarget > 140) {
            lastRetarget = now;
            for (int i = 0; i < BARS; i++) {
                double centerBias = 1.0 - Math.abs(i - BARS / 2.0) / (BARS / 2.0) * 0.55;
                target[i] = (float) ((0.18 + random.nextFloat() * 0.82) * centerBias);
            }
        }
        float bw = w / (float) BARS;
        paint.setColor(color);
        for (int i = 0; i < BARS; i++) {
            float goal = dancing ? target[i] : 0.10f;
            level[i] += (goal - level[i]) * 0.22f;
            float bh = Math.max(4f, level[i] * h);
            float left = i * bw + bw * 0.22f;
            float right = (i + 1) * bw - bw * 0.22f;
            paint.setAlpha(150 + (int) (level[i] * 105));
            canvas.drawRoundRect(new RectF(left, h - bh, right, h),
                    bw * 0.3f, bw * 0.3f, paint);
        }
        if (dancing) postInvalidateOnAnimation();
        else {
            // selesaikan transisi ke diam
            boolean moving = false;
            for (float v : level) if (Math.abs(v - 0.10f) > 0.01f) moving = true;
            if (moving) postInvalidateOnAnimation();
        }
    }
}

/** Ledakan hati kecil saat ketuk dua kali di layar Sedang Diputar. */
class BurstView extends View {
    private static final int MAX = 26;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random random = new Random();
    private final float[] x = new float[MAX], y = new float[MAX];
    private final float[] vx = new float[MAX], vy = new float[MAX];
    private final float[] size = new float[MAX];
    private long startAt = 0;
    private int color = 0xFFF48FB1;

    BurstView(Context c) {
        super(c);
        setClickable(false);
        setFocusable(false);
        paint.setStyle(Paint.Style.FILL);
    }

    void setColor(int c) { color = c; }

    void burst(float cx, float cy) {
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < MAX; i++) {
            double a = random.nextDouble() * Math.PI * 2;
            float sp = (60f + random.nextFloat() * 190f) * density;
            x[i] = cx; y[i] = cy;
            vx[i] = (float) Math.cos(a) * sp;
            vy[i] = (float) Math.sin(a) * sp - 90f * density;
            size[i] = (7f + random.nextFloat() * 13f) * density;
        }
        startAt = System.currentTimeMillis();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (startAt == 0) return;
        float t = (System.currentTimeMillis() - startAt) / 1000f;
        if (t > 1.15f) { startAt = 0; return; }
        float density = getResources().getDisplayMetrics().density;
        int alpha = (int) (255 * (1f - t / 1.15f));
        paint.setColor(color);
        paint.setAlpha(alpha);
        for (int i = 0; i < MAX; i++) {
            float px = x[i] + vx[i] * t;
            float py = y[i] + vy[i] * t + 130f * density * t * t;
            HeartsView.drawHeartPath(canvas, paint, px, py, size[i] * (1f - t * 0.25f));
        }
        postInvalidateOnAnimation();
    }
}
