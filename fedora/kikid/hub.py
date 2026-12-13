"""My Day with Kiki — the phone's KikiHubActivity, as a GTK4/Adw window.

Sections (same order as the phone): greeting hero · 📅 Live Calendar agenda
(Today + Tomorrow) · 🔥 Daily Habits & streaks · ✅ Personal Tasks ·
⏰ Proactive check-ins · 💙 Best-Friend Memory Vault."""
from datetime import datetime, timedelta

import gi
gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, GLib, Gtk  # noqa: E402

from . import cal, config, store  # noqa: E402

CREAM = "#FBF6EF"
PLUM = "#2A2338"


def greeting() -> str:
    hour = datetime.now().hour
    if hour < 12:
        return "Good morning! Let's own today ✨"
    if hour < 17:
        return "Hey bestie! Here's your afternoon flow 💙"
    if hour < 22:
        return "Good evening! Let's wrap up strong 🌙"
    return "Late night mode — I've got your back 💙"


class HubWindow(Adw.ApplicationWindow):
    def __init__(self):
        app = Gtk.Application(application_id="app.buddy.kiki.hub")
        super().__init__(application=app, title="My Day with Kiki",
                         default_width=560, default_height=760)
        self._build()
        app.connect("activate", lambda *_: self.present())
        app.run(None)

    # ------------------------------------------------------------------ ui
    def _build(self):
        toolbar = Adw.ToolbarView()
        header = Adw.HeaderBar()
        header.set_title_widget(Adw.WindowTitle.new("My Day with Kiki", greeting()))
        toolbar.add_top_bar(header)
        self.set_content(toolbar)

        clamp = Adw.Clamp(maximum_size=620, tightening_threshold=520)
        outer = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=18)
        outer.set_margin_top(18)
        outer.set_margin_bottom(24)
        outer.set_margin_start(18)
        outer.set_margin_end(18)
        clamp.set_child(outer)
        toolbar.set_content(clamp)

        # hero greeting card (the phone's hero)
        hero = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        hero.add_css_class("card")
        hero.set_margin_bottom(2)
        g = Gtk.Label(label=greeting(), xalign=0)
        g.add_css_class("title-2")
        hero.append(g)
        sub = Gtk.Label(label="Your day, your habits, your wins — Kiki has the whole picture.",
                        xalign=0)
        sub.add_css_class("dim-label")
        hero.append(sub)
        outer.append(hero)
        outer.append(self._engine_section())

        outer.append(self._calendar_section())
        outer.append(self._habits_section())
        outer.append(self._tasks_section())
        outer.append(self._routines_section())
        outer.append(self._memory_section())
        outer.append(self._tips_section())
        outer.append(self._triggers_section())
        outer.append(self._usage_section())
        outer.append(self._workflows_section())
        outer.append(self._guidelines_section())

    def _section(self, heading, action_label, on_action):
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        title = Gtk.Label(label=heading, xalign=0, hexpand=True)
        title.add_css_class("heading")
        row.append(title)
        if action_label:
            btn = Gtk.Button(label=action_label)
            btn.add_css_class("pill")
            btn.add_css_class("suggested-action")
            btn.connect("clicked", lambda *_: on_action())
            row.append(btn)
        box.append(row)
        return box

    def _engine_section(self):
        from . import config as cfg_mod
        engines = cfg_mod.load().get("engines") or []
        current = engines[0] if engines else None
        label = (f"{current.get('label', current.get('id'))} — {current.get('model', '?')}"
                 if current else "No engine yet — add your API keys & models in one tap")
        box = self._section("🧠  AI Engine & API Keys", "Connect", self._open_connect)
        box.append(self._extra(label))
        return box

    def _open_connect(self):
        import subprocess
        import sys
        from pathlib import Path
        launcher = Path(__file__).resolve().parent.parent / "kikid.py"
        subprocess.Popen([sys.executable, str(launcher), "--connect"])

    def _calendar_section(self):
        box = self._section("📅  Live Calendar Agenda", "+ Event", self._add_event)
        now = datetime.now()
        events = cal.events(now, now + timedelta(days=2))
        if not events:
            box.append(self._empty("Clear today & tomorrow — enjoy the breathing room 🎉"))
        else:
            for event in events[:8]:
                when = event["start"][:16].replace("T", " ")
                tile = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
                tile.add_css_class("card")
                lbl = Gtk.Label(label=f"{when}   {event['title']}", xalign=0, hexpand=True)
                tile.append(lbl)
                if event.get("location"):
                    loc = Gtk.Label(label=event["location"])
                    loc.add_css_class("dim-label")
                    tile.append(loc)
                box.append(tile)
        return box

    def _habits_section(self):
        box = self._section("🔥  Daily Habits & Streaks", "+ Habit", self._add_habit)
        habits = store.habits_all()
        if not habits:
            box.append(self._empty("No habits yet — Kiki will cheer every check-in 💪"))
        for name in habits:
            tile = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
            tile.add_css_class("card")
            streak = store.habit_streak(name)
            lbl = Gtk.Label(label=f"{name}   🔥 {streak}d", xalign=0, hexpand=True)
            tile.append(lbl)
            done_today = datetime.now().date().isoformat() in habits[name].get("checkins", [])
            btn = Gtk.Button(label="✓ Done today" if done_today else "Check in")
            btn.set_sensitive(not done_today)
            btn.connect("clicked", self._checkin(name))
            tile.append(btn)
            box.append(tile)
        return box

    def _tasks_section(self):
        box = self._section("✅  Personal Tasks & Commitments", "+ Task", self._add_task)
        tasks = store.tasks_all()
        if not tasks:
            box.append(self._empty("All clear — nothing pending, bestie ✅"))
        for task in tasks:
            tile = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
            tile.add_css_class("card")
            check = Gtk.CheckButton(active=task["done"])
            check.connect("toggled", self._toggle_task(task))
            tile.append(check)
            due = f"  (due {task['due']})" if task.get("due") else ""
            lbl = Gtk.Label(label=f"{task['text']}{due}  [{task.get('priority', 'normal')}]",
                            xalign=0, hexpand=True, wrap=True)
            if task["done"]:
                lbl.add_css_class("dim-label")
            tile.append(lbl)
            box.append(tile)
        return box

    def _routines_section(self):
        cfg = config.load()
        brief = cfg.get("briefings", {})
        box = self._section("⏰  Proactive Check-ins", None, None)
        for key, label in (("morning", "☀️  Morning Briefing — start the day with Kiki"),
                           ("night", "🌙  Nightly Best-Friend Check-in — wrap up together")):
            tile = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
            tile.add_css_class("card")
            lbl = Gtk.Label(label=f"{label}  @ {brief.get(key, '08:30' if key == 'morning' else '21:30')}",
                            xalign=0, hexpand=True, wrap=True)
            tile.append(lbl)
            switch = Gtk.Switch(active=bool(brief.get(f"{key}_enabled", True)),
                                valign=Gtk.Align.CENTER)
            switch.connect("notify::active", self._toggle_brief(key))
            tile.append(switch)
            box.append(tile)
        routines = [r for r in store.routines_all() if r.get("enabled")]
        for routine in routines:
            box.append(self._extra(f"🔁  {routine['label']} @ {routine['time']} ({routine['days']})"))
        return box

    def _memory_section(self):
        box = self._section("💙  Best-Friend Memory Vault", "+ Memory", self._add_memory)
        memory = store.memory_all()
        entries = [(cat, key, value) for cat, items in memory.items() for key, value in items.items()]
        if not entries:
            box.append(self._empty("Tell Kiki things about you — she remembers across every chat."))
        for cat, key, value in entries[:12]:
            box.append(self._extra(f"[{cat}]  {key} — {value}"))
        return box

    # ------------------------------------------------------------------ helpers
    def _tips_section(self):
        from . import store
        tips = store.tips_all()
        box = self._section("💡  Tips Jar", "Add tip", self._add_tip)
        if not tips:
            box.append(self._empty("No tips yet — save little wins & hacks here."))
        else:
            for t in tips[-3:]:
                box.append(self._extra(f"[{t.get('topic', '?')}] {t.get('tip', '')}"))
        return box

    def _triggers_section(self):
        from . import store
        items = store.triggers_all()
        box = self._section("⚡  Triggers", "Add trigger", self._add_trigger)
        if not items:
            box.append(self._empty(
                "No automations yet — e.g. when app:firefox → open my todo list"))
        else:
            for i in items[-3:]:
                box.append(self._extra(f"{i.get('id')}: when {i.get('when')} → {i.get('action')}"))
        return box

    def _usage_section(self):
        from . import store
        stats = store.usage_stats(3)
        box = self._section("📊  Usage", "Backup", self._backup_now)
        if not stats:
            box.append(self._empty("No usage yet — start chatting!"))
        else:
            for day, v in stats.items():
                n = sum((v.get("tools") or {}).values())
                box.append(self._extra(f"{day}: {v.get('messages', 0)} messages · {n} tool calls"))
        return box

    def _add_tip(self):
        def save(values):
            from . import store
            store.tip_save(values[0], values[1])
        self._dialog("Save a tip", ["Topic", "Tip"], save)

    def _add_trigger(self):
        def save(values):
            from . import tools
            tools.tool_create_trigger(values[0], values[1])
        self._dialog("New trigger",
                     ["When (app:firefox / time:18:30 / file:~/.x)", "Action"], save)

    def _backup_now(self):
        from . import store
        store.backup_all()

    def _workflows_section(self):
        from . import store
        items = store.workflows_all()
        box = self._section("🪄  Task Series (Workflows)", "Add", self._add_workflow)
        if not items:
            box.append(self._empty(
                "Save a list of steps under a keyword — send the keyword, Kiki runs them all."))
        else:
            for w in items[-3:]:
                steps = " → ".join((w.get("steps") or [])[:3])
                box.append(self._extra(f"'{w.get('keyword')}': {steps}"))
        return box

    def _guidelines_section(self):
        from . import store
        guides = store.guidelines_all()
        box = self._section("📐  Guidelines", "Add", self._add_guideline)
        for g in guides[-5:]:
            box.append(self._extra(f"{g.get('id')}: {g.get('text')}"))
        return box

    def _add_workflow(self):
        def save(values):
            from . import store
            steps = [s.strip() for s in values[1].replace(";", "\n").split("\n") if s.strip()]
            store.workflow_add(values[0], steps)
        self._dialog("New task series",
                     ["Keyword (e.g. morning)", "Steps (one per line or ; separated)"], save)

    def _add_guideline(self):
        def save(values):
            from . import store
            store.guideline_add(values[0])
        self._dialog("New guideline", ["Rule to follow in every task"], save)

    def _empty(self, text):
        lbl = Gtk.Label(label=text, xalign=0, wrap=True)
        lbl.add_css_class("dim-label")
        return lbl

    def _extra(self, text):
        tile = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL)
        tile.add_css_class("card")
        lbl = Gtk.Label(label=text, xalign=0, wrap=True)
        tile.append(lbl)
        return tile

    def _dialog(self, title, fields, on_save):
        dialog = Adw.MessageDialog.new(self, title, None)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        entries = {}
        for key, hint in fields:
            entry = Gtk.Entry(hint_text=hint)
            entries[key] = entry
            box.append(entry)
        dialog.set_extra_child(box)
        dialog.add_response("cancel", "Cancel")
        dialog.add_response("save", "Save")
        dialog.set_response_appearance("save", Adw.ResponseAppearance.SUGGESTED)
        dialog.connect("response", lambda d, r: (on_save({k: e.get_text() for k, e in entries.items()})
                                                 if r == "save" else None, d.close()))
        dialog.present()

    def _add_event(self):
        def save(values):
            try:
                start = datetime.fromisoformat(values["start"])
                end = start + timedelta(hours=1)
                store_note = cal.create(values["title"] or "(untitled)", start, end)
                print(store_note)
            except Exception as err:
                print("event error:", err)
            self._reload()
        self._dialog("Add a Calendar Event",
                     [("title", "Title"), ("start", "Start — YYYY-MM-DD HH:MM")], save)

    def _add_task(self):
        def save(values):
            store.tasks_add(values["text"], values.get("priority") or "normal", values.get("due"))
            self._reload()
        self._dialog("Add a Task for Kiki to Track",
                     [("text", "What should Kiki track?"), ("due", "Due (optional)"),
                      ("priority", "low / normal / high")], save)

    def _add_habit(self):
        def save(values):
            store.habit_add(values["name"])
            self._reload()
        self._dialog("Track a New Daily Habit",
                     [("name", "Habit name (e.g. Morning Run, Read 20 pages)")], save)

    def _add_memory(self):
        def save(values):
            store.memory_remember(values.get("category") or "profile",
                                  values["key"], values["value"])
            self._reload()
        self._dialog("Save a Memory",
                     [("category", "Category: profile / people / work / preferences / goals"),
                      ("key", "What is it?"), ("value", "Tell Kiki the detail")], save)

    def _checkin(self, name):
        def on_click(_btn):
            store.habit_checkin(name)
            self._reload()
        return on_click

    def _toggle_task(self, task):
        def on_toggle(check):
            store.tasks_set(task["id"], check.get_active())
        return on_toggle

    def _toggle_brief(self, key):
        def on_toggle(switch, _pspec):
            cfg = config.load()
            cfg.setdefault("briefings", {})[f"{key}_enabled"] = switch.get_active()
            config.save(cfg)
        return on_toggle

    def _reload(self):
        self.set_content(None)
        self._build()
        self.present()


def run() -> int:
    HubWindow()
    return 0
