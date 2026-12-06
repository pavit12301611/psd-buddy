package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;

/**
 * The on-phone brain of the personal assistant: it reads the day's activity (see ActivityLog) and works out what to
 * say and what to plan — a summary of the day, a suggestion for what to do next, and a proposed schedule for the
 * hours ahead. It runs entirely on this phone with no network and no API key.
 *
 * The reasoning here is deliberate, transparent rules over the tracked activity (so it always works and costs
 * nothing). {@link #setLocalModel} lets a real local model server (Ollama, LM Studio, llama.cpp — see Providers)
 * take over the wording later, by handing it the same facts and asking it to phrase the answer; the structure the
 * screen shows stays the same either way.
 */
final class Brain {
    /** Optional local model that phrases the assistant's words. When null, the built-in rules do it. */
    private interface Writer {
        String phrase(String task, String facts) throws Exception;
    }

    private static Writer writer;

    /** A local model server to phrase the assistant's words (the structure stays this class's). */
    static void setLocalModel(Writer w) {
        writer = w;
    }

    private Brain() {
    }

    /** The day so far, in words: what the user did and for how long. */
    static String summarize(android.content.Context c) {
        List<Map.Entry<String, Long>> per = ActivityLog.timePerApp(c);
        long total = ActivityLog.totalSeconds(c);
        if (per.isEmpty()) {
            return "Not much logged yet today — start using your phone and I'll keep track.";
        }
        StringBuilder b = new StringBuilder();
        b.append("Tracked ").append(humanize(total)).append(" so far. ");
        int n = Math.min(3, per.size());
        StringBuilder top = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) top.append(", ");
            top.append(per.get(i).getKey()).append(" (").append(humanize(per.get(i).getValue())).append(")");
        }
        b.append("Most of it was ").append(top).append(".");
        if (per.size() > n) b.append(" Plus ").append(per.size() - n).append(" more.");
        return phrase("summarize", b.toString());
    }

    /** A suggestion for what to do next, from the time of day and what's been done. */
    static String suggest(android.content.Context c) {
        Calendar cal = Calendar.getInstance();
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        List<Map.Entry<String, Long>> per = ActivityLog.timePerApp(c);
        String msg;
        if (per.isEmpty()) {
            msg = hour < 12 ? "It's early — a short plan for the day sets the tone. Want me to lay one out?"
                    : "Let's get a grip on the rest of the day. Tell me what's left and I'll help order it.";
        } else if (hour >= 22 || hour < 6) {
            msg = "It's late. Wind down: put the day away and get some rest — tomorrow starts fresh.";
        } else if (hour < 12) {
            msg = "Good morning momentum. Focus on your top task now, while the day is fresh.";
        } else if (hour < 17) {
            // if the biggest app is a leisure app, nudge toward the pending work
            String top = per.get(0).getKey().toLowerCase();
            msg = isLeisure(top) ? "You've spent the most time on " + per.get(0).getKey()
                    + " this afternoon. A focused block on what's pending would balance the day."
                    : "You're in work mode. Keep the momentum on your main task through the afternoon.";
        } else {
            msg = "Late afternoon. Wrap up the open items and plan tomorrow so the evening is free.";
        }
        return phrase("suggest", msg);
    }

    /** A proposed schedule for the rest of today, as a few time blocks. */
    static JSONArray plan(android.content.Context c) {
        Calendar cal = Calendar.getInstance();
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        int minute = cal.get(Calendar.MINUTE);
        JSONArray out = new JSONArray();
        int start = hour + (minute >= 30 ? 1 : 0); // round up to the next half hour
        try {
            if (start < 12) {
                out.put(block(start, 60, "Morning focus block — your most important task."));
                start += 60;
                out.put(block(start, 30, "Short break, then the next task."));
                start += 30;
            } else if (start < 17) {
                out.put(block(start, 60, "Afternoon work block."));
                start += 60;
                out.put(block(start, 30, "Break and regroup."));
                start += 30;
            } else if (start < 21) {
                out.put(block(start, 60, "Wrap up open items."));
                start += 60;
                out.put(block(start, 30, "Plan tomorrow, then free time."));
            } else {
                out.put(block(start, 30, "Wind down — put the day away."));
            }
        } catch (JSONException e) {
        }
        return out;
    }

    private static JSONObject block(int hour, int mins, String what) throws JSONException {
        return new JSONObject().put("hour", hour).put("mins", mins).put("what", what);
    }

    private static boolean isLeisure(String app) {
        for (String k : new String[]{"instagram", "tiktok", "youtube", "netflix", "facebook", "twitter", "x.com",
                "reddit", "game", "spotify", "netflix"}) {
            if (app.contains(k)) return true;
        }
        return false;
    }

    private static String humanize(long seconds) {
        if (seconds < 60) return "a moment";
        long mins = seconds / 60;
        if (mins < 60) return mins + " min";
        long hrs = mins / 60;
        mins = mins % 60;
        return hrs + "h " + (mins > 0 ? mins + "m" : "");
    }

    /** Hand the facts to the local model if one is set; otherwise return them as-is. */
    private static String phrase(String task, String facts) {
        Writer w = writer;
        if (w == null) return facts;
        try {
            String out = w.phrase(task, facts);
            return out == null || out.isEmpty() ? facts : out;
        } catch (Exception e) {
            return facts; // the rules are the floor: a model that fails never breaks the assistant
        }
    }
}
