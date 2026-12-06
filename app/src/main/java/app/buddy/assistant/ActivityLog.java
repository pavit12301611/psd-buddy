package app.buddy.assistant;

import android.content.Context;
import android.content.pm.PackageManager;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The user's own activity, noted by Buddy's accessibility service as they move between apps, and kept on this
 * phone only. Each entry is one app being in front: {when, app (package), label (its name), kind}. The time a
 * session lasts is the gap to the next entry, so the log is a timeline of what they did and when.
 *
 * Nothing leaves the phone: the file is in Buddy's own storage, and there is no network here. Entries are capped
 * so a long-lived day can't fill the phone, and the oldest go first.
 */
final class ActivityLog {
    /** Sessions kept (a busy day is a few hundred; this keeps a week comfortably). */
    private static final int KEEP = 1500;
    private static final String FILE = "activity.json";

    private ActivityLog() {
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    /** Load the log (newest first). Never throws: a broken file is just an empty log. */
    private static JSONArray load(Context c) {
        try (FileReader r = new FileReader(file(c))) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            int n;
            while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
            if (sb.length() == 0) return new JSONArray();
            return new JSONArray(sb.toString());
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void save(Context c, JSONArray a) {
        try (FileWriter w = new FileWriter(file(c))) {
            w.write(a.toString());
        } catch (Exception ignored) {
        }
    }

    /** Record that {@code pkg} is now in front (called when the foreground app changes). */
    static void record(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        try {
            JSONArray a = load(c);
            // drop a duplicate of the same app at the same moment (rapid re-entries)
            if (a.length() > 0) {
                JSONObject last = a.getJSONObject(0);
                if (pkg.equals(last.optString("app")) && last.optLong("t") > System.currentTimeMillis() - 4_000) return;
            }
            JSONObject o = new JSONObject().put("t", System.currentTimeMillis()).put("app", pkg).put("kind", "app");
            a.put(0, o);
            if (a.length() > KEEP) { // cap: keep the newest, drop the oldest
                JSONArray trimmed = new JSONArray();
                for (int i = 0; i < KEEP; i++) trimmed.put(a.get(i));
                a = trimmed;
            }
            save(c, a);
        } catch (Exception ignored) {
        }
    }

    /** The log, newest first. */
    static JSONArray entries(Context c) {
        return load(c);
    }

    /** Today's entries (from local midnight), oldest first, for a timeline. */
    static List<JSONObject> today(Context c) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long midnight = cal.getTimeInMillis();
        JSONArray a = load(c);
        List<JSONObject> out = new ArrayList<>();
        for (int i = a.length() - 1; i >= 0; i--) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && o.optLong("t") >= midnight) out.add(o);
        }
        return out;
    }

    /** The app's display name, or the package if it can't be read. */
    static String label(Context c, String pkg) {
        try {
            return String.valueOf(c.getPackageManager().getApplicationLabel(
                    c.getPackageManager().getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            return pkg;
        }
    }

    /** Per-app seconds today, by display name, sorted by time spent (desc). */
    static List<Map.Entry<String, Long>> timePerApp(Context c) {
        List<JSONObject> today = today(c);
        Map<String, Long> byName = new LinkedHashMap<>();
        for (int i = 0; i < today.size(); i++) {
            JSONObject o = today.get(i);
            String app = o.optString("app");
            long t = o.optLong("t");
            long next = i + 1 < today.size() ? today.get(i + 1).optLong("t") : System.currentTimeMillis();
            long secs = Math.max(0, (next - t) / 1000);
            if (secs <= 0) continue;
            String name = label(c, app);
            byName.merge(name, secs, Long::sum);
        }
        List<Map.Entry<String, Long>> out = new ArrayList<>(byName.entrySet());
        out.sort((x, y) -> Long.compare(y.getValue(), x.getValue()));
        return out;
    }

    /** Total seconds tracked today. */
    static long totalSeconds(Context c) {
        List<JSONObject> today = today(c);
        if (today.isEmpty()) return 0;
        long first = today.get(0).optLong("t");
        return Math.max(0, (System.currentTimeMillis() - first) / 1000);
    }
}
