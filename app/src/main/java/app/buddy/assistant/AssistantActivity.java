package app.buddy.assistant;

import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Map;

import static app.buddy.assistant.Ui.*;

/**
 * The personal assistant (Settings → Assistant): an on-phone brain that keeps track of what the user does and when
 * (see ActivityLog, noted by Buddy's accessibility service) and, from that, says where the day went, suggests what
 * to do next, and lays out a plan for the hours ahead. It runs on this phone with no network and no API key — the
 * built-in rules do the reasoning, and a local model server can take over the wording (see Brain.setLocalModel).
 */
public class AssistantActivity extends Screen {
    private LinearLayout body;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.assistant_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 20), dp(this, 4), dp(this, 20), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame));
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        body.removeAllViews();
        boolean tracking = Prefs.trackActivity(this);

        // what the assistant is, in one line
        LinearLayout intro = group(this);
        addToGroup(this, intro, fact(this, R.drawable.ms_auto_awesome,
                getString(R.string.assistant_intro)));
        body.addView(intro, gap(12));

        // tracking switch
        LinearLayout sw = group(this);
        addToGroup(this, sw, switchRow(this, getString(R.string.assistant_track),
                getString(R.string.assistant_track_info), tracking, on -> {
            Prefs.setTrackActivity(this, on);
            render();
        }));
        body.addView(sw, gap(14));

        // the floating bubble's size: smaller or bigger, for more room or more reach
        body.addView(sectionLabel(this, getString(R.string.assistant_bubble_size)));
        LinearLayout bs = group(this);
        addToGroup(this, bs, text(this, getString(R.string.assistant_bubble_size_info), 13, MUTED));
        bs.addView(segmented(this,
                new String[][]{{getString(R.string.assistant_size_small), "0.8"},
                        {getString(R.string.assistant_size_medium), "1.0"},
                        {getString(R.string.assistant_size_large), "1.25"},
                        {getString(R.string.assistant_size_bigger), "1.5"}},
                scaleKey(Prefs.bubbleScale(this)), false, v -> {
            Prefs.setBubbleScale(this, Float.parseFloat(v));
            BuddyService svc = BuddyService.get();
            if (svc != null) svc.applyBubbleScale();
            render();
        }), gap(8));
        body.addView(bs, gap(14));

        if (!tracking) {
            LinearLayout off = group(this);
            addToGroup(this, off, text(this, getString(R.string.assistant_off), 14, MUTED));
            body.addView(off, gap(12));
            return;
        }

        // the day, summarized
        body.addView(sectionLabel(this, getString(R.string.assistant_day)));
        LinearLayout sum = group(this);
        addToGroup(this, sum, text(this, Brain.summarize(this), 15, TEXT2));
        body.addView(sum, gap(10));

        // a suggestion for next
        body.addView(sectionLabel(this, getString(R.string.assistant_next)));
        LinearLayout sug = group(this);
        addToGroup(this, sug, fact(this, R.drawable.ms_check, Brain.suggest(this)));
        body.addView(sug, gap(10));

        // a plan for the hours ahead
        body.addView(sectionLabel(this, getString(R.string.assistant_plan)));
        LinearLayout plan = group(this);
        JSONArray blocks = Brain.plan(this);
        if (blocks.length() == 0) {
            addToGroup(this, plan, text(this, getString(R.string.assistant_plan_none), 14, MUTED));
        } else {
            for (int i = 0; i < blocks.length(); i++) {
                JSONObject b = blocks.optJSONObject(i);
                if (b == null) continue;
                int hour = b.optInt("hour");
                int mins = b.optInt("mins");
                String what = b.optString("what");
                LinearLayout r = row(this);
                r.setGravity(Gravity.CENTER_VERTICAL);
                TextView time = monoText(this, String.format(java.util.Locale.ROOT, "%02d:00", hour), 15, ACCENT);
                time.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 8), dp(this, 12));
                r.addView(time);
                TextView w = text(this, what, 14, TEXT2);
                r.addView(w, weight1());
                plan.addView(r);
            }
        }
        body.addView(plan, gap(10));

        // where the time went today
        body.addView(sectionLabel(this, getString(R.string.assistant_time)));
        List<Map.Entry<String, Long>> per = ActivityLog.timePerApp(this);
        if (per.isEmpty()) {
            LinearLayout none = group(this);
            addToGroup(this, none, text(this, getString(R.string.assistant_time_none), 14, MUTED));
            body.addView(none, gap(10));
        } else {
            for (Map.Entry<String, Long> e : per) {
                LinearLayout r = group(this);
                LinearLayout line = row(this);
                line.setGravity(Gravity.CENTER_VERTICAL);
                TextView name = text(this, e.getKey(), 15, TEXT);
                name.setPaddingRelative(dp(this, 16), dp(this, 12), 0, dp(this, 12));
                line.addView(name, weight1());
                TextView secs = monoText(this, humanize(e.getValue()), 14, MUTED);
                secs.setPaddingRelative(0, dp(this, 12), dp(this, 16), dp(this, 12));
                line.addView(secs);
                r.addView(line);
                // a thin bar proportional to the largest, for a quick sense of proportion
                long top = per.get(0).getValue();
                int pct = (int) Math.max(4, Math.round(100f * e.getValue() / top));
                TextView bar = new TextView(this);
                bar.setText(" ");
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(this, 6), 1f);
                bar.setLayoutParams(bp);
                bar.setBackground(barColor(this, pct));
                bar.setPaddingRelative(dp(this, 16), 0, dp(this, 16), dp(this, 12));
                r.addView(bar);
                body.addView(r, gap(8));
            }
        }
    }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, top);
        return p;
    }

    /** The segmented control's key for a scale, so the right option is highlighted. */
    private static String scaleKey(float scale) {
        if (scale <= 0.85f) return "0.8";
        if (scale <= 1.1f) return "1.0";
        if (scale <= 1.35f) return "1.25";
        return "1.5";
    }

    private static String humanize(long seconds) {
        long mins = seconds / 60;
        if (mins < 60) return mins + "m";
        return (mins / 60) + "h " + (mins % 60 > 0 ? (mins % 60) + "m" : "");
    }

    private static android.graphics.drawable.GradientDrawable barColor(Context c, int pct) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(c, 3));
        int a = Ui.DARK ? 0xFFD97757 : 0xFFB85C38; // accent in both themes
        d.setColor(a);
        return d;
    }
}
