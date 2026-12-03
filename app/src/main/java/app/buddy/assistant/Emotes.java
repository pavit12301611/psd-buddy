package app.buddy.assistant;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Kiki's proper emote list — a named, reactive set of cute expressions.
 *
 * <p>This formalizes Kiki's reactive faces into one expandable registry: every
 * emote has an id, a human name, a drawable, a description, and the Kiki state
 * it reacts to. The pocket-desk pet and the emote picker both read from here,
 * so the "list of emotes" is data-driven and never ad-hoc. Adding a new emote
 * means one entry + one drawable — nothing else changes.
 *
 * <p>The floating bubble keeps its existing {@code bubble_face_*} drawables (see
 * {@link Bubble}); this list powers the pocket-desk pet hero and the in-app
 * emote picker, and is the canonical, documented set.
 */
final class Emotes {

    private Emotes() {}

    /** A single emote definition. */
    static final class Emote {
        final String id;        // stable key, e.g. "happy"
        final String name;      // display name, e.g. "Happy"
        final int drawable;     // vector drawable res id
        final String description;
        final String state;     // Kiki state this reacts to (or "manual")

        Emote(String id, String name, int drawable, String description, String state) {
            this.id = id;
            this.name = name;
            this.drawable = drawable;
            this.description = description;
            this.state = state;
        }

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("drawable", drawable);
            o.put("state", state);
            o.put("description", description);
            return o;
        }
    }

    /**
     * The proper emote list. Ordered for the picker: the everyday reactive
     * set first, then the playful extras. Every entry is a real, custom-drawn
     * vector — not a random grab.
     */
    static final Emote[] ALL = {
        new Emote("happy", "Happy", R.drawable.emote_happy,
                "Cheerful and ready", "idle"),
        new Emote("thinking", "Thinking", R.drawable.emote_thinking,
                "Working it out", "working"),
        new Emote("listening", "Listening", R.drawable.emote_listening,
                "All ears for you", "listening"),
        new Emote("speaking", "Speaking", R.drawable.emote_speaking,
                "Talking back", "speaking"),
        new Emote("love", "Love", R.drawable.emote_love,
                "Sending hearts", "love"),
        new Emote("surprised", "Surprised", R.drawable.emote_surprised,
                "Wow, really?", "fired"),
        new Emote("sad", "Sad", R.drawable.emote_sad,
                "Feeling a bit down", "sad"),
        new Emote("cool", "Cool", R.drawable.emote_cool,
                "Confident and calm", "brace"),
        new Emote("celebration", "Celebration", R.drawable.emote_celebration,
                "Yay, done!", "done"),
        new Emote("sleepy", "Sleepy", R.drawable.emote_sleepy,
                "Resting quietly", "paused"),
        new Emote("wave", "Wave", R.drawable.emote_wave,
                "Hello there!", "greeting"),
        new Emote("sparkle", "Sparkle", R.drawable.emote_sparkle,
                "Magic and ideas", "lab"),
        new Emote("wink", "Wink", R.drawable.emote_wink,
                "Playful and cheeky", "playful"),
        new Emote("blush", "Blush", R.drawable.emote_blush,
                "Shy and sweet", "affection"),
        new Emote("excited", "Excited", R.drawable.emote_excited,
                "Energized and bouncing", "excited"),
    };

    /** Find an emote by id (null if unknown). */
    static Emote byId(String id) {
        if (id == null) return null;
        for (Emote e : ALL) if (e.id.equals(id)) return e;
        return null;
    }

    /** The emote that reacts to a given Kiki state; falls back to "happy". */
    static Emote forState(String state) {
        if (state == null) state = "idle";
        for (Emote e : ALL) if (e.state.equals(state)) return e;
        for (Emote e : ALL) if (e.state.equals("idle")) return e;
        return ALL[0];
    }

    /** The default reactive emote (happy). */
    static Emote defaultEmote() { return ALL[0]; }

    /** The emote list as JSON, for transparency (shown in-app). */
    static JSONArray listJson(Context c) throws Exception {
        JSONArray a = new JSONArray();
        for (Emote e : ALL) a.put(e.toJson());
        return a;
    }
}
