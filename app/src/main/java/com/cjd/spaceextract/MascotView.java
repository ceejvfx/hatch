package com.cjd.spaceextract;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.LinearInterpolator;

import java.util.ArrayList;
import java.util.List;

/**
 * Bo — the ZiiJhayHatch mascot. An original little box character,
 * drawn entirely with canvas shapes (no images, no emoji, no
 * animation libraries) and animated with plain ValueAnimators.
 *
 * Moods follow the extraction state:
 *   IDLE    gentle bob, blinks now and then
 *   WORKING lid flapping as files come out, quick happy bob
 *   PAUSED  sits still, slow blink
 *   DONE    happy jump, big smile, arms up
 *   ERROR   dizzy wobble, X eyes
 */
public class MascotView extends View {

    public enum Mood { IDLE, WORKING, PAUSED, DONE, ERROR }

    private Mood mood = Mood.IDLE;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int colorSurface;
    private int colorAccent;
    private int colorInk;
    private int colorLid;

    // Animated values (0..1 phases or direct amounts), driven below.
    private float bobPhase = 0f;      // breathing / bobbing
    private float lidPhase = 0f;      // lid flap 0..1
    private float eyeOpen = 1f;       // blink
    private float jumpPhase = 0f;     // done jump
    private float wobblePhase = 0f;   // error wobble

    private final List<ValueAnimator> animators = new ArrayList<>();

    // Animation only runs while the view is attached AND the host
    // activity is started. The activity reports its start/stop via
    // setHostRunning(); without that, the infinite animators below
    // would keep invalidating while the app sits in the background.
    private boolean attached;
    private boolean hostRunning = true;

    private final Runnable blinkLoop = new Runnable() {
        @Override
        public void run() {
            if (!isAttachedToWindow() || !hostRunning) return;
            blinkOnce();
            long delay = mood == Mood.PAUSED ? 4200 : 2600 + (long) (Math.random() * 1400);
            postDelayed(this, delay);
        }
    };

    /** Called by the owning activity from onStart/onStop. When the
     *  host stops, every animator and the blink loop halt; when it
     *  starts again, the current mood's animation restarts. */
    public void setHostRunning(boolean running) {
        if (hostRunning == running) return;
        hostRunning = running;
        if (!attached) return;
        if (running) {
            setMood(mood);
            removeCallbacks(blinkLoop);
            postDelayed(blinkLoop, 1200);
        } else {
            removeCallbacks(blinkLoop);
            stopAnimators();
        }
    }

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
        colorLid = colorAccent;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        inkPaint.setStyle(Paint.Style.FILL);
        inkPaint.setColor(colorInk);
    }

    private static int themeColor(Context ctx, int attr, int fallback) {
        TypedValue tv = new TypedValue();
        if (ctx.getTheme().resolveAttribute(attr, tv, true)) {
            return tv.data;
        }
        return fallback;
    }

    // ------------------------------------------------------------------
    // Mood control
    // ------------------------------------------------------------------

    public void setMood(Mood newMood) {
        if (mood == newMood && !animators.isEmpty()) return;
        mood = newMood;
        stopAnimators();
        bobPhase = 0;
        lidPhase = 0;
        jumpPhase = 0;
        wobblePhase = 0;
        eyeOpen = 1;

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
                startPhaseAnimator("lid", 620);
                break;
            case PAUSED:
                startPhaseAnimator("bob", 3400);
                break;
            case DONE:
                startPhaseAnimator("jump", 820);
                break;
            case ERROR:
                startPhaseAnimator("wobble", 340);
                break;
        }
        invalidate();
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
                case "lid": lidPhase = v; break;
                case "jump": jumpPhase = v; break;
                case "wobble": wobblePhase = v; break;
            }
            invalidate();
        });
        a.start();
        animators.add(a);
    }

    private void blinkOnce() {
        ValueAnimator a = ValueAnimator.ofFloat(1f, 0.1f, 1f);
        a.setDuration(190);
        a.addUpdateListener(anim -> {
            eyeOpen = (float) anim.getAnimatedValue();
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
        if (hostRunning) {
            setMood(mood); // restart loops
            removeCallbacks(blinkLoop);
            postDelayed(blinkLoop, 1200);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        removeCallbacks(blinkLoop);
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
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float bodyW = w * 0.58f;
        float bodyH = h * 0.44f;

        // Vertical offsets from the mood animations.
        float bob = 0;
        if (mood == Mood.IDLE || mood == Mood.WORKING || mood == Mood.PAUSED) {
            float amp = mood == Mood.WORKING ? h * 0.018f : h * 0.012f;
            bob = (float) Math.sin(bobPhase * Math.PI * 2) * amp;
        }
        float jump = 0;
        if (mood == Mood.DONE) {
            jump = (float) Math.sin(jumpPhase * Math.PI) * h * 0.085f;
        }
        float baseBottom = h * 0.88f + bob - jump;
        float bodyTop = baseBottom - bodyH;

        canvas.save();
        if (mood == Mood.ERROR) {
            float angle = (float) Math.sin(wobblePhase * Math.PI * 2) * 4.5f;
            canvas.rotate(angle, cx, baseBottom);
        }

        // Arms (simple rounded strokes at the sides).
        strokePaint.setColor(colorAccent);
        strokePaint.setStrokeWidth(bodyW * 0.075f);
        float armY = bodyTop + bodyH * 0.52f;
        float armDrop;
        switch (mood) {
            case DONE: armDrop = -bodyH * 0.30f; break;   // arms up
            case ERROR: armDrop = bodyH * 0.30f; break;   // arms down
            case WORKING: armDrop = (float) Math.sin(bobPhase * Math.PI * 2) * bodyH * 0.10f; break;
            default: armDrop = bodyH * 0.10f; break;
        }
        canvas.drawLine(cx - bodyW / 2f - bodyW * 0.05f, armY,
                cx - bodyW / 2f - bodyW * 0.20f, armY + armDrop, strokePaint);
        canvas.drawLine(cx + bodyW / 2f + bodyW * 0.05f, armY,
                cx + bodyW / 2f + bodyW * 0.20f, armY + (mood == Mood.WORKING ? -armDrop : armDrop),
                strokePaint);

        // Lid, hinged at its left end.
        float lidAngle;
        switch (mood) {
            case WORKING:
                lidAngle = -8f - (float) Math.abs(Math.sin(lidPhase * Math.PI)) * 34f;
                break;
            case DONE: lidAngle = -32f; break;
            case ERROR: lidAngle = -5f; break;
            case PAUSED: lidAngle = -7f; break;
            default: lidAngle = -10f; break;
        }
        float lidW = bodyW * 1.10f;
        float lidH = bodyH * 0.30f;
        float hingeX = cx - lidW / 2f;
        float hingeY = bodyTop + bodyH * 0.02f;
        canvas.save();
        canvas.translate(hingeX, hingeY);
        canvas.rotate(lidAngle);
        fillPaint.setColor(colorLid);
        canvas.drawRoundRect(new RectF(0, -lidH, lidW, 0), lidH * 0.45f, lidH * 0.45f, fillPaint);
        canvas.restore();

        // Body.
        fillPaint.setColor(colorSurface);
        RectF body = new RectF(cx - bodyW / 2f, bodyTop, cx + bodyW / 2f, baseBottom);
        float r = bodyW * 0.16f;
        canvas.drawRoundRect(body, r, r, fillPaint);
        strokePaint.setColor(colorAccent);
        strokePaint.setStrokeWidth(Math.max(3f, bodyW * 0.035f));
        canvas.drawRoundRect(body, r, r, strokePaint);

        // Face.
        float eyeY = bodyTop + bodyH * 0.40f;
        float eyeDX = bodyW * 0.185f;
        float eyeR = bodyW * 0.05f;
        if (mood == Mood.ERROR) {
            // Dizzy X eyes.
            strokePaint.setColor(colorInk);
            strokePaint.setStrokeWidth(eyeR * 0.85f);
            float s = eyeR * 1.15f;
            drawX(canvas, cx - eyeDX, eyeY, s);
            drawX(canvas, cx + eyeDX, eyeY, s);
        } else {
            inkPaint.setColor(colorInk);
            float ry = eyeR * Math.max(0.12f, eyeOpen);
            canvas.drawOval(new RectF(cx - eyeDX - eyeR, eyeY - ry, cx - eyeDX + eyeR, eyeY + ry), inkPaint);
            canvas.drawOval(new RectF(cx + eyeDX - eyeR, eyeY - ry, cx + eyeDX + eyeR, eyeY + ry), inkPaint);
        }

        // Mouth.
        strokePaint.setColor(colorInk);
        strokePaint.setStrokeWidth(bodyW * 0.045f);
        float mouthY = bodyTop + bodyH * 0.60f;
        float mw = bodyW * (mood == Mood.DONE ? 0.17f : 0.12f);
        switch (mood) {
            case DONE:
            case WORKING:
            case IDLE: {
                // Smile: lower half arc.
                RectF arc = new RectF(cx - mw, mouthY - mw * 0.72f, cx + mw, mouthY + mw * 0.72f);
                canvas.drawArc(arc, 15, 150, false, strokePaint);
                break;
            }
            case PAUSED: {
                canvas.drawLine(cx - mw * 0.7f, mouthY, cx + mw * 0.7f, mouthY, strokePaint);
                break;
            }
            case ERROR: {
                // Small wavy mouth.
                float step = mw / 2f;
                canvas.drawLine(cx - mw, mouthY, cx - step, mouthY - mw * 0.28f, strokePaint);
                canvas.drawLine(cx - step, mouthY - mw * 0.28f, cx, mouthY, strokePaint);
                canvas.drawLine(cx, mouthY, cx + step, mouthY - mw * 0.28f, strokePaint);
                canvas.drawLine(cx + step, mouthY - mw * 0.28f, cx + mw, mouthY, strokePaint);
                break;
            }
        }

        canvas.restore();
    }

    private void drawX(Canvas canvas, float cx, float cy, float s) {
        canvas.drawLine(cx - s, cy - s, cx + s, cy + s, strokePaint);
        canvas.drawLine(cx - s, cy + s, cx + s, cy - s, strokePaint);
    }
}
