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
        window.add(this._buildThemePage());
        window.add(this._buildRulesPage());
        window.add(this._buildEnginePage());
        window.add(this._buildRoutinePage());
    }

    _buildThemePage() {
        const page = new Adw.PreferencesPage({title: 'Themes', icon_name: 'applications-graphics-symbolic'});
        const group = new Adw.PreferencesGroup({
            title: 'Theme & avatar',
            description: 'Sirf design badalta hai — Kiki ki awaaz, yaadein aur nature bilkul same rehte hain. 💜',
        });
        const themes = [
            {id: 'kiki', title: '🩵 Kiki — soft cloud spirit', sub: 'Purple pastels, bubbly cloud face'},
            {id: 'doom', title: '🟢 DOOM — Latveria sage clay', sub: 'Hooded mask face, soft royal green'},
            {id: 'ironman', title: '🔴 IRON MAN — Stark blush clay', sub: 'Helmet face, warm terracotta'},
            {id: 'captain', title: '🛡️ CAPTAIN AMERICA — star-spangled blue', sub: 'Knight helmet face, red-white-blue'},
            {id: 'thor', title: '⚡ THOR — thunder steel', sub: 'Winged viking helmet face, gold & lightning'},
            {id: 'spiderman', title: '🕸️ SPIDER-MAN — web-slinger red', sub: 'Arachnid mask face, web-blue accents'},
            {id: 'loki', title: '🐍 LOKI — mischief green & gold', sub: 'Horned helmet face, emerald magic'},
            {id: 'hulk', title: '💚 HULK — smash green', sub: 'Strongman face, purple accents'},
            {id: 'panther', title: '🐾 BLACK PANTHER — vibranium violet', sub: 'Panther mask face, silver claws'},
        ];
        const checks = [];
        const render = () => {
            themes.forEach((t, i) => {
                checks[i].set_visible((this._cfg.theme ?? 'kiki') === t.id);
            });
        };
        themes.forEach((t, i) => {
            const row = new Adw.ActionRow({title: t.title, subtitle: t.sub, activatable: true});
            const check = new Gtk.Image({icon_name: 'object-select-symbolic', valign: Gtk.Align.CENTER});
            check.set_visible(false);
            checks.push(check);
            row.add_suffix(check);
            row.connect('activated', () => {
                this._cfg.theme = t.id;
                saveConfig(this._cfg);
                render();
            });
            group.add(row);
        });
        render();
        page.add(group);
        return page;
    }

    _buildRulesPage() {
        const page = new Adw.PreferencesPage({title: 'Rules & Personality', icon_name: 'text-editor-symbolic'});
        const group = new Adw.PreferencesGroup({
            title: 'How Kiki should answer & behave',
            description: 'Apna paragraph likho — tone, style, rules, personality (jaise: "Hinglish me baat karo, chhote aur simple answers do…"). Ye har chat me lagta hai. Khali chhodo = default Kiki.',
        });
        const row = new Adw.PreferencesRow();
        const box = new Gtk.Box({orientation: Gtk.Orientation.VERTICAL, spacing: 8,
            margin_top: 10, margin_bottom: 10, margin_start: 12, margin_end: 12});
        const scroll = new Gtk.ScrolledWindow({vexpand: true, min_content_height: 200});
        scroll.set_size_request(-1, 240);
        this._rulesView = new Gtk.TextView({wrap_mode: Gtk.WrapMode.WORD_CHAR, vexpand: true});
        this._rulesView.get_buffer().set_text(this._cfg.rules ?? '', -1);
        scroll.set_child(this._rulesView);
        box.append(scroll);
        const save = new Gtk.Button({label: '💾 Save', halign: Gtk.Align.END});
        save.connect('clicked', () => {
            const buf = this._rulesView.get_buffer();
            this._cfg.rules = buf.get_text(buf.get_start_iter(), buf.get_end_iter(), false);
            saveConfig(this._cfg);
            this._rulesView.grab_focus();
        });
        box.append(save);
        row.set_child(box);
        group.add(row);
        page.add(group);
        return page;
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

        // ---- every MODE gets a switch
        const modes = new Adw.PreferencesGroup({
            title: 'Modes', description: 'Turn each mode on or off',
        });
        modes.add(this._switch('🌙 Background mode',
            'Task series & long jobs run in a separate inactive workspace',
            () => this._cfg.background_mode ?? true,
            v => { this._cfg.background_mode = v; saveConfig(this._cfg); }));
        modes.add(this._switch('💜 Buddy check-ins',
            'Rare friendly nudges during the day',
            () => this._cfg.buddy_checkins ?? true,
            v => { this._cfg.buddy_checkins = v; saveConfig(this._cfg); }));
        modes.add(this._switch('🔊 Speak replies aloud',
            'Kiki ki awaaz me suno — hands-free bestie mode',
            () => this._cfg.speak_replies ?? false,
            v => { this._cfg.speak_replies = v; saveConfig(this._cfg); }));
        modes.add(this._switch('🦙 Start in Local AI',
            'Default to the local model (free, private, offline)',
            () => this._cfg.default_engine === 'ollama' || this._cfg.default_engine === 'lmstudio',
            v => { this._cfg.default_engine = v ? 'ollama' : ''; saveConfig(this._cfg); }));
        page.add(modes);

        // ---- FLEET: every engine gets its own ON/OFF switch + model + API key
        this._cfg.engines ??= [];
        const fleet = new Adw.PreferencesGroup({
            title: 'Your AI fleet',
            description: 'Toggle which models Kiki may use — local + cloud together. Paste keys here.',
        });
        const renderFleet = () => {
            const rows = [];
            const syncTitles = () => {
                for (const r of rows)
                    r.exp.set_title(`${r.eng.label || r.eng.id}${this._cfg.default_engine === r.eng.id ? '  ⭐' : ''}`);
            };
            const addRow = (eng) => {
                const exp = new Adw.ExpanderRow({
                    title: `${eng.label || eng.id}${this._cfg.default_engine === eng.id ? '  ⭐' : ''}`,
                    subtitle: eng.base_url ?? '',
                });
                const sw = new Gtk.Switch({valign: Gtk.Align.CENTER});
                sw.set_active(eng.enabled !== false);
                sw.connect('notify::active', () => {
                    eng.enabled = sw.get_active();
                    saveConfig(this._cfg);
                });
                exp.add_suffix(sw);
                const modelRow = new Adw.EntryRow({title: 'Model'});
                modelRow.text = eng.model ?? '';
                modelRow.connect('changed', () => { eng.model = modelRow.text; saveConfig(this._cfg); });
                exp.add_row(modelRow);
                const keyRow = new Adw.PasswordEntryRow({title: 'API key (stored in ~/.kiki/config.json)'});
                keyRow.text = eng.api_key ?? '';
                keyRow.connect('changed', () => { eng.api_key = keyRow.text; saveConfig(this._cfg); });
                exp.add_row(keyRow);
                const defaultBtn = new Gtk.Button({label: '⭐ Make default', valign: Gtk.Align.CENTER});
                defaultBtn.connect('clicked', () => {
                    this._cfg.default_engine = eng.id;
                    saveConfig(this._cfg);
                    syncTitles();
                });
                const removeBtn = new Gtk.Button({label: 'Remove', valign: Gtk.Align.CENTER});
                removeBtn.add_css_class('destructive-action');
                removeBtn.connect('clicked', () => {
                    const i = this._cfg.engines.indexOf(eng);
                    if (i >= 0)
                        this._cfg.engines.splice(i, 1);
                    exp.set_visible(false);          // hide — no remove() needed
                    const j = rows.findIndex(r => r.exp === exp);
                    if (j >= 0)
                        rows.splice(j, 1);
                    saveConfig(this._cfg);
                });
                const btnRow = new Adw.ActionRow({title: ' '});
                btnRow.add_suffix(defaultBtn);
                btnRow.add_suffix(removeBtn);
                exp.add_row(btnRow);
                fleet.add(exp);
                rows.push({exp, eng});
            };
            this._cfg.engines.forEach(addRow);
            this._addFleetRow = addRow;
        };
        renderFleet();
        page.add(fleet);

        // ---- add a new engine to the fleet
        const addGroup = new Adw.PreferencesGroup({
            title: 'Add an engine', description: 'Pick a provider and add it to your fleet',
        });
        const presets = [
            {id: 'opencode', label: '☁️ OpenCode', base_url: 'http://127.0.0.1:4097/v1', model: '', kind: 'local', daily_limit: 0},
            {id: 'ollama', label: '🦙 Ollama (local)', base_url: 'http://127.0.0.1:11434/v1', model: 'qwen2.5:1.5b', kind: 'local', daily_limit: 0},
            {id: 'lmstudio', label: '💻 LM Studio (local)', base_url: 'http://127.0.0.1:1234/v1', model: '', kind: 'local', daily_limit: 0},
            {id: 'openrouter', label: '🆓 OpenRouter (FREE models)', base_url: 'https://openrouter.ai/api/v1', model: 'google/gemma-4-26b-a4b-it:free', kind: 'api', daily_limit: 0},
            {id: 'groq', label: '⚡ Groq (free tier)', base_url: 'https://api.groq.com/openai/v1', model: 'llama-3.3-70b-versatile', kind: 'api', daily_limit: 0},
            {id: 'cerebras', label: '🔥 Cerebras (free tier)', base_url: 'https://api.cerebras.ai/v1', model: 'llama-3.3-70b', kind: 'api', daily_limit: 0},
            {id: 'gemini', label: '✨ Google Gemini (free)', base_url: 'https://generativelanguage.googleapis.com/v1beta/openai', model: 'gemini-2.0-flash', kind: 'api', daily_limit: 0},
            {id: 'github', label: '🐙 GitHub Models (free)', base_url: 'https://models.inference.ai.azure.com', model: 'gpt-4o-mini', kind: 'api', daily_limit: 0},
            {id: 'mistral', label: '🌬️ Mistral', base_url: 'https://api.mistral.ai/v1', model: 'mistral-small-latest', kind: 'api', daily_limit: 0},
            {id: 'deepseek', label: '🌊 DeepSeek', base_url: 'https://api.deepseek.com/v1', model: 'deepseek-chat', kind: 'api', daily_limit: 0},
            {id: 'openai', label: '🤖 OpenAI', base_url: 'https://api.openai.com/v1', model: 'gpt-4o-mini', kind: 'api', daily_limit: 50},
            {id: 'grok', label: '⚡ Grok (xAI)', base_url: 'https://api.x.ai/v1', model: 'grok-2-latest', kind: 'api', daily_limit: 50},
        ];
        const presetRow = new Adw.ComboRow({
            title: 'Provider',
            model: Gtk.StringList.new(presets.map(p => p.label)),
        });
        const addBtn = new Gtk.Button({label: '➕ Add to fleet', valign: Gtk.Align.CENTER});
        addBtn.add_css_class('suggested-action');
        addBtn.connect('clicked', () => {
            const pick = presets[presetRow.get_selected()];
            const newEng = {...pick, api_key: '', enabled: true};
            this._cfg.engines.push(newEng);
            saveConfig(this._cfg);
            this._addFleetRow(newEng);
        });
        const addRow = new Adw.ActionRow({title: ' '});
        addRow.add_suffix(addBtn);
        addGroup.add(presetRow);
        addGroup.add(addRow);
        page.add(addGroup);

        // ---- Integrations
        const gitGroup = new Adw.PreferencesGroup({
            title: '🐙 GitHub',
            description: 'Token optional — `gh auth login` bhi chalta hai. Token yahin paste karo to bina gh ke bhi kaam karega.',
        });
        const gitRow = new Adw.PasswordEntryRow({title: 'GitHub token (ghp_… or github_pat_…)'});
        gitRow.text = this._cfg.github_token ?? '';
        gitRow.connect('changed', () => { this._cfg.github_token = gitRow.text; saveConfig(this._cfg); });
        gitGroup.add(gitRow);
        page.add(gitGroup);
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
