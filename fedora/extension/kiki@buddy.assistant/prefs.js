// Kiki preferences — engines, voice, briefings and the floating bubble.
import Adw from 'gi://Adw';
import GLib from 'gi://GLib';
import Gtk from 'gi://Gtk';

import {ExtensionPreferences, gettext as _} from 'resource:///org/gnome/Shell/Extensions/js/extensions/prefs.js';

const CONFIG_PATH = `${GLib.get_home_dir()}/.kiki/config.json`;

function loadConfig() {
    try {
        const [, bytes] = GLib.file_get_contents(CONFIG_PATH);
        return JSON.parse(new TextDecoder().decode(bytes));
    } catch (e) {
        return {};
    }
}

function saveConfig(cfg) {
    try {
        GLib.mkdir_with_parents(`${GLib.get_home_dir()}/.kiki`, 0o700);
        GLib.file_set_contents(CONFIG_PATH, JSON.stringify(cfg, null, 2));
    } catch (e) {
        log(`Kiki: could not save config: ${e}`);
    }
}

export default class KikiPrefs extends ExtensionPreferences {
    fillPreferencesWindow(window) {
        this._cfg = loadConfig();
        window.add(this._buildKikiPage());
        window.add(this._buildEnginePage());
        window.add(this._buildRoutinePage());
    }

    _entry(title, subtitle, get, set) {
        const row = new Adw.EntryRow({title});
        if (subtitle)
            row.set_tooltip_text(subtitle); // EntryRow has no 'subtitle' property
        row.text = get() ?? '';
        row.connect('changed', () => set(row.text));
        return row;
    }

    _switch(title, subtitle, get, set) {
        const row = new Adw.SwitchRow({title});
        if (subtitle)
            row.subtitle = subtitle;
        row.set_active(!!get());
        row.connect('notify::active', () => set(row.get_active()));
        return row;
    }

    _buildKikiPage() {
        const page = new Adw.PreferencesPage({title: 'Kiki', icon_name: 'face-smile-big-symbolic'});

        const who = new Adw.PreferencesGroup({title: 'Your Kiki', description: 'She remembers and speaks like your bestie'});
        who.add(this._entry('What should Kiki call you?', 'Your name or nickname',
            () => this._cfg.name ?? '',
            v => { this._cfg.name = v; saveConfig(this._cfg); }));
        page.add(who);

        const voice = new Adw.PreferencesGroup({title: 'Voice', description: 'Talk Live and spoken replies'});
        voice.add(this._switch('Voice replies', 'Kiki speaks every reply aloud',
            () => this._cfg.voice?.speak_replies,
            v => { this._cfg.voice = {...this._cfg.voice, speak_replies: v}; saveConfig(this._cfg); }));
        voice.add(this._switch('Voice enabled', 'Master switch for all speech',
            () => this._cfg.voice?.enabled ?? true,
            v => { this._cfg.voice = {...this._cfg.voice, enabled: v}; saveConfig(this._cfg); }));
        voice.add(this._entry('Piper voice model', 'Path to a .onnx voice (best quality TTS), empty = auto',
            () => this._cfg.voice?.piper_voice,
            v => { this._cfg.voice = {...this._cfg.voice, piper_voice: v}; saveConfig(this._cfg); }));
        page.add(voice);
        return page;
    }

    _buildEnginePage() {
        const page = new Adw.PreferencesPage({title: 'AI Engines', icon_name: 'cpu-symbolic'});
        const group = new Adw.PreferencesGroup({
            title: 'Smart Router',
            description: 'Kiki picks the healthiest engine. Local models (Ollama / LM Studio) are the always-ready fallback.',
        });
        const engine = () => {
            this._cfg.engines ??= [{id: 'ollama', base_url: 'http://127.0.0.1:11434/v1', model: 'qwen2.5:7b', api_key: '', kind: 'local', daily_limit: 0}];
            return this._cfg.engines[0];
        };
        // quick-setup presets — the phone's one-tap provider cards
        const presets = [
            null,
            {id: 'opencode', label: '☁️ OpenCode', base_url: 'http://127.0.0.1:4097/v1', model: '', kind: 'local', daily_limit: 0},
            {id: 'ollama', label: 'Ollama (local)', base_url: 'http://127.0.0.1:11434/v1', model: 'qwen2.5:7b', kind: 'local', daily_limit: 0},
            {id: 'lmstudio', label: 'LM Studio (local)', base_url: 'http://127.0.0.1:1234/v1', model: '', kind: 'local', daily_limit: 0},
            {id: 'openai', label: 'OpenAI', base_url: 'https://api.openai.com/v1', model: 'gpt-4o-mini', kind: 'api', daily_limit: 50},
            {id: 'grok', label: 'xAI Grok', base_url: 'https://api.x.ai/v1', model: 'grok-2-latest', kind: 'api', daily_limit: 50},
            {id: 'gemini', label: 'Google Gemini', base_url: 'https://generativelanguage.googleapis.com/v1beta/openai', model: 'gemini-2.0-flash', kind: 'api', daily_limit: 50},
            {id: 'openrouter', label: '🆓 OpenRouter (FREE models)', base_url: 'https://openrouter.ai/api/v1', model: 'google/gemma-4-26b-a4b-it:free', kind: 'api', daily_limit: 0},
        ];
        const presetRow = new Adw.ComboRow({
            title: 'Quick setup — pick a provider',
            model: Gtk.StringList.new(presets.map(p => p ? p.label : 'Choose…')),
        });
        const baseRow = new Adw.EntryRow({title: 'Base URL'});
        const modelRow = new Adw.EntryRow({title: 'Model'});
        const keyRow = new Adw.PasswordEntryRow({title: 'API key'});
        const limitRow = new Adw.EntryRow({title: 'Daily call limit (0 = unlimited)'});
        const refresh = () => {
            baseRow.text = engine().base_url ?? '';
            modelRow.text = engine().model ?? '';
            keyRow.text = engine().api_key ?? '';
            limitRow.text = String(engine().daily_limit ?? 0);
        };
        refresh();
        baseRow.connect('changed', () => { engine().base_url = baseRow.text; saveConfig(this._cfg); });
        modelRow.connect('changed', () => { engine().model = modelRow.text; saveConfig(this._cfg); });
        keyRow.set_tooltip_text('Stored in ~/.kiki/config.json (chmod 600) and OpenCode\'s keys file');
        keyRow.connect('changed', () => { engine().api_key = keyRow.text; saveConfig(this._cfg); });
        limitRow.connect('changed', () => { engine().daily_limit = parseInt(limitRow.text) || 0; saveConfig(this._cfg); });
        presetRow.connect('notify::selected', () => {
            const pick = presets[presetRow.get_selected()];
            if (!pick)
                return;
            Object.assign(engine(), pick, {api_key: engine().api_key ?? ''});
            this._cfg.default_engine = pick.id;
            saveConfig(this._cfg);
            refresh();
        });
        group.add(presetRow);
        group.add(baseRow);
        group.add(modelRow);
        group.add(keyRow);
        group.add(limitRow);
        page.add(group);
        return page;
    }

    _buildRoutinePage() {
        const page = new Adw.PreferencesPage({title: 'Routines', icon_name: 'alarm-symbolic'});
        this._cfg.briefings ??= {};
        const group = new Adw.PreferencesGroup({
            title: 'Proactive check-ins',
            description: 'Kiki briefs you and checks in on her own schedule',
        });
        group.add(this._switch('☀️ Morning briefing', 'Start the day with your schedule, tasks and habits',
            () => this._cfg.briefings.morning_enabled ?? true,
            v => { this._cfg.briefings.morning_enabled = v; saveConfig(this._cfg); }));
        group.add(this._entry('Morning time', 'HH:MM',
            () => this._cfg.briefings.morning ?? '08:30',
            v => { this._cfg.briefings.morning = v; saveConfig(this._cfg); }));
        group.add(this._switch('🌙 Nightly check-in', 'Wrap up the day with Kiki',
            () => this._cfg.briefings.night_enabled ?? true,
            v => { this._cfg.briefings.night_enabled = v; saveConfig(this._cfg); }));
        group.add(this._entry('Night time', 'HH:MM',
            () => this._cfg.briefings.night ?? '21:30',
            v => { this._cfg.briefings.night = v; saveConfig(this._cfg); }));
        page.add(group);
        return page;
    }

}
