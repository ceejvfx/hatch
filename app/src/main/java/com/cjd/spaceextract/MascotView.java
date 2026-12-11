package com.cjd.spaceextract;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.LinearInterpolator;

import java.util.ArrayList;
import java.util.List;

/**
 * The family mini mascot — the little anime host of the CJVFX
 * apps — drawn from her bundled portraits (base smile and proud),
 * animated with plain canvas transforms and ValueAnimators only.
 *
 * In Hatch by CJVFX she stands beside a big crate (the ZIP being
 * opened): while a job runs, the crate lid lifts with the real
 * extraction progress; while idle she taps the crate, and a small
 * ripple answers on its lid. Her legs kick gently, her whole body
 * bobs, and the DONE mood swaps to her proud portrait with a jump.
 *
 * Moods follow the extraction state:
 *   IDLE    gentle bob, crate taps, small leg kicks
 *   WORKING quicker bob, lid lifting with progress, files rising
 *   PAUSED  sits almost still, slow bob
 *   DONE    proud portrait, happy jump, lid wide open
 *   ERROR   dizzy wobble, sweat drop, lid nearly shut
 *
 * Animation only runs while the view is attached AND the host
 * activity is started; the activity reports its start/stop via
 * setHostRunning().
 */
public class MascotView extends View {

    public enum Mood { IDLE, WORKING, PAUSED, DONE, ERROR }

    private Mood mood = Mood.IDLE;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    private int colorSurface;
    private int colorAccent;
    private int colorInk;

    private Bitmap bmpBase;
    private Bitmap bmpProud;

    // Animated phases (0..1 loops), driven below.
    private float bobPhase = 0f;
    private float jumpPhase = 0f;
    private float wobblePhase = 0f;

    // Real extraction progress 0..1 for the crate lid. -1 means
    // "no live figure" (the mini job-bar mascot): the lid then
    // just flutters a little while WORKING.
    private float progress = -1f;

    private final List<ValueAnimator> animators = new ArrayList<>();
    private boolean attached;
    private boolean hostRunning = true;

    public MascotView(Context context) {
        super(context);
        init(context);
    }

    public MascotView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        colorSurface = themeColor(context, R.attr.appSurface, 0xFFFFFFFF);
        colorAccent = themeColor(context, R.attr.appAccent, 0xFF007AFF);
        colorInk = themeColor(context, R.attr.appInk, 0xFF1D1D1F);
        bmpBase = BitmapFactory.decodeResource(getResources(), R.drawable.mini_base);
        bmpProud = BitmapFactory.decodeResource(getResources(), R.drawable.mini_proud);
    }

    private static int themeColor(Context ctx, int attr, int fallback) {
        TypedValue tv = new TypedValue();
        if (ctx.getTheme().resolveAttribute(attr, tv, true)) {
            return tv.data;
        }
        return fallback;
    }

    /** Live extraction progress for the crate lid (0..1). */
    public void setProgress(float p) {
        float clamped = Math.max(0f, Math.min(1f, p));
        if (Math.abs(clamped - progress) < 0.001f) return;
        progress = clamped;
        invalidate();
    }

    // ------------------------------------------------------------------
    // Mood control
    // ------------------------------------------------------------------

    public void setMood(Mood newMood) {
        if (mood == newMood && !animators.isEmpty()) return;
        mood = newMood;
        stopAnimators();
        bobPhase = 0;
        jumpPhase = 0;
        wobblePhase = 0;

        // Host stopped (app in the background): record the mood but
        // start nothing — setHostRunning(true) restarts the loops.
        if (!attached || !hostRunning) {
            invalidate();
            return;
        }
        switch (mood) {
            case IDLE:
                startPhaseAnimator("bob", 2100);
                break;
            case WORKING:
                startPhaseAnimator("bob", 760);
                break;
            case PAUSED:
                startPhaseAnimator("bob", 3400);
                break;
            case DONE:
                startPhaseAnimator("jump", 820);
                startPhaseAnimator("bob", 1600);
                break;
            case ERROR:
                startPhaseAnimator("wobble", 340);
                break;
        }
        invalidate();
    }

    /** Called by the owning activity from onStart/onStop. When the
     *  host stops, every animator halts; when it starts again, the
     *  current mood's animation restarts. */
    public void setHostRunning(boolean running) {
        if (hostRunning == running) return;
        hostRunning = running;
        if (!attached) return;
        if (running) {
            setMood(mood);
        } else {
            stopAnimators();
        }
    }

    private void startPhaseAnimator(final String which, long durationMs) {
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(durationMs);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.setRepeatMode(ValueAnimator.RESTART);
        a.setInterpolator(new LinearInterpolator());
        a.addUpdateListener(anim -> {
            float v = (float) anim.getAnimatedValue();
            switch (which) {
                case "bob": bobPhase = v; break;
                case "jump": jumpPhase = v; break;
                case "wobble": wobblePhase = v; break;
            }
            invalidate();
        });
        a.start();
        animators.add(a);
    }

    private void stopAnimators() {
        for (ValueAnimator a : animators) a.cancel();
        animators.clear();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        if (hostRunning) setMood(mood);
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        stopAnimators();
        super.onDetachedFromWindow();
    }

    // ------------------------------------------------------------------
    // Drawing
    // ------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0 || bmpBase == null) return;

        float density = getResources().getDisplayMetrics().density;
        boolean scene = w >= 88f * density; // the mini job-bar view is too small for the crate

        // Vertical motion from the mood animations.
        float bob = 0;
        if (mood == Mood.IDLE || mood == Mood.WORKING || mood == Mood.PAUSED) {
            float amp = mood == Mood.WORKING ? h * 0.016f : h * 0.011f;
            bob = (float) Math.sin(bobPhase * Math.PI * 2) * amp;
        }
        float tap = 0; // idle crate-tap: a quick extra dip twice per bob loop
        if (mood == Mood.IDLE) {
            tap = (float) Math.pow(Math.max(0, Math.sin(bobPhase * Math.PI * 4)), 6) * h * 0.012f;
        }
        float jump = 0;
        if (mood == Mood.DONE) {
            jump = (float) Math.abs(Math.sin(jumpPhase * Math.PI)) * h * 0.07f;
        }
        float baseBottom = h * 0.96f + bob + tap - jump;

        canvas.save();
        if (mood == Mood.ERROR) {
            float angle = (float) Math.sin(wobblePhase * Math.PI * 2) * 3.5f;
            canvas.rotate(angle, w / 2f, baseBottom);
        }

        // Soft ground shadow.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x1A000000);
        canvas.drawOval(new RectF(w * 0.10f, h * 0.945f, w * 0.90f, h * 0.995f), paint);

        // Her portrait box: tall, feet on the baseline.
        float charH = h * 0.94f;
        float charW = charH * (bmpBase.getWidth() / (float) bmpBase.getHeight());
        float charCx = scene ? w * 0.63f : w * 0.5f;
        if (charW > w * 0.94f) {
            charW = w * 0.94f;
            charH = charW * (bmpBase.getHeight() / (float) bmpBase.getWidth());
        }
        RectF dst = new RectF(charCx - charW / 2f, baseBottom - charH,
                charCx + charW / 2f, baseBottom);

        if (scene) drawCrate(canvas, w, h, baseBottom);

        Bitmap bmp = mood == Mood.DONE ? bmpProud : bmpBase;
        if (bmp == null) bmp = bmpBase;
        drawFigure(canvas, bmp, dst);

        if (mood == Mood.ERROR) drawDizzy(canvas, dst);
        canvas.restore();
    }

    /** Draws her in two clipped slices so her legs can kick: the
     *  lower slice rotates a few degrees around the hip line while
     *  the upper slice, drawn second with a small overlap, hides
     *  the seam under her skirt. */
    private void drawFigure(Canvas canvas, Bitmap bmp, RectF dst) {
        float seam = 0.745f; // hip line, as a fraction of the portrait height
        float seamY = dst.top + dst.height() * seam;
        float kick = 0f;
        if (mood == Mood.IDLE) {
            kick = (float) Math.sin(bobPhase * Math.PI * 4) * 2.4f;
        } else if (mood == Mood.DONE) {
            kick = (float) Math.sin(jumpPhase * Math.PI * 2) * 3.2f;
        } else if (mood == Mood.WORKING) {
            kick = (float) Math.sin(bobPhase * Math.PI * 2) * 1.4f;
        }
        Rect src = new Rect(0, 0, bmp.getWidth(), bmp.getHeight());
        if (kick == 0f) {
            canvas.drawBitmap(bmp, src, dst, bitmapPaint);
            return;
        }
        // Legs slice, rotated around the hip line.
        canvas.save();
        canvas.clipRect(dst.left - dst.width() * 0.1f, seamY,
                dst.right + dst.width() * 0.1f, dst.bottom + dst.height() * 0.05f);
        canvas.rotate(kick, dst.centerX(), seamY);
        canvas.drawBitmap(bmp, src, dst, bitmapPaint);
        canvas.restore();
        // Upper slice with a 2% overlap over the seam.
        canvas.save();
        canvas.clipRect(dst.left - dst.width() * 0.1f, dst.top - dst.height() * 0.02f,
                dst.right + dst.width() * 0.1f, seamY + dst.height() * 0.02f);
        canvas.drawBitmap(bmp, src, dst, bitmapPaint);
        canvas.restore();
    }

    /** The crate she is opening: a family-style box at her side,
     *  its lid hinged at the back-left, lifting with progress. */
    private void drawCrate(Canvas canvas, float w, float h, float baseBottom) {
        float crateW = w * 0.40f;
        float crateH = crateW * 0.78f;
        float crateX = w * 0.045f;
        float crateY = baseBottom - crateH;

        // Lid angle: progress drives it; DONE holds it open; with
        // no live figure it flutters while WORKING.
        float open;
        switch (mood) {
            case DONE: open = 1f; break;
            case ERROR: open = 0.08f; break;
            case PAUSED: open = progress >= 0 ? progress : 0.15f; break;
            case WORKING:
                open = progress >= 0 ? progress
                        : 0.25f + 0.18f * (float) Math.abs(Math.sin(bobPhase * Math.PI));
                break;
            default: open = progress >= 0 ? progress * 0.6f : 0.12f; break;
        }
        float lidAngle = -6f - open * 46f;

        // Files rising out while a job runs.
        if (mood == Mood.WORKING) {
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 2; i++) {
                float p = (bobPhase + i * 0.5f) % 1f;
                float fw = crateW * 0.30f;
                float fh = fw * 1.25f;
                float fx = crateX + crateW * (0.22f + i * 0.30f);
                float fy = crateY - p * h * 0.16f - fh * 0.4f;
                int alpha = (int) (200 * (p < 0.7f ? 1f : 1f - (p - 0.7f) / 0.3f));
                paint.setColor(colorSurface);
                paint.setAlpha(Math.max(0, alpha));
                canvas.drawRoundRect(new RectF(fx, fy, fx + fw, fy + fh), fw * 0.14f, fw * 0.14f, paint);
                paint.setColor(colorAccent);
                paint.setAlpha(Math.max(0, alpha * 3 / 4));
                canvas.drawRoundRect(new RectF(fx + fw * 0.18f, fy + fh * 0.18f,
                        fx + fw * 0.82f, fy + fh * 0.30f), fw * 0.05f, fw * 0.05f, paint);
            }
            paint.setAlpha(255);
        }

        // Idle tap ripple on the lid.
        if (mood == Mood.IDLE) {
            float p = (bobPhase * 2f) % 1f;
            if (p < 0.45f) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(colorAccent);
                paint.setStrokeWidth(Math.max(2f, w * 0.008f));
                paint.setAlpha((int) (170 * (1f - p / 0.45f)));
                float rr = crateW * (0.08f + 0.30f * (p / 0.45f));
                canvas.drawCircle(crateX + crateW * 0.30f, crateY - crateH * 0.06f, rr, paint);
                paint.setAlpha(255);
            }
        }

        // Crate body.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorSurface);
        RectF body = new RectF(crateX, crateY, crateX + crateW, baseBottom);
        float r = crateW * 0.10f;
        canvas.drawRoundRect(body, r, r, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(colorAccent);
        paint.setStrokeWidth(Math.max(2.5f, crateW * 0.028f));
        canvas.drawRoundRect(body, r, r, paint);
        // A ZIP label stripe.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorAccent);
        paint.setAlpha(46);
        canvas.drawRoundRect(new RectF(crateX + crateW * 0.16f, crateY + crateH * 0.30f,
                crateX + crateW * 0.84f, crateY + crateH * 0.52f), r * 0.5f, r * 0.5f, paint);
        paint.setAlpha(255);

        // Lid, hinged at its left end.
        float lidW = crateW * 1.08f;
        float lidH = crateH * 0.30f;
        canvas.save();
        canvas.translate(crateX - crateW * 0.04f, crateY + crateH * 0.02f);
        canvas.rotate(lidAngle);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorAccent);
        canvas.drawRoundRect(new RectF(0, -lidH, lidW, 0), lidH * 0.45f, lidH * 0.45f, paint);
        canvas.restore();
    }

    /** Drawn trouble cues for the ERROR mood: a sweat drop at her
     *  temple and two small dizzy swirls — drawn marks, not emoji. */
    private void drawDizzy(Canvas canvas, RectF her) {
        float u = her.width() / 100f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF64D2FF);
        float dx = her.right - 16 * u;
        float dy = her.top + 22 * u + (float) Math.sin(wobblePhase * Math.PI * 2) * 2 * u;
        Path path = new Path();
        path.moveTo(dx, dy - 6 * u);
        path.quadTo(dx + 4.5f * u, dy + 2 * u, dx, dy + 5 * u);
        path.quadTo(dx - 4.5f * u, dy + 2 * u, dx, dy - 6 * u);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(colorInk);
        paint.setStrokeWidth(2.2f * u);
        paint.setAlpha(160);
        float sx = her.left + 10 * u;
        float sy = her.top + 12 * u;
        canvas.drawArc(new RectF(sx - 5 * u, sy - 5 * u, sx + 5 * u, sy + 5 * u),
                wobblePhase * 360f, 250, false, paint);
        canvas.drawArc(new RectF(sx - 2.8f * u, sy - 2.8f * u, sx + 2.8f * u, sy + 2.8f * u),
                wobblePhase * 360f + 60, 250, false, paint);
        paint.setAlpha(255);
    }
}
