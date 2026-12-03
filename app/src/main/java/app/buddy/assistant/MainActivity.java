package app.buddy.assistant;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static app.buddy.assistant.Ui.*;

/** Home screen: the list of chats. */
public class MainActivity extends Screen implements ChatHub.Listener, Account.Listener {
    private ChatHub hub;
    private LinearLayout list;
    /** The archived chats are shown instead of the others (see setArchivedView). */
    private boolean showArchived;
    /** Quick filter on the home list: "all", "opencode", "pinned", "working". */
    private String chatFilter = "all";
    private FrameLayout navSlot;
    /** The home mascot's blink animation while a chat is thinking (cancelled on each render/pause). */
    private android.animation.ObjectAnimator mascotAnim;
    private ImageView mascotImg;

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.getBooleanExtra("update", false)) Updates.showSheet(this);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        hub = ChatHub.get(this);
        if (!Prefs.onboarded(this)) {
            // already set up: no need for the guide
            if (new SetupState(this).count() >= 3) Prefs.setOnboarded(this, true);
            else startActivity(new Intent(this, OnboardingActivity.class));
        }
        // Needed for the "Buddy is hidden" notification after dragging the bubble away.
        // from the "update available" notification
        if (state == null && getIntent().getBooleanExtra("update", false)) Updates.showSheet(this);
        if (getIntent().getBooleanExtra("askMic", false) && !Voice.micAllowed(this)) {
            Voice.askMic(this, 3);
        } else if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);
        LinearLayout column = column(this);
        ScrollView scroll = new ScrollView(this);
        list = column(this);
        list.setPaddingRelative(0, dp(this, 8), 0, dp(this, 88));
        scroll.addView(list);
        column.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        navSlot = new FrameLayout(this);
        column.addView(navSlot, full());
        root.addView(column);

        // "New chat" extended FAB above the nav
        LinearLayout fab = row(this);
        fab.setPaddingRelative(dp(this, 18), 0, dp(this, 22), 0);
        fab.setBackground(rounded(this, ACCENT, 20));
        fab.setElevation(dp(this, 8));
        fab.addView(icon(this, R.drawable.ms_add, ON_ACCENT, 24));
        TextView ft = title(this, getString(R.string.main_new_chat), 15);
        ft.setTextColor(ON_ACCENT);
        ft.setTypeface(rounded(this, 700));
        ft.setPaddingRelative(dp(this, 8), 0, 0, 0);
        fab.addView(ft);
        fab.setOnClickListener(v -> { // one agent set up: nothing to pick (issue #106); a long press shows the list anyway
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK);
            fab.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).withEndAction(() ->
                    fab.animate().scaleX(1f).scaleY(1f).setDuration(180).start()).start();
            String only = SetupState.onlyReady(this);
            if (only != null) open(hub.create(only, true, Prefs.devMode(this)));
            else newChatSheet();
        });
        fab.setOnLongClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            newChatSheet();
            return true;
        });
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(this, 56),
                Gravity.BOTTOM | Gravity.END);
        fp.setMarginEnd(dp(this, 16));
        fp.bottomMargin = dp(this, 104); // above the floating nav
        root.addView(fab, fp);
        setContentView(root);
    }

    /** The chat list is in front: it lists the cards waiting, so the bubble needn't bring them up (issue #73). */
    static volatile boolean shown;

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        shown = true;
        bubbleFollows();
        hub.addListener(this);
        KikiCompanion.addListener(waitingChanged);
        Waiting.listener = waitingChanged;
        Providers.refresh(this); // fresh model lists before a picker opens (a local server's every time)
        render();
        Account.addListener(this);
        Account.CLAUDE.refreshIfStale(this);
        Account.CODEX.refreshIfStale(this);
        Account.OPENCODE.refreshIfStale(this);
        Account.AGY.refreshIfStale(this);
        Account.GROK.refreshIfStale(this);
        Account.COPILOT.refreshIfStale(this);
        Account.PI.refreshIfStale(this);
    }

    private final Runnable waitingChanged = this::render;

    private static void bubbleFollows() {
        BuddyService svc = BuddyService.get();
        if (svc != null && svc.bubble() != null) svc.bubble().applyEnabled();
    }

    @Override
    public void onAccountChanged() {
        if (!isFinishing() && !isDestroyed()) render();
    }

    @Override
    protected void onPause() {
        shown = false;
        if (mascotAnim != null) { mascotAnim.cancel(); mascotAnim = null; }
        bubbleFollows();
        hub.removeListener(this);
        KikiCompanion.removeListener(waitingChanged);
        if (Waiting.listener == waitingChanged) Waiting.listener = null;
        Account.removeListener(this);
        super.onPause();
    }

    @Override
    public void onChatsChanged() {
        render();
    }

    @Override
    public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
    }

    /**
     * Back from the archived chats to all of them, on Android 13+ where onBackPressed isn't called (an
     * OnBackInvokedCallback, made only there: the class doesn't exist before).
     */
    private Object archivedBack;

    private void setArchivedView(boolean on) {
        if (showArchived == on) return;
        archivedMode(on);
        render();
    }

    /** As setArchivedView, without drawing again (render itself may call it). */
    private void archivedMode(boolean on) {
        showArchived = on;
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        if (archivedBack == null) archivedBack = (android.window.OnBackInvokedCallback) () -> setArchivedView(false);
        android.window.OnBackInvokedCallback cb = (android.window.OnBackInvokedCallback) archivedBack;
        if (on) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(cb);
    }

    @Override
    public void onBackPressed() { // Android 11 and 12
        if (showArchived) setArchivedView(false);
        else super.onBackPressed();
    }

    private void render() {
        list.removeAllViews();
        navSlot.removeAllViews();
        navSlot.addView(bottomNav(this, NAV_CHATS, hub.runningCount()));

        // ---- header: soft pastel gradient banner, Kiki mascot with mood, greeting, model pill, Online dot
        SetupState setup = new SetupState(this);
        boolean ready = setup.canRun();
        // archived chats: a view of their own, one tap from the top (it was a section at the very end of the list)
        final List<Sessions.Session> archived = new ArrayList<>(); // (a helper's chat is listed by its parent's)
        for (Sessions.Session ses : hub.sessions.all)
            if (ses.parent.isEmpty() && ses.archived && !ses.running && !ses.messages.isEmpty()) archived.add(ses);
        java.util.Collections.sort(archived, (a, b) -> Long.compare(b.updated, a.updated));
        int archivedCount = archived.size();
        if (archivedCount == 0 && showArchived) archivedMode(false); // the last one was taken out of the archive

        // mood: a chat is running → Kiki is thinking (blinks); otherwise happy/idle
        boolean anyRunning = false;
        for (Sessions.Session ses : hub.sessions.all) if (ses.running) { anyRunning = true; break; }
        String moodState = anyRunning ? "working" : "idle";
        Emotes.Emote mood = Emotes.forState(moodState);

        LinearLayout banner = column(this);
        banner.setPaddingRelative(dp(this, 20), dp(this, 16), dp(this, 16), dp(this, 16));
        banner.setBackground(headerGradient());
        banner.setClipToOutline(true);
        banner.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(MainActivity.this, 24));
            }
        });

        LinearLayout headRow = row(this);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        // mascot tile: rounded, soft surface, the Kiki cat face with a mood
        FrameLayout mascot = new FrameLayout(this);
        mascot.setBackgroundColor(Theme.withAlpha(DARK ? 0x1A1714 : 0xFFFFFF, DARK ? 0x22 : 0xCC));
        mascot.setClipToOutline(true);
        mascot.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(MainActivity.this, 16));
            }
        });
        ImageView moodFace = new ImageView(this);
        moodFace.setImageResource(mood.drawable);
        moodFace.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mascot.addView(moodFace, new FrameLayout.LayoutParams(dp(this, 40), dp(this, 40), Gravity.CENTER));
        headRow.addView(mascot, new LinearLayout.LayoutParams(dp(this, 52), dp(this, 52)));

        LinearLayout headTexts = column(this);
        headTexts.setPaddingRelative(dp(this, 14), 0, 0, 0);
        // time-based greeting (friendly rounded face), with the user's name when set
        String name = Prefs.userName(this);
        String greet = greeting(this, name);
        TextView greeting = text(this, greet, 17, TEXT);
        greeting.setTypeface(rounded(this, 700));
        greeting.setLineSpacing(0, 1.05f);
        headTexts.addView(greeting);
        // model chip on its own small pill row
        LinearLayout modelRow = row(this);
        modelRow.setPaddingRelative(0, dp(this, 8), 0, 0);
        TextView modelPill = monoText(this, Account.nameOf(Prefs.backend(this))
                + ("opencode".equals(Prefs.backend(this)) && Prefs.warmDaemon(this) ? " · turbo" : ""), 11, ON_ACCENT);
        modelPill.setPaddingRelative(dp(this, 9), dp(this, 3), dp(this, 9), dp(this, 3));
        modelPill.setBackground(rounded(this, ACCENT, 999));
        modelRow.addView(modelPill);
        headTexts.addView(modelRow);
        // status: a small green Online dot (details live in Settings)
        LinearLayout status = row(this);
        status.setPaddingRelative(0, dp(this, 6), 0, 0);
        status.addView(dot(this, ready ? OK : ACCENT, 7));
        TextView st = text(this, ready ? getString(R.string.main_status_online)
                : getString(R.string.main_status_setup, setup.count(), 5), 12, ready ? OK : MUTED);
        st.setPaddingRelative(dp(this, 7), 0, 0, 0);
        st.setTypeface(sans(this, 600));
        status.addView(st);
        headTexts.addView(status);
        headRow.addView(headTexts, weight1());

        // compact icon buttons (archive / My Day / Lab / Search)
        if (archivedCount > 0 || showArchived) {
            android.widget.ImageButton arch = iconButton(this, showArchived ? R.drawable.ms_arrow_back : R.drawable.ms_archive,
                    getString(showArchived ? R.string.main_archived_back : R.string.main_archived_open), TEXT);
            arch.setOnClickListener(v -> setArchivedView(!showArchived));
            headRow.addView(arch, new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        }
        android.widget.ImageButton myDayBtn = iconButton(this, R.drawable.ms_auto_awesome, "Kiki · My Day & Routines", ACCENT);
        myDayBtn.setOnClickListener(v -> go(KikiHubActivity.class));
        headRow.addView(myDayBtn, new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        android.widget.ImageButton labBtn = iconButton(this, R.drawable.ms_build_circle, "Kiki Feature Lab", ACCENT);
        labBtn.setOnClickListener(v -> go(KikiLabActivity.class));
        headRow.addView(labBtn, new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        android.widget.ImageButton search = iconButton(this, R.drawable.ms_search, getString(R.string.search_title), TEXT);
        search.setOnClickListener(v -> go(SearchActivity.class));
        headRow.addView(search, new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        banner.addView(headRow, full());
        list.addView(banner, full());

        // blinking while thinking: a gentle alpha pulse on the mascot
        if (mascotAnim != null) { mascotAnim.cancel(); mascotAnim = null; }
        mascotImg = moodFace;
        if (anyRunning) {
            mascotAnim = android.animation.ObjectAnimator.ofFloat(moodFace, "alpha", 0.6f, 1f);
            mascotAnim.setDuration(900);
            mascotAnim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            mascotAnim.setRepeatMode(android.animation.ValueAnimator.REVERSE);
            mascotAnim.start();
        } else {
            moodFace.setAlpha(1f);
        }
        TextView chatsTitle = largeTitle(this, getString(showArchived ? R.string.main_archived_title : R.string.ui_nav_chats));
        chatsTitle.setTypeface(rounded(this, 700));
        list.addView(chatsTitle, full());
        if (showArchived) { // only the archived chats, newest first
            if (!archived.isEmpty()) list.addView(chatGroup(archived, MUTED), inset(this));
            return;
        }

        // Kiki · My Day & Routines Personal Companion Card
        LinearLayout kikiCard = column(this);
        kikiCard.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        kikiCard.setBackground(outlined(this, CARD, 20, Theme.withAlpha(ACCENT, 0x45), 1));
        LinearLayout kcTop = row(this);
        kcTop.setGravity(Gravity.CENTER_VERTICAL);
        kcTop.addView(icon(this, R.drawable.ms_auto_awesome, ACCENT, 20));
        LinearLayout kcTexts = column(this);
        kcTexts.setPaddingRelative(dp(this, 10), 0, dp(this, 8), 0);
        TextView kcTitle = title(this, "My Day with Kiki", 15);
        kcTitle.setTypeface(rounded(this, 700));
        kcTexts.addView(kcTitle);
        int openTasks = KikiCompanion.openTaskCount(this);
        int[] hp = KikiCompanion.habitProgressToday(this);
        int streak = KikiCompanion.maxStreak(this);
        int activeRoutines = 0;
        for (Sessions.Session rs : hub.sessions.all)
            if (rs.schedule != null && !rs.schedule.paused) activeRoutines++;
        String summaryLine = openTasks + " task" + (openTasks == 1 ? "" : "s")
                + " · " + hp[0] + "/" + hp[1] + " habits"
                + (streak > 0 ? " · 🔥 " + streak + "d" : "")
                + (activeRoutines > 0 ? " · ⏰ " + activeRoutines + " routine" + (activeRoutines == 1 ? "" : "s") : " · Calendar & routines");
        kcTexts.addView(text(this, summaryLine, 12, MUTED));
        kcTop.addView(kcTexts, weight1());
        kcTop.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 20));
        kcTop.setOnClickListener(v -> go(KikiHubActivity.class));
        kikiCard.addView(kcTop, full());

        LinearLayout kcActions = row(this);
        kcActions.setPaddingRelative(0, dp(this, 12), 0, 0);
        String[][] kikiChips = {
                {"☀️ Brief", "brief"},
                {"🎙️ Talk", "talk"},
                {"📅 Plan", "hub"},
                {"🧪 Lab", "lab"},
        };
        for (int ki = 0; ki < kikiChips.length; ki++) {
            final String mode = kikiChips[ki][1];
            TextView pill = new TextView(this);
            pill.setText(kikiChips[ki][0]);
            pill.setTextColor(ki == 0 ? ON_ACCENT : ACCENT_TEXT);
            pill.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
            pill.setTypeface(sans(this, 700));
            pill.setGravity(Gravity.CENTER);
            pill.setSingleLine(true);
            pill.setEllipsize(TextUtils.TruncateAt.END);
            pill.setPaddingRelative(dp(this, 6), dp(this, 9), dp(this, 6), dp(this, 9));
            pill.setBackground(rounded(this, ki == 0 ? ACCENT : ACCENT_SOFT, 999));
            pill.setOnClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK);
                if ("hub".equals(mode)) {
                    go(KikiHubActivity.class);
                } else if ("lab".equals(mode)) {
                    go(KikiLabActivity.class);
                } else if ("brief".equals(mode)) {
                    Sessions.Session s = hub.create(Prefs.backend(this));
                    startActivity(new Intent(this, ChatActivity.class)
                            .putExtra("id", s.id)
                            .putExtra("draft", "Give me my Kiki daily briefing out loud! Check my calendar, tasks, and habits and help me plan today.")
                            .putExtra("autoSend", true));
                } else {
                    Sessions.Session s = hub.create(Prefs.backend(this));
                    startActivity(new Intent(this, ChatActivity.class)
                            .putExtra("id", s.id)
                            .putExtra("startVoice", true));
                }
            });
            LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            if (ki > 0) klp.setMarginStart(dp(this, 8));
            kcActions.addView(pill, klp);
        }
        kikiCard.addView(kcActions, full());
        LinearLayout.LayoutParams kcp = full();
        kcp.leftMargin = kcp.rightMargin = dp(this, 16);
        kcp.topMargin = dp(this, 10);
        list.addView(kikiCard, kcp);

        if (!ready || setup.next() >= 0 && setup.next() < 3) {
            LinearLayout warn = row(this);
            warn.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 12), dp(this, 14));
            warn.setBackground(rounded(this, ACCENT_SOFT, 20));
            warn.addView(icon(this, R.drawable.ms_build_circle, ACCENT_TEXT, 24));
            LinearLayout wt = column(this);
            wt.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
            wt.addView(title(this, getString(R.string.main_setup_title), 15));
            int n = setup.next();
            wt.addView(text(this, n >= 0 ? getString(R.string.main_setup_next, SetupState.step(n))
                    : getString(R.string.main_setup_next_accessibility), 13, MUTED));
            warn.addView(wt, weight1());
            warn.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            warn.setOnClickListener(v -> go(SetupActivity.class));
            LinearLayout.LayoutParams wp = full();
            wp.leftMargin = wp.rightMargin = dp(this, 16);
            wp.topMargin = dp(this, 12);
            wp.bottomMargin = 0;
            list.addView(warn, wp);
        }

        List<Waiting.Item> waiting = Waiting.all(this);
        if (!waiting.isEmpty()) { // replies the rules wrote that wait for the user's OK
            List<String> names = new ArrayList<>();
            for (Waiting.Item it : waiting) if (!names.contains(it.who)) names.add(it.who);
            LinearLayout wb = row(this);
            wb.setGravity(Gravity.CENTER_VERTICAL);
            wb.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 12), dp(this, 14));
            wb.setBackground(rounded(this, ACCENT_SOFT, 20));
            wb.addView(icon(this, R.drawable.ms_chat_bubble, ACCENT_TEXT, 24));
            LinearLayout wt = column(this);
            wt.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
            wt.addView(title(this, getString(R.string.waiting_title) + " · " + waiting.size(), 15));
            wt.addView(text(this, getString(R.string.waiting_banner_text, android.text.TextUtils.join(", ", names)), 13, MUTED));
            wb.addView(wt, weight1());
            wb.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            wb.setOnClickListener(v -> go(WaitingActivity.class));
            LinearLayout.LayoutParams wp = full();
            wp.leftMargin = wp.rightMargin = dp(this, 16);
            wp.topMargin = dp(this, 12);
            wp.bottomMargin = 0;
            list.addView(wb, wp);
        }

        // approvals and questions waiting in the bubble, one row each: a tap opens the chat with its card
        Bubble bubble = BuddyService.get() == null ? null : BuddyService.get().bubble();
        List<String[]> cards = bubble == null ? new ArrayList<>() : bubble.openCards();
        if (!cards.isEmpty()) {
            list.addView(sectionHeader(getString(R.string.waiting_title), cards.size()));
            LinearLayout g = group(this);
            for (String[] c : cards) addToGroup(this, g, cardRow(c, bubble), 52); // a 24dp icon: text at 14+24+14
            list.addView(g, inset(this));
        }

        List<Sessions.Session> working = new ArrayList<>(), pinned = new ArrayList<>(), recent = new ArrayList<>();
        int totalVisible = 0;
        for (Sessions.Session ses : hub.sessions.all) {
            if (!ses.parent.isEmpty()) continue; // a helper: its parent's chat lists it
            if (!ses.running && (ses.messages.isEmpty() || ses.archived)) continue;
            totalVisible++;
            if ("opencode".equals(chatFilter) && !"opencode".equals(ses.backend)) continue;
            if ("pinned".equals(chatFilter) && !ses.pinned) continue;
            if ("working".equals(chatFilter) && !ses.running) continue;
            if (ses.running) working.add(ses);
            else if (ses.pinned) pinned.add(ses);
            else recent.add(ses);
        }
        if (totalVisible > 1) {
            android.widget.HorizontalScrollView fScroll = new android.widget.HorizontalScrollView(this);
            fScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout fRow = row(this);
            fRow.setPaddingRelative(dp(this, 16), dp(this, 6), dp(this, 16), dp(this, 2));
            String[][] filters = {
                    {"all", "All"},
                    {"opencode", "OpenCode"},
                    {"pinned", getString(R.string.main_section_pinned)},
                    {"working", getString(R.string.main_section_working)},
            };
            for (int fi = 0; fi < filters.length; fi++) {
                final String fKey = filters[fi][0];
                boolean active = fKey.equals(chatFilter);
                TextView fp = text(this, filters[fi][1], 13, active ? ON_ACCENT : TEXT2);
                fp.setTypeface(sans(this, active ? 600 : 500));
                fp.setPaddingRelative(dp(this, 14), dp(this, 7), dp(this, 14), dp(this, 7));
                fp.setBackground(active ? rounded(this, ACCENT, 999) : outlined(this, CARD, 999, OUTLINE, 1));
                fp.setOnClickListener(v -> {
                    chatFilter = fKey;
                    render();
                });
                LinearLayout.LayoutParams flp = wrap();
                if (fi > 0) flp.setMarginStart(dp(this, 8));
                fRow.addView(fp, flp);
            }
            fScroll.addView(fRow);
            list.addView(fScroll, full());
        }
        java.util.Collections.sort(pinned, (a, b) -> Long.compare(b.updated, a.updated));
        java.util.Collections.sort(recent, (a, b) -> Long.compare(b.updated, a.updated));
        if (bubble != null) java.util.Collections.sort(working, (a, b) -> Boolean.compare(bubble.waitingIn(b), bubble.waitingIn(a)));
        if (!working.isEmpty()) {
            list.addView(sectionHeader(getString(R.string.main_section_working), working.size()));
            list.addView(chatGroup(working, ACCENT), inset(this)); // icy blue — active
        }
        if (!pinned.isEmpty()) {
            list.addView(sectionLabel(this, getString(R.string.main_section_pinned)));
            list.addView(chatGroup(pinned, 0xFF8B7CFF), inset(this)); // lavender — kept close
        }
        if (!recent.isEmpty()) {
            list.addView(sectionLabel(this, getString(R.string.main_section_recent)));
            list.addView(chatGroup(recent, 0xFFD97757), inset(this)); // peach/coral — everyday
        }
        if (!archived.isEmpty()) { // one row at the end that opens them (as the archive button at the top does)
            LinearLayout head = listRow(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPaddingRelative(dp(this, 20), dp(this, 18), dp(this, 20), dp(this, 10));
            head.addView(text(this, getString(R.string.main_section_archived, archived.size()), 14, MUTED), weight1());
            head.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            head.setOnClickListener(v -> setArchivedView(true));
            list.addView(head, full());
        }
        if (working.isEmpty() && pinned.isEmpty() && recent.isEmpty() && archived.isEmpty()) {
            LinearLayout empty = column(this);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPaddingRelative(dp(this, 28), dp(this, 44), dp(this, 28), 0);
            FrameLayout heroTile = new FrameLayout(this);
            GradientDrawable hg = new GradientDrawable();
            hg.setOrientation(GradientDrawable.Orientation.TL_BR);
            hg.setColors(DARK ? new int[]{0xFF2A3A6B, 0xFF3B2E5E} : new int[]{0xFFCFE8FF, 0xFFE2D9FF});
            hg.setCornerRadius(dp(this, 22));
            heroTile.setBackground(hg);
            heroTile.setClipToOutline(true);
            heroTile.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View v, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(MainActivity.this, 22));
                }
            });
            ImageView heroFace = new ImageView(this);
            Emotes.Emote wave = Emotes.byId("wave");
            heroFace.setImageResource(wave != null ? wave.drawable : R.drawable.emote_happy);
            heroFace.setScaleType(ImageView.ScaleType.FIT_CENTER);
            heroTile.addView(heroFace, new FrameLayout.LayoutParams(dp(this, 56), dp(this, 56), Gravity.CENTER));
            empty.addView(heroTile, new LinearLayout.LayoutParams(dp(this, 78), dp(this, 78)));
            TextView et = text(this, !"all".equals(chatFilter) ? "No matching chats" : getString(R.string.main_empty_title), 18, TEXT);
            et.setTypeface(rounded(this, 700));
            et.setPaddingRelative(0, dp(this, 14), 0, dp(this, 4));
            et.setGravity(Gravity.CENTER);
            empty.addView(et);
            TextView es = text(this, !"all".equals(chatFilter) ? "Switch back to All to see your other conversations."
                    : getString(R.string.main_empty_text), 14, MUTED);
            es.setGravity(Gravity.CENTER);
            es.setLineSpacing(0, 1.15f);
            empty.addView(es);
            list.addView(empty, full());
        }
    }

    /** The soft pastel header gradient: icy blue → lavender → peach (tinted, never flat gray). */
    private GradientDrawable headerGradient() {
        GradientDrawable g = new GradientDrawable();
        g.setOrientation(GradientDrawable.Orientation.TL_BR);
        if (DARK) {
            g.setColors(new int[]{0xFF2A3A6B, 0xFF3B2E5E, 0xFF5A3A4E}); // deep icy / lavender / plum
        } else {
            g.setColors(new int[]{0xFFCFE8FF, 0xFFE2D9FF, 0xFFFBDDE6}); // icy blue / lavender / peach
        }
        g.setCornerRadius(dp(this, 24));
        return g;
    }

    /** A friendly time-of-day greeting, with the user's name and a sunny emoji. */
    private String greeting(Context c, String name) {
        int h = java.time.LocalTime.now().getHour();
        int wordRes;
        boolean day;
        if (h < 5) { wordRes = R.string.greet_night; day = false; }
        else if (h < 12) { wordRes = R.string.greet_morning; day = true; }
        else if (h < 17) { wordRes = R.string.greet_afternoon; day = true; }
        else if (h < 21) { wordRes = R.string.greet_evening; day = false; }
        else { wordRes = R.string.greet_night; day = false; }
        String phrase = c.getString(wordRes);
        String emoji = c.getString(day ? R.string.greet_sun : R.string.greet_moon);
        if (name == null || name.isEmpty()) return phrase + " " + emoji;
        return c.getString(R.string.greet_with_name, phrase, name, emoji);
    }

    private View sectionHeader(String label, int count) {
        LinearLayout r = row(this);
        TextView l = sectionLabel(this, label);
        l.setPaddingRelative(dp(this, 20), dp(this, 20), dp(this, 8), dp(this, 8));
        r.addView(l);
        TextView n = text(this, String.valueOf(count), 12, ON_ACCENT);
        n.setTypeface(sans(this, 700));
        n.setGravity(Gravity.CENTER);
        n.setMinWidth(dp(this, 20));
        n.setPaddingRelative(dp(this, 6), dp(this, 1), dp(this, 6), dp(this, 1));
        n.setBackground(rounded(this, ACCENT, 10));
        LinearLayout.LayoutParams np = wrap();
        np.topMargin = dp(this, 12);
        n.setLayoutParams(np);
        r.addView(n);
        return r;
    }

    /** A card waiting in the bubble ({chat id, text, "ask" or ""}, see Bubble.openCards). */
    private View cardRow(String[] card, Bubble bubble) {
        Sessions.Session ses = card[0] == null ? null : hub.sessions.find(card[0]);
        LinearLayout r = listRow(this);
        r.setPaddingRelative(dp(this, 14), dp(this, 14), dp(this, 14), dp(this, 14));
        r.addView(icon(this, "ask".equals(card[2]) ? R.drawable.ms_chat_bubble : R.drawable.ms_shield_person, ACCENT, 24));
        LinearLayout col = column(this);
        col.setPaddingRelative(dp(this, 14), 0, 0, 0);
        col.addView(single(title(this, ses != null ? ses.label() : card.length > 3 && card[3] != null ? card[3]
                : getString(R.string.main_card_other_session), 15)));
        TextView t = text(this, card[1].replace('\n', ' '), 14, MUTED);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t);
        r.addView(col, weight1());
        r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
        r.setOnClickListener(v -> {
            bubble.bringForward(card[0], card[1]);
            if (ses != null) open(ses);
            else bubble.expand(); // another session's card has no chat: it is answered in the bubble
        });
        return r;
    }

    /** Chats in one rounded card, a hairline between them. */
    private LinearLayout chatGroup(List<Sessions.Session> chats, int accentColor) {
        LinearLayout g = group(this);
        for (Sessions.Session s : chats) addToGroup(this, g, chatRow(s, accentColor));
        return g;
    }

    private View chatRow(final Sessions.Session ses, int sectionAccent) {
        LinearLayout r = listRow(this);
        r.setPaddingRelative(dp(this, 14), dp(this, 14), dp(this, 14), dp(this, 14));
        // color-coded left accent strip for the section (working / pinned / recent)
        View accent = new View(this);
        accent.setBackgroundColor(Theme.withAlpha(sectionAccent, DARK ? 0xCC : 0x99));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(this, 4), LinearLayout.LayoutParams.MATCH_PARENT);
        ap.gravity = Gravity.CENTER_VERTICAL;
        ap.setMarginStart(0);
        accent.setLayoutParams(ap);
        r.addView(accent, 0);
        r.addView(agentTile(this, ses.backend));
        LinearLayout col = column(this);
        col.setPaddingRelative(dp(this, 14), 0, 0, 0);

        LinearLayout first = row(this);
        first.addView(single(title(this, ses.label(), 15)), weight1());
        if (ses.pinned && !ses.archived) {
            android.widget.ImageView pin = icon(this, R.drawable.ms_push_pin, MUTED, 14);
            pin.setContentDescription(getString(R.string.chat_pinned_marker));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(dp(this, 14), dp(this, 14));
            pp.setMarginStart(dp(this, 8));
            first.addView(pin, pp);
        }
        if (ses.schedule != null) { // a scheduled task
            android.widget.ImageView clock = icon(this, R.drawable.ms_schedule, MUTED, 14);
            clock.setContentDescription(getString(R.string.schedule_marker));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(this, 14), dp(this, 14));
            cp.setMarginStart(dp(this, 8));
            first.addView(clock, cp);
        }
        TextView time = monoText(this, ago(ses.updated), 12, MUTED);
        time.setPaddingRelative(dp(this, 8), 0, 0, 0);
        first.addView(time);
        if (ses.unread) {
            View d = dot(this, ACCENT, 8);
            ((LinearLayout.LayoutParams) d.getLayoutParams()).setMarginStart(dp(this, 6));
            first.addView(d);
        }
        col.addView(first, full());

        TextView meta = single(text(this, "", 12, MUTED));
        android.text.SpannableStringBuilder mb = new android.text.SpannableStringBuilder(Account.nameOf(ses.backend) + " · ");
        int ms = mb.length();
        mb.append(Models.shortModel(ses));
        mb.setSpan(new android.text.style.TypefaceSpan(mono(this, 400)), ms, mb.length(), 0);
        meta.setText(mb);
        meta.setPaddingRelative(0, dp(this, 2), 0, 0);
        col.addView(meta);
        if (ses.running) {
            Bubble b = BuddyService.get() == null ? null : BuddyService.get().bubble();
            TextView s = single(monoText(this, b != null && b.waitingIn(ses) ? getString(R.string.main_chat_waiting)
                    : ses.status.isEmpty() ? getString(R.string.main_chat_working) : ses.status, 12, ACCENT_TEXT));
            s.setPaddingRelative(0, dp(this, 4), 0, dp(this, 6));
            col.addView(s);
            col.addView(thinBar(this));
        } else {
            String last = "";
            for (int i = ses.messages.size() - 1; i >= 0; i--) {
                Sessions.Msg m = ses.messages.get(i);
                if ((m.kind == Bubble.Kind.BUDDY || m.kind == Bubble.Kind.USER) && !m.preview().isEmpty()) {
                    String preview = Ui.linkText(m.preview()).replace('\n', ' ');
                    last = m.kind == Bubble.Kind.USER ? getString(R.string.main_chat_last_you, preview) : preview;
                    break;
                }
            }
            if (!last.isEmpty()) {
                TextView l = text(this, last, 14, TEXT2);
                l.setLineSpacing(0, 1.1f);
                l.setMaxLines(2);
                l.setEllipsize(TextUtils.TruncateAt.END);
                l.setPaddingRelative(0, dp(this, 4), 0, 0);
                col.addView(l);
            }
        }
        r.addView(col, weight1());
        r.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK);
            open(ses);
        });
        r.setOnLongClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            chatMenu(ses);
            return true;
        });
        return r;
    }

    /** A long press on a chat: rename, pin, archive or delete it. */
    private void chatMenu(Sessions.Session ses) {
        LinearLayout c = column(this);
        TextView h = single(title(this, ses.label(), 18));
        h.setPaddingRelative(0, 0, 0, dp(this, 8));
        c.addView(h);
        final Dialog[] d = new Dialog[1];
        c.addView(menuRow(getString(R.string.chat_menu_rename), TEXT, () -> {
            d[0].dismiss();
            renameSheet(ses);
        }), full());
        if (!ses.archived) c.addView(menuRow(getString(ses.pinned ? R.string.chat_menu_unpin : R.string.chat_menu_pin), TEXT, () -> {
            d[0].dismiss();
            hub.setPinned(ses, !ses.pinned);
        }), full());
        c.addView(menuRow(getString(ses.archived ? R.string.chat_menu_unarchive : R.string.chat_menu_archive), TEXT, () -> {
            d[0].dismiss();
            hub.setArchived(ses, !ses.archived);
            if (ses.archived) android.widget.Toast.makeText(this, ses.schedule != null || !ses.later.isEmpty()
                    ? R.string.chat_archived_scheduled : R.string.chat_archived, android.widget.Toast.LENGTH_SHORT).show();
        }), full());
        c.addView(menuRow(getString(R.string.main_delete_action), ERR, () -> {
            d[0].dismiss();
            deleteSheet(ses);
        }), full());
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    private View menuRow(String label, int color, Runnable onTap) {
        LinearLayout r = listRow(this);
        r.setPaddingRelative(dp(this, 4), dp(this, 14), dp(this, 4), dp(this, 14));
        r.addView(text(this, label, 16, color), weight1());
        r.setOnClickListener(v -> onTap.run());
        return r;
    }

    /** The chat's name: empty goes back to its first message. */
    private void renameSheet(Sessions.Session ses) {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.chat_rename_title), 18));
        android.widget.EditText name = new android.widget.EditText(this);
        name.setText(ses.title);
        name.setSelectAllOnFocus(true);
        name.setHint(R.string.chat_rename_hint);
        name.setHintTextColor(MUTED);
        name.setTextColor(TEXT);
        name.setTextSize(15);
        name.setSingleLine(true);
        name.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        name.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        LinearLayout.LayoutParams np = full();
        np.topMargin = dp(this, 12);
        c.addView(name, np);
        android.widget.Button save = button(this, getString(R.string.chat_rename_save), true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 52));
        sp.topMargin = dp(this, 14);
        c.addView(save, sp);
        Dialog d = bottomSheet(this, c);
        save.setOnClickListener(v -> {
            hub.rename(ses, name.getText().toString());
            d.dismiss();
        });
        name.setOnEditorActionListener((v, id, ev) -> {
            save.performClick();
            return true;
        });
        android.view.Window w = d.getWindow();
        if (w != null) w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.show();
        name.requestFocus();
    }

    /** New chat: the row that says where the chat will work, and changes it. */
    private View worksInRow(final String[] where) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 12));
        r.setBackgroundResource(ripple(this, false));
        r.addView(icon(this, R.drawable.ms_folder, ACCENT_TEXT, 22));
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 14), 0, dp(this, 8), 0);
        t.addView(text(this, getString(R.string.new_chat_works_in), 13, MUTED));
        final TextView v = text(this, getString(R.string.chat_own_folder), 15, TEXT);
        t.addView(v);
        r.addView(t, weight1());
        r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
        r.setOnClickListener(x -> whereSheet(where[0], rel -> {
            where[0] = rel;
            v.setText(rel == null ? getString(R.string.chat_own_folder) : rel);
        }));
        return r;
    }

    /** A folder of its own, or one of the workspace's projects to continue. */
    private void whereSheet(final String now, final java.util.function.Consumer<String> pick) {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.new_chat_where_title), 18));
        final LinearLayout rows = column(this);
        rows.setPaddingRelative(0, dp(this, 6), 0, 0);
        c.addView(rows, full());
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(c);
        final Dialog d = bottomSheet(this, sv);
        rows.addView(whereRow(getString(R.string.chat_own_folder), getString(R.string.chat_own_folder_info), now == null, () -> {
            pick.accept(null);
            d.dismiss();
        }), full());
        new Thread(() -> {
            final List<String> names = new ArrayList<>();
            try {
                String[] kids = FilePlaces.folder(this, null, FilePlaces.work(this)).list();
                if (kids != null) for (String k : kids) {
                    FilePlaces.Entry e = FilePlaces.stat(new java.io.File(FilePlaces.work(this), k));
                    if (e != null && e.dir && !e.hidden() && FilePlaces.offeredProject(k)) names.add(k);
                }
            } catch (Exception ignored) {
            }
            java.util.Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
            runOnUiThread(() -> {
                if (names.isEmpty()) return;
                TextView h = text(this, getString(R.string.new_chat_continue_project), 13, MUTED);
                h.setPaddingRelative(dp(this, 4), dp(this, 12), 0, dp(this, 2));
                rows.addView(h);
                for (String n : names) rows.addView(whereRow(n, null, n.equals(now), () -> {
                    pick.accept(n);
                    d.dismiss();
                }), full());
            });
        }, "new-chat-projects").start();
        d.show();
    }

    private View whereRow(String name, String sub, boolean on, Runnable tap) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 4), dp(this, 10), dp(this, 4), dp(this, 10));
        r.setBackgroundResource(ripple(this, false));
        r.addView(icon(this, R.drawable.ms_folder, on ? ACCENT_TEXT : MUTED, 22));
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 14), 0, dp(this, 8), 0);
        t.addView(text(this, name, 15, TEXT));
        if (sub != null) t.addView(text(this, sub, 13, MUTED));
        r.addView(t, weight1());
        if (on) r.addView(icon(this, R.drawable.ms_check, ACCENT_TEXT, 22));
        r.setOnClickListener(v -> tap.run());
        return r;
    }

    /**
     * Deleting a chat. One with a folder of its own that has something in it asks whether the folder goes too (ticked:
     * it is that chat's alone); a project folder, or one another chat works in, is never offered.
     */
    private void deleteSheet(final Sessions.Session ses) {
        final java.io.File own = ses.incognito ? null : hub.ownFolderOf(ses);
        new Thread(() -> {
            final long size = own == null ? 0 : folderSize(own);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (size <= 0) {
                    confirmSheet(this, getString(R.string.main_delete_title), ses.label(), getString(R.string.main_delete_action), true,
                            () -> hub.delete(ses));
                    return;
                }
                LinearLayout c = column(this);
                c.addView(title(this, getString(R.string.main_delete_title), 18));
                TextView name = text(this, ses.label(), 14, MUTED);
                name.setPaddingRelative(0, dp(this, 4), 0, dp(this, 8));
                c.addView(name);
                final boolean[] with = {true};
                LinearLayout sw = switchRow(this, getString(R.string.delete_own_folder),
                        ses.folder + " · " + android.text.format.Formatter.formatShortFileSize(this, size), true, on -> with[0] = on);
                sw.setPaddingRelative(dp(this, 4), dp(this, 8), dp(this, 4), dp(this, 12));
                c.addView(sw, full());
                final Dialog[] d = new Dialog[1];
                LinearLayout btns = row(this);
                android.widget.Button no = button(this, getString(android.R.string.cancel), false);
                android.widget.Button yes = button(this, getString(R.string.main_delete_action), false);
                yes.setTextColor(ERR); // (as every sheet that deletes)
                yes.setBackground(rounded(this, ERR_SOFT, 12));
                btns.addView(no, new LinearLayout.LayoutParams(0, dp(this, 48), 1));
                LinearLayout.LayoutParams yp = new LinearLayout.LayoutParams(0, dp(this, 48), 1);
                yp.setMarginStart(dp(this, 10));
                btns.addView(yes, yp);
                c.addView(btns, full());
                d[0] = bottomSheet(this, c);
                no.setOnClickListener(v -> d[0].dismiss());
                yes.setOnClickListener(v -> {
                    d[0].dismiss();
                    hub.delete(ses, with[0]);
                });
                d[0].show();
            });
        }, "own-folder-size").start();
    }

    /** What a folder holds, in bytes (links aren't followed; it stops counting at 50,000 files). */
    private static long folderSize(java.io.File dir) {
        final long[] sum = {0, 0};
        try {
            java.nio.file.Files.walkFileTree(dir.toPath(), new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                @Override
                public java.nio.file.FileVisitResult visitFile(java.nio.file.Path f, java.nio.file.attribute.BasicFileAttributes a) {
                    sum[0] += a.size();
                    return ++sum[1] > 50_000 ? java.nio.file.FileVisitResult.TERMINATE : java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFileFailed(java.nio.file.Path f, java.io.IOException e) {
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
            });
        } catch (Exception ignored) {
        }
        return sum[1] == 0 ? 0 : Math.max(1, sum[0]);
    }

    private void newChatSheet() {
        LinearLayout c = column(this);
        TextView h = title(this, getString(R.string.main_new_chat), 18);
        h.setPaddingRelative(0, 0, 0, dp(this, 8));
        c.addView(h);
        final Dialog[] d = new Dialog[1];
        // Linux tools for the new chat: the Settings default to start with; agents can't flip it, as in Settings
        final boolean[] dev = {Prefs.devMode(this)};
        LinearLayout sw = protect(switchRow(this, getString(R.string.chat_linux_tools),
                getString(R.string.chat_linux_tools_info), dev[0], on -> dev[0] = on));
        sw.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 12));
        c.addView(sw, full());
        // where the chat works: a folder of its own unless the user continues a project (null: its own)
        final String[] where = {null};
        c.addView(worksInRow(where), full());
        String def = Prefs.backend(this);
        for (Account acc : Account.ALL) {
            String[] a = {acc.agent, acc.name(), acc.tagline()};
            // agents that aren't set up are greyed out; tapping one opens its setup instead of a chat
            boolean ready = SetupState.signedIn(this, acc.agent);
            if (!ready) a[2] = getString(SetupState.installed(this, acc.agent) ? R.string.main_new_chat_not_signed_in
                    : R.string.main_new_chat_not_installed);
            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
            r.setBackgroundResource(ripple(this, false));
            if (!ready) r.setAlpha(0.45f);
            r.addView(agentTile(this, a[0]));
            LinearLayout t = column(this);
            t.setPaddingRelative(dp(this, 14), 0, 0, 0);
            LinearLayout tr = row(this);
            tr.addView(title(this, a[1], 15));
            if (a[0].equals(def)) {
                TextView tag = monoText(this, getString(R.string.main_new_chat_default), 11, ACCENT_TEXT);
                tag.setPaddingRelative(dp(this, 6), dp(this, 1), dp(this, 6), dp(this, 1));
                tag.setBackground(rounded(this, ACCENT_SOFT, 6));
                LinearLayout.LayoutParams tp = wrap();
                tp.setMarginStart(dp(this, 8));
                tr.addView(tag, tp);
            }
            if (acc.freeTier()) {
                LinearLayout.LayoutParams tp = wrap();
                tp.setMarginStart(dp(this, 8));
                tr.addView(freeTag(this), tp);
            }
            t.addView(tr);
            t.addView(text(this, a[2], 13, MUTED));
            r.addView(t, weight1());
            r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            r.setOnClickListener(v -> {
                d[0].dismiss();
                if (ready) {
                    Sessions.Session made = hub.create(a[0], true, dev[0]);
                    if (where[0] != null) hub.setFolder(made, where[0]);
                    open(made);
                }
                else startActivity(new Intent(this, SignInActivity.class).putExtra("agent", a[0]));
            });
            c.addView(r, full());
        }
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    static String ago(long t) {
        long s = Math.max(0, (System.currentTimeMillis() - t) / 1000);
        if (s < 60) return BuddyApp.str(R.string.main_ago_now);
        if (s < 3600) return BuddyApp.plural(R.plurals.main_ago_minutes, (int) (s / 60), s / 60);
        if (s < 86400) return BuddyApp.plural(R.plurals.main_ago_hours, (int) (s / 3600), s / 3600);
        return BuddyApp.plural(R.plurals.main_ago_days, (int) (s / 86400), s / 86400);
    }

    private void go(Class<?> c) {
        startActivity(new Intent(this, c));
    }

    private void open(Sessions.Session ses) {
        hub.select(ses);
        startActivity(new Intent(this, ChatActivity.class).putExtra("id", ses.id));
    }
}
