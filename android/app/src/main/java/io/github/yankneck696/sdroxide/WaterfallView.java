package io.github.yankneck696.sdroxide;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import java.util.Arrays;
import java.util.Locale;

/** Spectrum over waterfall. Tap a signal to tune to it. */
@SuppressLint("ViewConstructor")
final class WaterfallView extends View {
    interface OnTap {
        void tune(double hz);
    }

    private static final int ROWS = 256;
    private static final int N = Spectrum.SIZE;
    private static final int RANGE_DB = 55;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Bitmap falls = Bitmap.createBitmap(N, ROWS, Bitmap.Config.ARGB_8888);
    private final int[] row = new int[N];
    private final int[] colors = new int[256];
    private final float[] db = new float[N];
    private final Rect from = new Rect();
    private final RectF to = new RectF();
    private final Path trace = new Path();
    private final float dp;
    private final OnTap tap;
    private int top;
    private int rate;
    private double center;
    private double dial;
    private String mode = "";
    private float floor = Float.NaN;
    private String message = "";

    WaterfallView(Context c, OnTap tap) {
        super(c);
        this.tap = tap;
        dp = getResources().getDisplayMetrics().density;
        setClickable(true);
        setContentDescription("Waterfall");
        int[] stops = {0xff000010, 0xff06205c, 0xff0a7a9c, 0xff46d06c, 0xfff6e04a, 0xffff5a1e};
        for (int i = 0; i < 256; i++) {
            float x = i / 255f * (stops.length - 1);
            int k = Math.min((int) x, stops.length - 2);
            float f = x - k;
            colors[i] = Color.rgb(
                    Math.round(Color.red(stops[k]) * (1 - f) + Color.red(stops[k + 1]) * f),
                    Math.round(Color.green(stops[k]) * (1 - f) + Color.green(stops[k + 1]) * f),
                    Math.round(Color.blue(stops[k]) * (1 - f) + Color.blue(stops[k + 1]) * f));
        }
        falls.eraseColor(colors[0]);
    }

    void say(String words) {
        if (words.equals(message)) return;
        message = words;
        invalidate();
    }

    void place(double centerHz, double dialHz, String newMode) {
        if (centerHz == center && dialHz == dial && newMode.equals(mode)) return;
        // Old rows belong to other frequencies.
        if (centerHz != center) falls.eraseColor(colors[0]);
        center = centerHz;
        dial = dialHz;
        mode = newMode;
        invalidate();
    }

    void add(double[] line, int newRate) {
        if (newRate != rate) {
            rate = newRate;
            falls.eraseColor(colors[0]);
        }
        for (int i = 0; i < N; i++) db[i] = (float) (10 * Math.log10(line[i] + 1e-20));
        float[] sorted = db.clone();
        Arrays.sort(sorted);
        float quiet = sorted[N / 4] - 5;
        floor = Float.isNaN(floor) || Math.abs(quiet - floor) > 25 ? quiet : floor + (quiet - floor) * 0.05f;
        for (int i = 0; i < N; i++)
            row[i] = colors[Math.max(0, Math.min(255, (int) ((db[i] - floor) / RANGE_DB * 255)))];
        top = (top + ROWS - 1) % ROWS;
        falls.setPixels(row, 0, N, 0, top, N, 1);
        invalidate();
    }

    private float x(double hz) {
        return (float) (((hz - center) / rate + 0.5) * getWidth());
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        c.drawColor(Color.BLACK);
        paint.setTextSize(13 * dp);
        if (!message.isEmpty() || rate == 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(0x9e, 0x9e, 0x9e));
            paint.setTextAlign(Paint.Align.CENTER);
            c.drawText(message, w / 2f, h / 2f, paint);
            return;
        }
        float split = h * 0.36f;
        // The rows run from the newest at `top` round to the oldest just above it.
        float each = (h - split) / ROWS;
        paint.setColor(Color.WHITE);
        from.set(0, top, N, ROWS);
        to.set(0, split, w, split + (ROWS - top) * each);
        c.drawBitmap(falls, from, to, paint);
        if (top > 0) {
            from.set(0, 0, N, top);
            to.set(0, split + (ROWS - top) * each, w, h);
            c.drawBitmap(falls, from, to, paint);
        }
        int[] band = Spectrum.passband(mode);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(60, 0x26, 0xc6, 0xda));
        c.drawRect(x(dial + band[0]), 0, x(dial + band[1]), h, paint);

        trace.rewind();
        for (int i = 0; i < N; i++) {
            float px = (i + 0.5f) * w / N;
            float py = split * (1 - Math.max(0, Math.min(1, (db[i] - floor) / RANGE_DB)));
            if (i == 0) trace.moveTo(px, py);
            else trace.lineTo(px, py);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f * dp);
        paint.setColor(Color.rgb(0x80, 0xde, 0xea));
        c.drawPath(trace, paint);
        paint.setColor(Color.rgb(0xff, 0x52, 0x52));
        c.drawLine(x(dial), 0, x(dial), h, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(0xbd, 0xbd, 0xbd));
        float y = split - 4 * dp;
        paint.setTextAlign(Paint.Align.LEFT);
        c.drawText(mhz(center - rate / 2.0), 4 * dp, y, paint);
        paint.setTextAlign(Paint.Align.RIGHT);
        c.drawText(mhz(center + rate / 2.0), w - 4 * dp, y, paint);
    }

    private static String mhz(double hz) {
        return String.format(Locale.US, "%.3f", hz / 1e6);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP && rate > 0 && message.isEmpty()
                && e.getEventTime() - e.getDownTime() < 400) {
            performClick();
            tap.tune(center + (e.getX() / getWidth() - 0.5) * rate);
        }
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
