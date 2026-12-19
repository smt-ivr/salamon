package uk.smti.salamon;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * The voice-note wave of the website (v2): fixed bars made from the message id (same shape as on the site),
 * played part coloured. Bars run like the site (right to left in Hebrew). Max = 1000.
 */
public class WaveView extends View {
    public interface OnSeek { void seek(int permille); }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private int[] bars = new int[0];
    private int progress, base, done;
    private OnSeek onSeek;

    public WaveView(Context ctx, String id, int count, int baseColor, int doneColor) {
        super(ctx);
        bars = bars(id, count);
        base = baseColor;
        done = doneColor;
        setContentDescription("מיקום בהודעה");
    }

    /** bars() of v2/feed.js, so each message has the same wave as on the website. */
    static int[] bars(String id, int n) {
        long seed = 0;
        for (int i = 0; i < id.length(); ) {
            int cp = id.codePointAt(i);
            seed = (seed * 131 + (cp > 0xFFFF ? Character.highSurrogate(cp) : cp)) & 0xFFFFFFFFL;
            i += Character.charCount(cp);
        }
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            seed = (seed * 1103515245L + 12345) & 0xFFFFFFFFL;
            double r = (seed >>> 16) / 65535.0;
            double env = Math.sin((i / (double) (n - 1)) * Math.PI) * 0.55 + 0.45;
            out[i] = Math.max(12, (int) Math.round((0.18 + r * 0.82) * env * 100));
        }
        return out;
    }

    public void setColors(int baseColor, int doneColor) { base = baseColor; done = doneColor; invalidate(); }
    public void setOnSeek(OnSeek s) { onSeek = s; }
    public int getProgress() { return progress; }

    public void setProgress(int p) {
        p = Math.max(0, Math.min(1000, p));
        if (p != progress) { progress = p; invalidate(); }
    }

    @Override
    protected void onDraw(Canvas c) {
        int n = bars.length;
        if (n == 0) return;
        float w = getWidth(), h = getHeight();
        float gap = getResources().getDisplayMetrics().density * 2;
        float bw = Math.min(getResources().getDisplayMetrics().density * 3, Math.max(1, (w - gap * (n - 1)) / n));
        float total = bw * n + gap * (n - 1);
        float start = (w - total) / 2;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int played = Math.round(progress / 1000f * n);
        float rad = bw / 2;
        for (int i = 0; i < n; i++) {
            float bh = Math.max(rad * 2, h * bars[i] / 100f);
            float x = rtl ? start + total - (i + 1) * bw - i * gap : start + i * (bw + gap);
            r.set(x, (h - bh) / 2, x + bw, (h + bh) / 2);
            paint.setColor(i < played ? done : base);
            c.drawRoundRect(r, rad, rad, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (onSeek == null) return false;
        if (e.getAction() == MotionEvent.ACTION_DOWN || e.getAction() == MotionEvent.ACTION_MOVE || e.getAction() == MotionEvent.ACTION_UP) {
            getParent().requestDisallowInterceptTouchEvent(e.getAction() != MotionEvent.ACTION_UP);
            float f = Math.max(0, Math.min(1, e.getX() / Math.max(1, getWidth())));
            if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) f = 1 - f;
            if (e.getAction() == MotionEvent.ACTION_UP) onSeek.seek((int) (f * 1000));
            else setProgress((int) (f * 1000));
        }
        return true;
    }
}
