package app.buddy.assistant;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import static app.buddy.assistant.Ui.*;

/**
 * Kiki's Self-Evolving Feature Lab ("🧪 Kiki Feature Lab"):
 * - Live "Building in Background" banner while Kiki builds a new feature, with a tap to open its builder log
 * - 💡 Kiki's Suggestions: proposed ideas with Approve & Build / Dismiss
 * - ⚡ Live Feature Toggle Switches: flip ON/OFF, ✅ Tested status, ▶ Test/Run, ✏️ Ask Kiki to Edit
 * - ➕ Ask Kiki to Build New Feature dialog
 * Kiki builds new functions in the background, self-tests them, and delivers them as toggle switches
 * controllable from here and by voice/chat.
 */
public class KikiLabActivity extends Screen {
    private LinearLayout body;
    private final Runnable labListener = () -> {
        if (!isFinishing() && !isDestroyed()) render();
    };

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
        TextView t = title(this, "🧪 Kiki Feature Lab", 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());

        body = column(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPaddingRelative(dp(this, 12), dp(this, 8), dp(this, 12), dp(this, 24));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        root.addView(scroll, full());

        setContentView(root);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        KikiExtensions.addListener(labListener);
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        KikiExtensions.removeListener(labListener);
    }

    private void render() {
        body.removeAllViews();
        List<KikiExtensions.Ext> all = KikiExtensions.snapshot(this);
        int building = KikiExtensions.buildingCount(this);

        // ---- Building in Background banner (with a tap to open the builder session log)
        for (final KikiExtensions.Ext e : all) {
            if (!"building".equals(e.status)) continue;
            LinearLayout banner = card(this);
            banner.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 12), dp(this, 12));
            banner.setBackground(rounded(this, Theme.withAlpha(Ui.ACCENT, 0x1F), 16));
            TextView head = title(this, e.emoji + "  Building: " + e.title, 15);
            head.setTextColor(Ui.ACCENT);
            banner.addView(head);
            TextView sub = text(this, "Kiki is writing & self-testing this feature in the background. You'll get a notification when it's ready as a toggle switch.", 13, Ui.MUTED);
            sub.setPaddingRelative(0, dp(this, 4), 0, dp(this, 8));
            banner.addView(sub);
            Button openLog = button(this, "📋 Open Builder Log", true);
            openLog.setOnClickListener(v -> openBuilderLog(e));
            banner.addView(openLog, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            body.addView(banner, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        if (building > 0) {
            body.addView(gap(this, 8), full());
        }

        // ---- 💡 Kiki's Suggestions
        List<KikiExtensions.Ext> proposed = new java.util.ArrayList<>();
        for (KikiExtensions.Ext e : all) if ("proposed".equals(e.status)) proposed.add(e);
        if (!proposed.isEmpty()) {
            body.addView(sectionLabel(this, "💡 Kiki's Suggestions"));
            for (final KikiExtensions.Ext e : proposed) {
                LinearLayout card = card(this);
                card.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 12), dp(this, 12));
                TextView head = title(this, e.emoji + " " + e.title, 15);
                head.setTextColor(Ui.ACCENT);
                card.addView(head);
                if (e.description != null && !e.description.isEmpty()) {
                    TextView d = text(this, e.description, 13, Ui.MUTED);
                    d.setPaddingRelative(0, dp(this, 4), 0, dp(this, 8));
                    card.addView(d);
                }
                LinearLayout row = row(this);
                row.setGravity(Gravity.END);
                Button dismiss = button(this, "Dismiss", false);
                dismiss.setOnClickListener(v -> {
                    KikiExtensions.dismissProposal(this, e.id);
                    render();
                });
                row.addView(dismiss);
                Button approve = button(this, "✅ Approve & Build", true);
                approve.setOnClickListener(v -> {
                    KikiExtensions.approveAndBuild(this, e.id);
                    render();
                    if (Prefs.speakReplies(this)) Voice.speak(this, "Theek hai bestie, main iska build start kar rahi hoon!");
                });
                row.addView(approve);
                card.addView(row);
                body.addView(card, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            body.addView(gap(this, 8), full());
        }

        // ---- ⚡ Live Feature Toggles
        List<KikiExtensions.Ext> ready = new java.util.ArrayList<>();
        for (KikiExtensions.Ext e : all) if ("ready".equals(e.status)) ready.add(e);
        body.addView(sectionLabel(this, "⚡ Live Feature Toggles  (" + KikiExtensions.activeToggleCount(this) + " ON)"));
        if (ready.isEmpty()) {
            TextView empty = text(this, "No toggles yet. Ask Kiki to build a new feature, or approve one of her suggestions.", 13, Ui.MUTED);
            body.addView(empty);
        }
        for (final KikiExtensions.Ext e : ready) {
            LinearLayout row = switchRow(this, e.emoji + " " + e.title,
                    (e.description != null && !e.description.isEmpty()) ? e.description : e.kind,
                    e.enabled, on -> {
                        KikiExtensions.setEnabled(this, e.id, on);
                        render();
                        if (Prefs.speakReplies(this)) {
                            Voice.speak(this, (on ? "On kar diya " : "Off kar diya ") + e.title + " bestie!");
                        }
                    });
            body.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            // status + actions under the switch
            LinearLayout meta = row(this);
            meta.setPaddingRelative(dp(this, 16), dp(this, 2), dp(this, 16), dp(this, 8));
            TextView status = text(this, (e.lastTestOk ? "✅ Tested" : "⚠️ Needs test")
                    + (e.testCommand != null && !e.testCommand.isEmpty() ? " · " + e.testCommand : ""), 12, Ui.MUTED);
            meta.addView(status, weight1());
            Button test = button(this, "▶ Test", false);
            test.setOnClickListener(v -> {
                KikiExtensions.runTest(this, e.id);
                render();
                Toast.makeText(this, e.lastTestOk ? "✅ " + e.title + " passed" : "⚠️ " + e.title + " needs a look",
                        Toast.LENGTH_SHORT).show();
            });
            meta.addView(test);
            Button edit = button(this, "✏️ Edit", false);
            edit.setOnClickListener(v -> askEdit(e));
            meta.addView(edit);
            body.addView(meta, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        // ---- ➕ Ask Kiki to Build New Feature
        body.addView(gap(this, 12), full());
        Button ask = button(this, "➕ Ask Kiki to Build New Feature", true);
        ask.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        ask.setOnClickListener(v -> askNewFeature());
        body.addView(ask, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    /** Open the builder session's log in the chat screen (the background build's chat). */
    private void openBuilderLog(KikiExtensions.Ext e) {
        if (e.builderSessionId == null || e.builderSessionId.isEmpty()) {
            Toast.makeText(this, "Builder is starting up…", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, ChatActivity.class);
        i.putExtra("session", e.builderSessionId);
        startActivity(i);
    }

    /** ✏️ Ask Kiki to edit an existing feature: tell Kiki what to change, she rebuilds in the background. */
    private void askEdit(KikiExtensions.Ext e) {
        final Dialog d = new Dialog(this);
        d.setTitle("✏️ Edit · " + e.title);
        LinearLayout c = column(this);
        c.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 12));
        final EditText ed = new EditText(this);
        ed.setHint("Tell Kiki what to change about " + e.title + "…");
        c.addView(ed);
        LinearLayout row = row(this);
        row.setGravity(Gravity.END);
        Button cancel = button(this, "Cancel", false);
        cancel.setOnClickListener(v -> d.dismiss());
        row.addView(cancel);
        Button send = button(this, "Send to Kiki", true);
        send.setOnClickListener(v -> {
            String spec = ed.getText().toString().trim();
            if (spec.isEmpty()) {
                Toast.makeText(this, "Likho bestie, kya change karna hai!", Toast.LENGTH_SHORT).show();
                return;
            }
            KikiExtensions.requestNewFeatureBuild(this, e.title, e.emoji, "Edit " + e.title + ": " + spec);
            d.dismiss();
            render();
            if (Prefs.speakReplies(this)) Voice.speak(this, "Theek hai bestie, main iske liye background mein kaam kar rahi hoon!");
        });
        row.addView(send);
        c.addView(row);
        d.setContentView(c);
        d.show();
    }

    /** ➕ Ask Kiki to build a brand-new feature. */
    private void askNewFeature() {
        final Dialog d = new Dialog(this);
        d.setTitle("➕ Build a New Feature");
        LinearLayout c = column(this);
        c.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 12));
        final EditText nameEt = new EditText(this);
        nameEt.setHint("Feature ka naam (jaise 'Expense Tracker')");
        c.addView(nameEt);
        c.addView(gap(this, 8), full());
        final EditText descEt = new EditText(this);
        descEt.setHint("Kya karna hai? (detail se likho)");
        c.addView(descEt);
        LinearLayout row = row(this);
        row.setGravity(Gravity.END);
        Button cancel = button(this, "Cancel", false);
        cancel.setOnClickListener(v -> d.dismiss());
        row.addView(cancel);
        Button build = button(this, "✅ Build it", true);
        build.setOnClickListener(v -> {
            String title = nameEt.getText().toString().trim();
            String spec = descEt.getText().toString().trim();
            if (title.isEmpty()) {
                Toast.makeText(this, "Naam toh likho bestie!", Toast.LENGTH_SHORT).show();
                return;
            }
            if (spec.isEmpty()) spec = title;
            KikiExtensions.requestNewFeatureBuild(this, title, "✨", spec);
            d.dismiss();
            render();
            if (Prefs.speakReplies(this)) Voice.speak(this, "Awesome bestie! Main ab iska build start kar rahi hoon, thodi der mein taiyar hoga!");
        });
        row.addView(build);
        c.addView(row);
        d.setContentView(c);
        d.show();
    }

    // small gap helper
    private View gap(Context c, int dp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, dp)));
        return v;
    }

    // a card-like container (outlined, as in the other screens)
    private LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(outlined(c, Ui.CARD, 18, Ui.OUTLINE, 1));
        return l;
    }
}
