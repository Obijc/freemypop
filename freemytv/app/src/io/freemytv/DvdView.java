package io.freemytv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.Choreographer;
import android.view.View;

/**
 * The screensaver of the DVD players: the "DVD VIDEO" logo drifts across a black screen, bounces off the four edges
 * and changes color at every bounce. Everything else is black, so an OLED panel only lights the logo's pixels, and the
 * moving logo shows at a glance that the TV is on (in standby, the screen is off).
 *
 * The logo is drawn once as a white mask, then tinted at draw time: one bitmap draw per frame.
 */
final class DvdView extends View implements Choreographer.FrameCallback {
    /** Speed in pixels per second of a 1920-wide screen (scaled to the real width). */
    private static final float SPEED = 150f;
    private static final int[] COLORS = {
        0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759, 0xFF00C7BE, 0xFF0A84FF, 0xFF5E5CE6, 0xFFBF5AF2, 0xFFFF2D55,
        0xFFFFFFFF,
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
        logo = drawLogo(Math.round(w * 0.17f));
        float speed = SPEED * w / 1920f;
        // Start somewhere random, heading diagonally, so it doesn't always take the same path
        x = (float) Math.random() * (w - logo.getWidth());
        y = (float) Math.random() * (h - logo.getHeight());
        vx = (Math.random() < 0.5 ? -1 : 1) * speed;
        vy = (Math.random() < 0.5 ? -1 : 1) * speed * 0.8f;
    }

    @Override public void doFrame(long frameTimeNanos) {
        if (!running) return;
        if (lastFrame != 0 && logo != null) step(Math.min(0.1f, (frameTimeNanos - lastFrame) / 1e9f));
        lastFrame = frameTimeNanos;
        invalidate();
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

    /** The logo as a white mask, w pixels wide: "DVD" in heavy slanted letters over a flat disc reading "VIDEO". */
    private static Bitmap drawLogo(int w) {
        int h = Math.round(w * 0.56f);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC));
        p.setFakeBoldText(true);
        p.setTextSkewX(-0.22f);
        p.setTextAlign(Paint.Align.CENTER);

        // "DVD", as wide as the logo
        p.setTextSize(h);
        float textW = p.measureText("DVD");
        p.setTextSize(h * (w * 0.96f) / textW);
        p.setTextScaleX(1f);
        Paint.FontMetrics fm = p.getFontMetrics();
        float dvdH = h * 0.62f;
        // fit the capital height in the top 62%
        float capH = -fm.ascent * 0.72f;
        if (capH > dvdH) p.setTextSize(p.getTextSize() * dvdH / capH);
        c.drawText("DVD", w / 2f, dvdH, p);

        // The disc, with "VIDEO" cut out of it
        RectF disc = new RectF(w * 0.08f, h * 0.70f, w * 0.92f, h * 0.98f);
        Paint d = new Paint(Paint.ANTI_ALIAS_FLAG);
        d.setColor(0xFFFFFFFF);
        c.drawOval(disc, d);
        Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
        cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        cut.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        cut.setTextAlign(Paint.Align.CENTER);
        cut.setTextSize(disc.height() * 0.62f);
        cut.setLetterSpacing(0.25f);
        Paint.FontMetrics cm = cut.getFontMetrics();
        c.drawText("VIDEO", disc.centerX(), disc.centerY() - (cm.ascent + cm.descent) / 2f, cut);
        return b;
    }
}
