package com.dzalmusicka.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.Random;

/** Lapisan hati kecil melayang perlahan, murni dekorasi dan tidak menangkap sentuhan. */
public class HeartsView extends View {
    private static final int MAX = 44;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random random = new Random(7);
    private final float[] x = new float[MAX];
    private final float[] y = new float[MAX];
    private final float[] size = new float[MAX];
    private final float[] speed = new float[MAX];
    private final float[] sway = new float[MAX];
    private final int[] alpha = new int[MAX];
    private boolean seeded = false;
    private long lastFrame = 0;
    private int activeCount = 26;
    private int heartColor = 0xFFF48FB1;

    public HeartsView(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        paint.setStyle(Paint.Style.FILL);
    }

    /** level: 0 mati, 1 sedikit, 2 sedang, 3 banyak */
    public void setDensityLevel(int level) {
        activeCount = level <= 0 ? 0 : level == 1 ? 12 : level == 2 ? 26 : MAX;
        setVisibility(activeCount == 0 ? GONE : VISIBLE);
        invalidate();
    }

    public void setHeartColor(int color) {
        heartColor = color;
        invalidate();
    }

    private void seed(int w, int h) {
        for (int i = 0; i < MAX; i++) {
            x[i] = random.nextFloat() * w;
            y[i] = random.nextFloat() * h;
            size[i] = 7f + random.nextFloat() * 17f;
            speed[i] = 14f + random.nextFloat() * 30f; // px per detik, pelan & kalem
            sway[i] = random.nextFloat() * 6.28f;
            alpha[i] = 36 + random.nextInt(90);
        }
        seeded = true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0 || activeCount == 0) return;
        if (!seeded) seed(w, h);
        long now = System.currentTimeMillis();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1000f);
        lastFrame = now;
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < activeCount; i++) {
            y[i] -= speed[i] * density * dt;
            sway[i] += dt * 0.9f;
            if (y[i] < -40) {
                y[i] = h + 40;
                x[i] = random.nextFloat() * w;
            }
            float cx = x[i] + (float) Math.sin(sway[i]) * 14f * density;
            paint.setColor(heartColor);
            paint.setAlpha(alpha[i]);
            drawHeart(canvas, cx, y[i], size[i] * density);
        }
        postInvalidateOnAnimation();
    }

    static void drawHeartPath(Canvas canvas, Paint paint, float cx, float cy, float s) {
        Path p = new Path();
        p.moveTo(cx, cy + s * 0.9f);
        p.cubicTo(cx - s * 1.5f, cy - s * 0.1f, cx - s * 0.8f, cy - s * 1.15f, cx, cy - s * 0.35f);
        p.cubicTo(cx + s * 0.8f, cy - s * 1.15f, cx + s * 1.5f, cy - s * 0.1f, cx, cy + s * 0.9f);
        p.close();
        canvas.drawPath(p, paint);
    }

    private void drawHeart(Canvas canvas, float cx, float cy, float s) {
        drawHeartPath(canvas, paint, cx, cy, s);
    }
}
