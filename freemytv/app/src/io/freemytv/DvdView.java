package io.freemytv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.view.Choreographer;
import android.view.View;

/**
 * The screensaver of the DVD players: the DVD logo drifts across a black screen, bounces off the four edges
 * and changes color at every bounce. Everything else is black, so an OLED panel only lights the logo's pixels, and the
 * moving logo shows at a glance that the TV is on (in standby, the screen is off).
 *
 * The logo is drawn once as a white mask, then tinted at draw time: one bitmap draw per frame.
 */
final class DvdView extends View implements Choreographer.FrameCallback {
    /** Speed in pixels per second of a 1920-wide screen (scaled to the real width). */
    private static final float SPEED = 150f;
    /** About 30 frames a second: smooth enough for a slow drift, half the work of 60. */
    private static final long FRAME_NS = 30_000_000L;
    private static final int[] COLORS = {
        0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759, 0xFF00C7BE, 0xFF0A84FF, 0xFF5E5CE6, 0xFFBF5AF2, 0xFFFF2D55,
    };

    private final Paint tint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private Bitmap logo;
    private float x, y, vx, vy;
    private int color;
    private long lastFrame;
    private boolean running;

    DvdView(Context c) {
        super(c);
        setBackgroundColor(0xFF000000);
        color = (int) (Math.random() * COLORS.length);
        tint.setColorFilter(new PorterDuffColorFilter(COLORS[color], PorterDuff.Mode.SRC_IN));
    }

    void start() {
        if (running) return;
        running = true;
        lastFrame = 0;
        Choreographer.getInstance().postFrameCallback(this);
    }

    void stop() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        if (w <= 0 || h <= 0) return;
        if (logo != null) logo.recycle();
        logo = drawLogo(Math.round(w * 0.2f));
        float speed = SPEED * w / 1920f;
        // Start somewhere random, heading diagonally, so it doesn't always take the same path
        x = (float) Math.random() * (w - logo.getWidth());
        y = (float) Math.random() * (h - logo.getHeight());
        vx = (Math.random() < 0.5 ? -1 : 1) * speed;
        vy = (Math.random() < 0.5 ? -1 : 1) * speed * 0.8f;
    }

    @Override public void doFrame(long frameTimeNanos) {
        if (!running) return;
        if (lastFrame == 0) {
            lastFrame = frameTimeNanos;
        } else if (frameTimeNanos - lastFrame >= FRAME_NS && logo != null) {
            step(Math.min(0.1f, (frameTimeNanos - lastFrame) / 1e9f));
            lastFrame = frameTimeNanos;
            invalidate();
        }
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void step(float dt) {
        float maxX = getWidth() - logo.getWidth(), maxY = getHeight() - logo.getHeight();
        x += vx * dt;
        y += vy * dt;
        boolean bounced = false;
        if (x <= 0) { x = 0; vx = Math.abs(vx); bounced = true; }
        else if (x >= maxX) { x = maxX; vx = -Math.abs(vx); bounced = true; }
        if (y <= 0) { y = 0; vy = Math.abs(vy); bounced = true; }
        else if (y >= maxY) { y = maxY; vy = -Math.abs(vy); bounced = true; }
        if (bounced) {
            color = (color + 1 + (int) (Math.random() * (COLORS.length - 1))) % COLORS.length;
            tint.setColorFilter(new PorterDuffColorFilter(COLORS[color], PorterDuff.Mode.SRC_IN));
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        if (logo != null) canvas.drawBitmap(logo, Math.round(x), Math.round(y), tint);
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    /**
     * The logo as a white mask, w pixels wide, as on the DVD players: "DVD" in heavy letters leaning forward, over a
     * flat disc with its hole. Drawn with paths (no font, no image file), on a 480 x 190 grid, then scaled.
     */
    private static Bitmap drawLogo(int w) {
        final float gw = 480f, gh = 190f, s = w / gw;
        Bitmap b = Bitmap.createBitmap(w, Math.round(gh * s), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(s, s);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);

        // The letters, drawn upright on a 0..120 height, then slanted: the tops lean right
        c.save();
        c.translate(22, 6);
        c.skew(-0.24f, 0);
        c.translate(30, 0);
        c.drawPath(letterD(0), p);
        Path v = new Path();
        v.moveTo(128, 0);
        v.lineTo(178, 0);
        v.lineTo(207, 74);
        v.lineTo(254, 0);
        v.lineTo(304, 0);
        v.lineTo(222, 120);
        v.lineTo(196, 120);
        v.close();
        c.drawPath(v, p);
        c.drawPath(letterD(282), p);
        c.restore();

        // The disc: a flat ellipse under the letters, with the hole cut out
        RectF disc = new RectF(18, 140, 462, 186);
        c.drawOval(disc, p);
        Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
        cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        c.drawOval(new RectF(203, 157, 277, 170), cut);
        return b;
    }

    /** A heavy "D", 150 wide and 120 tall, starting at x, with its counter cut out. */
    private static Path letterD(float x) {
        Path d = new Path();
        d.setFillType(Path.FillType.EVEN_ODD);
        d.moveTo(x, 0);
        d.lineTo(x + 78, 0);
        d.cubicTo(x + 150, 0, x + 150, 120, x + 78, 120);
        d.lineTo(x, 120);
        d.close();
        d.moveTo(x + 42, 28);
        d.lineTo(x + 76, 28);
        d.cubicTo(x + 106, 28, x + 106, 92, x + 76, 92);
        d.lineTo(x + 42, 92);
        d.close();
        return d;
    }
}