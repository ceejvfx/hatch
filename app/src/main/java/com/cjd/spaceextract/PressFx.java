package com.cjd.spaceextract;

import android.animation.ValueAnimator;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.Switch;

/**
 * Small iOS-style motion helpers, framework APIs only.
 *
 * Press feedback: a view eases down to 97% scale while it is held
 * and springs gently back on release — the quiet, refined feel of
 * iPhone buttons, never a cartoon bounce. Only transform properties
 * are animated, so it stays cheap on low-end phones.
 *
 * Everything here is skipped when the system animator duration
 * scale is 0 (the "remove animations" accessibility setting).
 */
final class PressFx {

    private static final float PRESS_SCALE = 0.97f;
    private static final Interpolator PRESS_IN = new DecelerateInterpolator();
    private static final Interpolator SPRING_BACK = new OvershootInterpolator(1.1f);

    private PressFx() { }

    private static volatile boolean userEnabled = true;

    /** Settings toggle; system animator scale still wins. */
    static void setUserEnabled(boolean enabled) {
        userEnabled = enabled;
    }

    /** False when animations are off in Settings or system-wide. */
    static boolean animationsEnabled() {
        return userEnabled && ValueAnimator.areAnimatorsEnabled();
    }

    /**
     * Gives one view the press-scale feedback. The listener never
     * consumes the event, so clicks, long presses and scrolling all
     * keep working exactly as before.
     */
    static void attach(final View v) {
        if (v == null) return;
        v.setOnTouchListener((view, event) -> {
            if (!animationsEnabled() || !view.isEnabled()) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().cancel();
                    view.animate()
                            .scaleX(PRESS_SCALE).scaleY(PRESS_SCALE)
                            .setDuration(110)
                            .setInterpolator(PRESS_IN)
                            .start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().cancel();
                    view.animate()
                            .scaleX(1f).scaleY(1f)
                            .setDuration(240)
                            .setInterpolator(SPRING_BACK)
                            .start();
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    /**
     * Attaches press feedback to every tappable view in a tree:
     * buttons, rows, tab items, cards with click handlers. Text
     * fields and switches are left alone (switches already animate
     * their thumb; fields should never move while typing).
     */
    static void attachToTree(View root) {
        if (root == null) return;
        if (root.isClickable()
                && !(root instanceof EditText)
                && !(root instanceof Switch)
                && !(root instanceof ScrollView)) {
            attach(root);
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                attachToTree(group.getChildAt(i));
            }
        }
    }
}
