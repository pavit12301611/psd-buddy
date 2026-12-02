package app.buddy.assistant;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The Smart Router (a chat's agent = "auto"). Picks the best AI to answer each message from every agent and provider
 * the user has connected — API keys, local models (Ollama, LM Studio, llama.cpp), and the free agents — by usage.
 *
 * Each message goes to whichever is healthiest: the least of its plan's/key's limits used wins, ties broken by the
 * user's priority order. When one reaches its limit — a rate_limit_event past the threshold, or a run that failed with
 * a rate-limit/overload error — it is set aside (for a few hours) and the next message goes to the next best. Local
 * models never run out, so an agent that can run one is always a fallback. The chat's own pick is what the router
 * falls back to when nothing else is healthy.
 *
 * This is the "multiple AIs, best by usage, auto-switch on limit" feature: Kiki isn't locked to one engine, and a
 * hit limit never blocks her — she just moves to the next best without the user doing anything.
 */
final class Router {
    /** The backend value that means "Smart Router picks". */
    static final String AUTO = "auto";

    /** Usage (percent) at/above which an agent is set aside until a successful run or its window resets. */
    private static final int EXHAUST_AT = 95;
    /** How long an agent set aside for a hit limit stays out (its window is usually hours; this is the safety net). */
    private static final long EXHAUST_WINDOW = 6 * 60 * 60 * 1000L;

    private static final String DEFAULT_ORDER = "opencode,claude,codex,agy,grok,copilot,pi";

    private Router() {
    }

    private static android.content.SharedPreferences sp(Context c) {
        return c.getSharedPreferences("router", Context.MODE_PRIVATE);
    }

    /** Whether Smart Router is on (Settings → Agents). Off: a chat on "auto" just uses its priority's first. */
    static boolean enabled(Context c) {
        return sp(c).getBoolean("on", true);
    }

    static void setEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean("on", on).apply();
    }

    /**
     * The user's priority order of agents, as they appear when several are healthy. Default: OpenCode (free, fast),
     * Claude Code, Codex, Antigravity, Grok, Copilot, Pi.
     */
    static List<String> priority(Context c) {
        List<String> out = new ArrayList<>();
        for (String s : sp(c).getString("order", DEFAULT_ORDER).split(",")) {
            String t = s.trim();
            if (!t.isEmpty() && Account.known(t)) out.add(t);
        }
        return out.isEmpty() ? new ArrayList<>(java.util.Arrays.asList(DEFAULT_ORDER.split(","))) : out;
    }

    static void setPriority(Context c, List<String> order) {
        sp(c).edit().putString("order", String.join(",", order)).apply();
    }

    /** An agent set aside (its limit was hit) is skipped for a while; a successful run or its window reset clears it. */
    static void exhaust(Context c, String agent) {
        if (agent == null || AUTO.equals(agent)) return;
        sp(c).edit().putLong("exhaust_" + agent, System.currentTimeMillis()).apply();
    }

    static void reset(Context c, String agent) {
        if (agent == null || AUTO.equals(agent)) return;
        sp(c).edit().remove("exhaust_" + agent).apply();
    }

    static boolean exhausted(Context c, String agent) {
        return sp(c).getLong("exhaust_" + agent, 0) > System.currentTimeMillis() - EXHAUST_WINDOW;
    }

    /**
     * Records a rate_limit_event for an agent: keeps Usage's warning, and past the threshold sets the agent aside so
     * the next message goes elsewhere. Returns the warning text to show, or null.
     */
    static String noteLimit(Context c, String agent, JSONObject ev) {
        String warn = Usage.onEvent(c, agent, ev);
        JSONObject info = ev.optJSONObject("rate_limit_info");
        JSONObject windows = info == null ? null : info.optJSONObject("unifiedWindows");
        if (windows != null) {
            for (String w : new String[]{"five_hour", "seven_day"}) {
                JSONObject o = windows.optJSONObject(w);
                if (o == null || !o.has("utilization")) continue;
                double u = o.optDouble("utilization", 0);
                int pct = (int) Math.round(u > 1 ? u : u * 100);
                if (pct >= EXHAUST_AT) exhaust(c, agent);
            }
        }
        return warn;
    }

    /** A run failed with a rate-limit/overload error: set the agent aside so the next message goes elsewhere. */
    static boolean looksLimited(String text) {
        return text != null && text.matches("(?i).*(rate.?limit|429|529|overloaded|too many requests|quota|free tier).*");
    }

    static void markFailed(Context c, String agent, String errorText) {
        if (agent == null || AUTO.equals(agent) || !looksLimited(errorText)) return;
        exhaust(c, agent);
    }

    /** A resolved pick: the agent to run this message and the model to pass to it. */
    static final class Pick {
        final String backend, model;
        Pick(String backend, String model) {
            this.backend = backend;
            this.model = model;
        }
    }

    /**
     * The best agent for this chat right now. A chat not on "auto" (or the router off) is left as it is. Otherwise:
     * skip agents that aren't installed/usable or are set aside; of the rest, the one with the least of its limits used
     * wins (unknown usage counts as healthy), ties broken by the priority order. Falls back to the priority's first,
     * then the chat's own backend.
     */
    static Pick route(Context c, Sessions.Session ses) {
        String own = ses.backend == null ? "" : ses.backend;
        if (!enabled(c) || !AUTO.equals(own)) return new Pick(own, Models.effective(ses));
        List<String> order = priority(c);
        String fallback = order.isEmpty() ? "opencode" : order.get(0);
        Pick best = null;
        int bestUsage = Integer.MAX_VALUE;
        for (String agent : order) { // priority order: the first with the least usage wins (ties keep the earlier one)
            if (!available(c, agent)) continue;
            if (exhausted(c, agent)) continue;
            int usage = Usage.peak(c, agent); // -1 when unknown: ranked as high (a known-low one wins) but still usable
            if (usage >= EXHAUST_AT) { // a window already at its limit: set aside and skip
                exhaust(c, agent);
                continue;
            }
            int rank = usage < 0 ? Integer.MAX_VALUE - 1 : usage; // unknown ranks just below a known-full one
            if (rank < bestUsage) {
                best = new Pick(agent, Models.agentDefault(agent));
                bestUsage = rank;
            }
        }
        if (best == null) { // nothing healthy: try the first available regardless, so the chat still runs
            for (String agent : order) if (available(c, agent)) {
                best = new Pick(agent, Models.agentDefault(agent));
                break;
            }
        }
        return best != null ? best : new Pick(fallback, Models.agentDefault(fallback));
    }

    /**
     * Whether an agent can run right now: installed, and either signed in, works free (OpenCode), or has a provider
     * or local model it can use.
     */
    private static boolean available(Context c, String agent) {
        if (!SetupState.installed(c, agent)) return false;
        if ("opencode".equals(agent)) return true; // its free models work without a sign-in
        if (SetupState.signedIn(c, agent)) return true;
        return !Providers.forAgent(agent).isEmpty(); // a key or local model saved for it
    }

    /**
     * The line to add to a chat when the router picked a different agent than last time, so the user sees why Kiki
     * moved (only when it actually switched — not on the first pick of a brand-new auto chat).
     */
    static String switchNote(Context c, String from, String to) {
        if (from == null || from.isEmpty() || from.equals(to)) return null;
        return c.getString(R.string.router_switched, Account.nameOf(from), Account.nameOf(to));
    }
}
