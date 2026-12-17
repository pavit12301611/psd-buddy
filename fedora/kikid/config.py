"""Kiki config: ~/.kiki/config.json (kept 0600 — it can hold API keys)."""
import json
import os
from pathlib import Path

KIKI_DIR = Path(os.environ.get("KIKI_HOME", Path.home() / ".kiki"))
CONFIG_PATH = KIKI_DIR / "config.json"

DEFAULTS = {
    "engines": [
        # Smart Router: first healthy engine wins. Local models are the always-ready
        # fallback (no daily limit), API engines are preferred when they have budget.
        {
            "id": "ollama",
            "label": "Ollama (local)",
            "base_url": "http://127.0.0.1:11434/v1",
            "model": "qwen2.5:7b",
            "api_key": "",
            "kind": "local",
            "daily_limit": 0,
        }
    ],
    "default_engine": "",
    "voice": {
        "enabled": True,
        "speak_replies": False,       # when True, every reply is spoken (Live Talk)
        "tts": "auto",                # auto | piper | spd | espeak
        "piper_voice": "",            # e.g. ~/.local/share/piper/voices/en_US-amy-medium.onnx
        "rate": 175,                  # espeak words-per-minute fallback
    },
    "stt": {
        "enabled": True,
        "backend": "auto",            # auto | whisper | api
        "whisper_bin": "whisper",
        "language": "",
    },
    "briefings": {
        "morning": "08:30",
        "morning_enabled": True,
        "night": "21:30",
        "night_enabled": True,
    },
    "bubble": {"visible": True, "x": -1, "y": -1},
    "background_mode": True,                # keep working + notify when the panel is closed
    "buddy_checkins": True,                 # desktop-buddy nudges (rare, contextual)
    "buddy_interval_min": 45,               # minutes between buddy check-ins
    "confirm_shell_commands": True,
    "name": "",
}


def load() -> dict:
    cfg = json.loads(json.dumps(DEFAULTS))  # deep copy
    if CONFIG_PATH.exists():
        try:
            data = json.loads(CONFIG_PATH.read_text())
            _deep_merge(cfg, data)
        except Exception:
            pass
    return cfg


def save(cfg: dict) -> None:
    KIKI_DIR.mkdir(parents=True, exist_ok=True)
    CONFIG_PATH.write_text(json.dumps(cfg, indent=2))
    try:
        os.chmod(CONFIG_PATH, 0o600)
    except OSError:
        pass


def local_mode() -> str:
    """'local' or 'cloud' — what the engines are pointed at right now."""
    cfg = load()
    eng = next((e for e in (cfg.get("engines") or [])
                if e.get("id") == cfg.get("default_engine")), None)
    return "local" if eng and eng.get("kind") == "local" else "cloud"


def _unload_local_model() -> None:
    """Free RAM: evict the local model from memory (Ollama keep_alive=0)."""
    try:
        import json as _json
        import urllib.request as _u
        cfg = load()
        local = next((e for e in (cfg.get("engines") or [])
                      if e.get("kind") == "local" or "11434" in (e.get("base_url") or "")), None)
        model = (local or {}).get("model") or "qwen2.5:1.5b"
        req = _u.Request("http://127.0.0.1:11434/api/generate",
                         data=_json.dumps({"model": model, "keep_alive": 0}).encode(),
                         headers={"Content-Type": "application/json"})
        _u.urlopen(req, timeout=2)
    except Exception:
        pass


def set_local_mode(on: bool, model: str = "") -> str:
    """Toggle LOCAL vs cloud AI (the panel's 🦙 button, `kiki local on/off`).
    Local = Ollama on this machine (free + private + offline)."""
    cfg = load()
    engines = list(cfg.get("engines") or [])
    local = next((e for e in engines
                  if e.get("kind") == "local" or "11434" in (e.get("base_url") or "")), None)
    if on:
        if local is None:
            local = {"id": "ollama", "label": "Ollama (local)",
                     "base_url": "http://127.0.0.1:11434/v1",
                     "model": model or "qwen2.5:1.5b", "api_key": "", "kind": "local"}
            engines.insert(0, local)
        elif model:
            local["model"] = model
        cfg["default_engine"] = local.get("id", "ollama")
    else:
        cfg["default_engine"] = ""        # smart router: free cloud first
        _unload_local_model()             # give the RAM back right away
    cfg["engines"] = engines
    save(cfg)
    return "local" if on else "cloud"


def _deep_merge(base: dict, extra: dict) -> None:
    for key, value in extra.items():
        if isinstance(value, dict) and isinstance(base.get(key), dict):
            _deep_merge(base[key], value)
        else:
            base[key] = value


def engines() -> list:
    return load().get("engines") or DEFAULTS["engines"]
