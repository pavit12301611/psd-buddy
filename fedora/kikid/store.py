"""Persistent Kiki stores — same model as the phone: memory, tasks, habits,
routines, scheduled messages, tips and chat history, all under ~/.kiki/."""
import json
import threading
import uuid
from datetime import date, datetime
from pathlib import Path

from .config import KIKI_DIR

_LOCK = threading.RLock()


def _path(name: str) -> Path:
    KIKI_DIR.mkdir(parents=True, exist_ok=True)
    return KIKI_DIR / name


def _read(name: str, default):
    with _LOCK:
        p = _path(name)
        if p.exists():
            try:
                return json.loads(p.read_text())
            except Exception:
                return default
        return default


def _write(name: str, data) -> None:
    with _LOCK:
        _path(name).write_text(json.dumps(data, indent=2, ensure_ascii=False))


# ---------------------------------------------------------------- memory
def memory_all() -> dict:
    return _read("memory.json", {})


def memory_remember(category: str, key: str, value: str, source: str = "",
                    replace: bool = False) -> str:
    """Write with read-back + provenance (audit P0-5). Never silently overwrites
    a different existing value — returns CONFLICT instead so the user decides."""
    mem = memory_all()
    old = mem.get(category, {}).get(key)
    if old is not None and str(old) != str(value) and not replace:
        return (f"CONFLICT: [{category}] {key} already saved as '{old}'. "
                "Ask the user which stands, or call again with replace=true.")
    mem.setdefault(category, {})[key] = value
    _write("memory.json", mem)
    meta = _read("memory_meta.json", {})
    meta.setdefault(category, {})[key] = {
        "source": source or "chat",
        "date": datetime.now().isoformat(timespec="seconds"),
    }
    _write("memory_meta.json", meta)
    back = memory_all().get(category, {}).get(key)          # read-back, not vibes
    if str(back) != str(value):
        return f"FAILED: read-back mismatch — stored '{back}', wanted '{value}'"
    return (f"SAVED & VERIFIED: [{category}] {key} = {back} "
            f"(source: {source or 'chat'}, {datetime.now():%Y-%m-%d})")


def memory_meta(category: str = "", key: str = "") -> dict:
    meta = _read("memory_meta.json", {})
    if category and key:
        return meta.get(category, {}).get(key, {})
    return meta.get(category, {}) if category else meta


def memory_forget(category: str, key: str) -> str:
    mem = memory_all()
    if key in mem.get(category, {}):
        del mem[category][key]
        _write("memory.json", mem)
        meta = _read("memory_meta.json", {})
        meta.get(category, {}).pop(key, None)
        _write("memory_meta.json", meta)
        back = memory_all().get(category, {}).get(key)      # verify the delete
        return (f"FORGOTTEN & VERIFIED: [{category}] {key} is gone"
                if back is None else f"FAILED: still present: {back}")
    return f"Nothing remembered under [{category}] {key}"


def memory_clear() -> str:
    _write("memory.json", {})
    return "long-term memory cleared"


def seed_about() -> None:
    """Load the user's public profile (about_user.json) into memory — idempotent."""
    try:
        path = Path(__file__).with_name("about_user.json")
        data = json.loads(path.read_text(encoding="utf-8"))
        have = (memory_all().get("profile") or {})
        for k, v in data.items():
            if k not in have:
                memory_remember("profile", k, str(v))
    except Exception:
        pass


def memory_text() -> str:
    seed_about()
    mem = memory_all()
    if not mem:
        return "(no memories yet)"
    out = []
    for cat, items in mem.items():
        for key, value in items.items():
            out.append(f"- [{cat}] {key}: {value}")
    return "\n".join(out)


# ---------------------------------------------------------------- tasks
def tasks_all() -> list:
    return _read("tasks.json", [])


def tasks_add(text: str, priority: str = "normal", due: str = "") -> str:
    tasks = tasks_all()
    task = {
        "id": uuid.uuid4().hex[:8],
        "text": text,
        "priority": priority if priority in ("low", "normal", "high") else "normal",
        "due": due,
        "done": False,
        "created": datetime.now().isoformat(timespec="seconds"),
    }
    tasks.append(task)
    _write("tasks.json", tasks)
    return f"Task added ({task['id']}): {text}" + (f" — due {due}" if due else "")


def tasks_set(task_id: str, done: bool) -> str:
    tasks = tasks_all()
    for task in tasks:
        if task["id"].startswith(task_id):
            task["done"] = done
            _write("tasks.json", tasks)
            return f"Task {task['id']} marked {'done' if done else 'open'}."
    return f"No task with id {task_id}."


def tasks_delete(task_id: str) -> str:
    tasks = tasks_all()
    keep = [t for t in tasks if not t["id"].startswith(task_id)]
    if len(keep) == len(tasks):
        return f"No task with id {task_id}."
    _write("tasks.json", keep)
    return f"Task {task_id} deleted."


def tasks_open() -> list:
    return [t for t in tasks_all() if not t["done"]]


# ---------------------------------------------------------------- habits
def habits_all() -> dict:
    return _read("habits.json", {})


def habit_add(name: str) -> str:
    habits = habits_all()
    habits.setdefault(name, {"checkins": [], "created": date.today().isoformat()})
    _write("habits.json", habits)
    return f"Habit tracked: {name}"


def habit_checkin(name: str, day: str = "") -> str:
    day = day or date.today().isoformat()
    habits = habits_all()
    if name not in habits:
        habits[name] = {"checkins": [], "created": day}
    if day not in habits[name]["checkins"]:
        habits[name]["checkins"].append(day)
        habits[name]["checkins"].sort()
    _write("habits.json", habits)
    return f"Checked in '{name}' for {day}. Streak: {habit_streak(name)} day(s) 🔥"


def habit_streak(name: str) -> int:
    info = habits_all().get(name)
    if not info or not info.get("checkins"):
        return 0
    days = [date.fromisoformat(d) for d in info["checkins"]]
    streak, cursor = 0, date.today()
    if cursor not in days:
        from datetime import timedelta
        cursor -= timedelta(days=1)
    dayset = set(days)
    while cursor in dayset:
        streak += 1
        cursor = cursor.fromordinal(cursor.toordinal() - 1)
    return streak


def habits_summary() -> str:
    habits = habits_all()
    if not habits:
        return "(no habits yet)"
    return "\n".join(
        f"- {name}: streak {habit_streak(name)}d, {len(info.get('checkins', []))} check-ins"
        for name, info in habits.items()
    )


# ---------------------------------------------------------------- routines & scheduled
def routines_all() -> list:
    return _read("routines.json", [])


def routine_set(label: str, time_of_day: str, days: str, prompt: str, enabled: bool = True) -> str:
    """days: 'daily' | 'weekdays' | comma list like 'mon,wed,fri'."""
    routines = routines_all()
    for r in routines:
        if r["label"].lower() == label.lower():
            r.update({"time": time_of_day, "days": days, "prompt": prompt, "enabled": enabled})
            _write("routines.json", routines)
            return f"Routine '{label}' updated to {time_of_day} ({days})."
    routines.append({
        "id": uuid.uuid4().hex[:8],
        "label": label, "time": time_of_day, "days": days,
        "prompt": prompt, "enabled": enabled, "last_run": "",
    })
    _write("routines.json", routines)
    return f"Routine '{label}' set for {time_of_day} ({days})."


def routine_delete(label: str) -> str:
    routines = [r for r in routines_all() if r["label"].lower() != label.lower()]
    _write("routines.json", routines)
    return f"Routine '{label}' removed."


def routine_mark(routine_id: str) -> None:
    routines = routines_all()
    for r in routines:
        if r["id"] == routine_id:
            r["last_run"] = datetime.now().isoformat(timespec="seconds")
    _write("routines.json", routines)


def scheduled_all() -> list:
    return _read("scheduled.json", [])


def scheduled_add(when_iso: str, text: str) -> str:
    items = scheduled_all()
    item = {"id": uuid.uuid4().hex[:8], "at": when_iso, "text": text, "done": False}
    items.append(item)
    _write("scheduled.json", items)
    return f"Scheduled for {when_iso}: {text}"


def scheduled_due(now: datetime) -> list:
    due = []
    items = scheduled_all()
    changed = False
    for item in items:
        if item.get("done"):
            continue
        try:
            when = datetime.fromisoformat(item["at"])
        except ValueError:
            continue
        if when <= now:
            item["done"] = True
            changed = True
            due.append(item)
    if changed:
        _write("scheduled.json", items)
    return due


# ---------------------------------------------------------------- tips & history
def tip_save(topic: str, line: str) -> str:
    tips = _path("tips")
    tips.mkdir(exist_ok=True)
    safe = "".join(c for c in topic if c.isalnum() or c in "-_.") or "general"
    p = tips / f"{safe}.md"
    with _LOCK:
        existing = p.read_text() if p.exists() else f"# Tips: {safe}\n"
        p.write_text(existing.rstrip() + f"\n- {line}\n")
    return f"Saved tip for {safe}."


# ------------------------------------------------------------------ tips jar
def tips_all() -> list:
    """Every saved tip (the phone's Tips jar) — parsed from tips/*.md."""
    out = []
    try:
        d = _path("tips")
        if d.is_dir():
            for p in sorted(d.glob("*.md")):
                for line in p.read_text().splitlines():
                    line = line.strip()
                    if line.startswith("- "):
                        out.append({"topic": p.stem, "tip": line[2:].strip()})
    except Exception:
        pass
    return out


# ------------------------------------------------------------------ triggers
def triggers_all() -> list:
    return _read("triggers.json", [])


def trigger_add(when: str, action: str) -> str:
    items = triggers_all()
    tid = f"t{len(items) + 1:03d}"
    items.append({"id": tid, "when": when, "action": action, "enabled": True})
    _write("triggers.json", items)
    return f"Trigger {tid} saved ✓ — jab '{when}' hoga, main '{action}' kar doonga."


def trigger_delete(tid: str) -> str:
    before = len(triggers_all())
    items = [i for i in triggers_all() if i.get("id") != tid]
    _write("triggers.json", items)
    return (f"Trigger {tid} deleted ✓" if len(items) < before
            else f"FAILED: no trigger '{tid}'")


# ------------------------------------------------------------------ usage gauge
def usage_add(kind: str, detail: str = "") -> None:
    """Usage gauge (the phone's Usage/UsageGauge) — daily counters."""
    try:
        day = datetime.now().strftime("%Y-%m-%d")
        data = _read("usage.json", {})
        days = data.setdefault(day, {"messages": 0, "tools": {}})
        if kind == "message":
            days["messages"] = days.get("messages", 0) + 1
        elif kind == "tool":
            tools_map = days.setdefault("tools", {})
            tools_map[detail] = tools_map.get(detail, 0) + 1
        _write("usage.json", data)
    except Exception:
        pass


def usage_stats(days: int = 7) -> dict:
    data = _read("usage.json", {})
    return dict(sorted(data.items())[-max(1, days):])


# ------------------------------------------------------------------ backup
def backup_all() -> str:
    """Pack memory + tasks + habits + routines + tips + triggers (phone's Backup)."""
    try:
        payload = {
            "saved": datetime.now().isoformat(timespec="seconds"),
            "memory": memory_all(),
            "tasks": tasks_all(),
            "habits": habits_all(),
            "routines": routines_all(),
            "tips": tips_all(),
            "triggers": triggers_all(),
            "scheduled": scheduled_all(),
        }
        p = _path(f"backup-{datetime.now():%Y%m%d-%H%M%S}.json")
        p.write_text(json.dumps(payload, indent=2, ensure_ascii=False))
        return f"Backup ready ✓ → {p}"
    except Exception as err:
        return f"FAILED: {err}"


# ------------------------------------------------------------------ search
def history_search(query: str, limit: int = 10) -> list:
    q = (query or "").lower()
    hits = []
    if not q:
        return hits
    for name in ("history.jsonl", "history"):
        try:
            lines = _path(name).read_text(encoding="utf-8").splitlines()
        except Exception:
            continue
        for line in lines:
            try:
                item = json.loads(line)
            except Exception:
                continue
            if q in json.dumps(item, ensure_ascii=False).lower():
                hits.append(item)
            if len(hits) >= limit:
                return hits
    return hits


# ------------------------------------------------------------------ guidelines
_DEFAULT_GUIDELINES = [
    "Plan first: for multi-step work say a one-line plan, then execute step by step.",
    "SEE → ACT → VERIFY for GUI work: screen_state/ui_tree to see, click_button/ui_type "
    "to act, then screen_state or screenshot again to VERIFY before claiming done; "
    "retry up to 3 times with a different approach.",
    "Prefer free, instant paths: built-in commands first, tools next, the AI model last.",
    "Background mode: workflow steps and long jobs open their apps in the background "
    "workspace — never disturb what the user is doing on their screen.",
    "Confirm before risky actions (closing apps, deleting files, sending messages).",
    "Keep replies short and clear; end with what you did + what's next.",
    "If stuck after 2 attempts, stop and ask the user instead of guessing.",
    "Leave the laptop tidy: close leftover dialogs, finish what you started.",
    "Show progress in the step feed so the user always knows what's happening.",
]


def guidelines_all() -> list:
    items = _read("guidelines.json", None)
    if items is None:
        items = [{"id": f"g{i + 1:02d}", "text": t, "enabled": True}
                 for i, t in enumerate(_DEFAULT_GUIDELINES)]
        _write("guidelines.json", items)
    return items


def guideline_add(text: str) -> str:
    text = (text or "").strip()
    if not text:
        return "FAILED: guideline text is empty"
    items = guidelines_all()
    gid = f"g{len(items) + 1:02d}"
    items.append({"id": gid, "text": text, "enabled": True})
    _write("guidelines.json", items)
    return f"Guideline {gid} added ✓ — I'll follow it in every task."


def guideline_delete(gid: str) -> str:
    before = len(guidelines_all())
    items = [g for g in guidelines_all() if g.get("id") != (gid or "").strip()]
    _write("guidelines.json", items)
    return (f"Guideline {gid} removed ✓" if len(items) < before
            else f"FAILED: no guideline '{gid}'")


# ------------------------------------------------------------------ workflows
def workflows_all() -> list:
    return _read("workflows.json", [])


def workflow_add(keyword: str, steps: list) -> str:
    kw = (keyword or "").strip().lower()
    if not kw or len(kw) > 40:
        return "FAILED: keyword must be 1-40 characters"
    clean = []
    for s in (steps or []):
        if isinstance(s, str) and s.strip():
            s = s.strip()
            if len(s) > 200 or "\n" in s:
                return ("FAILED: steps must be ATOMIC actions, not prose — "
                        f"shorten or split this step: {s[:60]}…")
            clean.append(s)
        elif isinstance(s, dict) and s:
            clean.append(s)          # offline step: {"app"/"url"/"path"/"cmd"/"say": ...}
    steps = clean
    if not steps:
        return "FAILED: give at least one step"
    items = [w for w in workflows_all() if w.get("keyword") != kw]
    items.append({"keyword": kw, "steps": steps, "enabled": True,
                  "version": 1, "last_tested_at": None})
    _write("workflows.json", items)
    return (f"Workflow '{kw}' saved ✓ {len(steps)} steps — bas '{kw}' bhejo, "
            "main poora series chala dungi.")


def workflow_tested(keyword: str) -> None:
    """Stamp a run so 'last_tested_at' is real (audit P0-7)."""
    kw = (keyword or "").strip().lower()
    items = workflows_all()
    for w in items:
        if w.get("keyword") == kw:
            w["last_tested_at"] = datetime.now().isoformat(timespec="seconds")
    _write("workflows.json", items)


def workflow_delete(keyword: str) -> str:
    kw = (keyword or "").strip().lower()
    before = len(workflows_all())
    items = [w for w in workflows_all() if w.get("keyword") != kw]
    _write("workflows.json", items)
    return (f"Workflow '{kw}' deleted ✓" if len(items) < before
            else f"FAILED: no workflow '{kw}'")


def workflow_match(text: str):
    t = (text or "").strip().lower().rstrip("!.?").strip()
    for w in workflows_all():
        if w.get("enabled", True) and t == str(w.get("keyword", "")).lower():
            return w
    return None


# ------------------------------------------------------------------ steps
def action_log_add(tool: str, args: dict, result: str, duration: float = 0.0) -> None:
    """What Kiki did and why (audit P1-3) — queryable via 'why did you do that?'."""
    try:
        items = _read("action_log.json", [])
        items.append({
            "at": datetime.now().isoformat(timespec="seconds"),
            "tool": tool,
            "args": {k: str(v)[:80] for k, v in (args or {}).items()},
            "result": (result or "")[:160],
            "ok": not (result or "").startswith(("FAILED", "STOPPED")),
            "secs": round(duration, 2),
        })
        _write("action_log.json", items[-200:])
    except Exception:
        pass


def action_log_all(limit: int = 10) -> list:
    return _read("action_log.json", [])[-limit:]


def step_append(label: str, result: str) -> None:
    """What Kiki is doing, step by step (the phone's StepLog)."""
    try:
        from .config import KIKI_DIR
        KIKI_DIR.mkdir(parents=True, exist_ok=True)
        with open(KIKI_DIR / "steps.jsonl", "a", encoding="utf-8") as fh:
            fh.write(json.dumps({"t": datetime.now().isoformat(timespec="seconds"),
                                 "label": label, "result": (result or "")[:200]},
                                ensure_ascii=False) + "\n")
    except Exception:
        pass


def step_tail(n: int = 20) -> list:
    try:
        from .config import KIKI_DIR
        lines = (KIKI_DIR / "steps.jsonl").read_text(encoding="utf-8").splitlines()
        return [json.loads(line) for line in lines[-n:] if line.strip()]
    except Exception:
        return []


def history_append(role: str, text: str) -> None:
    with _LOCK:
        p = _path("history.jsonl")
        with p.open("a") as f:
            f.write(json.dumps({"t": datetime.now().isoformat(timespec="seconds"),
                                "role": role, "text": text}, ensure_ascii=False) + "\n")


def history_tail(n: int = 30) -> list:
    p = _path("history.jsonl")
    if not p.exists():
        return []
    lines = p.read_text().splitlines()[-n:]
    out = []
    for line in lines:
        try:
            out.append(json.loads(line))
        except Exception:
            pass
    return out


def notes_all() -> list:
    return _read("notes", [])


def notes_add(text: str) -> str:
    data = _read("notes", [])
    data.append(text)
    _write("notes", data)
    return "saved"


def persona_get() -> str:
    from . import config
    return config.load().get("persona", "kiki")


def persona_set(name: str) -> None:
    from . import config
    cfg = config.load()
    cfg["persona"] = name or "kiki"
    config.save(cfg)
