"""AI Connections — the phone's AddConnectionActivity, for the laptop.

One-tap provider presets: pick a provider, paste your key, choose a model —
saved to Kiki's Smart Router AND to OpenCode's keys file (~/.kiki/opencode-keys.env),
exactly like the phone's 1-tap API key setup. No extra effort."""
import json
import subprocess
import urllib.request
from pathlib import Path

import gi
gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, Gtk  # noqa: E402

from . import config  # noqa: E402

# id → (label, base_url, default model, env var for OpenCode's keys file)
PRESETS = {
    # ---- LOCAL (free, private, offline)
    "ollama":    ("🦙  Ollama (local)", "http://127.0.0.1:11434/v1", "llama3.2:3b", ""),
    "lmstudio":  ("💻  LM Studio (local)", "http://127.0.0.1:1234/v1", "", ""),
    "llamacpp":  ("🔧  llama.cpp (local)", "http://127.0.0.1:8080/v1", "", ""),
    "jan":       ("📦  Jan (local)", "http://127.0.0.1:1337/v1", "", ""),
    "opencode":  ("☁️  OpenCode", "http://127.0.0.1:4097/v1", "", ""),
    # ---- CLOUD FREE TIERS
    "openrouter": ("🆓  OpenRouter (FREE models)", "https://openrouter.ai/api/v1",
                   "google/gemma-4-26b-a4b-it:free", "OPENROUTER_API_KEY"),
    "groq":      ("⚡  Groq (free tier)", "https://api.groq.com/openai/v1",
                  "llama-3.3-70b-versatile", "GROQ_API_KEY"),
    "cerebras":  ("🔥  Cerebras (free tier)", "https://api.cerebras.ai/v1",
                  "llama-3.3-70b", "CEREBRAS_API_KEY"),
    "gemini":    ("✨  Google Gemini (free tier)",
                  "https://generativelanguage.googleapis.com/v1beta/openai/",
                  "gemini-2.0-flash", "GEMINI_API_KEY"),
    "github":    ("🐙  GitHub Models (free)", "https://models.inference.ai.azure.com",
                  "gpt-4o-mini", "GITHUB_TOKEN"),
    "mistral":   ("🌬️  Mistral (free tier)", "https://api.mistral.ai/v1",
                  "mistral-small-latest", "MISTRAL_API_KEY"),
    "deepseek":  ("🌊  DeepSeek", "https://api.deepseek.com/v1",
                  "deepseek-chat", "DEEPSEEK_API_KEY"),
    "together":  ("🤝  Together (free tier)", "https://api.together.xyz/v1",
                  "meta-llama/Llama-3.3-70B-Instruct-Turbo-Free", "TOGETHER_API_KEY"),
    "nvidia":    ("💚  NVIDIA NIM (free)", "https://integrate.api.nvidia.com/v1",
                  "meta/llama-3.1-70b-instruct", "NVIDIA_API_KEY"),
    # ---- CLOUD PAID (bring your own key)
    "openai":    ("🤖  OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", "OPENAI_API_KEY"),
    "grok":      ("⚡  Grok (xAI)", "https://api.x.ai/v1", "grok-2-latest", "XAI_API_KEY"),
    "custom":    ("✏️  Custom OpenAI-compatible", "http://localhost:8000/v1", "", ""),
}


def write_opencode_keys(engines: list) -> None:
    """Mirror the phone's ~/.buddy/opencode-keys.env so OpenCode picks up keys."""
    lines = ["# Written by Kiki Connections (same as the phone's opencode-keys.env)"]
    for engine in engines:
        key = engine.get("api_key") or ""
        if not key:
            continue
        env = PRESETS.get(engine.get("id", ""), ("", "", "", ""))[3]
        if env:
            lines.append(f"{env}={key}")
        if engine.get("base_url") and engine.get("id") in ("openai", "custom", "lmstudio"):
            lines.append(f"OPENAI_BASE_URL={engine['base_url']}")
    path = config.KIKI_DIR / "opencode-keys.env"
    path.write_text("\n".join(lines) + "\n")
    try:
        path.chmod(0o600)
    except OSError:
        pass


def test_engine(base_url: str, api_key: str) -> str:
    """GET /models on an OpenAI-compatible endpoint — 'ok' or the error."""
    if ":4097" in base_url:
        # the local OpenCode server speaks /api/..., so list models through the CLI
        import subprocess
        from pathlib import Path
        script = Path(__file__).resolve().parent / "opencode-run.sh"
        try:
            result = subprocess.run(["bash", str(script), "models"],
                                    capture_output=True, text=True, timeout=30)
            lines = [line for line in (result.stdout or "").splitlines()
                     if "/" in line][:60]
            return ("ok|" + ",".join(lines)) if lines else \
                "error|OpenCode has no models yet — run 'kiki login' once first"
        except Exception as err:
            return f"error|{err}"
    headers = {}
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"
    request = urllib.request.Request(base_url.rstrip("/") + "/models", headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=6) as response:
            data = json.loads(response.read())
        models = [m.get("id", "") for m in data.get("data", [])]
        if "openrouter" in base_url:
            free = sorted(m for m in models if m.endswith(":free"))
            models = free + [m for m in models if not m.endswith(":free")]
        models = models[:120]
        return "ok|" + ",".join(models)
    except Exception as err:
        return f"error|{err}"


class ConnectionsWindow(Adw.ApplicationWindow):
    def __init__(self, app):
        super().__init__(application=app, title="Kiki — AI Connections",
                         default_width=540, default_height=680)
        self._engine = {"id": "custom", "label": "Custom", "base_url": "", "model": "",
                        "api_key": "", "kind": "api", "daily_limit": 0}
        self._build()
        self.present()

    # ------------------------------------------------------------------ ui
    def _build(self):
        toolbar = Adw.ToolbarView()
        header = Adw.HeaderBar()
        header.set_title_widget(Adw.WindowTitle.new(
            "AI Connections", "One tap, paste your key, done — like on your phone"))
        toolbar.add_top_bar(header)
        self.set_content(toolbar)

        outer = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=14)
        outer.set_margin_top(16)
        outer.set_margin_bottom(24)
        outer.set_margin_start(18)
        outer.set_margin_end(18)
        clamp = Adw.Clamp(maximum_size=600, tightening_threshold=520)
        clamp.set_child(outer)
        toolbar.set_content(clamp)

        # ---- provider presets (the phone's connection list)
        group = Adw.PreferencesGroup(title="Choose your provider",
                                     description="Kiki routes each message to the healthiest engine")
        outer.append(group)
        flow = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.SINGLE, max_children_per_line=3,
                           min_children_per_line=2)
        flow.add_css_class("card")
        for pid, (label, _url, _model, _env) in PRESETS.items():
            btn = Gtk.Button(label=label)
            btn.add_css_class("flat")
            btn.set_size_request(150, 46)
            btn.connect("clicked", self._pick_preset(pid))
            flow.insert(btn, -1)
        outer.append(flow)

        # ---- one-tap LOCAL models (free & private, like the phone's local mode)
        local_btn = Gtk.Button(label="🏠  Local Models — free & private setup")
        local_btn.add_css_class("pill")
        local_btn.add_css_class("suggested-action")
        local_btn.connect("clicked", self._setup_local)
        outer.append(local_btn)

        # ---- fields
        form = Adw.PreferencesGroup(title="Engine settings")
        outer.append(form)
        self._url = Adw.EntryRow(title="Base URL")
        form.add(self._url)
        self._model = Adw.EntryRow(title="Model", text="")
        form.add(self._model)
        self._key = Adw.PasswordEntryRow(title="API key")
        self._key.set_tooltip_text("Stored in ~/.kiki/config.json (chmod 600) and OpenCode's keys file")
        form.add(self._key)
        self._limit = Adw.EntryRow(title="Daily call limit", text="0")
        self._limit.set_tooltip_text("0 = unlimited (local models)")
        form.add(self._limit)

        # ---- fetch models
        fetch = Gtk.Button(label="🔎  Fetch available models")
        fetch.add_css_class("pill")
        fetch.connect("clicked", self._fetch_models)
        outer.append(fetch)

        self._models_list = Gtk.StringList()
        self._models = Gtk.DropDown(model=self._models_list)
        self._models.set_sensitive(False)
        self._models.connect("notify::selected", self._model_picked)
        outer.append(self._models)

        # ---- actions
        row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
        test = Gtk.Button(label="✓  Test & Save")
        test.add_css_class("suggested-action")
        test.add_css_class("pill")
        test.connect("clicked", self._save)
        row.append(test)
        self._status = Gtk.Label(label="", xalign=0, hexpand=True, wrap=True)
        self._status.add_css_class("dim-label")
        row.append(self._status)
        outer.append(row)

        # ---- saved engines
        self._saved_group = Adw.PreferencesGroup(title="Your engines (Smart Router)")
        outer.append(self._saved_group)
        self._render_saved()

    def _render_saved(self):
        while (child := self._saved_group.get_row_at_index(0)):
            self._saved_group.remove(child)
        engines = config.load().get("engines") or []
        if not engines:
            row = Adw.ActionRow(title="Nothing saved yet — pick a provider above")
            self._saved_group.add(row)
        for engine in engines:
            row = Adw.ActionRow(
                title=f"{engine.get('label', engine.get('id', '?'))} — {engine.get('model', '?')}",
                subtitle=engine.get("base_url", ""))
            remove = Gtk.Button(label="Remove", valign=Gtk.Align.CENTER)
            remove.add_css_class("destructive-action")
            remove.connect("clicked", self._remove_engine(engine.get("id", "")))
            row.add_suffix(remove)
            self._saved_group.add(row)

    # ------------------------------------------------------------------ actions
    def _setup_local(self, _btn):
        """One-tap local models: install Ollama + pull a model + switch engine."""
        import os
        import shutil
        import subprocess
        self._status.set_text(
            "🦙 Local setup started — Ollama + model download (~2-3 min)...")
        kiki = shutil.which("kiki") or os.path.expanduser("~/.local/bin/kiki")
        spawned = False
        for term in (["gnome-terminal", "--"], ["konsole", "-e"], ["xterm", "-e"]):
            try:
                subprocess.Popen(term + ["bash", "-lc", "kiki local setup; exec bash"],
                                 start_new_session=True)
                spawned = True
                break
            except Exception:
                continue
        if not spawned:
            log = "/tmp/kiki-local-setup.log"
            subprocess.Popen(["bash", "-lc", f"'{kiki}' local setup > '{log}' 2>&1"],
                             start_new_session=True)
            self._status.set_text(f"🦙 Setup running in background — log: {log}")

    def _pick_preset(self, pid):
        def on_click(_btn):
            label, url, model, _env = PRESETS[pid]
            self._engine["id"] = pid
            self._engine["label"] = label.strip("0123456789. ").strip()
            self._url.set_text(url)
            self._model.set_text(model)
            self._key.set_text("")
            self._status.set_text(f"{label} selected — paste your key and hit Test & Save")
        return on_click

    def _fetch_models(self, _btn):
        result = test_engine(self._url.get_text(), self._key.get_text())
        state, payload = result.split("|", 1)
        self._models_list.splice(0, self._models_list.get_n_items(), [])
        if state == "ok" and payload:
            for name in payload.split(","):
                self._models_list.append(name)
            self._models.set_sensitive(True)
            self._status.set_text(f"{self._models_list.get_n_items()} models found — pick one")
        else:
            self._status.set_text(f"Can't reach the endpoint: {payload[:120]}")

    def _model_picked(self, dropdown, _pspec):
        index = dropdown.get_selected()
        if index < self._models_list.get_n_items():
            self._model.set_text(self._models_list.get_string(index))

    def _save(self, _btn):
        base = self._url.get_text().strip()
        if not base:
            self._status.set_text("Base URL is empty — pick a provider first")
            return
        result = test_engine(base, self._key.get_text())
        state, payload = result.split("|", 1)
        engine = {
            "id": self._engine.get("id", "custom"),
            "label": self._engine.get("label", "Custom"),
            "base_url": base,
            "model": self._model.get_text().strip(),
            "api_key": self._key.get_text().strip(),
            "kind": "local" if any(h in base for h in ("127.0.0.1", "localhost")) else "api",
            "daily_limit": int(self._limit.get_text() or "0"),
        }
        cfg = config.load()
        engines = [e for e in cfg.get("engines", []) if e.get("id") != engine["id"]]
        engines.insert(0, engine)          # saved engine becomes the active one
        cfg["engines"] = engines
        cfg["default_engine"] = engine["id"]
        config.save(cfg)
        write_opencode_keys(engines)
        self._render_saved()
        if state == "ok":
            self._status.set_text(f"✓ Saved & connected — {engine['model'] or 'pick a model'}")
        else:
            self._status.set_text(f"Saved, but the test failed: {payload[:110]}")

    def _remove_engine(self, engine_id):
        def on_click(_btn):
            cfg = config.load()
            cfg["engines"] = [e for e in cfg.get("engines", []) if e.get("id") != engine_id]
            config.save(cfg)
            write_opencode_keys(cfg["engines"])
            self._render_saved()
            self._status.set_text("Removed.")
        return on_click


def run() -> int:
    app = Adw.Application(application_id="org.kiki.Connect")

    def on_activate(application):
        ConnectionsWindow(application)

    app.connect("activate", on_activate)
    return app.run([])
