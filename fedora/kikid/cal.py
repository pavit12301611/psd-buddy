"""Calendar — real events via Evolution Data Server when available
(Fedora Workstation ships GNOME Calendar/EDS), with a simple JSON fallback
so Kiki can always schedule and check conflicts."""
import json
import shutil
import subprocess
import uuid
from datetime import datetime, timedelta

from .config import KIKI_DIR

FALLBACK_PATH = KIKI_DIR / "calendar.json"


def _eds_available() -> bool:
    try:
        import gi
        gi.require_version("EDataServer", "1.2")
        gi.require_version("ECal", "2.0")
        return True
    except Exception:
        return shutil.which("gdbus") is not None  # still allow fallback


def events(start: datetime, end: datetime) -> list[dict]:
    """Events between start and end: [{id, title, start, end, location}]."""
    try:
        return _eds_events(start, end)
    except Exception:
        return _json_events(start, end)


def create(title: str, start: datetime, end: datetime, location: str = "",
           reminder_minutes: int = 10) -> str:
    try:
        return _eds_create(title, start, end, location, reminder_minutes)
    except Exception:
        return _json_create(title, start, end, location, reminder_minutes)


def delete(event_id: str) -> str:
    try:
        return _eds_delete(event_id)
    except Exception:
        return _json_delete(event_id)


def conflicts(start: datetime, end: datetime) -> list[dict]:
    return [e for e in events(start, end)
            if _overlaps(start, end, e["start"], e["end"])]


def _overlaps(s1: datetime, e1: datetime, s2s: str, s2e: str) -> bool:
    try:
        s2, e2 = datetime.fromisoformat(s2s), datetime.fromisoformat(s2e)
    except ValueError:
        return False
    return s1 < e2 and s2 < e1


# ---------------------------------------------------------------- EDS
def _eds_events(start: datetime, end: datetime) -> list[dict]:
    """Query GNOME's default calendar through Evolution Data Server's D-Bus."""
    import gi
    gi.require_version("EDataServer", "1.2")
    gi.require_version("ECal", "2.0")
    from gi.repository import ECal, EDataServer, GLib

    client = ECal.Client.connect_sync(
        EDataServer.SourceRegistry.new_sync(None).ref_default_source(
            EDataServer.SOURCE_KIND_EVENT), ECal.ClientKind.EVENTS, None)
    query = f"(occur-in-time-range? (make-time \"{start.strftime('%Y%m%dT%H%M%SZ')}\") " \
            f"(make-time \"{end.strftime('%Y%m%dT%H%M%SZ')}\"))"
    ok, comps = client.get_object_list_sync(query, None)
    result = []
    for comp in (comps or []):
        result.append({
            "id": comp.get_uid(),
            "title": comp.get_summary() or "(untitled)",
            "start": _comp_time(comp, 0),
            "end": _comp_time(comp, 1),
            "location": comp.get_location() or "",
        })
    return result


def _comp_time(comp, which: int) -> str:
    prop = comp.get_dtstart() if which == 0 else comp.get_dtend()
    if prop is None:
        return ""
    t = prop.get_as_date() if hasattr(prop, "get_as_date") else prop
    return str(t)


def _eds_create(title, start, end, location, reminder_minutes) -> str:
    import gi
    gi.require_version("EDataServer", "1.2")
    gi.require_version("ECal", "2.0")
    from gi.repository import ECal, EDataServer

    client = ECal.Client.connect_sync(
        EDataServer.SourceRegistry.new_sync(None).ref_default_source(
            EDataServer.SOURCE_KIND_EVENT), ECal.ClientKind.EVENTS, None)
    comp = ECal.Component()
    comp.set_new_uid(str(uuid.uuid4()))
    comp.set_summary(ECal.ComponentText.new(title))
    if location:
        comp.set_location(ECal.ComponentText.new(location))
    t1 = ECal.ComponentDateTime.new(
        ECal.ComponentDateTime.value_new_from_iso8601(start.strftime("%Y%m%dT%H%M%SZ")), None)
    t2 = ECal.ComponentDateTime.new(
        ECal.ComponentDateTime.value_new_from_iso8601(end.strftime("%Y%m%dT%H%M%SZ")), None)
    comp.set_dtstart(t1)
    comp.set_dtend(t2)
    if reminder_minutes >= 0:
        alarm = ECal.ComponentAlarm.new(f"alarm-{uuid.uuid4().hex[:6]}")
        alarm.set_trigger(ECal.ComponentAlarmTrigger.new_from_duration(
            _duration_minutes(-reminder_minutes)))
        comp.add_alarm(alarm)
    client.create_object_sync(comp, ECal.OperationFlags.NONE, None)
    return f"Event created: {title} ({start:%a %b %d %H:%M}–{end:%H:%M})"


def _duration_minutes(minutes: int):
    from gi.repository import ECal
    return ECal.ComponentDuration.new(minutes * 60, 0)


def _eds_delete(event_id: str) -> str:
    import gi
    gi.require_version("EDataServer", "1.2")
    gi.require_version("ECal", "2.0")
    from gi.repository import ECal, EDataServer

    client = ECal.Client.connect_sync(
        EDataServer.SourceRegistry.new_sync(None).ref_default_source(
            EDataServer.SOURCE_KIND_EVENT), ECal.ClientKind.EVENTS, None)
    client.remove_object_sync(event_id, None, ECal.OperationFlags.NONE, None)
    return f"Event {event_id} deleted."


# ---------------------------------------------------------------- JSON fallback
def _load() -> list:
    if FALLBACK_PATH.exists():
        try:
            return json.loads(FALLBACK_PATH.read_text())
        except Exception:
            return []
    return []


def _save(items: list) -> None:
    KIKI_DIR.mkdir(parents=True, exist_ok=True)
    FALLBACK_PATH.write_text(json.dumps(items, indent=2))


def _json_events(start: datetime, end: datetime) -> list[dict]:
    out = []
    for item in _load():
        try:
            s, e = datetime.fromisoformat(item["start"]), datetime.fromisoformat(item["end"])
        except (KeyError, ValueError):
            continue
        if s < end and start < e:
            out.append(item)
    return out


def _json_create(title, start, end, location, reminder_minutes) -> str:
    items = _load()
    item = {
        "id": uuid.uuid4().hex[:8], "title": title,
        "start": start.isoformat(timespec="minutes"),
        "end": end.isoformat(timespec="minutes"),
        "location": location, "reminder_minutes": reminder_minutes,
    }
    items.append(item)
    _save(items)
    return f"Event created: {title} ({start:%a %b %d %H:%M}–{end:%H:%M})"


def _json_delete(event_id: str) -> str:
    items = _load()
    keep = [i for i in items if not i.get("id", "").startswith(event_id)]
    if len(keep) == len(items):
        return f"No event with id {event_id}."
    _save(keep)
    return f"Event {event_id} deleted."
