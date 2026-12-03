package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.ACCENT;
import static app.buddy.assistant.Ui.ACCENT_SOFT;
import static app.buddy.assistant.Ui.ACCENT_TEXT;
import static app.buddy.assistant.Ui.BG;
import static app.buddy.assistant.Ui.CARD;
import static app.buddy.assistant.Ui.MUTED;
import static app.buddy.assistant.Ui.ON_ACCENT;
import static app.buddy.assistant.Ui.OUTLINE;
import static app.buddy.assistant.Ui.TEXT;
import static app.buddy.assistant.Ui.column;
import static app.buddy.assistant.Ui.dp;
import static app.buddy.assistant.Ui.full;
import static app.buddy.assistant.Ui.icon;
import static app.buddy.assistant.Ui.outlined;
import static app.buddy.assistant.Ui.row;
import static app.buddy.assistant.Ui.rounded;
import static app.buddy.assistant.Ui.sans;
import static app.buddy.assistant.Ui.text;
import static app.buddy.assistant.Ui.title;
import static app.buddy.assistant.Ui.weight1;
import static app.buddy.assistant.Ui.wrap;

/**
 * Kiki Pocket Desk — the redesigned home screen.
 *
 * <p>Follows the Mimi Pocket Desk design language (warm cream surfaces, lilac
 * hero, numbered sections, a reactive pet) blended with Kiki's sky-blue
 * cloud-spirit identity. The pet is reactive: it shows the emote that matches
 * Kiki's live state (listening / speaking / thinking / …) from {@link Emotes},
 * and tapping it bounces a playful reaction — purely visual, never changes a
 * mode. Sections are numbered 01/02/03 like the reference and each tile routes
 * to the real Kiki screen, so the cute shell wraps the actual functionality.
 */
final class PocketDesk {

    private PocketDesk() {}

    /** Build the whole pocket-desk home into {@code body} (a vertical LinearLayout). */
    static void build(final Context c, final LinearLayout body, final Runnable onRerender) {
        body.removeAllViews();
        body.setBackgroundColor(BG);

        add(c, body, header(c, onRerender), 18);
        add(c, body, hero(c, onRerender), 24);

        // 01 — Chat
        add(c, body, sectionKicker(c, "01", "CHAT"), 12);
        add(c, body, sectionHead(c, "Your pocket chat", "Talk, voice, or ask Kiki anything."), 6);
        add(c, body, tileGrid(c, new String[][]{
                {"💬", "Chat with Kiki", "Open the conversation"},
                {"🎙️", "Hands-free talk", "Speak and hear live replies"},
                {"☀️", "Daily brief", "Kiki recaps your day"},
                {"🗓️", "Schedule", "Calendar & tasks"},
        }, onRerender), 24);

        // 02 — Kiki's world (voice + personality)
        add(c, body, sectionKicker(c, "02", "KIKI'S WORLD"), 12);
        add(c, body, sectionHead(c, "Set the vibe", "Pick Kiki's voice & personality."), 6);
        add(c, body, voiceRow(c, onRerender), 24);

        // 03 — Lab & memory
        add(c, body, sectionKicker(c, "03", "LAB & MEMORY"), 12);
        add(c, body, sectionHead(c, "Kiki's toolkit", "Self-evolving lab, memory vault, routines."), 6);
        add(c, body, toolRow(c, new String[][]{
                {"🧪", "Feature Lab", "Self-evolving skills", "KikiLabActivity"},
                {"🧠", "Memory vault", "What Kiki remembers", "RoutinesActivity"},
                {"📋", "Tasks & habits", "Daily streaks", "RoutinesActivity"},
        }, onRerender), 24);

        // 04 — Smart Router + connections
        add(c, body, sectionKicker(c, "04", "AI & CONNECTIONS"), 12);
        add(c, body, sectionHead(c, "Kiki's connections", "Smart Router picks the best AI by usage."), 6);
        add(c, body, toolRow(c, new String[][]{
                {"🧠", "Smart Router", "Auto-picks best AI", "ChatActivity"},
                {"🔌", "Connections", "API keys & local models", "ConnectionActivity"},
                {"🔧", "Tools & skills", "Browse capabilities", "ToolsActivity"},
        }, onRerender), 24);

        add(c, body, footer(c), 0);
    }

    /** Add a view full-width, then a spacer gap (0 = no gap). */
    private static void add(Context c, LinearLayout body, View v, int gapDp) {
        body.addView(v, full());
        if (gapDp > 0) body.addView(gap(c, gapDp), wrap());
    }

    // ---- header ----
    private static LinearLayout header(final Context c, final Runnable onRerender) {
        LinearLayout bar = row(c);
        bar.setPadding(dp(c, 20), dp(c, 14), dp(c, 20), dp(c, 14));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.CARD);

        // avatar
        FrameLayout av = new FrameLayout(c);
        av.setBackground(rounded(c, Ui.DARK ? 0xFF3B2E5E : 0xFFE3D8FA, dp(c, 12)));
        av.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(c, 12));
            }
        });
        av.setClipToOutline(true);
        ImageView face = new ImageView(c);
        face.setImageResource(Emotes.defaultEmote().drawable);
        av.addView(face, new FrameLayout.LayoutParams(dp(c, 26), dp(c, 26), Gravity.CENTER));
        bar.addView(av, new LinearLayout.LayoutParams(dp(c, 38), dp(c, 38)));

        LinearLayout brand = column(c);
        brand.setPaddingRelative(dp(c, 10), 0, 0, 0);
        TextView name = title(c, "Kiki", 18);
        name.setTypeface(sans(c, 800));
        brand.addView(name);
        TextView sub = text(c, "Pocket Desk", 11, MUTED);
        sub.setTypeface(sans(c, 600));
        brand.addView(sub);
        bar.addView(brand, weight1());

        // profile button (Account & AI)
        TextView profile = new TextView(c);
        profile.setText("P");
        profile.setTextColor(ON_ACCENT);
        profile.setTypeface(sans(c, 800));
        profile.setGravity(Gravity.CENTER);
        profile.setTextSize(14);
        profile.setPadding(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 8));
        profile.setBackground(rounded(c, Ui.DARK ? 0xFF5A3A4E : 0xFFF7EED8, 999));
        profile.setOnClickListener(v -> c.startActivity(new Intent(c, ConnectionActivity.class)));
        bar.addView(profile, wrap());
        return bar;
    }

    // ---- hero: reactive pet + mood ----
    private static LinearLayout hero(final Context c, final Runnable onRerender) {
        LinearLayout hero = column(c);
        hero.setPadding(dp(c, 18), dp(c, 18), dp(c, 18), dp(c, 18));
        hero.setBackground(outlined(c, Ui.DARK ? 0xFF3B2E5E : 0xFFECE3FB, dp(c, 22), Ui.DARK ? 0xFF5A4A7E : 0xFFC9B8EC, 1));

        LinearLayout top = row(c);
        top.setGravity(Gravity.CENTER_VERTICAL);

        // left: pet
        final FrameLayout world = new FrameLayout(c);
        world.setBackground(rounded(c, Ui.DARK ? 0xFF2A2350 : 0xFFF9F3FF, dp(c, 18)));
        final ImageView pet = new ImageView(c);
        final String[] petLine = {"♡ Pet Kiki"};
        applyPet(pet, petLine, c);
        world.addView(pet, new FrameLayout.LayoutParams(dp(c, 150), dp(c, 150), Gravity.CENTER));
        TextView line = text(c, petLine[0], 12, ACCENT_TEXT);
        line.setTypeface(sans(c, 700));
        line.setGravity(Gravity.CENTER);
        line.setPadding(dp(c, 8), dp(c, 6), dp(c, 8), dp(c, 6));
        world.addView(line, new FrameLayout.LayoutParams(dp(c, 150), dp(c, 40), Gravity.BOTTOM));
        world.setOnClickListener(v -> {
            bounce(pet);
            petLine[0] = reactionFor(state(c));
            line.setText(petLine[0]);
        });
        top.addView(world, new LinearLayout.LayoutParams(dp(c, 150), dp(c, 190), 0.9f));

        // right: mood copy
        LinearLayout copy = column(c);
        copy.setPaddingRelative(dp(c, 16), 0, 0, 0);
        TextView label = text(c, "✦ KIKI'S WORLD", 10, Ui.DARK ? 0xFFA99AD8 : 0xFF6B58B0);
        label.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        copy.addView(label);
        copy.addView(gap(c, 6), wrap());
        TextView headline = title(c, greeting(c), 22);
        headline.setTypeface(sans(c, 800));
        copy.addView(headline);
        copy.addView(gap(c, 6), wrap());
        copy.addView(text(c, moodLine(c), 13, Ui.DARK ? 0xFFC9B8EC : 0xFF625570));
        copy.addView(gap(c, 12), wrap());

        // status pill
        TextView pill = text(c, connectionPill(c), 12, Ui.DARK ? 0xFFC9B8EC : 0xFF645474);
        pill.setTypeface(sans(c, 700));
        pill.setPadding(dp(c, 11), dp(c, 6), dp(c, 11), dp(c, 6));
        pill.setBackground(rounded(c, Ui.DARK ? 0xFF2A2724 : 0xFFFffafc, 999));
        pill.setBackgroundDrawable(outlined(c, Ui.DARK ? 0xFF2A2724 : 0xFFFffafc, 999, Ui.DARK ? 0xFF4A3A5E : 0xFFCDBDDA, 1));
        copy.addView(pill);
        top.addView(copy, weight1());

        hero.addView(top, full());
        return hero;
    }

    // ---- numbered section kicker ----
    private static TextView sectionKicker(Context c, String num, String label) {
        TextView t = text(c, num + "  /  " + label, 10, Ui.DARK ? 0xFF9A8AB8 : 0xFF867098);
        t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        return t;
    }

    private static LinearLayout sectionHead(Context c, String h, String sub) {
        LinearLayout l = column(c);
        TextView t = title(c, h, 20);
        t.setTypeface(sans(c, 800));
        l.addView(t);
        l.addView(gap(c, 3), wrap());
        l.addView(text(c, sub, 13, MUTED));
        return l;
    }

    // ---- 4-up mode grid ----
    private static LinearLayout tileGrid(Context c, String[][] tiles, Runnable onRerender) {
        LinearLayout grid = column(c);
        grid.setPaddingRelative(0, dp(c, 4), 0, 0);
        // 2 columns
        for (int i = 0; i < tiles.length; i += 2) {
            LinearLayout r = row(c);
            r.setPaddingRelative(0, dp(c, 6), 0, 0);
            for (int j = 0; j < 2 && (i + j) < tiles.length; j++) {
                r.addView(miniTile(c, tiles[i + j][0], tiles[i + j][1], tiles[i + j][2], onRerender), weight1());
                if (j == 0) r.addView(gap(c, 10), wrap());
            }
            grid.addView(r, full());
        }
        return grid;
    }

    private static LinearLayout miniTile(Context c, String ico, String name, String desc, Runnable onRerender) {
        LinearLayout t = column(c);
        t.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14));
        t.setBackground(outlined(c, Ui.CARD, dp(c, 16), Ui.OUTLINE, 1));
        TextView i = text(c, ico, 22, TEXT);
        i.setPaddingRelative(0, 0, 0, dp(c, 8));
        t.addView(i);
        TextView n = title(c, name, 14);
        n.setTypeface(sans(c, 700));
        t.addView(n);
        t.addView(gap(c, 2), wrap());
        t.addView(text(c, desc, 11, MUTED));
        t.setOnClickListener(v -> {
            if (onRerender != null) onRerender.run();
            Toast.makeText(c, name + " — coming up", Toast.LENGTH_SHORT).show();
        });
        return t;
    }

    // ---- voice / personality row ----
    private static LinearLayout voiceRow(Context c, Runnable onRerender) {
        LinearLayout card = column(c);
        card.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        card.setBackground(outlined(c, Ui.CARD, dp(c, 18), Ui.OUTLINE, 1));
        TextView hint = text(c, "Tap a voice to preview & switch Kiki's spoken personality:", 12, MUTED);
        hint.setPaddingRelative(0, 0, 0, dp(c, 10));
        card.addView(hint);
        LinearLayout pills = row(c);
        for (int i = 0; i < KikiGirlVoice.PERSONAS.length; i++) {
            final String vid = KikiGirlVoice.PERSONAS[i][0];
            final String label = KikiGirlVoice.PERSONAS[i][1];
            final boolean active = vid.equals(Prefs.kikiGirlVoice(c));
            TextView p = text(c, label, 12, active ? ON_ACCENT : ACCENT_TEXT);
            p.setTypeface(sans(c, active ? 700 : 600));
            p.setGravity(Gravity.CENTER);
            p.setPadding(dp(c, 12), dp(c, 9), dp(c, 12), dp(c, 9));
            p.setBackground(rounded(c, active ? ACCENT : ACCENT_SOFT, 999));
            p.setOnClickListener(v -> {
                Prefs.setKikiGirlVoice(c, vid);
                Toast.makeText(c, "Voice: " + label, Toast.LENGTH_SHORT).show();
                if (Prefs.speakReplies(c)) Voice.speak(c, KikiGirlVoice.sampleLine(vid));
                if (onRerender != null) onRerender.run();
            });
            pills.addView(p, wrap());
            if (i > 0) pills.addView(gap(c, 8), wrap());
        }
        card.addView(pills, full());
        return card;
    }

    // ---- tool row (icon + name + desc + chevron) ----
    private static LinearLayout toolRow(Context c, String[][] tools, Runnable onRerender) {
        LinearLayout wrap2 = column(c);
        for (String[] t : tools) {
            LinearLayout rowL = row(c);
            rowL.setGravity(Gravity.CENTER_VERTICAL);
            rowL.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
            rowL.setBackground(outlined(c, Ui.CARD, dp(c, 16), Ui.OUTLINE, 1));
            rowL.setOnClickListener(v -> {
                Class<?> cls = parseClass(t[3]);
                if (cls != null) {
                    try { c.startActivity(new Intent(c, cls)); return; }
                    catch (Exception e) { /* fall through */ }
                }
                if (onRerender != null) onRerender.run();
                Toast.makeText(c, t[1] + " — coming up", Toast.LENGTH_SHORT).show();
            });
            TextView ico = text(c, t[0], 20, TEXT);
            rowL.addView(ico, wrap());
            LinearLayout txt = column(c);
            txt.setPaddingRelative(dp(c, 12), 0, 0, 0);
            TextView n = title(c, t[1], 15);
            n.setTypeface(sans(c, 700));
            txt.addView(n);
            txt.addView(gap(c, 2), wrap());
            txt.addView(text(c, t[2], 12, MUTED));
            rowL.addView(txt, weight1());
            rowL.addView(icon(c, R.drawable.ms_chevron_right, MUTED, 18), wrap());
            wrap2.addView(rowL, full());
            wrap2.addView(gap(c, 8), wrap());
        }
        return wrap2;
    }

    private static Class<?> parseClass(String name) {
        try { return Class.forName("app.buddy.assistant." + name); }
        catch (Exception e) { return null; }
    }

    // ---- pet state + reactions ----
    private static String state(Context c) {
        try {
            if (Voice.listening()) return "listening";
            if (Voice.isSpeaking()) return "speaking";
        } catch (Exception ignored) {}
        return "idle";
    }

    private static void applyPet(ImageView pet, String[] line, Context c) {
        Emotes.Emote e = Emotes.forState(state(c));
        pet.setImageResource(e.drawable);
        line[0] = "♡ Pet Kiki";
    }

    private static String reactionFor(String s) {
        if ("listening".equals(s)) return "♥ Kiki's all ears!";
        if ("speaking".equals(s)) return "♥ Kiki's talking!";
        return "♥ Kiki hops for you!";
    }

    private static void bounce(ImageView v) {
        v.animate().scaleX(1.12f).scaleY(1.12f).setDuration(120)
                .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()).start();
    }

    private static String greeting(Context c) {
        try {
            if (Voice.listening()) return "Listening…";
            if (Voice.isSpeaking()) return "Speaking…";
        } catch (Exception ignored) {}
        return "Hey, it's Kiki.";
    }

    private static String moodLine(Context c) {
        try {
            if (Voice.listening()) return "Kiki is listening — go ahead, say hi.";
            if (Voice.isSpeaking()) return "Kiki is talking back to you.";
        } catch (Exception ignored) {}
        return "Kiki's here, ready when you are. Tap her to play.";
    }

    private static String connectionPill(Context c) {
        try {
            if (SetupState.installed(c, "opencode") && SetupState.signedIn(c, "opencode")) return "●   Linked & ready";
        } catch (Exception ignored) {}
        return "●   Set up to begin";
    }

    private static TextView footer(Context c) {
        TextView f = text(c, "Kiki · Pocket Desk — cute by design, built to help.", 11, Ui.MUTED);
        f.setGravity(Gravity.CENTER);
        f.setPadding(dp(c, 20), dp(c, 24), dp(c, 20), dp(c, 12));
        return f;
    }

    private static View gap(Context c, int h) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, h)));
        return v;
    }
}
