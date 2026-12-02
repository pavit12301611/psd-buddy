package app.buddy.assistant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Kiki's persistent personal-assistant & best-friend companion store:
 * - Memories about the user (profile, people, preferences, goals, notes) remembered across every chat
 * - Personal tasks / follow-ups with due dates & priority
 * - Daily habits & routine streaks with automatic streak calculation
 * Saved in app storage (files/kiki-companion.json) and mirrored into Linux (/root/.buddy/kiki-companion.json).
 */
final class KikiCompanion {
    private static final String FILE = "kiki-companion.json";
    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    static final class Memory {
        String category; // profile, people, preferences, goals, notes
        String key;
        String value;
        long updatedAt;

        JSONObject toJson() throws Exception {
            return new JSONObject()
                    .put("category", category)
                    .put("key", key)
                    .put("value", value)
                    .put("updatedAt", updatedAt);
        }

        static Memory of(JSONObject o) {
            if (o == null) return null;
            String k = o.optString("key").trim(), v = o.optString("value").trim();
            if (k.isEmpty() || v.isEmpty()) return null;
            Memory m = new Memory();
            m.category = normCategory(o.optString("category", "notes"));
            m.key = k;
            m.value = v;
            m.updatedAt = o.optLong("updatedAt", System.currentTimeMillis());
            return m;
        }
    }

    static final class Task {
        String id;
        String title;
        String due;      // "", "YYYY-MM-DD" or "YYYY-MM-DD HH:mm"
        String priority; // "high", "normal", "low"
        String notes;
        boolean done;
        long createdAt;
        long completedAt;

        JSONObject toJson() throws Exception {
            return new JSONObject()
                    .put("id", id)
                    .put("title", title)
                    .put("due", due == null ? "" : due)
                    .put("priority", priority == null ? "normal" : priority)
                    .put("notes", notes == null ? "" : notes)
                    .put("done", done)
                    .put("createdAt", createdAt)
                    .put("completedAt", completedAt);
        }

        static Task of(JSONObject o) {
            if (o == null || o.optString("title").trim().isEmpty()) return null;
            Task t = new Task();
            t.id = o.optString("id", shortId());
            t.title = o.optString("title").trim();
            t.due = o.optString("due", "").trim();
            t.priority = normPriority(o.optString("priority", "normal"));
            t.notes = o.optString("notes", "").trim();
            t.done = o.optBoolean("done", false);
            t.createdAt = o.optLong("createdAt", System.currentTimeMillis());
            t.completedAt = o.optLong("completedAt", 0);
            return t;
        }
    }

    static final class Habit {
        String id;
        String name;
        String emoji;
        String targetTime; // optional "HH:mm"
        final Set<String> days = new LinkedHashSet<>(); // "YYYY-MM-DD"

        boolean doneToday() {
            return days.contains(todayKey());
        }

        int currentStreak() {
            if (days.isEmpty()) return 0;
            Calendar cal = Calendar.getInstance();
            String today = dayKey(cal);
            if (!days.contains(today)) {
                cal.add(Calendar.DAY_OF_YEAR, -1);
                if (!days.contains(dayKey(cal))) return 0;
            }
            int streak = 0;
            while (days.contains(dayKey(cal))) {
                streak++;
                cal.add(Calendar.DAY_OF_YEAR, -1);
            }
            return streak;
        }

        int bestStreak() {
            if (days.isEmpty()) return 0;
            List<String> sorted = new ArrayList<>(days);
            Collections.sort(sorted);
            int best = 1, cur = 1;
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
            for (int i = 1; i < sorted.size(); i++) {
                try {
                    Date prev = fmt.parse(sorted.get(i - 1));
                    Date next = fmt.parse(sorted.get(i));
                    if (prev != null && next != null) {
                        long diffDays = Math.round((next.getTime() - prev.getTime()) / 86_400_000.0);
                        if (diffDays == 1) {
                            cur++;
                            if (cur > best) best = cur;
                            continue;
                        }
                    }
                } catch (Exception ignored) {
                }
                cur = 1;
            }
            return Math.max(best, currentStreak());
        }

        JSONObject toJson() throws Exception {
            JSONArray arr = new JSONArray();
            for (String d : days) arr.put(d);
            return new JSONObject()
                    .put("id", id)
                    .put("name", name)
                    .put("emoji", emoji == null || emoji.isEmpty() ? "✨" : emoji)
                    .put("targetTime", targetTime == null ? "" : targetTime)
                    .put("days", arr);
        }

        static Habit of(JSONObject o) {
            if (o == null || o.optString("name").trim().isEmpty()) return null;
            Habit h = new Habit();
            h.id = o.optString("id", shortId());
            h.name = o.optString("name").trim();
            h.emoji = o.optString("emoji", "✨").trim();
            if (h.emoji.isEmpty()) h.emoji = "✨";
            h.targetTime = o.optString("targetTime", "").trim();
            JSONArray arr = o.optJSONArray("days");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String d = arr.optString(i).trim();
                    if (!d.isEmpty()) h.days.add(d);
                }
            }
            return h;
        }
    }

    static final class State {
        final List<Memory> memories = new ArrayList<>();
        final List<Task> tasks = new ArrayList<>();
        final List<Habit> habits = new ArrayList<>();
    }

    private static State cached;

    private KikiCompanion() {
    }

    static void addListener(Runnable r) {
        LISTENERS.add(r);
    }

    static void removeListener(Runnable r) {
        LISTENERS.remove(r);
    }

    private static void notifyListeners() {
        for (Runnable r : LISTENERS) MAIN.post(r);
    }

    static State load(Context c) {
        synchronized (LOCK) {
            if (cached != null) return cached;
            State s = new State();
            File f = new File(c.getFilesDir(), FILE);
            if (f.isFile()) {
                try (FileInputStream in = new FileInputStream(f)) {
                    byte[] buf = new byte[(int) Math.min(f.length(), 2 * 1024 * 1024)];
                    int n = in.read(buf);
                    if (n > 0) {
                        JSONObject root = new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
                        JSONArray mems = root.optJSONArray("memories");
                        if (mems != null) for (int i = 0; i < mems.length(); i++) {
                            Memory m = Memory.of(mems.optJSONObject(i));
                            if (m != null) s.memories.add(m);
                        }
                        JSONArray tks = root.optJSONArray("tasks");
                        if (tks != null) for (int i = 0; i < tks.length(); i++) {
                            Task t = Task.of(tks.optJSONObject(i));
                            if (t != null) s.tasks.add(t);
                        }
                        JSONArray hbs = root.optJSONArray("habits");
                        if (hbs != null) for (int i = 0; i < hbs.length(); i++) {
                            Habit h = Habit.of(hbs.optJSONObject(i));
                            if (h != null) s.habits.add(h);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            cached = s;
            return s;
        }
    }

    static void save(Context c) {
        String jsonText;
        synchronized (LOCK) {
            State s = load(c);
            try {
                JSONObject root = new JSONObject();
                JSONArray mems = new JSONArray();
                for (Memory m : s.memories) mems.put(m.toJson());
                JSONArray tks = new JSONArray();
                for (Task t : s.tasks) tks.put(t.toJson());
                JSONArray hbs = new JSONArray();
                for (Habit h : s.habits) hbs.put(h.toJson());
                root.put("memories", mems).put("tasks", tks).put("habits", hbs)
                        .put("updatedAt", System.currentTimeMillis());
                jsonText = root.toString(2);
                File f = new File(c.getFilesDir(), FILE);
                File tmp = new File(c.getFilesDir(), FILE + ".tmp");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(jsonText.getBytes(StandardCharsets.UTF_8));
                }
                tmp.renameTo(f);
            } catch (Exception e) {
                return;
            }
        }
        try {
            if (Linux.installed(c)) {
                File linuxCopy = new File(Linux.root(c), "root/.buddy/kiki-companion.json");
                linuxCopy.getParentFile().mkdirs();
                try (FileOutputStream out = new FileOutputStream(linuxCopy)) {
                    out.write(jsonText.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception ignored) {
        }
        notifyListeners();
    }

    // ------------------------------------------------------------- Memories

    static String remember(Context c, String category, String key, String value) {
        key = key == null ? "" : key.trim();
        value = value == null ? "" : value.trim();
        if (key.isEmpty() || value.isEmpty()) return "Provide both key and value to remember.";
        String cat = normCategory(category);
        synchronized (LOCK) {
            State s = load(c);
            for (Memory m : s.memories) {
                if (m.key.equalsIgnoreCase(key)) {
                    m.category = cat;
                    m.value = value;
                    m.updatedAt = System.currentTimeMillis();
                    save(c);
                    return "Updated in Kiki's memory [" + cat + "] " + m.key + ": " + m.value;
                }
            }
            if (s.memories.size() >= 100) s.memories.remove(0);
            Memory m = new Memory();
            m.category = cat;
            m.key = key;
            m.value = value;
            m.updatedAt = System.currentTimeMillis();
            s.memories.add(m);
            save(c);
            return "Saved to Kiki's memory [" + cat + "] " + key + ": " + value;
        }
    }

    static String forget(Context c, String key) {
        String q = key == null ? "" : key.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return "Provide the memory key to forget.";
        synchronized (LOCK) {
            State s = load(c);
            for (int i = 0; i < s.memories.size(); i++) {
                Memory m = s.memories.get(i);
                if (m.key.equalsIgnoreCase(key.trim()) || m.key.toLowerCase(Locale.ROOT).contains(q)) {
                    s.memories.remove(i);
                    save(c);
                    return "Forgot memory \"" + m.key + "\".";
                }
            }
        }
        return "No saved memory matched \"" + key + "\".";
    }

    static String formatMemories(Context c, String category) {
        String filter = category == null || category.trim().isEmpty() ? "" : normCategory(category);
        synchronized (LOCK) {
            State s = load(c);
            if (s.memories.isEmpty()) return "Kiki has no saved personal memories yet. Use action=\"remember\" to save facts about the user (name, schedule, friends, preferences, goals).";
            StringBuilder b = new StringBuilder("Kiki's saved memories:");
            int shown = 0;
            for (Memory m : s.memories) {
                if (!filter.isEmpty() && !filter.equals(m.category)) continue;
                b.append("\n- [").append(m.category).append("] ").append(m.key).append(": ").append(m.value);
                shown++;
            }
            return shown == 0 ? "No memories in category \"" + filter + "\"." : b.toString();
        }
    }

    static List<Memory> memoriesSnapshot(Context c) {
        synchronized (LOCK) {
            return new ArrayList<>(load(c).memories);
        }
    }

    // ------------------------------------------------------------- Tasks

    static Task addTask(Context c, String title, String due, String priority, String notes) {
        title = title == null ? "" : title.trim();
        if (title.isEmpty()) return null;
        synchronized (LOCK) {
            State s = load(c);
            Task t = new Task();
            t.id = shortId();
            t.title = title;
            t.due = due == null ? "" : due.trim();
            t.priority = normPriority(priority);
            t.notes = notes == null ? "" : notes.trim();
            t.done = false;
            t.createdAt = System.currentTimeMillis();
            s.tasks.add(0, t);
            while (s.tasks.size() > 200) s.tasks.remove(s.tasks.size() - 1);
            save(c);
            return t;
        }
    }

    static String setTaskDone(Context c, String idOrTitle, boolean done) {
        synchronized (LOCK) {
            Task t = findTaskLocked(load(c), idOrTitle);
            if (t == null) return "Couldn't find task matching \"" + idOrTitle + "\".";
            t.done = done;
            t.completedAt = done ? System.currentTimeMillis() : 0;
            save(c);
            return (done ? "Completed task [" : "Reopened task [") + t.id + "] " + t.title;
        }
    }

    static String deleteTask(Context c, String idOrTitle) {
        synchronized (LOCK) {
            State s = load(c);
            Task t = findTaskLocked(s, idOrTitle);
            if (t == null) return "Couldn't find task matching \"" + idOrTitle + "\".";
            s.tasks.remove(t);
            save(c);
            return "Deleted task [" + t.id + "] " + t.title;
        }
    }

    private static Task findTaskLocked(State s, String idOrTitle) {
        String q = idOrTitle == null ? "" : idOrTitle.trim();
        if (q.isEmpty()) return null;
        for (Task t : s.tasks) if (t.id.equalsIgnoreCase(q)) return t;
        String ql = q.toLowerCase(Locale.ROOT);
        for (Task t : s.tasks) if (!t.done && t.title.toLowerCase(Locale.ROOT).contains(ql)) return t;
        for (Task t : s.tasks) if (t.title.toLowerCase(Locale.ROOT).contains(ql)) return t;
        return null;
    }

    static String formatTasks(Context c, boolean includeDone) {
        String today = todayKey();
        synchronized (LOCK) {
            State s = load(c);
            StringBuilder b = new StringBuilder();
            int count = 0;
            for (Task t : s.tasks) {
                if (!includeDone && t.done) continue;
                count++;
                b.append("\n- [").append(t.id).append("] ").append(t.done ? "✅ " : "⬜ ").append(t.title);
                if ("high".equals(t.priority)) b.append(" (HIGH)");
                else if ("low".equals(t.priority)) b.append(" (low)");
                if (t.due != null && !t.due.isEmpty()) {
                    b.append(" · due ").append(t.due);
                    if (!t.done && t.due.length() >= 10 && t.due.substring(0, 10).compareTo(today) < 0) {
                        b.append(" [OVERDUE]");
                    } else if (!t.done && t.due.startsWith(today)) {
                        b.append(" [TODAY]");
                    }
                }
                if (t.notes != null && !t.notes.isEmpty()) b.append(" — ").append(t.notes);
            }
            return count == 0 ? (includeDone ? "No tasks saved yet." : "All caught up — no open tasks!")
                    : "Tasks (" + count + "):" + b;
        }
    }

    static List<Task> tasksSnapshot(Context c) {
        synchronized (LOCK) {
            return new ArrayList<>(load(c).tasks);
        }
    }

    static int openTaskCount(Context c) {
        synchronized (LOCK) {
            int n = 0;
            for (Task t : load(c).tasks) if (!t.done) n++;
            return n;
        }
    }

    // ------------------------------------------------------------- Habits & Streaks

    static Habit addHabit(Context c, String name, String emoji, String targetTime) {
        name = name == null ? "" : name.trim();
        if (name.isEmpty()) return null;
        synchronized (LOCK) {
            State s = load(c);
            for (Habit existing : s.habits) {
                if (existing.name.equalsIgnoreCase(name)) {
                    if (emoji != null && !emoji.trim().isEmpty()) existing.emoji = emoji.trim();
                    if (targetTime != null && !targetTime.trim().isEmpty()) existing.targetTime = targetTime.trim();
                    save(c);
                    return existing;
                }
            }
            Habit h = new Habit();
            h.id = shortId();
            h.name = name;
            h.emoji = emoji == null || emoji.trim().isEmpty() ? "✨" : emoji.trim();
            h.targetTime = targetTime == null ? "" : targetTime.trim();
            s.habits.add(h);
            save(c);
            return h;
        }
    }

    static String checkHabit(Context c, String idOrName, boolean doneToday) {
        synchronized (LOCK) {
            State s = load(c);
            Habit h = findHabitLocked(s, idOrName);
            if (h == null) return "Couldn't find habit matching \"" + idOrName + "\".";
            String today = todayKey();
            if (doneToday) h.days.add(today);
            else h.days.remove(today);
            save(c);
            int streak = h.currentStreak();
            return doneToday
                    ? h.emoji + " Checked in \"" + h.name + "\" for today! Current streak: " + streak + " day" + (streak == 1 ? "" : "s") + " (best: " + h.bestStreak() + ")."
                    : "Unchecked \"" + h.name + "\" for today (streak: " + streak + "d).";
        }
    }

    static String deleteHabit(Context c, String idOrName) {
        synchronized (LOCK) {
            State s = load(c);
            Habit h = findHabitLocked(s, idOrName);
            if (h == null) return "Couldn't find habit matching \"" + idOrName + "\".";
            s.habits.remove(h);
            save(c);
            return "Removed habit \"" + h.name + "\".";
        }
    }

    private static Habit findHabitLocked(State s, String idOrName) {
        String q = idOrName == null ? "" : idOrName.trim();
        if (q.isEmpty()) return null;
        for (Habit h : s.habits) if (h.id.equalsIgnoreCase(q)) return h;
        String ql = q.toLowerCase(Locale.ROOT);
        for (Habit h : s.habits) if (h.name.toLowerCase(Locale.ROOT).contains(ql)) return h;
        return null;
    }

    static String formatHabits(Context c) {
        synchronized (LOCK) {
            State s = load(c);
            if (s.habits.isEmpty()) return "No daily habits tracked yet. Use action=\"add\" to track routines like Hydration, Workout, Study, or Sleep.";
            StringBuilder b = new StringBuilder("Daily habits (" + todayKey() + "):");
            for (Habit h : s.habits) {
                boolean done = h.doneToday();
                int streak = h.currentStreak();
                b.append("\n- [").append(h.id).append("] ").append(done ? "✅ " : "⬜ ")
                        .append(h.emoji).append(" ").append(h.name);
                if (h.targetTime != null && !h.targetTime.isEmpty()) b.append(" (@ ").append(h.targetTime).append(")");
                b.append(" · streak: ").append(streak).append("d (best ").append(h.bestStreak()).append("d)");
            }
            return b.toString();
        }
    }

    static List<Habit> habitsSnapshot(Context c) {
        synchronized (LOCK) {
            return new ArrayList<>(load(c).habits);
        }
    }

    static int maxStreak(Context c) {
        synchronized (LOCK) {
            int max = 0;
            for (Habit h : load(c).habits) max = Math.max(max, h.currentStreak());
            return max;
        }
    }

    static int[] habitProgressToday(Context c) {
        synchronized (LOCK) {
            State s = load(c);
            int done = 0;
            for (Habit h : s.habits) if (h.doneToday()) done++;
            return new int[]{done, s.habits.size()};
        }
    }

    // ------------------------------------------------------------- Context Block for Turn 1

    /** Compact personal-context block injected on Turn 1 so Kiki knows the user's memories, tasks & habits immediately. */
    static String contextBlock(Context c) {
        synchronized (LOCK) {
            State s = load(c);
            if (s.memories.isEmpty() && s.tasks.isEmpty() && s.habits.isEmpty()) return "";
            StringBuilder b = new StringBuilder("[Kiki's personal memory & active day state — local time ")
                    .append(new SimpleDateFormat("EEE yyyy-MM-dd HH:mm", Locale.ENGLISH).format(new Date()))
                    .append("]");
            if (!s.memories.isEmpty()) {
                b.append("\nAbout user:");
                int shown = 0;
                for (Memory m : s.memories) {
                    b.append(" ").append(m.key).append("=").append(m.value).append(";");
                    if (++shown >= 18) break;
                }
            }
            List<Task> open = new ArrayList<>();
            for (Task t : s.tasks) if (!t.done) open.add(t);
            if (!open.isEmpty()) {
                b.append("\nOpen tasks (").append(open.size()).append("):");
                for (int i = 0; i < Math.min(8, open.size()); i++) {
                    Task t = open.get(i);
                    b.append(" [").append(t.id).append("] ").append(t.title);
                    if (!t.due.isEmpty()) b.append(" (due ").append(t.due).append(")");
                    b.append(";");
                }
            }
            if (!s.habits.isEmpty()) {
                b.append("\nToday's habits:");
                for (Habit h : s.habits) {
                    b.append(" ").append(h.doneToday() ? "✅" : "⬜").append(h.name)
                            .append("(").append(h.currentStreak()).append("d);");
                }
            }
            return b.toString();
        }
    }

    // ------------------------------------------------------------- MCP Dispatchers

    static String toolMemory(Context c, JSONObject a) {
        String action = a.optString("action", "list").trim().toLowerCase(Locale.ROOT);
        switch (action) {
            case "remember":
            case "save":
            case "set":
                return remember(c, a.optString("category", "notes"), a.optString("key"), a.optString("value"));
            case "forget":
            case "delete":
            case "remove":
                return forget(c, a.optString("key"));
            default:
                return formatMemories(c, a.optString("category", ""));
        }
    }

    static String toolTasks(Context c, JSONObject a) {
        String action = a.optString("action", "list").trim().toLowerCase(Locale.ROOT);
        switch (action) {
            case "add":
            case "create": {
                Task t = addTask(c, a.optString("title"), a.optString("due"), a.optString("priority"), a.optString("notes"));
                if (t == null) return "Provide a non-empty title for the task.";
                return "Added task [" + t.id + "] " + t.title
                        + (t.due.isEmpty() ? "" : " (due " + t.due + ")")
                        + ("normal".equals(t.priority) ? "" : " [" + t.priority + "]");
            }
            case "complete":
            case "done":
            case "check":
                return setTaskDone(c, a.optString("id", a.optString("title")), true);
            case "reopen":
            case "uncheck":
                return setTaskDone(c, a.optString("id", a.optString("title")), false);
            case "delete":
            case "remove":
                return deleteTask(c, a.optString("id", a.optString("title")));
            default:
                return formatTasks(c, a.optBoolean("include_done", false));
        }
    }

    static String toolHabits(Context c, JSONObject a) {
        String action = a.optString("action", "list").trim().toLowerCase(Locale.ROOT);
        switch (action) {
            case "add":
            case "create": {
                Habit h = addHabit(c, a.optString("name"), a.optString("emoji"), a.optString("target_time"));
                if (h == null) return "Provide a habit name.";
                return "Tracking daily habit [" + h.id + "] " + h.emoji + " " + h.name
                        + (h.targetTime.isEmpty() ? "" : " (@ " + h.targetTime + ")");
            }
            case "checkin":
            case "check":
            case "done":
                return checkHabit(c, a.optString("id", a.optString("name")), true);
            case "uncheck":
            case "undo":
                return checkHabit(c, a.optString("id", a.optString("name")), false);
            case "delete":
            case "remove":
                return deleteHabit(c, a.optString("id", a.optString("name")));
            default:
                return formatHabits(c);
        }
    }

    // ------------------------------------------------------------- Helpers

    static String todayKey() {
        return dayKey(Calendar.getInstance());
    }

    private static String dayKey(Calendar c) {
        return String.format(Locale.ROOT, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    private static String shortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 6);
    }

    private static String normCategory(String cat) {
        if (cat == null) return "notes";
        switch (cat.trim().toLowerCase(Locale.ROOT)) {
            case "profile":
            case "people":
            case "preferences":
            case "goals":
            case "notes":
                return cat.trim().toLowerCase(Locale.ROOT);
            default:
                return "notes";
        }
    }

    private static String normPriority(String p) {
        if (p == null) return "normal";
        switch (p.trim().toLowerCase(Locale.ROOT)) {
            case "high":
            case "urgent":
                return "high";
            case "low":
                return "low";
            default:
                return "normal";
        }
    }
}
