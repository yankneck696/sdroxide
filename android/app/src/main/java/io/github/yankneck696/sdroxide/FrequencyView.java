package io.github.yankneck696.sdroxide;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import java.util.Locale;

/** The dial. Slide a digit up or down to turn it; tap to type a frequency. */
@SuppressLint("ViewConstructor")
final class FrequencyView extends View {
    interface OnTune {
        void turn(long byHz);

        void type();
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final OnTune tune;
    private final int slop;
    /** Eleven from 10 GHz up. */
    private int digits = 10;
    private long hz;
    private boolean live;
    private float downY;
    private float lastY;
    private boolean slid;
    private long weight;

    FrequencyView(Context c, OnTune tune) {
        super(c);
        this.tune = tune;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        paint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        paint.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
    }

    void show(double newHz, boolean isLive) {
        long h = Math.round(newHz);
        if (h == hz && isLive == live) return;
        hz = h;
        live = isLive;
        digits = hz >= 10_000_000_000L ? 11 : 10;
        setContentDescription(String.format(Locale.US, "Frequency %.5f megahertz", hz / 1e6));
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        float d = getResources().getDisplayMetrics().density;
        setMeasuredDimension(width, (int) Math.min(width / 7.2f, 84 * d));
    }

    /** The digits and three half-width dots. */
    private float cell() {
        return Math.min(getWidth() / (digits + 1.5f), getHeight() * 0.62f);
    }

    private float left() {
        return (getWidth() - cell() * (digits + 1.5f)) / 2;
    }

    /** Middle of the digit worth 10^power. */
    private float centerOf(int power) {
        int place = digits - 1 - power;
        int dots = (power < 9 ? 1 : 0) + (power < 6 ? 1 : 0) + (power < 3 ? 1 : 0);
        return left() + cell() * (place + 0.5f + dots * 0.5f);
    }

    @Override
    protected void onDraw(Canvas c) {
        float base = getHeight() * 0.76f;
        paint.setTextSize(cell() * 1.62f);
        boolean leading = true;
        long p = digits == 11 ? 10_000_000_000L : 1_000_000_000L;
        for (int power = digits - 1; power >= 0; power--, p /= 10) {
            int digit = (int) (hz / p % 10);
            if (digit != 0 || power <= 6) leading = false;
            paint.setColor(!live || leading ? Color.rgb(0x44, 0x44, 0x44)
                    : power < 3 ? Color.rgb(0xb8, 0x86, 0x0b) : Color.rgb(0xff, 0xd5, 0x4f));
            c.drawText(Integer.toString(digit), centerOf(power), base, paint);
            if (power == 9 || power == 6 || power == 3)
                c.drawText(".", centerOf(power) + cell() * 0.75f, base, paint);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!live) return super.onTouchEvent(e);
        float notch = getHeight() * 0.38f;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                downY = lastY = e.getY();
                slid = false;
                weight = 1;
                int best = 0;
                for (int p = 1; p < digits; p++)
                    if (Math.abs(centerOf(p) - e.getX()) < Math.abs(centerOf(best) - e.getX())) best = p;
                for (int i = 0; i < best; i++) weight *= 10;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(e.getY() - downY) > slop) slid = true;
                int notches = (int) ((lastY - e.getY()) / notch);
                if (notches != 0) {
                    lastY -= notches * notch;
                    tune.turn(notches * weight);
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!slid) performClick();
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        tune.type();
        return true;
    }
}
