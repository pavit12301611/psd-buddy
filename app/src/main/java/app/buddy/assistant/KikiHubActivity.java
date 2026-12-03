package app.buddy.assistant;

import android.Manifest;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Calendar;
import java.util.List;

import static app.buddy.assistant.Ui.*;

/**
 * Kiki's Personal Assistant & Best-Friend Companion Hub:
 * - Live Calendar agenda (Today + Tomorrow)
 * - Daily Habits & Streak tracker
 * - Personal Tasks & Commitments
 * - 1-Tap Proactive Morning / Evening Check-ins + App Routines
 * - Best-Friend Memory Vault
 */
public class KikiHubActivity extends Screen implements ChatHub.Listener {
    private static final int REQ_CALENDAR = 21;
    private LinearLayout body;
    private ChatHub hub;
    private final Runnable companionListener = () -> {
        if (!isFinishing() && !isDestroyed()) render();
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        hub = ChatHub.get(this);
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);

        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        // PocketDesk renders its own brand header below — no separate title here.
        root.addView(top, full());

        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 20), dp(this, 8), dp(this, 20), dp(this, 36));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(frame);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hub.addListener(this);
        KikiCompanion.addListener(companionListener);
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        hub.removeListener(this);
        KikiCompanion.removeListener(companionListener);
    }

    @Override
    public void onChatsChanged() {
        render();
    }

    @Override
    public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CALENDAR) render();
    }

    private String greeting() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h < 12) return "Good morning! Let's own today ✨";
        if (h < 17) return "Hey bestie! Here's your afternoon flow 💙";
        if (h < 22) return "Good evening! Let's wrap up strong 🌙";
        return "Late night mode — I've got your back 💙";
    }

    private void openKikiChat(String prompt, boolean autoSend, boolean startVoice) {
        Sessions.Session s = hub.create(Prefs.backend(this));
        Intent i = new Intent(this, ChatActivity.class).putExtra("id", s.id);
        if (prompt != null && !prompt.isEmpty()) i.putExtra("draft", prompt);
        if (autoSend) i.putExtra("autoSend", true);
        if (startVoice) i.putExtra("startVoice", true);
        startActivity(i);
    }

    private void render() {
        // Kiki Pocket Desk — the redesigned home (warm, cute, reactive pet).
        body.setPadding(0, dp(this, 6), 0, dp(this, 28));
        PocketDesk.build(this, body, () -> render());
    }

    private Sessions.Session findPresetRoutine(String marker) {
        for (Sessions.Session s : hub.sessions.all) {
            if (s.schedule != null && s.schedule.text != null && s.schedule.text.startsWith(marker)) return s;
        }
        return null;
    }

    private void togglePresetRoutine(String marker, String chatTitle, int minuteOfDay, String promptText, boolean on) {
        Sessions.Session s = findPresetRoutine(marker);
        if (!on) {
            if (s != null && s.schedule != null) {
                Schedules.Plan p = s.schedule.copy();
                p.paused = true;
                hub.setSchedule(s, p);
            }
            return;
        }
        if (s == null) {
            s = hub.create(Prefs.backend(this));
            s.title = chatTitle;
            s.pinned = true;
        }
        Schedules.Plan p = s.schedule != null ? s.schedule.copy() : new Schedules.Plan();
        p.minutes = new int[]{minuteOfDay};
        p.days = Schedules.Plan.EVERY_DAY;
        p.timed = true;
        p.paused = false;
        p.text = promptText;
        hub.setSchedule(s, p);
        Toast.makeText(this, chatTitle + " enabled!", Toast.LENGTH_SHORT).show();
    }

    private LinearLayout sectionHeader(String heading, String actionLabel, Runnable onAction) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(title(this, heading, 15), weight1());
        if (actionLabel != null && onAction != null) {
            TextView act = text(this, actionLabel, 13, ACCENT_TEXT);
            act.setTypeface(sans(this, 600));
            act.setPaddingRelative(dp(this, 10), dp(this, 5), dp(this, 10), dp(this, 5));
            act.setBackground(rounded(this, ACCENT_SOFT, 999));
            act.setOnClickListener(v -> onAction.run());
            r.addView(act, wrap());
        }
        return r;
    }

    private View line() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 1)));
        return v;
    }

    private LinearLayout.LayoutParams topGap(int dpVal) {
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(this, dpVal);
        return lp;
    }

    private EditText sheetInput(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        e.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 12));
        e.setBackground(outlined(this, CARD2, 14, OUTLINE, 1));
        return e;
    }

    private void addTaskSheet() {
        LinearLayout c = column(this);
        c.addView(title(this, "Add a Task for Kiki to Track", 17));
        final EditText titleIn = sheetInput("What needs to get done?");
        c.addView(titleIn, topGap(12));
        final EditText dueIn = sheetInput("Optional due date (e.g. 2026-12-03 17:00)");
        c.addView(dueIn, topGap(10));
        final String[] pri = {"normal"};
        c.addView(compact(this, new String[][]{{"normal", "Normal"}, {"high", "High Priority"}, {"low", "Low"}},
                "normal", v -> pri[0] = v), topGap(10));
        Button save = button(this, "Save Task", true);
        final Dialog d = bottomSheet(this, c);
        save.setOnClickListener(v -> {
            String t = titleIn.getText().toString().trim();
            if (t.isEmpty()) return;
            KikiCompanion.addTask(this, t, dueIn.getText().toString().trim(), pri[0], "");
            d.dismiss();
        });
        c.addView(save, topGap(14));
    }

    private void addHabitSheet() {
        LinearLayout c = column(this);
        c.addView(title(this, "Track a New Daily Habit", 17));
        final EditText emojiIn = sheetInput("Emoji (e.g. 🏋️, 💧, 📚)");
        emojiIn.setText("✨");
        c.addView(emojiIn, topGap(12));
        final EditText nameIn = sheetInput("Habit name (e.g. Morning Run, Read 20 pages)");
        c.addView(nameIn, topGap(10));
        final EditText timeIn = sheetInput("Optional target time (e.g. 08:00)");
        c.addView(timeIn, topGap(10));
        Button save = button(this, "Start Streak", true);
        final Dialog d = bottomSheet(this, c);
        save.setOnClickListener(v -> {
            String nm = nameIn.getText().toString().trim();
            if (nm.isEmpty()) return;
            KikiCompanion.addHabit(this, nm, emojiIn.getText().toString().trim(), timeIn.getText().toString().trim());
            d.dismiss();
        });
        c.addView(save, topGap(14));
    }

    private void addMemorySheet() {
        LinearLayout c = column(this);
        c.addView(title(this, "Tell Kiki Something to Remember", 17));
        final String[] cat = {"profile"};
        c.addView(compact(this, new String[][]{
                {"profile", "Profile"}, {"preferences", "Prefs"}, {"goals", "Goals"}, {"people", "People"}
        }, "profile", v -> cat[0] = v), topGap(12));
        final EditText keyIn = sheetInput("Topic (e.g. my_name, wake_time, best_friend)");
        c.addView(keyIn, topGap(10));
        final EditText valIn = sheetInput("Detail (e.g. Pavit, 7:30 AM, working on exams)");
        c.addView(valIn, topGap(10));
        Button save = button(this, "Save Memory", true);
        final Dialog d = bottomSheet(this, c);
        save.setOnClickListener(v -> {
            String k = keyIn.getText().toString().trim();
            String val = valIn.getText().toString().trim();
            if (k.isEmpty() || val.isEmpty()) return;
            KikiCompanion.remember(this, cat[0], k, val);
            d.dismiss();
        });
        c.addView(save, topGap(14));
    }
}
