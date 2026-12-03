package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

/**
 * Kiki Pocket Desk — design tokens.
 *
 * <p>One place for the pocket-desk look: radii, spacing, type scale, accent
 * colors and the reactive-pet palette. Keeps every screen on the same cute,
 * colorful system. Accent is customizable: the user can pick a primary accent
 * (blue / lilac / pink / green) in Settings and {@link #accent(Context)} returns
 * the resolved color so the whole app follows the choice.
 */
final class Design {

    private Design() {}

    /** SharedPreferences holding the user's design customization. */
    static final String PREF = "design";
    private static final String K_ACCENT = "accent";      // blue | lilac | pink | green
    private static final String K_THEME = "theme";        // light | dark

    // ---- radii (dp) ----
    static final float R_SMALL = 12f;    // chips, small buttons
    static final float R_MED = 16f;     // tiles, cards
    static final float R_BIG = 22f;     // hero, big panels
    static final float R_PILL = 999f;   // pills, badges

    // ---- spacing (dp) ----
    static final float SP_XS = 6f;
    static final float SP_S = 10f;
    static final float SP_M = 16f;
    static final float SP_L = 24f;
    static final float SP_XL = 34f;

    // ---- type (sp) ----
    static final float T_TITLE = 30f;   // h1
    static final float T_HEAD = 24f;    // h2
    static final float T_BODY = 15f;
    static final float T_SMALL = 13f;
    static final float T_TINY = 11f;    // eyebrows, kickers, monospace-ish labels

    /** Accent keys the user can pick. */
    static final String ACCENT_BLUE = "blue";
    static final String ACCENT_LILAC = "lilac";
    static final String ACCENT_PINK = "pink";
    static final String ACCENT_GREEN = "green";

    /** Resolve the user's chosen accent color, defaulting to Kiki blue. */
    static int accent(Context c) {
        return accent(c, accentKey(c));
    }

    /** Resolve the user's chosen accent color from an explicit key. */
    static int accent(Context c, String key) {
        if (key == null) key = accentKey(c);
        switch (key) {
            case ACCENT_LILAC: return Color.parseColor("#7C6CF0");
            case ACCENT_PINK:  return Color.parseColor("#EF5DA8");
            case ACCENT_GREEN: return Color.parseColor("#48875F");
            case ACCENT_BLUE:
            default:           return Color.parseColor("#3B82F6");
        }
    }

    /** The user's accent key (defaults to blue — Kiki's identity). */
    static String accentKey(Context c) {
        return prefs(c).getString(K_ACCENT, ACCENT_BLUE);
    }

    /** Set the accent choice; call from Settings. */
    static void setAccent(Context c, String key) {
        prefs(c).edit().putString(K_ACCENT, key == null ? ACCENT_BLUE : key).apply();
    }

    /** Light theme flag (dark is a future pass; default light, the pocket-desk look). */
    static boolean dark(Context c) {
        return "dark".equals(prefs(c).getString(K_THEME, "light"));
    }

    static void setTheme(Context c, String theme) {
        prefs(c).edit().putString(K_THEME, "dark".equals(theme) ? "dark" : "light").apply();
    }

    /** A soft accent wash for a surface (the section-color feel). */
    static int accentWash(Context c) {
        String k = accentKey(c);
        int a = accent(c, k);
        // mix accent with white for a soft wash
        return mix(a, 0xFFFFFF, 0.86f);
    }

    /** A slightly deeper accent for borders on the wash. */
    static int accentBorder(Context c) {
        int a = accent(c);
        return mix(a, 0x000000, 0.22f);
    }

    /** The accent text color (darker variant of the accent for legibility). */
    static int accentText(Context c) {
        int a = accent(c);
        return mix(a, 0x000000, 0.28f);
    }

    /** Convenience: a rounded-rect background drawable tinted with a color. */
    static GradientDrawable rounded(float radius, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(radius);
        g.setColor(color);
        return g;
    }

    /** Convenience: a rounded-rect background with a colored stroke. */
    static GradientDrawable roundedStroke(float radius, int fill, int stroke, float sw) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(radius);
        g.setColor(fill);
        g.setStroke((int) sw, stroke);
        return g;
    }

    /** Mix two colors; t = 0 → a, t = 1 → b. */
    static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = Math.round(ar + (br - ar) * t);
        int g = Math.round(ag + (bg - ag) * t);
        int bl = Math.round(ab + (bb - ab) * t);
        return Color.rgb(r, g, bl);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }
}
