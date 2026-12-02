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
        TextView t = title(this, "Kiki · My Day & Routines", 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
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
        body.removeAllViews();

        // 1. Hero Card
        LinearLayout hero = column(this);
        hero.setPaddingRelative(dp(this, 18), dp(this, 16), dp(this, 18), dp(this, 16));
        hero.setBackground(outlined(this, ACCENT_SOFT, 22, Theme.withAlpha(ACCENT, 0x35), 1));
        LinearLayout heroTop = row(this);
        heroTop.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout avatar = new FrameLayout(this);
        avatar.setBackgroundResource(R.drawable.ic_launcher_background);
        avatar.setClipToOutline(true);
        avatar.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(KikiHubActivity.this, 14));
            }
        });
        ImageView face = new ImageView(this);
        Face.set(face, R.drawable.bubble_face);
        avatar.addView(face, new FrameLayout.LayoutParams(dp(this, 34), dp(this, 34), Gravity.CENTER));
        heroTop.addView(avatar, new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));

        LinearLayout heroTexts = column(this);
        heroTexts.setPaddingRelative(dp(this, 12), 0, 0, 0);
        heroTexts.addView(title(this, greeting(), 16));
        int openTasks = KikiCompanion.openTaskCount(this);
        int[] hp = KikiCompanion.habitProgressToday(this);
        int streak = KikiCompanion.maxStreak(this);
        heroTexts.addView(text(this,
                openTasks + " open task" + (openTasks == 1 ? "" : "s")
                        + " · " + hp[0] + "/" + hp[1] + " habits today"
                        + (streak > 0 ? " · 🔥 " + streak + "d streak" : ""),
                13, ACCENT_TEXT));
        heroTop.addView(heroTexts, weight1());
        hero.addView(heroTop, full());

        LinearLayout heroBtns = row(this);
        heroBtns.setPaddingRelative(0, dp(this, 14), 0, 0);
        Button briefBtn = button(this, "☀️ Brief My Day", true);
        briefBtn.setOnClickListener(v -> openKikiChat(
                "Give me my Kiki daily briefing out loud! Check my calendar, tasks, and habits and help me prioritize today.",
                true, false));
        heroBtns.addView(briefBtn, weight1());
        View sp = new View(this);
        heroBtns.addView(sp, new LinearLayout.LayoutParams(dp(this, 10), 1));
        Button talkBtn = button(this, "🎙️ Talk to Kiki", false);
        talkBtn.setOnClickListener(v -> openKikiChat("", false, true));
        heroBtns.addView(talkBtn, weight1());
        hero.addView(heroBtns, full());
        body.addView(hero, full());

        // 1b. 🎀 Kiki Girl Voice — 1-tap persona switcher
        body.addView(sectionHeader("🎀 Kiki Girl Voice", null, null), topGap(22));
        LinearLayout voiceCard = column(this);
        voiceCard.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        voiceCard.setBackground(outlined(this, CARD, 20, OUTLINE, 1));
        TextView voiceHint = text(this, "Tap a voice to preview & switch Kiki's spoken personality:", 13, MUTED);
        voiceHint.setPaddingRelative(0, 0, 0, dp(this, 10));
        voiceCard.addView(voiceHint);
        android.widget.HorizontalScrollView voiceHsv = new android.widget.HorizontalScrollView(this);
        voiceHsv.setHorizontalScrollBarEnabled(false);
        LinearLayout voicePills = row(this);
        voicePills.setPaddingRelative(0, dp(this, 4), 0, 0);
        for (int vi = 0; vi < KikiGirlVoice.PERSONAS.length; vi++) {
            final String vid = KikiGirlVoice.PERSONAS[vi][0];
            final String label = KikiGirlVoice.PERSONAS[vi][1];
            final boolean active = vid.equals(Prefs.kikiGirlVoice(this));
            TextView pill = new TextView(this);
            pill.setText(label);
            pill.setTextColor(active ? ON_ACCENT : ACCENT_TEXT);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            pill.setTypeface(sans(this, active ? 700 : 600));
            pill.setGravity(Gravity.CENTER);
            pill.setSingleLine(true);
            pill.setPaddingRelative(dp(this, 12), dp(this, 9), dp(this, 12), dp(this, 9));
            pill.setBackground(rounded(this, active ? ACCENT : ACCENT_SOFT, 999));
            pill.setOnClickListener(v -> {
                Prefs.setKikiGirlVoice(this, vid);
                Toast.makeText(this, "Voice: " + label, Toast.LENGTH_SHORT).show();
                if (Prefs.speakReplies(this)) Voice.speak(this, KikiGirlVoice.sampleLine(vid));
                render();
            });
            LinearLayout.LayoutParams vlp = wrap();
            if (vi > 0) vlp.setMarginStart(dp(this, 8));
            voicePills.addView(pill, vlp);
        }
        voiceHsv.addView(voicePills);
        voiceCard.addView(voiceHsv, full());
        body.addView(voiceCard, topGap(8));

        // 1c. 🧪 Kiki Feature Lab entry
        LinearLayout labCard = column(this);
        labCard.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        labCard.setBackground(outlined(this, CARD, 20, Theme.withAlpha(ACCENT, 0x45), 1));
        LinearLayout labTop = row(this);
        labTop.setGravity(Gravity.CENTER_VERTICAL);
        labTop.addView(icon(this, R.drawable.ms_build_circle, ACCENT, 20));
        LinearLayout labTexts = column(this);
        labTexts.setPaddingRelative(dp(this, 10), 0, dp(this, 8), 0);
        labTexts.addView(title(this, "🧪 Kiki Feature Lab", 15));
        int labBuilding = KikiExtensions.buildingCount(this);
        int labOn = KikiExtensions.activeToggleCount(this);
        String labLine = labOn + " toggle" + (labOn == 1 ? "" : "s") + " ON"
                + (labBuilding > 0 ? " · 🔨 building " + labBuilding : "")
                + (KikiExtensions.proposedCount(this) > 0 ? " · 💡 " + KikiExtensions.proposedCount(this) + " idea" + (KikiExtensions.proposedCount(this) == 1 ? "" : "s") : "");
        labTexts.addView(text(this, labLine, 12, MUTED));
        labTop.addView(labTexts, weight1());
        labTop.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 20));
        labTop.setOnClickListener(v -> startActivity(new Intent(this, KikiLabActivity.class)));
        labCard.addView(labTop, full());
        body.addView(labCard, topGap(8));

        // 2. Calendar Section
        body.addView(sectionHeader("📅 Calendar (Today & Tomorrow)", "+ Schedule", () ->
                openKikiChat("Check my calendar for free slots and schedule: ", false, false)), topGap(22));
        LinearLayout calCard = column(this);
        calCard.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        calCard.setBackground(outlined(this, CARD, 20, OUTLINE, 1));
        boolean hasCal = checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
        if (!hasCal) {
            calCard.addView(text(this, "Connect your phone's Calendar so Kiki can spot conflicts, brief your agenda, and schedule events for you.", 13, MUTED));
            Button allowCal = button(this, "Connect Calendar", true);
            LinearLayout.LayoutParams clp = wrap();
            clp.topMargin = dp(this, 10);
            allowCal.setOnClickListener(v -> requestPermissions(
                    new String[]{Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR}, REQ_CALENDAR));
            calCard.addView(allowCal, clp);
        } else {
            List<String> events = PhoneTools.peekCalendarItems(this, 2);
            if (events.isEmpty()) {
                calCard.addView(text(this, "Your calendar is clear for today & tomorrow! Tap '+ Schedule' to block focus time or add an event with Kiki.", 13, MUTED));
            } else {
                for (int i = 0; i < Math.min(8, events.size()); i++) {
                    if (i > 0) calCard.addView(line(), topGap(8));
                    TextView ev = text(this, events.get(i), 14, TEXT);
                    ev.setPaddingRelative(0, i == 0 ? 0 : dp(this, 8), 0, 0);
                    calCard.addView(ev, full());
                }
            }
        }
        body.addView(calCard, topGap(8));

        // 3. Daily Habits & Streaks
        body.addView(sectionHeader("🔥 Daily Habits & Streaks", "+ Add Habit", this::addHabitSheet), topGap(22));
        LinearLayout habitCard = column(this);
        habitCard.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        habitCard.setBackground(outlined(this, CARD, 20, OUTLINE, 1));
        List<KikiCompanion.Habit> habits = KikiCompanion.habitsSnapshot(this);
        if (habits.isEmpty()) {
            habitCard.addView(text(this, "Tap a starter habit to track daily streaks with Kiki:", 13, MUTED));
            android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            LinearLayout presets = row(this);
            presets.setPaddingRelative(0, dp(this, 10), 0, 0);
            String[][] presetList = {
                    {"💧", "Drink 3L Water", "09:00"},
                    {"🏋️", "Workout / Move", "18:00"},
                    {"📚", "Deep Work / Study", "10:00"},
                    {"😴", "Sleep on Time", "23:00"},
            };
            for (int i = 0; i < presetList.length; i++) {
                final String[] pr = presetList[i];
                TextView chip = new TextView(this);
                chip.setText(pr[0] + " " + pr[1]);
                chip.setTextColor(ACCENT_TEXT);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                chip.setTypeface(sans(this, 600));
                chip.setPaddingRelative(dp(this, 12), dp(this, 7), dp(this, 12), dp(this, 7));
                chip.setBackground(rounded(this, ACCENT_SOFT, 999));
                chip.setOnClickListener(v -> KikiCompanion.addHabit(this, pr[1], pr[0], pr[2]));
                LinearLayout.LayoutParams cp = wrap();
                if (i > 0) cp.setMarginStart(dp(this, 8));
                presets.addView(chip, cp);
            }
            hsv.addView(presets);
            habitCard.addView(hsv, full());
        } else {
            for (int i = 0; i < habits.size(); i++) {
                final KikiCompanion.Habit h = habits.get(i);
                if (i > 0) habitCard.addView(line(), topGap(10));
                LinearLayout hr = row(this);
                hr.setGravity(Gravity.CENTER_VERTICAL);
                hr.setPaddingRelative(0, i == 0 ? 0 : dp(this, 10), 0, 0);
                boolean done = h.doneToday();
                TextView check = title(this, (done ? "✅ " : "⬜ ") + h.emoji + "  " + h.name, 15);
                hr.addView(check, weight1());
                int st = h.currentStreak();
                TextView streakBadge = monoText(this, "🔥 " + st + "d", 12, st > 0 ? ACCENT_TEXT : MUTED);
                streakBadge.setPaddingRelative(dp(this, 8), dp(this, 3), dp(this, 8), dp(this, 3));
                streakBadge.setBackground(rounded(this, st > 0 ? ACCENT_SOFT : CARD2, 999));
                hr.addView(streakBadge, wrap());
                hr.setOnClickListener(v -> KikiCompanion.checkHabit(this, h.id, !done));
                hr.setOnLongClickListener(v -> {
                    KikiCompanion.deleteHabit(this, h.id);
                    Toast.makeText(this, "Removed habit " + h.name, Toast.LENGTH_SHORT).show();
                    return true;
                });
                habitCard.addView(hr, full());
            }
        }
        body.addView(habitCard, topGap(8));

        // 4. Personal Tasks & Commitments
        body.addView(sectionHeader("✅ Tasks & Commitments", "+ Add Task", this::addTaskSheet), topGap(22));
        LinearLayout taskCard = column(this);
        taskCard.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        taskCard.setBackground(outlined(this, CARD, 20, OUTLINE, 1));
        List<KikiCompanion.Task> tasks = KikiCompanion.tasksSnapshot(this);
        if (tasks.isEmpty()) {
            taskCard.addView(text(this, "No tasks yet — tell Kiki 'remind me to...' or tap '+ Add Task'.", 13, MUTED));
        } else {
            int shown = 0;
            for (final KikiCompanion.Task t : tasks) {
                if (shown >= 15) break;
                if (shown > 0) taskCard.addView(line(), topGap(10));
                LinearLayout tr = column(this);
                tr.setPaddingRelative(0, shown == 0 ? 0 : dp(this, 10), 0, 0);
                LinearLayout topLine = row(this);
                topLine.setGravity(Gravity.CENTER_VERTICAL);
                TextView ttl = title(this, (t.done ? "✅ " : "⬜ ") + t.title, 15);
                if (t.done) ttl.setTextColor(MUTED);
                topLine.addView(ttl, weight1());
                if ("high".equals(t.priority) && !t.done) {
                    TextView pri = monoText(this, "HIGH", 11, ACCENT_TEXT);
                    pri.setPaddingRelative(dp(this, 7), dp(this, 2), dp(this, 7), dp(this, 2));
                    pri.setBackground(rounded(this, ACCENT_SOFT, 999));
                    topLine.addView(pri, wrap());
                }
                tr.addView(topLine, full());
                if (!t.due.isEmpty() || !t.notes.isEmpty()) {
                    String sub = (!t.due.isEmpty() ? "Due " + t.due : "")
                            + (!t.due.isEmpty() && !t.notes.isEmpty() ? " · " : "")
                            + t.notes;
                    tr.addView(text(this, sub, 12, MUTED));
                }
                tr.setOnClickListener(v -> KikiCompanion.setTaskDone(this, t.id, !t.done));
                tr.setOnLongClickListener(v -> {
                    KikiCompanion.deleteTask(this, t.id);
                    Toast.makeText(this, "Deleted task", Toast.LENGTH_SHORT).show();
                    return true;
                });
                taskCard.addView(tr, full());
                shown++;
            }
        }
        body.addView(taskCard, topGap(8));

        // 5. Proactive Check-ins & Saved Routines
        body.addView(sectionHeader("⏰ Autonomous Check-ins & Routines", null, null), topGap(22));
        LinearLayout routineCard = column(this);
        routineCard.setBackground(outlined(this, CARD, 20, OUTLINE, 1));
        Sessions.Session morningSes = findPresetRoutine("[Kiki Morning Briefing]");
        Sessions.Session eveningSes = findPresetRoutine("[Kiki Evening Check-in]");
        routineCard.addView(switchRow(this, "☀️ Morning Briefing (8:30 AM)",
                "Kiki checks your calendar, tasks & weather and greets you every morning",
                morningSes != null && morningSes.schedule != null && !morningSes.schedule.paused,
                enabled -> togglePresetRoutine("[Kiki Morning Briefing]", "Kiki Morning Briefing", 8 * 60 + 30,
                        "[Kiki Morning Briefing] Call daily_briefing, check my calendar & tasks for today, and give me an energizing spoken morning briefing!",
                        enabled)), full());
        routineCard.addView(line(), full());
        routineCard.addView(switchRow(this, "🌙 Nightly Best-Friend Check-in (9:30 PM)",
                "Review today's habit streaks, celebrate wins & prep tomorrow's top 3 priorities",
                eveningSes != null && eveningSes.schedule != null && !eveningSes.schedule.paused,
                enabled -> togglePresetRoutine("[Kiki Evening Check-in]", "Kiki Evening Check-in", 21 * 60 + 30,
                        "[Kiki Evening Check-in] Call daily_briefing(days=2), check which habits & tasks I finished today, celebrate my streaks, and preview tomorrow's calendar!",
                        enabled)), full());
        routineCard.addView(line(), full());
        LinearLayout routineLinks = row(this);
        routineLinks.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 12));
        Button allSched = button(this, "Scheduled Chats", false);
        allSched.setOnClickListener(v -> startActivity(new Intent(this, SchedulesActivity.class)));
        routineLinks.addView(allSched, weight1());
        View sp2 = new View(this);
        routineLinks.addView(sp2, new LinearLayout.LayoutParams(dp(this, 10), 1));
        Button appRoutines = button(this, "Saved App Routines", false);
        appRoutines.setOnClickListener(v -> startActivity(new Intent(this, RoutinesActivity.class)));
        routineLinks.addView(appRoutines, weight1());
        routineCard.addView(routineLinks, full());
        body.addView(routineCard, topGap(8));

        // 6. Best-Friend Memory Vault
        body.addView(sectionHeader("💙 What Kiki Remembers About You", "+ Remember", this::addMemorySheet), topGap(22));
        LinearLayout memCard = column(this);
        memCard.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        memCard.setBackground(outlined(this, CARD, 20, OUTLINE, 1));
        List<KikiCompanion.Memory> mems = KikiCompanion.memoriesSnapshot(this);
        if (mems.isEmpty()) {
            memCard.addView(text(this, "Kiki learns your name, schedule preferences, friends, and goals automatically as you chat — or tap '+ Remember' to add one now!", 13, MUTED));
        } else {
            for (int i = 0; i < mems.size(); i++) {
                final KikiCompanion.Memory m = mems.get(i);
                if (i > 0) memCard.addView(line(), topGap(8));
                LinearLayout mr = row(this);
                mr.setGravity(Gravity.CENTER_VERTICAL);
                mr.setPaddingRelative(0, i == 0 ? 0 : dp(this, 8), 0, 0);
                LinearLayout mt = column(this);
                mt.addView(title(this, m.key + ": " + m.value, 14));
                mt.addView(monoText(this, m.category, 11, MUTED));
                mr.addView(mt, weight1());
                ImageButton del = iconButton(this, R.drawable.ms_close, "Forget", MUTED);
                del.setOnClickListener(v -> KikiCompanion.forget(this, m.key));
                mr.addView(del, new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));
                memCard.addView(mr, full());
            }
        }
        body.addView(memCard, topGap(8));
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
