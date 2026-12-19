"""Proactive Kiki — morning/nightly briefings, recurring routines and
one-off scheduled follow-ups, checked every 30 seconds."""
import threading
from datetime import datetime, timedelta

from . import brain, config, store, tools

DAY_NAMES = {"mon": 0, "tue": 1, "wed": 2, "thu": 3, "fri": 4, "sat": 5, "sun": 6}


def start() -> threading.Thread:
    thread = threading.Thread(target=_loop, daemon=True, name="kiki-scheduler")
    thread.start()
    return thread


def _loop() -> None:
    last_minute = ""
    while True:
        try:
            _tick(last_minute)
            now = datetime.now()
            last_minute = now.strftime("%Y-%m-%d %H:%M")
        except Exception:
            pass
        threading.Event().wait(30)


def _tick(last_minute: str) -> None:
    now = datetime.now()
    stamp = now.strftime("%Y-%m-%d %H:%M")
    if stamp == last_minute:
        return
    cfg = config.load()

    # Morning / nightly briefings
    brief = cfg.get("briefings", {})
    hhmm = now.strftime("%H:%M")
    if hhmm == brief.get("morning") and brief.get("morning_enabled"):
        _fire("morning", "Good morning! Deliver the morning daily_briefing now: "
                         "run daily_briefing, then greet the user warmly and walk them "
                         "through their day in a few friendly sentences.")
    if hhmm == brief.get("night") and brief.get("night_enabled"):
        _fire("night", "It's the nightly check-in: run daily_briefing, celebrate what got "
                       "done today, gently note what's left, and wish them a cosy night.")

    # Recurring routines
    for routine in store.routines_all():
        if not routine.get("enabled") or routine.get("last_run", "").startswith(stamp[:10]):
            continue
        if routine.get("time") != hhmm:
            continue
        if not _day_matches(routine.get("days", "daily"), now):
            continue
        store.routine_mark(routine["id"])
        _fire(routine["label"], routine.get("prompt") or
              f"It's time for your routine '{routine['label']}'. Run daily_briefing and check in.")

    # One-off scheduled follow-ups
    for item in store.scheduled_due(now):
        _fire("follow-up", f"Scheduled follow-up the user asked for earlier. "
                           f"Deliver it now as Kiki: {item['text']}")


def _day_matches(days: str, now: datetime) -> bool:
    days = (days or "daily").strip().lower()
    if days in ("daily", "every day", "all"):
        return True
    if days == "weekdays":
        return now.weekday() < 5
    if days == "weekends":
        return now.weekday() >= 5
    wanted = {DAY_NAMES.get(d.strip()[:3], -1) for d in days.split(",")}
    return now.weekday() in wanted


def _fire(label: str, prompt_text: str) -> None:
    """Schedule → fire → deliver → acknowledge (audit P0-6). Every fire gets a
    receipt in the action log; a failed delivery retries once, then files a
    missed-reminder card instead of silently dropping."""
    from datetime import datetime as _dt
    fired_at = _dt.now().isoformat(timespec="seconds")
    tools.UI.notify(f"Kiki · {label}", "On it — putting this together for you…")
    try:
        reply = brain.system_run(prompt_text, speak=True)
    except Exception as err:
        reply = f"(could not prepare: {err})"
    delivered = False
    for attempt in (1, 2):                    # one retry before declaring a miss
        try:
            tools.UI.push("kiki", f"**{label}** · {reply}")
            delivered = True
            break
        except Exception:
            if attempt == 1:
                continue
    stamp = (_dt.now().isoformat(timespec="seconds") if delivered else "delivery_failed")
    store.action_log_add("reminder", {"label": label},
                         f"fired_at={fired_at} delivered_at={stamp} {str(reply)[:80]}",
                         0.0)
    if not delivered:
        try:                                   # missed-reminder card, never silent
            tools.UI.notify(f"Kiki · missed: {label}",
                            "Delivery failed — say 'reminders' and I'll show what you missed.")
            store.scheduled_add(_dt.now().strftime("%Y-%m-%d %H:%M"),
                                f"[missed reminder retry] {label}: {prompt_text[:100]}")
        except Exception:
            pass
    tools.UI.notify(f"Kiki · {label}", reply[:180])
