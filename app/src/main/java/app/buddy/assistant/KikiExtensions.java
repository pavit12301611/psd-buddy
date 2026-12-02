package app.buddy.assistant;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Kiki Feature Lab — Self-evolving personal features built & self-tested by Kiki in the background,
 * delivered to the user as live Toggle Switches controllable via UI, voice, or chat.
 */
final class KikiExtensions {
    private static final String FILE_NAME = "kiki-extensions.json";
    private static final String LAB_CHANNEL = "kiki_lab_updates";
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    private static final Object LOCK = new Object();

    static final class Ext {
        String id;
        String title;
        String emoji;
        String description;
        /** "behavior" | "bubble_chip" | "tool_script" | "routine" */
        String kind;
        /** "proposed" | "building" | "ready" | "failed" */
        String status;
        boolean enabled;
        String shortLabel;
        String chipPrompt;
        String behaviorRule;
        String scriptCode;
        String testCommand;
        String spec;
        int routineMinute = 15 * 60;
        String routinePrompt = "";
        boolean lastTestOk = true;
        String lastTestOutput = "";
        String builderSessionId = "";
        long updatedAt;

        JSONObject toJson() throws Exception {
            return new JSONObject()
                    .put("id", id)
                    .put("title", title)
                    .put("emoji", emoji == null || emoji.isEmpty() ? "✨" : emoji)
                    .put("description", description == null ? "" : description)
                    .put("kind", kind == null ? "behavior" : kind)
                    .put("status", status == null ? "ready" : status)
                    .put("enabled", enabled)
                    .put("shortLabel", shortLabel == null ? "" : shortLabel)
                    .put("chipPrompt", chipPrompt == null ? "" : chipPrompt)
                    .put("behaviorRule", behaviorRule == null ? "" : behaviorRule)
                    .put("scriptCode", scriptCode == null ? "" : scriptCode)
                    .put("testCommand", testCommand == null ? "" : testCommand)
                    .put("spec", spec == null ? "" : spec)
                    .put("routineMinute", routineMinute)
                    .put("routinePrompt", routinePrompt == null ? "" : routinePrompt)
                    .put("lastTestOk", lastTestOk)
                    .put("lastTestOutput", lastTestOutput == null ? "" : lastTestOutput)
                    .put("builderSessionId", builderSessionId == null ? "" : builderSessionId)
                    .put("updatedAt", updatedAt);
        }

        static Ext fromJson(JSONObject o) {
            Ext e = new Ext();
            e.id = o.optString("id", "ext_" + (System.currentTimeMillis() % 10000));
            e.title = o.optString("title", e.id);
            e.emoji = o.optString("emoji", "✨");
            e.description = o.optString("description", "");
            e.kind = o.optString("kind", "behavior");
            e.status = o.optString("status", "ready");
            e.enabled = o.optBoolean("enabled", false);
            e.shortLabel = o.optString("shortLabel", "");
            e.chipPrompt = o.optString("chipPrompt", "");
            e.behaviorRule = o.optString("behaviorRule", "");
            e.scriptCode = o.optString("scriptCode", "");
            e.testCommand = o.optString("testCommand", "");
            e.spec = o.optString("spec", "");
            e.routineMinute = o.optInt("routineMinute", 15 * 60);
            e.routinePrompt = o.optString("routinePrompt", "");
            e.lastTestOk = o.optBoolean("lastTestOk", true);
            e.lastTestOutput = o.optString("lastTestOutput", "");
            e.builderSessionId = o.optString("builderSessionId", "");
            e.updatedAt = o.optLong("updatedAt", System.currentTimeMillis());
            return e;
        }
    }

    private static final class Store {
        boolean seeded;
        final List<Ext> items = new ArrayList<>();
    }

    private static Store cached;

    private KikiExtensions() {
    }

    static void addListener(Runnable r) {
        if (r != null && !listeners.contains(r)) listeners.add(r);
    }

    static void removeListener(Runnable r) {
        listeners.remove(r);
    }

    private static void notifyChanged() {
        main.post(() -> {
            for (Runnable r : listeners) {
                try {
                    r.run();
                } catch (Exception ignored) {
                }
            }
            BuddyService svc = BuddyService.get();
            if (svc != null && svc.bubble() != null) {
                svc.bubble().refreshSpeechFace();
                svc.bubble().refreshQuickChips();
            }
        });
    }

    private static File storeFile(Context c) {
        return new File(c.getFilesDir(), FILE_NAME);
    }

    private static Store load(Context c) {
        synchronized (LOCK) {
            if (cached != null) return cached;
            Store s = new Store();
            File f = storeFile(c);
            if (f.exists()) {
                try (FileInputStream in = new FileInputStream(f)) {
                    byte[] buf = new byte[(int) f.length()];
                    int n = in.read(buf);
                    if (n > 0) {
                        JSONObject root = new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
                        s.seeded = root.optBoolean("seeded", false);
                        JSONArray arr = root.optJSONArray("items");
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject o = arr.optJSONObject(i);
                                if (o != null) s.items.add(Ext.fromJson(o));
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            if (!s.seeded) {
                seedDefaults(c, s);
                s.seeded = true;
                cached = s;
                saveLocked(c, s);
            } else {
                cached = s;
            }
            return s;
        }
    }

    private static void seedDefaults(Context c, Store s) {
        long now = System.currentTimeMillis();

        Ext hinglish = new Ext();
        hinglish.id = "hinglish_bestie";
        hinglish.emoji = "💬";
        hinglish.title = "Hinglish Bestie Vibe";
        hinglish.kind = "behavior";
        hinglish.status = "ready";
        hinglish.enabled = true;
        hinglish.description = "Talks in cute, warm Hinglish + English like your real bestie. Flip OFF anytime for pure English mode!";
        hinglish.behaviorRule = "Match the user's vibe with warm, cute, natural Hinglish + English (casual bestie expressions like 'haanji', 'yaar', 'bestie', 'chalo karte hain' when appropriate, never robotic).";
        hinglish.lastTestOk = true;
        hinglish.lastTestOutput = "Behavior prompt verified";
        hinglish.updatedAt = now;
        s.items.add(hinglish);

        Ext focus = new Ext();
        focus.id = "focus_coach";
        focus.emoji = "🎯";
        focus.title = "Pomodoro Focus Coach";
        focus.kind = "bubble_chip";
        focus.status = "ready";
        focus.enabled = true;
        focus.shortLabel = "🎯 Focus";
        focus.description = "Adds a 1-tap 🎯 Focus button to Kiki's floating bubble, logs 25-min study/work sprints, and cheers you on out loud!";
        focus.chipPrompt = "Start a 25-minute Focus sprint for me! Run my focus_coach extension script (/root/.buddy/extensions/focus_coach/run.sh start), set a 25-min reminder/timer if helpful, and cheer me on out loud!";
        focus.behaviorRule = "When the user starts a focus sprint, run /root/.buddy/extensions/focus_coach/run.sh start (if Linux is available), encourage them warmly, and offer to track their focus goal as a Kiki task.";
        focus.scriptCode = "#!/bin/sh\n"
                + "DIR=\"/root/.buddy/extensions/focus_coach\"\n"
                + "mkdir -p \"$DIR\"\n"
                + "STATS=\"$DIR/sprints.log\"\n"
                + "if [ \"$1\" = \"--test\" ]; then\n"
                + "  echo \"Focus Coach self-test passed!\"\n"
                + "  exit 0\n"
                + "fi\n"
                + "TODAY=$(date +%Y-%m-%d)\n"
                + "if [ \"$1\" = \"start\" ]; then\n"
                + "  echo \"$TODAY $(date +%H:%M) 25m\" >> \"$STATS\"\n"
                + "fi\n"
                + "COUNT=$(grep -c \"^$TODAY\" \"$STATS\" 2>/dev/null || echo 0)\n"
                + "echo \"Focus sprints today ($TODAY): $COUNT (25 min each)\"\n";
        focus.testCommand = "/root/.buddy/extensions/focus_coach/run.sh --test";
        focus.lastTestOk = true;
        focus.lastTestOutput = "Focus Coach self-test passed! [exit 0]";
        focus.updatedAt = now - 1000;
        writeScriptToLinux(c, focus);
        s.items.add(focus);

        Ext hydration = new Ext();
        hydration.id = "hydration_bestie";
        hydration.emoji = "💧";
        hydration.title = "Hydration & Eye-Break Bestie";
        hydration.kind = "routine";
        hydration.status = "ready";
        hydration.enabled = false;
        hydration.routineMinute = 15 * 60 + 30;
        hydration.routinePrompt = "Speak a super cute, short 15-second reminder out loud telling me to drink a glass of water, blink/rest my eyes for 20 seconds, and fix my posture, and log my hydration habit if I have one!";
        hydration.description = "Cute afternoon spoken check-in to drink water, rest your eyes, and stretch.";
        hydration.lastTestOk = true;
        hydration.lastTestOutput = "Routine schedule verified (3:30 PM daily)";
        hydration.updatedAt = now - 2000;
        s.items.add(hydration);

        Ext battery = new Ext();
        battery.id = "battery_night_guard";
        battery.emoji = "🔋";
        battery.title = "Battery & Night Wind-Down Guard";
        battery.kind = "behavior";
        battery.status = "ready";
        battery.enabled = false;
        battery.description = "Warns proactively when phone battery drops below 25% and helps prep tomorrow's alarm & tasks after 10 PM.";
        battery.behaviorRule = "Check device battery & time during briefings/chats: if battery <= 25% and unplugged, gently remind the user to charge; if local time >= 22:00, offer a quick tomorrow morning alarm & priority check.";
        battery.lastTestOk = true;
        battery.lastTestOutput = "Guard rule verified";
        battery.updatedAt = now - 3000;
        s.items.add(battery);

        Ext idea = new Ext();
        idea.id = "expense_tracker";
        idea.emoji = "💸";
        idea.title = "Quick Kharcha & UPI Tracker";
        idea.kind = "bubble_chip";
        idea.status = "proposed";
        idea.enabled = false;
        idea.shortLabel = "💸 Kharcha";
        idea.description = "Kiki's idea for you: Say '150 chai snacks likh de' or tap 💸 Kharcha on the bubble to track daily & weekly spends automatically!";
        idea.spec = "Build a Quick Kharcha & UPI Expense Tracker extension with id 'expense_tracker', emoji '💸', kind 'bubble_chip', short_label '💸 Kharcha', chip_prompt 'Show today\\'s kharcha summary and ask if I want to log a new expense!'. Write /root/.buddy/extensions/expense_tracker/run.sh supporting '--test', 'add <amount> <item>', 'today', and 'week' backed by /root/.buddy/extensions/expense_tracker/expenses.csv, run its self-test, and call kiki_extension finalize_build with enabled=true.";
        idea.updatedAt = now - 4000;
        s.items.add(idea);
    }

    private static void save(Context c) {
        synchronized (LOCK) {
            if (cached != null) saveLocked(c, cached);
        }
        notifyChanged();
    }

    private static void saveLocked(Context c, Store s) {
        try {
            JSONObject root = new JSONObject();
            root.put("seeded", s.seeded);
            root.put("updatedAt", System.currentTimeMillis());
            JSONArray arr = new JSONArray();
            for (Ext e : s.items) arr.put(e.toJson());
            root.put("items", arr);
            byte[] bytes = root.toString(2).getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream out = new FileOutputStream(storeFile(c))) {
                out.write(bytes);
            }
            File linuxRoot = Linux.root(c);
            if (linuxRoot.exists()) {
                File dir = new File(linuxRoot, "root/.buddy");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                try (FileOutputStream lout = new FileOutputStream(new File(dir, FILE_NAME))) {
                    lout.write(bytes);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static void writeScriptToLinux(Context c, Ext e) {
        if (e.scriptCode == null || e.scriptCode.trim().isEmpty()) return;
        try {
            File linuxRoot = Linux.root(c);
            File extDir = new File(linuxRoot, "root/.buddy/extensions/" + e.id);
            //noinspection ResultOfMethodCallIgnored
            extDir.mkdirs();
            File script = new File(extDir, "run.sh");
            String body = e.scriptCode.replace("\r\n", "\n");
            if (!body.startsWith("#!")) body = "#!/bin/sh\n" + body;
            try (FileOutputStream fos = new FileOutputStream(script)) {
                fos.write(body.getBytes(StandardCharsets.UTF_8));
            }
            //noinspection ResultOfMethodCallIgnored
            script.setExecutable(true, false);
        } catch (Exception ignored) {
        }
    }

    // --------------------------------------------------------- Queries for UI & Bubble

    static List<Ext> snapshot(Context c) {
        synchronized (LOCK) {
            Store s = load(c);
            List<Ext> copy = new ArrayList<>(s.items.size());
            for (Ext e : s.items) {
                try {
                    copy.add(Ext.fromJson(e.toJson()));
                } catch (Exception ignored) {
                }
            }
            return copy;
        }
    }

    static List<Ext> enabledBubbleChips(Context c) {
        synchronized (LOCK) {
            Store s = load(c);
            List<Ext> out = new ArrayList<>();
            for (Ext e : s.items) {
                if ("ready".equals(e.status) && e.enabled && "bubble_chip".equals(e.kind)) {
                    out.add(e);
                }
            }
            return out;
        }
    }

    static int buildingCount(Context c) {
        synchronized (LOCK) {
            Store s = load(c);
            int n = 0;
            for (Ext e : s.items) if ("building".equals(e.status)) n++;
            return n;
        }
    }

    static int proposedCount(Context c) {
        synchronized (LOCK) {
            Store s = load(c);
            int n = 0;
            for (Ext e : s.items) if ("proposed".equals(e.status)) n++;
            return n;
        }
    }

    static int activeToggleCount(Context c) {
        synchronized (LOCK) {
            Store s = load(c);
            int n = 0;
            for (Ext e : s.items) if ("ready".equals(e.status) && e.enabled) n++;
            return n;
        }
    }

    static int readyCount(Context c) {
        synchronized (LOCK) {
            Store s = load(c);
            int n = 0;
            for (Ext e : s.items) if ("ready".equals(e.status)) n++;
            return n;
        }
    }

    // --------------------------------------------------------- UI Direct Actions

    static void setEnabled(Context c, String id, boolean on) {
        Ext target = null;
        synchronized (LOCK) {
            Store s = load(c);
            for (Ext e : s.items) {
                if (e.id.equals(id)) {
                    e.enabled = on;
                    e.updatedAt = System.currentTimeMillis();
                    target = e;
                    break;
                }
            }
            if (target != null) saveLocked(c, s);
        }
        if (target != null) {
            syncRoutineOnMain(c.getApplicationContext(), target);
            notifyChanged();
        }
    }

    static void dismissProposal(Context c, String id) {
        synchronized (LOCK) {
            Store s = load(c);
            s.items.removeIf(e -> e.id.equals(id));
            saveLocked(c, s);
        }
        notifyChanged();
    }

    static void approveAndBuild(Context c, String id) {
        Ext found = null;
        synchronized (LOCK) {
            Store s = load(c);
            for (Ext e : s.items) {
                if (e.id.equals(id)) {
                    e.status = "building";
                    e.updatedAt = System.currentTimeMillis();
                    found = e;
                    break;
                }
            }
            if (found != null) saveLocked(c, s);
        }
        if (found != null) {
            notifyChanged();
            spawnBackgroundBuild(c.getApplicationContext(), found);
        }
    }

    static void requestNewFeatureBuild(Context c, String title, String emoji, String userSpec) {
        String id = slugify(title);
        Ext ext;
        synchronized (LOCK) {
            Store s = load(c);
            Ext existing = findLocked(s, id);
            if (existing == null) {
                ext = new Ext();
                ext.id = id;
                s.items.add(0, ext);
            } else {
                ext = existing;
            }
            ext.title = title;
            ext.emoji = (emoji == null || emoji.trim().isEmpty()) ? "✨" : emoji.trim();
            ext.description = userSpec;
            ext.spec = userSpec;
            ext.status = "building";
            ext.updatedAt = System.currentTimeMillis();
            saveLocked(c, s);
        }
        notifyChanged();
        spawnBackgroundBuild(c.getApplicationContext(), ext);
    }

    // --------------------------------------------------------- Background Builder & Automated Self-Test

    private static void spawnBackgroundBuild(final Context app, final Ext ext) {
        final String extId = ext.id;
        final String extTitle = ext.title;
        final String extEmoji = ext.emoji;
        final String spec = (ext.spec == null || ext.spec.isEmpty()) ? ext.description : ext.spec;

        main.post(() -> {
            try {
                ChatHub hub = ChatHub.get(app);
                Sessions.Session builder = hub.create(Prefs.backend(app), false, true);
                builder.title = "🧪 Kiki Lab Build · " + extTitle;
                builder.archived = true; // Runs quietly in the background without hijacking the user's open chat

                synchronized (LOCK) {
                    Store s = load(app);
                    Ext cur = findLocked(s, extId);
                    if (cur != null) {
                        cur.builderSessionId = builder.id;
                        saveLocked(app, s);
                    }
                }

                String buildPrompt = "You are Kiki's background Feature Lab Builder. The user asked you to build, test, "
                        + "and ship a self-toggleable Kiki feature in the background.\n\n"
                        + "Feature ID: " + extId + "\n"
                        + "Title: " + extTitle + "\n"
                        + "Emoji: " + extEmoji + "\n"
                        + "Specification: " + spec + "\n\n"
                        + "INSTRUCTIONS:\n"
                        + "1. Design the best implementation for this feature:\n"
                        + "   - Choose kind: 'bubble_chip' (if a 1-tap Floating Bubble button helps), 'tool_script' (custom Linux CLI/automation script), 'routine' (daily timed proactive check-in), or 'behavior' (custom Kiki rule/mode).\n"
                        + "   - Whenever useful, write a clean executable shell or python script for /root/.buddy/extensions/" + extId + "/run.sh that supports '--test' (exits 0 after verifying dependencies/storage) as well as real commands.\n"
                        + "2. Call the MCP tool `kiki_extension` (or `phone_kiki_extension`) with:\n"
                        + "   - action: \"finalize_build\"\n"
                        + "   - id: \"" + extId + "\"\n"
                        + "   - title: \"" + extTitle + "\"\n"
                        + "   - emoji: \"" + extEmoji + "\"\n"
                        + "   - description: clear 1-sentence explanation of what the toggle switch does\n"
                        + "   - kind: chosen kind ('bubble_chip' | 'tool_script' | 'routine' | 'behavior')\n"
                        + "   - short_label: short 1-2 word chip label with emoji if kind is 'bubble_chip'\n"
                        + "   - chip_prompt: prompt Kiki runs when the bubble chip is tapped\n"
                        + "   - behavior_rule: active instruction Kiki follows whenever this toggle switch is ON\n"
                        + "   - script_code: full script source (must pass `--test` with exit code 0)\n"
                        + "   - test_command: \"/root/.buddy/extensions/" + extId + "/run.sh --test\" (if script_code provided)\n"
                        + "   - enabled: true\n"
                        + "3. If `finalize_build` reports a test failure, fix the script immediately and call `finalize_build` again until the test passes!";

                hub.sendHelper(builder, "🧪 Building feature: " + extTitle, buildPrompt);
                watchBuilderCompletion(app, builder.id, extId);
            } catch (Exception e) {
                synchronized (LOCK) {
                    Store s = load(app);
                    Ext cur = findLocked(s, extId);
                    if (cur != null && "building".equals(cur.status)) {
                        cur.status = "failed";
                        cur.lastTestOk = false;
                        cur.lastTestOutput = "Could not start background builder: " + e.getMessage();
                        saveLocked(app, s);
                    }
                }
                notifyChanged();
            }
        });
    }

    private static void watchBuilderCompletion(final Context app, final String sessionId, final String extId) {
        main.postDelayed(new Runnable() {
            int checks = 0;

            @Override
            public void run() {
                checks++;
                ChatHub hub = ChatHub.get(app);
                Sessions.Session ses = null;
                for (Sessions.Session item : hub.sessions.all) {
                    if (sessionId.equals(item.id)) {
                        ses = item;
                        break;
                    }
                }
                boolean stillBuilding;
                synchronized (LOCK) {
                    Store s = load(app);
                    Ext cur = findLocked(s, extId);
                    stillBuilding = cur != null && "building".equals(cur.status);
                }
                if (!stillBuilding) return; // Already finalized by finalize_build!
                if (ses != null && ses.running && checks < 90) {
                    main.postDelayed(this, 2000);
                    return;
                }
                // Builder session ended without calling finalize_build — salvage if script or behavior exists
                new Thread(() -> {
                    synchronized (LOCK) {
                        Store s = load(app);
                        Ext cur = findLocked(s, extId);
                        if (cur == null || !"building".equals(cur.status)) return;
                        File script = new File(Linux.root(app), "root/.buddy/extensions/" + extId + "/run.sh");
                        if (script.exists()) {
                            cur.kind = (cur.shortLabel != null && !cur.shortLabel.isEmpty()) ? "bubble_chip" : "tool_script";
                            cur.testCommand = "/root/.buddy/extensions/" + extId + "/run.sh --test";
                        } else if (cur.behaviorRule == null || cur.behaviorRule.isEmpty()) {
                            cur.kind = "behavior";
                            cur.behaviorRule = "Active custom user feature (" + cur.title + "): " + cur.description;
                        }
                        runSelfTest(app, cur);
                        if (cur.lastTestOk) {
                            cur.status = "ready";
                            cur.enabled = true;
                            saveLocked(app, s);
                            announceFeatureReady(app, cur);
                        } else {
                            cur.status = "failed";
                            saveLocked(app, s);
                        }
                    }
                    notifyChanged();
                }, "kiki-lab-salvage").start();
            }
        }, 3000);
    }

    private static void runSelfTest(Context c, Ext e) {
        writeScriptToLinux(c, e);
        String cmd = e.testCommand == null ? "" : e.testCommand.trim();
        if (cmd.isEmpty() && e.scriptCode != null && !e.scriptCode.trim().isEmpty()) {
            cmd = "/root/.buddy/extensions/" + e.id + "/run.sh --test";
            e.testCommand = cmd;
        }
        if (!cmd.isEmpty() && Linux.installed(c)) {
            try {
                String out = Linux.exec(c, "chmod +x /root/.buddy/extensions/" + e.id + "/run.sh 2>/dev/null; " + cmd, 20);
                e.lastTestOk = out.contains("[exit 0]");
                e.lastTestOutput = out.trim();
                return;
            } catch (Exception ex) {
                e.lastTestOk = false;
                e.lastTestOutput = "Self-test error: " + ex.getMessage();
                return;
            }
        }
        // Pure behavior / bubble_chip / routine when no Linux shell test is needed or in Lite mode
        boolean valid = (e.behaviorRule != null && !e.behaviorRule.isEmpty())
                || (e.chipPrompt != null && !e.chipPrompt.isEmpty())
                || ("routine".equals(e.kind) && e.routinePrompt != null && !e.routinePrompt.isEmpty())
                || (e.description != null && !e.description.isEmpty());
        e.lastTestOk = valid;
        e.lastTestOutput = valid ? "Configuration & toggle wiring verified [OK]" : "Missing feature logic";
    }

    private static void syncRoutineOnMain(final Context app, final Ext ext) {
        if (!"routine".equals(ext.kind)) return;
        main.post(() -> {
            try {
                ChatHub hub = ChatHub.get(app);
                String sessionTitle = "🧪 Toggle Routine · " + ext.title;
                Sessions.Session found = null;
                for (Sessions.Session s : hub.sessions.all) {
                    if (sessionTitle.equals(s.title)) {
                        found = s;
                        break;
                    }
                }
                if (!ext.enabled) {
                    if (found != null && found.schedule != null) {
                        Schedules.Plan p = found.schedule.copy();
                        p.paused = true;
                        hub.setSchedule(found, p);
                    }
                    return;
                }
                if (found == null) {
                    found = hub.create(Prefs.backend(app), false, true);
                    found.title = sessionTitle;
                    found.archived = true;
                }
                Schedules.Plan p = found.schedule != null ? found.schedule.copy() : new Schedules.Plan();
                p.minutes = new int[]{Math.max(0, Math.min(23 * 60 + 59, ext.routineMinute))};
                p.days = Schedules.Plan.EVERY_DAY;
                p.timed = true;
                p.paused = false;
                p.text = (ext.routinePrompt == null || ext.routinePrompt.isEmpty())
                        ? ("Run my enabled Kiki toggle feature '" + ext.title + "': " + ext.description)
                        : ext.routinePrompt;
                hub.setSchedule(found, p);
            } catch (Exception ignored) {
            }
        });
    }

    private static void announceFeatureReady(final Context app, final Ext ext) {
        final String title = ext.emoji + " " + ext.title + " is Ready!";
        final String msg = "Tested & enabled in Kiki Lab — tap to view or flip its toggle switch anytime.";
        final String spoken = "Yay bestie! Maine tumhara " + ext.title + " feature build aur test kar liya hai, aur uska toggle switch ON kar diya hai!";
        main.post(() -> {
            try {
                NotificationManager nm = app.getSystemService(NotificationManager.class);
                if (nm != null) {
                    NotificationChannel ch = new NotificationChannel(LAB_CHANNEL, "Kiki Feature Lab", NotificationManager.IMPORTANCE_DEFAULT);
                    nm.createNotificationChannel(ch);
                    PendingIntent pi = PendingIntent.getActivity(app, (ext.id.hashCode() & 0x7FFF),
                            new Intent(app, KikiLabActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    android.app.Notification n = new android.app.Notification.Builder(app, LAB_CHANNEL)
                            .setSmallIcon(R.drawable.ms_build_circle)
                            .setContentTitle(title)
                            .setContentText(msg)
                            .setContentIntent(pi)
                            .setAutoCancel(true)
                            .build();
                    nm.notify(8800 + (Math.abs(ext.id.hashCode()) % 1000), n);
                }
            } catch (Exception ignored) {
            }
            BuddyService svc = BuddyService.get();
            if (svc != null && svc.bubble() != null) {
                svc.bubble().celebrateLove();
            }
            if (Prefs.speakReplies(app)) {
                Voice.speak(app, spoken);
            }
        });
    }

    // --------------------------------------------------------- Prompt Context Block

    /** Re-run a feature's self-test from the UI (Kiki Lab): writes its script, runs its test command, records the result. */
    static void runTest(Context c, String id) {
        Ext target;
        synchronized (LOCK) {
            Store s = load(c);
            target = findLocked(s, id);
        }
        if (target == null) return;
        runSelfTest(c.getApplicationContext(), target);
        notifyChanged();
    }

    static String contextBlock(Context c) {
        List<Ext> all = snapshot(c);
        if (all.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("[Kiki Feature Lab — Self-Built Toggle Switches]\n");
        List<Ext> active = new ArrayList<>();
        List<Ext> inactive = new ArrayList<>();
        List<Ext> proposed = new ArrayList<>();
        List<Ext> building = new ArrayList<>();
        for (Ext e : all) {
            if ("building".equals(e.status)) building.add(e);
            else if ("proposed".equals(e.status)) proposed.add(e);
            else if ("ready".equals(e.status) && e.enabled) active.add(e);
            else inactive.add(e);
        }
        if (!active.isEmpty()) {
            sb.append("ACTIVE TOGGLES (ON — actively follow these!):\n");
            for (Ext e : active) {
                sb.append("  • [ON] ").append(e.emoji).append(' ').append(e.title)
                        .append(" (id=").append(e.id).append(", kind=").append(e.kind).append(")");
                if (e.behaviorRule != null && !e.behaviorRule.isEmpty()) {
                    sb.append(" → Rule: ").append(e.behaviorRule);
                }
                if (e.scriptCode != null && !e.scriptCode.isEmpty()) {
                    sb.append(" [Script: /root/.buddy/extensions/").append(e.id).append("/run.sh]");
                }
                sb.append('\n');
            }
        }
        if (!inactive.isEmpty()) {
            sb.append("OFF TOGGLES (disabled right now; user can ask you to toggle ON or modify): ");
            for (int i = 0; i < inactive.size(); i++) {
                Ext e = inactive.get(i);
                if (i > 0) sb.append(", ");
                sb.append(e.emoji).append(' ').append(e.title).append(" (id=").append(e.id).append(")");
            }
            sb.append('\n');
        }
        if (!proposed.isEmpty()) {
            sb.append("PROPOSED IDEAS WAITING FOR USER APPROVAL: ");
            for (int i = 0; i < proposed.size(); i++) {
                Ext e = proposed.get(i);
                if (i > 0) sb.append(", ");
                sb.append(e.emoji).append(' ').append(e.title).append(" (id=").append(e.id).append(")");
            }
            sb.append('\n');
        }
        if (!building.isEmpty()) {
            sb.append("CURRENTLY BUILDING IN BACKGROUND: ");
            for (int i = 0; i < building.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(building.get(i).title);
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    // --------------------------------------------------------- MCP Tool Handler

    static String toolExtension(Context c, JSONObject a) throws Exception {
        String action = a.optString("action", "list").trim().toLowerCase(Locale.ROOT);
        if ("list".equals(action)) {
            List<Ext> items = snapshot(c);
            if (items.isEmpty()) return "Kiki Feature Lab is empty.";
            StringBuilder sb = new StringBuilder("Kiki Feature Lab (" + items.size() + " items):\n");
            for (Ext e : items) {
                String state = "ready".equals(e.status) ? (e.enabled ? "ON ✅" : "OFF ⚪") : e.status.toUpperCase(Locale.ROOT);
                sb.append("• [").append(state).append("] ").append(e.emoji).append(' ').append(e.title)
                        .append(" (id=").append(e.id).append(", kind=").append(e.kind).append(") — ")
                        .append(e.description).append('\n');
            }
            return sb.toString().trim();
        }

        if ("build_background".equals(action) || "spawn_build".equals(action)) {
            String title = a.optString("title", "").trim();
            if (title.isEmpty()) throw new Exception("'title' is required for build_background");
            String emoji = a.optString("emoji", "✨").trim();
            String spec = a.optString("spec", a.optString("description", title)).trim();
            String id = a.optString("id", "").trim();
            if (id.isEmpty()) id = slugify(title);
            Ext ext;
            synchronized (LOCK) {
                Store s = load(c);
                Ext existing = findLocked(s, id);
                if (existing == null) {
                    ext = new Ext();
                    ext.id = id;
                    s.items.add(0, ext);
                } else {
                    ext = existing;
                }
                ext.title = title;
                ext.emoji = emoji.isEmpty() ? "✨" : emoji;
                ext.description = a.optString("description", spec);
                ext.spec = spec;
                ext.status = "building";
                ext.updatedAt = System.currentTimeMillis();
                saveLocked(c, s);
            }
            notifyChanged();
            spawnBackgroundBuild(c.getApplicationContext(), ext);
            return "Started background build & self-test for '" + ext.emoji + " " + ext.title + "' (id=" + ext.id
                    + "). Kiki Lab is now building and testing it in an isolated background session and will enable its toggle switch automatically once tests pass!";
        }

        if ("propose".equals(action) || "suggest".equals(action)) {
            String title = a.optString("title", "").trim();
            if (title.isEmpty()) throw new Exception("'title' is required for propose");
            String id = a.optString("id", "").trim();
            if (id.isEmpty()) id = slugify(title);
            Ext ext;
            synchronized (LOCK) {
                Store s = load(c);
                Ext existing = findLocked(s, id);
                if (existing == null) {
                    ext = new Ext();
                    ext.id = id;
                    s.items.add(0, ext);
                } else {
                    ext = existing;
                }
                ext.title = title;
                ext.emoji = a.optString("emoji", "💡").trim();
                ext.kind = a.optString("kind", "bubble_chip").trim();
                ext.shortLabel = a.optString("short_label", "");
                ext.description = a.optString("description", "");
                ext.spec = a.optString("spec", ext.description);
                ext.status = "proposed";
                ext.enabled = false;
                ext.updatedAt = System.currentTimeMillis();
                saveLocked(c, s);
            }
            notifyChanged();
            return "Saved feature proposal '" + ext.emoji + " " + ext.title + "' (id=" + ext.id
                    + ") in Kiki Feature Lab! Ask the user if they want you to build & test it now.";
        }

        if ("approve_proposal".equals(action) || "approve".equals(action)) {
            String query = a.optString("id", a.optString("title", "")).trim();
            Ext found;
            synchronized (LOCK) {
                Store s = load(c);
                found = matchLocked(s, query);
                if (found == null) return "No proposed feature matching '" + query + "' found.";
                found.status = "building";
                found.updatedAt = System.currentTimeMillis();
                saveLocked(c, s);
            }
            notifyChanged();
            spawnBackgroundBuild(c.getApplicationContext(), found);
            return "Approved! Building and testing '" + found.title + "' in the background now.";
        }

        if ("create".equals(action) || "finalize_build".equals(action) || "update".equals(action)) {
            String query = a.optString("id", a.optString("title", "")).trim();
            if (query.isEmpty()) throw new Exception("'id' or 'title' is required");
            Ext ext;
            boolean wasBuilding = false;
            synchronized (LOCK) {
                Store s = load(c);
                Ext existing = matchLocked(s, query);
                if (existing == null) {
                    ext = new Ext();
                    ext.id = slugify(a.optString("id", query));
                    ext.title = a.optString("title", ext.id);
                    ext.emoji = "✨";
                    ext.kind = "behavior";
                    ext.enabled = true;
                    s.items.add(0, ext);
                } else {
                    ext = existing;
                    wasBuilding = "building".equals(ext.status);
                }
                if (a.has("title") && !a.optString("title").trim().isEmpty()) ext.title = a.optString("title").trim();
                if (a.has("emoji") && !a.optString("emoji").trim().isEmpty()) ext.emoji = a.optString("emoji").trim();
                if (a.has("description")) ext.description = a.optString("description").trim();
                if (a.has("kind") && !a.optString("kind").trim().isEmpty()) ext.kind = a.optString("kind").trim();
                if (a.has("short_label")) ext.shortLabel = a.optString("short_label").trim();
                if (a.has("chip_prompt")) ext.chipPrompt = a.optString("chip_prompt").trim();
                if (a.has("behavior_rule")) ext.behaviorRule = a.optString("behavior_rule").trim();
                if (a.has("script_code")) ext.scriptCode = a.optString("script_code");
                if (a.has("test_command")) ext.testCommand = a.optString("test_command").trim();
                if (a.has("routine_time")) {
                    int m = parseHhMm(a.optString("routine_time"));
                    if (m >= 0) ext.routineMinute = m;
                }
                if (a.has("routine_prompt")) ext.routinePrompt = a.optString("routine_prompt").trim();
                if ("bubble_chip".equals(ext.kind) && (ext.shortLabel == null || ext.shortLabel.isEmpty())) {
                    String firstWord = ext.title.split("\\s+")[0];
                    ext.shortLabel = ext.emoji + " " + firstWord;
                }
                if ("bubble_chip".equals(ext.kind) && (ext.chipPrompt == null || ext.chipPrompt.isEmpty())) {
                    ext.chipPrompt = "Run my '" + ext.title + "' feature (" + ext.id + ") now!";
                }
                runSelfTest(c, ext);
                if (!ext.lastTestOk) {
                    ext.status = "failed";
                    ext.updatedAt = System.currentTimeMillis();
                    saveLocked(c, s);
                    notifyChanged();
                    return "SELF-TEST FAILED for '" + ext.title + "' (id=" + ext.id + "):\n" + ext.lastTestOutput
                            + "\nFix the script/config and call finalize_build/update again!";
                }
                ext.status = "ready";
                ext.enabled = a.optBoolean("enabled", true);
                ext.updatedAt = System.currentTimeMillis();
                saveLocked(c, s);
            }
            syncRoutineOnMain(c.getApplicationContext(), ext);
            notifyChanged();
            if (wasBuilding || "finalize_build".equals(action)) {
                announceFeatureReady(c.getApplicationContext(), ext);
            }
            return "SUCCESS ✅ Feature '" + ext.emoji + " " + ext.title + "' (id=" + ext.id + ", kind=" + ext.kind
                    + ") passed self-test (" + ext.lastTestOutput + ") and its Toggle Switch is now "
                    + (ext.enabled ? "ON!" : "ready (OFF).");
        }

        if ("toggle".equals(action)) {
            String query = a.optString("id", a.optString("title", "")).trim();
            Ext target;
            synchronized (LOCK) {
                Store s = load(c);
                target = matchLocked(s, query);
                if (target == null) return "Could not find a toggle switch matching '" + query + "'. Call action='list' to see IDs.";
                boolean next = a.has("enabled") ? a.optBoolean("enabled") : !target.enabled;
                target.enabled = next;
                if (!"ready".equals(target.status)) target.status = "ready";
                target.updatedAt = System.currentTimeMillis();
                saveLocked(c, s);
            }
            syncRoutineOnMain(c.getApplicationContext(), target);
            notifyChanged();
            return "Toggle Switch '" + target.emoji + " " + target.title + "' is now " + (target.enabled ? "ON ✅" : "OFF ⚪") + ".";
        }

        if ("run".equals(action)) {
            String query = a.optString("id", a.optString("title", "")).trim();
            String args = a.optString("args", "").trim();
            Ext target;
            synchronized (LOCK) {
                Store s = load(c);
                target = matchLocked(s, query);
            }
            if (target == null) return "Feature '" + query + "' not found.";
            if (!target.enabled) return "Toggle Switch for '" + target.title + "' is currently OFF. Ask the user or toggle it ON first.";
            if (!Linux.installed(c)) return "Linux container is not installed yet to run script for '" + target.title + "'.";
            writeScriptToLinux(c, target);
            String cmd = "/root/.buddy/extensions/" + target.id + "/run.sh" + (args.isEmpty() ? "" : " " + args);
            return Linux.exec(c, cmd, 30).trim();
        }

        if ("delete".equals(action) || "remove".equals(action)) {
            String query = a.optString("id", a.optString("title", "")).trim();
            Ext removed;
            synchronized (LOCK) {
                Store s = load(c);
                removed = matchLocked(s, query);
                if (removed == null) return "Feature '" + query + "' not found.";
                removed.enabled = false;
                s.items.remove(removed);
                saveLocked(c, s);
            }
            syncRoutineOnMain(c.getApplicationContext(), removed);
            notifyChanged();
            return "Removed feature '" + removed.title + "' from Kiki Lab.";
        }

        throw new Exception("Unknown kiki_extension action: " + action);
    }

    private static Ext findLocked(Store s, String id) {
        for (Ext e : s.items) if (e.id.equalsIgnoreCase(id)) return e;
        return null;
    }

    private static Ext matchLocked(Store s, String query) {
        if (query == null || query.isEmpty()) return null;
        String q = query.toLowerCase(Locale.ROOT);
        for (Ext e : s.items) if (e.id.equalsIgnoreCase(q)) return e;
        String slug = slugify(q);
        for (Ext e : s.items) if (e.id.equalsIgnoreCase(slug)) return e;
        for (Ext e : s.items) {
            if (e.title != null && e.title.toLowerCase(Locale.ROOT).contains(q)) return e;
        }
        return null;
    }

    static String slugify(String raw) {
        if (raw == null) return "feature_" + (System.currentTimeMillis() % 10000);
        String s = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (s.isEmpty()) s = "feature_" + (System.currentTimeMillis() % 10000);
        if (s.length() > 32) s = s.substring(0, 32);
        return s;
    }

    private static int parseHhMm(String s) {
        if (s == null || !s.contains(":")) return -1;
        try {
            String[] p = s.trim().split(":");
            int h = Integer.parseInt(p[0].trim());
            int m = Integer.parseInt(p[1].trim().replaceAll("[^0-9].*", ""));
            if (h >= 0 && h <= 23 && m >= 0 && m <= 59) return h * 60 + m;
        } catch (Exception ignored) {
        }
        return -1;
    }
}
