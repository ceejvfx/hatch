package com.cjd.spaceextract;

/** Accent color themes. Index is stored in preferences; the style
 *  overlay is applied on top of the light/dark base theme. */
final class Accents {
    static final String[] NAMES = {"Blue", "Violet", "Teal", "Orange", "Pink", "Green"};
    // Light / dark variants of each accent.
    static final int[] LIGHT = {0xFF007AFF, 0xFF7D4AFF, 0xFF00897B,
            0xFFE85D00, 0xFFD81B60, 0xFF178A44};
    static final int[] DARK = {0xFF0A84FF, 0xFF9D7BFF, 0xFF2EC4B6,
            0xFFFF8A3D, 0xFFFF5C8A, 0xFF30D158};
    static final int[] STYLES_LIGHT = {
            R.style.AccentBlueLight, R.style.AccentVioletLight, R.style.AccentTealLight,
            R.style.AccentOrangeLight, R.style.AccentPinkLight, R.style.AccentGreenLight};
    static final int[] STYLES_DARK = {
            R.style.AccentBlueDark, R.style.AccentVioletDark, R.style.AccentTealDark,
            R.style.AccentOrangeDark, R.style.AccentPinkDark, R.style.AccentGreenDark};

    private Accents() { }

    static int clamp(int i) {
        return i < 0 || i >= NAMES.length ? 0 : i;
    }
}
